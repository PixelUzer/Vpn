package ru.ruflow.v2raytun.core

import android.content.Context
import android.util.Base64
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import ru.ruflow.v2raytun.model.ConfigGroup
import ru.ruflow.v2raytun.model.EmergencyFallbackPriority
import ru.ruflow.v2raytun.model.LogCategory
import ru.ruflow.v2raytun.model.ServerStatus
import ru.ruflow.v2raytun.model.SubscriptionFetchResult
import ru.ruflow.v2raytun.model.VpnProtocol
import ru.ruflow.v2raytun.model.VpnServer
import ru.ruflow.v2raytun.model.WatchdogSettings
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLDecoder
import java.util.UUID

object SubscriptionParser {

    const val DEFAULT_MANUAL_GROUP_ID = "default-configs"
    private const val PREFS_NAME = "ruflow_servers_prefs"
    private const val KEY_SERVERS_JSON = "servers_json_v1"
    private const val KEY_GROUPS_JSON = "config_groups_json_v1"
    private const val KEY_ACTIVE_SERVER_ID = "active_server_id_v1"
    private const val KEY_WATCHDOG_JSON = "watchdog_settings_v1"

    // Persistent VPN state keys so Quick Settings Tiles ALWAYS match real VpnService state even across process restarts
    private const val KEY_PERSISTED_CONN_STATE = "persisted_conn_state_v1"
    private const val KEY_PERSISTED_PAUSE_RESUME_AT = "persisted_pause_resume_at_v1"

    private const val LEGACY_BYEDPI_DEFAULT_ARGS_V1 =
        "--split 1 --disorder 3+s --mod-http=h,d --auto=torst --tlsrec 1+s"
    private const val LEGACY_BYEDPI_DEFAULT_ARGS_V2 =
        "--disorder 1 --tlsrec 1+s --mod-http=h,d --auto=torst --oob 1 --tlsrec 1+s --auto=torst --fake -1 --ttl 8 --tlsrec 1+s"
    private const val NEW_BYEDPI_DEFAULT_ARGS =
        "-s1 -q1 -Y -Ar -s5 -o1+s -At -f-1 -r1+s -As -s1 -o1+s -An"

    // Match proxy schemes ONLY on strict non-identifier left boundaries so "vless://" and "vmess://"
    // NEVER match "ss://" inside "vle"+"ss://" or "vme"+"ss://"!
    private val proxySchemeMatchRegex =
        Regex("(?i)(?<![a-z0-9+._-])(?:vless|vmess|trojan|hysteria2|hy2|ssr|ss|awg|amneziawg|wireguard|tuic)://")

    suspend fun fetchSubscriptionUrl(rawUrl: String): Result<SubscriptionFetchResult> = withContext(Dispatchers.IO) {
        runCatching {
            val trimmed = rawUrl.trim()
            require(trimmed.startsWith("http://") || trimmed.startsWith("https://")) {
                "Укажите ссылку, начинающуюся с http:// или https://"
            }
            val safeHostForLog = runCatching { URL(trimmed).host }.getOrNull().orEmpty().ifBlank { "subscription" }
            DiagnosticLogger.info(LogCategory.IMPORT, "Загрузка подписки с $safeHostForLog (токен скрыт)")
            val conn = (URL(trimmed).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                instanceFollowRedirects = true
                connectTimeout = 9000
                readTimeout = 12000
                setRequestProperty("User-Agent", "v2rayTun/2.1 (Android 16; RuFlow)")
                setRequestProperty("Accept", "*/*")
            }
            try {
                val code = conn.responseCode
                require(code in 200..299) { "Сервер подписки вернул HTTP $code" }
                val body = conn.inputStream.bufferedReader().use { it.readText() }

                val headers = HashMap<String, String>()
                conn.headerFields?.forEach { (k, values) ->
                    if (!k.isNullOrBlank() && !values.isNullOrEmpty()) {
                        headers[k.lowercase()] = values.lastOrNull().orEmpty().trim()
                    }
                }

                val profileTitle = decodeSubscriptionHeaderText(headers["profile-title"])
                    ?: extractTitleFromBodyComments(body)
                val announceText = decodeSubscriptionHeaderText(headers["announce"])
                val updateIntervalHours = headers["profile-update-interval"]?.toIntOrNull()?.takeIf { it > 0 }
                val supportUrl = headers["support-url"]?.takeIf { it.isNotBlank() }
                val webPageUrl = headers["profile-web-page-url"]?.takeIf { it.isNotBlank() }

                val userInfo = parseSubscriptionUserInfo(headers["subscription-userinfo"])

                DiagnosticLogger.info(
                    LogCategory.IMPORT,
                    "Подписка загружена: HTTP $code, ${body.length} байт" +
                        (profileTitle?.let { " · title=«$it»" } ?: "") +
                        (userInfo.totalBytes?.let { " · limit=${it / (1024 * 1024)} МБ" } ?: "")
                )

                SubscriptionFetchResult(
                    body = body,
                    profileTitle = profileTitle,
                    uploadBytes = userInfo.uploadBytes,
                    downloadBytes = userInfo.downloadBytes,
                    totalBytes = userInfo.totalBytes,
                    expireEpochSec = userInfo.expireEpochSec,
                    profileUpdateIntervalHours = updateIntervalHours,
                    supportUrl = supportUrl,
                    webPageUrl = webPageUrl,
                    announceText = announceText
                )
            } finally {
                conn.disconnect()
            }
        }.onFailure { err ->
            DiagnosticLogger.error(LogCategory.IMPORT, "Ошибка загрузки подписки: ${err.message}", err)
        }
    }

