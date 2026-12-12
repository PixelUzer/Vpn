package ru.ruflow.v2raytun.model

import androidx.compose.runtime.Immutable

enum class VpnProtocol(val label: String) {
    VLESS("VLESS"),
    VMESS("VMess"),
    TROJAN("Trojan"),
    SHADOWSOCKS("Shadowsocks"),
    HYSTERIA2("Hysteria2"),
    AMNEZIA_WG("AmneziaWG"),
    BYEDPI("ByeDPI"),
    TG_WS_PROXY("TG WS Proxy")
}

enum class EmergencyFallbackPriority(val label: String) {
    BYEDPI_FIRST("Сначала ByeDPI"),
    TG_WS_FIRST("Сначала TG WS"),
    BYEDPI_ONLY("Только ByeDPI"),
    TG_WS_ONLY("Только TG WS")
}

enum class ServerStatus {
    UNTESTED,
    HEALTHY,
    FAILED
}

enum class ConnectionState {
    DISCONNECTED,
    CONNECTING,
    CONNECTED,
    SWITCHING,
    PAUSED,
    FAILED_CUTOFF
}

enum class ThemeMode(val label: String) {
    LIGHT("Светлая"),
    DARK("Тёмная"),
    AMOLED("AMOLED")
}

enum class LogSeverity(val tag: String) {
    DEBUG("DEBUG"),
    INFO("INFO"),
    WARN("WARN"),
    ERROR("ERROR"),
    CRASH("CRASH")
}

enum class LogCategory(val label: String) {
    SYSTEM("Система"),
    CORE("Xray Core"),
    VPN("VPN"),
    WATCHDOG("Watchdog"),
    IMPORT("Подписки"),
    PING("Пинг"),
    BYPASS("Обход РФ"),
    BYEDPI("ByeDPI"),
    TG_WS("TG WS"),
    UPDATE("Обновления")
}

@Immutable
data class DiagnosticLogRecord(
    val id: String,
    val timestamp: String,
    val severity: LogSeverity,
    val category: LogCategory,
    val message: String,
    val stackTrace: String? = null
)

@Immutable
data class CoreSelfCheck(
    val androidVersion: String,
    val apiLevel: Int,
    val supportedAbis: String,
    val libv2rayPresent: Boolean,
    val libv2rayVersion: String,
    val geoipReady: Boolean,
    val geositeReady: Boolean,
    val lastCrashTimestamp: String?
)

@Immutable
data class ConfigGroup(
    val id: String,
    val name: String,
    val isSubscription: Boolean,
    val url: String? = null,
    val profileTitle: String? = null,
    val uploadBytes: Long? = null,
    val downloadBytes: Long? = null,
    val totalBytes: Long? = null,
    val expireEpochSec: Long? = null,
    val profileUpdateIntervalHours: Int? = null,
    val supportUrl: String? = null,
    val webPageUrl: String? = null,
    val announceText: String? = null,
    val lastUpdatedMillis: Long = System.currentTimeMillis()
)

data class SubscriptionFetchResult(
    val body: String,
    val profileTitle: String? = null,
    val uploadBytes: Long? = null,
    val downloadBytes: Long? = null,
    val totalBytes: Long? = null,
    val expireEpochSec: Long? = null,
    val profileUpdateIntervalHours: Int? = null,
    val supportUrl: String? = null,
    val webPageUrl: String? = null,
    val announceText: String? = null
)

@Immutable
data class VpnServer(
    val id: String,
    val name: String,
    val protocol: VpnProtocol,
    val host: String,
    val port: Int,
    val rawUri: String,
    val subscriptionName: String = "Основная подписка",
    val groupId: String = "default-configs",
    val latencyMs: Int? = null,
    val status: ServerStatus = ServerStatus.UNTESTED,
    val telegramOk: Boolean? = null,
    val googleOk: Boolean? = null
)

@Immutable
data class RussianApp(
    val packageName: String,
    val appName: String,
    val category: String,
    val reason: String,
    val bypassVpn: Boolean = true,
    val isInstalled: Boolean = true,
    val isCustom: Boolean = false
)

@Immutable
data class InstalledAppInfo(
    val packageName: String,
    val appName: String,
    val isSystemApp: Boolean
)

@Immutable
data class RuDomainRule(
    val id: String,
    val pattern: String,
    val type: String, // "tld" | "domain" | "geosite" | "geoip"
    val description: String,
    val enabled: Boolean = true
)

@Immutable
data class WatchdogSettings(
    val enabled: Boolean = true,
    val checkTelegram: Boolean = true,
    val checkGoogle: Boolean = true,
    val intervalSec: Int = 30,
    val failureThreshold: Int = 2,
    val timeoutMs: Int = 2500,
    val pingMaxResponseMs: Int = 120,
    val autoDisconnectWhenEmpty: Boolean = true,
    val autoReconnectOnError: Boolean = true,
    val autoReconnectIntervalMinutes: Int = 15,
    val deprioritizeRussiaInFailover: Boolean = true,
    val pauseDurationMinutes: Int = 15,
    val experimentalFeaturesEnabled: Boolean = false,
    val byeDpiEmergencyEnabled: Boolean = false,
    val byeDpiCmdArgs: String = "-s1 -q1 -Y -Ar -s5 -o1+s -At -f-1 -r1+s -As -s1 -o1+s -An",
    val tgWsProxyEnabled: Boolean = false,
    val tgWsCustomCfDomain: String = "",
    val freeExperimentalServersEnabled: Boolean = false,
    val emergencyFallbackPriority: EmergencyFallbackPriority = EmergencyFallbackPriority.BYEDPI_FIRST
)

@Immutable
data class WatchdogLogEntry(
    val id: String,
    val timestamp: String,
    val level: String, // "info" | "success" | "warning" | "error"
    val message: String
)

@Immutable
data class AppUpdateState(
    val githubRepo: String = "",
    val currentVersionName: String = "",
    val currentVersionCode: Int = 0,
    val isChecking: Boolean = false,
    val isDownloading: Boolean = false,
    val downloadProgress: Int = 0,
    val updateAvailable: Boolean = false,
    val bannerDismissed: Boolean = false,
    val latestTag: String? = null,
    val releaseTitle: String? = null,
    val releaseNotes: String? = null,
    val releasePageUrl: String? = null,
    val apkDownloadUrl: String? = null,
    val apkFileName: String? = null,
    val apkSizeBytes: Long? = null,
    val downloadedApkPath: String? = null,
    val statusMessage: String? = null,
    val errorMessage: String? = null,
    val lastCheckedAtMillis: Long? = null
)
