package ru.ruflow.v2raytun.vpn

import ru.ruflow.v2raytun.core.DiagnosticLogger
import ru.ruflow.v2raytun.model.LogCategory
import ru.ruflow.v2raytun.model.ServerStatus
import ru.ruflow.v2raytun.model.VpnProtocol
import ru.ruflow.v2raytun.model.VpnServer
import java.net.InetSocketAddress
import java.net.Socket
import java.net.URLEncoder
import java.util.concurrent.atomic.AtomicBoolean

/**
 * On-demand lifecycle manager for the embedded native ByeDPI (`hufrea/byedpi` / `romanvht/ByeByeDPI`)
 * local SOCKS5 DPI-bypass engine (`libbyedpi.so`).
 *
 * Supports BOTH native JNI contracts:
 * 1. Modern `romanvht/ByeByeDPI` (`jniStartProxy(args: Array<String>)` + `jniStopProxy()`).
 * 2. Legacy `dovecoteescapee/ByeDPIAndroid` (`jniCreateSocketWithCommandLine(args)` + `jniStartProxy(fd)`).
 *
 * CRITICAL: Zero background overhead — `libbyedpi.so` is NOT even loaded until ByeDPI is explicitly
 * selected by the user OR activated by Watchdog failover when NO working VPN servers exist.
 */
object ByeDpiCoreBridge {

    const val BYEDPI_SERVER_ID = "builtin-byedpi-emergency"
    const val BYEDPI_HOST = "127.0.0.1"
    const val BYEDPI_PORT = 10899

    // Proven multi-stage ciadpi chain specifically engineered to unthrottle YouTube video player
    // (`*.googlevideo.com` GGC cache servers) across Russian TSPU DPI boxes:
    const val DEFAULT_ARGS =
        "-s1 -q1 -Y -Ar -s5 -o1+s -At -f-1 -r1+s -As -s1 -o1+s -An"

    val PRESETS: List<Pair<String, String>> = listOf(
        "YouTube Плеер (GGC РФ)" to "-s1 -q1 -Y -Ar -s5 -o1+s -At -f-1 -r1+s -As -s1 -o1+s -An",
        "YouTube Disorder+OOB" to "--oob 1 --disorder 1 --tlsrec 1+s --mod-http=h,d --auto=torst --fake -1 --ttl 8 --tlsrec 1+s",
        "YouTube Авто (РФ)" to "--disorder 1 --tlsrec 1+s --mod-http=h,d --auto=torst --oob 1 --tlsrec 1+s --auto=torst --fake -1 --ttl 8 --tlsrec 1+s",
        "YouTube TLSRec+Split" to "--split 1 --tlsrec 1+s --mod-http=h,d --auto=torst --disorder 1 --tlsrec 1+s",
        "МТС / Билайн (Плеер)" to "-s1 -o1 -r1+s -Ar -f-1 -t8 -r1+s -At -d1 -r1+s -An",
        "МегаФон / T2 (Fake 8)" to "--fake -1 --ttl 8 --tlsrec 1+s --auto=torst --disorder 1 --tlsrec 1+s",
        "Ростелеком (Fake 6)" to "--fake -1 --ttl 6 --split 1 --tlsrec 1+s --auto=torst --oob 1 --tlsrec 1+s",
        "Агрессивный (4-этап)" to "--disorder 1 --tlsrec 1+s --auto=torst --fake -1 --ttl 8 --tlsrec 1+s --auto=torst --oob 1 --tlsrec 1+s --auto=torst --split 1 --disorder 3+s --tlsrec 1+s"
    )

    private enum class NativeBinding {
        ROMANVHT_DIRECT,
        ROMANVHT_FD,
        DOVECOTE_FD
    }

    private val lock = Any()
    private val runningFlag = AtomicBoolean(false)

    @Volatile
    private var nativeLibraryLoaded = false

    @Volatile
    private var nativeLoadAttempted = false

    @Volatile
    private var activeFd: Int = -1

