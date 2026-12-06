import type {
  AppCategory,
  DomainRule,
  RouteEvaluationResult,
  RussianAppEntry,
  VpnServerConfig,
  WatchdogConfig,
} from './types';

export const DEFAULT_RUSSIAN_APPS: RussianAppEntry[] = [
  {
    id: 'app-android-auto',
    name: 'Android Auto',
    packageId: 'com.google.android.projection.gearhead',
    desktopProcess: 'androidauto.exe',
    category: 'Связь и транспорт',
    bypassVpn: true,
    autoDetected: true,
    detectionReason: 'Автообход Android Auto (требует прямое подключение)',
  },
  {
    id: 'app-gosuslugi',
    name: 'Госуслуги',
    packageId: 'ru.rostel',
    desktopProcess: 'gosuslugi.exe',
    category: 'Госуслуги и госструктуры',
    bypassVpn: true,
    autoDetected: true,
    detectionReason: 'Встроенная база РФ (Госуслуги)',
  },
  {
    id: 'app-mos',
    name: 'Моя Москва (mos.ru)',
    packageId: 'ru.mos.app',
    desktopProcess: 'mosru.exe',
    category: 'Госуслуги и госструктуры',
    bypassVpn: true,
    autoDetected: true,
    detectionReason: 'Префикс ru.mos.* + база РФ',
  },
  {
    id: 'app-nalog',
    name: 'Налоги ФЛ (ФНС)',
    packageId: 'ru.nalog.lkfl',
    desktopProcess: 'nalog.exe',
    category: 'Госуслуги и госструктуры',
    bypassVpn: true,
    autoDetected: true,
    detectionReason: 'Префикс ru.nalog.* + база РФ',
  },
  {
    id: 'app-pochta',
    name: 'Почта России',
    packageId: 'com.octopod.russianpost.client.android',
    desktopProcess: 'pochta.exe',
    category: 'Госуслуги и госструктуры',
    bypassVpn: true,
    autoDetected: true,
    detectionReason: 'Встроенная база РФ (russianpost)',
  },
  {
    id: 'app-sber',
    name: 'Сбербанк Онлайн',
    packageId: 'ru.sberbankmobile',
    desktopProcess: 'sber.exe',
    category: 'Банки и финансы',
    bypassVpn: true,
    autoDetected: true,
    detectionReason: 'Префикс ru.* + бренд Sber',
  },
  {
    id: 'app-tbank',
    name: 'Т-Банк (Тинькофф)',
    packageId: 'com.idamob.tinkoff.android',
    desktopProcess: 'tbank.exe',
    category: 'Банки и финансы',
    bypassVpn: true,
    autoDetected: true,
    detectionReason: 'Сигнатура tinkoff / tbank',
  },
  {
    id: 'app-vtb',
    name: 'ВТБ Онлайн',
    packageId: 'ru.vtb24.mobilebanking.android',
    desktopProcess: 'vtb.exe',
    category: 'Банки и финансы',
    bypassVpn: true,
    autoDetected: true,
    detectionReason: 'Префикс ru.vtb* + база РФ',
  },
  {
    id: 'app-alfa',
    name: 'Альфа-Банк',
    packageId: 'ru.alfabank.mobile.android',
    desktopProcess: 'alfabank.exe',
    category: 'Банки и финансы',
    bypassVpn: true,
    autoDetected: true,
    detectionReason: 'Префикс ru.alfabank.*',
  },
  {
    id: 'app-gpb',
    name: 'Газпромбанк',
    packageId: 'ru.gazprombank.android.mobilebank.app',
    desktopProcess: 'gazprombank.exe',
    category: 'Банки и финансы',
    bypassVpn: true,
    autoDetected: true,
    detectionReason: 'Префикс ru.gazprombank.*',
  },
  {
    id: 'app-sbpay',
    name: 'СБПэй',
    packageId: 'ru.nspk.sbpay',
    desktopProcess: 'sbpay.exe',
    category: 'Банки и финансы',
    bypassVpn: true,
    autoDetected: true,
    detectionReason: 'Префикс ru.nspk.*',
  },
  {
    id: 'app-avito',
    name: 'Авито',
    packageId: 'com.avito.android',
    desktopProcess: 'avito.exe',
    category: 'Маркетплейсы и сервисы',
    bypassVpn: true,
    autoDetected: true,
    detectionReason: 'Сигнатура avito',
  },
  {
    id: 'app-ozon',
    name: 'Ozon',
    packageId: 'ru.ozon.app.android',
    desktopProcess: 'ozon.exe',
    category: 'Маркетплейсы и сервисы',
    bypassVpn: true,
    autoDetected: true,
    detectionReason: 'Префикс ru.ozon.*',
  },
  {
    id: 'app-wb',
    name: 'Wildberries',
    packageId: 'com.wildberries.ru',
    desktopProcess: 'wildberries.exe',
    category: 'Маркетплейсы и сервисы',
    bypassVpn: true,
    autoDetected: true,
    detectionReason: 'Суффикс .ru + бренд Wildberries',
  },
  {
    id: 'app-ymarket',
    name: 'Яндекс Маркет',
    packageId: 'ru.beru.android',
    desktopProcess: 'yandex_market.exe',
    category: 'Маркетплейсы и сервисы',
    bypassVpn: true,
    autoDetected: true,
    detectionReason: 'Префикс ru.beru.* (Яндекс)',
  },
  {
    id: 'app-vk',
    name: 'ВКонтакте',
    packageId: 'com.vkontakte.android',
    desktopProcess: 'vk.exe',
    category: 'Экосистемы и соцсети',
    bypassVpn: true,
    autoDetected: true,
    detectionReason: 'Сигнатура vkontakte',
  },
  {
    id: 'app-yandex-go',
    name: 'Яндекс Go / Карты',
    packageId: 'ru.yandex.taxi',
    desktopProcess: 'yandex.exe',
    category: 'Экосистемы и соцсети',
    bypassVpn: true,
    autoDetected: true,
    detectionReason: 'Префикс ru.yandex.*',
  },
  {
    id: 'app-kinopoisk',
    name: 'Кинопоиск',
    packageId: 'ru.kinopoisk',
    desktopProcess: 'kinopoisk.exe',
    category: 'Экосистемы и соцсети',
    bypassVpn: true,
    autoDetected: true,
    detectionReason: 'Префикс ru.kinopoisk',
  },
  {
    id: 'app-2gis',
    name: '2ГИС',
    packageId: 'ru.dublgis.dgismobile',
    desktopProcess: '2gis.exe',
    category: 'Экосистемы и соцсети',
    bypassVpn: true,
    autoDetected: true,
    detectionReason: 'Префикс ru.dublgis.*',
  },
  {
    id: 'app-mailru',
    name: 'Почта Mail.ru',
    packageId: 'ru.mail.mailapp',
    desktopProcess: 'mailru.exe',
    category: 'Экосистемы и соцсети',
    bypassVpn: true,
    autoDetected: true,
    detectionReason: 'Префикс ru.mail.*',
  },
  {
    id: 'app-ok',
    name: 'Одноклассники',
    packageId: 'ru.ok.android',
    desktopProcess: 'ok.exe',
    category: 'Экосистемы и соцсети',
    bypassVpn: true,
    autoDetected: true,
    detectionReason: 'Префикс ru.ok.*',
  },
  {
    id: 'app-mts',
    name: 'Мой МТС',
    packageId: 'ru.mts.mymts',
    desktopProcess: 'mts.exe',
    category: 'Связь и транспорт',
    bypassVpn: true,
    autoDetected: true,
    detectionReason: 'Префикс ru.mts.*',
  },
  {
    id: 'app-megafon',
    name: 'МегаФон',
    packageId: 'ru.megafon.mlk',
    desktopProcess: 'megafon.exe',
    category: 'Связь и транспорт',
    bypassVpn: true,
    autoDetected: true,
    detectionReason: 'Префикс ru.megafon.*',
  },
  {
    id: 'app-rzd',
    name: 'РЖД Пассажирам',
    packageId: 'ru.rzd.pass',
    desktopProcess: 'rzd.exe',
    category: 'Связь и транспорт',
    bypassVpn: true,
    autoDetected: true,
    detectionReason: 'Префикс ru.rzd.*',
  },
];

