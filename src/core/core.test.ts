import test from 'node:test';
import assert from 'node:assert/strict';
import fs from 'node:fs';
import path from 'node:path';
import { createZipArchive } from './zipBuilder';
import {
  generateLargeSubscription,
  parseProxyUri,
  parseSubscriptionPayload,
} from './configParser';
import {
  DEFAULT_RU_DOMAIN_RULES,
  DEFAULT_RUSSIAN_APPS,
  detectRussianAppsFromList,
  evaluateRoute,
  generateAndroid16BuildSpec,
  generateSingBoxConfig,
  generateXrayRoutingConfig,
} from './ruBypassEngine';
import {
  computeFailoverDecision,
  DEFAULT_WATCHDOG_CONFIG,
  isProbeHealthy,
  selectNextWorkingServer,
} from './failoverEngine';

test('configParser: parses VLESS, VMess, Trojan, Hysteria2, and Base64 subscription payloads', () => {
  const vless = parseProxyUri(
    'vless://uuid-123@nl-01.example.com:443?security=reality&type=tcp#NL%20Amsterdam%20Fast',
    'sub-1',
    'Test Sub',
    1
  );
  assert.ok(vless);
  assert.equal(vless.protocol, 'VLESS');
  assert.equal(vless.countryCode, 'NL');
  assert.equal(vless.host, 'nl-01.example.com');
  assert.equal(vless.port, 443);

  const vmessJson = JSON.stringify({
    add: 'de-01.example.com',
    port: '8443',
    ps: 'DE Frankfurt Node',
    net: 'ws',
    tls: 'tls',
  });
  const vmessUri = `vmess://${Buffer.from(vmessJson).toString('base64')}`;
  const trojanUri = 'trojan://secret@fi-01.example.com:443#FI%20Helsinki';
  const rawPayload = `${vmessUri}\n${trojanUri}\nhy2://pass@se-01.example.com:2083#SE%20Stockholm`;
  const base64Sub = Buffer.from(rawPayload).toString('base64');

  const parsed = parseSubscriptionPayload(base64Sub, 'sub-2', 'Base64 Sub');
  assert.equal(parsed.length, 3);
  assert.equal(parsed[0].protocol, 'VMess');
  assert.equal(parsed[0].countryCode, 'DE');
  assert.equal(parsed[1].protocol, 'Trojan');
  assert.equal(parsed[1].countryCode, 'FI');
  assert.equal(parsed[2].protocol, 'Hysteria2');
  assert.equal(parsed[2].countryCode, 'SE');
});

test('configParser: generates 300+ deterministic configs with healthy first node', () => {
  const pool = generateLargeSubscription(300, 2026);
  assert.equal(pool.length, 300);
  assert.equal(pool[0].status, 'healthy');
  assert.equal(pool[0].telegramOk, true);
  assert.equal(pool[0].googleOk, true);
  assert.ok(pool.some((s) => s.status === 'failed'));
  assert.ok(pool.some((s) => s.status === 'degraded'));
});

test('ruBypassEngine: auto-detects Russian apps and keeps foreign apps routed via VPN', () => {
  const rawAdbOutput = [
    'package:ru.tinkoff.investing',
    'package:ru.custom.moscowtransport',
    'package:ru.rutube.app',
    'package:com.kaspersky.kes',
    'package:org.telegram.messenger',
    'package:com.google.android.youtube',
    'package:ru.sberbankmobile', // already known
    '1cv8.exe',
  ].join('\n');

  const result = detectRussianAppsFromList(rawAdbOutput, DEFAULT_RUSSIAN_APPS);
  assert.equal(result.alreadyKnownCount, 1);
  assert.equal(result.detectedRuApps.length, 5);
  assert.ok(result.detectedRuApps.every((a) => a.bypassVpn === true));
  const rutube = result.detectedRuApps.find((a) => a.packageId === 'ru.rutube.app');
  assert.ok(rutube, 'ru.rutube.app should keep its exact Android packageId');
  assert.equal(rutube.desktopProcess, 'rutube.exe');
  assert.deepEqual(result.ignoredForeignApps, [
    'org.telegram.messenger',
    'com.google.android.youtube',
  ]);
});

test('ruBypassEngine: routes RU sites (.ru, .рф, mos.ru, gosuslugi.ru, avito.ru, vk.com) directly and foreign sites via VPN', () => {
  const directCases = [
    'https://www.mos.ru/uslugi/',
    'gosuslugi.ru',
    'esia.gosuslugi.ru',
    'avito.ru',
    'avito.st',
    'vk.com',
    'yastatic.net',
    'президент.рф',
    'sub.example.xn--p1ai',
    'nalog.gov.ru',
    'ru.sberbankmobile',
  ];

  for (const target of directCases) {
    const res = evaluateRoute(target, DEFAULT_RU_DOMAIN_RULES, DEFAULT_RUSSIAN_APPS, true);
    assert.equal(res.decision, 'direct', `Expected direct bypass for ${target}, got ${res.decision}`);
  }

  const proxyCases = ['youtube.com', 'api.telegram.org', 'google.com', 'github.com', 'instagram.com'];
  for (const target of proxyCases) {
    const res = evaluateRoute(target, DEFAULT_RU_DOMAIN_RULES, DEFAULT_RUSSIAN_APPS, true);
    assert.equal(res.decision, 'proxy', `Expected proxy for ${target}, got ${res.decision}`);
  }
});

