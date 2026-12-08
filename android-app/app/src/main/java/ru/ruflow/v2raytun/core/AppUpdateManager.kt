package ru.ruflow.v2raytun.core

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import ru.ruflow.v2raytun.BuildConfig
import ru.ruflow.v2raytun.model.LogCategory
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL

/**
 * Self-updater backed by GitHub Releases API (`/repos/{owner}/{repo}/releases/latest`).
 *
 * Security & Battery properties:
 * - Zero background polling or WorkManager wakeups — checks only on user tap or throttled
 *   at most once every 12 hours when the user opens the app.
 * - Strictly validates HTTPS download URLs against GitHub hosts (`github.com` / `githubusercontent.com`)
 *   including every HTTP 30x redirect hop.
 * - Skips any `-debug.apk` asset and only downloads Release `.apk` assets, verifying the APK/ZIP
 *   magic header (`PK\x03\x04`) before invoking the Android system package installer via FileProvider.
 */
object AppUpdateManager {

    private const val PREFS_NAME = "ruflow_updater_prefs"
    private const val KEY_GITHUB_REPO = "github_repo"
    private const val KEY_LAST_CHECK_MS = "last_check_ms"
    const val DEFAULT_GITHUB_REPO = "PixelUzer/ekstremistov-net-vpn"
    const val AUTO_CHECK_INTERVAL_MS = 12L * 60L * 60L * 1000L

    private val repoSlugRegex = Regex("^[A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+$")
    private val numericSegmentRegex = Regex("\\d+")

    data class ReleaseCheckResult(
        val repoSlug: String,
        val tagName: String,
        val releaseTitle: String,
        val releaseNotes: String,
        val releasePageUrl: String,
        val apkDownloadUrl: String?,
        val apkFileName: String?,
        val apkSizeBytes: Long?,
        val isNewer: Boolean
    )

    enum class InstallLaunchResult {
        LAUNCHED_INSTALLER,
        NEEDS_INSTALL_PERMISSION,
        FAILED
    }

    fun getConfiguredRepo(context: Context): String {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val defaultRepo = normalizeRepoSlug(BuildConfig.GITHUB_REPO).ifBlank { DEFAULT_GITHUB_REPO }
        val saved = prefs.getString(KEY_GITHUB_REPO, null)?.trim().orEmpty()
        if (saved.isNotEmpty()) {
            val normalizedSaved = normalizeRepoSlug(saved)
            // Seamless migration after repository rename from PixelUzer/Vpn -> PixelUzer/ekstremistov-net-vpn
            if (normalizedSaved.equals("PixelUzer/Vpn", ignoreCase = true)) {
                prefs.edit().putString(KEY_GITHUB_REPO, defaultRepo).apply()
                return defaultRepo
            }
            return normalizedSaved
        }
        return defaultRepo
    }