    private data class ParsedUserInfo(
        val uploadBytes: Long? = null,
        val downloadBytes: Long? = null,
        val totalBytes: Long? = null,
        val expireEpochSec: Long? = null
    )

    private fun parseSubscriptionUserInfo(rawHeader: String?): ParsedUserInfo {
        if (rawHeader.isNullOrBlank()) return ParsedUserInfo()
        var upload: Long? = null
        var download: Long? = null
        var total: Long? = null
        var expire: Long? = null
        for (part in rawHeader.split(";")) {
            val eq = part.indexOf('=')
            if (eq <= 0) continue
            val key = part.substring(0, eq).trim().lowercase()
            val value = part.substring(eq + 1).trim().toLongOrNull() ?: continue
            when (key) {
                "upload" -> upload = value
                "download" -> download = value
                "total" -> total = value
                "expire" -> if (value > 0L) expire = value
            }
        }
        return ParsedUserInfo(
            uploadBytes = upload,
            downloadBytes = download,
            totalBytes = total,
            expireEpochSec = expire
        )
    }

    private fun decodeSubscriptionHeaderText(raw: String?): String? {
        val trimmed = raw?.trim().orEmpty()
        if (trimmed.isEmpty()) return null
        val decoded = when {
            trimmed.startsWith("base64:", ignoreCase = true) -> {
                decodeBase64Safe(trimmed.substringAfter(":")) ?: trimmed
            }
            trimmed.contains("%") -> decodeUrlComponent(trimmed)
            else -> trimmed
        }
        return decoded.trim().takeIf { it.isNotEmpty() }
    }

    private fun extractTitleFromBodyComments(body: String): String? {
        val decodedBody = if (!containsKnownScheme(body)) decodeBase64Safe(body) ?: body else body
        for (line in decodedBody.lineSequence().take(12)) {
            val t = line.trim()
            if (t.startsWith("#profile-title:", ignoreCase = true)) {
                return decodeSubscriptionHeaderText(t.substringAfter(":"))
            }
        }
        return null
    }

    fun normalizeRawUri(uri: String): String = uri.trim()

    /**
     * Canonical endpoint identity key (ignoring remarks/fragment `#name`) so two servers on the
     * SAME host:port with DIFFERENT UUIDs, paths, SNIs, shortIds (`sid`), publicKeys (`pbk`), or
     * protocols are NEVER collapsed into one!
     * Fixes the bug where 600 configs sharing ~60 front-end SNI/CDN hosts were reduced to ~60.
     */
    fun canonicalEndpointKey(rawUri: String): String {
        val trimmed = rawUri.trim()
        val lower = trimmed.lowercase()
        if (lower.startsWith("vmess://")) {
            val b64 = trimmed.substringAfter("://").trim()
            val decoded = decodeBase64Safe(b64)
            if (decoded != null) {
                runCatching {
                    val obj = JSONObject(decoded)
                    val add = obj.optString("add").trim().lowercase()
                    val port = obj.optInt("port", 443)
                    val id = obj.optString("id").trim().lowercase()
                    val net = obj.optString("net", "tcp").trim().lowercase()
                    val host = obj.optString("host").trim().lowercase()
                    val path = obj.optString("path").trim()
                    val sni = obj.optString("sni").trim().lowercase()
                    val tls = obj.optString("tls").trim().lowercase()
                    return "vmess://$id@$add:$port?net=$net&tls=$tls&host=$host&sni=$sni&path=$path"
                }
            }
        }
        return trimmed.substringBefore("#").trim()
    }

