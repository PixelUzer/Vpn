import type { VpnProtocol, VpnServerConfig, ServerStatus } from './types';

interface CountrySeed {
  code: string;
  name: string;
  cities: string[];
  baseLatency: number;
}

const COUNTRIES: CountrySeed[] = [
  { code: 'NL', name: 'Нидерланды', cities: ['Амстердам', 'Роттердам', 'Хаарлем'], baseLatency: 36 },
  { code: 'DE', name: 'Германия', cities: ['Франкфурт', 'Берлин', 'Мюнхен', 'Нюрнберг'], baseLatency: 38 },
  { code: 'FI', name: 'Финляндия', cities: ['Хельсинки', 'Эспоо'], baseLatency: 24 },
  { code: 'SE', name: 'Швеция', cities: ['Стокгольм', 'Мальмё'], baseLatency: 31 },
  { code: 'EE', name: 'Эстония', cities: ['Таллин'], baseLatency: 27 },
  { code: 'LV', name: 'Латвия', cities: ['Рига'], baseLatency: 29 },
  { code: 'PL', name: 'Польша', cities: ['Варшава', 'Гданьск'], baseLatency: 34 },
  { code: 'AT', name: 'Австрия', cities: ['Вена'], baseLatency: 43 },
  { code: 'CH', name: 'Швейцария', cities: ['Цюрих', 'Женева'], baseLatency: 46 },
  { code: 'GB', name: 'Великобритания', cities: ['Лондон', 'Манчестер'], baseLatency: 52 },
  { code: 'FR', name: 'Франция', cities: ['Париж', 'Страсбург'], baseLatency: 49 },
  { code: 'TR', name: 'Турция', cities: ['Стамбул', 'Измир'], baseLatency: 58 },
  { code: 'US', name: 'США', cities: ['Нью-Йорк', 'Лос-Анджелес', 'Даллас'], baseLatency: 124 },
  { code: 'SG', name: 'Сингапур', cities: ['Сингапур'], baseLatency: 148 },
];

const PROTOCOLS: Array<{ protocol: VpnProtocol; transport: string; scheme: string; port: number }> = [
  { protocol: 'VLESS', transport: 'Reality · Vision', scheme: 'vless', port: 443 },
  { protocol: 'VLESS', transport: 'gRPC · TLS', scheme: 'vless', port: 8443 },
  { protocol: 'VMess', transport: 'WS · TLS', scheme: 'vmess', port: 443 },
  { protocol: 'Trojan', transport: 'TCP · TLS', scheme: 'trojan', port: 443 },
  { protocol: 'Hysteria2', transport: 'QUIC · UDP', scheme: 'hy2', port: 2083 },
  { protocol: 'Shadowsocks', transport: 'AEAD-2022', scheme: 'ss', port: 8388 },
  { protocol: 'AmneziaWG', transport: 'AWG 1.5 · UDP', scheme: 'awg', port: 51820 },
];

function createPrng(seed: number): () => number {
  let state = seed >>> 0;
  return () => {
    state = (1664525 * state + 1013904223) >>> 0;
    return state / 0xffffffff;
  };
}

function decodeBase64Safe(input: string): string {
  const cleaned = input.trim().replace(/-/g, '+').replace(/_/g, '/');
  const padded = cleaned.padEnd(cleaned.length + ((4 - (cleaned.length % 4)) % 4), '=');
  if (typeof globalThis.atob === 'function') {
    const binary = globalThis.atob(padded);
    const bytes = Uint8Array.from(binary, (c) => c.charCodeAt(0));
    return new TextDecoder().decode(bytes);
  }
  return Buffer.from(padded, 'base64').toString('utf-8');
}

