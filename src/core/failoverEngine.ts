import type { VpnServerConfig, WatchdogConfig } from './types';

export interface NodeProbeOutcome {
  serverId: string;
  telegramOk: boolean;
  googleOk: boolean;
  latencyMs: number | null;
}

export type FailoverDecision =
  | {
      action: 'keep';
      consecutiveFailures: 0;
      reason: string;
    }
  | {
      action: 'retry_wait';
      consecutiveFailures: number;
      reason: string;
    }
  | {
      action: 'switch';
      nextServer: VpnServerConfig;
      failedServerId: string;
      reason: string;
    }
  | {
      action: 'disconnect_all_failed';
      failedServerId: string;
      notificationTitle: string;
      notificationBody: string;
    };

export const DEFAULT_WATCHDOG_CONFIG: WatchdogConfig = {
  enabled: true,
  intervalSec: 15,
  failureThreshold: 2,
  maxLatencyMs: 650,
  strategy: 'lowest-ping',
  autoDisconnectOnEmpty: true,
  notifyOnDisconnect: true,
  targets: [
    {
      id: 'telegram',
      name: 'Telegram DC2 / API',
      host: 'api.telegram.org',
      port: 443,
      url: 'https://api.telegram.org',
      enabled: true,
      required: true,
    },
    {
      id: 'google',
      name: 'Google 204',
      host: 'www.google.com',
      port: 443,
      url: 'https://www.google.com/generate_204',
      enabled: true,
      required: true,
    },
    {
      id: 'cloudflare',
      name: 'Cloudflare DNS',
      host: '1.1.1.1',
      port: 443,
      url: 'https://1.1.1.1/cdn-cgi/trace',
      enabled: false,
      required: false,
    },
  ],
};

export function isProbeHealthy(probe: NodeProbeOutcome, config: WatchdogConfig): boolean {
  const tgTarget = config.targets.find((t) => t.id === 'telegram');
  const googleTarget = config.targets.find((t) => t.id === 'google');

  if (tgTarget?.enabled && !probe.telegramOk) return false;
  if (googleTarget?.enabled && !probe.googleOk) return false;
  if (probe.latencyMs === null || probe.latencyMs > config.maxLatencyMs) return false;

  return true;
}

export function selectNextWorkingServer(
  servers: VpnServerConfig[],
  excludeIds: Set<string>,
  strategy: 'lowest-ping' | 'sequential',
  currentIndex: number,
  maxLatencyMs = 650
): VpnServerConfig | null {
  const candidates = servers.filter((server) => {
    if (excludeIds.has(server.id)) return false;
    if (server.status === 'failed') return false;
    if (server.telegramOk === false || server.googleOk === false) return false;
    if (server.latencyMs !== null && server.latencyMs > maxLatencyMs) return false;
    return true;
  });

  if (candidates.length === 0) {
    return null;
  }

  if (strategy === 'lowest-ping') {
    return [...candidates].sort((a, b) => {
      const latA = a.latencyMs ?? 9999;
      const latB = b.latencyMs ?? 9999;
      return latA - latB;
    })[0];
  }

  // Sequential wrap-around search starting right after currentIndex
  for (let offset = 1; offset <= servers.length; offset++) {
    const candidate = servers[(currentIndex + offset) % servers.length];
    if (candidates.some((c) => c.id === candidate.id)) {
      return candidate;
    }
  }

  return candidates[0];
}

export function computeFailoverDecision(params: {
  activeServer: VpnServerConfig;
  probe: NodeProbeOutcome;
  consecutiveFailures: number;
  servers: VpnServerConfig[];
  triedFailedIds: Set<string>;
  config: WatchdogConfig;
}): FailoverDecision {
  const { activeServer, probe, consecutiveFailures, servers, triedFailedIds, config } = params;

  if (isProbeHealthy(probe, config)) {
    return {
      action: 'keep',
      consecutiveFailures: 0,
      reason: `Узел «${activeServer.name}» отвечает штатно (${probe.latencyMs} мс, Telegram и Google доступны)`,
    };
  }

  const nextFailures = consecutiveFailures + 1;
  if (nextFailures < config.failureThreshold) {
    return {
      action: 'retry_wait',
      consecutiveFailures: nextFailures,
      reason: `Сбой проверки (${nextFailures}/${config.failureThreshold}) на узле «${activeServer.name}» — повторная проверка`,
    };
  }

  const excluded = new Set(triedFailedIds);
  excluded.add(activeServer.id);

  const currentIdx = servers.findIndex((s) => s.id === activeServer.id);
  const nextServer = selectNextWorkingServer(
    servers,
    excluded,
    config.strategy,
    currentIdx >= 0 ? currentIdx : 0,
    config.maxLatencyMs
  );

  if (nextServer) {
    const failedReason = !probe.telegramOk && !probe.googleOk
      ? 'Telegram и Google не отвечают'
      : !probe.telegramOk
      ? 'Telegram не отвечает'
      : !probe.googleOk
      ? 'Google не отвечает'
      : `превышен лимит задержки (${probe.latencyMs ?? 'таймаут'} мс > ${config.maxLatencyMs} мс)`;

    return {
      action: 'switch',
      nextServer,
      failedServerId: activeServer.id,
      reason: `Автопереключение с «${activeServer.name}» (${failedReason}) на рабочий узел «${nextServer.name}» (${nextServer.latencyMs ?? '—'} мс)`,
    };
  }

  return {
    action: 'disconnect_all_failed',
    failedServerId: activeServer.id,
    notificationTitle: 'Рабочие VPN-конфиги не найдены — VPN отключён',
    notificationBody:
      'Проверены все доступные серверы подписки: ни один узел не прошёл проверку доступности Telegram и Google. Туннель полностью отключён, чтобы не блокировать интернет.',
  };
}
