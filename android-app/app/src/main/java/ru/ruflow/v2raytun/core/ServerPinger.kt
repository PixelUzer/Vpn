package ru.ruflow.v2raytun.core

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import ru.ruflow.v2raytun.model.LogCategory
import ru.ruflow.v2raytun.model.ServerStatus
import ru.ruflow.v2raytun.model.VpnProtocol
import ru.ruflow.v2raytun.model.VpnServer
import ru.ruflow.v2raytun.vpn.XrayCoreBridge
import java.util.concurrent.atomic.AtomicInteger

object ServerPinger {

    private const val REAL_TEST_URL = "https://www.google.com/generate_204"
    private const val TELEGRAM_TEST_URL = "https://api.telegram.org"

    data class WatchdogProbeResult(
        val telegramOk: Boolean,
        val googleOk: Boolean,
        val avgLatencyMs: Int?
    ) {
        fun isHealthy(requireTelegram: Boolean, requireGoogle: Boolean): Boolean {
            if (requireTelegram && !telegramOk) return false
            if (requireGoogle && !googleOk) return false
            return telegramOk || googleOk
        }
    }

    fun hasActiveInternet(context: Context): Boolean {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            ?: return false
        val network = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(network) ?: return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
    }

    /**
     * Real end-to-end VPN server ping via `Libv2ray.measureOutboundDelay`.
     * Sends an actual HTTP 204 request through the server's VLESS/VMess/Trojan/SS tunnel.
     * Eliminates fake 8ms ISP/DPI TCP-only pings and offline false positives.
     */
    suspend fun pingSingleServerReal(
        context: Context,
        server: VpnServer,
        testUrl: String = REAL_TEST_URL
    ): Pair<VpnServer, String?> = withContext(Dispatchers.IO) {
        if (!hasActiveInternet(context)) {
            return@withContext server.copy(
                latencyMs = null,
                status = ServerStatus.FAILED,
                googleOk = false,
                telegramOk = false
            ) to "Нет подключения к интернету"
        }

        if (server.protocol == VpnProtocol.BYEDPI || server.protocol == VpnProtocol.TG_WS_PROXY) {
            return@withContext server to "Локальный экстренный режим ${server.protocol.label} (запускается только при подключении)"
        }

        val testConfig = XrayConfigBuilder.buildDelayTestConfigJson(server)
            ?: return@withContext server.copy(
                latencyMs = null,
                status = ServerStatus.FAILED
            ) to "Протокол ${server.protocol.label} не поддерживается ядром Xray"

        val (delayMs, errMsg) = XrayCoreBridge.measureOutboundDelay(context, testConfig, testUrl)
        if (delayMs != null && delayMs > 0) {
            server.copy(
                latencyMs = delayMs,
                status = ServerStatus.HEALTHY,
                googleOk = true
            ) to null
        } else {
            server.copy(
                latencyMs = null,
                status = ServerStatus.FAILED,
                googleOk = false
            ) to errMsg
        }
    }

    /**
     * Real Watchdog health check through the running Xray core (`measureDelay`).
     * Probes Google and Telegram IN PARALLEL through the active VPN tunnel to cut cellular
     * radio active time (`RRC_CONNECTED` tail energy) in half on every Watchdog cycle.
     */
    suspend fun probeActiveTunnelTelegramAndGoogle(
        checkTelegram: Boolean,
        checkGoogle: Boolean
    ): WatchdogProbeResult = coroutineScope {
        val ggDeferred = if (checkGoogle) {
            async(Dispatchers.IO) { XrayCoreBridge.measureRealDelay(REAL_TEST_URL) }
        } else null
        val tgDeferred = if (checkTelegram) {
            async(Dispatchers.IO) { XrayCoreBridge.measureRealDelay(TELEGRAM_TEST_URL) }
        } else null

        val ggDelay = ggDeferred?.await() ?: 1L
        val tgDelay = tgDeferred?.await() ?: 1L

        val ggOk = !checkGoogle || (ggDelay != null && ggDelay > 0)
        val tgOk = !checkTelegram || (tgDelay != null && tgDelay > 0)
        val samples = listOfNotNull(
            if (checkGoogle) ggDelay?.toInt() else null,
            if (checkTelegram) tgDelay?.toInt() else null
        ).filter { it > 0 }

        WatchdogProbeResult(
            telegramOk = tgOk,
            googleOk = ggOk,
            avgLatencyMs = if (samples.isNotEmpty()) samples.average().toInt() else null
        )
    }

    /**
     * Concurrent real Xray outbound delay test across large subscriptions (250–600+ servers).
     * Uses bounded concurrency (`maxConcurrency = 8`) to keep RAM/CPU smooth and reports live progress.
     */
    suspend fun pingAllServersReal(
        context: Context,
        servers: List<VpnServer>,
        maxConcurrency: Int = 8,
        onProgress: (checked: Int, total: Int, healthy: Int) -> Unit = { _, _, _ -> }
    ): List<VpnServer> = coroutineScope {
        if (!hasActiveInternet(context)) {
            DiagnosticLogger.warn(LogCategory.PING, "Пинг отменён: на устройстве нет подключения к интернету.")
            return@coroutineScope servers.map {
                it.copy(latencyMs = null, status = ServerStatus.FAILED, googleOk = false, telegramOk = false)
            }
        }

        XrayCoreBridge.ensureCoreEnv(context)

        val total = servers.size
        val checkedCounter = AtomicInteger(0)
        val healthyCounter = AtomicInteger(0)
        val loggedSampleErrors = AtomicInteger(0)
        val semaphore = Semaphore(maxConcurrency)

        servers.map { server ->
            async(Dispatchers.IO) {
                if (server.protocol == VpnProtocol.BYEDPI || server.protocol == VpnProtocol.TG_WS_PROXY) {
                    val checked = checkedCounter.incrementAndGet()
                    if (checked == total || checked % 5 == 0) {
                        onProgress(checked, total, healthyCounter.get())
                    }
                    return@async server
                }
                semaphore.withPermit {
                    val (updated, errMsg) = pingSingleServerReal(context, server, REAL_TEST_URL)
                    val checked = checkedCounter.incrementAndGet()
                    val healthy = if (updated.status == ServerStatus.HEALTHY) {
                        healthyCounter.incrementAndGet()
                    } else {
                        if (errMsg != null && loggedSampleErrors.incrementAndGet() <= 3) {
                            DiagnosticLogger.warn(
                                LogCategory.PING,
                                "Пример сбоя «${server.name}» (${server.protocol.label}): $errMsg"
                            )
                        }
                        healthyCounter.get()
                    }
                    if (checked == total || checked % 5 == 0) {
                        onProgress(checked, total, healthy)
                    }
                    updated
                }
            }
        }.awaitAll()
    }
}