    /**
     * Parses any subscription or manual config list (1 to 2000+ configs).
     * - Supports Base64, mixed plain text + Base64 blocks, and multiple URIs concatenated on a single line.
     * - Deduplicates ONLY when the actual connection URI (`canonicalEndpointKey`) or exact `rawUri` is identical,
     *   NEVER dropping distinct configs that happen to share the same `host:port` + `#name`!
     */
    fun parseSubscriptionPayload(
        rawText: String,
        subscriptionName: String = "Импорт",
        groupId: String = DEFAULT_MANUAL_GROUP_ID
    ): List<VpnServer> {
        val trimmed = rawText.trim()
        if (trimmed.isEmpty()) return emptyList()

        val decodedText = if (!containsKnownScheme(trimmed)) {
            decodeBase64Safe(trimmed) ?: trimmed
        } else {
            trimmed
        }

        // Extract every proxy URI token safely without splitting inside vless://, vmess://, or #fragments
        val candidateTokens = ArrayList<String>()
        for (rawLine in decodedText.lineSequence()) {
            val line = rawLine.trim()
            if (line.isEmpty() || line.startsWith("#") || line.startsWith("//")) continue
            if (containsKnownScheme(line)) {
                candidateTokens.addAll(extractProxyUrisFromLine(line))
            } else {
                // Might be an inline Base64 line inside a mixed payload
                val subDecoded = decodeBase64Safe(line)
                if (subDecoded != null && containsKnownScheme(subDecoded)) {
                    for (subLine in subDecoded.lineSequence()) {
                        val cleanSub = subLine.trim()
                        if (cleanSub.isEmpty() || cleanSub.startsWith("#") || cleanSub.startsWith("//")) continue
                        candidateTokens.addAll(extractProxyUrisFromLine(cleanSub))
                    }
                }
            }
        }

        val result = ArrayList<VpnServer>(candidateTokens.size)
        val seenCanonicalEndpoints = HashSet<String>(candidateTokens.size * 2)
        var skippedInvalid = 0
        var skippedExactDups = 0

        for ((index, token) in candidateTokens.withIndex()) {
            val parsed = parseSingleUri(token, subscriptionName, groupId, index + 1)
            if (parsed == null) {
                skippedInvalid++
                continue
            }
            val canonicalKey = canonicalEndpointKey(parsed.rawUri)
            if (seenCanonicalEndpoints.add(canonicalKey)) {
                result.add(parsed)
            } else {
                skippedExactDups++
            }
        }
        DiagnosticLogger.info(
            LogCategory.IMPORT,
            "Парсинг «$subscriptionName»: импортировано ${result.size} из ${candidateTokens.size} конфигов (точных дубликатов: $skippedExactDups, повреждённых: $skippedInvalid)"
        )
        return result
    }

    /**
     * Extracts one or more proxy URIs from a single line without EVER corrupting `vless://` / `vmess://`
     * into `ss://` or slicing inside `#remark` fragments.
     */
    internal fun extractProxyUrisFromLine(line: String): List<String> {
        val matches = proxySchemeMatchRegex.findAll(line).toList()
        if (matches.isEmpty()) return emptyList()
        if (matches.size == 1) {
            val token = line.substring(matches[0].range.first).trim()
            return if (token.isNotEmpty()) listOf(token) else emptyList()
        }

        // Only split on subsequent scheme matches that start a real new URI (preceded by whitespace
        // or comma/semicolon separator), never inside query params or remarks of the current URI.
        val validStarts = ArrayList<Int>(matches.size)
        validStarts.add(matches[0].range.first)
        for (i in 1 until matches.size) {
            val startIdx = matches[i].range.first
            val prevChar = line.getOrNull(startIdx - 1)
            val separated = prevChar == null || prevChar.isWhitespace() || prevChar == ',' || prevChar == ';'
            if (separated) {
                validStarts.add(startIdx)
            }
        }

        val tokens = ArrayList<String>(validStarts.size)
        for (i in validStarts.indices) {
            val start = validStarts[i]
            val end = if (i + 1 < validStarts.size) validStarts[i + 1] else line.length
            val token = line.substring(start, end).trim().trimEnd(',', ';')
            if (token.isNotEmpty()) {
                tokens.add(token)
            }
        }
        return tokens
    }