test('ruBypassEngine: exports valid Xray/v2RayTun and Sing-box JSON configs with RU bypass rules', () => {
  const servers = generateLargeSubscription(20, 42);
  const xrayJson = generateXrayRoutingConfig(DEFAULT_RU_DOMAIN_RULES, DEFAULT_RUSSIAN_APPS, true);
  const xrayObj = JSON.parse(xrayJson);
  assert.ok(Array.isArray(xrayObj.routing.rules));
  assert.ok(xrayObj.routing.rules[0].domain.includes('geosite:category-ru'));
  assert.ok(xrayObj.routing.rules[0].domain.includes('domain:mos.ru'));
  assert.ok(xrayObj.routing.rules[0].domain.includes('domain:gosuslugi.ru'));
  assert.ok(xrayObj.v2rayTunSplitTunnel.androidPackages.includes('ru.sberbankmobile'));
  assert.equal(xrayObj.targetPlatform.targetSdk, 36);
  assert.equal(xrayObj.v2rayTunSplitTunnel.androidApiTarget, 36);

  const singBoxJson = generateSingBoxConfig(
    DEFAULT_RU_DOMAIN_RULES,
    DEFAULT_RUSSIAN_APPS,
    servers,
    DEFAULT_WATCHDOG_CONFIG
  );
  const singBoxObj = JSON.parse(singBoxJson);
  assert.equal(singBoxObj.route.final, 'auto-failover');
  assert.ok(singBoxObj.route.rules[0].package_name.includes('com.avito.android'));

  const android16Spec = generateAndroid16BuildSpec(DEFAULT_RUSSIAN_APPS, DEFAULT_WATCHDOG_CONFIG);
  assert.match(android16Spec, /compileSdk = 36/);
  assert.match(android16Spec, /targetSdk = 36/);
  assert.match(android16Spec, /useLegacyPackaging = false/);
  assert.match(android16Spec, /addDisallowedApplication/);
  assert.match(android16Spec, /ru\.sberbankmobile/);
  assert.match(android16Spec, /com\.avito\.android/);
});

test('failoverEngine: keeps healthy node, auto-switches on Telegram/Google failure, and disconnects when no healthy node exists', () => {
  const servers = generateLargeSubscription(10, 100);
  // Make node 0 active, node 1 healthy fast (30ms), rest failed
  servers.forEach((s, idx) => {
    if (idx === 0) {
      s.status = 'healthy';
      s.latencyMs = 45;
      s.telegramOk = true;
      s.googleOk = true;
    } else if (idx === 1) {
      s.status = 'healthy';
      s.latencyMs = 30;
      s.telegramOk = true;
      s.googleOk = true;
    } else {
      s.status = 'failed';
      s.latencyMs = null;
      s.telegramOk = false;
      s.googleOk = false;
    }
  });

  // 1. Healthy probe -> keep
  assert.equal(
    isProbeHealthy({ serverId: servers[0].id, telegramOk: true, googleOk: true, latencyMs: 42 }, DEFAULT_WATCHDOG_CONFIG),
    true
  );

  // 2. First failure (threshold=2) -> retry_wait
  const step1 = computeFailoverDecision({
    activeServer: servers[0],
    probe: { serverId: servers[0].id, telegramOk: false, googleOk: true, latencyMs: 120 },
    consecutiveFailures: 0,
    servers,
    triedFailedIds: new Set(),
    config: DEFAULT_WATCHDOG_CONFIG,
  });
  assert.equal(step1.action, 'retry_wait');
  assert.equal(step1.consecutiveFailures, 1);

  // 3. Second failure -> auto-switch to node 1
  const step2 = computeFailoverDecision({
    activeServer: servers[0],
    probe: { serverId: servers[0].id, telegramOk: false, googleOk: false, latencyMs: null },
    consecutiveFailures: 1,
    servers,
    triedFailedIds: new Set(),
    config: DEFAULT_WATCHDOG_CONFIG,
  });
  assert.equal(step2.action, 'switch');
  assert.equal(step2.nextServer.id, servers[1].id);

  // 4. Now node 1 also fails and no healthy servers remain -> disconnect_all_failed
  const step3 = computeFailoverDecision({
    activeServer: servers[1],
    probe: { serverId: servers[1].id, telegramOk: false, googleOk: false, latencyMs: null },
    consecutiveFailures: 1,
    servers,
    triedFailedIds: new Set([servers[0].id]),
    config: DEFAULT_WATCHDOG_CONFIG,
  });
  assert.equal(step3.action, 'disconnect_all_failed');
  assert.match(step3.notificationTitle, /отключён/i);

  // Ensure selectNextWorkingServer returns null when all excluded
  const none = selectNextWorkingServer(servers, new Set(servers.map((s) => s.id)), 'lowest-ping', 0);
  assert.equal(none, null);
});

