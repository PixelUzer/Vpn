package io.github.valnesfjord.tgwsproxyrs

import ru.ruflow.v2raytun.core.DiagnosticLogger
import ru.ruflow.v2raytun.model.LogCategory

/**
 * Exact JNI boundary for `valnesfjord/tg-ws-proxy-rs` (`crates/android-jni/src/android.rs` -> `libtg_ws_proxy_jni.so`).
 * Kept in the exact `io.github.valnesfjord.tgwsproxyrs.NativeProxy` package so `JNI_OnLoad` and
 * `Java_io_github_valnesfjord_tgwsproxyrs_NativeProxy_native*` bind without `ClassNotFoundException`.
 */
object NativeProxy {

    @JvmStatic
    external fun nativeStart(args: String): String?

    @JvmStatic
    external fun nativeStop()

    @JvmStatic
    external fun nativeIsRunning(): Boolean

    @JvmStatic
    fun onNativeLog(line: String) {
        val trimmed = line.trim()
        if (trimmed.isNotEmpty()) {
            DiagnosticLogger.infoThrottled(LogCategory.TG_WS, "rust-log", 15_000L, "[tg-ws-proxy-rs] $trimmed")
        }
    }

    @JvmStatic
    fun onNativeListening(link: String) {
        DiagnosticLogger.info(LogCategory.TG_WS, "[tg-ws-proxy-rs] Активен локальный прокси: $link")
    }

    @JvmStatic
    fun onNativeError(message: String) {
        DiagnosticLogger.warn(LogCategory.TG_WS, "[tg-ws-proxy-rs] Ошибка: $message")
    }

    @JvmStatic
    fun onNativeStopped() {
        DiagnosticLogger.info(LogCategory.TG_WS, "[tg-ws-proxy-rs] Нативный поток остановлен")
    }
}
