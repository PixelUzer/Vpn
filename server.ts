import { execFile } from 'node:child_process';
import crypto from 'node:crypto';
import dns from 'node:dns/promises';
import fs from 'node:fs/promises';
import net from 'node:net';
import os from 'node:os';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import { promisify } from 'node:util';
import express from 'express';
import { createServer as createViteServer } from 'vite';
import { createZipArchive } from './src/core/zipBuilder.ts';

const execFileAsync = promisify(execFile);

const __filename = fileURLToPath(import.meta.url);
const __dirname = path.dirname(__filename);

const PORT = 3000;
const MAX_SUBSCRIPTION_BYTES = 2 * 1024 * 1024; // 2MB limit

function isPrivateOrBlockedIpv4(ip: string): boolean {
  const parts = ip.split('.').map(Number);
  if (parts.length !== 4 || parts.some((p) => !Number.isInteger(p) || p < 0 || p > 255)) {
    return true;
  }
  const [a, b] = parts;
  if (a === 0) return true; // 0.0.0.0/8
  if (a === 10) return true; // 10.0.0.0/8
  if (a === 100 && b >= 64 && b <= 127) return true; // 100.64.0.0/10 CGNAT
  if (a === 127) return true; // 127.0.0.0/8 loopback
  if (a === 169 && b === 254) return true; // 169.254.0.0/16 link-local & cloud metadata
  if (a === 172 && b >= 16 && b <= 31) return true; // 172.16.0.0/12
  if (a === 192 && b === 168) return true; // 192.168.0.0/16
  if (a === 192 && b === 0 && parts[2] === 0) return true;
  if (a === 198 && (b === 18 || b === 19)) return true; // benchmark
  if (a >= 224) return true; // multicast & reserved
  return false;
}

function isPrivateOrBlockedIp(ip: string): boolean {
  const version = net.isIP(ip);
  if (version === 4) {
    return isPrivateOrBlockedIpv4(ip);
  }
  if (version === 6) {
    const normalized = ip.toLowerCase();
    if (normalized === '::1' || normalized === '::') return true;
    if (normalized.startsWith('fc') || normalized.startsWith('fd')) return true; // ULA fc00::/7
    if (normalized.startsWith('fe8') || normalized.startsWith('fe9') || normalized.startsWith('fea') || normalized.startsWith('feb')) {
      return true; // Link-local fe80::/10
    }
    if (normalized.startsWith('ff')) return true; // Multicast
    if (normalized.startsWith('::ffff:')) {
      const mapped = normalized.slice('::ffff:'.length);
      if (net.isIP(mapped) === 4) {
        return isPrivateOrBlockedIpv4(mapped);
      }
      return true;
    }
    return false;
  }
  return true;
}

async function resolvePublicIp(hostname: string): Promise<{ ip: string; family: number }> {
  const rawLower = hostname.trim().toLowerCase();
  const lower =
    rawLower.startsWith('[') && rawLower.endsWith(']')
      ? rawLower.slice(1, -1)
      : rawLower;
  if (!lower || lower === 'localhost' || lower.endsWith('.local') || lower.endsWith('.internal')) {
    throw new Error('Локальные и внутренние адреса запрещены');
  }

  const directVersion = net.isIP(lower);
  if (directVersion !== 0) {
    if (isPrivateOrBlockedIp(lower)) {
      throw new Error('Доступ к частным и локальным IP-адресам запрещён');
    }
    return { ip: lower, family: directVersion };
  }

  const records = await dns.lookup(lower, { all: true });
  if (!records || records.length === 0) {
    throw new Error('Не удалось разрешить DNS-имя хоста');
  }

  for (const record of records) {
    if (isPrivateOrBlockedIp(record.address)) {
      throw new Error('Хост разрешается во внутренний или защищённый IP-адрес');
    }
  }

  return { ip: records[0].address, family: records[0].family };
}