    private fun containsKnownScheme(text: String): Boolean =
        proxySchemeMatchRegex.containsMatchIn(text)

    private fun decodeBase64Safe(input: String): String? {
        return runCatching {
            val normalized = input.replace("\\s".toRegex(), "")
                .replace('-', '+')
                .replace('_', '/')
            if (normalized.length < 8) return null
            val padded = normalized + "=".repeat((4 - normalized.length % 4) % 4)
            String(Base64.decode(padded, Base64.DEFAULT), Charsets.UTF_8)
        }.getOrNull()
    }

    private fun parseSingleUri(uriStr: String, subName: String, groupId: String, seq: Int): VpnServer? {
        val cleanUri = uriStr.trim()
        val lower = cleanUri.lowercase()
        return when {
            lower.startsWith("vmess://") -> parseVmess(cleanUri, subName, groupId, seq)
            lower.startsWith("vless://") -> parseGenericUri(cleanUri, VpnProtocol.VLESS, 443, subName, groupId, seq)
            lower.startsWith("trojan://") -> parseGenericUri(cleanUri, VpnProtocol.TROJAN, 443, subName, groupId, seq)
            lower.startsWith("ss://") || lower.startsWith("ssr://") -> parseShadowsocks(cleanUri, subName, groupId, seq)
            lower.startsWith("hysteria2://") || lower.startsWith("hy2://") || lower.startsWith("tuic://") ->
                parseGenericUri(cleanUri, VpnProtocol.HYSTERIA2, 443, subName, groupId, seq)
            lower.startsWith("awg://") || lower.startsWith("amneziawg://") || lower.startsWith("wireguard://") ->
                parseGenericUri(cleanUri, VpnProtocol.AMNEZIA_WG, 51820, subName, groupId, seq)
            else -> null
        }
    }

    private fun parseVmess(uriStr: String, subName: String, groupId: String, seq: Int): VpnServer? {
        val afterScheme = uriStr.substringAfter("://").trim()
        val rawPart = afterScheme.substringBefore("#").trim()
        val fragment = if (afterScheme.contains("#")) decodeUrlComponent(afterScheme.substringAfter("#")).trim() else ""
        val jsonText = decodeBase64Safe(rawPart) ?: decodeBase64Safe(afterScheme)
        if (jsonText != null && jsonText.trimStart().startsWith("{") && jsonText.trimEnd().endsWith("}")) {
            val parsedJson = runCatching {
                val obj = JSONObject(jsonText)
                val host = obj.optString("add").trim().ifEmpty { obj.optString("host").trim() }
                val port = obj.optString("port", "443").trim().toIntOrNull()?.takeIf { it in 1..65535 }
                    ?: obj.optInt("port", 443)
                if (host.isEmpty()) return@runCatching null
                val name = obj.optString("ps").trim()
                    .ifEmpty { fragment }
                    .ifEmpty { "VMess #$seq ($host)" }
                VpnServer(
                    id = UUID.randomUUID().toString(),
                    name = name,
                    protocol = VpnProtocol.VMESS,
                    host = host,
                    port = port,
                    rawUri = uriStr,
                    subscriptionName = subName,
                    groupId = groupId
                )
            }.getOrNull()
            if (parsedJson != null) return parsedJson
        }
        // Fallback: non-JSON standard URI format vmess://uuid@host:port?...#name (Shadowrocket / Xray style)
        return parseGenericUri(uriStr, VpnProtocol.VMESS, 443, subName, groupId, seq)
    }

    private fun parseShadowsocks(uriStr: String, subName: String, groupId: String, seq: Int): VpnServer? {
        return runCatching {
            val fragment = uriStr.substringAfter("#", "")
            val nameDecoded = if (fragment.isNotEmpty()) decodeUrlComponent(fragment).trim() else ""
            val body = uriStr.substringAfter("://").substringBefore("#").substringBefore("?").trim().trimEnd('/')
            val hostPort = if (body.contains("@")) {
                body.substringAfterLast("@")
            } else {
                val decoded = decodeBase64Safe(body) ?: return null
                if (decoded.contains("@")) decoded.substringAfterLast("@") else decoded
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
                subscriptionName = subName,
                groupId = groupId
            )
        }.getOrNull()
    }

