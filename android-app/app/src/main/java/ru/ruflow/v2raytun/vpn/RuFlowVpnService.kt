package ru.ruflow.v2raytun.vpn

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.VpnService
import android.os.Build
import android.os.ParcelFileDescriptor
import androidx.core.app.NotificationCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import ru.ruflow.v2raytun.MainActivity
import ru.ruflow.v2raytun.core.DiagnosticLogger
import ru.ruflow.v2raytun.core.RuBypassEngine
import ru.ruflow.v2raytun.core.ServerPinger
import ru.ruflow.v2raytun.core.SubscriptionParser
import ru.ruflow.v2raytun.core.XrayConfigBuilder
import ru.ruflow.v2raytun.model.ConnectionState
import ru.ruflow.v2raytun.model.LogCategory
import ru.ruflow.v2raytun.model.RuDomainRule
import ru.ruflow.v2raytun.model.ServerStatus
import ru.ruflow.v2raytun.model.VpnProtocol
import ru.ruflow.v2raytun.model.VpnServer
import ru.ruflow.v2raytun.model.WatchdogLogEntry
import ru.ruflow.v2raytun.model.WatchdogSettings
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

object VpnRuntimeState {
    private val _connectionState = MutableStateFlow(ConnectionState.DISCONNECTED)
    val connectionState: StateFlow<ConnectionState> = _connectionState.asStateFlow()

    private val _activeServer = MutableStateFlow<VpnServer?>(null)
    val activeServer: StateFlow<VpnServer?> = _activeServer.asStateFlow()

    private val _cutoffMessage = MutableStateFlow<String?>(null)
    val cutoffMessage: StateFlow<String?> = _cutoffMessage.asStateFlow()

    private val _pauseResumeAtMillis = MutableStateFlow<Long?>(null)
    val pauseResumeAtMillis: StateFlow<Long?> = _pauseResumeAtMillis.asStateFlow()

    private val _logs = MutableStateFlow<List<WatchdogLogEntry>>(emptyList())
    val logs: StateFlow<List<WatchdogLogEntry>> = _logs.asStateFlow()

    @Volatile
    var serverPool: List<VpnServer> = emptyList()

    @Volatile
    var bypassedPackages: Set<String> = emptySet()

    @Volatile
    var domainRules: List<RuDomainRule> = RuBypassEngine.defaultDomainRules

    @Volatile
    var watchdogSettings: WatchdogSettings = WatchdogSettings()

    /**
     * Fast (<2ms), Main-Thread-safe hydration for Quick Settings Tiles.
     * Reads only SharedPreferences (settings, saved servers, active server) and NEVER runs
     * PackageManager queries so Android SystemUI never stalls or greys out QS tiles.
     */
    fun hydrateLightweightForTile(context: Context) {
        val loadedSettings = SubscriptionParser.loadWatchdogSettings(context)
        watchdogSettings = loadedSettings

        val byeDpiActive = loadedSettings.experimentalFeaturesEnabled && loadedSettings.byeDpiEmergencyEnabled

        if (serverPool.isEmpty()) {
            val savedServers = SubscriptionParser.loadServers(context)
            val combined = if (byeDpiActive) {
                listOf(ByeDpiCoreBridge.buildByeDpiServer(loadedSettings.byeDpiCmdArgs)) +
                    savedServers.filterNot { it.protocol == VpnProtocol.BYEDPI }
            } else {
                savedServers.filterNot { it.protocol == VpnProtocol.BYEDPI }
            }
            if (combined.isNotEmpty()) {
                serverPool = combined
            }
        }

        if (_activeServer.value == null && serverPool.isNotEmpty()) {
            val savedActiveId = SubscriptionParser.loadActiveServerId(context)
            val restored = savedActiveId?.let { id -> serverPool.firstOrNull { it.id == id } }
                ?: selectPreferredInitialServer(serverPool, loadedSettings.deprioritizeRussiaInFailover)
            if (restored != null) {
                _activeServer.value = restored
            }
        }
    }

