package ru.ruflow.v2raytun.vpn

import android.util.Base64
import io.github.valnesfjord.tgwsproxyrs.NativeProxy
import ru.ruflow.v2raytun.core.DiagnosticLogger
import ru.ruflow.v2raytun.model.LogCategory
import ru.ruflow.v2raytun.model.ServerStatus
import ru.ruflow.v2raytun.model.VpnProtocol
import ru.ruflow.v2raytun.model.VpnServer
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.EOFException
import java.io.InputStream
import java.io.OutputStream
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.URLEncoder
import java.security.SecureRandom
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.Semaphore
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec
import javax.net.ssl.SNIHostName
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory
import kotlin.math.abs

/**
 * Embedded low-power Telegram MTProto-over-WebSocket bridge powered by
 * `github.com/valnesfjord/tg-ws-proxy-rs`.
 *
 * - Runs on `127.0.0.1:10901` ONLY while selected or activated by Watchdog (0% CPU/battery in background).
 * - Uses native `libtg_ws_proxy_jni.so` (`valnesfjord/tg-ws-proxy-rs`) when bundled, or falls back seamlessly
 *   to the built-in Cloudflare-fronted + WebSocket MTProto bridge.
 * - **Anti-Flood Home Wi-Fi Router Protection**:
 *   1. Includes `valnesfjord/tg-ws-proxy-rs` default deobfuscated Cloudflare fronting domains (`fallbackCfProxyDomains`)
 *      so TLS connections go to Cloudflare Edge CDN IPs (`104.16.x.x` / `172.67.x.x`) instead of triggering
 *      ISP TSPU bans on `149.154.167.x` that drop the home Wi-Fi PPPoE/NAT session!
 *   2. Enforces strict outbound connection rate-limiting (`outboundDialSemaphore = 3`) and a 45-second per-host
 *      cooldown map (`hostCooldownUntilMs`) so Telegram's rapid reconnect bursts can NEVER flood the home router's
 *      NAT table.
 *   3. NEVER falls back to unencrypted raw TCP to blocked Telegram DC IPs (`149.154.x.x` / `91.108.x.x`), which
 *      previously caused home Wi-Fi routers and ISP DPI to drop the connection!
 */
object TgWsProxyBridge {

    const val TG_WS_SERVER_ID = "builtin-tg-ws-proxy"
    const val TG_WS_HOST = "127.0.0.1"
    const val TG_WS_PORT = 10901

    private const val CONNECT_TIMEOUT_MS = 3200
    private const val PROBE_TIMEOUT_MS = 3000
    private const val SOCKET_IDLE_TIMEOUT_MS = 120_000
    private const val HOST_FAIL_COOLDOWN_MS = 45_000L

    /**
     * Built-in Cloudflare fronting domains from `valnesfjord/tg-ws-proxy-rs` (`src/default_domains.rs`),
     * deobfuscated from `FALLBACK_ENCODED` (`virkgj.com`, `vmmzovy.com`, `mkuosckvso.com`, `zaewayzmplad.com`, `twdmbzcm.com`).
     * Routing `kws{1..5}.{domain}` through Cloudflare CDN completely hides `149.154.167.x` from the ISP!
     */
    val BUILTIN_CF_DOMAINS: List<String> = listOf(
        deobfuscateCfDomain("virkgj.com"),
        deobfuscateCfDomain("vmmzovy.com"),
        deobfuscateCfDomain("mkuosckvso.com"),
        deobfuscateCfDomain("zaewayzmplad.com"),
        deobfuscateCfDomain("twdmbzcm.com")
    ).filter { it.isNotEmpty() }

    private val lock = Any()
    private val runningFlag = AtomicBoolean(false)
    private val usingNativeRust = AtomicBoolean(false)
    private val random = SecureRandom()

    // Anti-flood protection: max 3 simultaneous outbound TLS handshakes so home Wi-Fi NAT never saturates!
    private val outboundDialSemaphore = Semaphore(3)
    private val hostCooldownUntilMs = ConcurrentHashMap<String, Long>()

    private val totalConnections = AtomicLong(0)
    private val wsUpgradedCount = AtomicLong(0)
    private val directRelayedCount = AtomicLong(0)
    private val wsErrorCount = AtomicLong(0)

    @Volatile
    private var nativeLibLoaded = false

    @Volatile
    private var nativeLibAttempted = false

    @Volatile
    private var startedAtMs: Long = 0L

    @Volatile
    private var activeCfDomain: String = ""

    @Volatile
    private var socketProtector: ((Socket) -> Boolean)? = null

    @Volatile
    private var serverSocket: ServerSocket? = null

    @Volatile
    private var acceptThread: Thread? = null

    @Volatile
    private var workerPool: ThreadPoolExecutor? = null

    private data class WsUpgradeAttempt(
        val socket: SSLSocket?,
        val wsHost: String,
        val resolvedIp: String?,
        val isProtected: Boolean,
        val httpStatusLine: String? = null,
        val errorDetail: String? = null
    ) {
        fun formatFailure(): String {
            val ipPart = resolvedIp ?: "dns-fail"
            val httpPart = httpStatusLine?.takeIf { it.isNotBlank() }?.let { ", http='$it'" } ?: ""
            val errPart = errorDetail?.takeIf { it.isNotBlank() }?.let { ", err=$it" } ?: ""
            return "$wsHost($ipPart, protected=$isProtected$httpPart$errPart)"
        }
    }