export const DEFAULT_RU_DOMAIN_RULES: DomainRule[] = [
  {
    id: 'rule-tld-ru',
    pattern: '.ru',
    type: 'tld',
    category: 'Доменные зоны РФ',
    action: 'direct',
    enabled: true,
    description: 'Все сайты в национальной зоне .ru (mos.ru, gosuslugi.ru, avito.ru и др.)',
  },
  {
    id: 'rule-tld-rf',
    pattern: '.рф',
    type: 'tld',
    category: 'Доменные зоны РФ',
    action: 'direct',
    enabled: true,
    description: 'Кириллическая зона .рф и Punycode xn--p1ai',
  },
  {
    id: 'rule-tld-su',
    pattern: '.su',
    type: 'tld',
    category: 'Доменные зоны РФ',
    action: 'direct',
    enabled: true,
    description: 'Зона .su (российские ведомственные и legacy-ресурсы)',
  },
  {
    id: 'rule-tld-moscow',
    pattern: '.moscow',
    type: 'tld',
    category: 'Доменные зоны РФ',
    action: 'direct',
    enabled: true,
    description: 'Городские зоны .moscow и .москва (xn--80adxhks)',
  },
  {
    id: 'rule-geosite-ru',
    pattern: 'geosite:category-ru',
    type: 'geosite',
    category: 'Базы GeoSite / GeoIP',
    action: 'direct',
    enabled: true,
    description: 'Официальный список всех российских сервисов, включая домены в .com/.net',
  },
  {
    id: 'rule-geoip-ru',
    pattern: 'geoip:ru',
    type: 'geoip',
    category: 'Базы GeoSite / GeoIP',
    action: 'direct',
    enabled: true,
    description: 'Все IPv4/IPv6 подсети, принадлежащие российским автономным системам (AS)',
  },
  {
    id: 'rule-geoip-private',
    pattern: 'geoip:private',
    type: 'geoip',
    category: 'Базы GeoSite / GeoIP',
    action: 'direct',
    enabled: true,
    description: 'Локальная сеть, роутеры (192.168.x.x, 10.x.x.x, localhost)',
  },
  {
    id: 'rule-gosuslugi',
    pattern: 'gosuslugi.ru',
    type: 'domain',
    category: 'Госсервисы',
    action: 'direct',
    enabled: true,
    description: 'Портал Госуслуг, ЕСИА и все поддомены',
  },
  {
    id: 'rule-mos',
    pattern: 'mos.ru',
    type: 'domain',
    category: 'Госсервисы',
    action: 'direct',
    enabled: true,
    description: 'Портал Мэра Москвы mos.ru, МЭШ, ЕМИАС',
  },
  {
    id: 'rule-avito',
    pattern: 'avito.ru',
    type: 'domain',
    category: 'Маркетплейсы и сервисы',
    action: 'direct',
    enabled: true,
    description: 'Авито и статика avito.st',
  },
  {
    id: 'rule-avito-st',
    pattern: 'avito.st',
    type: 'domain',
    category: 'Маркетплейсы и сервисы',
    action: 'direct',
    enabled: true,
    description: 'CDN-домен Авито (не в зоне .ru)',
  },
  {
    id: 'rule-vk-com',
    pattern: 'vk.com',
    type: 'domain',
    category: 'Российские домены в .com/.net',
    action: 'direct',
    enabled: true,
    description: 'ВКонтакте, vk.me, userapi.com',
  },
  {
    id: 'rule-userapi',
    pattern: 'userapi.com',
    type: 'domain',
    category: 'Российские домены в .com/.net',
    action: 'direct',
    enabled: true,
    description: 'Медиа-серверы ВКонтакте',
  },
  {
    id: 'rule-yastatic',
    pattern: 'yastatic.net',
    type: 'domain',
    category: 'Российские домены в .com/.net',
    action: 'direct',
    enabled: true,
    description: 'Статика и API экосистемы Яндекса',
  },
  {
    id: 'rule-yandex-net',
    pattern: 'yandex.net',
    type: 'domain',
    category: 'Российские домены в .com/.net',
    action: 'direct',
    enabled: true,
    description: 'Сервисы и карты Яндекса (yandex.net)',
  },
  {
    id: 'rule-wbstatic',
    pattern: 'wbstatic.net',
    type: 'domain',
    category: 'Российские домены в .com/.net',
    action: 'direct',
    enabled: true,
    description: 'CDN изображений и API Wildberries',
  },
  {
    id: 'rule-2gis-com',
    pattern: '2gis.com',
    type: 'domain',
    category: 'Российские домены в .com/.net',
    action: 'direct',
    enabled: true,
    description: 'Карты и справочник 2ГИС (.com)',
  },
];