    fun saveConfiguredRepo(context: Context, rawInput: String): String {
        val normalized = normalizeRepoSlug(rawInput)
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_GITHUB_REPO, normalized)
            .apply()
        return normalized
    }

    fun getLastCheckMillis(context: Context): Long =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getLong(KEY_LAST_CHECK_MS, 0L)

    fun saveLastCheckMillis(context: Context, timestampMs: Long) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putLong(KEY_LAST_CHECK_MS, timestampMs)
            .apply()
    }

    fun shouldRunAutoCheck(context: Context, nowMs: Long = System.currentTimeMillis()): Boolean {
        val repo = getConfiguredRepo(context)
        if (!isValidRepoSlug(repo)) return false
        val last = getLastCheckMillis(context)
        return nowMs - last >= AUTO_CHECK_INTERVAL_MS
    }

    fun normalizeRepoSlug(raw: String): String {
        var cleaned = raw.trim()
            .removePrefix("https://github.com/")
            .removePrefix("http://github.com/")
            .removePrefix("github.com/")
            .removeSuffix(".git")
            .trim('/')
        val parts = cleaned.split('/').filter { it.isNotBlank() }
        if (parts.size >= 2) {
            cleaned = "${parts[0]}/${parts[1]}"
        }
        return cleaned
    }

    fun isValidRepoSlug(slug: String): Boolean = repoSlugRegex.matches(slug.trim())

    fun isAllowedGitHubDownloadUrl(urlStr: String): Boolean {
        return runCatching {
            val url = URL(urlStr.trim())
            if (!url.protocol.equals("https", ignoreCase = true)) return false
            val host = url.host.lowercase()
            host == "github.com" ||
                host == "api.github.com" ||
                host.endsWith(".github.com") ||
                host.endsWith(".githubusercontent.com")
        }.getOrDefault(false)
    }

    /**
     * Compares installed `currentVersionName` against a GitHub Release `tag_name`
     * (e.g. `2.1.12` vs `v2.1.15`, `2.1.0-android16-amoled` vs `v2.2.0`).
     */
    fun isRemoteVersionNewer(currentVersion: String, remoteTag: String): Boolean {
        val cleanCurrent = currentVersion.trim().removePrefix("v").removePrefix("V")
        val cleanRemote = remoteTag.trim().removePrefix("v").removePrefix("V")
        if (cleanRemote.isEmpty()) return false
        if (cleanRemote.equals(cleanCurrent, ignoreCase = true)) return false

        // Extract leading numeric version tuple (e.g. "2.1.45-android16" -> [2, 1, 45])
        val currentBase = cleanCurrent.substringBefore('-')
        val remoteBase = cleanRemote.substringBefore('-')
        val currentNums = numericSegmentRegex.findAll(currentBase).mapNotNull { it.value.toLongOrNull() }.toList()
        val remoteNums = numericSegmentRegex.findAll(remoteBase).mapNotNull { it.value.toLongOrNull() }.toList()

        if (currentNums.isNotEmpty() && remoteNums.isNotEmpty()) {
            val maxLen = maxOf(currentNums.size, remoteNums.size)
            for (i in 0 until maxLen) {
                val c = currentNums.getOrElse(i) { 0L }
                val r = remoteNums.getOrElse(i) { 0L }
                if (r > c) return true
                if (r < c) return false
            }
            return false
        }
        return !cleanRemote.equals(cleanCurrent, ignoreCase = true)
    }

    suspend fun checkLatestRelease(
        repoSlug: String,
        currentVersionName: String = BuildConfig.VERSION_NAME
    ): Result<ReleaseCheckResult> = withContext(Dispatchers.IO) {
        runCatching {
            val slug = normalizeRepoSlug(repoSlug)
            require(isValidRepoSlug(slug)) {
                "Укажите репозиторий в формате owner/repo (например: PixelUzer/ekstremistov-net-vpn)"
            }

            DiagnosticLogger.info(LogCategory.UPDATE, "Проверка GitHub Releases для $slug (текущая: $currentVersionName)")

            val releaseJson = fetchLatestReleaseJson(slug)
            val tagName = releaseJson.optString("tag_name").trim().ifEmpty {
                releaseJson.optString("name").trim().ifEmpty { "latest" }
            }
            val title = releaseJson.optString("name").trim().ifEmpty { tagName }
            val notes = releaseJson.optString("body").trim()
            val htmlUrl = releaseJson.optString("html_url").trim()
                .ifEmpty { "https://github.com/$slug/releases" }

            val assets = releaseJson.optJSONArray("assets") ?: JSONArray()
            val chosenAsset = selectBestReleaseApkAsset(assets)
            val apkUrl = chosenAsset?.optString("browser_download_url")?.trim()
                ?.takeIf { isAllowedGitHubDownloadUrl(it) }
            val apkName = chosenAsset?.optString("name")?.trim()?.takeIf { it.isNotEmpty() }
            val apkSize = chosenAsset?.optLong("size", -1L)?.takeIf { it > 0L }

            val isNewer = isRemoteVersionNewer(currentVersionName, tagName)
            DiagnosticLogger.info(
                LogCategory.UPDATE,
                "GitHub Release $tagName найден (новее=$isNewer, apk=${apkName ?: "нет"})"
            )

            ReleaseCheckResult(
                repoSlug = slug,
                tagName = tagName,
                releaseTitle = title,
                releaseNotes = notes,
                releasePageUrl = htmlUrl,
                apkDownloadUrl = apkUrl,
                apkFileName = apkName,
                apkSizeBytes = apkSize,
                isNewer = isNewer
            )
        }.onFailure { err ->
            DiagnosticLogger.warn(
                LogCategory.UPDATE,
                "Не удалось проверить обновления GitHub Releases: ${err.message}"
            )
        }
    }

    private fun fetchLatestReleaseJson(slug: String): JSONObject {
        val latestUrl = "https://api.github.com/repos/$slug/releases/latest"
        val (code, body) = httpGetText(latestUrl)
        if (code in 200..299) {
            return JSONObject(body)
        }
        if (code == 404) {
            // Fallback when user created a release without marking "latest" or published a pre-release
            val listUrl = "https://api.github.com/repos/$slug/releases?per_page=5"
            val (listCode, listBody) = httpGetText(listUrl)
            if (listCode in 200..299) {
                val arr = JSONArray(listBody)
                for (i in 0 until arr.length()) {
                    val item = arr.optJSONObject(i) ?: continue
                    if (!item.optBoolean("draft", false)) {
                        return item
                    }
                }
                error("На странице Releases репозитория $slug пока нет опубликованных релизов")
            }
            if (listCode == 404) {
                error("Репозиторий $slug не найден или приватный")
            }
            error("GitHub API вернул HTTP $listCode")
        }
        if (code == 403) {
            error("Превышен лимит запросов GitHub API (HTTP 403). Попробуйте позже.")
        }
        error("GitHub API вернул HTTP $code")
    }

    private fun httpGetText(urlStr: String): Pair<Int, String> {
        val conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            instanceFollowRedirects = true
            connectTimeout = 9_000
            readTimeout = 12_000
            setRequestProperty("Accept", "application/vnd.github+json")
            setRequestProperty("X-GitHub-Api-Version", "2022-11-28")
            setRequestProperty("User-Agent", "EkstremistovNet-Android/${BuildConfig.VERSION_NAME}")
        }
        return try {
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val text = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
            code to text
        } finally {
            conn.disconnect()
        }
    }

    private fun selectBestReleaseApkAsset(assets: JSONArray): JSONObject? {
        val candidates = ArrayList<JSONObject>()
        for (i in 0 until assets.length()) {
            val obj = assets.optJSONObject(i) ?: continue
            val name = obj.optString("name").trim().lowercase()
            if (!name.endsWith(".apk")) continue
            // Strictly skip any debug APK artifacts — only install Release APKs
            if (name.contains("-debug") || name.contains("_debug")) continue
            candidates.add(obj)
        }
        if (candidates.isEmpty()) return null
        return candidates.firstOrNull {
            val n = it.optString("name").lowercase()
            n.contains("ekstremistov") || n.contains("release") || n.contains("android16")
        } ?: candidates.first()
    }

    suspend fun downloadReleaseApk(
        context: Context,
        downloadUrl: String,
        fileName: String?,
        onProgress: (Int) -> Unit
    ): Result<File> = withContext(Dispatchers.IO) {
        runCatching {
            require(isAllowedGitHubDownloadUrl(downloadUrl)) {
                "Заблокирован недоверенный URL загрузки APK"
            }

            val updatesDir = File(context.cacheDir, "updates").apply { mkdirs() }
            // Clean up old cached APK files before downloading the new one
            updatesDir.listFiles()?.forEach { old ->
                if (old.isFile && old.name.endsWith(".apk")) {
                    runCatching { old.delete() }
                }
            }

            val safeName = (fileName ?: "ekstremistov-net-update.apk")
                .replace(Regex("[^A-Za-z0-9._-]"), "_")
                .let { if (it.endsWith(".apk", ignoreCase = true)) it else "$it.apk" }
            val tempFile = File(updatesDir, "$safeName.part")
            val finalFile = File(updatesDir, safeName)

            val conn = openSafeRedirectedConnection(downloadUrl)
            try {
                val code = conn.responseCode
                require(code in 200..299) { "Ошибка скачивания APK: HTTP $code" }

                val totalBytes = conn.contentLengthLong
                var downloadedBytes = 0L
                var lastReportedPercent = -1

                conn.inputStream.use { input ->
                    FileOutputStream(tempFile).use { output ->
                        val buffer = ByteArray(16 * 1024)
                        while (true) {
                            val read = input.read(buffer)
                            if (read < 0) break
                            output.write(buffer, 0, read)
                            downloadedBytes += read
                            if (totalBytes > 0L) {
                                val pct = ((downloadedBytes * 100L) / totalBytes).toInt().coerceIn(0, 100)
                                if (pct != lastReportedPercent) {
                                    lastReportedPercent = pct
                                    onProgress(pct)
                                }
                            }
                        }
                        output.flush()
                    }
                }

                require(tempFile.exists() && tempFile.length() > 100_000L) {
                    "Скачанный APK повреждён или слишком мал (${tempFile.length()} байт)"
                }

                // Verify APK is a valid ZIP archive (magic bytes PK\x03\x04)
                val magic = ByteArray(4)
                tempFile.inputStream().use { it.read(magic) }
                val isZip = magic[0] == 0x50.toByte() &&
                    magic[1] == 0x4B.toByte() &&
                    magic[2] == 0x03.toByte() &&
                    magic[3] == 0x04.toByte()
                require(isZip) { "Загруженный файл не является корректным Android APK" }

                if (finalFile.exists()) finalFile.delete()
                if (!tempFile.renameTo(finalFile)) {
                    tempFile.copyTo(finalFile, overwrite = true)
                    tempFile.delete()
                }
                onProgress(100)
                DiagnosticLogger.info(
                    LogCategory.UPDATE,
                    "APK обновления загружен: ${finalFile.name} (${finalFile.length() / (1024 * 1024)} МБ)"
                )
                finalFile
            } finally {
                conn.disconnect()
            }
        }.onFailure { err ->
            DiagnosticLogger.error(LogCategory.UPDATE, "Ошибка загрузки обновления APK: ${err.message}", err)
        }
    }

    private fun openSafeRedirectedConnection(initialUrl: String): HttpURLConnection {
        var currentUrl = initialUrl
        for (hop in 0 until 6) {
            require(isAllowedGitHubDownloadUrl(currentUrl)) {
                "Редирект на недоверенный домен запрещён"
            }
            val conn = (URL(currentUrl).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                instanceFollowRedirects = false
                connectTimeout = 12_000
                readTimeout = 30_000
                setRequestProperty("Accept", "application/octet-stream")
                setRequestProperty("User-Agent", "EkstremistovNet-Android/${BuildConfig.VERSION_NAME}")
            }
            val code = conn.responseCode
            if (code == HttpURLConnection.HTTP_MOVED_PERM ||
                code == HttpURLConnection.HTTP_MOVED_TEMP ||
                code == HttpURLConnection.HTTP_SEE_OTHER ||
                code == 307 ||
                code == 308
            ) {
                val location = conn.getHeaderField("Location")?.trim().orEmpty()
                conn.disconnect()
                require(location.isNotEmpty()) { "Пустой заголовок Location при скачивании APK" }
                currentUrl = URL(URL(currentUrl), location).toString()
                continue
            }
            return conn
        }
        error("Слишком много перенаправлений при скачивании APK")
    }

    fun launchApkInstaller(context: Context, apkFile: File): InstallLaunchResult {
        if (!apkFile.exists()) return InstallLaunchResult.FAILED
        return runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !context.packageManager.canRequestPackageInstalls()) {
                val settingsIntent = Intent(
                    Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                    Uri.parse("package:${context.packageName}")
                ).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                context.startActivity(settingsIntent)
                return InstallLaunchResult.NEEDS_INSTALL_PERMISSION
            }

            val contentUri = FileProvider.getUriForFile(
                context,
                "${context.packageName}.fileprovider",
                apkFile
            )
            val installIntent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(contentUri, "application/vnd.android.package-archive")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(installIntent)
            DiagnosticLogger.info(LogCategory.UPDATE, "Запущен системный установщик APK: ${apkFile.name}")
            InstallLaunchResult.LAUNCHED_INSTALLER
        }.getOrElse { err ->
            DiagnosticLogger.error(LogCategory.UPDATE, "Не удалось запустить установщик APK: ${err.message}", err)
            InstallLaunchResult.FAILED
        }
    }

    fun openReleasesPage(context: Context, releaseUrl: String) {
        val safeUrl = if (isAllowedGitHubDownloadUrl(releaseUrl)) releaseUrl else return
        runCatching {
            val intent = Intent(Intent.ACTION_VIEW, Uri.parse(safeUrl)).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
        }
    }
}