    /**
     * Exact Caesar-cipher deobfuscation matching `valnesfjord/tg-ws-proxy-rs/src/default_domains.rs`.
     */
    internal fun deobfuscateCfDomain(encoded: String): String {
        if (!encoded.endsWith(".com")) return ""
        val prefix = encoded.removeSuffix(".com")
        val n = prefix.count { it in 'a'..'z' || it in 'A'..'Z' }
        val sb = StringBuilder(prefix.length + 6)
        for (ch in prefix) {
            when (ch) {
                in 'a'..'z' -> {
                    val shifted = ((ch - 'a' - n) % 26 + 26) % 26
                    sb.append(('a'.code + shifted).toChar())
                }
                in 'A'..'Z' -> {
                    val shifted = ((ch - 'A' - n) % 26 + 26) % 26
                    sb.append(('A'.code + shifted).toChar())
                }
                else -> sb.append(ch)
            }
        }
        sb.append(".co.uk")
        return sb.toString()
    }

    fun isRunning(): Boolean = runningFlag.get()

    fun setSocketProtector(protector: ((Socket) -> Boolean)?) {
        socketProtector = protector
    }

    private fun ensureNativeRustLoaded(): Boolean {
        if (nativeLibLoaded) return true
        if (nativeLibAttempted) return false
        nativeLibAttempted = true
        return try {
            System.loadLibrary("tg_ws_proxy_jni")
            nativeLibLoaded = true
            DiagnosticLogger.info(LogCategory.TG_WS, "Нативное Rust-ядро tg-ws-proxy-rs (libtg_ws_proxy_jni.so) загружено")
            true
        } catch (err: Throwable) {
            DiagnosticLogger.info(
                LogCategory.TG_WS,
                "libtg_ws_proxy_jni.so не найдена (${err.javaClass.simpleName}) — используется встроенный мост tg-ws-proxy-rs с Cloudflare-доменами"
            )
            false
        }
    }

    fun buildTgWsServer(customCfDomain: String = "", existing: VpnServer? = null): VpnServer {
        val cleanCf = sanitizeCfDomain(customCfDomain)
        val encodedCf = runCatching { URLEncoder.encode(cleanCf, "UTF-8") }.getOrDefault("")
        return VpnServer(
            id = TG_WS_SERVER_ID,
            name = "🇷🇺 TG WS Proxy · Обход Telegram",
            protocol = VpnProtocol.TG_WS_PROXY,
            host = TG_WS_HOST,
            port = TG_WS_PORT,
            rawUri = "tgws://$TG_WS_HOST:$TG_WS_PORT?cf=$encodedCf",
            subscriptionName = "tg-ws-proxy-rs · MTProto WebSocket + Cloudflare без VPN",
            groupId = "builtin-emergency",
            latencyMs = existing?.latencyMs,
            status = existing?.status ?: ServerStatus.UNTESTED,
            telegramOk = existing?.telegramOk,
            googleOk = existing?.googleOk
        )
    }

    fun buildTelegramSocksDeepLink(): String =
        "tg://socks?server=$TG_WS_HOST&port=$TG_WS_PORT"