    /**
     * Hydrates persisted servers, last selected server, Watchdog/pause settings,
     * and installed Russian/Android Auto/custom bypass apps directly from disk.
     * Critical for Android Always-On VPN auto-start after device reboot when MainActivity has not opened yet!
     */
    fun hydrateFromStorage(context: Context) {
        val wasEmpty = serverPool.isEmpty()
        hydrateLightweightForTile(context)
        if (wasEmpty && serverPool.isNotEmpty()) {
            DiagnosticLogger.info(
                LogCategory.VPN,
                "Автозагрузка из памяти: восстановлено ${serverPool.size} серверов"
            )
        }

        if (bypassedPackages.isEmpty()) {
            val scannedApps = RuBypassEngine.scanInstalledRussianApps(context)
            bypassedPackages = scannedApps
                .filter { it.bypassVpn }
                .map { it.packageName }
                .toSet()
        }
    }

    fun selectPreferredInitialServer(
        servers: List<VpnServer>,
        deprioritizeRussia: Boolean = watchdogSettings.deprioritizeRussiaInFailover
    ): VpnServer? {
        if (servers.isEmpty()) return null
        // Always prefer real VPN servers over emergency ByeDPI unless no regular VPN server exists
        val regularServers = servers.filter { it.protocol != VpnProtocol.BYEDPI }
        val basePool = if (regularServers.isNotEmpty()) regularServers else servers
        val nonFailed = basePool.filter { it.status != ServerStatus.FAILED }
        val pool = if (nonFailed.isNotEmpty()) nonFailed else basePool
        return if (deprioritizeRussia) {
            pool.minWithOrNull(
                compareBy<VpnServer> { RuBypassEngine.isRussiaServer(it) }
                    .thenBy { it.latencyMs ?: Int.MAX_VALUE }
            )
        } else {
            pool.minByOrNull { it.latencyMs ?: Int.MAX_VALUE }
        }
    }

    fun setConnectionState(state: ConnectionState) {
        _connectionState.value = state
    }

    fun setActiveServer(server: VpnServer?) {
        _activeServer.value = server
    }

    fun setCutoffMessage(message: String?) {
        _cutoffMessage.value = message
    }

    fun setPauseResumeAtMillis(resumeAtMillis: Long?) {
        _pauseResumeAtMillis.value = resumeAtMillis
    }

    fun addLog(level: String, message: String) {
        val time = SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date())
        val entry = WatchdogLogEntry(
            id = UUID.randomUUID().toString(),
            timestamp = time,
            level = level,
            message = message
        )
        _logs.value = (listOf(entry) + _logs.value).take(60)
        when (level) {
            "error" -> DiagnosticLogger.error(LogCategory.WATCHDOG, message)
            "warning" -> DiagnosticLogger.warn(LogCategory.WATCHDOG, message)
            else -> DiagnosticLogger.info(LogCategory.WATCHDOG, message)
        }
    }

    fun clearLogs() {
        _logs.value = emptyList()
    }
}

class RuFlowVpnService : VpnService() {

    companion object {
        const val ACTION_START = "ru.ruflow.v2raytun.ACTION_START"
        const val ACTION_STOP = "ru.ruflow.v2raytun.ACTION_STOP"
        const val ACTION_PAUSE_15M = "ru.ruflow.v2raytun.ACTION_PAUSE_15M"
        const val ACTION_SWITCH_NEXT = "ru.ruflow.v2raytun.ACTION_SWITCH_NEXT"
        const val ACTION_REFRESH_NOTIFICATION = "ru.ruflow.v2raytun.ACTION_REFRESH_NOTIFICATION"

        private const val CHANNEL_STATUS = "ruflow_vpn_status"
        private const val CHANNEL_ALERTS = "ruflow_watchdog_alerts"
        private const val NOTIF_STATUS_ID = 1001
        private const val NOTIF_CUTOFF_ID = 1002
    }

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var vpnInterface: ParcelFileDescriptor? = null
    private var watchdogJob: Job? = null
    private var pauseJob: Job? = null
    private var bootStartJob: Job? = null
    private var pausedServer: VpnServer? = null
    private var lastBypassedCount: Int = 0
    private val failedIdsInSession = LinkedHashSet<String>()

