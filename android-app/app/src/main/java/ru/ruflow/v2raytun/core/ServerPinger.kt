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
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

object ServerPinger {

    const val DEFAULT_PING_MAX_MS = 120
    const val MIN_PING_MAX_MS = 30
    const val MAX_PING_MAX_MS = 1500
    const val SINGLE_SERVER_FIXED_MAX_MS = 4000

    private const val WATCHDOG_PROBE_TIMEOUT_MS = 9_000L

    // Plain HTTP 204 inside the already-encrypted VPN tunnel avoids redundant nested TLS handshake latency
    // while 100% verifying real end-to-end exit-node internet proxying (not fake local CDN/ISP TCP SYN-ACKs).
    private const val FAST_IN_TUNNEL_TEST_URL = "http://cp.cloudflare.com/generate_204"
    private const val FALLBACK_TEST_URL = "http://connectivitycheck.gstatic.com/generate_204"
    private const val REAL_TEST_URL = "https://www.google.com/generate_204"
    private const val TELEGRAM_TEST_URL = "https://api.telegram.org"

    private const val CONNECTIVITY_CACHE_TTL_MS = 4_000L
    private val DNS_RESOLVE_FAILED = Any()

    @Volatile
    private var lastVerifiedOnlineAtMs: Long = 0L

    @Volatile
    private var trackedPhysicalNetwork: Network? = null

    fun updateTrackedPhysicalNetwork(network: Network?) {
        trackedPhysicalNetwork = network
    }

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