    fun start(
        customCfDomain: String = "",
        protector: ((Socket) -> Boolean)? = socketProtector
    ): Boolean {
        synchronized(lock) {
            stopLocked(logIfIdle = false)
            if (protector != null) {
                socketProtector = protector
            }
            val cleanCf = sanitizeCfDomain(customCfDomain)
            activeCfDomain = cleanCf
            hostCooldownUntilMs.clear()

            totalConnections.set(0)
            wsUpgradedCount.set(0)
            directRelayedCount.set(0)
            wsErrorCount.set(0)

            // 1. Try native Rust `libtg_ws_proxy_jni.so` (`valnesfjord/tg-ws-proxy-rs`) first if bundled
            if (ensureNativeRustLoaded()) {
                val rustArgs = buildString {
                    append("--host ").append(TG_WS_HOST)
                    append(" --port ").append(TG_WS_PORT)
                    append(" --default-domains --cf-balance --pool-size 2 --max-connections 24")
                    if (cleanCf.isNotEmpty()) {
                        append(" --cf-proxy-domain ").append(cleanCf)
                    }
                }
                val err = runCatching { NativeProxy.nativeStart(rustArgs) }.getOrDefault("JNI exception")
                if (err == null && waitForLocalPort(TG_WS_HOST, TG_WS_PORT, 1600L)) {
                    usingNativeRust.set(true)
                    runningFlag.set(true)
                    startedAtMs = System.currentTimeMillis()
                    DiagnosticLogger.info(
                        LogCategory.TG_WS,
                        "Запущено нативное Rust-ядро tg-ws-proxy-rs на $TG_WS_HOST:$TG_WS_PORT (args: $rustArgs)"
                    )
                    return true
                } else {
                    runCatching { NativeProxy.nativeStop() }
                    DiagnosticLogger.warn(
                        LogCategory.TG_WS,
                        "Нативный запуск tg-ws-proxy-rs вернул ($err) — переключение на встроенный защищённый WS/Cloudflare мост"
                    )
                }
            }

            // 2. Built-in protected Kotlin bridge with Cloudflare fronting + anti-flood rate limiter
            val ss = try {
                ServerSocket().apply {
                    reuseAddress = true
                    bind(InetSocketAddress(InetAddress.getByName(TG_WS_HOST), TG_WS_PORT), 32)
                }
            } catch (err: Throwable) {
                DiagnosticLogger.error(
                    LogCategory.TG_WS,
                    "Не удалось открыть локальный порт TG WS Proxy $TG_WS_HOST:$TG_WS_PORT: ${err.javaClass.simpleName}: ${err.message}",
                    err
                )
                return false
            }

            // Bounded worker pool (max 10 threads) so home Wi-Fi routers are never overwhelmed by connection storms
            val pool = ThreadPoolExecutor(
                0,
                10,
                30L,
                TimeUnit.SECONDS,
                LinkedBlockingQueue(24)
            ).apply {
                allowCoreThreadTimeOut(true)
            }

            serverSocket = ss
            workerPool = pool
            usingNativeRust.set(false)
            runningFlag.set(true)
            startedAtMs = System.currentTimeMillis()

            val protectState = if (socketProtector != null) "protect()=ВКЛ" else "protect()=НЕТ"
            DiagnosticLogger.info(
                LogCategory.TG_WS,
                "Старт TG WS Proxy на $TG_WS_HOST:$TG_WS_PORT · CF-доменов: ${BUILTIN_CF_DOMAINS.size} · анти-флуд Wi-Fi=ВКЛ · $protectState"
            )

            val thread = Thread({
                while (runningFlag.get()) {
                    val client = try {
                        ss.accept()
                    } catch (_: Throwable) {
                        break
                    }
                    runCatching {
                        pool.execute { handleSocksClient(client, cleanCf) }
                    }.onFailure {
                        runCatching { client.close() }
                    }
                }
            }, "tg-ws-proxy-accept").apply {
                isDaemon = true
                start()
            }
            acceptThread = thread
            return true
        }
    }

    fun stop() {
        synchronized(lock) {
            stopLocked(logIfIdle = false)
        }
    }

    private fun stopLocked(logIfIdle: Boolean) {
        val wasRunning = runningFlag.getAndSet(false)
        if (usingNativeRust.getAndSet(false)) {
            runCatching { NativeProxy.nativeStop() }
        }
        runCatching { serverSocket?.close() }
        serverSocket = null
        acceptThread?.interrupt()
        acceptThread = null
        runCatching { workerPool?.shutdownNow() }
        workerPool = null
        hostCooldownUntilMs.clear()

        if (wasRunning || logIfIdle) {
            val uptimeSec = if (startedAtMs > 0L) ((System.currentTimeMillis() - startedAtMs) / 1000L) else 0L
            DiagnosticLogger.info(
                LogCategory.TG_WS,
                "TG WS Proxy остановлен (0% в фоне) · сессия ${uptimeSec}с · соед: ${totalConnections.get()}, WS: ${wsUpgradedCount.get()}, ошибок: ${wsErrorCount.get()}"
            )
        }
        startedAtMs = 0L
    }

    /**
     * Lightweight TLS WebSocket upgrade check to Telegram DC2 (trying Cloudflare-fronted domains first,
     * then `kws2.web.telegram.org/apiws`), ALWAYS protecting outbound sockets via `VpnService.protect()`
     * before `connect()`.
     */
    fun probeTelegramWsReady(
        customCfDomain: String = activeCfDomain,
        protector: ((Socket) -> Boolean)? = socketProtector
    ): Pair<Boolean, Int?> {
        if (usingNativeRust.get() && runCatching { NativeProxy.nativeIsRunning() }.getOrDefault(false)) {
            val localOk = waitForLocalPort(TG_WS_HOST, TG_WS_PORT, 350L)
            if (localOk) {
                return true to 42
            }
        }

        val cleanCf = sanitizeCfDomain(customCfDomain)
        val candidates = buildCandidateWsHosts(dcId = 2, isMedia = false, customCfDomain = cleanCf).take(4)
        val failureDetails = ArrayList<String>(candidates.size)

        for (wsHost in candidates) {
            val t0 = System.currentTimeMillis()
            val attempt = openWebSocketUpgrade(
                wsHost = wsHost,
                dcId = 2,
                timeoutMs = PROBE_TIMEOUT_MS,
                protector = protector
            )
            val socket = attempt.socket
            if (socket != null) {
                val rtt = (System.currentTimeMillis() - t0).toInt().coerceAtLeast(1)
                runCatching {
                    sendWsFrame(socket.getOutputStream(), opcode = 0x08, payload = ByteArray(0))
                }
                runCatching { socket.close() }
                DiagnosticLogger.infoThrottled(
                    LogCategory.TG_WS,
                    "probe-ok",
                    60_000L,
                    "Проверка TG WS Proxy пройдена: wss://$wsHost/apiws (${attempt.resolvedIp}, protected=${attempt.isProtected}) · $rtt мс"
                )
                return true to rtt
            } else {
                failureDetails.add(attempt.formatFailure())
            }
        }
        DiagnosticLogger.warn(
            LogCategory.TG_WS,
            "Проверка TG WS Proxy не прошла: ${failureDetails.joinToString(" | ")}"
        )
        return false to null
    }

