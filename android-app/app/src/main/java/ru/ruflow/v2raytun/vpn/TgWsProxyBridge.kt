package ru.ruflow.v2raytun.vpn

import android.util.Base64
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
import java.util.concurrent.LinkedBlockingQueue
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
 * Embedded low-power Telegram MTProto-over-WebSocket bridge inspired by
 * `github.com/valnesfjord/tg-ws-proxy-rs`.
 *
 * - Runs a local SOCKS5 listener on `127.0.0.1:10901` ONLY while selected or activated by Watchdog.
 * - Zero background CPU/battery load when inactive (0 threads, 0 sockets, 0 wake locks).
 * - Protects every outbound socket via `VpnService.protect(socket)` BEFORE `connect()` so requests
 *   to `kws*.web.telegram.org` (149.154.167.x) NEVER loop back into TUN -> Xray -> 127.0.0.1:10901.
 * - Resolves IPv4 first with fallback official Telegram WebSocket DC IPs if ISP DNS is poisoned.
 * - Extracts the exact Telegram DC ID from the 64-byte MTProto obfuscation2 handshake (AES-256-CTR)
 *   or destination Telegram DC IP subnet, and tunnels traffic over TLS WebSocket (`wss://kws{dc}.web.telegram.org/apiws`
 *   on port 443 with SNI + `/apiws` + RFC 6455 Upgrade headers).
 */
object TgWsProxyBridge {

    const val TG_WS_SERVER_ID = "builtin-tg-ws-proxy"
    const val TG_WS_HOST = "127.0.0.1"
    const val TG_WS_PORT = 10901

    private const val CONNECT_TIMEOUT_MS = 4500
    private const val PROBE_TIMEOUT_MS = 3500
    private const val SOCKET_IDLE_TIMEOUT_MS = 120_000

    private val lock = Any()
    private val runningFlag = AtomicBoolean(false)
    private val random = SecureRandom()

    private val totalConnections = AtomicLong(0)
    private val wsUpgradedCount = AtomicLong(0)
    private val directRelayedCount = AtomicLong(0)
    private val wsErrorCount = AtomicLong(0)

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

    fun isRunning(): Boolean = runningFlag.get()