    override fun onCreate() {
        super.onCreate()
        DiagnosticLogger.init(this)
        ensureNotificationChannels()
        VpnRuntimeState.hydrateFromStorage(this)
        DiagnosticLogger.info(LogCategory.VPN, "RuFlowVpnService.onCreate() завершён")
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // Hydrate persisted servers/settings/bypass rules in case Android started VpnService directly on reboot
        VpnRuntimeState.hydrateFromStorage(this)

        val isSystemAutoStart = intent == null || intent.action == SERVICE_INTERFACE
        val action = if (isSystemAutoStart) ACTION_START else (intent?.action ?: ACTION_START)
        DiagnosticLogger.info(
            LogCategory.VPN,
            "onStartCommand action=$action (autoStart=$isSystemAutoStart, pool=${VpnRuntimeState.serverPool.size})"
        )

        when (action) {
            ACTION_STOP -> {
                bootStartJob?.cancel()
                stopVpnInternal("VPN отключён пользователем.", isOutageCutoff = false)
                return START_NOT_STICKY
            }
            ACTION_PAUSE_15M -> {
                bootStartJob?.cancel()
                pauseVpnForConfiguredDuration()
                return START_STICKY
            }
            ACTION_REFRESH_NOTIFICATION -> {
                refreshActiveNotification()
                return START_STICKY
            }
            ACTION_SWITCH_NEXT -> {
                serviceScope.launch {
                    val current = VpnRuntimeState.activeServer.value
                    if (current != null) failedIdsInSession.add(current.id)
                    attemptFailoverSwitch("Ручной тест автопереключения")
                }
                return START_STICKY
            }
            else -> {
                cancelPauseTimer()
                bootStartJob?.cancel()
                failedIdsInSession.clear()
                VpnRuntimeState.setCutoffMessage(null)

                val target = resolveStartupTargetServer()
                if (target == null) {
                    stopVpnInternal(
                        "Нет сохранённых серверов. Откройте приложение и добавьте конфиг или подписку.",
                        isOutageCutoff = true
                    )
                    return START_NOT_STICKY
                }

                if (isSystemAutoStart && !ServerPinger.hasActiveInternet(this)) {
                    // Android Always-On VPN booted before cellular/Wi-Fi initialized — wait gracefully instead of failing!
                    VpnRuntimeState.setConnectionState(ConnectionState.CONNECTING)
                    VpnRuntimeState.setActiveServer(target)
                    QuickSettingsTileUpdater.requestUpdateAll(this)
                    startForegroundCompat(
                        buildStatusNotification(
                            title = "Экстремистов.net · Ожидание сети...",
                            text = "Автозапуск после перезагрузки · ${target.name}"
                        )
                    )
                    bootStartJob = serviceScope.launch {
                        DiagnosticLogger.info(
                            LogCategory.VPN,
                            "Автозапуск после перезагрузки: ждём появления сети до 25 сек..."
                        )
                        var waited = 0
                        while (isActive && !ServerPinger.hasActiveInternet(this@RuFlowVpnService) && waited < 25) {
                            delay(1000L)
                            waited++
                        }
                        VpnRuntimeState.hydrateFromStorage(this@RuFlowVpnService)
                        val readyTarget = resolveStartupTargetServer() ?: target
                        startTunnelForServer(readyTarget)
                    }
                } else {
                    startTunnelForServer(target)
                }
                return START_STICKY
            }
        }
    }

    private fun resolveStartupTargetServer(): VpnServer? {
        val deprioritizeRu = VpnRuntimeState.watchdogSettings.deprioritizeRussiaInFailover
        return VpnRuntimeState.activeServer.value
            ?: pausedServer
            ?: VpnRuntimeState.selectPreferredInitialServer(VpnRuntimeState.serverPool, deprioritizeRu)
            ?: VpnRuntimeState.serverPool.firstOrNull()
    }

    override fun onRevoke() {
        DiagnosticLogger.warn(LogCategory.VPN, "Системное разрешение VPN отозвано (onRevoke)")
        stopVpnInternal("Системное разрешение VPN отозвано.", isOutageCutoff = false)
        super.onRevoke()
    }