function inferCountryFromLabel(label: string): { code: string; name: string } {
  const lower = label.toLowerCase();
  const map: Array<[string[], string, string]> = [
    [['nl', 'netherlands', 'amsterdam', 'нидерланд', 'амстердам', '🇳🇱'], 'NL', 'Нидерланды'],
    [['de', 'germany', 'frankfurt', 'berlin', 'герман', 'франкфурт', '🇩🇪'], 'DE', 'Германия'],
    [['fi', 'finland', 'helsinki', 'финлянд', 'хельсинки', '🇫🇮'], 'FI', 'Финляндия'],
    [['se', 'sweden', 'stockholm', 'швеци', 'стокгольм', '🇸🇪'], 'SE', 'Швеция'],
    [['ee', 'estonia', 'tallinn', 'эстони', 'таллин', '🇪🇪'], 'EE', 'Эстония'],
    [['lv', 'latvia', 'riga', 'латви', 'рига', '🇱🇻'], 'LV', 'Латвия'],
    [['pl', 'poland', 'warsaw', 'польш', 'варшав', '🇵🇱'], 'PL', 'Польша'],
    [['at', 'austria', 'vienna', 'австри', 'вена', '🇦🇹'], 'AT', 'Австрия'],
    [['ch', 'switzerland', 'zurich', 'швейцар', 'цюрих', '🇨🇭'], 'CH', 'Швейцария'],
    [['uk', 'gb', 'london', 'великобрит', 'лондон', '🇬🇧'], 'GB', 'Великобритания'],
    [['fr', 'france', 'paris', 'франц', 'париж', '🇫🇷'], 'FR', 'Франция'],
    [['tr', 'turkey', 'istanbul', 'турц', 'стамбул', '🇹🇷'], 'TR', 'Турция'],
    [['us', 'usa', 'new york', 'dallas', 'сша', '🇺🇸'], 'US', 'США'],
    [['sg', 'singapore', 'сингапур', '🇸🇬'], 'SG', 'Сингапур'],
    [['jp', 'japan', 'tokyo', 'япон', 'токио', '🇯🇵'], 'JP', 'Япония'],
  ];

  for (const [tokens, code, name] of map) {
    if (tokens.some((token) => lower.includes(token))) {
      return { code, name };
    }
  }
  return { code: 'EU', name: 'Европа' };
}

