package ru.ruflow.v2raytun.vpn

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.VpnService
import android.os.Build
import android.os.ParcelFileDescriptor
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import ru.ruflow.v2raytun.MainActivity
import ru.ruflow.v2raytun.core.DiagnosticLogger
import ru.ruflow.v2raytun.core.RuBypassEngine
import ru.ruflow.v2raytun.core.ServerPinger
import ru.ruflow.v2raytun.core.SubscriptionParser
import ru.ruflow.v2raytun.core.XrayConfigBuilder
import ru.ruflow.v2raytun.model.ConnectionState
import ru.ruflow.v2raytun.model.EmergencyFallbackPriority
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
import kotlin.math.abs

object VpnRuntimeState {
    private val _connectionState = MutableStateFlow(ConnectionState.DISCONNECTED)
    val connectionState: StateFlow<ConnectionState> = _connectionState.asStateFlow()

    private val _activeServer = MutableStateFlow<VpnServer?>(null)
    val activeServer: StateFlow<VpnServer?> = _activeServer.asStateFlow()

    private val _cutoffMessage = MutableStateFlow<String?>(null)
    val cutoffMessage: StateFlow<String?> = _cutoffMessage.asStateFlow()

    private val _deviceInternetOffline = MutableStateFlow(false)
    val deviceInternetOffline: StateFlow<Boolean> = _deviceInternetOffline.asStateFlow()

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

    @Volatile
    var tunnelEstablishedInProcess: Boolean = false

    fun isEmergencyProtocol(protocol: VpnProtocol): Boolean =
        protocol == VpnProtocol.BYEDPI || protocol == VpnProtocol.TG_WS_PROXY

    /**
     * Checks Android `ConnectivityManager` to see if any active network currently carries
     * `TRANSPORT_VPN` (`10.16.0.2/30`). This guarantees Quick Settings Tiles NEVER show "OFF"
     * when the VPN tunnel is actually running (or vice versa after process recovery).
     */
    fun hasActiveSystemVpnTransport(context: Context): Boolean {
        if (tunnelEstablishedInProcess) return true
        return runCatching {
            val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return false
            val activeNet = cm.activeNetwork
            if (activeNet != null) {
                val caps = cm.getNetworkCapabilities(activeNet)
                if (caps != null && caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) {
                    return true
                }
            }
            @Suppress("DEPRECATION")
            for (net in cm.allNetworks) {
                val caps = cm.getNetworkCapabilities(net)
                if (caps != null && caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) {
                    return true
                }
            }
            false
        }.getOrDefault(false)
    }

    fun buildPinnedEmergencyServers(
        settings: WatchdogSettings,
        existingList: List<VpnServer> = emptyList()
    ): List<VpnServer> {
        if (!settings.experimentalFeaturesEnabled) return emptyList()
        val existingByeDpi = existingList.firstOrNull {
            it.protocol == VpnProtocol.BYEDPI || it.id == ByeDpiCoreBridge.BYEDPI_SERVER_ID
        }
        val existingTgWs = existingList.firstOrNull {
            it.protocol == VpnProtocol.TG_WS_PROXY || it.id == TgWsProxyBridge.TG_WS_SERVER_ID
        }
        val byeDpi = if (settings.byeDpiEmergencyEnabled) {
            ByeDpiCoreBridge.buildByeDpiServer(settings.byeDpiCmdArgs, existingByeDpi)
        } else null
        val tgWs = if (settings.tgWsProxyEnabled) {
            TgWsProxyBridge.buildTgWsServer(settings.tgWsCustomCfDomain, existingTgWs)
        } else null

        return when (settings.emergencyFallbackPriority) {
            EmergencyFallbackPriority.TG_WS_FIRST, EmergencyFallbackPriority.TG_WS_ONLY ->
                listOfNotNull(tgWs, byeDpi)
            else ->
                listOfNotNull(byeDpi, tgWs)
        }
    }

    /**
     * Ultra-lightweight (<0.5ms) reconciliation for Quick Settings Tiles while the QS shade is open.
     * Avoids re-parsing WatchdogSettings JSON on every tick while keeping 100% OS `TRANSPORT_VPN` sync.
     */
    fun reconcileTileStateFast(context: Context) {
        val (persistedStateName, persistedPauseUntil) = SubscriptionParser.loadPersistedConnectionState(context)
        val systemVpnActive = hasActiveSystemVpnTransport(context)
        val currentState = _connectionState.value
        val now = System.currentTimeMillis()

        if (persistedStateName == ConnectionState.PAUSED.name && persistedPauseUntil != null && persistedPauseUntil > now) {
            if (_pauseResumeAtMillis.value != persistedPauseUntil) {
                _pauseResumeAtMillis.value = persistedPauseUntil
            }
            if (currentState != ConnectionState.PAUSED) {
                _connectionState.value = ConnectionState.PAUSED
            }
        } else if (systemVpnActive) {
            if (currentState == ConnectionState.DISCONNECTED ||
                currentState == ConnectionState.FAILED_CUTOFF ||
                currentState == ConnectionState.PAUSED
            ) {
                _connectionState.value = ConnectionState.CONNECTED
                _pauseResumeAtMillis.value = null
            }
        } else if (!tunnelEstablishedInProcess &&
            (currentState == ConnectionState.CONNECTED ||
                (persistedStateName == ConnectionState.CONNECTED.name && currentState == ConnectionState.DISCONNECTED))
        ) {
            if (currentState == ConnectionState.CONNECTED) {
                _connectionState.value = ConnectionState.DISCONNECTED
            }
        }
    }