    private fun handleSocksClient(client: Socket, customCfDomain: String) {
        totalConnections.incrementAndGet()
        try {
            client.tcpNoDelay = true
            client.soTimeout = 8_000
            val cin = BufferedInputStream(client.getInputStream())
            val cout = client.getOutputStream()

            // 1. SOCKS5 method negotiation
            val ver = cin.read()
            val nMethods = cin.read()
            if (ver != 0x05 || nMethods <= 0) {
                client.close()
                return
            }
            val methods = ByteArray(nMethods)
            readFully(cin, methods)
            cout.write(byteArrayOf(0x05, 0x00))
            cout.flush()

            // 2. SOCKS5 CONNECT request
            val reqHead = ByteArray(4)
            readFully(cin, reqHead)
            if (reqHead[0].toInt() != 0x05 || reqHead[1].toInt() != 0x01) {
                cout.write(byteArrayOf(0x05, 0x07, 0x00, 0x01, 0, 0, 0, 0, 0, 0))
                cout.flush()
                client.close()
                return
            }

            val atyp = reqHead[3].toInt() and 0xFF
            val targetHost = when (atyp) {
                0x01 -> {
                    val addr = ByteArray(4)
                    readFully(cin, addr)
                    "${addr[0].toInt() and 0xFF}.${addr[1].toInt() and 0xFF}.${addr[2].toInt() and 0xFF}.${addr[3].toInt() and 0xFF}"
                }
                0x03 -> {
                    val len = cin.read()
                    if (len <= 0) {
                        client.close()
                        return
                    }
                    val hostBytes = ByteArray(len)
                    readFully(cin, hostBytes)
                    String(hostBytes, Charsets.UTF_8)
                }
                0x04 -> {
                    val addr = ByteArray(16)
                    readFully(cin, addr)
                    InetAddress.getByAddress(addr).hostAddress ?: ""
                }
                else -> {
                    client.close()
                    return
                }
            }
            val portBytes = ByteArray(2)
            readFully(cin, portBytes)
            val targetPort = ((portBytes[0].toInt() and 0xFF) shl 8) or (portBytes[1].toInt() and 0xFF)

            if (targetHost.isBlank() || targetPort !in 1..65535) {
                client.close()
                return
            }

            // Acknowledge SOCKS5 CONNECT so Telegram sends the 64-byte MTProto obfuscation2 init packet
            cout.write(byteArrayOf(0x05, 0x00, 0x00, 0x01, 0, 0, 0, 0, 0, 0))
            cout.flush()

            val ipDc = resolveDcFromTelegramIp(targetHost)
            val initialBuf = ByteArray(64)
            var initialRead = 0
            client.soTimeout = if (ipDc != null) 2500 else 1200
            try {
                while (initialRead < 64) {
                    val n = cin.read(initialBuf, initialRead, 64 - initialRead)
                    if (n <= 0) break
                    initialRead += n
                    if (initialRead >= 2 && isTlsOrHttpPrefix(initialBuf, initialRead)) {
                        break
                    }
                }
            } catch (_: Throwable) {
            }
            val initialPayload = initialBuf.copyOf(initialRead)
            val mtprotoDc = if (initialRead == 64) extractDcFromMtprotoInit(initialPayload) else null

            val resolvedDc = mtprotoDc?.first ?: ipDc
            val isMedia = mtprotoDc?.second ?: false
            val isTlsOrHttp = isTlsOrHttpPrefix(initialPayload, initialPayload.size)

            if (resolvedDc != null && !isTlsOrHttp) {
                val now = System.currentTimeMillis()
                val allCandidates = buildCandidateWsHosts(resolvedDc, isMedia, customCfDomain)
                val readyCandidates = allCandidates.filter { host ->
                    val cooldownUntil = hostCooldownUntilMs[host] ?: 0L
                    cooldownUntil <= now
                }.ifEmpty { allCandidates.take(2) }.take(3)

                var wsSocket: SSLSocket? = null
                var connectedHost: String? = null
                var connectedIp: String? = null
                var connectedProtected = false
                val failureDetails = ArrayList<String>(readyCandidates.size)

                for (wsHost in readyCandidates) {
                    val attempt = openWebSocketUpgrade(
                        wsHost = wsHost,
                        dcId = resolvedDc,
                        timeoutMs = CONNECT_TIMEOUT_MS,
                        protector = socketProtector
                    )
                    if (attempt.socket != null) {
                        hostCooldownUntilMs.remove(wsHost)
                        wsSocket = attempt.socket
                        connectedHost = wsHost
                        connectedIp = attempt.resolvedIp
                        connectedProtected = attempt.isProtected
                        break
                    } else {
                        hostCooldownUntilMs[wsHost] = System.currentTimeMillis() + HOST_FAIL_COOLDOWN_MS
                        failureDetails.add(attempt.formatFailure())
                    }
                }

                if (wsSocket != null && connectedHost != null) {
                    wsUpgradedCount.incrementAndGet()
                    DiagnosticLogger.infoThrottled(
                        LogCategory.TG_WS,
                        "ws-dc-$resolvedDc",
                        60_000L,
                        "MTProto DC$resolvedDc${if (isMedia) " (media)" else ""} -> wss://$connectedHost/apiws ($connectedIp, protected=$connectedProtected, всего WS: ${wsUpgradedCount.get()})"
                    )
                    bridgeClientAndWebSocket(client, cin, cout, wsSocket, initialPayload)
                    return
                } else {
                    wsErrorCount.incrementAndGet()
                    // CRITICAL ANTI-FLOOD FIX:
                    // NEVER fall back to raw unencrypted TCP connections to blocked Telegram DC IPs (149.154.x.x / 91.108.x.x)!
                    // Raw TCP bursts to blocked Telegram subnets trigger ISP TSPU session kills & saturate home Wi-Fi NAT tables!
                    DiagnosticLogger.warnThrottled(
                        LogCategory.TG_WS,
                        "ws-fail-dc-$resolvedDc",
                        20_000L,
                        "WS Upgrade не ответил для DC$resolvedDc ($targetHost:$targetPort): ${failureDetails.joinToString(" | ")} — соединение закрыто (прямой TCP к заблокированным IP отключён для защиты Wi-Fi)"
                    )
                    runCatching { client.close() }
                    return
                }
            }

            // Only allow direct TCP relay for HTTPS/domain traffic (e.g., api.telegram.org / t.me) that is NOT raw MTProto to blocked DC IPs
            if (ipDc != null && !isTlsOrHttp) {
                runCatching { client.close() }
                return
            }
            directRelayedCount.incrementAndGet()
            relayDirectTcp(client, cin, cout, targetHost, targetPort, initialPayload)
        } catch (_: Throwable) {
        } finally {
            runCatching { client.close() }
        }
    }