function probeTcpSocket(ip: string, port: number, timeoutMs = 3000): Promise<{ reachable: boolean; latencyMs: number | null; error?: string }> {
  return new Promise((resolve) => {
    const started = Date.now();
    const socket = net.createConnection({ host: ip, port, timeout: timeoutMs });
    let settled = false;

    const finish = (result: { reachable: boolean; latencyMs: number | null; error?: string }) => {
      if (settled) return;
      settled = true;
      socket.destroy();
      resolve(result);
    };

    socket.once('connect', () => {
      finish({ reachable: true, latencyMs: Math.max(1, Date.now() - started) });
    });

    socket.once('timeout', () => {
      finish({ reachable: false, latencyMs: null, error: 'Таймаут соединения' });
    });

    socket.once('error', (err) => {
      finish({ reachable: false, latencyMs: null, error: err.message });
    });
  });
}

async function startServer() {
  const app = express();
  app.disable('x-powered-by');
  app.use(express.json({ limit: '512kb' }));

  app.use('/api', (_req, res, next) => {
    res.setHeader('X-Content-Type-Options', 'nosniff');
    res.setHeader('Referrer-Policy', 'no-referrer');
    next();
  });

  // In-memory sliding-window rate limiter for CPU-intensive RSA keystore generation
  const keystoreRateHits = new Map<string, number[]>();
  const KEYSTORE_RATE_WINDOW_MS = 60_000;
  const KEYSTORE_RATE_MAX_REQUESTS = 5;

  // Real TCP latency probe for Telegram, Google, or user server hosts (SSRF-hardened)
  app.post('/api/probe', async (req, res) => {
    try {
      const host = typeof req.body?.host === 'string' ? req.body.host.trim() : '';
      const port = Number(req.body?.port ?? 443);

      if (!host || host.length > 253) {
        return res.status(400).json({ error: 'Укажите корректный хост для проверки' });
      }
      if (!Number.isInteger(port) || port < 1 || port > 65535) {
        return res.status(400).json({ error: 'Порт должен быть целым числом от 1 до 65535' });
      }

      const resolved = await resolvePublicIp(host);
      const outcome = await probeTcpSocket(resolved.ip, port, 3000);
      return res.json({
        host,
        port,
        resolvedIp: resolved.ip,
        ...outcome,
      });
    } catch (err) {
      const message = err instanceof Error ? err.message : 'Ошибка проверки узла';
      return res.status(400).json({ reachable: false, latencyMs: null, error: message });
    }
  });

  // Fetch remote VPN subscription URL safely on behalf of client (SSRF-hardened)
  app.post('/api/subscription', async (req, res) => {
    try {
      const rawUrl = typeof req.body?.url === 'string' ? req.body.url.trim() : '';
      if (!rawUrl || rawUrl.length > 2048) {
        return res.status(400).json({ error: 'Укажите корректную ссылку на подписку' });
      }

      let parsed: URL;
      try {
        parsed = new URL(rawUrl);
      } catch {
        return res.status(400).json({ error: 'Неверный формат URL подписки' });
      }

      if (parsed.protocol !== 'http:' && parsed.protocol !== 'https:') {
        return res.status(400).json({ error: 'Поддерживаются только протоколы http:// и https://' });
      }

      await resolvePublicIp(parsed.hostname);

      const controller = new AbortController();
      const timeout = setTimeout(() => controller.abort(), 8000);

      try {
        const response = await fetch(parsed.toString(), {
          method: 'GET',
          redirect: 'error',
          signal: controller.signal,
          headers: {
            'User-Agent': 'v2RayTun-RuFlow/1.0',
            Accept: 'text/plain,*/*',
          },
        });
        clearTimeout(timeout);

        if (!response.ok) {
          return res.status(502).json({ error: `Сервер подписки вернул статус HTTP ${response.status}` });
        }

        const contentLengthHeader = response.headers.get('content-length');
        if (contentLengthHeader && Number(contentLengthHeader) > MAX_SUBSCRIPTION_BYTES) {
          return res.status(413).json({ error: 'Файл подписки превышает лимит 2 МБ' });
        }

        const text = await response.text();
        if (Buffer.byteLength(text, 'utf8') > MAX_SUBSCRIPTION_BYTES) {
          return res.status(413).json({ error: 'Файл подписки превышает лимит 2 МБ' });
        }

        res.setHeader('Cache-Control', 'no-store, no-cache, must-revalidate, private');
        return res.json({
          content: text,
          byteLength: Buffer.byteLength(text, 'utf8'),
        });
      } catch (fetchErr) {
        clearTimeout(timeout);
        const msg = fetchErr instanceof Error && fetchErr.name === 'AbortError'
          ? 'Превышено время ожидания сервера подписки (8 сек)'
          : 'Не удалось загрузить подписку по указанному адресу';
        return res.status(502).json({ error: msg });
      }
    } catch (err) {
      const message = err instanceof Error ? err.message : 'Ошибка загрузки подписки';
      return res.status(400).json({ error: message });
    }
  });

  async function collectAndroidProjectFiles(): Promise<Array<{ path: string; content: string; size: number }>> {
    const collected: Array<{ path: string; content: string; size: number }> = [];

    const addSingleFile = async (relPath: string) => {
      const absPath = path.resolve(__dirname, relPath);
      if (!absPath.startsWith(__dirname + path.sep)) return;
      try {
        const stat = await fs.stat(absPath);
        if (!stat.isFile()) return;
        const content = await fs.readFile(absPath, 'utf8');
        collected.push({
          path: relPath.replace(/\\/g, '/'),
          content,
          size: Buffer.byteLength(content, 'utf8'),
        });
      } catch {
        // Ignore missing optional file
      }
    };

    const walkDir = async (relDir: string) => {
      const absDir = path.resolve(__dirname, relDir);
      if (!absDir.startsWith(__dirname + path.sep)) return;
      let entries;
      try {
        entries = await fs.readdir(absDir, { withFileTypes: true });
      } catch {
        return;
      }
      entries.sort((a, b) => a.name.localeCompare(b.name));
      const isBlockedSecretFile = (name: string) => {
        const lower = name.toLowerCase();
        return (
          lower === 'local.properties' ||
          lower === 'google-services.json' ||
          lower.startsWith('service-account') ||
          lower.startsWith('.env') ||
          lower.endsWith('.jks') ||
          lower.endsWith('.keystore') ||
          lower.endsWith('.p12') ||
          lower.endsWith('.pfx') ||
          lower.endsWith('.pem') ||
          lower.endsWith('.key') ||
          lower.endsWith('.crt') ||
          lower.endsWith('.cer') ||
          lower.endsWith('.der') ||
          lower.endsWith('.pk8') ||
          lower.endsWith('.b64')
        );
      };

      for (const entry of entries) {
        if (entry.name === 'build' || entry.name === '.gradle' || entry.name === '.idea' || entry.name === 'signing') continue;
        if (entry.isFile() && isBlockedSecretFile(entry.name)) continue;
        const childRel = `${relDir}/${entry.name}`;
        if (entry.isDirectory()) {
          await walkDir(childRel);
        } else if (entry.isFile()) {
          await addSingleFile(childRel);
        }
      }
    };

    await addSingleFile('.github/workflows/build-android-apk.yml');
    await addSingleFile('README.md');
    await walkDir('android-app');
    return collected;
  }

  // Return all real native Android 16 + GitHub Actions files for inspection
  app.get('/api/android-project/files', async (_req, res) => {
    try {
      const files = await collectAndroidProjectFiles();
      return res.json({ count: files.length, files });
    } catch {
      return res.status(500).json({ error: 'Не удалось прочитать файлы Android-проекта' });
    }
  });

  // Generate a personal persistent PKCS12 Android signing keystore in-memory/tmp for GitHub Secrets
  // so every future APK build installs directly over the previous version without uninstalling.
  app.post('/api/generate-keystore', async (req, res) => {
    const clientIp = req.ip || req.socket.remoteAddress || 'unknown';
    const now = Date.now();
    const recent = (keystoreRateHits.get(clientIp) || []).filter(
      (ts) => now - ts < KEYSTORE_RATE_WINDOW_MS
    );
    if (recent.length >= KEYSTORE_RATE_MAX_REQUESTS) {
      keystoreRateHits.set(clientIp, recent);
      return res.status(429).json({
        error: 'Слишком много запросов на генерацию ключа. Повторите через минуту.',
      });
    }
    recent.push(now);
    keystoreRateHits.set(clientIp, recent);
    if (keystoreRateHits.size > 256) {
      for (const [k, hits] of keystoreRateHits.entries()) {
        if (hits.every((ts) => now - ts >= KEYSTORE_RATE_WINDOW_MS)) {
          keystoreRateHits.delete(k);
        }
      }
    }

    const tmpDir = await fs.mkdtemp(path.join(os.tmpdir(), 'ruflow-ks-'));
    try {
      const keyPath = path.join(tmpDir, 'private.key');
      const certPath = path.join(tmpDir, 'cert.pem');
      const p12Path = path.join(tmpDir, 'release.p12');
      const passFilePath = path.join(tmpDir, 'pass.txt');

      const password = crypto.randomBytes(16).toString('hex');
      const alias = 'ruflow';
      await fs.writeFile(passFilePath, password, { encoding: 'utf8', mode: 0o600 });

      await execFileAsync('openssl', [
        'req',
        '-x509',
        '-newkey',
        'rsa:2048',
        '-nodes',
        '-keyout',
        keyPath,
        '-out',
        certPath,
        '-days',
        '10000',
        '-subj',
        '/CN=Ekstremistov.net/OU=Android16/O=EkstremistovNet/L=Moscow/C=RU',
      ]);

      await execFileAsync('openssl', [
        'pkcs12',
        '-export',
        '-in',
        certPath,
        '-inkey',
        keyPath,
        '-out',
        p12Path,
        '-name',
        alias,
        '-passout',
        `file:${passFilePath}`,
      ]);

      const { stdout: fpOut } = await execFileAsync('openssl', [
        'x509',
        '-in',
        certPath,
        '-noout',
        '-fingerprint',
        '-sha256',
      ]);

      const p12Buffer = await fs.readFile(p12Path);
      const keystoreBase64 = p12Buffer.toString('base64');
      const sha256Fingerprint = fpOut.trim().replace(/^.*Fingerprint=/i, '');

      res.setHeader('Cache-Control', 'no-store, no-cache, must-revalidate, private');
      return res.json({
        keystoreBase64,
        keystorePassword: password,
        keyAlias: alias,
        keyPassword: password,
        sha256Fingerprint,
      });
    } catch {
      return res.status(500).json({ error: 'Не удалось сгенерировать ключ подписи PKCS12' });
    } finally {
      await fs.rm(tmpDir, { recursive: true, force: true }).catch(() => {});
    }
  });

  // Stream downloadable ZIP archive ready to push straight to GitHub for APK builds
  app.get('/api/android-project.zip', async (_req, res) => {
    try {
      const files = await collectAndroidProjectFiles();
      const zipBuffer = createZipArchive(
        files.map((f) => ({ path: f.path, content: f.content }))
      );
      res.setHeader('Content-Type', 'application/zip');
      res.setHeader(
        'Content-Disposition',
        'attachment; filename="ekstremistov-net-android16-github.zip"'
      );
      res.setHeader('Content-Length', String(zipBuffer.length));
      return res.send(zipBuffer);
    } catch {
      return res.status(500).json({ error: 'Не удалось собрать ZIP-архив Android-проекта' });
    }
  });

  if (process.env.NODE_ENV !== 'production') {
    const vite = await createViteServer({
      server: { middlewareMode: true },
      appType: 'spa',
    });
    app.use(vite.middlewares);
  } else {
    const distPath = path.resolve(__dirname, 'dist');
    app.use(express.static(distPath));
    app.get('*', (_req, res) => {
      res.sendFile(path.join(distPath, 'index.html'));
    });
  }

  app.listen(PORT, '0.0.0.0', () => {
    console.log(`экстремистов.net server listening on http://localhost:${PORT}`);
  });
}

startServer();
