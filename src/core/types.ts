export type VpnProtocol =
  | 'VLESS'
  | 'VMess'
  | 'Trojan'
  | 'Shadowsocks'
  | 'Hysteria2'
  | 'AmneziaWG';

export type ServerStatus = 'healthy' | 'degraded' | 'failed' | 'untested';

export interface VpnServerConfig {
  id: string;
  name: string;
  protocol: VpnProtocol;
  transport: string;
  host: string;
  port: number;
  countryCode: string;
  countryName: string;
  subscriptionId: string;
  subscriptionName: string;
  rawUri: string;
  status: ServerStatus;
  latencyMs: number | null;
  telegramOk: boolean | null;
  googleOk: boolean | null;
  lastCheckedAt: string | null;
}

export interface SubscriptionSource {
  id: string;
  name: string;
  url: string;
  updatedAt: string;
  serverCount: number;
}

export type AppCategory =
  | 'Госуслуги и госструктуры'
  | 'Банки и финансы'
  | 'Маркетплейсы и сервисы'
  | 'Экосистемы и соцсети'
  | 'Связь и транспорт'
  | 'Пользовательские';

export interface RussianAppEntry {
  id: string;
  name: string;
  packageId: string;
  desktopProcess: string;
  category: AppCategory;
  bypassVpn: boolean;
  autoDetected: boolean;
  detectionReason: string;
}

export type DomainRuleType = 'tld' | 'geosite' | 'geoip' | 'domain' | 'keyword';

export interface DomainRule {
  id: string;
  pattern: string;
  type: DomainRuleType;
  category: string;
  action: 'direct' | 'proxy';
  enabled: boolean;
  description: string;
}

export interface RouteEvaluationResult {
  input: string;
  normalized: string;
  decision: 'direct' | 'proxy';
  matchedRule: string;
  reason: string;
}

export interface ProbeTarget {
  id: string;
  name: string;
  host: string;
  port: number;
  url: string;
  enabled: boolean;
  required: boolean;
}

export interface WatchdogConfig {
  enabled: boolean;
  intervalSec: number;
  failureThreshold: number;
  maxLatencyMs: number;
  strategy: 'lowest-ping' | 'sequential';
  autoDisconnectOnEmpty: boolean;
  notifyOnDisconnect: boolean;
  targets: ProbeTarget[];
}

export interface WatchdogEvent {
  id: string;
  timestamp: string;
  level: 'info' | 'warning' | 'error' | 'success';
  message: string;
  serverName?: string;
}

export type ConnectionState =
  | 'disconnected'
  | 'connecting'
  | 'connected'
  | 'switching'
  | 'failed_cutoff';

export type ActiveTab =
  | 'servers'
  | 'ru-apps'
  | 'ru-sites'
  | 'watchdog'
  | 'export';