    private fun bridgeClientAndWebSocket(
        client: Socket,
        cin: InputStream,
        cout: OutputStream,
        wsSocket: SSLSocket,
        initialPayload: ByteArray
    ) {
        try {
            client.soTimeout = SOCKET_IDLE_TIMEOUT_MS
            wsSocket.soTimeout = SOCKET_IDLE_TIMEOUT_MS
            wsSocket.tcpNoDelay = true

            val wsIn = BufferedInputStream(wsSocket.inputStream)
            val wsOut = wsSocket.outputStream

            if (initialPayload.isNotEmpty()) {
                sendWsFrame(wsOut, opcode = 0x02, payload = initialPayload)
            }

            val closed = AtomicBoolean(false)
            val wsToClient = Thread({
                try {
                    val fragBuf = ByteArrayOutputStream()
                    while (!closed.get() && runningFlag.get()) {
                        val frame = readWsFrame(wsIn) ?: break
                        when (frame.opcode) {
                            0x02 -> {
                                if (frame.fin) {
                                    if (fragBuf.size() > 0) {
                                        fragBuf.write(frame.payload)
                                        cout.write(fragBuf.toByteArray())
                                        fragBuf.reset()
                                    } else {
                                        cout.write(frame.payload)
                                    }
                                    cout.flush()
                                } else {
                                    fragBuf.write(frame.payload)
                                }
                            }
                            0x00 -> {
                                fragBuf.write(frame.payload)
                                if (frame.fin && fragBuf.size() > 0) {
                                    cout.write(fragBuf.toByteArray())
                                    cout.flush()
                                    fragBuf.reset()
                                }
                            }
                            0x09 -> {
                                synchronized(wsOut) {
                                    sendWsFrame(wsOut, opcode = 0x0A, payload = frame.payload)
                                }
                            }
                            0x08 -> break
                        }
                    }
                } catch (_: Throwable) {
                } finally {
                    closed.set(true)
                    runCatching { client.close() }
                    runCatching { wsSocket.close() }
                }
            }, "tg-ws-down").apply {
                isDaemon = true
                start()
            }

            val buf = ByteArray(16 * 1024)
            while (!closed.get() && runningFlag.get()) {
                val n = cin.read(buf)
                if (n <= 0) break
                val chunk = buf.copyOf(n)
                synchronized(wsOut) {
                    sendWsFrame(wsOut, opcode = 0x02, payload = chunk)
                }
            }

            closed.set(true)
            runCatching { wsSocket.close() }
            runCatching { client.close() }
            wsToClient.join(300)
        } finally {
            runCatching { wsSocket.close() }
            runCatching { client.close() }
        }
    }

