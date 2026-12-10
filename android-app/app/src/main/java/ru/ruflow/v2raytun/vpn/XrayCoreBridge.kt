package ru.ruflow.v2raytun.vpn

import android.content.Context
import android.os.Build
import ru.ruflow.v2raytun.core.DiagnosticLogger
import ru.ruflow.v2raytun.model.CoreSelfCheck
import ru.ruflow.v2raytun.model.LogCategory
import java.io.File
import java.lang.reflect.Proxy

/**
 * Native v2rayNG-compatible Xray-core bridge powered by `2dust/AndroidLibXrayLite` (`libv2ray.aar`).
 */
object XrayCoreBridge {

    @Volatile
    private var activeController: Any? = null
    @Volatile
    private var coreEnvInitialized = false
    private var lastConfigJson: String? = null

    fun getLastConfigJson(): String? = lastConfigJson

    fun ensureGeoAssets(context: Context): Pair<Boolean, Boolean> {
        val assetDir = File(context.filesDir, "xray-assets").apply { mkdirs() }
        val geoipOk = copyAssetIfMissing(context, "geoip.dat", File(assetDir, "geoip.dat"))
        val geositeOk = copyAssetIfMissing(context, "geosite.dat", File(assetDir, "geosite.dat"))
        return geoipOk to geositeOk
    }

    private fun copyAssetIfMissing(context: Context, assetName: String, target: File): Boolean {
        if (target.exists() && target.length() > 1024) return true
        return runCatching {
            context.assets.open(assetName).use { input ->
                target.outputStream().use { output -> input.copyTo(output) }
            }
            DiagnosticLogger.info(
                LogCategory.CORE,
                "Распакован $assetName (${target.length() / 1024} КБ) в ${target.absolutePath}"
            )
            true
        }.getOrElse { err ->
            DiagnosticLogger.warn(
                LogCategory.CORE,
                "Файл $assetName отсутствует в APK assets (${err.javaClass.simpleName}: ${err.message})."
            )
            false
        }
    }

    fun ensureCoreEnv(context: Context): Boolean {
        if (coreEnvInitialized) return true
        ensureGeoAssets(context)
        val assetDir = File(context.filesDir, "xray-assets").absolutePath
        return runCatching {
            val libClass = Class.forName("libv2ray.Libv2ray")
            val initMethod = libClass.methods.firstOrNull {
                it.name == "initCoreEnv" && it.parameterCount == 2
            }
            if (initMethod != null) {
                initMethod.invoke(null, assetDir, "")
                coreEnvInitialized = true
                DiagnosticLogger.info(LogCategory.CORE, "Libv2ray.initCoreEnv OK (assets=$assetDir)")
            }
            true
        }.getOrDefault(false)
    }

    fun runSelfCheck(context: Context): CoreSelfCheck {
        val (geoipReady, geositeReady) = ensureGeoAssets(context)
        val libClass = runCatching { Class.forName("libv2ray.Libv2ray") }.getOrNull()
        val versionStr = if (libClass != null) {
            runCatching {
                val method = libClass.methods.firstOrNull {
                    it.name == "checkVersionX" && it.parameterCount == 0
                }
                (method?.invoke(null) as? String)?.ifBlank { "libv2ray.aar загружен" }
                    ?: "libv2ray.aar загружен"
            }.getOrDefault("libv2ray.aar загружен")
        } else {
            "Не найден (нет libv2ray.aar в app/libs/)"
        }

        return CoreSelfCheck(
            androidVersion = Build.VERSION.RELEASE ?: "16",
            apiLevel = Build.VERSION.SDK_INT,
            supportedAbis = Build.SUPPORTED_ABIS.joinToString(", "),
            libv2rayPresent = libClass != null,
            libv2rayVersion = versionStr,
            geoipReady = geoipReady,
            geositeReady = geositeReady,
            lastCrashTimestamp = DiagnosticLogger.lastCrashTime.value
        )
    }

    /**
     * Real end-to-end proxy delay test via `Libv2ray.measureOutboundDelay(configJson, url)`.
     * Sends an actual HTTP 204 request THROUGH the server config — returns positive ms ONLY when
     * internet is available and the VPN server genuinely proxies traffic!
     */
    fun measureOutboundDelay(
        context: Context,
        testConfigJson: String,
        testUrl: String = "https://www.google.com/generate_204"
    ): Pair<Int?, String?> {
        ensureCoreEnv(context)
        return runCatching {
            val libClass = Class.forName("libv2ray.Libv2ray")
            val method = libClass.methods.firstOrNull {
                it.name == "measureOutboundDelay" && it.parameterCount == 2
            } ?: return null to "Метод Libv2ray.measureOutboundDelay не найден"

            val res = method.invoke(null, testConfigJson, testUrl)
            val delayMs = when (res) {
                is Long -> res.toInt()
                is Int -> res
                else -> -1
            }
            if (delayMs > 0) delayMs to null else null to "Нет ответа через прокси ($delayMs)"
        }.getOrElse { err ->
            val cause = err.cause ?: err
            null to "${cause.javaClass.simpleName}: ${cause.message}"
        }
    }