    fun setSocketProtector(protector: ((Socket) -> Boolean)?) {
        socketProtector = protector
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
            subscriptionName = "tg-ws-proxy-rs · MTProto WebSocket без VPN-сервера",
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

            totalConnections.set(0)
            wsUpgradedCount.set(0)
            directRelayedCount.set(0)
            wsErrorCount.set(0)

            val ss = try {
                ServerSocket().apply {
                    reuseAddress = true
                    bind(InetSocketAddress(InetAddress.getByName(TG_WS_HOST), TG_WS_PORT), 64)
                }
            } catch (err: Throwable) {
                DiagnosticLogger.error(
                    LogCategory.TG_WS,
                    "Не удалось открыть локальный порт TG WS Proxy $TG_WS_HOST:$TG_WS_PORT: ${err.javaClass.simpleName}: ${err.message}",
                    err
                )
                return false
            }

            val pool = ThreadPoolExecutor(
                0,
                32,
                45L,
                TimeUnit.SECONDS,
                LinkedBlockingQueue(64)
            ).apply {
                allowCoreThreadTimeOut(true)
            }

            serverSocket = ss
            workerPool = pool
            runningFlag.set(true)
            startedAtMs = System.currentTimeMillis()

            val modeLabel = if (cleanCf.isNotEmpty()) {
                "Cloudflare fronting (kws*.$cleanCf) + web.telegram.org"
            } else {
                "wss://kws{1..5}.web.telegram.org/apiws"
            }
            val protectState = if (socketProtector != null) "protect()=ВКЛ" else "protect()=НЕТ"
            DiagnosticLogger.info(
                LogCategory.TG_WS,
                "Старт TG WS Proxy (tg-ws-proxy-rs bridge) на $TG_WS_HOST:$TG_WS_PORT · $modeLabel · $protectState"
            )

            val thread = Thread({
                while (runningFlag.get()) {
                    val client = try {
                        ss.accept()
                    } catch (_: Throwable) {
                        if (runningFlag.get()) {
                            DiagnosticLogger.warnThrottled(
                                LogCategory.TG_WS,
                                "accept-err",
                                30_000L,
                                "TG WS Proxy accept loop прерван"
                            )
                        }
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
        runCatching { serverSocket?.close() }
        serverSocket = null
        acceptThread?.interrupt()
        acceptThread = null
        runCatching { workerPool?.shutdownNow() }
        workerPool = null

        if (wasRunning || logIfIdle) {
            val uptimeSec = if (startedAtMs > 0L) ((System.currentTimeMillis() - startedAtMs) / 1000L) else 0L
            DiagnosticLogger.info(
                LogCategory.TG_WS,
                "TG WS Proxy остановлен (0% в фоне) · сессия ${uptimeSec}с · соед: ${totalConnections.get()}, WS: ${wsUpgradedCount.get()}, direct: ${directRelayedCount.get()}, ошибок: ${wsErrorCount.get()}"
            )
        }
        startedAtMs = 0L
    }

    /**
     * Real lightweight TLS WebSocket upgrade check to Telegram DC2 (`kws2.web.telegram.org/apiws`
     * or custom Cloudflare domain), ALWAYS protecting outbound sockets via `VpnService.protect()`
     * before `connect()` so probes never loop back through the VPN TUN.
     */
    fun probeTelegramWsReady(
        customCfDomain: String = activeCfDomain,
        protector: ((Socket) -> Boolean)? = socketProtector
    ): Pair<Boolean, Int?> {
        val cleanCf = sanitizeCfDomain(customCfDomain)
        val candidates = buildCandidateWsHosts(dcId = 2, isMedia = false, customCfDomain = cleanCf)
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
            client.soTimeout = 10_000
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
            // Reply: VER=5, METHOD=0x00 (no auth)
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

            // Acknowledge SOCKS5 CONNECT immediately so client sends MTProto 64-byte init packet
            cout.write(byteArrayOf(0x05, 0x00, 0x00, 0x01, 0, 0, 0, 0, 0, 0))
            cout.flush()

            // 3. Peek initial client bytes to detect MTProto obfuscation2 DC ID (matching tg-ws-proxy-rs)
            val ipDc = resolveDcFromTelegramIp(targetHost)
            val initialBuf = ByteArray(64)
            var initialRead = 0
            client.soTimeout = if (ipDc != null) 2500 else 1200
            try {
                while (initialRead < 64) {
                    val n = cin.read(initialBuf, initialRead, 64 - initialRead)
                    if (n <= 0) break
                    initialRead += n
                    // If first bytes are clearly TLS ClientHello (0x16 0x03) or HTTP ("GET "/"POST"), stop waiting
                    if (initialRead >= 2 && isTlsOrHttpPrefix(initialBuf, initialRead)) {
                        break
                    }
                }
            } catch (_: Throwable) {
                // Partial initial payload is fine — proceed with whatever we read
            }
            val initialPayload = initialBuf.copyOf(initialRead)
            val mtprotoDc = if (initialRead == 64) extractDcFromMtprotoInit(initialPayload) else null

            val resolvedDc = mtprotoDc?.first ?: ipDc
            val isMedia = mtprotoDc?.second ?: false

            // Only tunnel MTProto / Telegram DC traffic over WebSocket; relay HTTPS/non-DC directly
            val useWebSocket = resolvedDc != null && !isTlsOrHttpPrefix(initialPayload, initialPayload.size)

            if (useWebSocket && resolvedDc != null) {
                val candidates = buildCandidateWsHosts(resolvedDc, isMedia, customCfDomain)
                var wsSocket: SSLSocket? = null
                var connectedHost: String? = null
                var connectedIp: String? = null
                var connectedProtected = false
                val failureDetails = ArrayList<String>(candidates.size)

                for (wsHost in candidates) {
                    val attempt = openWebSocketUpgrade(
                        wsHost = wsHost,
                        dcId = resolvedDc,
                        timeoutMs = CONNECT_TIMEOUT_MS,
                        protector = socketProtector
                    )
                    if (attempt.socket != null) {
                        wsSocket = attempt.socket
                        connectedHost = wsHost
                        connectedIp = attempt.resolvedIp
                        connectedProtected = attempt.isProtected
                        break
                    } else {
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
                    DiagnosticLogger.warnThrottled(
                        LogCategory.TG_WS,
                        "ws-fail-dc-$resolvedDc",
                        20_000L,
                        "WS Upgrade не удался для DC$resolvedDc ($targetHost:$targetPort): ${failureDetails.joinToString(" | ")} — пробую прямой TCP fallback"
                    )
                }
            }

            // Direct TCP relay fallback (handles api.telegram.org HTTPS probes & non-MTProto traffic)
            directRelayedCount.incrementAndGet()
            relayDirectTcp(client, cin, cout, targetHost, targetPort, initialPayload)
        } catch (_: Throwable) {
            // Normal client disconnect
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

            // Send initial buffered 64-byte MTProto obfuscation2 packet as first binary WS frame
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
                            0x02 -> { // Binary frame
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
                            0x00 -> { // Continuation frame
                                fragBuf.write(frame.payload)
                                if (frame.fin && fragBuf.size() > 0) {
                                    cout.write(fragBuf.toByteArray())
                                    cout.flush()
                                    fragBuf.reset()
                                }
                            }
                            0x09 -> { // Ping -> Pong
                                synchronized(wsOut) {
                                    sendWsFrame(wsOut, opcode = 0x0A, payload = frame.payload)
                                }
                            }
                            0x08 -> break // Close frame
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
            // CRITICAL: Always protect outbound fallback socket BEFORE connect() to prevent TUN routing loop!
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

    /**
     * Resolves IPv4 candidates first (skipping loopback/bogon DNS poisoning) and appends known
     * official Telegram WebSocket DC IPv4 fallbacks for `*.web.telegram.org` if DNS fails.
     */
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
        return resolved.values.take(2)
    }

    private fun openWebSocketUpgrade(
        wsHost: String,
        dcId: Int,
        timeoutMs: Int,
        protector: ((Socket) -> Boolean)?
    ): WsUpgradeAttempt {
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
                // Without this, traffic to 149.154.167.x loops back into TUN -> Xray -> 127.0.0.1:10901!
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
    }

    private data class WsFrame(val fin: Boolean, val opcode: Int, val payload: ByteArray)

    private fun sendWsFrame(out: OutputStream, opcode: Int, payload: ByteArray) {
        val len = payload.size
        val header = ByteArrayOutputStream(14)
        header.write(0x80 or (opcode and 0x0F)) // FIN=1
        when {
            len <= 125 -> header.write(0x80 or len) // MASK=1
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

    /**
     * Decrypts Telegram's 64-byte MTProto obfuscation2 init packet via AES-256-CTR to extract
     * the exact target DC ID (1..5) and media flag — matching `valnesfjord/tg-ws-proxy-rs`.
     */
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
        // TLS ClientHello (0x16 0x03)
        if (b0 == 0x16 && b1 == 0x03) return true
        // HTTP methods ("GET ", "POST", "HEAD", "PUT ")
        if (len >= 4) {
            val s = String(buf, 0, 4, Charsets.US_ASCII)
            if (s == "GET " || s == "POST" || s == "HEAD" || s == "PUT ") return true
        }
        return false
    }

    private fun buildCandidateWsHosts(dcId: Int, isMedia: Boolean, customCfDomain: String): List<String> {
        val list = ArrayList<String>(4)
        if (customCfDomain.isNotEmpty()) {
            if (isMedia) {
                list.add("kws$dcId-1.$customCfDomain")
                list.add("kws$dcId.$customCfDomain")
            } else {
                list.add("kws$dcId.$customCfDomain")
                list.add("kws$dcId-1.$customCfDomain")
            }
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

    private fun sanitizeCfDomain(raw: String): String =
        raw.trim()
            .lowercase()
            .removePrefix("https://")
            .removePrefix("http://")
            .removePrefix("wss://")
            .substringBefore("/")
            .trim('.')
}