    @Volatile
    private var activeBinding: NativeBinding? = null

    @Volatile
    private var romanProxy: io.github.romanvht.byedpi.core.ByeDpiProxy? = null

    @Volatile
    private var dovecoteProxy: io.github.dovecoteescapee.byedpi.core.ByeDpiProxy? = null

    @Volatile
    private var workerThread: Thread? = null

    @Volatile
    private var startedAtMs: Long = 0L

    fun isRunning(): Boolean = runningFlag.get()

    fun buildByeDpiServer(cmdArgs: String, existing: VpnServer? = null): VpnServer {
        val cleanArgs = cmdArgs.trim().ifBlank { DEFAULT_ARGS }
        val encodedArgs = runCatching { URLEncoder.encode(cleanArgs, "UTF-8") }.getOrDefault("")
        return VpnServer(
            id = BYEDPI_SERVER_ID,
            name = "🇷🇺 ByeDPI · Экстренный обход DPI",
            protocol = VpnProtocol.BYEDPI,
            host = BYEDPI_HOST,
            port = BYEDPI_PORT,
            rawUri = "byedpi://$BYEDPI_HOST:$BYEDPI_PORT?args=$encodedArgs",
            subscriptionName = "ByeDPI / ByeByeDPI · Локальный обход без VPN-сервера",
            groupId = "builtin-emergency",
            latencyMs = existing?.latencyMs,
            status = existing?.status ?: ServerStatus.UNTESTED,
            telegramOk = existing?.telegramOk,
            googleOk = existing?.googleOk
        )
    }

    private fun ensureNativeLibraryLoaded(): Boolean {
        if (nativeLibraryLoaded) return true
        if (nativeLoadAttempted) return false
        nativeLoadAttempted = true
        return try {
            System.loadLibrary("byedpi")
            nativeLibraryLoaded = true
            DiagnosticLogger.info(LogCategory.BYEDPI, "Нативное ядро ByeDPI (libbyedpi.so) успешно загружено")
            true
        } catch (err: Throwable) {
            DiagnosticLogger.warn(
                LogCategory.BYEDPI,
                "libbyedpi.so недоступна (${err.javaClass.simpleName}: ${err.message}) — будет использован встроенный Xray TLS-fragment + TCP-desync fallback"
            )
            false
        }
    }

    /**
     * Starts native ByeDPI local SOCKS5 proxy on 127.0.0.1:10899.
     * Returns true if native `libbyedpi.so` is listening on 127.0.0.1:10899,
     * or false if native ByeDPI could not start (caller falls back to aggressive Xray TLS fragment).
     */
    fun start(cmdArgs: String): Boolean {
        synchronized(lock) {
            stopLocked()
            val t0 = System.currentTimeMillis()
            if (!ensureNativeLibraryLoaded()) {
                return false
            }

            val argv = buildArgv(cmdArgs)
            DiagnosticLogger.info(
                LogCategory.BYEDPI,
                "Запуск локального ByeDPI (ciadpi) на $BYEDPI_HOST:$BYEDPI_PORT · args=${argv.drop(1).joinToString(" ")}"
            )

            // 1. Try modern romanvht/ByeByeDPI direct `jniStartProxy(args: Array<String>)` contract first!
            if (tryStartModernRomanvht(argv, t0)) {
                return true
            }

            // 2. Fallback to two-step fd contract (`jniCreateSocketWithCommandLine` + `jniStartProxy(fd)`)
            val (fd, binding) = createSocketWithFallback(argv)
            if (fd < 0 || binding == null) {
                DiagnosticLogger.warn(
                    LogCategory.BYEDPI,
                    "Не удалось инициализировать сокет ByeDPI — переключение на встроенный Xray TLS-fragment fallback"
                )
                return false
            }

            activeFd = fd
            activeBinding = binding
            startedAtMs = System.currentTimeMillis()
            runningFlag.set(true)

            val thread = Thread({
                try {
                    val code = when (binding) {
                        NativeBinding.ROMANVHT_FD -> romanProxy?.jniStartProxy(fd) ?: -1
                        NativeBinding.DOVECOTE_FD -> dovecoteProxy?.jniStartProxy(fd) ?: -1
                        else -> -1
                    }
                    DiagnosticLogger.info(LogCategory.BYEDPI, "Цикл ByeDPI завершён (code=$code)")
                } catch (err: Throwable) {
                    DiagnosticLogger.warn(LogCategory.BYEDPI, "Исключение в потоке ByeDPI: ${err.message}", err)
                } finally {
                    runningFlag.set(false)
                }
            }, "byedpi-core-loop").apply {
                isDaemon = true
                start()
            }
            workerThread = thread

            val ready = waitForPortReady(BYEDPI_HOST, BYEDPI_PORT, timeoutMs = 1800L)
            if (!ready) {
                DiagnosticLogger.warn(
                    LogCategory.BYEDPI,
                    "ByeDPI (fd) не открыл SOCKS5 порт $BYEDPI_HOST:$BYEDPI_PORT за 1.8 сек — остановка"
                )
                stopLocked()
                return false
            }

            val startupMs = (System.currentTimeMillis() - t0).coerceAtLeast(1L)
            DiagnosticLogger.info(
                LogCategory.BYEDPI,
                "Локальный ByeDPI SOCKS5 активен на $BYEDPI_HOST:$BYEDPI_PORT (binding=$binding, старт ${startupMs} мс)"
            )
            return true
        }
    }