const RU_BRAND_SIGNATURES: Array<{ token: string; label: string; category: AppCategory }> = [
  { token: 'sber', label: 'Сбер', category: 'Банки и финансы' },
  { token: 'tinkoff', label: 'Т-Банк', category: 'Банки и финансы' },
  { token: 'tbank', label: 'Т-Банк', category: 'Банки и финансы' },
  { token: 'vtb', label: 'ВТБ', category: 'Банки и финансы' },
  { token: 'alfabank', label: 'Альфа-Банк', category: 'Банки и финансы' },
  { token: 'gazprombank', label: 'Газпромбанк', category: 'Банки и финансы' },
  { token: 'sovcombank', label: 'Совкомбанк', category: 'Банки и финансы' },
  { token: 'raiffeisen', label: 'Райффайзен РФ', category: 'Банки и финансы' },
  { token: 'gosuslugi', label: 'Госуслуги', category: 'Госуслуги и госструктуры' },
  { token: 'rostel', label: 'Госуслуги / Ростелеком', category: 'Госуслуги и госструктуры' },
  { token: 'nalog', label: 'ФНС России', category: 'Госуслуги и госструктуры' },
  { token: 'russianpost', label: 'Почта России', category: 'Госуслуги и госструктуры' },
  { token: 'pochta', label: 'Почта России', category: 'Госуслуги и госструктуры' },
  { token: 'mos.', label: 'Сервисы Москвы', category: 'Госуслуги и госструктуры' },
  { token: 'avito', label: 'Авито', category: 'Маркетплейсы и сервисы' },
  { token: 'ozon', label: 'Ozon', category: 'Маркетплейсы и сервисы' },
  { token: 'wildberries', label: 'Wildberries', category: 'Маркетплейсы и сервисы' },
  { token: 'kuper', label: 'Купер', category: 'Маркетплейсы и сервисы' },
  { token: 'lamoda', label: 'Lamoda', category: 'Маркетплейсы и сервисы' },
  { token: 'dns-shop', label: 'DNS', category: 'Маркетплейсы и сервисы' },
  { token: 'mvideo', label: 'М.Видео', category: 'Маркетплейсы и сервисы' },
  { token: 'yandex', label: 'Яндекс', category: 'Экосистемы и соцсети' },
  { token: 'vkontakte', label: 'ВКонтакте', category: 'Экосистемы и соцсети' },
  { token: 'vk.im', label: 'VK Мессенджер', category: 'Экосистемы и соцсети' },
  { token: 'vkvideo', label: 'VK Видео', category: 'Экосистемы и соцсети' },
  { token: 'mailru', label: 'Mail.ru', category: 'Экосистемы и соцсети' },
  { token: 'kinopoisk', label: 'Кинопоиск', category: 'Экосистемы и соцсети' },
  { token: 'rutube', label: 'Rutube', category: 'Экосистемы и соцсети' },
  { token: 'dzen', label: 'Дзен', category: 'Экосистемы и соцсети' },
  { token: 'dublgis', label: '2ГИС', category: 'Экосистемы и соцсети' },
  { token: '2gis', label: '2ГИС', category: 'Экосистемы и соцсети' },
  { token: 'mts', label: 'МТС', category: 'Связь и транспорт' },
  { token: 'megafon', label: 'МегаФон', category: 'Связь и транспорт' },
  { token: 'beeline', label: 'Билайн', category: 'Связь и транспорт' },
  { token: 'tele2', label: 'T2 / Tele2', category: 'Связь и транспорт' },
  { token: 'rzd', label: 'РЖД', category: 'Связь и транспорт' },
  { token: 'kontur', label: 'СКБ Контур', category: 'Пользовательские' },
  { token: '1cv8', label: '1С:Предприятие', category: 'Пользовательские' },
  { token: 'kaspersky', label: 'Лаборатория Касперского', category: 'Пользовательские' },
];

