package ru.ruflow.v2raytun.core

import android.content.Context
import android.os.Build
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import org.json.JSONObject
import ru.ruflow.v2raytun.BuildConfig
import ru.ruflow.v2raytun.model.CoreSelfCheck
import ru.ruflow.v2raytun.model.DiagnosticLogRecord
import ru.ruflow.v2raytun.model.LogCategory
import ru.ruflow.v2raytun.model.LogSeverity
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.UUID

/**
 * Battery-friendly persistent structured diagnostic & crash logger for Экстремистов.net (Android 16).
 *
 * Battery optimizations:
 * - INFO/DEBUG/WARN records are buffered in memory and flushed in a single batched disk write
 *   every ~3 seconds (zero wakeups when idle — flush coroutine only runs when new lines are queued).
 * - ERROR and CRASH records flush immediately so crash diagnostics are never lost.
 * - Includes rate-limited logging helper (`infoThrottled`) for high-throughput ByeDPI / TG WS Proxy
 *   components so background traffic never causes CPU or flash storage churn.
 */
object DiagnosticLogger {

    private const val TAG = "RuFlowDiag"
    private const val MAX_MEMORY_RECORDS = 300
    private const val MAX_FILE_BYTES = 512 * 1024L
    private const val FLUSH_DELAY_MS = 15_000L

    private val timestampFormatter: DateTimeFormatter =
        DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss.SSS", Locale.US)

    private val lock = Any()
    private val ioScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val pendingDiskLines = ArrayList<String>(32)
    private val throttleTimestamps = HashMap<String, Long>()

    private var flushJob: Job? = null
    private var logFile: File? = null
    private var crashMarkerFile: File? = null
    private var initialized = false

    private val _records = MutableStateFlow<List<DiagnosticLogRecord>>(emptyList())
    val records: StateFlow<List<DiagnosticLogRecord>> = _records.asStateFlow()

    private val _lastCrashTime = MutableStateFlow<String?>(null)
    val lastCrashTime: StateFlow<String?> = _lastCrashTime.asStateFlow()

    fun init(context: Context) {
        if (initialized) return
        synchronized(lock) {
            if (initialized) return
            val dir = File(context.filesDir, "logs").apply { mkdirs() }
            logFile = File(dir, "ruflow-diagnostics.log")
            crashMarkerFile = File(dir, "last-crash.txt")

            loadExistingLogsFromDisk()
            if (crashMarkerFile?.exists() == true) {
                val savedCrash = runCatching { crashMarkerFile?.readText()?.trim() }.getOrNull()
                if (!savedCrash.isNullOrEmpty()) {
                    _lastCrashTime.value = savedCrash.lineSequence().firstOrNull()
                }
            }

            installUncaughtExceptionHandler()
            initialized = true

            info(
                LogCategory.SYSTEM,
                "Запуск Экстремистов.net ${BuildConfig.VERSION_NAME} · Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT}) · ABI: ${Build.SUPPORTED_ABIS.joinToString(",")}"
            )
        }
    }