    private fun parseGenericUri(
        uriStr: String,
        protocol: VpnProtocol,
        defaultPort: Int,
        subName: String,
        groupId: String,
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
                subscriptionName = subName,
                groupId = groupId
            )
        }.getOrNull()
    }

    private fun splitHostPort(hostPort: String, defaultPort: Int): Pair<String, Int> {
        val trimmed = hostPort.trim().trimEnd('/')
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
        return runCatching {
            // Preserve literal '+' signs in server names when decoding percent-encoded fragments
            URLDecoder.decode(value.replace("+", "%2B"), "UTF-8")
        }.getOrDefault(value)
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
                    put("groupId", s.groupId)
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
                val subName = obj.optString("subscriptionName", "Мои конфиги").ifBlank { "Мои конфиги" }
                val rawGroupId = obj.optString("groupId", "")
                val resolvedGroupId = if (rawGroupId.isNotBlank()) {
                    rawGroupId
                } else {
                    "legacy-${subName.lowercase().hashCode()}"
                }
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
                        subscriptionName = subName,
                        groupId = resolvedGroupId,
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

    fun saveGroups(context: Context, groups: List<ConfigGroup>) {
        val arr = JSONArray()
        for (g in groups) {
            arr.put(
                JSONObject().apply {
                    put("id", g.id)
                    put("name", g.name)
                    put("isSubscription", g.isSubscription)
                    if (!g.url.isNullOrBlank()) put("url", g.url)
                    if (!g.profileTitle.isNullOrBlank()) put("profileTitle", g.profileTitle)
                    if (g.uploadBytes != null) put("uploadBytes", g.uploadBytes)
                    if (g.downloadBytes != null) put("downloadBytes", g.downloadBytes)
                    if (g.totalBytes != null) put("totalBytes", g.totalBytes)
                    if (g.expireEpochSec != null) put("expireEpochSec", g.expireEpochSec)
                    if (g.profileUpdateIntervalHours != null) put("profileUpdateIntervalHours", g.profileUpdateIntervalHours)
                    if (!g.supportUrl.isNullOrBlank()) put("supportUrl", g.supportUrl)
                    if (!g.webPageUrl.isNullOrBlank()) put("webPageUrl", g.webPageUrl)
                    if (!g.announceText.isNullOrBlank()) put("announceText", g.announceText)
                    put("lastUpdatedMillis", g.lastUpdatedMillis)
                }
            )
        }
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_GROUPS_JSON, arr.toString())
            .apply()
    }

    fun loadGroups(context: Context): List<ConfigGroup> {
        val raw = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(KEY_GROUPS_JSON, null) ?: return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            val list = ArrayList<ConfigGroup>(arr.length())
            for (i in 0 until arr.length()) {
                val obj = arr.getJSONObject(i)
                list.add(
                    ConfigGroup(
                        id = obj.optString("id", UUID.randomUUID().toString()),
                        name = obj.optString("name", "Мои конфиги"),
                        isSubscription = obj.optBoolean("isSubscription", false),
                        url = obj.optString("url", "").takeIf { it.isNotBlank() },
                        profileTitle = obj.optString("profileTitle", "").takeIf { it.isNotBlank() },
                        uploadBytes = if (obj.has("uploadBytes")) obj.optLong("uploadBytes") else null,
                        downloadBytes = if (obj.has("downloadBytes")) obj.optLong("downloadBytes") else null,
                        totalBytes = if (obj.has("totalBytes")) obj.optLong("totalBytes") else null,
                        expireEpochSec = if (obj.has("expireEpochSec")) obj.optLong("expireEpochSec") else null,
                        profileUpdateIntervalHours = if (obj.has("profileUpdateIntervalHours")) {
                            obj.optInt("profileUpdateIntervalHours")
                        } else null,
                        supportUrl = obj.optString("supportUrl", "").takeIf { it.isNotBlank() },
                        webPageUrl = obj.optString("webPageUrl", "").takeIf { it.isNotBlank() },
                        announceText = obj.optString("announceText", "").takeIf { it.isNotBlank() },
                        lastUpdatedMillis = obj.optLong("lastUpdatedMillis", System.currentTimeMillis())
                    )
                )
            }
            list
        }.getOrDefault(emptyList())
    }

    fun ensureGroupsForServers(
        existingGroups: List<ConfigGroup>,
        servers: List<VpnServer>
    ): List<ConfigGroup> {
        val result = ArrayList<ConfigGroup>(existingGroups)
        val knownIds = result.map { it.id }.toHashSet()
        for (s in servers) {
            if (s.protocol == VpnProtocol.BYEDPI || s.protocol == VpnProtocol.TG_WS_PROXY) continue
            if (knownIds.add(s.groupId)) {
                result.add(
                    ConfigGroup(
                        id = s.groupId,
                        name = s.subscriptionName.ifBlank { "Мои конфиги" },
                        isSubscription = false
                    )
                )
            }
        }
        return result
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

    fun savePersistedConnectionState(context: Context, stateName: String, pauseResumeAtMillis: Long? = null) {
        runCatching {
            val editor = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit()
            editor.putString(KEY_PERSISTED_CONN_STATE, stateName)
            if (pauseResumeAtMillis != null && pauseResumeAtMillis > 0L) {
                editor.putLong(KEY_PERSISTED_PAUSE_RESUME_AT, pauseResumeAtMillis)
            } else {
                editor.remove(KEY_PERSISTED_PAUSE_RESUME_AT)
            }
            editor.apply()
        }
    }

    fun loadPersistedConnectionState(context: Context): Pair<String?, Long?> {
        return runCatching {
            val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            val stateName = prefs.getString(KEY_PERSISTED_CONN_STATE, null)
            val resumeAt = if (prefs.contains(KEY_PERSISTED_PAUSE_RESUME_AT)) {
                prefs.getLong(KEY_PERSISTED_PAUSE_RESUME_AT, 0L).takeIf { it > 0L }
            } else null
            stateName to resumeAt
        }.getOrDefault(null to null)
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
                put("pingMaxResponseMs", settings.pingMaxResponseMs.coerceIn(30, 1500))
                put("autoDisconnectWhenEmpty", settings.autoDisconnectWhenEmpty)
                put("autoReconnectOnError", settings.autoReconnectOnError)
                put("autoReconnectIntervalMinutes", settings.autoReconnectIntervalMinutes.coerceIn(5, 120))
                put("deprioritizeRussiaInFailover", settings.deprioritizeRussiaInFailover)
                put("pauseDurationMinutes", settings.pauseDurationMinutes.coerceIn(1, 720))
                put("experimentalFeaturesEnabled", settings.experimentalFeaturesEnabled)
                put("byeDpiEmergencyEnabled", settings.byeDpiEmergencyEnabled)
                put("byeDpiCmdArgs", settings.byeDpiCmdArgs)
                put("tgWsProxyEnabled", settings.tgWsProxyEnabled)
                put("tgWsCustomCfDomain", settings.tgWsCustomCfDomain)
                put("freeExperimentalServersEnabled", settings.freeExperimentalServersEnabled)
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
            val savedByeDpiArgs = obj.optString("byeDpiCmdArgs", NEW_BYEDPI_DEFAULT_ARGS).trim()
            val effectiveByeDpiArgs = when {
                savedByeDpiArgs.isBlank() ||
                    savedByeDpiArgs == LEGACY_BYEDPI_DEFAULT_ARGS_V1 ||
                    savedByeDpiArgs == LEGACY_BYEDPI_DEFAULT_ARGS_V2 -> NEW_BYEDPI_DEFAULT_ARGS
                else -> savedByeDpiArgs
            }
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
                pingMaxResponseMs = obj.optInt("pingMaxResponseMs", 120).coerceIn(30, 1500),
                autoDisconnectWhenEmpty = obj.optBoolean("autoDisconnectWhenEmpty", true),
                autoReconnectOnError = obj.optBoolean("autoReconnectOnError", true),
                autoReconnectIntervalMinutes = obj.optInt("autoReconnectIntervalMinutes", 15).coerceIn(5, 120),
                deprioritizeRussiaInFailover = obj.optBoolean("deprioritizeRussiaInFailover", true),
                pauseDurationMinutes = obj.optInt("pauseDurationMinutes", 15).coerceIn(1, 720),
                experimentalFeaturesEnabled = obj.optBoolean("experimentalFeaturesEnabled", false),
                byeDpiEmergencyEnabled = obj.optBoolean("byeDpiEmergencyEnabled", false),
                byeDpiCmdArgs = effectiveByeDpiArgs,
                tgWsProxyEnabled = obj.optBoolean("tgWsProxyEnabled", false),
                tgWsCustomCfDomain = obj.optString("tgWsCustomCfDomain", "").trim(),
                freeExperimentalServersEnabled = obj.optBoolean("freeExperimentalServersEnabled", false),
                emergencyFallbackPriority = priority
            )
        }.getOrDefault(WatchdogSettings())
    }
}