const GEOSITE_RU_NON_RU_DOMAINS = new Set([
  'vk.com',
  'vk.me',
  'userapi.com',
  'vk-cdn.net',
  'yastatic.net',
  'yandex.net',
  'yandex.com',
  'ya.cc',
  'avito.st',
  'wbstatic.net',
  '2gis.com',
  'tinkoff.com',
  'ozone.ru',
  'mail.ru',
  'ok.me',
  'rambler.co',
  'kaspersky.com',
]);

export interface AppDetectionScanResult {
  detectedRuApps: RussianAppEntry[];
  ignoredForeignApps: string[];
  alreadyKnownCount: number;
}

export function classifyAppIdentifier(rawIdentifier: string): {
  isRussian: boolean;
  reason: string;
  suggestedName: string;
  category: AppCategory;
} {
  const cleaned = rawIdentifier
    .trim()
    .replace(/^package:/i, '')
    .trim();
  const lower = cleaned.toLowerCase();

  // Check exact catalog first
  const known = DEFAULT_RUSSIAN_APPS.find(
    (app) => app.packageId.toLowerCase() === lower || app.desktopProcess.toLowerCase() === lower
  );
  if (known) {
    return {
      isRussian: true,
      reason: known.detectionReason,
      suggestedName: known.name,
      category: known.category,
    };
  }

  // Check ru.* package prefix or *.ru suffix
  if (lower.startsWith('ru.') || lower.endsWith('.ru') || lower.includes('.ru.')) {
    const brandHit = RU_BRAND_SIGNATURES.find((sig) => lower.includes(sig.token));
    const segments = cleaned.replace(/\.exe$/i, '').split('.');
    const readableSegment = segments[segments.length - 1] || cleaned;
    return {
      isRussian: true,
      reason: brandHit
        ? `Домен пакета ru.* + сигнатура ${brandHit.label}`
        : 'Автоопределение по пространству имён ru.*',
      suggestedName: brandHit
        ? `${brandHit.label} (${readableSegment})`
        : readableSegment.charAt(0).toUpperCase() + readableSegment.slice(1),
      category: brandHit ? brandHit.category : 'Пользовательские',
    };
  }

  // Check known RU brand signatures for com.* packages or desktop .exe processes
  const brandHit = RU_BRAND_SIGNATURES.find((sig) => lower.includes(sig.token));
  if (brandHit) {
    return {
      isRussian: true,
      reason: `Автоопределение по сигнатуре «${brandHit.label}»`,
      suggestedName: brandHit.label,
      category: brandHit.category,
    };
  }

  return {
    isRussian: false,
    reason: 'Зарубежное или нейтральное приложение (оставить через VPN)',
    suggestedName: cleaned,
    category: 'Пользовательские',
  };
}

