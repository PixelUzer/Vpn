package ru.ruflow.v2raytun.core

import android.content.Context
import android.os.Build
import android.util.Log
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONObject
import ru.ruflow.v2raytun.BuildConfig
import ru.ruflow.v2raytun.model.CoreSelfCheck
import ru.ruflow.v2raytun.model.DiagnosticLogRecord
import ru.ruflow.v2raytun.model.LogCategory
import ru.ruflow.v2raytun.model.LogSeverity
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

/**
 * Persistent structured diagnostic & crash logger for экстремистов.net (Android 16).
 * Captures uncaught exceptions, Xray core errors, VpnService failures, subscription parser issues,
 * and Watchdog events to a rolling file in filesDir/logs/ruflow-diagnostics.log so any issue
 * during testing can be copied or shared as a complete diagnostic bundle.
 */
object DiagnosticLogger {

    private const val TAG = "RuFlowDiag"
    private const val MAX_MEMORY_RECORDS = 300
    private const val MAX_FILE_BYTES = 512 * 1024L

    private val lock = Any()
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
                "Запуск экстремистов.net ${BuildConfig.VERSION_NAME} · Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT}) · ABI: ${Build.SUPPORTED_ABIS.joinToString(",")}"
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
                writeRecord(LogSeverity.CRASH, LogCategory.SYSTEM, msg, trace, ts)
                crashMarkerFile?.writeText("$ts\n$msg\n$trace")
            }
            previous?.uncaughtException(thread, throwable)
        }
    }

    fun info(category: LogCategory, message: String) {
        Log.i(TAG, "[${category.name}] $message")
        writeRecord(LogSeverity.INFO, category, message, null)
    }

    fun warn(category: LogCategory, message: String, throwable: Throwable? = null) {
        Log.w(TAG, "[${category.name}] $message", throwable)
        writeRecord(LogSeverity.WARN, category, message, throwable?.let(::stackTraceToString))
    }

    fun error(category: LogCategory, message: String, throwable: Throwable? = null) {
        Log.e(TAG, "[${category.name}] $message", throwable)
        writeRecord(LogSeverity.ERROR, category, message, throwable?.let(::stackTraceToString))
    }

    fun clearLogs() {
        synchronized(lock) {
            _records.value = emptyList()
            _lastCrashTime.value = null
            runCatching { logFile?.writeText("") }
            runCatching { crashMarkerFile?.delete() }
        }
        info(LogCategory.SYSTEM, "Журнал диагностики очищен пользователем.")
    }

    fun getLogFile(): File? = logFile

    fun buildShareableReport(context: Context, selfCheck: CoreSelfCheck, activeConfigPreview: String?): String {
        val sb = StringBuilder()
        sb.appendLine("=== экстремистов.net Diagnostic Report ===")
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
            val sanitized = activeConfigPreview
                .replace(Regex("\"(id|password)\"\\s*:\\s*\"[^\"]+\""), "\"$1\": \"***REDACTED***\"")
            sb.appendLine(sanitized.take(2000))
        }

        return sb.toString()
    }

    private fun writeRecord(
        severity: LogSeverity,
        category: LogCategory,
        message: String,
        stackTrace: String?,
        ts: String = formatTimestamp()
    ) {
        val record = DiagnosticLogRecord(
            id = UUID.randomUUID().toString(),
            timestamp = ts,
            severity = severity,
            category = category,
            message = message,
            stackTrace = stackTrace
        )

        synchronized(lock) {
            _records.value = (listOf(record) + _records.value).take(MAX_MEMORY_RECORDS)
            if (severity == LogSeverity.CRASH) {
                _lastCrashTime.value = ts
            }
            appendToDisk(record)
        }
    }

    private fun appendToDisk(record: DiagnosticLogRecord) {
        val file = logFile ?: return
        runCatching {
            if (file.exists() && file.length() > MAX_FILE_BYTES) {
                val tail = file.readLines().takeLast(120).joinToString("\n") + "\n"
                file.writeText(tail)
            }
            val line = JSONObject().apply {
                put("ts", record.timestamp)
                put("sev", record.severity.name)
                put("cat", record.category.name)
                put("msg", record.message)
                if (!record.stackTrace.isNullOrBlank()) {
                    put("stack", record.stackTrace.take(4000))
                }
            }.toString()
            file.appendText(line + "\n")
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
        SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.US).format(Date())
}