    private fun isUsablePhysicalNetwork(caps: NetworkCapabilities?, requireValidated: Boolean): Boolean {
        if (caps == null) return false
        if (!caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)) return false
        if (caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) return false
        if (requireValidated && !caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)) return false
        return true
    }

    /**
     * Finds a real underlying (non-VPN) Android Network interface so direct connectivity checks
     * and TCP pre-filters bypass any active/broken VPN tunnel — preferring VALIDATED Wi-Fi/Cellular
     * networks over secondary/IMS interfaces on Android 16/17.
     */
    private fun findUnderlyingPhysicalNetwork(cm: ConnectivityManager): Network? {
        val tracked = trackedPhysicalNetwork
        if (tracked != null) {
            val caps = runCatching { cm.getNetworkCapabilities(tracked) }.getOrNull()
            if (isUsablePhysicalNetwork(caps, requireValidated = true)) {
                return tracked
            }
        }

        val active = cm.activeNetwork
        if (active != null) {
            val caps = cm.getNetworkCapabilities(active)
            if (isUsablePhysicalNetwork(caps, requireValidated = true)) {
                return active
            }
        }

        var unvalidatedFallback: Network? = if (tracked != null &&
            isUsablePhysicalNetwork(runCatching { cm.getNetworkCapabilities(tracked) }.getOrNull(), requireValidated = false)
        ) {
            tracked
        } else null

        @Suppress("DEPRECATION")
        for (net in cm.allNetworks) {
            val caps = cm.getNetworkCapabilities(net) ?: continue
            if (isUsablePhysicalNetwork(caps, requireValidated = true)) {
                return net
            }
            if (unvalidatedFallback == null && isUsablePhysicalNetwork(caps, requireValidated = false)) {
                unvalidatedFallback = net
            }
        }

        if (active != null && isUsablePhysicalNetwork(cm.getNetworkCapabilities(active), requireValidated = false)) {
            return active
        }
        return unvalidatedFallback
    }

    /**
     * Two-tier real internet connectivity verification:
     * 1. Instant OS check (interface + INTERNET capability).
     * 2. Fast parallel direct TCP reachability probe (1.4s max) across RU + global endpoints bound
     *    to the physical network, with direct socket fallback (app is excluded via addDisallowedApplication)
     *    so Wi-Fi/LTE handoffs never falsely report "offline" on Android 16/17.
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

        // If bound physicalNet handle was stale during Wi-Fi <-> cellular handoff, verify once via default
        // socket (safe because RuFlowVpnService excludes our own packageName from the VPN TUN).
        if (!anyReachable.get() && physicalNet != null) {
            coroutineScope {
                val fallbackProbes = listOf("77.88.8.8" to 53, "1.1.1.1" to 443)
                val fallbackJobs = fallbackProbes.map { (host, port) ->
                    async(Dispatchers.IO) {
                        if (anyReachable.get()) return@async true
                        val reachable = runCatching {
                            Socket().use { s ->
                                s.connect(InetSocketAddress(host, port), 1200)
                                true
                            }
                        }.getOrDefault(false)
                        if (reachable) {
                            anyReachable.set(true)
                        }
                        reachable
                    }
                }
                withTimeoutOrNull(1400L) {
                    fallbackJobs.awaitAll()
                }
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
     * Fast TCP SYN-ACK pre-filter with per-batch DNS caching.
     * Used ONLY as a fast pre-filter to immediately drop dead/unreachable IPs within `maxResponseMs`
     * before launching real Xray outbound delay measurement (`measureOutboundDelay`), so local CDN edge
     * nodes or ISP DPI stubs never report fake 7ms latencies to distant countries.
     */
    private suspend fun measureFastTcpPingMs(
        host: String,
        port: Int,
        maxResponseMs: Int,
        physicalNet: Network?,
        dnsCache: ConcurrentHashMap<String, Any>? = null
    ): Int? {
        val cleanHost = host.trim()
        if (cleanHost.isEmpty() || port !in 1..65535) return null

        val resolved: InetAddress? = resolveHostCached(cleanHost, physicalNet, dnsCache, maxResponseMs)
        if (resolved == null) return null

        return runCatching {
            val socket = physicalNet?.socketFactory?.createSocket() ?: Socket()
            socket.use { s ->
                val startNs = System.nanoTime()
                s.connect(InetSocketAddress(resolved, port), maxResponseMs)
                val rttMs = ((System.nanoTime() - startNs) / 1_000_000L).toInt().coerceAtLeast(1)
                if (rttMs <= maxResponseMs) rttMs else null
            }
        }.getOrNull()
    }

    private suspend fun resolveHostCached(
        host: String,
        physicalNet: Network?,
        dnsCache: ConcurrentHashMap<String, Any>?,
        maxResponseMs: Int
    ): InetAddress? {
        if (dnsCache != null) {
            val cached = dnsCache[host]
            if (cached === DNS_RESOLVE_FAILED) return null
            if (cached is InetAddress) return cached
        }

        val dnsTimeoutMs = (maxResponseMs + 250L).coerceIn(300L, 1200L)
        val addr = withTimeoutOrNull(dnsTimeoutMs) {
            runCatching {
                physicalNet?.getByName(host) ?: InetAddress.getByName(host)
            }.getOrNull()
        }

        if (dnsCache != null) {
            dnsCache[host] = addr ?: DNS_RESOLVE_FAILED
        }
        return addr
    }

    /**
     * Honest two-stage server ping:
     * 1. Stage 1 (Fast TCP Pre-Filter): For TCP-based protocols, checks if the TCP port responds within
     *    `maxResponseMs`. Dead/blackholed servers abort immediately at `maxResponseMs` without wasting time
     *    spinning up an Xray instance.
     * 2. Stage 2 (Real Xray End-to-End Delay): Measures the true proxy round-trip delay via
     *    `XrayCoreBridge.measureOutboundDelay` so the reported latency is the REAL exit-node latency
     *    (never a fake 7ms local CDN/ISP TCP handshake) and enforces `delayMs <= effectiveLimitMs`.
     *
     * Note: When pinging a single server via the individual row button, callers pass
     * `maxResponseMs = SINGLE_SERVER_FIXED_MAX_MS` (4000 ms) and `allowExtendedSingleServerLimit = true`.
     */
    suspend fun pingSingleServerReal(
        context: Context,
        server: VpnServer,
        maxResponseMs: Int = DEFAULT_PING_MAX_MS,
        testUrl: String = FAST_IN_TUNNEL_TEST_URL,
        skipConnectivityProbe: Boolean = false,
        verifyThroughXray: Boolean = true,
        allowExtendedSingleServerLimit: Boolean = false,
        physicalNetOverride: Network? = null,
        dnsCache: ConcurrentHashMap<String, Any>? = null
    ): Pair<VpnServer, String?> = withContext(Dispatchers.IO) {
        val isExperimentalFree = server.groupId == ExperimentalFreeServers.FREE_GROUP_ID
        val useExtendedLimit = allowExtendedSingleServerLimit || isExperimentalFree
        val upperBound = if (useExtendedLimit) {
            maxOf(SINGLE_SERVER_FIXED_MAX_MS, ExperimentalFreeServers.MAX_PING_MS)
        } else {
            MAX_PING_MAX_MS
        }
        val effectiveLimitMs = if (isExperimentalFree) {
            ExperimentalFreeServers.MAX_PING_MS
        } else {
            maxResponseMs.coerceIn(MIN_PING_MAX_MS, upperBound)
        }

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

        val physicalNet = physicalNetOverride ?: run {
            val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            cm?.let { findUnderlyingPhysicalNetwork(it) }
        }

        // Stage 1: For TCP protocols, fast-fail dead/unreachable hosts in exact `effectiveLimitMs`
        // before spinning up Xray-core.
        if (server.protocol != VpnProtocol.HYSTERIA2) {
            val tcpPreCheckMs = measureFastTcpPingMs(
                host = server.host,
                port = server.port,
                maxResponseMs = effectiveLimitMs,
                physicalNet = physicalNet,
                dnsCache = dnsCache
            )
            if (tcpPreCheckMs == null) {
                return@withContext server.copy(
                    latencyMs = null,
                    status = ServerStatus.FAILED,
                    googleOk = false
                ) to "Не ответил за $effectiveLimitMs мс"
            }
            if (!verifyThroughXray) {
                return@withContext server.copy(
                    latencyMs = tcpPreCheckMs,
                    status = ServerStatus.HEALTHY,
                    googleOk = true
                ) to null
            }
        }

        // Stage 2: Real Xray outbound delay measurement through the proxy tunnel
        val testConfig = XrayConfigBuilder.buildDelayTestConfigJson(server)
            ?: return@withContext server.copy(
                latencyMs = null,
                status = ServerStatus.FAILED
            ) to "Протокол ${server.protocol.label} не поддерживается ядром Xray"

        // Give Xray core ~450ms of local initialization budget on top of the network deadline,
        // while still cutting off hung proxy handshakes fast so the queue keeps moving.
        val hardTimeoutMs = if (useExtendedLimit) {
            (effectiveLimitMs + 1200L).coerceIn(2000L, 5500L)
        } else {
            (effectiveLimitMs + 450L).coerceIn(550L, 2200L)
        }

        var probePair = withTimeoutOrNull(hardTimeoutMs) {
            XrayCoreBridge.measureOutboundDelay(context, testConfig, testUrl)
        }

        // For single-server manual test or experimental free servers, if Cloudflare 204 is blocked on the exit node, try Google 204 fallback
        if (useExtendedLimit &&
            probePair != null &&
            (probePair.first == null || probePair.first!! <= 0) &&
            testUrl == FAST_IN_TUNNEL_TEST_URL
        ) {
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
            ) to "Таймаут ответа (>$effectiveLimitMs мс)"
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
     * Probes Google and Telegram IN PARALLEL through the active VPN tunnel with a strict timeout.
     * IMPORTANT: Never coerce null probe errors to positive ms — null means the tunnel FAILED!
     */
    suspend fun probeActiveTunnelTelegramAndGoogle(
        checkTelegram: Boolean,
        checkGoogle: Boolean
    ): WatchdogProbeResult = coroutineScope {
        val effectiveCheckGoogle = checkGoogle || !checkTelegram
        val effectiveCheckTelegram = checkTelegram

        val ggDeferred = if (effectiveCheckGoogle) {
            async(Dispatchers.IO) {
                withTimeoutOrNull(WATCHDOG_PROBE_TIMEOUT_MS) {
                    XrayCoreBridge.measureRealDelay(REAL_TEST_URL)
                }
            }
        } else null
        val tgDeferred = if (effectiveCheckTelegram) {
            async(Dispatchers.IO) {
                withTimeoutOrNull(WATCHDOG_PROBE_TIMEOUT_MS) {
                    XrayCoreBridge.measureRealDelay(TELEGRAM_TEST_URL)
                }
            }
        } else null

        val ggDelay: Long? = if (effectiveCheckGoogle) ggDeferred?.await() else null
        val tgDelay: Long? = if (effectiveCheckTelegram) tgDeferred?.await() else null

        val ggOk = !effectiveCheckGoogle || (ggDelay != null && ggDelay > 0L)
        val tgOk = !effectiveCheckTelegram || (tgDelay != null && tgDelay > 0L)
        val samples = listOfNotNull(
            if (effectiveCheckGoogle) ggDelay?.toInt() else null,
            if (effectiveCheckTelegram) tgDelay?.toInt() else null
        ).filter { it > 0 }

        WatchdogProbeResult(
            telegramOk = tgOk,
            googleOk = ggOk,
            avgLatencyMs = if (samples.isNotEmpty()) samples.average().toInt() else null
        )
    }

    /**
     * Concurrent real two-stage Xray ping across large subscriptions (250–600+ servers).
     * - Stage 1 TCP pre-filter drops dead IPs in `maxResponseMs` without spinning up Xray.
     * - Stage 2 `measureOutboundDelay` measures real end-to-end proxy latency (never fake 7ms CDN TCP).
     */
    suspend fun pingAllServersReal(
        context: Context,
        servers: List<VpnServer>,
        maxResponseMs: Int = DEFAULT_PING_MAX_MS,
        maxConcurrency: Int = 14,
        onProgress: (checked: Int, total: Int, healthy: Int) -> Unit = { _, _, _ -> }
    ): List<VpnServer> = coroutineScope {
        val effectiveLimitMs = maxResponseMs.coerceIn(MIN_PING_MAX_MS, MAX_PING_MAX_MS)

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

        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
        val physicalNet = cm?.let { findUnderlyingPhysicalNetwork(it) }
        val dnsCache = ConcurrentHashMap<String, Any>()

        val total = servers.size
        val checkedCounter = AtomicInteger(0)
        val healthyCounter = AtomicInteger(0)
        val consecutiveFailures = AtomicInteger(0)
        val loggedSampleErrors = AtomicInteger(0)
        val offlineAborted = AtomicBoolean(false)
        val semaphore = Semaphore(maxConcurrency.coerceIn(4, 20))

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
                    val failStreak = consecutiveFailures.get()
                    if (failStreak >= 24 && failStreak % 24 == 0) {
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
                        skipConnectivityProbe = true,
                        verifyThroughXray = true,
                        allowExtendedSingleServerLimit = false,
                        physicalNetOverride = physicalNet,
                        dnsCache = dnsCache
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