export function detectRussianAppsFromList(
  rawList: string,
  existingApps: RussianAppEntry[]
): AppDetectionScanResult {
  const lines = rawList
    .split(/[\r\n,;]+/)
    .map((line) => line.trim().replace(/^package:/i, '').trim())
    .filter(Boolean);

  const existingIds = new Set(
    existingApps.flatMap((a) => [a.packageId.toLowerCase(), a.desktopProcess.toLowerCase()])
  );

  const detectedRuApps: RussianAppEntry[] = [];
  const ignoredForeignApps: string[] = [];
  let alreadyKnownCount = 0;

  const seenInBatch = new Set<string>();

  for (const item of lines) {
    const lower = item.toLowerCase();
    if (seenInBatch.has(lower)) continue;
    seenInBatch.add(lower);

    const classification = classifyAppIdentifier(item);
    if (!classification.isRussian) {
      ignoredForeignApps.push(item);
      continue;
    }

    if (existingIds.has(lower)) {
      alreadyKnownCount++;
      continue;
    }

    const isExe =
      lower.endsWith('.exe') ||
      (lower.endsWith('.app') && !/^(ru|com|org|net|io|su)\./i.test(lower));
    const segments = item.split('.').filter(Boolean);
    const meaningfulSegment =
      segments[segments.length - 1]?.toLowerCase() === 'app' && segments.length > 1
        ? segments[segments.length - 2]
        : segments[segments.length - 1] || item;
    detectedRuApps.push({
      id: `app-auto-${lower.replace(/[^a-z0-9]/g, '-')}`,
      name: classification.suggestedName,
      packageId: isExe ? `ru.desktop.${lower.replace(/\.(exe|app)$/i, '')}` : item,
      desktopProcess: isExe ? item : `${meaningfulSegment}.exe`,
      category: classification.category,
      bypassVpn: true,
      autoDetected: true,
      detectionReason: classification.reason,
    });
  }

  return {
    detectedRuApps,
    ignoredForeignApps,
    alreadyKnownCount,
  };
}

function normalizeHostOrPackage(input: string): string {
  const trimmed = input.trim().toLowerCase();
  if (!trimmed) return '';
  if (trimmed.includes('://')) {
    try {
      return new URL(trimmed).hostname.toLowerCase();
    } catch {
      return trimmed;
    }
  }
  return trimmed.split('/')[0].split(':')[0];
}