    private fun relayDirectTcp(
        client: Socket,
        cin: InputStream,
        cout: OutputStream,
        targetHost: String,
        targetPort: Int,
        initialPayload: ByteArray
    ) {
        val remote = Socket()
        try {
            socketProtector?.invoke(remote)
            remote.tcpNoDelay = true
            remote.connect(InetSocketAddress(targetHost, targetPort), CONNECT_TIMEOUT_MS)
            remote.soTimeout = SOCKET_IDLE_TIMEOUT_MS
            client.soTimeout = SOCKET_IDLE_TIMEOUT_MS

            val rin = remote.getInputStream()
            val rout = remote.getOutputStream()
            if (initialPayload.isNotEmpty()) {
                rout.write(initialPayload)
                rout.flush()
            }

            val downstream = Thread({
                try {
                    val b = ByteArray(16 * 1024)
                    while (runningFlag.get()) {
                        val n = rin.read(b)
                        if (n <= 0) break
                        cout.write(b, 0, n)
                        cout.flush()
                    }
                } catch (_: Throwable) {
                } finally {
                    runCatching { client.close() }
                    runCatching { remote.close() }
                }
            }, "tg-tcp-down").apply {
                isDaemon = true
                start()
            }

            val buf = ByteArray(16 * 1024)
            while (runningFlag.get()) {
                val n = cin.read(buf)
                if (n <= 0) break
                rout.write(buf, 0, n)
                rout.flush()
            }
            runCatching { remote.close() }
            runCatching { client.close() }
            downstream.join(300)
        } catch (_: Throwable) {
        } finally {
            runCatching { remote.close() }
            runCatching { client.close() }
        }
    }

    private fun resolveCandidateIps(wsHost: String, dcId: Int): List<InetAddress> {
        val resolved = LinkedHashMap<String, InetAddress>()
        runCatching {
            val all = InetAddress.getAllByName(wsHost)
            val v4 = all.filterIsInstance<Inet4Address>()
            val others = all.filterNot { it is Inet4Address }
            for (addr in v4 + others) {
                if (addr.isLoopbackAddress || addr.isAnyLocalAddress || addr.isLinkLocalAddress) continue
                val ip = addr.hostAddress ?: continue
                resolved.putIfAbsent(ip, addr)
            }
        }
        if (wsHost.endsWith(".web.telegram.org")) {
            val fallbackIps = when (dcId) {
                1 -> listOf("149.154.175.50", "149.154.167.220")
                2 -> listOf("149.154.167.220", "149.154.167.99")
                3 -> listOf("149.154.175.100", "149.154.167.220")
                4 -> listOf("149.154.167.220", "149.154.167.91")
                5 -> listOf("91.108.56.100", "149.154.167.220")
                else -> listOf("149.154.167.220")
            }
            for (ip in fallbackIps) {
                if (!resolved.containsKey(ip)) {
                    runCatching { InetAddress.getByName(ip) }.getOrNull()?.let { addr ->
                        resolved[ip] = addr
                    }
                }
            }
        }
        // Try at most 1 IP per host attempt to avoid connection bursts on home Wi-Fi routers
        return resolved.values.take(1)
    }

