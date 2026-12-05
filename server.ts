import dns from 'node:dns/promises';
import net from 'node:net';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import express from 'express';
import { createServer as createViteServer } from 'vite';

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
  const lower = hostname.trim().toLowerCase();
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
  app.use(express.json({ limit: '512kb' }));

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
    console.log(`v2RayTun RuFlow server listening on http://localhost:${PORT}`);
  });
}

startServer();
