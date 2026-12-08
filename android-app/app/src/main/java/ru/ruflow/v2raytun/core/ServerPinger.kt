package ru.ruflow.v2raytun.core

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import ru.ruflow.v2raytun.model.LogCategory
import ru.ruflow.v2raytun.model.ServerStatus
import ru.ruflow.v2raytun.model.VpnProtocol
import ru.ruflow.v2raytun.model.VpnServer
import ru.ruflow.v2raytun.vpn.XrayCoreBridge
import java.net.InetSocketAddress
import java.net.Socket
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

object ServerPinger {

    const val DEFAULT_PING_MAX_MS = 1500

    // Plain HTTP 204 inside the already-encrypted VPN tunnel avoids redundant nested TLS handshake latency
    // (+400..900ms) while still 100% verifying real end-to-end exit-node internet proxying.
    private const val FAST_IN_TUNNEL_TEST_URL = "http://cp.cloudflare.com/generate_204"
    private const val FALLBACK_TEST_URL = "http://connectivitycheck.gstatic.com/generate_204"
    private const val REAL_TEST_URL = "https://www.google.com/generate_204"
    private const val TELEGRAM_TEST_URL = "https://api.telegram.org"

    private const val CONNECTIVITY_CACHE_TTL_MS = 4_000L

    @Volatile
    private var lastVerifiedOnlineAtMs: Long = 0L

    // Direct upstream endpoints (both RU and global) to distinguish "dead mobile data / Wi-Fi without internet"
    // from "ISP blocked foreign VPN server while device internet itself works".
    private val directConnectivityProbes = listOf(
        "77.88.8.8" to 53,
        "1.1.1.1" to 443,
        "8.8.8.8" to 53,
        "ya.ru" to 443
    )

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

    /**
     * Fast synchronous OS-level check for an active network interface with INTERNET capability.
     */
    fun hasActiveInternet(context: Context): Boolean {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            ?: return false
        val network = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(network) ?: return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
    }