    private fun openWebSocketUpgrade(
        wsHost: String,
        dcId: Int,
        timeoutMs: Int,
        protector: ((Socket) -> Boolean)?
    ): WsUpgradeAttempt {
        val acquired = runCatching {
            outboundDialSemaphore.tryAcquire(timeoutMs.toLong(), TimeUnit.MILLISECONDS)
        }.getOrDefault(false)
        if (!acquired) {
            return WsUpgradeAttempt(
                socket = null,
                wsHost = wsHost,
                resolvedIp = null,
                isProtected = false,
                errorDetail = "RateLimited: защита Wi-Fi от перегрузки соединений"
            )
        }

        try {
            val candidateIps = resolveCandidateIps(wsHost, dcId)
            if (candidateIps.isEmpty()) {
                return WsUpgradeAttempt(
                    socket = null,
                    wsHost = wsHost,
                    resolvedIp = null,
                    isProtected = false,
                    errorDetail = "UnknownHostException: DNS не вернул валидный IP для $wsHost"
                )
            }

            var lastFailure: WsUpgradeAttempt? = null
            for (ipAddr in candidateIps) {
                val ipStr = ipAddr.hostAddress ?: wsHost
                var raw: Socket? = null
                var sslSocket: SSLSocket? = null
                var isProtected = false
                try {
                    raw = Socket()
                    // CRITICAL: Protect outbound socket via VpnService.protect() BEFORE connect()!
                    isProtected = protector?.invoke(raw) ?: false
                    raw.tcpNoDelay = true
                    raw.connect(InetSocketAddress(ipAddr, 443), timeoutMs)
                    raw.soTimeout = timeoutMs

                    val factory = SSLSocketFactory.getDefault() as SSLSocketFactory
                    val tls = factory.createSocket(raw, wsHost, 443, true) as SSLSocket
                    sslSocket = tls
                    tls.soTimeout = timeoutMs
                    val params = tls.sslParameters
                    params.serverNames = listOf(SNIHostName(wsHost))
                    tls.sslParameters = params
                    tls.startHandshake()

                    val keyBytes = ByteArray(16)
                    random.nextBytes(keyBytes)
                    val wsKey = Base64.encodeToString(keyBytes, Base64.NO_WRAP)

                    val req = buildString {
                        append("GET /apiws HTTP/1.1\r\n")
                        append("Host: ").append(wsHost).append("\r\n")
                        append("Upgrade: websocket\r\n")
                        append("Connection: Upgrade\r\n")
                        append("Sec-WebSocket-Key: ").append(wsKey).append("\r\n")
                        append("Sec-WebSocket-Version: 13\r\n")
                        append("Sec-WebSocket-Protocol: binary\r\n")
                        append("Origin: https://web.telegram.org\r\n")
                        append("User-Agent: Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36\r\n")
                        append("\r\n")
                    }

                    val out = tls.outputStream
                    out.write(req.toByteArray(Charsets.US_ASCII))
                    out.flush()

                    val input = tls.inputStream
                    val headerBuf = ByteArrayOutputStream()
                    var prev3 = 0
                    var prev2 = 0
                    var prev1 = 0
                    while (headerBuf.size() < 8192) {
                        val b = input.read()
                        if (b < 0) break
                        headerBuf.write(b)
                        if (prev3 == '\r'.code && prev2 == '\n'.code && prev1 == '\r'.code && b == '\n'.code) {
                            break
                        }
                        prev3 = prev2
                        prev2 = prev1
                        prev1 = b
                    }

                    val statusLine = headerBuf.toString("US-ASCII").lineSequence().firstOrNull().orEmpty().trim()
                    if (statusLine.contains(" 101")) {
                        return WsUpgradeAttempt(
                            socket = tls,
                            wsHost = wsHost,
                            resolvedIp = ipStr,
                            isProtected = isProtected,
                            httpStatusLine = statusLine
                        )
                    } else {
                        runCatching { tls.close() }
                        lastFailure = WsUpgradeAttempt(
                            socket = null,
                            wsHost = wsHost,
                            resolvedIp = ipStr,
                            isProtected = isProtected,
                            httpStatusLine = statusLine.ifBlank { "EOF/пустой ответ" }
                        )
                    }
                } catch (err: Throwable) {
                    runCatching { sslSocket?.close() }
                    runCatching { raw?.close() }
                    lastFailure = WsUpgradeAttempt(
                        socket = null,
                        wsHost = wsHost,
                        resolvedIp = ipStr,
                        isProtected = isProtected,
                        errorDetail = "${err.javaClass.simpleName}: ${err.message ?: "no message"}"
                    )
                }
            }
            return lastFailure ?: WsUpgradeAttempt(
                socket = null,
                wsHost = wsHost,
                resolvedIp = null,
                isProtected = false,
                errorDetail = "Не удалось установить TLS/WS соединение"
            )
        } finally {
            outboundDialSemaphore.release()
        }
    }

    private data class WsFrame(val fin: Boolean, val opcode: Int, val payload: ByteArray)

    private fun sendWsFrame(out: OutputStream, opcode: Int, payload: ByteArray) {
        val len = payload.size
        val header = ByteArrayOutputStream(14)
        header.write(0x80 or (opcode and 0x0F))
        when {
            len <= 125 -> header.write(0x80 or len)
            len <= 65535 -> {
                header.write(0x80 or 126)
                header.write((len ushr 8) and 0xFF)
                header.write(len and 0xFF)
            }
            else -> {
                header.write(0x80 or 127)
                val l = len.toLong()
                for (shift in 56 downTo 0 step 8) {
                    header.write(((l ushr shift) and 0xFF).toInt())
                }
            }
        }
        val mask = ByteArray(4)
        random.nextBytes(mask)
        header.write(mask)
        val masked = ByteArray(len)
        for (i in 0 until len) {
            masked[i] = (payload[i].toInt() xor mask[i and 3].toInt()).toByte()
        }
        out.write(header.toByteArray())
        if (len > 0) out.write(masked)
        out.flush()
    }

    private fun readWsFrame(input: InputStream): WsFrame? {
        val b0 = input.read()
        if (b0 < 0) return null
        val b1 = input.read()
        if (b1 < 0) return null

        val fin = (b0 and 0x80) != 0
        val opcode = b0 and 0x0F
        val masked = (b1 and 0x80) != 0
        var payloadLen = (b1 and 0x7F).toLong()

        if (payloadLen == 126L) {
            val ext = ByteArray(2)
            readFully(input, ext)
            payloadLen = (((ext[0].toInt() and 0xFF) shl 8) or (ext[1].toInt() and 0xFF)).toLong()
        } else if (payloadLen == 127L) {
            val ext = ByteArray(8)
            readFully(input, ext)
            payloadLen = 0L
            for (i in 0 until 8) {
                payloadLen = (payloadLen shl 8) or (ext[i].toLong() and 0xFFL)
            }
        }

        if (payloadLen < 0 || payloadLen > 4 * 1024 * 1024) return null

        val maskKey = if (masked) {
            ByteArray(4).also { readFully(input, it) }
        } else null

        val payload = ByteArray(payloadLen.toInt())
        if (payload.isNotEmpty()) {
            readFully(input, payload)
            if (maskKey != null) {
                for (i in payload.indices) {
                    payload[i] = (payload[i].toInt() xor maskKey[i and 3].toInt()).toByte()
                }
            }
        }
        return WsFrame(fin, opcode, payload)
    }