    override fun onDestroy() {
        DiagnosticLogger.info(LogCategory.VPN, "RuFlowVpnService.onDestroy()")
        bootStartJob?.cancel()
        cancelPauseTimer()
        watchdogJob?.cancel()
        XrayCoreBridge.stopCore()
        ByeDpiCoreBridge.stop()
        runCatching { vpnInterface?.close() }
        vpnInterface = null
        serviceScope.cancel()
        super.onDestroy()
    }

    private fun cancelPauseTimer() {
        pauseJob?.cancel()
        pauseJob = null
        VpnRuntimeState.setPauseResumeAtMillis(null)
    }

    private fun currentPauseMinutes(): Int =
        VpnRuntimeState.watchdogSettings.pauseDurationMinutes.coerceIn(1, 720)

    private fun refreshActiveNotification() {
        val state = VpnRuntimeState.connectionState.value
        val active = VpnRuntimeState.activeServer.value
        if (state == ConnectionState.CONNECTED && active != null) {
            updateStatusNotification(
                title = "Экстремистов.net · ${active.name}",
                text = "В обходе $lastBypassedCount прил. · Watchdog TG/Google активен"
            )
        }
        QuickSettingsTileUpdater.requestUpdateAll(this)
    }

    private fun pauseVpnForConfiguredDuration() {
        watchdogJob?.cancel()
        watchdogJob = null
        cancelPauseTimer()

        val pauseMinutes = currentPauseMinutes()
        val pauseDurationMs = pauseMinutes * 60L * 1000L

        val serverToResume = resolveStartupTargetServer()
        pausedServer = serverToResume

        // Stop Xray core, ByeDPI, and close TUN immediately so VPN is completely off during the pause
        XrayCoreBridge.stopCore()
        ByeDpiCoreBridge.stop()
        runCatching { vpnInterface?.close() }
        vpnInterface = null

        val resumeAtMillis = System.currentTimeMillis() + pauseDurationMs
        val resumeTimeStr = SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(resumeAtMillis))

        VpnRuntimeState.setPauseResumeAtMillis(resumeAtMillis)
        VpnRuntimeState.setConnectionState(ConnectionState.PAUSED)
        QuickSettingsTileUpdater.requestUpdateAll(this)
        VpnRuntimeState.addLog(
            "info",
            "VPN отключён на $pauseMinutes мин. Автоматическое включение в $resumeTimeStr."
        )

        startForegroundCompat(
            buildPausedNotification(
                pauseMinutes = pauseMinutes,
                resumeTimeStr = resumeTimeStr,
                serverName = serverToResume?.name
            )
        )