    private fun installUncaughtExceptionHandler() {
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
            runCatching {
                val ts = formatTimestamp()
                val trace = stackTraceToString(throwable)
                val msg = "Неперехваченный сбой в потоке '${thread.name}': ${throwable.javaClass.simpleName}: ${throwable.message}"
                writeRecord(LogSeverity.CRASH, LogCategory.SYSTEM, msg, trace, ts, flushImmediately = true)
                crashMarkerFile?.writeText("$ts\n$msg\n$trace")
            }
            previous?.uncaughtException(thread, throwable)
        }
    }

    fun info(category: LogCategory, message: String) {
        Log.i(TAG, "[${category.name}] $message")
        writeRecord(LogSeverity.INFO, category, message, null, flushImmediately = false)
    }

    /**
     * Battery-friendly rate-limited INFO logger for ByeDPI / TG WS Proxy runtime events.
     * Drops repeated logs with the same key within `minIntervalMs` so active sockets never spam disk/UI.
     */
    fun infoThrottled(category: LogCategory, key: String, minIntervalMs: Long, message: String) {
        val now = System.currentTimeMillis()
        val allowed = synchronized(throttleTimestamps) {
            val prev = throttleTimestamps[key] ?: 0L
            if (now - prev >= minIntervalMs) {
                throttleTimestamps[key] = now
                if (throttleTimestamps.size > 64) {
                    throttleTimestamps.entries.removeAll { now - it.value > 300_000L }
                }
                true
            } else {
                false
            }
        }
        if (allowed) {
            info(category, message)
        }
    }

    fun warn(category: LogCategory, message: String, throwable: Throwable? = null) {
        Log.w(TAG, "[${category.name}] $message", throwable)
        writeRecord(LogSeverity.WARN, category, message, throwable?.let(::stackTraceToString), flushImmediately = false)
    }

    fun warnThrottled(
        category: LogCategory,
        key: String,
        minIntervalMs: Long,
        message: String,
        throwable: Throwable? = null
    ) {
        val now = System.currentTimeMillis()
        val allowed = synchronized(throttleTimestamps) {
            val prev = throttleTimestamps[key] ?: 0L
            if (now - prev >= minIntervalMs) {
                throttleTimestamps[key] = now
                true
            } else {
                false
            }
        }
        if (allowed) {
            warn(category, message, throwable)
        }
    }

    fun error(category: LogCategory, message: String, throwable: Throwable? = null) {
        Log.e(TAG, "[${category.name}] $message", throwable)
        writeRecord(LogSeverity.ERROR, category, message, throwable?.let(::stackTraceToString), flushImmediately = true)
    }

    fun clearLogs() {
        synchronized(lock) {
            flushJob?.cancel()
            flushJob = null
            pendingDiskLines.clear()
            _records.value = emptyList()
            _lastCrashTime.value = null
            runCatching { logFile?.writeText("") }
            runCatching { crashMarkerFile?.delete() }
        }
        info(LogCategory.SYSTEM, "Журнал диагностики очищен пользователем.")
    }

    fun flushPendingNow() {
        val batch = synchronized(lock) {
            if (pendingDiskLines.isEmpty()) return
            val copy = pendingDiskLines.joinToString("\n") + "\n"
            pendingDiskLines.clear()
            copy
        }
        writeBatchToDisk(batch)
    }

    fun getLogFile(): File? {
        flushPendingNow()
        return logFile
    }

    fun buildShareableReport(context: Context, selfCheck: CoreSelfCheck, activeConfigPreview: String?): String {
        flushPendingNow()
        val sb = StringBuilder()
        sb.appendLine("=== Экстремистов.net Diagnostic Report ===")
        sb.appendLine("Generated: ${formatTimestamp()}")
        sb.appendLine("App Version: ${BuildConfig.VERSION_NAME} (code ${BuildConfig.VERSION_CODE})")
        sb.appendLine("Device: ${Build.MANUFACTURER} ${Build.MODEL} (${Build.DEVICE})")
        sb.appendLine("Android: ${selfCheck.androidVersion} (API ${selfCheck.apiLevel})")
        sb.appendLine("Supported ABIs: ${selfCheck.supportedAbis}")
        sb.appendLine("libv2ray.aar present: ${selfCheck.libv2rayPresent} (${selfCheck.libv2rayVersion})")
        sb.appendLine("geoip.dat ready: ${selfCheck.geoipReady} | geosite.dat ready: ${selfCheck.geositeReady}")
        if (selfCheck.lastCrashTimestamp != null) {
            sb.appendLine("Last Crash Recorded: ${selfCheck.lastCrashTimestamp}")
        }
        sb.appendLine()

        val errors = _records.value.filter {
            it.severity == LogSeverity.CRASH || it.severity == LogSeverity.ERROR || it.severity == LogSeverity.WARN
        }
        sb.appendLine("--- Errors & Warnings (${errors.size}) ---")
        if (errors.isEmpty()) {
            sb.appendLine("(Нет зафиксированных ошибок)")
        } else {
            errors.take(40).forEach { rec ->
                sb.appendLine("[${rec.timestamp}] [${rec.severity.tag}] [${rec.category.name}] ${rec.message}")
                if (!rec.stackTrace.isNullOrBlank()) {
                    sb.appendLine(rec.stackTrace.trim())
                }
            }
        }

        sb.appendLine()
        sb.appendLine("--- Recent Timeline (last 60 events) ---")
        _records.value.take(60).forEach { rec ->
            sb.appendLine("[${rec.timestamp}] [${rec.severity.tag}] [${rec.category.name}] ${rec.message}")
        }

        if (!activeConfigPreview.isNullOrBlank()) {
            sb.appendLine()
            sb.appendLine("--- Sanitized Active Xray Routing Snapshot ---")
            sb.appendLine(redactSensitiveContent(activeConfigPreview).take(2000))
        }

        return redactSensitiveContent(sb.toString())
    }

    private fun redactSensitiveContent(raw: String): String {
        return raw
            .replace(
                Regex("\"(id|password|auth|publicKey|shortId|pinnedPeerCertSha256|token|secret)\"\\s*:\\s*\"[^\"]+\""),
                "\"$1\": \"***REDACTED***\""
            )
            .replace(
                Regex("\\b(vless|vmess|trojan|ss|hysteria2|hy2)://[^\\s\"']+"),
                "$1://***REDACTED***"
            )
            .replace(
                Regex("(?i)(Authorization\\s*:\\s*Bearer\\s+|(password|token|secret|api_key)\\s*=\\s*)[^\\s&\"']+"),
                "$1***REDACTED***"
            )
    }

    private fun writeRecord(
        severity: LogSeverity,
        category: LogCategory,
        message: String,
        stackTrace: String?,
        ts: String = formatTimestamp(),
        flushImmediately: Boolean
    ) {
        val record = DiagnosticLogRecord(
            id = UUID.randomUUID().toString(),
            timestamp = ts,
            severity = severity,
            category = category,
            message = message,
            stackTrace = stackTrace
        )

        val serialized = runCatching {
            JSONObject().apply {
                put("ts", record.timestamp)
                put("sev", record.severity.name)
                put("cat", record.category.name)
                put("msg", record.message)
                if (!record.stackTrace.isNullOrBlank()) {
                    put("stack", record.stackTrace.take(4000))
                }
            }.toString()
        }.getOrNull()

        var immediateBatch: String? = null
        synchronized(lock) {
            _records.value = (listOf(record) + _records.value).take(MAX_MEMORY_RECORDS)
            if (severity == LogSeverity.CRASH) {
                _lastCrashTime.value = ts
            }
            if (serialized != null) {
                pendingDiskLines.add(serialized)
                if (flushImmediately || pendingDiskLines.size >= 25) {
                    immediateBatch = pendingDiskLines.joinToString("\n") + "\n"
                    pendingDiskLines.clear()
                    flushJob?.cancel()
                    flushJob = null
                } else if (flushJob == null || flushJob?.isActive != true) {
                    flushJob = ioScope.launch {
                        delay(FLUSH_DELAY_MS)
                        flushPendingNow()
                    }
                }
            }
        }

        if (immediateBatch != null) {
            if (severity == LogSeverity.CRASH) {
                // Synchronous write for uncaught crash before process exits
                writeBatchToDisk(immediateBatch!!)
            } else {
                val toWrite = immediateBatch!!
                ioScope.launch { writeBatchToDisk(toWrite) }
            }
        }
    }

    private fun writeBatchToDisk(batchText: String) {
        val file = logFile ?: return
        synchronized(lock) {
            runCatching {
                if (file.exists() && file.length() > MAX_FILE_BYTES) {
                    val tail = file.readLines().takeLast(120).joinToString("\n") + "\n"
                    file.writeText(tail)
                }
                file.appendText(batchText)
            }
        }
    }

    private fun loadExistingLogsFromDisk() {
        val file = logFile ?: return
        if (!file.exists()) return
        runCatching {
            val loaded = file.readLines()
                .takeLast(MAX_MEMORY_RECORDS)
                .mapNotNull { line ->
                    runCatching {
                        val obj = JSONObject(line)
                        DiagnosticLogRecord(
                            id = UUID.randomUUID().toString(),
                            timestamp = obj.optString("ts", ""),
                            severity = runCatching {
                                LogSeverity.valueOf(obj.optString("sev", "INFO"))
                            }.getOrDefault(LogSeverity.INFO),
                            category = runCatching {
                                LogCategory.valueOf(obj.optString("cat", "SYSTEM"))
                            }.getOrDefault(LogCategory.SYSTEM),
                            message = obj.optString("msg", ""),
                            stackTrace = obj.optString("stack", "").ifBlank { null }
                        )
                    }.getOrNull()
                }
                .reversed()
            _records.value = loaded
        }
    }

    private fun stackTraceToString(t: Throwable): String {
        val sw = StringWriter()
        t.printStackTrace(PrintWriter(sw))
        return sw.toString()
    }

    private fun formatTimestamp(): String =
        timestampFormatter.format(Instant.now().atZone(ZoneId.systemDefault()))
}