    fun saveAndStartCore(context: Context, configJson: String, tunFd: Int): Boolean {
        lastConfigJson = configJson
        val configFile = File(context.filesDir, "xray-config.json")
        runCatching { configFile.writeText(configJson) }
            .onFailure { err ->
                DiagnosticLogger.error(LogCategory.CORE, "Не удалось записать xray-config.json", err)
            }

        ensureCoreEnv(context)

        return runCatching {
            val libClass = Class.forName("libv2ray.Libv2ray")
            val callbackInterface = Class.forName("libv2ray.CoreCallbackHandler")

            stopCore()

            val callbackProxy = Proxy.newProxyInstance(
                callbackInterface.classLoader,
                arrayOf(callbackInterface)
            ) { _, method, args ->
                when (method.name) {
                    "startup" -> {
                        DiagnosticLogger.info(LogCategory.CORE, "Xray CoreCallbackHandler.startup()")
                        zeroReturnFor(method.returnType)
                    }
                    "shutdown" -> {
                        DiagnosticLogger.warn(LogCategory.CORE, "Xray CoreCallbackHandler.shutdown()")
                        zeroReturnFor(method.returnType)
                    }
                    "onEmitStatus" -> {
                        val code = args?.getOrNull(0)
                        val msg = args?.getOrNull(1)?.toString().orEmpty()
                        if (msg.isNotBlank()) {
                            DiagnosticLogger.info(LogCategory.CORE, "Xray status($code): $msg")
                        }
                        zeroReturnFor(method.returnType)
                    }
                    else -> zeroReturnFor(method.returnType)
                }
            }

            val newControllerMethod = libClass.methods.firstOrNull {
                it.name == "newCoreController" && it.parameterCount == 1
            } ?: error("Метод Libv2ray.newCoreController(CoreCallbackHandler) не найден")

            val controller = newControllerMethod.invoke(null, callbackProxy)
                ?: error("Libv2ray.newCoreController вернул null")
            activeController = controller

            val startLoop2 = controller.javaClass.methods.firstOrNull {
                it.name == "startLoop" && it.parameterCount == 2
            }
            val startLoop1 = controller.javaClass.methods.firstOrNull {
                it.name == "startLoop" && it.parameterCount == 1
            }

            when {
                startLoop2 != null -> {
                    val secondParam = startLoop2.parameterTypes[1]
                    val fdArg: Any = if (secondParam == Long::class.javaPrimitiveType || secondParam == Long::class.javaObjectType) {
                        tunFd.toLong()
                    } else {
                        tunFd
                    }
                    startLoop2.invoke(controller, configJson, fdArg)
                    DiagnosticLogger.info(
                        LogCategory.CORE,
                        "Xray core запущен через startLoop(config + tun-in, tunFd=$tunFd) [${secondParam.simpleName}]"
                    )
                }
                startLoop1 != null -> {
                    startLoop1.invoke(controller, configJson)
                    DiagnosticLogger.info(
                        LogCategory.CORE,
                        "Xray core запущен через startLoop(config) [SOCKS5 127.0.0.1:10808]"
                    )
                }
                else -> {
                    val available = controller.javaClass.methods.joinToString(", ") {
                        "${it.name}(${it.parameterTypes.joinToString(",") { p -> p.simpleName }})"
                    }
                    error("Не найден метод startLoop у CoreController. Доступные методы: $available")
                }
            }
            true
        }.getOrElse { err ->
            val rootCause = err.cause ?: err
            DiagnosticLogger.error(
                LogCategory.CORE,
                "Ошибка запуска Xray core (libv2ray.aar): ${rootCause.javaClass.simpleName}: ${rootCause.message}",
                rootCause
            )
            false
        }
    }

    fun measureRealDelay(testUrl: String = "https://www.google.com/generate_204"): Long? {
        val controller = activeController ?: return null
        return runCatching {
            val method = controller.javaClass.methods.firstOrNull {
                it.name == "measureDelay" && it.parameterCount == 1
            } ?: return null
            val res = method.invoke(controller, testUrl)
            when (res) {
                is Long -> if (res > 0) res else null
                is Int -> if (res > 0) res.toLong() else null
                else -> null
            }
        }.onFailure { err ->
            val cause = err.cause ?: err
            DiagnosticLogger.warn(
                LogCategory.CORE,
                "measureDelay($testUrl) вернул ошибку: ${cause.javaClass.simpleName}: ${cause.message}"
            )
        }.getOrNull()
    }

    fun stopCore() {
        val controller = activeController ?: return
        activeController = null
        runCatching {
            val stopMethod = controller.javaClass.methods.firstOrNull {
                it.name == "stopLoop" && it.parameterCount == 0
            }
            stopMethod?.invoke(controller)
            DiagnosticLogger.info(LogCategory.CORE, "Xray core остановлен (stopLoop)")
        }.onFailure { err ->
            val cause = err.cause ?: err
            DiagnosticLogger.error(
                LogCategory.CORE,
                "Ошибка остановки Xray core: ${cause.javaClass.simpleName}: ${cause.message}",
                cause
            )
        }
    }

    private fun zeroReturnFor(returnType: Class<*>): Any? = when (returnType) {
        Long::class.javaPrimitiveType, Long::class.javaObjectType -> 0L
        Int::class.javaPrimitiveType, Int::class.javaObjectType -> 0
        Boolean::class.javaPrimitiveType, Boolean::class.javaObjectType -> false
        else -> null
    }
}