    private fun tryStartModernRomanvht(argv: Array<String>, t0: Long): Boolean {
        val proxy = try {
            romanProxy ?: io.github.romanvht.byedpi.core.ByeDpiProxy().also { romanProxy = it }
        } catch (_: Throwable) {
            return false
        }

        val symbolUnsupported = AtomicBoolean(false)
        activeFd = -1
        activeBinding = NativeBinding.ROMANVHT_DIRECT
        startedAtMs = System.currentTimeMillis()
        runningFlag.set(true)

        val thread = Thread({
            try {
                val code = proxy.jniStartProxy(argv)
                DiagnosticLogger.info(LogCategory.BYEDPI, "Цикл ByeByeDPI (direct) завершён (code=$code)")
            } catch (_: UnsatisfiedLinkError) {
                symbolUnsupported.set(true)
            } catch (err: Throwable) {
                DiagnosticLogger.warn(LogCategory.BYEDPI, "Исключение в потоке ByeByeDPI: ${err.message}", err)
            } finally {
                runningFlag.set(false)
            }
        }, "byedpi-direct-loop").apply {
            isDaemon = true
            start()
        }
        workerThread = thread

        val ready = waitForPortReady(BYEDPI_HOST, BYEDPI_PORT, timeoutMs = 1600L)
        if (ready && !symbolUnsupported.get()) {
            val startupMs = (System.currentTimeMillis() - t0).coerceAtLeast(1L)
            DiagnosticLogger.info(
                LogCategory.BYEDPI,
                "Локальный ByeByeDPI SOCKS5 активен на $BYEDPI_HOST:$BYEDPI_PORT (binding=ROMANVHT_DIRECT, старт ${startupMs} мс)"
            )
            return true
        }

        stopLocked()
        return false
    }

    fun stop() {
        synchronized(lock) {
            stopLocked()
        }
    }