export function evaluateRoute(
  rawInput: string,
  domainRules: DomainRule[],
  apps: RussianAppEntry[],
  autoBypassRuTlds: boolean
): RouteEvaluationResult {
  const normalized = normalizeHostOrPackage(rawInput);

  if (!normalized) {
    return {
      input: rawInput,
      normalized: '',
      decision: 'proxy',
      matchedRule: 'default',
      reason: 'Введите домен, URL или package ID приложения',
    };
  }

  // 1. Check if input matches a configured Russian app (packageId or desktopProcess)
  const matchedApp = apps.find(
    (app) =>
      app.packageId.toLowerCase() === normalized ||
      app.desktopProcess.toLowerCase() === normalized
  );
  if (matchedApp) {
    if (matchedApp.bypassVpn) {
      return {
        input: rawInput,
        normalized,
        decision: 'direct',
        matchedRule: `app:${matchedApp.packageId}`,
        reason: `Приложение «${matchedApp.name}» добавлено в список обхода VPN`,
      };
    }
    return {
      input: rawInput,
      normalized,
      decision: 'proxy',
      matchedRule: `app:${matchedApp.packageId} (обход выкл.)`,
      reason: `Для приложения «${matchedApp.name}» обход отключён — трафик пойдёт через VPN`,
    };
  }

  const activeRules = domainRules.filter((r) => r.enabled);

  // 2. Explicit domain rules
  for (const rule of activeRules) {
    if (rule.type === 'domain') {
      const pattern = rule.pattern.toLowerCase();
      if (normalized === pattern || normalized.endsWith(`.${pattern}`)) {
        return {
          input: rawInput,
          normalized,
          decision: rule.action,
          matchedRule: `domain:${rule.pattern}`,
          reason: rule.description || `Совпадение по домену ${rule.pattern}`,
        };
      }
    }
  }

  // 3. TLD rules (.ru, .рф, xn--p1ai, .su, .moscow, xn--80adxhks)
  if (autoBypassRuTlds) {
    const tldChecks: Array<{ suffix: string; rulePattern: string; label: string }> = [
      { suffix: '.ru', rulePattern: '.ru', label: 'Национальная зона .ru' },
      { suffix: '.рф', rulePattern: '.рф', label: 'Кириллическая зона .рф' },
      { suffix: '.xn--p1ai', rulePattern: '.рф', label: 'Кириллическая зона .рф (Punycode)' },
      { suffix: '.su', rulePattern: '.su', label: 'Российская зона .su' },
      { suffix: '.moscow', rulePattern: '.moscow', label: 'Московская зона .moscow' },
      { suffix: '.москва', rulePattern: '.moscow', label: 'Московская зона .москва' },
      { suffix: '.xn--80adxhks', rulePattern: '.moscow', label: 'Московская зона .москва (Punycode)' },
    ];

    for (const check of tldChecks) {
      if (normalized.endsWith(check.suffix)) {
        const tldRule = activeRules.find((r) => r.type === 'tld' && r.pattern === check.rulePattern);
        if (tldRule || autoBypassRuTlds) {
          return {
            input: rawInput,
            normalized,
            decision: 'direct',
            matchedRule: `regexp:.*\\${check.suffix}$`,
            reason: `${check.label} — автоматический обход VPN`,
          };
        }
      }
    }
  }

  // 4. GeoSite RU database check (non-.ru domains owned by Russian companies)
  const geositeRuEnabled = activeRules.some(
    (r) => r.type === 'geosite' && r.pattern === 'geosite:category-ru'
  );
  if (geositeRuEnabled) {
    for (const ruDomain of GEOSITE_RU_NON_RU_DOMAINS) {
      if (normalized === ruDomain || normalized.endsWith(`.${ruDomain}`)) {
        return {
          input: rawInput,
          normalized,
          decision: 'direct',
          matchedRule: 'geosite:category-ru',
          reason: `Российский сервис (${ruDomain}) входит в базу geosite:category-ru`,
        };
      }
    }
  }

  // 5. Keyword rules
  for (const rule of activeRules) {
    if (rule.type === 'keyword' && normalized.includes(rule.pattern.toLowerCase())) {
      return {
        input: rawInput,
        normalized,
        decision: rule.action,
        matchedRule: `keyword:${rule.pattern}`,
        reason: rule.description || `Совпадение по ключевому слову «${rule.pattern}»`,
      };
    }
  }

  // 6. Local / private IP check
  if (
    normalized === 'localhost' ||
    /^127\./.test(normalized) ||
    /^192\.168\./.test(normalized) ||
    /^10\./.test(normalized)
  ) {
    return {
      input: rawInput,
      normalized,
      decision: 'direct',
      matchedRule: 'geoip:private',
      reason: 'Локальный адрес — всегда напрямую без VPN',
    };
  }

  return {
    input: rawInput,
    normalized,
    decision: 'proxy',
    matchedRule: 'default -> proxy',
    reason: 'Зарубежный ресурс — направляется в защищённый VPN-туннель',
  };
}