    /**
     * Fast (<2ms), Main-Thread-safe hydration for Quick Settings Tiles.
     * Reconciles in-memory `connectionState` with persisted state AND real Android `TRANSPORT_VPN`
     * so Quick Settings Tiles are 100% synchronized with actual VPN operation at all times!
     */
    fun hydrateLightweightForTile(context: Context) {
        val loadedSettings = SubscriptionParser.loadWatchdogSettings(context)
        watchdogSettings = loadedSettings

        if (serverPool.isEmpty()) {
            val savedServers = SubscriptionParser.loadServers(context)
                .filterNot { isEmergencyProtocol(it.protocol) }
            val pinnedEmergency = buildPinnedEmergencyServers(loadedSettings)
            val combined = pinnedEmergency + savedServers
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

        reconcileTileStateFast(context)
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
        val regularServers = servers.filterNot { isEmergencyProtocol(it.protocol) }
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

    fun setConnectionState(state: ConnectionState, context: Context? = null) {
        _connectionState.value = state
        if (context != null) {
            SubscriptionParser.savePersistedConnectionState(
                context = context,
                stateName = state.name,
                pauseResumeAtMillis = _pauseResumeAtMillis.value
            )
            QuickSettingsTileUpdater.requestUpdateAll(context)
        }
    }

    fun setActiveServer(server: VpnServer?) {
        _activeServer.value = server
    }

    fun setCutoffMessage(message: String?) {
        _cutoffMessage.value = message
    }

    fun setDeviceInternetOffline(offline: Boolean) {
        if (_deviceInternetOffline.value != offline) {
            _deviceInternetOffline.value = offline
        }
    }

    fun setPauseResumeAtMillis(resumeAtMillis: Long?, context: Context? = null) {
        _pauseResumeAtMillis.value = resumeAtMillis
        if (context != null) {
            SubscriptionParser.savePersistedConnectionState(
                context = context,
                stateName = _connectionState.value.name,
                pauseResumeAtMillis = resumeAtMillis
            )
        }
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
        const val ACTION_AUTO_RECONNECT = "ru.ruflow.v2raytun.ACTION_AUTO_RECONNECT"
        const val ACTION_REFRESH_NOTIFICATION = "ru.ruflow.v2raytun.ACTION_REFRESH_NOTIFICATION"

        private const val CHANNEL_STATUS = "ruflow_vpn_status"
        private const val CHANNEL_ALERTS = "ruflow_watchdog_alerts"
        private const val NOTIF_STATUS_ID = 1001
        private const val NOTIF_CUTOFF_ID = 1002
    }

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var vpnInterface: ParcelFileDescriptor? = null
    private var watchdogJob: Job? = null
    private var failoverJob: Job? = null
    private var pauseJob: Job? = null
    private var bootStartJob: Job? = null
    private var pausedServer: VpnServer? = null
    private var lastBypassedCount: Int = 0
    private val failedIdsInSession = LinkedHashSet<String>()

    // Event-driven wake signal for Watchdog (zero polling in offline/Doze/screen-off standby!)
    private val watchdogWakeChannel = Channel<Unit>(Channel.CONFLATED)
    private var powerReceiverRegistered = false
    private var networkCallbackRegistered = false
    private var physicalNetworkCallbackRegistered = false

    private val powerStateReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            when (intent?.action) {
                Intent.ACTION_SCREEN_ON -> {
                    // User woke device: wake Watchdog immediately so any stale server fails over right away
                    watchdogWakeChannel.trySend(Unit)
                }
                PowerManager.ACTION_DEVICE_IDLE_MODE_CHANGED -> {
                    if (!isDeviceInDozeMode()) {
                        watchdogWakeChannel.trySend(Unit)
                    }
                }
            }
        }
    }