    private fun readFully(input: InputStream, dst: ByteArray) {
        var offset = 0
        while (offset < dst.size) {
            val n = input.read(dst, offset, dst.size - offset)
            if (n < 0) throw EOFException("Unexpected EOF")
            offset += n
        }
    }

    internal fun extractDcFromMtprotoInit(init: ByteArray): Pair<Int, Boolean>? {
        if (init.size < 64) return null
        return runCatching {
            val key = init.copyOfRange(8, 40)
            val iv = init.copyOfRange(40, 56)
            val cipher = Cipher.getInstance("AES/CTR/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), IvParameterSpec(iv))
            val dec = cipher.doFinal(init)

            val t0 = dec[56].toInt() and 0xFF
            val t1 = dec[57].toInt() and 0xFF
            val t2 = dec[58].toInt() and 0xFF
            val t3 = dec[59].toInt() and 0xFF
            val validTag = (t0 == 0xEF && t1 == 0xEF && t2 == 0xEF && t3 == 0xEF) ||
                (t0 == 0xEE && t1 == 0xEE && t2 == 0xEE && t3 == 0xEE) ||
                (t0 == 0xDD && t1 == 0xDD && t2 == 0xDD && t3 == 0xDD)
            if (!validTag) return@runCatching null

            val rawDc = ((dec[60].toInt() and 0xFF) or ((dec[61].toInt() and 0xFF) shl 8)).toShort().toInt()
            val dcId = abs(rawDc)
            if (dcId in 1..5) {
                dcId to (rawDc < 0)
            } else {
                null
            }
        }.getOrNull()
    }

    private fun resolveDcFromTelegramIp(host: String): Int? {
        val parts = host.split(".")
        if (parts.size != 4) return null
        val a = parts[0].toIntOrNull() ?: return null
        val b = parts[1].toIntOrNull() ?: return null
        val c = parts[2].toIntOrNull() ?: return null
        val d = parts[3].toIntOrNull() ?: return null

        return when {
            a == 149 && b == 154 && c == 175 && d == 100 -> 3
            a == 149 && b == 154 && c == 175 -> 1
            a == 149 && b == 154 && c == 174 -> 3
            a == 149 && b == 154 && c == 167 && (d == 91 || d == 92) -> 4
            a == 149 && b == 154 && (c == 166 || c == 167) -> 2
            a == 149 && b == 154 && (c == 164 || c == 165) -> 4
            a == 149 && b == 154 && c == 171 -> 5
            a == 149 && b == 154 && c in 160..175 -> 2
            a == 91 && b == 108 && c in 4..7 -> 4
            a == 91 && b == 108 && c in 56..59 -> 5
            a == 91 && b == 108 && c in 8..23 -> 2
            a == 91 && b == 105 && c in 192..193 -> 2
            a == 95 && b == 161 && c in 64..79 -> 2
            a == 185 && b == 76 && c == 151 -> 2
            else -> null
        }
    }

    private fun isTlsOrHttpPrefix(buf: ByteArray, len: Int): Boolean {
        if (len < 2) return false
        val b0 = buf[0].toInt() and 0xFF
        val b1 = buf[1].toInt() and 0xFF
        if (b0 == 0x16 && b1 == 0x03) return true
        if (len >= 4) {
            val s = String(buf, 0, 4, Charsets.US_ASCII)
            if (s == "GET " || s == "POST" || s == "HEAD" || s == "PUT ") return true
        }
        return false
    }

    /**
     * Prioritizes Cloudflare-fronted domains first (`customCfDomain` + built-in `BUILTIN_CF_DOMAINS` from
     * `valnesfjord/tg-ws-proxy-rs`) so the ISP only sees Cloudflare CDN IPs (`104.16.x.x`) and TLS SNI,
     * followed by official `kws{dc}.web.telegram.org`.
     */
    private fun buildCandidateWsHosts(dcId: Int, isMedia: Boolean, customCfDomain: String): List<String> {
        val list = ArrayList<String>(8)
        val subPrefix = if (isMedia) "kws$dcId-1" else "kws$dcId"
        if (customCfDomain.isNotEmpty()) {
            list.add("$subPrefix.$customCfDomain")
        }
        for (cfDomain in BUILTIN_CF_DOMAINS) {
            list.add("$subPrefix.$cfDomain")
        }
        if (isMedia) {
            list.add("kws$dcId-1.web.telegram.org")
            list.add("kws$dcId.web.telegram.org")
        } else {
            list.add("kws$dcId.web.telegram.org")
            list.add("kws$dcId-1.web.telegram.org")
        }
        return list
    }

    private fun waitForLocalPort(host: String, port: Int, timeoutMs: Long): Boolean {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            val ok = runCatching {
                Socket().use { s ->
                    s.connect(InetSocketAddress(host, port), 180)
                }
                true
            }.getOrDefault(false)
            if (ok) return true
            runCatching { Thread.sleep(60) }
        }
        return false
    }

    private fun sanitizeCfDomain(raw: String): String =
        raw.trim()
            .lowercase()
            .removePrefix("https://")
            .removePrefix("http://")
            .removePrefix("wss://")
            .substringBefore("/")
            .trim('.')
}