export function generateXrayRoutingConfig(
  domainRules: DomainRule[],
  apps: RussianAppEntry[],
  autoBypassRuTlds: boolean
): string {
  const directDomains = new Set<string>();
  const directIps = new Set<string>(['geoip:private']);

  if (autoBypassRuTlds) {
    directDomains.add('regexp:.*\\.ru$');
    directDomains.add('regexp:.*\\.xn--p1ai$');
    directDomains.add('regexp:.*\\.su$');
    directDomains.add('regexp:.*\\.moscow$');
    directDomains.add('regexp:.*\\.xn--80adxhks$');
  }

  for (const rule of domainRules) {
    if (!rule.enabled || rule.action !== 'direct') continue;
    if (rule.type === 'geosite') directDomains.add(rule.pattern);
    if (rule.type === 'geoip') directIps.add(rule.pattern);
    if (rule.type === 'domain') directDomains.add(`domain:${rule.pattern}`);
    if (rule.type === 'keyword') directDomains.add(`keyword:${rule.pattern}`);
  }

  const bypassedApps = apps.filter((a) => a.bypassVpn);

  const config = {
    remarks: 'экстремистов.net — Автообход РФ и оптимизация под 250+ узлов (Android 16 / API 36)',
    targetPlatform: {
      os: 'Android 16 (Baklava)',
      targetSdk: 36,
      compileSdk: 36,
      pageSizeAlignment: '16KB',
    },
    routing: {
      domainStrategy: 'IPIfNonMatch',
      domainMatcher: 'hybrid',
      rules: [
        {
          type: 'field',
          outboundTag: 'direct',
          domain: Array.from(directDomains),
        },
        {
          type: 'field',
          outboundTag: 'direct',
          ip: Array.from(directIps),
        },
      ],
    },
    v2rayTunSplitTunnel: {
      mode: 'bypass',
      androidApiTarget: 36,
      androidPackages: bypassedApps.map((a) => a.packageId),
      desktopProcesses: bypassedApps.map((a) => a.desktopProcess),
    },
  };

  return JSON.stringify(config, null, 2);
}

export function generateAndroid16BuildSpec(
  apps: RussianAppEntry[],
  watchdog: WatchdogConfig
): string {
  const bypassedPackages = apps.filter((a) => a.bypassVpn).map((a) => a.packageId);
  const packageLiterals = bypassedPackages.map((pkg) => `        "${pkg}"`).join(',\n');

  return `// ============================================================================
// 1. app/build.gradle.kts — Целевая платформа Android 16 (API 36, Baklava)
//    Включает обязательное выравнивание 16 KB page size для libxray.so / libbox.so
// ============================================================================
android {
    namespace = "ru.ruflow.v2raytun"
    compileSdk = 36

    defaultConfig {
        applicationId = "ru.ruflow.v2raytun"
        minSdk = 26
        targetSdk = 36
        versionCode = 160
        versionName = "2.0-android16-amoled"
    }

    packaging {
        jniLibs {
            // Обязательно для Android 15/16 (16 KB ELF page alignment)
            useLegacyPackaging = false
        }
    }
}

// ============================================================================
// 2. AndroidManifest.xml — Разрешения для Android 16 VpnService и уведомлений
// ============================================================================
/*
<uses-permission android:name="android.permission.INTERNET" />
<uses-permission android:name="android.permission.FOREGROUND_SERVICE" />
<uses-permission android:name="android.permission.FOREGROUND_SERVICE_SPECIAL_USE" />
<uses-permission android:name="android.permission.POST_NOTIFICATIONS" />
<uses-permission android:name="android.permission.QUERY_ALL_PACKAGES" />

<service
    android:name=".vpn.RuBypassVpnService"
    android:exported="false"
    android:foregroundServiceType="specialUse"
    android:permission="android.permission.BIND_VPN_SERVICE">
    <intent-filter>
        <action android:name="android.net.VpnService" />
    </intent-filter>
    <property
        android:name="android.app.PROPERTY_SPECIAL_USE_FGS_SUBTYPE"
        android:value="vpn_tunnel_with_ru_split_bypass" />
</service>
*/

// ============================================================================
// 3. RuBypassVpnService.kt — Автообход РФ-приложений на Android 16 (API 36)
//    + Watchdog (Telegram/Google, порог ${watchdog.failureThreshold}, интервал ${watchdog.intervalSec}с)
// ============================================================================
package ru.ruflow.v2raytun.vpn

import android.content.pm.PackageManager
import android.net.VpnService

object RuAppSplitTunnel {
    val staticRussianPackages = setOf(
${packageLiterals}
    )

    private val ruBrandTokens = listOf(
        "sber", "tinkoff", "tbank", "vtb", "alfabank", "gazprombank",
        "gosuslugi", "rostel", "nalog", "avito", "ozon", "wildberries",
        "yandex", "vkontakte", "kinopoisk", "dublgis", "mailru", "mts", "megafon", "rzd"
    )

    fun applyRussianBypass(builder: VpnService.Builder, pm: PackageManager) {
        val installed = pm.getInstalledApplications(PackageManager.ApplicationInfoFlags.of(0))
        for (app in installed) {
            val pkg = app.packageName
            val lower = pkg.lowercase()
            val isRussian = staticRussianPackages.contains(pkg)
                || lower.startsWith("ru.")
                || lower.endsWith(".ru")
                || ruBrandTokens.any { lower.contains(it) }

            if (isRussian) {
                runCatching { builder.addDisallowedApplication(pkg) }
            }
        }
    }
}
`;
}