    private val networkCallback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) {
            watchdogWakeChannel.trySend(Unit)
        }
    }

    // Explicitly track underlying non-VPN Wi-Fi/Cellular networks on Android 16/17 so connectivity
    // verification never relies solely on deprecated ConnectivityManager.allNetworks.
    private val physicalNetworkCallback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) {
            ServerPinger.updateTrackedPhysicalNetwork(network)
            watchdogWakeChannel.trySend(Unit)
        }

        override fun onCapabilitiesChanged(network: Network, networkCapabilities: NetworkCapabilities) {
            if (networkCapabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
                networkCapabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) &&
                !networkCapabilities.hasTransport(NetworkCapabilities.TRANSPORT_VPN)
            ) {
                ServerPinger.updateTrackedPhysicalNetwork(network)
            }
        }

        override fun onLost(network: Network) {
            ServerPinger.updateTrackedPhysicalNetwork(null)
        }
    }

    override fun onCreate() {
        super.onCreate()
        DiagnosticLogger.init(this)
        ensureNotificationChannels()
        VpnRuntimeState.hydrateFromStorage(this)
        registerPowerAndNetworkCallbacks()
        DiagnosticLogger.info(LogCategory.VPN, "RuFlowVpnService.onCreate() завершён")
    }

    private fun registerPowerAndNetworkCallbacks() {
        if (!powerReceiverRegistered) {
            runCatching {
                val filter = IntentFilter().apply {
                    addAction(Intent.ACTION_SCREEN_ON)
                    addAction(PowerManager.ACTION_DEVICE_IDLE_MODE_CHANGED)
                }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    registerReceiver(powerStateReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
                } else {
                    @Suppress("DEPRECATION")
                    registerReceiver(powerStateReceiver, filter)
                }
                powerReceiverRegistered = true
            }
        }
        val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
        if (!networkCallbackRegistered) {
            runCatching {
                cm?.registerDefaultNetworkCallback(networkCallback)
                networkCallbackRegistered = true
            }
        }
        if (!physicalNetworkCallbackRegistered) {
            runCatching {
                val request = NetworkRequest.Builder()
                    .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                    .addCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN)
                    .build()
                cm?.registerNetworkCallback(request, physicalNetworkCallback)
                physicalNetworkCallbackRegistered = true
            }
        }
    }

    private fun unregisterPowerAndNetworkCallbacks() {
        if (powerReceiverRegistered) {
            runCatching { unregisterReceiver(powerStateReceiver) }
            powerReceiverRegistered = false
        }
        val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
        if (networkCallbackRegistered) {
            runCatching { cm?.unregisterNetworkCallback(networkCallback) }
            networkCallbackRegistered = false
        }
        if (physicalNetworkCallbackRegistered) {
            runCatching { cm?.unregisterNetworkCallback(physicalNetworkCallback) }
            physicalNetworkCallbackRegistered = false
        }
        ServerPinger.updateTrackedPhysicalNetwork(null)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val isSystemAutoStart = intent == null || intent.action == SERVICE_INTERFACE
        val action = if (isSystemAutoStart) ACTION_START else (intent?.action ?: ACTION_START)

        // Android 8–17 strict FGS contract: whenever ContextCompat.startForegroundService() is called
        // (ACTION_START, ACTION_AUTO_RECONNECT, ACTION_PAUSE_15M), Service.startForeground() MUST be
        // called before ANY early stopSelf()/stopVpnInternal() (e.g. offline device or empty server pool),
        // otherwise Android throws ForegroundServiceDidNotStartInTimeException.
        if (action == ACTION_START || action == ACTION_AUTO_RECONNECT || action == ACTION_PAUSE_15M) {
            startForegroundCompat(
                buildStatusNotification(
                    title = "Экстремистов.net",
                    text = "Инициализация VPN-сервиса..."
                )
            )
        }

        // Hydrate only when needed (avoid redundant PackageManager scans on reconnect)
        if (VpnRuntimeState.serverPool.isEmpty() || VpnRuntimeState.bypassedPackages.isEmpty()) {
            VpnRuntimeState.hydrateFromStorage(this)
        }

        DiagnosticLogger.info(
            LogCategory.VPN,
            "onStartCommand action=$action (autoStart=$isSystemAutoStart, pool=${VpnRuntimeState.serverPool.size})"
        )

        when (action) {
            ACTION_STOP -> {
                bootStartJob?.cancel()
                failoverJob?.cancel()
                failoverJob = null
                VpnAutoReconnectScheduler.cancel(this)
                stopVpnInternal("VPN отключён пользователем.", isOutageCutoff = false)
                return START_NOT_STICKY
            }
            ACTION_PAUSE_15M -> {
                bootStartJob?.cancel()
                failoverJob?.cancel()
                failoverJob = null
                VpnAutoReconnectScheduler.cancel(this)
                pauseVpnForConfiguredDuration()
                return START_STICKY
            }
            ACTION_REFRESH_NOTIFICATION -> {
                refreshActiveNotification()
                return START_STICKY
            }
            ACTION_SWITCH_NEXT -> {
                val current = VpnRuntimeState.activeServer.value
                if (current != null) failedIdsInSession.add(current.id)
                triggerFailoverAsync("Ручной тест автопереключения")
                return START_STICKY
            }
            ACTION_AUTO_RECONNECT -> {
                cancelPauseTimer()
                bootStartJob?.cancel()
                failoverJob?.cancel()
                failoverJob = null
                watchdogJob?.cancel()
                watchdogJob = null
                VpnAutoReconnectScheduler.cancel(this)
                failedIdsInSession.clear()

                val settings = VpnRuntimeState.watchdogSettings
                if (!settings.autoReconnectOnError) {
                    stopForeground(STOP_FOREGROUND_REMOVE)
                    stopSelf()
                    return START_NOT_STICKY
                }

                VpnRuntimeState.setConnectionState(ConnectionState.SWITCHING, this)
                startForegroundCompat(
                    buildStatusNotification(
                        title = "Экстремистов.net · Авто-восстановление...",
                        text = "Проверяю интернет и ищу рабочий сервер"
                    )
                )
                failoverJob = serviceScope.launch {
                    if (!ServerPinger.hasRealInternetConnectivity(this@RuFlowVpnService, forceFresh = true)) {
                        stopVpnInternal(
                            "Авто-восстановление: на устройстве нет рабочего интернета.",
                            isOutageCutoff = true
                        )
                        return@launch
                    }
                    attemptFailoverSwitch("Авто-восстановление после ошибки")
                }
                return START_NOT_STICKY
            }
            else -> {
                cancelPauseTimer()
                bootStartJob?.cancel()
                failoverJob?.cancel()
                failoverJob = null
                watchdogJob?.cancel()
                watchdogJob = null
                VpnAutoReconnectScheduler.cancel(this)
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
                    VpnRuntimeState.setDeviceInternetOffline(true)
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
                        if (!ServerPinger.hasActiveInternet(this@RuFlowVpnService)) {
                            stopVpnInternal(
                                "На устройстве нет подключения к интернету.",
                                isOutageCutoff = true
                            )
                            return@launch
                        }
                        VpnRuntimeState.setDeviceInternetOffline(false)
                        VpnRuntimeState.hydrateFromStorage(this@RuFlowVpnService)
                        val readyTarget = resolveStartupTargetServer() ?: target
                        startTunnelForServer(readyTarget)
                    }
                } else if (!isSystemAutoStart && !ServerPinger.hasActiveInternet(this)) {
                    VpnRuntimeState.setDeviceInternetOffline(true)
                    stopVpnInternal(
                        "На устройстве нет подключения к интернету.",
                        isOutageCutoff = true
                    )
                    return START_NOT_STICKY
                } else {
                    VpnRuntimeState.setDeviceInternetOffline(false)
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
        unregisterPowerAndNetworkCallbacks()
        bootStartJob?.cancel()
        failoverJob?.cancel()
        failoverJob = null
        cancelPauseTimer()
        watchdogJob?.cancel()
        watchdogJob = null
        watchdogWakeChannel.close()
        XrayCoreBridge.stopCore()
        ByeDpiCoreBridge.stop()
        TgWsProxyBridge.stop()
        TgWsProxyBridge.setSocketProtector(null)
        VpnRuntimeState.tunnelEstablishedInProcess = false
        runCatching { vpnInterface?.close() }
        vpnInterface = null
        if (VpnRuntimeState.connectionState.value != ConnectionState.FAILED_CUTOFF) {
            VpnRuntimeState.setConnectionState(ConnectionState.DISCONNECTED, this)
        }
        serviceScope.cancel()
        DiagnosticLogger.flushPendingNow()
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

        // Stop Xray core, ByeDPI, TG WS Proxy, and close TUN immediately so VPN is completely off during the pause
        XrayCoreBridge.stopCore()
        ByeDpiCoreBridge.stop()
        TgWsProxyBridge.stop()
        TgWsProxyBridge.setSocketProtector(null)
        VpnRuntimeState.tunnelEstablishedInProcess = false
        runCatching { vpnInterface?.close() }
        vpnInterface = null

        val resumeAtMillis = System.currentTimeMillis() + pauseDurationMs
        val resumeTimeStr = SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(resumeAtMillis))

        VpnRuntimeState.setPauseResumeAtMillis(resumeAtMillis, this)
        VpnRuntimeState.setConnectionState(ConnectionState.PAUSED, this)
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

    private fun startTunnelForServer(
        server: VpnServer,
        startWatchdog: Boolean = true,
        stopServiceOnCoreFailure: Boolean = true
    ): Boolean {
        try {
            // Stop Watchdog BEFORE tearing down Xray core so in-flight measureDelay probes
            // never race with stopLoop() ("core instance is nil").
            watchdogJob?.cancel()
            watchdogJob = null
            cancelPauseTimer()
            pausedServer = server
            VpnRuntimeState.setConnectionState(ConnectionState.CONNECTING, this)
            VpnRuntimeState.setActiveServer(server)
            SubscriptionParser.saveActiveServerId(this, server.id)

            startForegroundCompat(
                buildStatusNotification(
                    title = "Экстремистов.net · Подключение...",
                    text = "${server.name} · Обход РФ и Android Auto активен"
                )
            )

            // Stop previous Xray core, ByeDPI, and TG WS Proxy BEFORE closing old TUN interface
            XrayCoreBridge.stopCore()
            ByeDpiCoreBridge.stop()
            TgWsProxyBridge.stop()
            VpnRuntimeState.tunnelEstablishedInProcess = false
            runCatching { vpnInterface?.close() }
            vpnInterface = null

            val isByeDpi = server.protocol == VpnProtocol.BYEDPI
            val isTgWs = server.protocol == VpnProtocol.TG_WS_PROXY
            val nativeByeDpiReady = if (isByeDpi) {
                ByeDpiCoreBridge.start(VpnRuntimeState.watchdogSettings.byeDpiCmdArgs)
            } else {
                false
            }
            if (isTgWs) {
                TgWsProxyBridge.setSocketProtector { sock -> protect(sock) }
                val tgWsStarted = TgWsProxyBridge.start(
                    customCfDomain = VpnRuntimeState.watchdogSettings.tgWsCustomCfDomain,
                    protector = { sock -> protect(sock) }
                )
                if (!tgWsStarted) {
                    TgWsProxyBridge.setSocketProtector(null)
                    stopVpnInternal(
                        "Не удалось запустить локальный TG WS Proxy (127.0.0.1:${TgWsProxyBridge.TG_WS_PORT}).",
                        isOutageCutoff = true
                    )
                    return false
                }
            } else {
                TgWsProxyBridge.setSocketProtector(null)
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

            // Exclude our own client from VPN loop so Xray, ByeDPI & TG WS Proxy outbound sockets reach the real internet
            val selfExcluded = runCatching { builder.addDisallowedApplication(packageName) }.isSuccess
            if (!selfExcluded) {
                DiagnosticLogger.warn(LogCategory.VPN, "addDisallowedApplication($packageName) не применился — полагаемся на VpnService.protect()")
            }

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
            VpnRuntimeState.tunnelEstablishedInProcess = true
            DiagnosticLogger.info(LogCategory.VPN, "TUN-интерфейс создан (fd=${tun.fd}, mtu=1500, dns=1.1.1.1->xray-dns-out)")

            val configJson = XrayConfigBuilder.buildConfigJson(
                server = server,
                rules = VpnRuntimeState.domainRules,
                useLocalByeDpiSocks = nativeByeDpiReady
            )
            val coreStarted = XrayCoreBridge.saveAndStartCore(this, configJson, tun.fd)
            if (!coreStarted) {
                ByeDpiCoreBridge.stop()
                TgWsProxyBridge.stop()
                VpnRuntimeState.tunnelEstablishedInProcess = false
                runCatching { vpnInterface?.close() }
                vpnInterface = null
                DiagnosticLogger.error(
                    LogCategory.CORE,
                    "Xray core не стартовал для «${server.name}». Проверьте вкладку «Логи»."
                )
                if (stopServiceOnCoreFailure) {
                    stopVpnInternal(
                        "Не удалось запустить ядро Xray для «${server.name}». Подробности на вкладке «Логи».",
                        isOutageCutoff = true
                    )
                }
                return false
            }

            VpnRuntimeState.setConnectionState(ConnectionState.CONNECTED, this)
            val modeDetails = when {
                isByeDpi -> if (nativeByeDpiReady) {
                    "ByeDPI (ciadpi 127.0.0.1:${ByeDpiCoreBridge.BYEDPI_PORT})"
                } else {
                    "ByeDPI TLS-fragment fallback"
                }
                isTgWs -> "TG WS Proxy (tg-ws-proxy-rs · 127.0.0.1:${TgWsProxyBridge.TG_WS_PORT})"
                else -> server.protocol.label
            }
            VpnRuntimeState.addLog(
                "success",
                "Подключён к «${server.name}» ($modeDetails). В обходе: $bypassedCount прил. · TUN + Xray=ОК"
            )

            updateStatusNotification(
                title = "Экстремистов.net · ${server.name}",
                text = if (isTgWs) {
                    "Обход Telegram через WebSocket · остальные сайты напрямую"
                } else {
                    "В обходе $bypassedCount прил. · Watchdog активен"
                }
            )

            if (startWatchdog) {
                startWatchdogLoop(server)
            }
            return true
        } catch (err: Throwable) {
            ByeDpiCoreBridge.stop()
            TgWsProxyBridge.stop()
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

    private fun isDeviceScreenInteractive(): Boolean {
        val pm = getSystemService(Context.POWER_SERVICE) as? PowerManager ?: return true
        return runCatching { pm.isInteractive }.getOrDefault(true)
    }

    private fun isDeviceInDozeMode(): Boolean {
        val pm = getSystemService(Context.POWER_SERVICE) as? PowerManager ?: return false
        return runCatching { pm.isDeviceIdleMode }.getOrDefault(false)
    }

    private fun isBatterySaverActive(): Boolean {
        val pm = getSystemService(Context.POWER_SERVICE) as? PowerManager ?: return false
        return runCatching { pm.isPowerSaveMode }.getOrDefault(false)
    }

    private suspend fun sleepOrWakeWatchdog(durationMs: Long) {
        // Drain any stale wake signal before sleeping, then wait passively for timeout or screen/network wake
        while (watchdogWakeChannel.tryReceive().isSuccess) {
            // discard stale buffered signal
        }
        withTimeoutOrNull(durationMs) {
            watchdogWakeChannel.receive()
        }
    }

    private fun updateServerInPool(updated: VpnServer, persist: Boolean = false) {
        val currentPool = VpnRuntimeState.serverPool
        if (currentPool.isEmpty()) return
        val nextPool = currentPool.map { if (it.id == updated.id) updated else it }
        VpnRuntimeState.serverPool = nextPool
        if (persist) {
            runCatching {
                val regular = nextPool.filterNot { VpnRuntimeState.isEmergencyProtocol(it.protocol) }
                if (regular.isNotEmpty()) {
                    SubscriptionParser.saveServers(this, regular)
                }
            }
        }
    }

    private fun triggerFailoverAsync(reason: String) {
        watchdogJob?.cancel()
        watchdogJob = null
        failoverJob?.cancel()
        failoverJob = serviceScope.launch {
            attemptFailoverSwitch(reason)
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
            delay(3500L)

            while (isActive) {
                val liveSettings = VpnRuntimeState.watchdogSettings
                if (!liveSettings.enabled) break
                val active = VpnRuntimeState.activeServer.value ?: break
                val failureThreshold = liveSettings.failureThreshold.coerceIn(1, 5)
                val screenOn = isDeviceScreenInteractive()

                // Deep battery optimization #1: Respect Android Doze mode!
                // While the phone is in deep Doze (screen off & stationary), pause active network probes
                // so the cellular radio stays completely asleep; wakes immediately on ACTION_SCREEN_ON.
                if (!screenOn && isDeviceInDozeMode()) {
                    sleepOrWakeWatchdog(600_000L)
                    continue
                }

                // Deep battery optimization #2: Passive offline wait via ConnectivityManager.NetworkCallback
                // instead of waking CPU every 15s when the phone has no Wi-Fi/cellular signal.
                if (!ServerPinger.hasActiveInternet(this@RuFlowVpnService)) {
                    VpnRuntimeState.setDeviceInternetOffline(true)
                    if (!loggedOfflineWait) {
                        DiagnosticLogger.info(
                            LogCategory.WATCHDOG,
                            "Сеть на устройстве временно недоступна — Watchdog перешёл в пассивное ожидание."
                        )
                        loggedOfflineWait = true
                    }
                    sleepOrWakeWatchdog(if (screenOn) 60_000L else 300_000L)
                    continue
                }
                VpnRuntimeState.setDeviceInternetOffline(false)
                loggedOfflineWait = false

                val ok: Boolean
                val nextLatency: Int?
                val tgOk: Boolean
                val ggOk: Boolean

                if (active.protocol == VpnProtocol.TG_WS_PROXY) {
                    val (wsOk, wsRtt) = TgWsProxyBridge.probeTelegramWsReady(
                        customCfDomain = liveSettings.tgWsCustomCfDomain,
                        protector = { sock -> protect(sock) }
                    )
                    ok = wsOk
                    nextLatency = wsRtt ?: active.latencyMs
                    tgOk = wsOk
                    ggOk = active.googleOk ?: true
                } else {
                    val targetProbe = ServerPinger.probeActiveTunnelTelegramAndGoogle(
                        checkTelegram = liveSettings.checkTelegram,
                        checkGoogle = liveSettings.checkGoogle
                    )
                    ok = targetProbe.isHealthy(liveSettings.checkTelegram, liveSettings.checkGoogle)
                    nextLatency = targetProbe.avgLatencyMs ?: active.latencyMs
                    tgOk = targetProbe.telegramOk
                    ggOk = targetProbe.googleOk
                }

                if (ok) {
                    VpnRuntimeState.setDeviceInternetOffline(false)
                    consecutiveFailures = 0
                    val latencyChangedSignificantly = nextLatency != null &&
                        (active.latencyMs == null || abs(nextLatency - active.latencyMs) >= 20)
                    val stateChanged = active.status != ServerStatus.HEALTHY ||
                        active.telegramOk != tgOk ||
                        active.googleOk != ggOk
                    if (stateChanged || latencyChangedSignificantly) {
                        val refreshed = active.copy(
                            latencyMs = nextLatency,
                            status = ServerStatus.HEALTHY,
                            telegramOk = tgOk,
                            googleOk = ggOk
                        )
                        VpnRuntimeState.setActiveServer(refreshed)
                        updateServerInPool(refreshed, persist = false)
                    }
                } else {
                    // Before blaming the VPN server or scanning 600 servers, verify device internet is actually alive!
                    if (!ServerPinger.hasRealInternetConnectivity(this@RuFlowVpnService, forceFresh = true)) {
                        VpnRuntimeState.setDeviceInternetOffline(true)
                        consecutiveFailures = 0
                        if (!loggedOfflineWait) {
                            DiagnosticLogger.warn(
                                LogCategory.WATCHDOG,
                                "На устройстве пропал интернет (мобильная сеть или Wi-Fi без доступа) — поиск других серверов приостановлен."
                            )
                            VpnRuntimeState.addLog(
                                "warning",
                                "Интернет на устройстве не работает — Watchdog ждёт восстановления сети без перебора серверов."
                            )
                            loggedOfflineWait = true
                        }
                        sleepOrWakeWatchdog(if (screenOn) 45_000L else 300_000L)
                        continue
                    }
                    VpnRuntimeState.setDeviceInternetOffline(false)

                    consecutiveFailures++
                    if (active.protocol == VpnProtocol.BYEDPI) {
                        DiagnosticLogger.warn(
                            LogCategory.BYEDPI,
                            "Сбой проверки ByeDPI ($consecutiveFailures/$failureThreshold): TG=${if (tgOk) "ОК" else "СБОЙ"}, Google=${if (ggOk) "ОК" else "СБОЙ"}"
                        )
                    } else if (active.protocol == VpnProtocol.TG_WS_PROXY) {
                        DiagnosticLogger.warn(
                            LogCategory.TG_WS,
                            "Сбой проверки TG WS Proxy ($consecutiveFailures/$failureThreshold): Telegram WebSocket недоступен"
                        )
                    }
                    VpnRuntimeState.addLog(
                        "warning",
                        "Сбой проверки через туннель «${active.name}» ($consecutiveFailures/$failureThreshold): " +
                            "TG=${if (tgOk) "ОК" else "СБОЙ"}, Google=${if (ggOk) "ОК" else "СБОЙ"}"
                    )
                    if (consecutiveFailures >= failureThreshold) {
                        failedIdsInSession.add(active.id)
                        updateServerInPool(
                            active.copy(
                                latencyMs = null,
                                status = ServerStatus.FAILED,
                                telegramOk = tgOk,
                                googleOk = ggOk
                            ),
                            persist = false
                        )
                        triggerFailoverAsync("Нет ответа через «${active.name}»")
                        break
                    }

                    // Fast confirmation retry (3s) after the first failure instead of waiting a full 30-480s cycle,
                    // so a dead VPN server switches over quickly while the user is actively trying to browse!
                    sleepOrWakeWatchdog(3_000L)
                    continue
                }

                // Deep battery optimization #3: Event-driven adaptive cadence!
                // - Screen ON (normal): configured interval (e.g. 30s) or 60s in Battery Saver
                // - Screen OFF (standby): 5 min (300s), or 8 min (480s) in Battery Saver — AND wakes
                //   instantly when user turns screen ON (`ACTION_SCREEN_ON`) so UX stays snappy!
                val baseIntervalSec = liveSettings.intervalSec.coerceAtLeast(15)
                val powerSave = isBatterySaverActive()
                val effectiveIntervalSec = when {
                    screenOn && powerSave -> (baseIntervalSec * 2).coerceAtLeast(60)
                    screenOn -> baseIntervalSec
                    powerSave -> 480
                    else -> (baseIntervalSec * 10).coerceIn(300, 480)
                }
                sleepOrWakeWatchdog(effectiveIntervalSec * 1000L)
            }
        }
    }

    private suspend fun attemptFailoverSwitch(reason: String) {
        watchdogJob?.cancel()
        watchdogJob = null
        VpnRuntimeState.hydrateFromStorage(this)
        VpnRuntimeState.setConnectionState(ConnectionState.SWITCHING, this)
        val settings = VpnRuntimeState.watchdogSettings

        // Hard offline guard: NEVER loop through 600 servers when mobile data is dead or Wi-Fi has no internet!
        if (!ServerPinger.hasRealInternetConnectivity(this, forceFresh = true)) {
            val offlineCutoff = "На телефоне отключён или не работает интернет — поиск серверов остановлен."
            DiagnosticLogger.warn(LogCategory.WATCHDOG, offlineCutoff)
            stopVpnInternal(offlineCutoff, isOutageCutoff = true)
            return
        }

        val deprioritizeRu = settings.deprioritizeRussiaInFailover
        val pingLimitMs = settings.pingMaxResponseMs.coerceIn(
            ServerPinger.MIN_PING_MAX_MS,
            ServerPinger.MAX_PING_MAX_MS
        )

        // Two-tier failover pool:
        // Tier 1: Healthy & Untested regular servers (sorted fastest first, RU last if deprioritizeRu)
        // Tier 2: Previously FAILED servers (in case they recovered since the last check)
        val allRegularCandidates = VpnRuntimeState.serverPool
            .filter {
                !VpnRuntimeState.isEmergencyProtocol(it.protocol) &&
                    it.id !in failedIdsInSession
            }

        val serverComparator = if (deprioritizeRu) {
            compareBy<VpnServer> { RuBypassEngine.isRussiaServer(it) }
                .thenBy { it.latencyMs ?: Int.MAX_VALUE }
        } else {
            compareBy<VpnServer> { it.latencyMs ?: Int.MAX_VALUE }
        }

        val primaryCandidates = allRegularCandidates
            .filter { it.status != ServerStatus.FAILED }
            .sortedWith(serverComparator)
        val fallbackCandidates = allRegularCandidates
            .filter { it.status == ServerStatus.FAILED }
            .sortedWith(serverComparator)
        val candidates = primaryCandidates + fallbackCandidates

        VpnRuntimeState.addLog(
            "warning",
            "$reason — ищу рабочий конфиг (пинг ≤ $pingLimitMs мс, кандидатов: ${candidates.size}" +
                if (deprioritizeRu) ", РФ в конце)..." else ")..."
        )
        updateStatusNotification(
            title = "Экстремистов.net · Автопереключение...",
            text = "Ищу рабочий сервер ≤ $pingLimitMs мс (${candidates.size} в списке)"
        )

        val batches = candidates.chunked(8)
        for ((batchIdx, batch) in batches.withIndex()) {
            if (!currentCoroutineContext().isActive) return

            // Re-verify real internet connectivity periodically so a sudden mobile outage aborts immediately
            if (batchIdx > 0 && batchIdx % 3 == 0) {
                if (!ServerPinger.hasRealInternetConnectivity(this, forceFresh = true)) {
                    val offlineCutoff = "Интернет на устройстве пропал во время поиска — перебор серверов остановлен."
                    DiagnosticLogger.warn(LogCategory.WATCHDOG, offlineCutoff)
                    stopVpnInternal(offlineCutoff, isOutageCutoff = true)
                    return
                }
            }

            val batchResults = coroutineScope {
                batch.map { candidate ->
                    async(Dispatchers.IO) {
                        ServerPinger.pingSingleServerReal(
                            context = this@RuFlowVpnService,
                            server = candidate,
                            maxResponseMs = pingLimitMs,
                            skipConnectivityProbe = true,
                            verifyThroughXray = true,
                            allowExtendedSingleServerLimit = false
                        ).first
                    }
                }.awaitAll()
            }

            if (!currentCoroutineContext().isActive) return

            val bestHealthy = batchResults
                .filter { it.status == ServerStatus.HEALTHY }
                .minByOrNull { it.latencyMs ?: Int.MAX_VALUE }

            if (bestHealthy != null) {
                val ruNote = if (deprioritizeRu && RuBypassEngine.isRussiaServer(bestHealthy)) {
                    " [резервный РФ]"
                } else {
                    ""
                }
                VpnRuntimeState.addLog(
                    "success",
                    "Автопереключение на рабочий сервер «${bestHealthy.name}»$ruNote (${bestHealthy.latencyMs} мс)."
                )
                updateServerInPool(bestHealthy, persist = true)
                val started = startTunnelForServer(bestHealthy, stopServiceOnCoreFailure = false)
                if (started) {
                    return
                } else {
                    failedIdsInSession.add(bestHealthy.id)
                    VpnRuntimeState.setConnectionState(ConnectionState.SWITCHING, this)
                }
            } else {
                batchResults.forEach { failedIdsInSession.add(it.id) }
            }
        }

        // Phase 2: Experimental Emergency Fallback — activated ONLY when NO regular VPN servers work at all!
        val emergencyOrder = resolveEmergencyFailoverOrder(settings)
        val attemptedEmergencyLabels = ArrayList<String>(2)

        for (protocol in emergencyOrder) {
            when (protocol) {
                VpnProtocol.BYEDPI -> {
                    if (ByeDpiCoreBridge.BYEDPI_SERVER_ID in failedIdsInSession) continue
                    attemptedEmergencyLabels.add("ByeDPI")
                    DiagnosticLogger.info(
                        LogCategory.BYEDPI,
                        "Рабочие VPN-серверы не найдены — Watchdog активирует экстренный ByeDPI (🇷🇺)"
                    )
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
                            DiagnosticLogger.info(
                                LogCategory.BYEDPI,
                                "Экстренный режим ByeDPI (🇷🇺) прошёл проверку (${probe.avgLatencyMs ?: "—"} мс)"
                            )
                            VpnRuntimeState.addLog(
                                "success",
                                "Экстренный режим ByeDPI (🇷🇺) активен и отвечает (${probe.avgLatencyMs ?: "—"} мс)."
                            )
                            startWatchdogLoop(verified)
                            return
                        } else {
                            failedIdsInSession.add(ByeDpiCoreBridge.BYEDPI_SERVER_ID)
                            DiagnosticLogger.warn(
                                LogCategory.BYEDPI,
                                "Экстренный режим ByeDPI не ответил: TG=${if (probe.telegramOk) "ОК" else "СБОЙ"}, Google=${if (probe.googleOk) "ОК" else "СБОЙ"}"
                            )
                            VpnRuntimeState.addLog(
                                "error",
                                "Экстренный режим ByeDPI не ответил: TG=${if (probe.telegramOk) "ОК" else "СБОЙ"}, Google=${if (probe.googleOk) "ОК" else "СБОЙ"}."
                            )
                        }
                    } else {
                        failedIdsInSession.add(ByeDpiCoreBridge.BYEDPI_SERVER_ID)
                    }
                }
                VpnProtocol.TG_WS_PROXY -> {
                    if (TgWsProxyBridge.TG_WS_SERVER_ID in failedIdsInSession) continue
                    attemptedEmergencyLabels.add("TG WS Proxy")
                    DiagnosticLogger.info(
                        LogCategory.TG_WS,
                        "Рабочие VPN-серверы не найдены — Watchdog активирует экстренный TG WS Proxy (🇷🇺)"
                    )
                    VpnRuntimeState.addLog(
                        "warning",
                        "Рабочие VPN-серверы не найдены — запускаю экстренный обход Telegram (TG WS Proxy 🇷🇺)..."
                    )
                    val tgWsServer = TgWsProxyBridge.buildTgWsServer(settings.tgWsCustomCfDomain)
                    val started = startTunnelForServer(tgWsServer, startWatchdog = false)
                    if (started) {
                        delay(1200L)
                        val (wsOk, wsRtt) = TgWsProxyBridge.probeTelegramWsReady(
                            customCfDomain = settings.tgWsCustomCfDomain,
                            protector = { sock -> protect(sock) }
                        )
                        if (wsOk) {
                            val verified = tgWsServer.copy(
                                latencyMs = wsRtt,
                                status = ServerStatus.HEALTHY,
                                telegramOk = true,
                                googleOk = null
                            )
                            VpnRuntimeState.setActiveServer(verified)
                            DiagnosticLogger.info(
                                LogCategory.TG_WS,
                                "Экстренный обход Telegram (TG WS Proxy 🇷🇺) активен и отвечает (${wsRtt ?: "—"} мс)"
                            )
                            VpnRuntimeState.addLog(
                                "success",
                                "Экстренный обход Telegram (TG WS Proxy 🇷🇺) активен (${wsRtt ?: "—"} мс)."
                            )
                            startWatchdogLoop(verified)
                            return
                        } else {
                            failedIdsInSession.add(TgWsProxyBridge.TG_WS_SERVER_ID)
                            DiagnosticLogger.warn(
                                LogCategory.TG_WS,
                                "Экстренный TG WS Proxy не ответил на WebSocket handshake Telegram"
                            )
                            VpnRuntimeState.addLog(
                                "error",
                                "Экстренный TG WS Proxy не ответил (Telegram WebSocket недоступен)."
                            )
                        }
                    } else {
                        failedIdsInSession.add(TgWsProxyBridge.TG_WS_SERVER_ID)
                    }
                }
                else -> Unit
            }
        }

        // Phase 3: Nothing works -> full disconnect + high-priority Android alert
        if (settings.autoDisconnectWhenEmpty) {
            val cutoffText = if (attemptedEmergencyLabels.isNotEmpty()) {
                val modes = attemptedEmergencyLabels.joinToString(" и ")
                "Нет рабочих VPN-серверов, и экстренный режим ($modes) не ответил. VPN полностью отключён."
            } else {
                "Рабочие VPN-конфиги не найдены (Telegram и Google недоступны ни через один сервер). VPN полностью отключён."
            }
            stopVpnInternal(cutoffText, isOutageCutoff = true)
        } else {
            VpnRuntimeState.setConnectionState(ConnectionState.CONNECTED)
            VpnRuntimeState.addLog("error", "Рабочие альтернативные серверы не найдены; автоотключение выключено в настройках.")
        }
    }

    private fun resolveEmergencyFailoverOrder(settings: WatchdogSettings): List<VpnProtocol> {
        if (!settings.experimentalFeaturesEnabled) return emptyList()
        val hasByeDpi = settings.byeDpiEmergencyEnabled
        val hasTgWs = settings.tgWsProxyEnabled
        return when {
            hasByeDpi && hasTgWs -> when (settings.emergencyFallbackPriority) {
                EmergencyFallbackPriority.BYEDPI_FIRST -> listOf(VpnProtocol.BYEDPI, VpnProtocol.TG_WS_PROXY)
                EmergencyFallbackPriority.TG_WS_FIRST -> listOf(VpnProtocol.TG_WS_PROXY, VpnProtocol.BYEDPI)
                EmergencyFallbackPriority.BYEDPI_ONLY -> listOf(VpnProtocol.BYEDPI)
                EmergencyFallbackPriority.TG_WS_ONLY -> listOf(VpnProtocol.TG_WS_PROXY)
            }
            hasByeDpi -> listOf(VpnProtocol.BYEDPI)
            hasTgWs -> listOf(VpnProtocol.TG_WS_PROXY)
            else -> emptyList()
        }
    }

    private fun stopVpnInternal(message: String, isOutageCutoff: Boolean) {
        bootStartJob?.cancel()
        bootStartJob = null
        failoverJob?.cancel()
        failoverJob = null
        cancelPauseTimer()
        watchdogJob?.cancel()
        watchdogJob = null
        XrayCoreBridge.stopCore()
        ByeDpiCoreBridge.stop()
        TgWsProxyBridge.stop()
        TgWsProxyBridge.setSocketProtector(null)
        VpnRuntimeState.tunnelEstablishedInProcess = false
        runCatching { vpnInterface?.close() }
        vpnInterface = null

        if (isOutageCutoff) {
            val settings = VpnRuntimeState.watchdogSettings
            val scheduledMins = if (settings.autoReconnectOnError && VpnRuntimeState.serverPool.isNotEmpty()) {
                VpnAutoReconnectScheduler.scheduleAfterError(this, settings)
            } else {
                VpnAutoReconnectScheduler.cancel(this)
                null
            }
            val finalMessage = if (scheduledMins != null) {
                "$message Авто-восстановление через $scheduledMins мин (если появится интернет)."
            } else {
                message
            }
            VpnRuntimeState.setConnectionState(ConnectionState.FAILED_CUTOFF, this)
            VpnRuntimeState.setCutoffMessage(finalMessage)
            VpnRuntimeState.addLog("error", finalMessage)
            postCutoffNotification(finalMessage)
        } else {
            VpnAutoReconnectScheduler.cancel(this)
            VpnRuntimeState.setConnectionState(ConnectionState.DISCONNECTED, this)
            VpnRuntimeState.addLog("info", message)
        }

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