test('zipBuilder & Android 16 repo: creates valid ZIP archive and verifies real Android 16 + GitHub Actions APK files exist', () => {
  const zip = createZipArchive([
    { path: '.github/workflows/build-android-apk.yml', content: 'name: Build APK\n' },
    { path: 'android-app/settings.gradle.kts', content: 'rootProject.name = "v2RayTunRuFlow"\n' },
  ]);
  // Check PKZIP local header signature (PK\x03\x04) and EOCD signature (PK\x05\x06)
  assert.equal(zip.readUInt32LE(0), 0x04034b50);
  const eocdOffset = zip.length - 22;
  assert.equal(zip.readUInt32LE(eocdOffset), 0x06054b50);
  assert.equal(zip.readUInt16LE(eocdOffset + 10), 2);

  const root = process.cwd();
  const workflowPath = path.join(root, '.github/workflows/build-android-apk.yml');
  const appGradlePath = path.join(root, 'android-app/app/build.gradle.kts');
  const manifestPath = path.join(root, 'android-app/app/src/main/AndroidManifest.xml');
  const appClassPath = path.join(root, 'android-app/app/src/main/java/ru/ruflow/v2raytun/RuFlowApplication.kt');
  const diagLoggerPath = path.join(root, 'android-app/app/src/main/java/ru/ruflow/v2raytun/core/DiagnosticLogger.kt');
  const xrayBridgePath = path.join(root, 'android-app/app/src/main/java/ru/ruflow/v2raytun/vpn/XrayCoreBridge.kt');
  const vpnServicePath = path.join(root, 'android-app/app/src/main/java/ru/ruflow/v2raytun/vpn/RuFlowVpnService.kt');
  const mainScreenPath = path.join(root, 'android-app/app/src/main/java/ru/ruflow/v2raytun/ui/MainScreen.kt');
  const themePath = path.join(root, 'android-app/app/src/main/java/ru/ruflow/v2raytun/ui/theme/Theme.kt');

  for (const filePath of [
    workflowPath,
    appGradlePath,
    manifestPath,
    appClassPath,
    diagLoggerPath,
    xrayBridgePath,
    vpnServicePath,
    mainScreenPath,
    themePath,
  ]) {
    assert.ok(fs.existsSync(filePath), `Missing required native Android file: ${filePath}`);
  }

  const gradleContent = fs.readFileSync(appGradlePath, 'utf8');
  assert.match(gradleContent, /compileSdk = 36/);
  assert.match(gradleContent, /targetSdk = 36/);
  assert.match(gradleContent, /useLegacyPackaging = false/);

  const manifestContent = fs.readFileSync(manifestPath, 'utf8');
  assert.match(manifestContent, /android:name="\.RuFlowApplication"/);
  assert.match(manifestContent, /androidx\.core\.content\.FileProvider/);

  const diagContent = fs.readFileSync(diagLoggerPath, 'utf8');
  assert.match(diagContent, /setDefaultUncaughtExceptionHandler/);
  assert.match(diagContent, /buildShareableReport/);

  const themeContent = fs.readFileSync(themePath, 'utf8');
  assert.match(themeContent, /dynamicDarkColorScheme/);
  assert.match(themeContent, /0xFF000000/);

  const xrayConfigPath = path.join(root, 'android-app/app/src/main/java/ru/ruflow/v2raytun/core/XrayConfigBuilder.kt');
  const pingerPath = path.join(root, 'android-app/app/src/main/java/ru/ruflow/v2raytun/core/ServerPinger.kt');
  const bypassPath = path.join(root, 'android-app/app/src/main/java/ru/ruflow/v2raytun/core/RuBypassEngine.kt');
  const viewModelPath = path.join(root, 'android-app/app/src/main/java/ru/ruflow/v2raytun/ui/MainViewModel.kt');

  const xrayConfigContent = fs.readFileSync(xrayConfigPath, 'utf8');
  assert.match(xrayConfigContent, /put\("protocol", "tun"\)/);
  assert.match(xrayConfigContent, /put\("tag", "dns-out"\)/);
  assert.match(xrayConfigContent, /buildDelayTestConfigJson/);
  assert.match(xrayConfigContent, /buildHysteria2Outbound/);
  assert.match(xrayConfigContent, /put\("protocol", "hysteria"\)/);
  assert.match(xrayConfigContent, /hysteriaSettings/);
  assert.match(xrayConfigContent, /salamander/);
  assert.match(xrayConfigContent, /extractUserInfoAndQuery/);
  assert.doesNotMatch(xrayConfigContent, /java\.net\.URI/);

  const pingerContent = fs.readFileSync(pingerPath, 'utf8');
  assert.match(pingerContent, /measureOutboundDelay/);
  assert.match(pingerContent, /hasActiveInternet/);
  assert.match(pingerContent, /pingAllServersReal/);

  const bypassContent = fs.readFileSync(bypassPath, 'utf8');
  assert.match(bypassContent, /com\.google\.android\.projection\.gearhead/);
  assert.match(bypassContent, /com\.tuya\.smart/);
  assert.match(bypassContent, /com\.est\.camelionsmarthome/);
  assert.match(bypassContent, /com\.google\.android\.apps\.chromecast\.app/);
  assert.match(bypassContent, /com\.samsung\.android\.oneconnect/);
  assert.match(bypassContent, /com\.platfomni\.apteka366/);
  assert.match(bypassContent, /com\.apegroup\.mcdonaldsrussia/);
  assert.match(bypassContent, /info\.emias/);
  assert.match(bypassContent, /com\.icemobile\.lenta\.prod/);
  assert.match(bypassContent, /com\.museums\.apk/);
  assert.match(bypassContent, /ru\.rocketbank\.r2d2/);
  assert.match(bypassContent, /com\.logistic\.sdek/);
  assert.match(bypassContent, /симпл цдз/);
  assert.match(bypassContent, /neverAutoBypassPrefixes/);
  assert.match(bypassContent, /scanAllInstalledApps/);
  assert.match(bypassContent, /isRussiaServer/);
  assert.match(bypassContent, /москва/);
  assert.doesNotMatch(bypassContent, /isInstalled = false/);

  const viewModelContent = fs.readFileSync(viewModelPath, 'utf8');
  assert.match(viewModelContent, /pingAllServersReal/);
  assert.match(viewModelContent, /addCustomBypassApp/);
  assert.match(viewModelContent, /saveWatchdogSettings/);
  assert.match(viewModelContent, /saveActiveServerId/);

  const mainScreenContent = fs.readFileSync(mainScreenPath, 'utf8');
  assert.match(mainScreenContent, /AddCustomAppDialog/);
  assert.match(mainScreenContent, /Серверы в РФ/);
  assert.match(mainScreenContent, /Пауза VPN из уведомления/);
  assert.doesNotMatch(mainScreenContent, /\$[A-Za-z_][A-Za-z0-9_]*[\u0400-\u04FF]/);

  const stringsPath = path.join(root, 'android-app/app/src/main/res/values/strings.xml');
  const stringsContent = fs.readFileSync(stringsPath, 'utf8');
  assert.match(stringsContent, />Экстремистов\.net</);
  assert.match(stringsContent, /qs_tile_toggle_label/);
  assert.match(stringsContent, /qs_tile_pause_label/);

  const iconFgPath = path.join(root, 'android-app/app/src/main/res/drawable/ic_launcher_foreground.xml');
  const iconBgPath = path.join(root, 'android-app/app/src/main/res/drawable/ic_launcher_background.xml');
  const iconMonoPath = path.join(root, 'android-app/app/src/main/res/drawable/ic_launcher_monochrome.xml');
  const iconFgContent = fs.readFileSync(iconFgPath, 'utf8');
  const iconBgContent = fs.readFileSync(iconBgPath, 'utf8');
  const iconMonoContent = fs.readFileSync(iconMonoPath, 'utf8');
  assert.match(iconBgContent, /#FFFFFF/);
  assert.match(iconFgContent, /#1E8ECE/);
  assert.match(iconFgContent, /#0B4680/);
  assert.match(iconMonoContent, /#FFFFFF/);

  const qsTilesPath = path.join(root, 'android-app/app/src/main/java/ru/ruflow/v2raytun/vpn/VpnQuickSettingsTiles.kt');
  const qsTilesContent = fs.readFileSync(qsTilesPath, 'utf8');
  assert.match(qsTilesContent, /class VpnToggleTileService : TileService/);
  assert.match(qsTilesContent, /class VpnPauseTileService : TileService/);
  assert.match(qsTilesContent, /QuickSettingsTileUpdater/);
  assert.match(qsTilesContent, /hydrateLightweightForTile/);
  assert.match(qsTilesContent, /onTileAdded/);
  assert.match(qsTilesContent, /startVpnFromTile/);
  assert.doesNotMatch(qsTilesContent, /STATE_UNAVAILABLE/);
  assert.match(manifestContent, /VpnToggleTileService/);
  assert.match(manifestContent, /VpnPauseTileService/);
  assert.match(manifestContent, /BIND_QUICK_SETTINGS_TILE/);

  // Ensure zero signing keystores, private keys, or secret files exist anywhere in android-app/
  const forbiddenSecretExt = /\.(jks|keystore|p12|pfx|pem|key|crt|cer|der|pk8|b64)$/i;
  const walkCheckNoSecrets = (dir: string) => {
    for (const entry of fs.readdirSync(dir, { withFileTypes: true })) {
      assert.notEqual(entry.name.toLowerCase(), 'signing', 'Signing directory must not exist in repository');
      const full = path.join(dir, entry.name);
      if (entry.isDirectory()) {
        walkCheckNoSecrets(full);
      } else {
        assert.ok(
          !forbiddenSecretExt.test(entry.name),
          `Forbidden secret/keystore artifact found in repository: ${full}`
        );
      }
    }
  };
  walkCheckNoSecrets(path.join(root, 'android-app'));

  const vpnServiceContent = fs.readFileSync(vpnServicePath, 'utf8');
  assert.match(vpnServiceContent, /ACTION_PAUSE_15M/);
  assert.match(vpnServiceContent, /ACTION_AUTO_RECONNECT/);
  assert.match(vpnServiceContent, /ACTION_REFRESH_NOTIFICATION/);
  assert.match(vpnServiceContent, /hydrateFromStorage/);
  assert.match(vpnServiceContent, /deprioritizeRussiaInFailover/);
  assert.match(vpnServiceContent, /pauseDurationMinutes/);
  assert.match(vpnServiceContent, /QuickSettingsTileUpdater\.requestUpdateAll/);
  assert.match(vpnServiceContent, /Откл\. на \$pauseMinutes мин/);
  assert.match(vpnServiceContent, /Выключить/);
  assert.match(vpnServiceContent, /Включить сейчас/);

  const workflowContent = fs.readFileSync(workflowPath, 'utf8');
  assert.match(workflowContent, /platforms;android-36/);
  assert.match(workflowContent, /AndroidLibXrayLite\/releases\/latest\/download\/libv2ray\.aar/);
  assert.match(workflowContent, /romanvht\/ByeByeDPI/);
  assert.match(workflowContent, /libbyedpi\.so/);
  assert.match(workflowContent, /geoip\.dat/);
  assert.match(workflowContent, /geosite\.dat/);
  assert.doesNotMatch(workflowContent, /-storepass\s+/);
  assert.doesNotMatch(workflowContent, /-keypass\s+/);
  assert.match(workflowContent, /-storepass:env\s+/);
  assert.match(workflowContent, /-keypass:env\s+/);
  assert.match(workflowContent, /RUFLOW_KEYSTORE_BASE64/);
  assert.match(workflowContent, /Clean up temporary signing keystore/);
  assert.match(workflowContent, /contents: read/);
  assert.doesNotMatch(workflowContent, /contents: write/);
  assert.doesNotMatch(workflowContent, /publish_v220/);
  assert.doesNotMatch(workflowContent, /gh release create/);
  assert.match(workflowContent, /ruflowVersionCode/);
  assert.match(workflowContent, /ruflowGithubRepo/);
  assert.match(workflowContent, /gradle assembleRelease --stacktrace/);
  assert.match(workflowContent, /ekstremistov-net-android16\.apk/);
  assert.doesNotMatch(workflowContent, /assembleDebug/);
  assert.doesNotMatch(workflowContent, /action-gh-release/);
  assert.doesNotMatch(workflowContent, /-debug\.apk/);

  assert.match(gradleContent, /buildConfigField\("String", "GITHUB_REPO"/);
  assert.match(gradleContent, /PixelUzer\/ekstremistov-net-vpn/);
  assert.match(gradleContent, /"2\.2\.0"/);
  assert.doesNotMatch(gradleContent, /versionNameSuffix = "-debug"/);
  assert.doesNotMatch(gradleContent, /applicationIdSuffix = "\.debug"/);

  // ByeDPI / ByeByeDPI emergency mode verification
  const byeDpiBridgePath = path.join(root, 'android-app/app/src/main/java/ru/ruflow/v2raytun/vpn/ByeDpiCoreBridge.kt');
  const byeDpiRomanPath = path.join(root, 'android-app/app/src/main/java/io/github/romanvht/byedpi/core/ByeDpiProxy.kt');
  const byeDpiDovecotePath = path.join(root, 'android-app/app/src/main/java/io/github/dovecoteescapee/byedpi/core/ByeDpiProxy.kt');
  const modelsPath = path.join(root, 'android-app/app/src/main/java/ru/ruflow/v2raytun/model/Models.kt');
  const subParserPath = path.join(root, 'android-app/app/src/main/java/ru/ruflow/v2raytun/core/SubscriptionParser.kt');
  const proguardPath = path.join(root, 'android-app/app/proguard-rules.pro');

  for (const filePath of [byeDpiBridgePath, byeDpiRomanPath, byeDpiDovecotePath, modelsPath, subParserPath, proguardPath]) {
    assert.ok(fs.existsSync(filePath), `Missing ByeDPI file: ${filePath}`);
  }

  const byeDpiBridgeContent = fs.readFileSync(byeDpiBridgePath, 'utf8');
  assert.match(byeDpiBridgeContent, /BYEDPI_SERVER_ID/);
  assert.match(byeDpiBridgeContent, /🇷🇺 ByeDPI/);
  assert.match(byeDpiBridgeContent, /System\.loadLibrary\("byedpi"\)/);
  assert.match(byeDpiBridgeContent, /jniCreateSocketWithCommandLine/);

  const modelsContent = fs.readFileSync(modelsPath, 'utf8');
  assert.match(modelsContent, /BYEDPI\("ByeDPI"\)/);
  assert.match(modelsContent, /experimentalFeaturesEnabled: Boolean = false/);
  assert.match(modelsContent, /byeDpiEmergencyEnabled: Boolean = false/);
  assert.match(modelsContent, /byeDpiCmdArgs: String/);

  const subParserContent = fs.readFileSync(subParserPath, 'utf8');
  assert.match(subParserContent, /experimentalFeaturesEnabled/);
  assert.match(subParserContent, /byeDpiEmergencyEnabled/);
  assert.match(subParserContent, /VpnProtocol\.BYEDPI/);

  const proguardContent = fs.readFileSync(proguardPath, 'utf8');
  assert.match(proguardContent, /io\.github\.romanvht\.byedpi\.core\.\*\*/);
  assert.match(proguardContent, /io\.github\.dovecoteescapee\.byedpi\.core\.\*\*/);

  assert.match(xrayConfigContent, /buildByeDpiOutbound/);
  assert.match(xrayConfigContent, /buildTgWsOutbound/);
  assert.match(xrayConfigContent, /geoip:telegram/);
  assert.match(xrayConfigContent, /useLocalByeDpiSocks/);
  assert.match(pingerContent, /VpnProtocol\.BYEDPI/);
  assert.match(pingerContent, /VpnProtocol\.TG_WS_PROXY/);
  assert.match(viewModelContent, /applyByeDpiPinning/);
  assert.match(viewModelContent, /ByeDpiCoreBridge/);
  assert.match(viewModelContent, /TgWsProxyBridge/);
  assert.match(mainScreenContent, /Экспериментальные функции/);
  assert.match(mainScreenContent, /Экстренный режим ByeDPI/);
  assert.match(mainScreenContent, /Обход Telegram без VPN \(TG WS Proxy\)/);
  assert.match(mainScreenContent, /Автовыбор при сбое всех VPN-серверов/);
  assert.match(mainScreenContent, /ByeDpiCoreBridge\.PRESETS/);
  assert.match(mainScreenContent, /LogCategory\.BYEDPI/);
  assert.match(mainScreenContent, /LogCategory\.TG_WS/);
  assert.doesNotMatch(mainScreenContent, /SettingsToggleRow/);
  assert.match(vpnServiceContent, /ByeDpiCoreBridge\.start/);
  assert.match(vpnServiceContent, /ByeDpiCoreBridge\.stop/);
  assert.match(vpnServiceContent, /TgWsProxyBridge\.start/);
  assert.match(vpnServiceContent, /TgWsProxyBridge\.stop/);
  assert.match(vpnServiceContent, /resolveEmergencyFailoverOrder/);
  assert.match(vpnServiceContent, /isDeviceScreenInteractive/);
  assert.match(vpnServiceContent, /экстренный режим \(/);

  // TG WS Proxy & battery-friendly logging verification
  const tgWsBridgePath = path.join(root, 'android-app/app/src/main/java/ru/ruflow/v2raytun/vpn/TgWsProxyBridge.kt');
  assert.ok(fs.existsSync(tgWsBridgePath), `Missing TG WS Proxy file: ${tgWsBridgePath}`);
  const tgWsContent = fs.readFileSync(tgWsBridgePath, 'utf8');
  assert.match(tgWsContent, /TG_WS_SERVER_ID/);
  assert.match(tgWsContent, /🇷🇺 TG WS Proxy/);
  assert.match(tgWsContent, /extractDcFromMtprotoInit/);
  assert.match(tgWsContent, /web\.telegram\.org/);
  assert.match(tgWsContent, /probeTelegramWsReady/);
  assert.match(tgWsContent, /LogCategory\.TG_WS/);

  assert.match(modelsContent, /TG_WS_PROXY\("TG WS Proxy"\)/);
  assert.match(modelsContent, /enum class EmergencyFallbackPriority/);
  assert.match(modelsContent, /BYEDPI\("ByeDPI"\)/);
  assert.match(modelsContent, /TG_WS\("TG WS"\)/);
  assert.match(modelsContent, /tgWsProxyEnabled: Boolean = false/);
  assert.match(modelsContent, /emergencyFallbackPriority: EmergencyFallbackPriority/);
  assert.match(subParserContent, /tgWsProxyEnabled/);
  assert.match(subParserContent, /emergencyFallbackPriority/);
  assert.match(diagContent, /infoThrottled/);
  assert.match(diagContent, /flushPendingNow/);
  assert.match(byeDpiBridgeContent, /LogCategory\.BYEDPI/);

  // 1. Subscriptions vs Config Groups, Export All, Delete All, Clean Deduplicated Refresh
  assert.match(modelsContent, /data class ConfigGroup/);
  assert.match(modelsContent, /data class SubscriptionFetchResult/);
  assert.match(modelsContent, /val groupId: String/);
  assert.match(subParserContent, /subscription-userinfo/);
  assert.match(subParserContent, /profile-title/);
  assert.match(subParserContent, /profile-update-interval/);
  assert.match(subParserContent, /saveGroups/);
  assert.match(subParserContent, /loadGroups/);
  assert.match(subParserContent, /ensureGroupsForServers/);
  assert.match(subParserContent, /normalizeRawUri/);

  assert.match(viewModelContent, /exportAllConfigsToClipboard/);
  assert.match(viewModelContent, /exportGroupConfigsToClipboard/);
  assert.match(viewModelContent, /deleteAllConfigs/);
  assert.match(viewModelContent, /deleteGroup/);
  assert.match(viewModelContent, /refreshSubscription/);
  assert.match(viewModelContent, /refreshAllSubscriptions/);

  assert.match(mainScreenContent, /SubscriptionGroupHeaderCard/);
  assert.match(mainScreenContent, /ManualConfigGroupHeaderCard/);
  assert.match(mainScreenContent, /Экспорт всех/);
  assert.match(mainScreenContent, /Удалить все/);
  assert.match(mainScreenContent, /Обновить подписки/);
  assert.match(mainScreenContent, /Название группы конфигов/);
  assert.match(mainScreenContent, /LinearProgressIndicator/);

  // 2. TG WS Proxy routing-loop fix (protect before connect) & rich failure logging
  assert.match(tgWsContent, /setSocketProtector/);
  assert.match(tgWsContent, /protector\?\.invoke\(raw\)/);
  assert.match(tgWsContent, /socketProtector\?\.invoke\(remote\)/);
  assert.match(tgWsContent, /Inet4Address/);
  assert.match(tgWsContent, /149\.154\.167\.220/);
  assert.match(tgWsContent, /SNIHostName\(wsHost\)/);
  assert.match(tgWsContent, /GET \/apiws HTTP\/1\.1/);
  assert.match(tgWsContent, /Sec-WebSocket-Protocol: binary/);
  assert.match(tgWsContent, /httpStatusLine/);
  assert.match(vpnServiceContent, /TgWsProxyBridge\.setSocketProtector \{ sock -> protect\(sock\) \}/);
  assert.match(vpnServiceContent, /protector = \{ sock -> protect\(sock\) \}/);

  // 3. ByeDPI YouTube QUIC block + direct TCP DNS + proven RU YouTube GGC presets + modern Romanvht JNI
  assert.match(xrayConfigContent, /put\("network", "udp"\)/);
  assert.match(xrayConfigContent, /put\("port", "80,443"\)/);
  assert.match(xrayConfigContent, /put\("routeOnly", isByeDpi \|\| isTgWsOnly\)/);
  assert.match(xrayConfigContent, /put\("outboundTag", "block"\)/);
  assert.match(xrayConfigContent, /tcp:\/\/8\.8\.8\.8/);
  assert.match(byeDpiBridgeContent, /YouTube Плеер \(GGC РФ\)/);
  assert.match(byeDpiBridgeContent, /YouTube Авто \(РФ\)/);
  assert.match(byeDpiBridgeContent, /YouTube TLSRec\+Split/);
  assert.match(byeDpiBridgeContent, /Ростелеком \(Fake 6\)/);
  assert.match(byeDpiBridgeContent, /Агрессивный \(4-этап\)/);
  assert.match(byeDpiBridgeContent, /ROMANVHT_DIRECT/);
  assert.match(byeDpiBridgeContent, /tryStartModernRomanvht/);

  const byeDpiRomanContent = fs.readFileSync(byeDpiRomanPath, 'utf8');
  assert.match(byeDpiRomanContent, /external fun jniStartProxy\(args: Array<String>\): Int/);
  assert.match(byeDpiRomanContent, /external fun jniStopProxy\(\): Int/);

  // 4. TG WS Proxy Wi-Fi flood prevention + valnesfjord/tg-ws-proxy-rs JNI & CF domain fronting
  const tgWsNativeProxyPath = path.join(
    root,
    'android-app/app/src/main/java/io/github/valnesfjord/tgwsproxyrs/NativeProxy.kt'
  );
  assert.ok(fs.existsSync(tgWsNativeProxyPath), `Missing NativeProxy.kt: ${tgWsNativeProxyPath}`);
  const tgWsNativeContent = fs.readFileSync(tgWsNativeProxyPath, 'utf8');
  assert.match(tgWsContent, /System\.loadLibrary\("tg_ws_proxy_jni"\)/);
  assert.match(tgWsNativeContent, /external fun nativeStart\(args: String\): String\?/);
  assert.match(tgWsNativeContent, /external fun nativeStop\(\)/);

  assert.match(tgWsContent, /BUILTIN_CF_DOMAINS/);
  assert.match(tgWsContent, /deobfuscateCfDomain/);
  assert.match(tgWsContent, /outboundDialSemaphore = Semaphore\(3\)/);
  assert.match(tgWsContent, /hostCooldownUntilMs/);
  assert.match(tgWsContent, /прямой TCP к заблокированным IP отключён для защиты Wi-Fi/);
  assert.match(proguardContent, /io\.github\.valnesfjord\.tgwsproxyrs\.\*\*/);
  assert.match(workflowContent, /valnesfjord\/tg-ws-proxy-rs/);
  assert.match(workflowContent, /libtg_ws_proxy_jni\.so/);

  // 5. 600-config import/export & VLESS/VMess boundary-safe parser (never turns vless:// into ss://!)
  assert.match(subParserContent, /fun canonicalEndpointKey\(rawUri: String\): String/);
  assert.match(subParserContent, /proxySchemeMatchRegex/);
  assert.match(subParserContent, /fun extractProxyUrisFromLine\(line: String\): List<String>/);
  assert.doesNotMatch(subParserContent, /schemeSplitRegex/);
  assert.doesNotMatch(subParserContent, /val signature = "\$\{parsed\.protocol\}:\$\{parsed\.host\}:\$\{parsed\.port\}:\$\{parsed\.name\}"/);
  assert.match(viewModelContent, /fun importFromClipboard/);
  assert.match(viewModelContent, /SubscriptionParser\.canonicalEndpointKey/);
  assert.match(mainScreenContent, /Импорт напрямую из буфера \(600\+ без обрезки\)/);

  // Verify 600 configs sharing only 60 host:port:name frontends all parse as 600 distinct servers
  const lines600: string[] = [];
  for (let i = 0; i < 600; i++) {
    const frontIdx = (i % 60) + 1;
    const uuid = `11111111-2222-3333-4444-${String(i + 1).padStart(12, '0')}`;
    const sid = (i + 1).toString(16).padStart(8, '0');
    lines600.push(
      `vless://${uuid}@cdn-${frontIdx}.example.com:443?security=reality&sni=yahoo.com&sid=${sid}&type=tcp#NL%20Node%20${frontIdx}`
    );
  }
  const parsed600 = parseSubscriptionPayload(lines600.join('\n'), 'sub-600', 'Pool 600');
  assert.equal(parsed600.length, 600, 'Expected all 600 configs with shared host:port:name to be imported');

  // 6. Quick Settings Tiles real OS VPN transport reconciliation & live polling
  assert.match(vpnServiceContent, /fun hasActiveSystemVpnTransport\(context: Context\): Boolean/);
  assert.match(vpnServiceContent, /NetworkCapabilities\.TRANSPORT_VPN/);
  assert.match(vpnServiceContent, /tunnelEstablishedInProcess/);
  assert.match(subParserContent, /fun savePersistedConnectionState/);
  assert.match(subParserContent, /fun loadPersistedConnectionState/);
  assert.match(qsTilesContent, /delay\(2500L\)/);
  assert.match(qsTilesContent, /lastRenderedKey/);
  assert.match(qsTilesContent, /VpnRuntimeState\.reconcileTileStateFast/);
  assert.match(qsTilesContent, /VpnRuntimeState\.hasActiveSystemVpnTransport\(this\)/);
  assert.match(qsTilesContent, /VpnRuntimeState\.hydrateLightweightForTile\(this\)/);

  // 7. GitHub Releases Self-Updater verification (manual releases only, in-app check/download/install)
  const updaterPath = path.join(root, 'android-app/app/src/main/java/ru/ruflow/v2raytun/core/AppUpdateManager.kt');
  const filePathsXml = path.join(root, 'android-app/app/src/main/res/xml/file_paths.xml');
  assert.ok(fs.existsSync(updaterPath), `Missing AppUpdateManager.kt: ${updaterPath}`);
  const updaterContent = fs.readFileSync(updaterPath, 'utf8');
  const filePathsContent = fs.readFileSync(filePathsXml, 'utf8');

  assert.match(manifestContent, /REQUEST_INSTALL_PACKAGES/);
  assert.match(filePathsContent, /apk_updates/);
  assert.match(updaterContent, /releases\/latest/);
  assert.match(updaterContent, /isRemoteVersionNewer/);
  assert.match(updaterContent, /isAllowedGitHubDownloadUrl/);
  assert.match(updaterContent, /downloadReleaseApk/);
  assert.match(updaterContent, /launchApkInstaller/);
  assert.match(updaterContent, /AUTO_CHECK_INTERVAL_MS/);
  assert.match(modelsContent, /data class AppUpdateState/);
  assert.match(modelsContent, /UPDATE\("Обновления"\)/);
  assert.match(viewModelContent, /fun checkForAppUpdates/);
  assert.match(viewModelContent, /fun downloadAndInstallUpdate/);
  assert.match(mainScreenContent, /Обновления с GitHub Releases/);
  assert.match(mainScreenContent, /Проверить обновления/);
  assert.match(mainScreenContent, /Доступно обновление/);

  // 8. Background Battery Audit optimizations
  assert.match(pingerContent, /async\(Dispatchers\.IO\)/);
  assert.match(xrayConfigContent, /"policy"/);
  assert.match(xrayConfigContent, /put\("connIdle", 120\)/);
  assert.match(xrayConfigContent, /put\("disableFallbackIfMatch", true\)/);
  assert.match(diagContent, /FLUSH_DELAY_MS = 15_000L/);
  assert.match(diagContent, /DateTimeFormatter/);
  assert.match(vpnServiceContent, /isDeviceInDozeMode/);
  assert.match(vpnServiceContent, /isBatterySaverActive/);
  assert.match(vpnServiceContent, /sleepOrWakeWatchdog/);
  assert.match(vpnServiceContent, /ACTION_SCREEN_ON/);
  assert.match(vpnServiceContent, /ACTION_DEVICE_IDLE_MODE_CHANGED/);
  assert.match(vpnServiceContent, /registerDefaultNetworkCallback/);
  assert.match(vpnServiceContent, /reconcileTileStateFast/);

  // 9. Honest two-stage Xray ping (50/80/120/200ms presets + fixed 4000ms single-server limit), Export All dialog, Material 3 Expressive button shapes & repo rename
  const autoReconnectPath = path.join(root, 'android-app/app/src/main/java/ru/ruflow/v2raytun/vpn/VpnAutoReconnectScheduler.kt');
  assert.ok(fs.existsSync(autoReconnectPath), `Missing VpnAutoReconnectScheduler.kt: ${autoReconnectPath}`);
  const autoReconnectContent = fs.readFileSync(autoReconnectPath, 'utf8');

  assert.match(modelsContent, /val pingMaxResponseMs: Int = 120/);
  assert.match(modelsContent, /val autoReconnectOnError: Boolean = true/);
  assert.match(modelsContent, /val autoReconnectIntervalMinutes: Int = 15/);
  assert.match(pingerContent, /DEFAULT_PING_MAX_MS = 120/);
  assert.match(pingerContent, /MIN_PING_MAX_MS = 30/);
  assert.match(pingerContent, /MAX_PING_MAX_MS = 1500/);
  assert.match(pingerContent, /SINGLE_SERVER_FIXED_MAX_MS = 4000/);
  assert.match(pingerContent, /measureFastTcpPingMs/);
  assert.match(pingerContent, /maxConcurrency: Int = 14/);
  assert.match(pingerContent, /allowExtendedSingleServerLimit: Boolean = false/);
  assert.match(pingerContent, /suspend fun hasRealInternetConnectivity/);
  assert.match(pingerContent, /FAST_IN_TUNNEL_TEST_URL/);
  assert.match(pingerContent, /withTimeoutOrNull/);
  assert.match(viewModelContent, /exportAllConfigsToDownloadsTxt/);
  assert.match(viewModelContent, /MediaStore\.Downloads/);
  assert.match(viewModelContent, /ServerPinger\.SINGLE_SERVER_FIXED_MAX_MS/);
  assert.match(autoReconnectContent, /BATTERY_SAVER_MIN_MINUTES = 20/);
  assert.match(autoReconnectContent, /AlarmManager/);
  assert.match(autoReconnectContent, /hasRealInternetConnectivity/);
  assert.match(manifestContent, /android:allowBackup="false"/);
  assert.match(manifestContent, /VpnAutoReconnectReceiver/);
  assert.match(diagContent, /publicKey\|shortId/);
  assert.match(updaterContent, /DEFAULT_GITHUB_REPO = "PixelUzer\/ekstremistov-net-vpn"/);
  assert.match(mainScreenContent, /EightLeafCloverShape/);
  assert.match(mainScreenContent, /RoundedTriangleShape/);
  assert.match(mainScreenContent, /OrangeSwitching/);
  assert.match(mainScreenContent, /Icons\.Rounded\.PriorityHigh/);
  assert.match(mainScreenContent, /listOf\(50, 80, 120, 200\)/);
  assert.match(mainScreenContent, /PixelUzer\/ekstremistov-net-vpn/);
  assert.match(mainScreenContent, /ExportChoiceTarget/);
  assert.match(mainScreenContent, /Скопировать в буфер обмена/);
  assert.match(mainScreenContent, /Сохранить \.txt файл в Загрузки/);
  assert.match(mainScreenContent, /Макс\. время ответа сервера \(пинг\)/);
  assert.match(mainScreenContent, /Порог пинга \(30–1500 мс\)/);
  assert.match(mainScreenContent, /Авто-восстановление после ошибки/);
  assert.match(workflowContent, /PERSISTENT_SECRETS/);
  assert.match(workflowContent, /GITHUB_STEP_SUMMARY/);

  // 10. Watchdog failover reliability & race-condition regression checks
  const xrayBridgeContent = fs.readFileSync(xrayBridgePath, 'utf8');
  assert.match(xrayBridgeContent, /@Volatile\s+private var activeController/);

  // Never coerce null measureRealDelay failures into positive 1L fake latency!
  assert.doesNotMatch(pingerContent, /ggDeferred\?\.await\(\)\s*\?:\s*1L/);
  assert.doesNotMatch(pingerContent, /tgDeferred\?\.await\(\)\s*\?:\s*1L/);
  assert.match(pingerContent, /WATCHDOG_PROBE_TIMEOUT_MS/);
  assert.doesNotMatch(pingerContent, /FAILOVER_PING_MAX_MS/);
  assert.match(pingerContent, /updateTrackedPhysicalNetwork/);
  assert.match(pingerContent, /NET_CAPABILITY_VALIDATED/);

  // Watchdog cancels before Xray stopCore, retries fast (3s) after first failure, tracks non-VPN physical net,
  // and failover strictly respects configured pingMaxResponseMs from settings
  assert.match(vpnServiceContent, /physicalNetworkCallback/);
  assert.match(vpnServiceContent, /NET_CAPABILITY_NOT_VPN/);
  assert.match(vpnServiceContent, /private var failoverJob: Job\? = null/);
  assert.match(vpnServiceContent, /triggerFailoverAsync/);
  assert.match(vpnServiceContent, /sleepOrWakeWatchdog\(3_000L\)/);
  assert.doesNotMatch(vpnServiceContent, /FAILOVER_PING_MAX_MS/);
  assert.match(vpnServiceContent, /maxResponseMs = pingLimitMs/);
  assert.match(vpnServiceContent, /val candidates = primaryCandidates \+ fallbackCandidates/);
  assert.match(vpnServiceContent, /stopServiceOnCoreFailure: Boolean = true/);
  const startTunnelBlock = vpnServiceContent.slice(
    vpnServiceContent.indexOf('private fun startTunnelForServer('),
    vpnServiceContent.indexOf('XrayCoreBridge.stopCore()', vpnServiceContent.indexOf('private fun startTunnelForServer('))
  );
  assert.match(startTunnelBlock, /watchdogJob\?\.cancel\(\)/);

  // 11. Direct .txt file import via Android SAF OpenDocument
  assert.match(viewModelContent, /fun importFromTxtFile\(uri: Uri, groupName: String, onDone: \(String\) -> Unit\)/);
  assert.match(viewModelContent, /resolveDocumentDisplayName/);
  assert.match(mainScreenContent, /ActivityResultContracts\.OpenDocument/);
  assert.match(mainScreenContent, /Импорт из \.txt файла/);

  // 12. Single & group export choice (clipboard / .txt), red error triangle with short error summary & offline detection, and Experimental Free Servers
  const freeServersPath = path.join(root, 'android-app/app/src/main/java/ru/ruflow/v2raytun/core/ExperimentalFreeServers.kt');
  assert.ok(fs.existsSync(freeServersPath), `Missing ExperimentalFreeServers.kt: ${freeServersPath}`);
  const freeServersContent = fs.readFileSync(freeServersPath, 'utf8');
  assert.match(freeServersContent, /FREE_GROUP_ID = "experimental-free-servers"/);
  assert.match(freeServersContent, /MAX_PING_MS = 4000/);
  assert.match(pingerContent, /server\.groupId == ExperimentalFreeServers\.FREE_GROUP_ID/);
  assert.match(pingerContent, /ExperimentalFreeServers\.MAX_PING_MS/);
  assert.match(freeServersContent, /происхождение и надёжность/);
  assert.match(freeServersContent, /гарантий безопасности/);
  assert.match(freeServersContent, /690f5e94-88b1-40fa-9171-3bd248ef9c26/);
  assert.match(freeServersContent, /2fad99a0-c3bf-4c27-834c-784991bd0ff2/);
  assert.match(freeServersContent, /0xJ5rAQVkpnQxcwec26DWh/);
  assert.match(freeServersContent, /4bc774b9-d313-4db1-badf-8c11fca077ac/);
  assert.match(freeServersContent, /fe46a700-2331-4940-9b05-21c9d5ae87b1/);

  assert.match(modelsContent, /val freeExperimentalServersEnabled: Boolean = false/);
  assert.match(subParserContent, /freeExperimentalServersEnabled/);
  assert.match(viewModelContent, /fun exportGroupConfigsToDownloadsTxt/);
  assert.match(viewModelContent, /fun exportSingleConfigToClipboard/);
  assert.match(viewModelContent, /fun exportSingleConfigToDownloadsTxt/);
  assert.match(viewModelContent, /applyExperimentalFreeServers/);
  assert.match(viewModelContent, /deviceInternetOffline/);
  assert.match(vpnServiceContent, /setDeviceInternetOffline/);
  assert.match(mainScreenContent, /resolveShortErrorSummary/);
  assert.match(mainScreenContent, /isErrorTriangle/);
  assert.match(mainScreenContent, /ExportChoiceTarget\.Single/);
  assert.match(mainScreenContent, /ExportChoiceTarget\.Group/);
  assert.match(mainScreenContent, /onExportSingleServer/);
  assert.match(mainScreenContent, /ExperimentalFreeServers\.DISCLAIMER_TEXT/);
  assert.match(mainScreenContent, /val haloWidth = if \(isErrorTriangle\) 252\.dp else 210\.dp/);
  assert.match(mainScreenContent, /val buttonWidth = if \(isErrorTriangle\) 230\.dp else 190\.dp/);

  // 13. Android 17 FGS crash prevention (ForegroundServiceDidNotStartInTimeException), FAILED_CUTOFF preservation & Xray v26 TLS fix
  const onStartHeader = vpnServiceContent.slice(
    vpnServiceContent.indexOf('override fun onStartCommand('),
    vpnServiceContent.indexOf('when (action)', vpnServiceContent.indexOf('override fun onStartCommand('))
  );
  assert.match(onStartHeader, /startForegroundCompat\(/);
  assert.match(vpnServiceContent, /connectionState\.value != ConnectionState\.FAILED_CUTOFF/);
  assert.doesNotMatch(xrayConfigContent, /put\("allowInsecure"/);
  assert.match(xrayConfigContent, /verifyPeerCertByName/);
});