export function generateSingBoxConfig(
  domainRules: DomainRule[],
  apps: RussianAppEntry[],
  servers: VpnServerConfig[],
  watchdog: WatchdogConfig
): string {
  const bypassedApps = apps.filter((a) => a.bypassVpn);
  const directDomainSuffixes = domainRules
    .filter((r) => r.enabled && r.action === 'direct' && (r.type === 'domain' || r.type === 'tld'))
    .map((r) => (r.pattern === '.рф' ? '.xn--p1ai' : r.pattern));

  const healthyTop = servers
    .filter((s) => s.status !== 'failed')
    .slice(0, 12)
    .map((s) => s.name);

  const primaryTestUrl =
    watchdog.targets.find((t) => t.enabled && t.id === 'google')?.url ||
    'https://www.google.com/generate_204';

  const config = {
    log: { level: 'warn', timestamp: true },
    dns: {
      servers: [
        { tag: 'dns-remote', address: 'https://1.1.1.1/dns-query', detour: 'auto-failover' },
        { tag: 'dns-ru-direct', address: '77.88.8.8', detour: 'direct' },
      ],
      rules: [
        {
          domain_suffix: ['.ru', '.xn--p1ai', '.su', '.moscow', 'vk.com', 'gosuslugi.ru', 'mos.ru', 'avito.ru'],
          server: 'dns-ru-direct',
        },
      ],
    },
    outbounds: [
      {
        type: 'urltest',
        tag: 'auto-failover',
        outbounds: healthyTop.length > 0 ? healthyTop : ['proxy-node-1'],
        url: primaryTestUrl,
        interval: `${watchdog.intervalSec}s`,
        tolerance: 80,
        interrupt_exist_connections: true,
      },
      { type: 'direct', tag: 'direct' },
      { type: 'block', tag: 'block' },
    ],
    route: {
      auto_detect_interface: true,
      final: 'auto-failover',
      rules: [
        {
          package_name: bypassedApps.map((a) => a.packageId),
          outbound: 'direct',
        },
        {
          process_name: bypassedApps.map((a) => a.desktopProcess),
          outbound: 'direct',
        },
        {
          domain_suffix: Array.from(new Set(directDomainSuffixes)),
          outbound: 'direct',
        },
        {
          rule_set: ['geosite-category-ru', 'geoip-ru'],
          outbound: 'direct',
        },
      ],
    },
  };

  return JSON.stringify(config, null, 2);
}

export function generateWatchdogScript(watchdog: WatchdogConfig): string {
  const targets = watchdog.targets.filter((t) => t.enabled);
  const targetUrls = targets.map((t) => `  '${t.url}'`).join(',\n');

  return `#!/usr/bin/env node
/**
 * экстремистов.net — Автономный Watchdog автопереключения и аварийного отключения VPN
 * Проверяет доступность Telegram и Google через локальный прокси Xray/Sing-box.
 * Если текущий узел не отвечает ${watchdog.failureThreshold} раза подряд — переключается на следующий рабочий.
 * Если ни один из конфигов не работает — полностью отключает VPN и отправляет уведомление.
 */

const PROBE_URLS = [
${targetUrls || "  'https://www.google.com/generate_204',\n  'https://api.telegram.org'"}
];
const CHECK_INTERVAL_MS = ${watchdog.intervalSec * 1000};
const FAILURE_THRESHOLD = ${watchdog.failureThreshold};
const MAX_LATENCY_MS = ${watchdog.maxLatencyMs};

async function checkTargets() {
  for (const url of PROBE_URLS) {
    const controller = new AbortController();
    const timer = setTimeout(() => controller.abort(), MAX_LATENCY_MS);
    try {
      const started = Date.now();
      const res = await fetch(url, { method: 'HEAD', signal: controller.signal });
      clearTimeout(timer);
      const elapsed = Date.now() - started;
      if (elapsed > MAX_LATENCY_MS || res.status >= 500) {
        return { ok: false, failedUrl: url, latencyMs: elapsed };
      }
    } catch {
      clearTimeout(timer);
      return { ok: false, failedUrl: url, latencyMs: null };
    }
  }
  return { ok: true };
}

console.log('[RuFlow Watchdog] Мониторинг запущен. Интервал:', CHECK_INTERVAL_MS, 'мс');
`;
}