        pauseJob = serviceScope.launch {
            delay(pauseDurationMs)
            VpnRuntimeState.setPauseResumeAtMillis(null)
            VpnRuntimeState.hydrateFromStorage(this@RuFlowVpnService)
            val target = pausedServer ?: resolveStartupTargetServer()
            if (target != null) {
                VpnRuntimeState.addLog(
                    "info",
                    "Пауза $pauseMinutes мин завершена — автоматически включаю «${target.name}»."
                )
                startTunnelForServer(target)
            } else {
                stopVpnInternal("Пауза завершена, сервер не выбран.", isOutageCutoff = false)
            }
        }
    }

    private fun startTunnelForServer(server: VpnServer, startWatchdog: Boolean = true): Boolean {
        try {
            cancelPauseTimer()
            pausedServer = server
            VpnRuntimeState.setConnectionState(ConnectionState.CONNECTING)
            VpnRuntimeState.setActiveServer(server)
            SubscriptionParser.saveActiveServerId(this, server.id)
            QuickSettingsTileUpdater.requestUpdateAll(this)

            startForegroundCompat(
                buildStatusNotification(
                    title = "Экстремистов.net · Подключение...",
                    text = "${server.name} · Обход РФ и Android Auto активен"
                )
            )

            // Stop previous Xray core and ByeDPI BEFORE closing old TUN interface
            XrayCoreBridge.stopCore()
            ByeDpiCoreBridge.stop()
            runCatching { vpnInterface?.close() }
            vpnInterface = null

            val isByeDpi = server.protocol == VpnProtocol.BYEDPI
            val nativeByeDpiReady = if (isByeDpi) {
                ByeDpiCoreBridge.start(VpnRuntimeState.watchdogSettings.byeDpiCmdArgs)
            } else {
                false
            }

            val builder = Builder()
                .setSession("Экстремистов.net · ${server.name}")
                .setMtu(1500)
                .addAddress("10.16.0.2", 30)
                .addRoute("0.0.0.0", 0)
                .addDnsServer("1.1.1.1")

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                builder.setMetered(false)
            }

            // Exclude our own client from VPN loop so Xray & ByeDPI outbound sockets reach the real internet
            runCatching { builder.addDisallowedApplication(packageName) }

            // Automatically bypass installed Russian apps + Smart Home + Android Auto + user custom apps
            var bypassedCount = 0
            for (pkg in VpnRuntimeState.bypassedPackages) {
                if (pkg == packageName) continue
                if (runCatching { builder.addDisallowedApplication(pkg) }.isSuccess) {
                    bypassedCount++
                }
            }
            lastBypassedCount = bypassedCount
            DiagnosticLogger.info(
                LogCategory.BYPASS,
                "Split-tunnel применён: обойдено $bypassedCount приложений (РФ + Умный дом + Android Auto + свои)"
            )

            val tun = builder.establish()
            if (tun == null) {
                DiagnosticLogger.error(
                    LogCategory.VPN,
                    "VpnService.Builder.establish() вернул null — проверьте разрешение VPN."
                )
                stopVpnInternal("Не удалось создать VPN-интерфейс Android (establish == null).", isOutageCutoff = true)
                return false
            }
            vpnInterface = tun
            DiagnosticLogger.info(LogCategory.VPN, "TUN-интерфейс создан (fd=${tun.fd}, mtu=1500, dns=1.1.1.1->xray-dns-out)")

            val configJson = XrayConfigBuilder.buildConfigJson(
                server = server,
                rules = VpnRuntimeState.domainRules,
                useLocalByeDpiSocks = nativeByeDpiReady
            )
            val coreStarted = XrayCoreBridge.saveAndStartCore(this, configJson, tun.fd)
            if (!coreStarted) {
                ByeDpiCoreBridge.stop()
                DiagnosticLogger.error(
                    LogCategory.CORE,
                    "Xray core не стартовал для «${server.name}». Проверьте вкладку «Логи»."
                )
                stopVpnInternal(
                    "Не удалось запустить ядро Xray для «${server.name}». Подробности на вкладке «Логи».",
                    isOutageCutoff = true
                )
                return false
            }

            VpnRuntimeState.setConnectionState(ConnectionState.CONNECTED)
            QuickSettingsTileUpdater.requestUpdateAll(this)
            val modeDetails = if (isByeDpi) {
                if (nativeByeDpiReady) "ByeDPI (ciadpi 127.0.0.1:${ByeDpiCoreBridge.BYEDPI_PORT})" else "ByeDPI TLS-fragment fallback"
            } else {
                server.protocol.label
            }
            VpnRuntimeState.addLog(
                "success",
                "Подключён к «${server.name}» ($modeDetails). В обходе: $bypassedCount прил. · TUN + Xray=ОК"
            )

            updateStatusNotification(
                title = "Экстремистов.net · ${server.name}",
                text = "В обходе $bypassedCount прил. · Watchdog TG/Google активен"
            )

            if (startWatchdog) {
                startWatchdogLoop(server)
            }
            return true
        } catch (err: Throwable) {
            ByeDpiCoreBridge.stop()
            DiagnosticLogger.error(
                LogCategory.VPN,
                "Критическая ошибка старта туннеля для «${server.name}»: ${err.javaClass.simpleName}: ${err.message}",
                err
            )
            stopVpnInternal(
                "Ошибка запуска VPN: ${err.message ?: err.javaClass.simpleName}",
                isOutageCutoff = true
            )
            return false
        }
    }

    private fun startWatchdogLoop(server: VpnServer) {
        watchdogJob?.cancel()
        val settings = VpnRuntimeState.watchdogSettings
        if (!settings.enabled) return

        watchdogJob = serviceScope.launch {
            var consecutiveFailures = 0
            var loggedOfflineWait = false
            // Brief warm-up delay so Xray TUN + TLS/Reality/Hysteria2 handshake settles before first check
            delay(4000L)

            while (isActive) {
                val liveSettings = VpnRuntimeState.watchdogSettings
                if (!liveSettings.enabled) break
                val active = VpnRuntimeState.activeServer.value ?: break

                // Do NOT falsely fail/disconnect when the phone itself temporarily has no cellular/Wi-Fi (e.g. reboot or elevator)
                if (!ServerPinger.hasActiveInternet(this@RuFlowVpnService)) {
                    if (!loggedOfflineWait) {
                        DiagnosticLogger.info(
                            LogCategory.WATCHDOG,
                            "Сеть на устройстве временно недоступна — Watchdog ждёт восстановления интернета."
                        )
                        loggedOfflineWait = true
                    }
                    delay(5000L)
                    continue
                }
                loggedOfflineWait = false

                val targetProbe = ServerPinger.probeActiveTunnelTelegramAndGoogle(
                    checkTelegram = liveSettings.checkTelegram,
                    checkGoogle = liveSettings.checkGoogle
                )

                val ok = targetProbe.isHealthy(liveSettings.checkTelegram, liveSettings.checkGoogle)

                if (ok) {
                    consecutiveFailures = 0
                    val updated = active.copy(
                        latencyMs = targetProbe.avgLatencyMs ?: active.latencyMs,
                        status = ServerStatus.HEALTHY,
                        telegramOk = targetProbe.telegramOk,
                        googleOk = targetProbe.googleOk
                    )
                    VpnRuntimeState.setActiveServer(updated)
                } else {
                    consecutiveFailures++
                    VpnRuntimeState.addLog(
                        "warning",
                        "Сбой проверки через туннель «${active.name}» ($consecutiveFailures/${liveSettings.failureThreshold}): " +
                            "TG=${if (targetProbe.telegramOk) "ОК" else "СБОЙ"}, Google=${if (targetProbe.googleOk) "ОК" else "СБОЙ"}"
                    )
                    if (consecutiveFailures >= liveSettings.failureThreshold) {
                        failedIdsInSession.add(active.id)
                        attemptFailoverSwitch("Нет ответа Telegram/Google через «${active.name}»")
                        break
                    }
                }
                delay(liveSettings.intervalSec.coerceAtLeast(5) * 1000L)
            }
        }
    }

    private suspend fun attemptFailoverSwitch(reason: String) {
        VpnRuntimeState.hydrateFromStorage(this)
        VpnRuntimeState.setConnectionState(ConnectionState.SWITCHING)
        QuickSettingsTileUpdater.requestUpdateAll(this)
        val settings = VpnRuntimeState.watchdogSettings
        val deprioritizeRu = settings.deprioritizeRussiaInFailover
        VpnRuntimeState.addLog(
            "warning",
            "$reason — ищу рабочий конфиг через Xray" +
                if (deprioritizeRu) " (серверы РФ в конце очереди)..." else "..."
        )

        // Phase 1: Try ONLY regular VPN servers first (NEVER ByeDPI while any regular VPN server might work)
        val rawCandidates = VpnRuntimeState.serverPool
            .filter {
                it.protocol != VpnProtocol.BYEDPI &&
                    it.id !in failedIdsInSession &&
                    it.status != ServerStatus.FAILED
            }

        // If deprioritizeRussiaInFailover is enabled, move Russia/Moscow servers to the very bottom as last resort
        // WITHOUT modifying the user's main pinged server list order!
        val candidates = if (deprioritizeRu) {
            rawCandidates.sortedWith(
                compareBy<VpnServer> { RuBypassEngine.isRussiaServer(it) }
                    .thenBy { it.latencyMs ?: Int.MAX_VALUE }
            )
        } else {
            rawCandidates.sortedBy { it.latencyMs ?: Int.MAX_VALUE }
        }

        for (candidate in candidates) {
            val (tested, _) = ServerPinger.pingSingleServerReal(this, candidate)
            if (tested.status == ServerStatus.HEALTHY) {
                val ruNote = if (deprioritizeRu && RuBypassEngine.isRussiaServer(tested)) {
                    " [резервный РФ]"
                } else {
                    ""
                }
                VpnRuntimeState.addLog(
                    "success",
                    "Автопереключение на рабочий сервер «${tested.name}»$ruNote (${tested.latencyMs} мс)."
                )
                startTunnelForServer(tested)
                return
            } else {
                failedIdsInSession.add(candidate.id)
            }
        }

        // Phase 2: Emergency ByeDPI fallback — activated ONLY when NO regular VPN servers work at all!
        val byeDpiEnabled = settings.experimentalFeaturesEnabled && settings.byeDpiEmergencyEnabled
        var byeDpiAttemptedOrFailed = ByeDpiCoreBridge.BYEDPI_SERVER_ID in failedIdsInSession
        if (byeDpiEnabled && !byeDpiAttemptedOrFailed) {
            byeDpiAttemptedOrFailed = true
            VpnRuntimeState.addLog(
                "warning",
                "Рабочие VPN-серверы не найдены — запускаю экстренный режим ByeDPI (🇷🇺)..."
            )
            val byeDpiServer = ByeDpiCoreBridge.buildByeDpiServer(settings.byeDpiCmdArgs)
            val started = startTunnelForServer(byeDpiServer, startWatchdog = false)
            if (started) {
                delay(2500L)
                val probe = ServerPinger.probeActiveTunnelTelegramAndGoogle(
                    checkTelegram = settings.checkTelegram,
                    checkGoogle = settings.checkGoogle
                )
                if (probe.isHealthy(settings.checkTelegram, settings.checkGoogle)) {
                    val verified = byeDpiServer.copy(
                        latencyMs = probe.avgLatencyMs,
                        status = ServerStatus.HEALTHY,
                        telegramOk = probe.telegramOk,
                        googleOk = probe.googleOk
                    )
                    VpnRuntimeState.setActiveServer(verified)
                    VpnRuntimeState.addLog(
                        "success",
                        "Экстренный режим ByeDPI (🇷🇺) активен и отвечает (${probe.avgLatencyMs ?: "—"} мс)."
                    )
                    startWatchdogLoop(verified)
                    return
                } else {
                    failedIdsInSession.add(ByeDpiCoreBridge.BYEDPI_SERVER_ID)
                    VpnRuntimeState.addLog(
                        "error",
                        "Экстренный режим ByeDPI не ответил: TG=${if (probe.telegramOk) "ОК" else "СБОЙ"}, Google=${if (probe.googleOk) "ОК" else "СБОЙ"}."
                    )
                }
            } else {
                failedIdsInSession.add(ByeDpiCoreBridge.BYEDPI_SERVER_ID)
            }
        }

        // Phase 3: Nothing works -> full disconnect + high-priority Android alert
        if (settings.autoDisconnectWhenEmpty) {
            val cutoffText = if (byeDpiEnabled && byeDpiAttemptedOrFailed) {
                "Нет рабочих VPN-серверов, и экстренный режим ByeDPI не ответил (Telegram и Google недоступны). VPN полностью отключён."
            } else {
                "Рабочие VPN-конфиги не найдены (Telegram и Google недоступны ни через один сервер). VPN полностью отключён."
            }
            stopVpnInternal(cutoffText, isOutageCutoff = true)
        } else {
            VpnRuntimeState.setConnectionState(ConnectionState.CONNECTED)
            VpnRuntimeState.addLog("error", "Рабочие альтернативные серверы не найдены; автоотключение выключено в настройках.")
        }
    }

    private fun stopVpnInternal(message: String, isOutageCutoff: Boolean) {
        bootStartJob?.cancel()
        bootStartJob = null
        cancelPauseTimer()
        watchdogJob?.cancel()
        watchdogJob = null
        XrayCoreBridge.stopCore()
        ByeDpiCoreBridge.stop()
        runCatching { vpnInterface?.close() }
        vpnInterface = null

        if (isOutageCutoff) {
            VpnRuntimeState.setConnectionState(ConnectionState.FAILED_CUTOFF)
            VpnRuntimeState.setCutoffMessage(message)
            VpnRuntimeState.addLog("error", message)
            postCutoffNotification(message)
        } else {
            VpnRuntimeState.setConnectionState(ConnectionState.DISCONNECTED)
            VpnRuntimeState.addLog("info", message)
        }
        QuickSettingsTileUpdater.requestUpdateAll(this)

        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun startForegroundCompat(notification: Notification) {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                startForeground(
                    NOTIF_STATUS_ID,
                    notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
                )
            } else {
                startForeground(NOTIF_STATUS_ID, notification)
            }
        } catch (err: Throwable) {
            DiagnosticLogger.error(LogCategory.VPN, "Ошибка startForeground(): ${err.message}", err)
            throw err
        }
    }

    private fun updateStatusNotification(title: String, text: String) {
        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        manager.notify(NOTIF_STATUS_ID, buildStatusNotification(title, text))
    }

    private fun serviceActionPendingIntent(action: String, requestCode: Int): PendingIntent {
        val intent = Intent(this, RuFlowVpnService::class.java).apply {
            this.action = action
        }
        return PendingIntent.getService(
            this,
            requestCode,
            intent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
    }

    private fun buildStatusNotification(title: String, text: String): Notification {
        val openIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val stopPendingIntent = serviceActionPendingIntent(ACTION_STOP, 10)
        val pausePendingIntent = serviceActionPendingIntent(ACTION_PAUSE_15M, 11)
        val pauseMinutes = currentPauseMinutes()

        return NotificationCompat.Builder(this, CHANNEL_STATUS)
            .setSmallIcon(android.R.drawable.ic_lock_lock)
            .setContentTitle(title)
            .setContentText(text)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(openIntent)
            .addAction(
                android.R.drawable.ic_menu_close_clear_cancel,
                "Выключить",
                stopPendingIntent
            )
            .addAction(
                android.R.drawable.ic_media_pause,
                "Откл. на $pauseMinutes мин",
                pausePendingIntent
            )
            .build()
    }

    private fun buildPausedNotification(
        pauseMinutes: Int,
        resumeTimeStr: String,
        serverName: String?
    ): Notification {
        val openIntent = PendingIntent.getActivity(
            this,
            2,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val resumePendingIntent = serviceActionPendingIntent(ACTION_START, 12)
        val stopPendingIntent = serviceActionPendingIntent(ACTION_STOP, 13)
        val details = if (!serverName.isNullOrBlank()) {
            "Автоподключение в $resumeTimeStr · $serverName"
        } else {
            "Автоподключение в $resumeTimeStr"
        }

        return NotificationCompat.Builder(this, CHANNEL_STATUS)
            .setSmallIcon(android.R.drawable.ic_media_pause)
            .setContentTitle("Экстремистов.net · Пауза $pauseMinutes мин")
            .setContentText(details)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(openIntent)
            .addAction(
                android.R.drawable.ic_media_play,
                "Включить сейчас",
                resumePendingIntent
            )
            .addAction(
                android.R.drawable.ic_menu_close_clear_cancel,
                "Выключить",
                stopPendingIntent
            )
            .build()
    }

    private fun postCutoffNotification(body: String) {
        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val openIntent = PendingIntent.getActivity(
            this,
            1,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val alert = NotificationCompat.Builder(this, CHANNEL_ALERTS)
            .setSmallIcon(android.R.drawable.stat_notify_error)
            .setContentTitle("Экстремистов.net — нет рабочих серверов")
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            .setContentIntent(openIntent)
            .build()
        manager.notify(NOTIF_CUTOFF_ID, alert)
    }

    private fun ensureNotificationChannels() {
        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val statusChannel = NotificationChannel(
            CHANNEL_STATUS,
            "Статус VPN-туннеля",
            NotificationManager.IMPORTANCE_LOW
        )
        val alertChannel = NotificationChannel(
            CHANNEL_ALERTS,
            "Аварийное отключение VPN",
            NotificationManager.IMPORTANCE_HIGH
        )
        manager.createNotificationChannel(statusChannel)
        manager.createNotificationChannel(alertChannel)
    }
}