    /**
     * Finds a real underlying (non-VPN) Android Network interface so direct connectivity checks
     * bypass any broken VPN tunnel and accurately detect dead cellular data or "Wi-Fi without internet".
     */
    private fun findUnderlyingPhysicalNetwork(cm: ConnectivityManager): Network? {
        val active = cm.activeNetwork
        if (active != null) {
            val caps = cm.getNetworkCapabilities(active)
            if (caps != null &&
                caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
                !caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)
            ) {
                return active
            }
        }
        @Suppress("DEPRECATION")
        for (net in cm.allNetworks) {
            val caps = cm.getNetworkCapabilities(net) ?: continue
            if (caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
                !caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)
            ) {
                return net
            }
        }
        return null
    }

    /**
     * Two-tier real internet connectivity verification:
     * 1. Instant OS check (interface + INTERNET capability).
     * 2. Fast parallel direct TCP reachability probe (1.4s max) across RU + global endpoints bound
     *    to the physical network, preventing endless 600-server searches when mobile data is dead
     *    or Wi-Fi has no upstream internet.
     */
    suspend fun hasRealInternetConnectivity(
        context: Context,
        forceFresh: Boolean = false
    ): Boolean = withContext(Dispatchers.IO) {
        if (!hasActiveInternet(context)) {
            lastVerifiedOnlineAtMs = 0L
            return@withContext false
        }

        val now = System.currentTimeMillis()
        if (!forceFresh && now - lastVerifiedOnlineAtMs in 0..CONNECTIVITY_CACHE_TTL_MS) {
            return@withContext true
        }

        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            ?: return@withContext false
        val physicalNet = findUnderlyingPhysicalNetwork(cm)

        val anyReachable = AtomicBoolean(false)
        coroutineScope {
            val jobs = directConnectivityProbes.map { (host, port) ->
                async(Dispatchers.IO) {
                    if (anyReachable.get()) return@async true
                    val reachable = runCatching {
                        val socket = physicalNet?.socketFactory?.createSocket() ?: Socket()
                        socket.use { s ->
                            s.connect(InetSocketAddress(host, port), 1400)
                            true
                        }
                    }.getOrDefault(false)
                    if (reachable) {
                        anyReachable.set(true)
                    }
                    reachable
                }
            }
            withTimeoutOrNull(1600L) {
                jobs.awaitAll()
            }
        }

        if (anyReachable.get()) {
            lastVerifiedOnlineAtMs = System.currentTimeMillis()
            true
        } else {
            lastVerifiedOnlineAtMs = 0L
            false
        }
    }

    /**
     * Real end-to-end VPN server ping via `Libv2ray.measureOutboundDelay`.
     * Enforces the user's configured max response time (`maxResponseMs`, default 1500 ms) and a hard
     * timeout so dead/blackholed nodes never hang the queue.
     */
    suspend fun pingSingleServerReal(
        context: Context,
        server: VpnServer,
        maxResponseMs: Int = DEFAULT_PING_MAX_MS,
        testUrl: String = FAST_IN_TUNNEL_TEST_URL,
        skipConnectivityProbe: Boolean = false
    ): Pair<VpnServer, String?> = withContext(Dispatchers.IO) {
        val effectiveLimitMs = maxResponseMs.coerceIn(500, 5000)

        if (!skipConnectivityProbe && !hasRealInternetConnectivity(context)) {
            return@withContext server.copy(
                latencyMs = null,
                status = ServerStatus.FAILED,
                googleOk = false,
                telegramOk = false
            ) to "Нет рабочего подключения к интернету"
        }

        if (server.protocol == VpnProtocol.BYEDPI || server.protocol == VpnProtocol.TG_WS_PROXY) {
            return@withContext server to "Локальный экстренный режим ${server.protocol.label} (запускается только при подключении)"
        }

        val testConfig = XrayConfigBuilder.buildDelayTestConfigJson(server)
            ?: return@withContext server.copy(
                latencyMs = null,
                status = ServerStatus.FAILED
            ) to "Протокол ${server.protocol.label} не поддерживается ядром Xray"

        // Allow slight Xray core spin-up overhead on top of the response limit, but abort hung probes
        val hardTimeoutMs = (effectiveLimitMs + 1500L).coerceIn(2200L, 6500L)

        var probePair = withTimeoutOrNull(hardTimeoutMs) {
            XrayCoreBridge.measureOutboundDelay(context, testConfig, testUrl)
        }

        // If primary endpoint returned negative/error (e.g. exit node blocks Cloudflare), try fallback once
        if (probePair != null && (probePair.first == null || probePair.first!! <= 0) && testUrl == FAST_IN_TUNNEL_TEST_URL) {
            val fallbackPair = withTimeoutOrNull(hardTimeoutMs) {
                XrayCoreBridge.measureOutboundDelay(context, testConfig, FALLBACK_TEST_URL)
            }
            if (fallbackPair != null && fallbackPair.first != null && fallbackPair.first!! > 0) {
                probePair = fallbackPair
            }
        }

        if (probePair == null) {
            return@withContext server.copy(
                latencyMs = null,
                status = ServerStatus.FAILED,
                googleOk = false
            ) to "Таймаут ответа (>${effectiveLimitMs} мс)"
        }

        val (delayMs, errMsg) = probePair
        when {
            delayMs != null && delayMs in 1..effectiveLimitMs -> {
                server.copy(
                    latencyMs = delayMs,
                    status = ServerStatus.HEALTHY,
                    googleOk = true
                ) to null
            }
            delayMs != null && delayMs > effectiveLimitMs -> {
                server.copy(
                    latencyMs = delayMs,
                    status = ServerStatus.FAILED,
                    googleOk = false
                ) to "Слишком медленный ответ: $delayMs мс (лимит $effectiveLimitMs мс)"
            }
            else -> {
                server.copy(
                    latencyMs = null,
                    status = ServerStatus.FAILED,
                    googleOk = false
                ) to (errMsg ?: "Нет ответа через прокси")
            }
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
     * Verifies real internet availability upfront and aborts cleanly if device connectivity dies mid-run.
     */
    suspend fun pingAllServersReal(
        context: Context,
        servers: List<VpnServer>,
        maxResponseMs: Int = DEFAULT_PING_MAX_MS,
        maxConcurrency: Int = 8,
        onProgress: (checked: Int, total: Int, healthy: Int) -> Unit = { _, _, _ -> }
    ): List<VpnServer> = coroutineScope {
        val effectiveLimitMs = maxResponseMs.coerceIn(500, 5000)

        if (!hasRealInternetConnectivity(context, forceFresh = true)) {
            DiagnosticLogger.warn(
                LogCategory.PING,
                "Пинг отменён: на устройстве нет рабочего интернета (мобильная сеть или Wi-Fi без доступа)."
            )
            return@coroutineScope servers.map {
                it.copy(latencyMs = null, status = ServerStatus.FAILED, googleOk = false, telegramOk = false)
            }
        }

        XrayCoreBridge.ensureCoreEnv(context)

        val total = servers.size
        val checkedCounter = AtomicInteger(0)
        val healthyCounter = AtomicInteger(0)
        val consecutiveFailures = AtomicInteger(0)
        val loggedSampleErrors = AtomicInteger(0)
        val offlineAborted = AtomicBoolean(false)
        val semaphore = Semaphore(maxConcurrency.coerceIn(2, 10))

        servers.map { server ->
            async(Dispatchers.IO) {
                if (server.protocol == VpnProtocol.BYEDPI || server.protocol == VpnProtocol.TG_WS_PROXY) {
                    val checked = checkedCounter.incrementAndGet()
                    if (checked == total || checked % 5 == 0) {
                        onProgress(checked, total, healthyCounter.get())
                    }
                    return@async server
                }
                if (offlineAborted.get()) {
                    return@async server
                }
                semaphore.withPermit {
                    if (offlineAborted.get()) {
                        return@withPermit server
                    }
                    // If many servers fail in a row, verify device still actually has internet
                    if (consecutiveFailures.get() >= 12 && consecutiveFailures.get() % 12 == 0) {
                        if (!hasRealInternetConnectivity(context, forceFresh = true)) {
                            if (offlineAborted.compareAndSet(false, true)) {
                                DiagnosticLogger.warn(
                                    LogCategory.PING,
                                    "Пинг прерван: потеряно подключение к интернету на устройстве."
                                )
                            }
                            return@withPermit server
                        }
                    }

                    val (updated, errMsg) = pingSingleServerReal(
                        context = context,
                        server = server,
                        maxResponseMs = effectiveLimitMs,
                        testUrl = FAST_IN_TUNNEL_TEST_URL,
                        skipConnectivityProbe = true
                    )
                    val checked = checkedCounter.incrementAndGet()
                    val healthy = if (updated.status == ServerStatus.HEALTHY) {
                        consecutiveFailures.set(0)
                        healthyCounter.incrementAndGet()
                    } else {
                        consecutiveFailures.incrementAndGet()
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