    private fun stopLocked() {
        val binding = activeBinding
        val fd = activeFd
        if (binding != null) {
            runCatching {
                when (binding) {
                    NativeBinding.ROMANVHT_DIRECT -> romanProxy?.jniStopProxy()
                    NativeBinding.ROMANVHT_FD -> if (fd >= 0) romanProxy?.jniStopProxy(fd)
                    NativeBinding.DOVECOTE_FD -> if (fd >= 0) dovecoteProxy?.jniStopProxy(fd)
                }
            }.onFailure {
                runCatching {
                    when (binding) {
                        NativeBinding.ROMANVHT_FD -> if (fd >= 0) romanProxy?.jniForceClose(fd)
                        NativeBinding.DOVECOTE_FD -> if (fd >= 0) dovecoteProxy?.jniForceClose(fd)
                        else -> Unit
                    }
                }
            }
            val uptimeSec = if (startedAtMs > 0L) ((System.currentTimeMillis() - startedAtMs) / 1000L) else 0L
            DiagnosticLogger.info(LogCategory.BYEDPI, "Локальный ByeDPI остановлен (0% в фоне · сессия ${uptimeSec}с)")
        }
        activeFd = -1
        activeBinding = null
        startedAtMs = 0L
        runningFlag.set(false)
        workerThread?.interrupt()
        workerThread = null
    }

    private fun createSocketWithFallback(argv: Array<String>): Pair<Int, NativeBinding?> {
        try {
            val proxy = romanProxy ?: io.github.romanvht.byedpi.core.ByeDpiProxy().also { romanProxy = it }
            val fd = proxy.jniCreateSocketWithCommandLine(argv)
            if (fd >= 0) return fd to NativeBinding.ROMANVHT_FD
        } catch (_: UnsatisfiedLinkError) {
            // Try dovecote namespace below
        } catch (err: Throwable) {
            DiagnosticLogger.warn(LogCategory.BYEDPI, "romanvht fd ByeDpiProxy ошибка: ${err.message}", err)
        }

        try {
            val proxy = dovecoteProxy ?: io.github.dovecoteescapee.byedpi.core.ByeDpiProxy().also { dovecoteProxy = it }
            val fd = proxy.jniCreateSocketWithCommandLine(argv)
            if (fd >= 0) return fd to NativeBinding.DOVECOTE_FD
        } catch (_: UnsatisfiedLinkError) {
        } catch (err: Throwable) {
            DiagnosticLogger.warn(LogCategory.BYEDPI, "dovecote ByeDpiProxy ошибка: ${err.message}", err)
        }

        return -1 to null
    }

    private fun buildArgv(rawArgs: String): Array<String> {
        val tokens = tokenizeCmdLine(rawArgs.ifBlank { DEFAULT_ARGS })
        val filtered = ArrayList<String>(tokens.size + 5)
        filtered.add("ciadpi")
        filtered.add("-i")
        filtered.add(BYEDPI_HOST)
        filtered.add("-p")
        filtered.add(BYEDPI_PORT.toString())

        var skipNext = false
        for (token in tokens) {
            if (skipNext) {
                skipNext = false
                continue
            }
            when {
                token == "ciadpi" || token == "byedpi" -> continue
                token == "-i" || token == "--ip" || token == "-p" || token == "--port" -> {
                    skipNext = true
                }
                token.startsWith("--ip=") || token.startsWith("--port=") -> {
                    // Stripped so local loopback binding is always 127.0.0.1:10899
                }
                else -> filtered.add(token)
            }
        }
        return filtered.toTypedArray()
    }

    private fun tokenizeCmdLine(input: String): List<String> {
        val result = ArrayList<String>()
        val current = StringBuilder()
        var quote: Char? = null
        for (ch in input.trim()) {
            when {
                quote != null -> {
                    if (ch == quote) quote = null else current.append(ch)
                }
                ch == '"' || ch == '\'' -> quote = ch
                ch.isWhitespace() -> {
                    if (current.isNotEmpty()) {
                        result.add(current.toString())
                        current.setLength(0)
                    }
                }
                else -> current.append(ch)
            }
        }
        if (current.isNotEmpty()) result.add(current.toString())
        return result
    }

    private fun waitForPortReady(host: String, port: Int, timeoutMs: Long): Boolean {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            if (!runningFlag.get()) return false
            val connected = runCatching {
                Socket().use { s ->
                    s.connect(InetSocketAddress(host, port), 180)
                }
                true
            }.getOrDefault(false)
            if (connected) return true
            runCatching { Thread.sleep(60) }
        }
        return false
    }
}