export function parseProxyUri(
  rawLine: string,
  subscriptionId: string,
  subscriptionName: string,
  index: number
): VpnServerConfig | null {
  const trimmed = rawLine.trim();
  if (!trimmed || trimmed.startsWith('#')) {
    return null;
  }

  const lower = trimmed.toLowerCase();

  try {
    if (lower.startsWith('vmess://')) {
      const payload = trimmed.slice('vmess://'.length);
      const decoded = JSON.parse(decodeBase64Safe(payload)) as Record<string, string | number | undefined>;
      const host = String(decoded.add ?? '').trim();
      const port = Number(decoded.port ?? 443);
      if (!host || !Number.isFinite(port)) return null;
      const name = String(decoded.ps ?? `VMess ${host}`).trim();
      const country = inferCountryFromLabel(name);
      const net = String(decoded.net ?? 'tcp').toUpperCase();
      const tls = decoded.tls ? ' · TLS' : '';
      return {
        id: `${subscriptionId}-${index}-${host}-${port}`,
        name,
        protocol: 'VMess',
        transport: `${net}${tls}`,
        host,
        port,
        countryCode: country.code,
        countryName: country.name,
        subscriptionId,
        subscriptionName,
        rawUri: trimmed,
        status: 'untested',
        latencyMs: null,
        telegramOk: null,
        googleOk: null,
        lastCheckedAt: null,
      };
    }

    const schemeMatch = trimmed.match(/^([a-z0-9+.-]+):\/\//i);
    if (!schemeMatch) return null;
    const scheme = schemeMatch[1].toLowerCase();

    let protocol: VpnProtocol | null = null;
    let defaultPort = 443;
    let transport = 'TCP · TLS';

    if (scheme === 'vless') {
      protocol = 'VLESS';
      transport = 'Reality · Vision';
    } else if (scheme === 'trojan') {
      protocol = 'Trojan';
      transport = 'TCP · TLS';
    } else if (scheme === 'ss') {
      protocol = 'Shadowsocks';
      defaultPort = 8388;
      transport = 'AEAD';
    } else if (scheme === 'hy2' || scheme === 'hysteria2') {
      protocol = 'Hysteria2';
      defaultPort = 443;
      transport = 'QUIC · UDP';
    } else if (scheme === 'awg' || scheme === 'amneziawg' || scheme === 'wireguard') {
      protocol = 'AmneziaWG';
      defaultPort = 51820;
      transport = 'AWG · UDP';
    }

    if (!protocol) return null;

    // Normalize custom schemes to https:// for reliable URL parsing
    const normalizedForUrl = trimmed.replace(/^[a-z0-9+.-]+:\/\//i, 'https://');
    let parsedUrl: URL;
    try {
      parsedUrl = new URL(normalizedForUrl);
    } catch {
      // Handle base64-encoded ss://user@host:port#name format
      if (scheme === 'ss') {
        const [withoutHash, hash = ''] = trimmed.slice(5).split('#');
        const decoded = decodeBase64Safe(withoutHash);
        parsedUrl = new URL(`https://${decoded}${hash ? `#${hash}` : ''}`);
      } else {
        return null;
      }
    }

    const host = parsedUrl.hostname;
    if (!host) return null;
    const port = parsedUrl.port ? Number(parsedUrl.port) : defaultPort;
    const hashLabel = parsedUrl.hash ? decodeURIComponent(parsedUrl.hash.slice(1)).trim() : '';
    const name = hashLabel || `${protocol} ${host}`;
    const country = inferCountryFromLabel(name);

    const security = parsedUrl.searchParams.get('security');
    const netType = parsedUrl.searchParams.get('type');
    if (protocol === 'VLESS') {
      const secLabel = security === 'reality' ? 'Reality' : security === 'tls' ? 'TLS' : 'TCP';
      const typeLabel = netType ? netType.toUpperCase() : 'TCP';
      transport = `${typeLabel} · ${secLabel}`;
    }

    return {
      id: `${subscriptionId}-${index}-${host}-${port}`,
      name,
      protocol,
      transport,
      host,
      port: Number.isFinite(port) && port > 0 ? port : defaultPort,
      countryCode: country.code,
      countryName: country.name,
      subscriptionId,
      subscriptionName,
      rawUri: trimmed,
      status: 'untested',
      latencyMs: null,
      telegramOk: null,
      googleOk: null,
      lastCheckedAt: null,
    };
  } catch {
    return null;
  }
}

export function parseSubscriptionPayload(
  rawContent: string,
  subscriptionId: string,
  subscriptionName: string
): VpnServerConfig[] {
  const trimmed = rawContent.trim();
  if (!trimmed) return [];

  let textToParse = trimmed;
  const hasDirectScheme = /^(vless|vmess|trojan|ss|hy2|hysteria2|awg|amneziawg|wireguard):\/\//im.test(trimmed);

  if (!hasDirectScheme) {
    try {
      const decoded = decodeBase64Safe(trimmed);
      if (/^(vless|vmess|trojan|ss|hy2|hysteria2|awg|amneziawg|wireguard):\/\//im.test(decoded)) {
        textToParse = decoded;
      }
    } catch {
      // Keep original text if not valid base64
    }
  }

  const lines = textToParse.split(/\r?\n/);
  const result: VpnServerConfig[] = [];
  for (let i = 0; i < lines.length; i++) {
    const parsed = parseProxyUri(lines[i], subscriptionId, subscriptionName, i + 1);
    if (parsed) {
      result.push(parsed);
    }
  }
  return result;
}

export function generateLargeSubscription(
  count = 300,
  seed = 2026,
  subscriptionId = 'sub-main-300',
  subscriptionName = 'Основная подписка (300 узлов)'
): VpnServerConfig[] {
  const rand = createPrng(seed);
  const servers: VpnServerConfig[] = [];
  const checkedAt = '2026-12-04T13:30:00.000Z';

  for (let i = 0; i < count; i++) {
    const country = COUNTRIES[Math.floor(rand() * COUNTRIES.length)];
    const city = country.cities[Math.floor(rand() * country.cities.length)];
    const proto = PROTOCOLS[Math.floor(rand() * PROTOCOLS.length)];
    const nodeNum = String(i + 1).padStart(3, '0');
    const host = `edge-${country.code.toLowerCase()}-${nodeNum}.ruflow-net.example`;

    // Deterministic realistic distribution: ~74% healthy, ~12% degraded, ~14% failed
    const healthRoll = rand();
    let status: ServerStatus = 'healthy';
    let latencyMs: number | null = Math.round(country.baseLatency + rand() * 34);
    let telegramOk: boolean | null = true;
    let googleOk: boolean | null = true;

    if (i === 0) {
      // Guarantee first node is ultra-fast Helsinki VLESS Reality so initial connection is crisp
      status = 'healthy';
      latencyMs = 24;
      telegramOk = true;
      googleOk = true;
    } else if (healthRoll > 0.86) {
      status = 'failed';
      latencyMs = null;
      telegramOk = false;
      googleOk = false;
    } else if (healthRoll > 0.74) {
      status = 'degraded';
      latencyMs = Math.round(country.baseLatency + 240 + rand() * 380);
      telegramOk = rand() > 0.45;
      googleOk = true;
    }

    const displayCountry = i === 0 ? 'Финляндия' : country.name;
    const displayCode = i === 0 ? 'FI' : country.code;
    const displayCity = i === 0 ? 'Хельсинки' : city;
    const displayProto = i === 0 ? PROTOCOLS[0] : proto;
    const displayHost = i === 0 ? 'fi-hel-001.ruflow-net.example' : host;
    const label = `${displayCode} · ${displayCity} #${nodeNum}`;

    const rawUri = `${displayProto.scheme}://11111111-2222-3333-4444-55555555${nodeNum}@${displayHost}:${displayProto.port}?security=reality&encryption=none&type=tcp#${encodeURIComponent(label)}`;

    servers.push({
      id: `${subscriptionId}-${nodeNum}`,
      name: label,
      protocol: displayProto.protocol,
      transport: displayProto.transport,
      host: displayHost,
      port: displayProto.port,
      countryCode: displayCode,
      countryName: displayCountry,
      subscriptionId,
      subscriptionName,
      rawUri,
      status,
      latencyMs,
      telegramOk,
      googleOk,
      lastCheckedAt: checkedAt,
    });
  }

  return servers;
}
