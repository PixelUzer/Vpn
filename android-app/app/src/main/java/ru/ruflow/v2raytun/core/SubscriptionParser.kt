package ru.ruflow.v2raytun.core

import android.content.Context
import android.util.Base64
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import ru.ruflow.v2raytun.model.EmergencyFallbackPriority
import ru.ruflow.v2raytun.model.LogCategory
import ru.ruflow.v2raytun.model.ServerStatus
import ru.ruflow.v2raytun.model.VpnProtocol
import ru.ruflow.v2raytun.model.VpnServer
import ru.ruflow.v2raytun.model.WatchdogSettings
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLDecoder
import java.util.UUID

object SubscriptionParser {

    private const val PREFS_NAME = "ruflow_servers_prefs"
    private const val KEY_SERVERS_JSON = "servers_json_v1"
    private const val KEY_ACTIVE_SERVER_ID = "active_server_id_v1"
    private const val KEY_WATCHDOG_JSON = "watchdog_settings_v1"

    suspend fun fetchSubscriptionUrl(rawUrl: String): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val trimmed = rawUrl.trim()
            require(trimmed.startsWith("http://") || trimmed.startsWith("https://")) {
                "Укажите ссылку, начинающуюся с http:// или https://"
            }
            DiagnosticLogger.info(LogCategory.IMPORT, "Загрузка подписки по URL: ${trimmed.take(64)}...")
            val conn = (URL(trimmed).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 8000
                readTimeout = 10000
                setRequestProperty("User-Agent", "v2rayNG/1.9.30 RuFlow-Android16")
            }
            try {
                val code = conn.responseCode
                require(code in 200..299) { "Сервер подписки вернул HTTP $code" }
                val body = conn.inputStream.bufferedReader().use { it.readText() }
                DiagnosticLogger.info(LogCategory.IMPORT, "Подписка загружена: HTTP $code, ${body.length} байт")
                body
            } finally {
                conn.disconnect()
            }
        }.onFailure { err ->
            DiagnosticLogger.error(LogCategory.IMPORT, "Ошибка загрузки подписки: ${err.message}", err)
        }
    }

    fun parseSubscriptionPayload(rawText: String, subscriptionName: String = "Импорт"): List<VpnServer> {
        val trimmed = rawText.trim()
        if (trimmed.isEmpty()) return emptyList()

        val decodedText = if (!containsKnownScheme(trimmed)) {
            decodeBase64Safe(trimmed) ?: trimmed
        } else {
            trimmed
        }

        val lines = decodedText
            .lineSequence()
            .map { it.trim() }
            .filter { it.isNotEmpty() && !it.startsWith("#") }
            .toList()

        val result = ArrayList<VpnServer>(lines.size)
        val seen = HashSet<String>()
        var skipped = 0

        for ((index, line) in lines.withIndex()) {
            val parsed = parseSingleUri(line, subscriptionName, index + 1)
            if (parsed == null) {
                skipped++
                continue
            }
            val dedupKey = "${parsed.protocol}:${parsed.host}:${parsed.port}:${parsed.name}"
            if (seen.add(dedupKey)) {
                result.add(parsed)
            }
        }
        DiagnosticLogger.info(
            LogCategory.IMPORT,
            "Парсинг «$subscriptionName»: распознано ${result.size} узлов, пропущено строк: $skipped"
        )
        return result
    }

    private fun containsKnownScheme(text: String): Boolean {
        val lower = text.lowercase()
        return lower.contains("vless://") ||
            lower.contains("vmess://") ||
            lower.contains("trojan://") ||
            lower.contains("ss://") ||
            lower.contains("hysteria2://") ||
            lower.contains("hy2://") ||
            lower.contains("awg://") ||
            lower.contains("wireguard://")
    }

    private fun decodeBase64Safe(input: String): String? {
        return runCatching {
            val normalized = input.replace("\\s".toRegex(), "")
                .replace('-', '+')
                .replace('_', '/')
            val padded = normalized + "=".repeat((4 - normalized.length % 4) % 4)
            String(Base64.decode(padded, Base64.DEFAULT), Charsets.UTF_8)
        }.getOrNull()
    }

    private fun parseSingleUri(uriStr: String, subName: String, seq: Int): VpnServer? {
        val lower = uriStr.lowercase()
        return when {
            lower.startsWith("vmess://") -> parseVmess(uriStr, subName, seq)
            lower.startsWith("vless://") -> parseGenericUri(uriStr, VpnProtocol.VLESS, 443, subName, seq)
            lower.startsWith("trojan://") -> parseGenericUri(uriStr, VpnProtocol.TROJAN, 443, subName, seq)
            lower.startsWith("ss://") -> parseShadowsocks(uriStr, subName, seq)
            lower.startsWith("hysteria2://") || lower.startsWith("hy2://") ->
                parseGenericUri(uriStr, VpnProtocol.HYSTERIA2, 443, subName, seq)
            lower.startsWith("awg://") || lower.startsWith("wireguard://") ->
                parseGenericUri(uriStr, VpnProtocol.AMNEZIA_WG, 51820, subName, seq)
            else -> null
        }
    }

    private fun parseVmess(uriStr: String, subName: String, seq: Int): VpnServer? {
        val b64 = uriStr.substringAfter("://").trim()
        val jsonText = decodeBase64Safe(b64) ?: return null
        return runCatching {
            val obj = JSONObject(jsonText)
            val host = obj.optString("add").trim()
            val port = obj.optInt("port", 443)
            if (host.isEmpty()) return null
            val name = obj.optString("ps").trim().ifEmpty { "VMess #$seq ($host)" }
            VpnServer(
                id = UUID.randomUUID().toString(),
                name = name,
                protocol = VpnProtocol.VMESS,
                host = host,
                port = port,
                rawUri = uriStr,
                subscriptionName = subName
            )
        }.getOrNull()
    }

    private fun parseShadowsocks(uriStr: String, subName: String, seq: Int): VpnServer? {
        return runCatching {
            val fragment = uriStr.substringAfter("#", "")
            val nameDecoded = if (fragment.isNotEmpty()) decodeUrlComponent(fragment) else ""
            val body = uriStr.substringAfter("://").substringBefore("#").substringBefore("?")
            val hostPort = if (body.contains("@")) {
                body.substringAfter("@")
            } else {
                val decoded = decodeBase64Safe(body) ?: return null
                decoded.substringAfter("@")
            }
            val (host, port) = splitHostPort(hostPort, 8388)
            if (host.isEmpty()) return null
            VpnServer(
                id = UUID.randomUUID().toString(),
                name = nameDecoded.ifEmpty { "SS #$seq ($host)" },
                protocol = VpnProtocol.SHADOWSOCKS,
                host = host,
                port = port,
                rawUri = uriStr,
                subscriptionName = subName
            )
        }.getOrNull()
    }

    private fun parseGenericUri(
        uriStr: String,
        protocol: VpnProtocol,
        defaultPort: Int,
        subName: String,
        seq: Int
    ): VpnServer? {
        return runCatching {
            val rawFragment = if (uriStr.contains("#")) uriStr.substringAfter("#") else ""
            val fragment = decodeUrlComponent(rawFragment).trim()
            val withoutFragment = uriStr.substringBefore("#").trim()
            val afterScheme = withoutFragment.substringAfter("://", "")
            if (afterScheme.isEmpty()) return null
            val authorityAndPath = afterScheme.substringBefore("?")
            val authority = authorityAndPath.substringBefore("/")
            val hostPort = if (authority.contains("@")) authority.substringAfterLast("@") else authority
            val (host, port) = splitHostPort(hostPort, defaultPort)
            if (host.isEmpty()) return null
            VpnServer(
                id = UUID.randomUUID().toString(),
                name = fragment.ifEmpty { "${protocol.label} #$seq ($host)" },
                protocol = protocol,
                host = host,
                port = port,
                rawUri = uriStr,
                subscriptionName = subName
            )
        }.getOrNull()
    }

    private fun splitHostPort(hostPort: String, defaultPort: Int): Pair<String, Int> {
        val trimmed = hostPort.trim()
        if (trimmed.startsWith("[")) {
            val closing = trimmed.indexOf(']')
            if (closing > 1) {
                val host = trimmed.substring(1, closing)
                val rawPort = trimmed.substring(closing + 1).removePrefix(":")
                val firstPort = rawPort.substringBefore(",").substringBefore("-")
                val port = firstPort.toIntOrNull()?.takeIf { it in 1..65535 } ?: defaultPort
                return host to port
            }
        }
        val colonIdx = trimmed.lastIndexOf(':')
        return if (colonIdx > 0) {
            val host = trimmed.substring(0, colonIdx).trim()
            val rawPort = trimmed.substring(colonIdx + 1)
            val firstPort = rawPort.substringBefore(",").substringBefore("-")
            val port = firstPort.toIntOrNull()?.takeIf { it in 1..65535 } ?: defaultPort
            host to port
        } else {
            trimmed to defaultPort
        }
    }

    private fun decodeUrlComponent(value: String): String {
        return runCatching { URLDecoder.decode(value, "UTF-8") }.getOrDefault(value)
    }

    fun saveServers(context: Context, servers: List<VpnServer>) {
        val arr = JSONArray()
        for (s in servers) {
            if (s.protocol == VpnProtocol.BYEDPI || s.protocol == VpnProtocol.TG_WS_PROXY) continue
            arr.put(
                JSONObject().apply {
                    put("id", s.id)
                    put("name", s.name)
                    put("protocol", s.protocol.name)
                    put("host", s.host)
                    put("port", s.port)
                    put("rawUri", s.rawUri)
                    put("subscriptionName", s.subscriptionName)
                    if (s.latencyMs != null) put("latencyMs", s.latencyMs)
                    put("status", s.status.name)
                }
            )
        }
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_SERVERS_JSON, arr.toString())
            .apply()
    }

    fun loadServers(context: Context): List<VpnServer> {
        val raw = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(KEY_SERVERS_JSON, null) ?: return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            val list = ArrayList<VpnServer>(arr.length())
            for (i in 0 until arr.length()) {
                val obj = arr.getJSONObject(i)
                list.add(
                    VpnServer(
                        id = obj.optString("id", UUID.randomUUID().toString()),
                        name = obj.optString("name", "VPN Server"),
                        protocol = runCatching {
                            VpnProtocol.valueOf(obj.optString("protocol", "VLESS"))
                        }.getOrDefault(VpnProtocol.VLESS),
                        host = obj.optString("host", ""),
                        port = obj.optInt("port", 443),
                        rawUri = obj.optString("rawUri", ""),
                        subscriptionName = obj.optString("subscriptionName", "Подписка"),
                        latencyMs = if (obj.has("latencyMs")) obj.optInt("latencyMs") else null,
                        status = runCatching {
                            ServerStatus.valueOf(obj.optString("status", "UNTESTED"))
                        }.getOrDefault(ServerStatus.UNTESTED)
                    )
                )
            }
            list
        }.getOrDefault(emptyList())
    }

    fun saveActiveServerId(context: Context, serverId: String?) {
        runCatching {
            val editor = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit()
            if (serverId.isNullOrBlank()) editor.remove(KEY_ACTIVE_SERVER_ID)
            else editor.putString(KEY_ACTIVE_SERVER_ID, serverId)
            editor.apply()
        }
    }

    fun loadActiveServerId(context: Context): String? {
        return runCatching {
            context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .getString(KEY_ACTIVE_SERVER_ID, null)
        }.getOrNull()
    }

    fun saveWatchdogSettings(context: Context, settings: WatchdogSettings) {
        runCatching {
            val obj = JSONObject().apply {
                put("enabled", settings.enabled)
                put("checkTelegram", settings.checkTelegram)
                put("checkGoogle", settings.checkGoogle)
                put("intervalSec", settings.intervalSec)
                put("failureThreshold", settings.failureThreshold)
                put("timeoutMs", settings.timeoutMs)
                put("autoDisconnectWhenEmpty", settings.autoDisconnectWhenEmpty)
                put("deprioritizeRussiaInFailover", settings.deprioritizeRussiaInFailover)
                put("pauseDurationMinutes", settings.pauseDurationMinutes.coerceIn(1, 720))
                put("experimentalFeaturesEnabled", settings.experimentalFeaturesEnabled)
                put("byeDpiEmergencyEnabled", settings.byeDpiEmergencyEnabled)
                put("byeDpiCmdArgs", settings.byeDpiCmdArgs)
                put("tgWsProxyEnabled", settings.tgWsProxyEnabled)
                put("tgWsCustomCfDomain", settings.tgWsCustomCfDomain)
                put("emergencyFallbackPriority", settings.emergencyFallbackPriority.name)
            }
            context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .putString(KEY_WATCHDOG_JSON, obj.toString())
                .apply()
        }
    }

    fun loadWatchdogSettings(context: Context): WatchdogSettings {
        val raw = runCatching {
            context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .getString(KEY_WATCHDOG_JSON, null)
        }.getOrNull() ?: return WatchdogSettings()

        return runCatching {
            val obj = JSONObject(raw)
            val defaultArgs = "--split 1 --disorder 3+s --mod-http=h,d --auto=torst --tlsrec 1+s"
            val priority = runCatching {
                EmergencyFallbackPriority.valueOf(
                    obj.optString("emergencyFallbackPriority", EmergencyFallbackPriority.BYEDPI_FIRST.name)
                )
            }.getOrDefault(EmergencyFallbackPriority.BYEDPI_FIRST)

            WatchdogSettings(
                enabled = obj.optBoolean("enabled", true),
                checkTelegram = obj.optBoolean("checkTelegram", true),
                checkGoogle = obj.optBoolean("checkGoogle", true),
                intervalSec = obj.optInt("intervalSec", 30).coerceIn(10, 300),
                failureThreshold = obj.optInt("failureThreshold", 2).coerceIn(1, 10),
                timeoutMs = obj.optInt("timeoutMs", 2500).coerceIn(500, 15000),
                autoDisconnectWhenEmpty = obj.optBoolean("autoDisconnectWhenEmpty", true),
                deprioritizeRussiaInFailover = obj.optBoolean("deprioritizeRussiaInFailover", true),
                pauseDurationMinutes = obj.optInt("pauseDurationMinutes", 15).coerceIn(1, 720),
                experimentalFeaturesEnabled = obj.optBoolean("experimentalFeaturesEnabled", false),
                byeDpiEmergencyEnabled = obj.optBoolean("byeDpiEmergencyEnabled", false),
                byeDpiCmdArgs = obj.optString("byeDpiCmdArgs", defaultArgs).ifBlank { defaultArgs },
                tgWsProxyEnabled = obj.optBoolean("tgWsProxyEnabled", false),
                tgWsCustomCfDomain = obj.optString("tgWsCustomCfDomain", "").trim(),
                emergencyFallbackPriority = priority
            )
        }.getOrDefault(WatchdogSettings())
    }
}
