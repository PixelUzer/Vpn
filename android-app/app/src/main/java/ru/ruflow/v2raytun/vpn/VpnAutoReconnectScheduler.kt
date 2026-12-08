package ru.ruflow.v2raytun.vpn

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.net.VpnService
import android.os.PowerManager
import android.os.SystemClock
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import ru.ruflow.v2raytun.core.DiagnosticLogger
import ru.ruflow.v2raytun.core.ServerPinger
import ru.ruflow.v2raytun.core.SubscriptionParser
import ru.ruflow.v2raytun.model.ConnectionState
import ru.ruflow.v2raytun.model.LogCategory
import ru.ruflow.v2raytun.model.WatchdogSettings

/**
 * Battery-friendly AlarmManager scheduler that retries VPN recovery after an error disconnect
 * (`FAILED_CUTOFF`), NEVER after a manual user disconnect or pause.
 *
 * Battery behavior:
 * - Default interval: 15 minutes (configurable in Settings).
 * - When Android Battery Saver (`isPowerSaveMode`) is enabled, automatically scales to at least 20 minutes.
 * - Uses inexact `AlarmManager.setAndAllowWhileIdle` (zero permanent foreground service or RAM drain).
 * - If device has no real working internet when woken, silently reschedules without starting Xray or scanning servers.
 */
object VpnAutoReconnectScheduler {

    const val ACTION_AUTO_RECONNECT_TICK = "ru.ruflow.v2raytun.ACTION_AUTO_RECONNECT_TICK"
    private const val REQUEST_CODE = 4201
    private const val BATTERY_SAVER_MIN_MINUTES = 20

    fun isBatterySaverActive(context: Context): Boolean {
        val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager ?: return false
        return runCatching { pm.isPowerSaveMode }.getOrDefault(false)
    }

    fun computeEffectiveIntervalMinutes(context: Context, settings: WatchdogSettings): Int {
        val configured = settings.autoReconnectIntervalMinutes.coerceIn(5, 120)
        return if (isBatterySaverActive(context)) {
            maxOf(configured, BATTERY_SAVER_MIN_MINUTES)
        } else {
            configured
        }
    }

    fun scheduleAfterError(context: Context, settings: WatchdogSettings): Int? {
        if (!settings.autoReconnectOnError) {
            cancel(context)
            return null
        }

        val appCtx = context.applicationContext
        val am = appCtx.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return null
        val intervalMinutes = computeEffectiveIntervalMinutes(appCtx, settings)
        val triggerAtElapsed = SystemClock.elapsedRealtime() + intervalMinutes * 60_000L

        val pi = buildPendingIntent(appCtx, createIfMissing = true) ?: return null
        runCatching {
            am.cancel(pi)
            am.setAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, triggerAtElapsed, pi)
        }.onSuccess {
            val powerNote = if (isBatterySaverActive(appCtx)) " (режим энергосбережения)" else ""
            DiagnosticLogger.info(
                LogCategory.WATCHDOG,
                "Авто-восстановление после ошибки запланировано через $intervalMinutes мин$powerNote."
            )
        }.onFailure { err ->
            DiagnosticLogger.warn(
                LogCategory.WATCHDOG,
                "Не удалось запланировать авто-восстановление: ${err.message}"
            )
        }
        return intervalMinutes
    }

    fun cancel(context: Context) {
        val appCtx = context.applicationContext
        val am = appCtx.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
        val existing = buildPendingIntent(appCtx, createIfMissing = false) ?: return
        runCatching {
            am.cancel(existing)
            existing.cancel()
        }
    }

    private fun buildPendingIntent(context: Context, createIfMissing: Boolean): PendingIntent? {
        val intent = Intent(context, VpnAutoReconnectReceiver::class.java).apply {
            action = ACTION_AUTO_RECONNECT_TICK
        }
        val flags = PendingIntent.FLAG_IMMUTABLE or
            if (createIfMissing) PendingIntent.FLAG_UPDATE_CURRENT else PendingIntent.FLAG_NO_CREATE
        return PendingIntent.getBroadcast(context, REQUEST_CODE, intent, flags)
    }
}

class VpnAutoReconnectReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent?) {
        if (intent?.action != VpnAutoReconnectScheduler.ACTION_AUTO_RECONNECT_TICK) return
        val appCtx = context.applicationContext
        val pendingResult = goAsync()

        CoroutineScope(Dispatchers.IO).launch {
            try {
                DiagnosticLogger.init(appCtx)
                val settings = SubscriptionParser.loadWatchdogSettings(appCtx)
                if (!settings.autoReconnectOnError) {
                    VpnAutoReconnectScheduler.cancel(appCtx)
                    return@launch
                }

                // Never override manual disconnect, active pause, or an already-running VPN tunnel
                val (persistedState, _) = SubscriptionParser.loadPersistedConnectionState(appCtx)
                if (persistedState != ConnectionState.FAILED_CUTOFF.name ||
                    VpnRuntimeState.hasActiveSystemVpnTransport(appCtx)
                ) {
                    VpnAutoReconnectScheduler.cancel(appCtx)
                    return@launch
                }

                // Verify system VPN consent is still granted before attempting background start
                if (VpnService.prepare(appCtx) != null) {
                    DiagnosticLogger.warn(
                        LogCategory.WATCHDOG,
                        "Авто-восстановление пропущено: требуется системное разрешение VPN."
                    )
                    VpnAutoReconnectScheduler.cancel(appCtx)
                    return@launch
                }

                // Check real internet connectivity BEFORE waking RuFlowVpnService or scanning servers
                if (!ServerPinger.hasRealInternetConnectivity(appCtx, forceFresh = true)) {
                    DiagnosticLogger.info(
                        LogCategory.WATCHDOG,
                        "Авто-восстановление отложено: на устройстве нет рабочего интернета."
                    )
                    VpnAutoReconnectScheduler.scheduleAfterError(appCtx, settings)
                    return@launch
                }

                DiagnosticLogger.info(
                    LogCategory.WATCHDOG,
                    "Интернет доступен — запускаю авто-восстановление и поиск рабочего сервера."
                )
                val serviceIntent = Intent(appCtx, RuFlowVpnService::class.java).apply {
                    action = RuFlowVpnService.ACTION_AUTO_RECONNECT
                }
                runCatching {
                    ContextCompat.startForegroundService(appCtx, serviceIntent)
                }.onFailure { err ->
                    DiagnosticLogger.warn(
                        LogCategory.WATCHDOG,
                        "Не удалось запустить службу авто-восстановления (${err.javaClass.simpleName}: ${err.message}); повторю позже."
                    )
                    VpnAutoReconnectScheduler.scheduleAfterError(appCtx, settings)
                }
            } finally {
                pendingResult.finish()
            }
        }
    }
}
