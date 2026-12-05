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
import ru.ruflow.v2raytun.core.XrayConfigBuilder
import ru.ruflow.v2raytun.model.ConnectionState
import ru.ruflow.v2raytun.model.LogCategory
import ru.ruflow.v2raytun.model.RuDomainRule
import ru.ruflow.v2raytun.model.ServerStatus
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

    fun setConnectionState(state: ConnectionState) {
        _connectionState.value = state
    }

    fun setActiveServer(server: VpnServer?) {
        _activeServer.value = server
    }

    fun setCutoffMessage(message: String?) {
        _cutoffMessage.value = message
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
        const val ACTION_SWITCH_NEXT = "ru.ruflow.v2raytun.ACTION_SWITCH_NEXT"

        private const val CHANNEL_STATUS = "ruflow_vpn_status"
        private const val CHANNEL_ALERTS = "ruflow_watchdog_alerts"
        private const val NOTIF_STATUS_ID = 1001
        private const val NOTIF_CUTOFF_ID = 1002
    }

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var vpnInterface: ParcelFileDescriptor? = null
    private var watchdogJob: Job? = null
    private val failedIdsInSession = LinkedHashSet<String>()

    override fun onCreate() {
        super.onCreate()
        DiagnosticLogger.init(this)
        ensureNotificationChannels()
        DiagnosticLogger.info(LogCategory.VPN, "RuFlowVpnService.onCreate() завершён")
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val action = intent?.action ?: ACTION_START
        DiagnosticLogger.info(LogCategory.VPN, "onStartCommand action=$action")
        when (action) {
            ACTION_STOP -> {
                stopVpnInternal("VPN отключён пользователем.", isOutageCutoff = false)
                return START_NOT_STICKY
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
                failedIdsInSession.clear()
                VpnRuntimeState.setCutoffMessage(null)
                val target = VpnRuntimeState.activeServer.value
                    ?: VpnRuntimeState.serverPool.firstOrNull { it.status != ServerStatus.FAILED }
                    ?: VpnRuntimeState.serverPool.firstOrNull()

                if (target == null) {
                    stopVpnInternal(
                        "Нет доступных серверов. Добавьте конфиг или подписку.",
                        isOutageCutoff = true
                    )
                    return START_NOT_STICKY
                }
                startTunnelForServer(target)
                return START_STICKY
            }
        }
    }

    override fun onRevoke() {
        DiagnosticLogger.warn(LogCategory.VPN, "Системное разрешение VPN отозвано (onRevoke)")
        stopVpnInternal("Системное разрешение VPN отозвано.", isOutageCutoff = false)
        super.onRevoke()
    }

    override fun onDestroy() {
        DiagnosticLogger.info(LogCategory.VPN, "RuFlowVpnService.onDestroy()")
        watchdogJob?.cancel()
        XrayCoreBridge.stopCore()
        runCatching { vpnInterface?.close() }
        vpnInterface = null
        serviceScope.cancel()
        super.onDestroy()
    }

    private fun startTunnelForServer(server: VpnServer) {
        try {
            VpnRuntimeState.setConnectionState(ConnectionState.CONNECTING)
            VpnRuntimeState.setActiveServer(server)

            startForegroundCompat(
                buildStatusNotification("Подключение к ${server.name}...", "Обход РФ-приложений активен")
            )

            runCatching { vpnInterface?.close() }
            vpnInterface = null

            val builder = Builder()
                .setSession("v2rayNG RuFlow · ${server.name}")
                .setMtu(1500)
                .addAddress("10.16.0.2", 30)
                .addRoute("0.0.0.0", 0)
                .addDnsServer("1.1.1.1")
                .addDnsServer("77.88.8.8")

            // Exclude our own client from VPN loop
            runCatching { builder.addDisallowedApplication(packageName) }

            // Automatically bypass all Russian apps on Android 16 at VpnService OS level
            var bypassedCount = 0
            var skippedCount = 0
            for (pkg in VpnRuntimeState.bypassedPackages) {
                if (pkg == packageName) continue
                if (runCatching { builder.addDisallowedApplication(pkg) }.isSuccess) {
                    bypassedCount++
                } else {
                    skippedCount++
                }
            }
            DiagnosticLogger.info(
                LogCategory.BYPASS,
                "Split-tunnel применён: обойдено $bypassedCount РФ-приложений (не установлено/пропущено: $skippedCount)"
            )

            val tun = builder.establish()
            if (tun == null) {
                DiagnosticLogger.error(
                    LogCategory.VPN,
                    "VpnService.Builder.establish() вернул null — возможно, не выдано разрешение VPN или занят другой VPN-профиль."
                )
                stopVpnInternal("Не удалось создать VPN-интерфейс Android (establish == null).", isOutageCutoff = true)
                return
            }
            vpnInterface = tun
            DiagnosticLogger.info(LogCategory.VPN, "TUN-интерфейс создан (fd=${tun.fd}, mtu=1500)")

            val configJson = XrayConfigBuilder.buildConfigJson(server, VpnRuntimeState.domainRules)
            val coreStarted = XrayCoreBridge.saveAndStartCore(this, configJson, tun.fd)
            if (!coreStarted) {
                DiagnosticLogger.warn(
                    LogCategory.CORE,
                    "Xray core не стартовал (проверьте наличие libv2ray.aar и вкладку «Логи»). Туннель остался в режиме диагностики."
                )
            }

            VpnRuntimeState.setConnectionState(ConnectionState.CONNECTED)
            VpnRuntimeState.addLog(
                "success",
                "Подключён к «${server.name}» (${server.protocol.label}). В обходе РФ: $bypassedCount прил. · Xray=${if (coreStarted) "ОК" else "ошибка ядра"}"
            )

            updateStatusNotification(
                "Подключён: ${server.name}",
                "Обход РФ ($bypassedCount прил.) · Watchdog TG/Google активен"
            )

            startWatchdogLoop(server)
        } catch (err: Throwable) {
            DiagnosticLogger.error(
                LogCategory.VPN,
                "Критическая ошибка старта туннеля для «${server.name}»: ${err.javaClass.simpleName}: ${err.message}",
                err
            )
            stopVpnInternal(
                "Ошибка запуска VPN: ${err.message ?: err.javaClass.simpleName}",
                isOutageCutoff = true
            )
        }
    }

    private fun startWatchdogLoop(server: VpnServer) {
        watchdogJob?.cancel()
        val settings = VpnRuntimeState.watchdogSettings
        if (!settings.enabled) return

        watchdogJob = serviceScope.launch {
            var consecutiveFailures = 0
            while (isActive) {
                delay(settings.intervalSec.coerceAtLeast(5) * 1000L)
                val active = VpnRuntimeState.activeServer.value ?: break

                val coreDelay = XrayCoreBridge.measureRealDelay("https://www.google.com/generate_204")
                val serverPing = ServerPinger.pingTcp(active.host, active.port, settings.timeoutMs)
                val targetProbe = ServerPinger.probeTelegramAndGoogle(
                    checkTelegram = settings.checkTelegram,
                    checkGoogle = settings.checkGoogle,
                    timeoutMs = settings.timeoutMs
                )

                val ok = (coreDelay != null && coreDelay > 0) ||
                    (serverPing.reachable && targetProbe.isHealthy(settings.checkTelegram, settings.checkGoogle))

                if (ok) {
                    consecutiveFailures = 0
                    val measuredMs = coreDelay?.toInt() ?: serverPing.latencyMs ?: targetProbe.avgLatencyMs
                    val updated = active.copy(
                        latencyMs = measuredMs,
                        status = ServerStatus.HEALTHY,
                        telegramOk = targetProbe.telegramOk,
                        googleOk = targetProbe.googleOk
                    )
                    VpnRuntimeState.setActiveServer(updated)
                } else {
                    consecutiveFailures++
                    VpnRuntimeState.addLog(
                        "warning",
                        "Сбой проверки «${active.name}» ($consecutiveFailures/${settings.failureThreshold}): " +
                            "TG=${if (targetProbe.telegramOk) "ОК" else "СБОЙ"}, Google=${if (targetProbe.googleOk) "ОК" else "СБОЙ"}, XrayDelay=${coreDelay ?: "timeout"}"
                    )
                    if (consecutiveFailures >= settings.failureThreshold) {
                        failedIdsInSession.add(active.id)
                        attemptFailoverSwitch("Нет ответа Telegram/Google от «${active.name}»")
                        break
                    }
                }
            }
        }
    }

    private suspend fun attemptFailoverSwitch(reason: String) {
        VpnRuntimeState.setConnectionState(ConnectionState.SWITCHING)
        VpnRuntimeState.addLog("warning", "$reason — ищу рабочий конфиг...")

        val candidates = VpnRuntimeState.serverPool
            .filter { it.id !in failedIdsInSession && it.status != ServerStatus.FAILED }
            .sortedBy { it.latencyMs ?: Int.MAX_VALUE }

        for (candidate in candidates) {
            val probe = ServerPinger.pingTcp(
                candidate.host,
                candidate.port,
                VpnRuntimeState.watchdogSettings.timeoutMs
            )
            if (probe.reachable) {
                val ready = candidate.copy(
                    latencyMs = probe.latencyMs,
                    status = ServerStatus.HEALTHY
                )
                VpnRuntimeState.addLog(
                    "success",
                    "Автопереключение на рабочий сервер «${ready.name}» (${ready.latencyMs} мс)."
                )
                startTunnelForServer(ready)
                return
            } else {
                failedIdsInSession.add(candidate.id)
            }
        }

        // Zero working configs left -> fully disconnect VPN and notify user!
        stopVpnInternal(
            "Рабочие VPN-конфиги не найдены (Telegram и Google недоступны ни через один сервер). VPN полностью отключён.",
            isOutageCutoff = true
        )
    }

    private fun stopVpnInternal(message: String, isOutageCutoff: Boolean) {
        watchdogJob?.cancel()
        watchdogJob = null
        XrayCoreBridge.stopCore()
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

    private fun buildStatusNotification(title: String, text: String): Notification {
        val openIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        return NotificationCompat.Builder(this, CHANNEL_STATUS)
            .setSmallIcon(android.R.drawable.ic_lock_lock)
            .setContentTitle(title)
            .setContentText(text)
            .setOngoing(true)
            .setContentIntent(openIntent)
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
            .setContentTitle("Рабочие VPN-конфиги не найдены — VPN отключён")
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
