package ru.ruflow.v2raytun.ui

import android.app.Application
import android.content.ClipData
import android.content.ClipboardManager
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.provider.OpenableColumns
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import ru.ruflow.v2raytun.BuildConfig
import ru.ruflow.v2raytun.core.AppUpdateManager
import ru.ruflow.v2raytun.core.DiagnosticLogger
import ru.ruflow.v2raytun.core.ExperimentalFreeServers
import ru.ruflow.v2raytun.core.RuBypassEngine
import ru.ruflow.v2raytun.core.ServerPinger
import ru.ruflow.v2raytun.core.SubscriptionParser
import ru.ruflow.v2raytun.model.AppUpdateState
import ru.ruflow.v2raytun.model.ConfigGroup
import ru.ruflow.v2raytun.model.ConnectionState
import ru.ruflow.v2raytun.model.CoreSelfCheck
import ru.ruflow.v2raytun.model.DiagnosticLogRecord
import ru.ruflow.v2raytun.model.InstalledAppInfo
import ru.ruflow.v2raytun.model.LogCategory
import ru.ruflow.v2raytun.model.RuDomainRule
import ru.ruflow.v2raytun.model.RussianApp
import ru.ruflow.v2raytun.model.ServerStatus
import ru.ruflow.v2raytun.model.ThemeMode
import ru.ruflow.v2raytun.model.VpnProtocol
import ru.ruflow.v2raytun.model.VpnServer
import ru.ruflow.v2raytun.model.WatchdogLogEntry
import ru.ruflow.v2raytun.model.WatchdogSettings
import ru.ruflow.v2raytun.vpn.ByeDpiCoreBridge
import ru.ruflow.v2raytun.vpn.QuickSettingsTileUpdater
import ru.ruflow.v2raytun.vpn.RuFlowVpnService
import ru.ruflow.v2raytun.vpn.TgWsProxyBridge
import ru.ruflow.v2raytun.vpn.VpnAutoReconnectScheduler
import ru.ruflow.v2raytun.vpn.VpnRuntimeState
import ru.ruflow.v2raytun.vpn.XrayCoreBridge
import java.io.File
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

class MainViewModel(application: Application) : AndroidViewModel(application) {

    private val prefs = application.getSharedPreferences("ruflow_ui_prefs", Context.MODE_PRIVATE)

    val connectionState: StateFlow<ConnectionState> = VpnRuntimeState.connectionState
    val activeServer: StateFlow<VpnServer?> = VpnRuntimeState.activeServer
    val cutoffMessage: StateFlow<String?> = VpnRuntimeState.cutoffMessage
    val deviceInternetOffline: StateFlow<Boolean> = VpnRuntimeState.deviceInternetOffline
    val pauseResumeAtMillis: StateFlow<Long?> = VpnRuntimeState.pauseResumeAtMillis
    val watchdogLogs: StateFlow<List<WatchdogLogEntry>> = VpnRuntimeState.logs
    val diagnosticRecords: StateFlow<List<DiagnosticLogRecord>> = DiagnosticLogger.records

    private val _themeMode = MutableStateFlow(loadThemeMode())
    val themeMode: StateFlow<ThemeMode> = _themeMode.asStateFlow()

    private val _dynamicColor = MutableStateFlow(prefs.getBoolean("dynamic_color", false))
    val dynamicColor: StateFlow<Boolean> = _dynamicColor.asStateFlow()

    private val _selfCheck = MutableStateFlow<CoreSelfCheck?>(null)
    val selfCheck: StateFlow<CoreSelfCheck?> = _selfCheck.asStateFlow()

    private val _servers = MutableStateFlow<List<VpnServer>>(emptyList())
    val servers: StateFlow<List<VpnServer>> = _servers.asStateFlow()

    private val _configGroups = MutableStateFlow<List<ConfigGroup>>(emptyList())
    val configGroups: StateFlow<List<ConfigGroup>> = _configGroups.asStateFlow()

    private val _refreshingGroupId = MutableStateFlow<String?>(null)
    val refreshingGroupId: StateFlow<String?> = _refreshingGroupId.asStateFlow()

    private val _russianApps = MutableStateFlow<List<RussianApp>>(emptyList())
    val russianApps: StateFlow<List<RussianApp>> = _russianApps.asStateFlow()

    private val _allInstalledApps = MutableStateFlow<List<InstalledAppInfo>>(emptyList())
    val allInstalledApps: StateFlow<List<InstalledAppInfo>> = _allInstalledApps.asStateFlow()

    private val _isLoadingInstalledApps = MutableStateFlow(false)
    val isLoadingInstalledApps: StateFlow<Boolean> = _isLoadingInstalledApps.asStateFlow()

    private val _domainRules = MutableStateFlow(RuBypassEngine.defaultDomainRules)
    val domainRules: StateFlow<List<RuDomainRule>> = _domainRules.asStateFlow()

    private val _watchdogSettings = MutableStateFlow(SubscriptionParser.loadWatchdogSettings(application))
    val watchdogSettings: StateFlow<WatchdogSettings> = _watchdogSettings.asStateFlow()

    private val _isPinging = MutableStateFlow(false)
    val isPinging: StateFlow<Boolean> = _isPinging.asStateFlow()

    private val _pingingServerId = MutableStateFlow<String?>(null)
    val pingingServerId: StateFlow<String?> = _pingingServerId.asStateFlow()

    private val _pingSummary = MutableStateFlow<String?>(null)
    val pingSummary: StateFlow<String?> = _pingSummary.asStateFlow()

    private val _importStatus = MutableStateFlow<String?>(null)
    val importStatus: StateFlow<String?> = _importStatus.asStateFlow()

    private val _isImporting = MutableStateFlow(false)
    val isImporting: StateFlow<Boolean> = _isImporting.asStateFlow()

    private val _appUpdateState = MutableStateFlow(
        AppUpdateState(
            githubRepo = AppUpdateManager.getConfiguredRepo(application),
            currentVersionName = BuildConfig.VERSION_NAME,
            currentVersionCode = BuildConfig.VERSION_CODE,
            lastCheckedAtMillis = AppUpdateManager.getLastCheckMillis(application).takeIf { it > 0L }
        )
    )
    val appUpdateState: StateFlow<AppUpdateState> = _appUpdateState.asStateFlow()

    private var pingJob: Job? = null
    private var updateJob: Job? = null

    init {
        DiagnosticLogger.init(application)
        val savedRegular = SubscriptionParser.loadServers(application)
            .filterNot { VpnRuntimeState.isEmergencyProtocol(it.protocol) }
        val savedGroups = SubscriptionParser.loadGroups(application)
        val ensuredGroups = SubscriptionParser.ensureGroupsForServers(savedGroups, savedRegular)
        val (syncedGroups, syncedRegular) = applyExperimentalFreeServers(
            groups = ensuredGroups,
            regularServers = savedRegular,
            settings = _watchdogSettings.value
        )
        if (syncedGroups != savedGroups) {
            SubscriptionParser.saveGroups(application, syncedGroups)
        }
        _configGroups.value = syncedGroups

        val loadedServers = applyByeDpiPinning(syncedRegular, _watchdogSettings.value)
        if (syncedRegular != savedRegular) {
            SubscriptionParser.saveServers(application, loadedServers)
        }
        _servers.value = loadedServers
        VpnRuntimeState.serverPool = loadedServers
        if (VpnRuntimeState.activeServer.value == null && loadedServers.isNotEmpty()) {
            val savedActiveId = SubscriptionParser.loadActiveServerId(application)
            val restored = savedActiveId?.let { id -> loadedServers.firstOrNull { it.id == id } }
                ?: VpnRuntimeState.selectPreferredInitialServer(loadedServers)
            VpnRuntimeState.setActiveServer(restored)
        }
        refreshSelfCheck()
        rescanRussianApps()
        syncRuntimeConfig()
        maybeAutoCheckForUpdates()
    }

    private fun applyExperimentalFreeServers(
        groups: List<ConfigGroup>,
        regularServers: List<VpnServer>,
        settings: WatchdogSettings = _watchdogSettings.value
    ): Pair<List<ConfigGroup>, List<VpnServer>> {
        val enabled = settings.experimentalFeaturesEnabled && settings.freeExperimentalServersEnabled
        val cleanedGroups = groups.filterNot { it.id == ExperimentalFreeServers.FREE_GROUP_ID }
        val cleanedServers = regularServers.filterNot { it.groupId == ExperimentalFreeServers.FREE_GROUP_ID }
        if (!enabled) {
            return cleanedGroups to cleanedServers
        }
        val freeGroup = ExperimentalFreeServers.buildGroup()
        val freeServers = ExperimentalFreeServers.buildServers(regularServers)
        return (cleanedGroups + freeGroup) to (cleanedServers + freeServers)
    }

    private fun applyByeDpiPinning(
        list: List<VpnServer>,
        settings: WatchdogSettings = _watchdogSettings.value
    ): List<VpnServer> {
        val pinnedEmergency = VpnRuntimeState.buildPinnedEmergencyServers(settings, list)
        val regular = list.filterNot {
            VpnRuntimeState.isEmergencyProtocol(it.protocol) ||
                it.id == ByeDpiCoreBridge.BYEDPI_SERVER_ID ||
                it.id == TgWsProxyBridge.TG_WS_SERVER_ID
        }
        return pinnedEmergency + regular
    }

    private fun loadThemeMode(): ThemeMode {
        val name = prefs.getString("theme_mode", ThemeMode.AMOLED.name) ?: ThemeMode.AMOLED.name
        return runCatching { ThemeMode.valueOf(name) }.getOrDefault(ThemeMode.AMOLED)
    }

    fun setThemeMode(mode: ThemeMode) {
        _themeMode.value = mode
        prefs.edit().putString("theme_mode", mode.name).apply()
    }

    fun setDynamicColor(enabled: Boolean) {
        _dynamicColor.value = enabled
        prefs.edit().putBoolean("dynamic_color", enabled).apply()
    }

    fun refreshSelfCheck() {
        viewModelScope.launch(Dispatchers.IO) {
            val result = XrayCoreBridge.runSelfCheck(getApplication())
            _selfCheck.value = result
            DiagnosticLogger.info(
                LogCategory.SYSTEM,
                "Self-check: API ${result.apiLevel}, libv2ray=${result.libv2rayPresent} (${result.libv2rayVersion}), geoip=${result.geoipReady}, geosite=${result.geositeReady}"
            )
        }
    }

    fun copyDiagnosticReport(): Boolean {
        val ctx = getApplication<Application>()
        val check = _selfCheck.value ?: XrayCoreBridge.runSelfCheck(ctx)
        val report = DiagnosticLogger.buildShareableReport(
            context = ctx,
            selfCheck = check,
            activeConfigPreview = XrayCoreBridge.getLastConfigJson()
        )
        return runCatching {
            val clipboard = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            clipboard.setPrimaryClip(ClipData.newPlainText("Экстремистов.net Diagnostic Report", report))
            true
        }.onFailure { err ->
            DiagnosticLogger.error(LogCategory.SYSTEM, "Не удалось скопировать отчёт в буфер", err)
        }.getOrDefault(false)
    }

    fun shareDiagnosticLogFile(activityContext: Context) {
        val ctx = getApplication<Application>()
        val file = DiagnosticLogger.getLogFile()
        val check = _selfCheck.value ?: XrayCoreBridge.runSelfCheck(ctx)
        val reportText = DiagnosticLogger.buildShareableReport(
            context = ctx,
            selfCheck = check,
            activeConfigPreview = XrayCoreBridge.getLastConfigJson()
        )

        runCatching {
            if (file != null && file.exists()) {
                val uri = FileProvider.getUriForFile(ctx, "${ctx.packageName}.fileprovider", file)
                val sendIntent = Intent(Intent.ACTION_SEND).apply {
                    type = "text/plain"
                    putExtra(Intent.EXTRA_SUBJECT, "Экстремистов.net — отчёт об ошибках")
                    putExtra(Intent.EXTRA_TEXT, reportText)
                    putExtra(Intent.EXTRA_STREAM, uri)
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
                activityContext.startActivity(Intent.createChooser(sendIntent, "Отправить лог диагностики"))
            } else {
                val sendIntent = Intent(Intent.ACTION_SEND).apply {
                    type = "text/plain"
                    putExtra(Intent.EXTRA_SUBJECT, "Экстремистов.net — отчёт об ошибках")
                    putExtra(Intent.EXTRA_TEXT, reportText)
                }
                activityContext.startActivity(Intent.createChooser(sendIntent, "Отправить лог диагностики"))
            }
        }.onFailure { err ->
            DiagnosticLogger.error(LogCategory.SYSTEM, "Ошибка отправки файла логов", err)
        }
    }

    fun clearDiagnosticLogs() {
        DiagnosticLogger.clearLogs()
        VpnRuntimeState.clearLogs()
        refreshSelfCheck()
    }

    fun exportAllConfigsToClipboard(): Int {
        val uris = _servers.value
            .filterNot { VpnRuntimeState.isEmergencyProtocol(it.protocol) }
            .map { SubscriptionParser.normalizeRawUri(it.rawUri) }
            .filter { it.isNotEmpty() }
            .distinct()
        if (uris.isEmpty()) return 0
        val ctx = getApplication<Application>()
        return runCatching {
            val clipboard = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            clipboard.setPrimaryClip(ClipData.newPlainText("Экстремистов.net Configs", uris.joinToString("\n")))
            DiagnosticLogger.info(LogCategory.IMPORT, "Экспорт всех конфигов в буфер обмена: ${uris.size} шт.")
            uris.size
        }.onFailure { err ->
            DiagnosticLogger.error(LogCategory.IMPORT, "Ошибка экспорта конфигов в буфер", err)
        }.getOrDefault(0)
    }

    private fun sanitizeFileSlug(raw: String, fallback: String): String {
        val cleaned = raw.lowercase(Locale.US)
            .replace(Regex("[^a-z0-9а-яё_-]+"), "_")
            .trim('_')
            .take(36)
        return cleaned.ifBlank { fallback }
    }

    private fun saveUrisToDownloadsTxt(
        fileNamePrefix: String,
        uris: List<String>,
        successSummary: String,
        onResult: (Boolean, String) -> Unit
    ) {
        if (uris.isEmpty()) {
            onResult(false, "Нет конфигов для сохранения в файл")
            return
        }

        val ctx = getApplication<Application>()
        viewModelScope.launch(Dispatchers.IO) {
            val timestamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
            val fileName = "${fileNamePrefix}_$timestamp.txt"
            val payloadBytes = (uris.joinToString("\n") + "\n").toByteArray(Charsets.UTF_8)

            val savedResult = runCatching {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    val resolver = ctx.contentResolver
                    val values = ContentValues().apply {
                        put(MediaStore.Downloads.DISPLAY_NAME, fileName)
                        put(MediaStore.Downloads.MIME_TYPE, "text/plain")
                        put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS)
                        put(MediaStore.Downloads.IS_PENDING, 1)
                    }
                    val itemUri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                        ?: error("Не удалось создать файл в папке Загрузки")
                    resolver.openOutputStream(itemUri)?.use { out ->
                        out.write(payloadBytes)
                        out.flush()
                    } ?: error("Не удалось открыть поток записи файла")

                    val completeValues = ContentValues().apply {
                        put(MediaStore.Downloads.IS_PENDING, 0)
                    }
                    resolver.update(itemUri, completeValues, null, null)
                } else {
                    @Suppress("DEPRECATION")
                    val downloadsDir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
                        .apply { mkdirs() }
                    File(downloadsDir, fileName).writeBytes(payloadBytes)
                }
                fileName
            }

            launch(Dispatchers.Main) {
                savedResult.onSuccess { savedName ->
                    val msg = "$successSummary в Загрузки/$savedName"
                    DiagnosticLogger.info(LogCategory.IMPORT, msg)
                    onResult(true, msg)
                }.onFailure { err ->
                    val msg = "Ошибка сохранения .txt в Загрузки: ${err.message}"
                    DiagnosticLogger.error(LogCategory.IMPORT, msg, err)
                    onResult(false, msg)
                }
            }
        }
    }

    /**
     * Saves all regular VPN configs into a `.txt` file directly inside the device's public `Downloads`
     * folder using Android `MediaStore.Downloads` (no legacy storage permission required on Android 10–17).
     */
    fun exportAllConfigsToDownloadsTxt(onResult: (Boolean, String) -> Unit) {
        val uris = _servers.value
            .filterNot { VpnRuntimeState.isEmergencyProtocol(it.protocol) }
            .map { SubscriptionParser.normalizeRawUri(it.rawUri) }
            .filter { it.isNotEmpty() }
            .distinct()
        saveUrisToDownloadsTxt(
            fileNamePrefix = "ekstremistov_configs_${uris.size}",
            uris = uris,
            successSummary = "Сохранено ${uris.size} конфигов",
            onResult = onResult
        )
    }

    fun exportGroupConfigsToClipboard(groupId: String): Int {
        val uris = _servers.value
            .filter { !VpnRuntimeState.isEmergencyProtocol(it.protocol) && it.groupId == groupId }
            .map { SubscriptionParser.normalizeRawUri(it.rawUri) }
            .filter { it.isNotEmpty() }
            .distinct()
        if (uris.isEmpty()) return 0
        val ctx = getApplication<Application>()
        return runCatching {
            val clipboard = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            clipboard.setPrimaryClip(ClipData.newPlainText("Экстремистов.net Group Configs", uris.joinToString("\n")))
            DiagnosticLogger.info(LogCategory.IMPORT, "Экспорт группы в буфер обмена: ${uris.size} шт.")
            uris.size
        }.onFailure { err ->
            DiagnosticLogger.error(LogCategory.IMPORT, "Ошибка экспорта группы в буфер", err)
        }.getOrDefault(0)
    }

    fun exportGroupConfigsToDownloadsTxt(groupId: String, onResult: (Boolean, String) -> Unit) {
        val group = _configGroups.value.firstOrNull { it.id == groupId }
        val uris = _servers.value
            .filter { !VpnRuntimeState.isEmergencyProtocol(it.protocol) && it.groupId == groupId }
            .map { SubscriptionParser.normalizeRawUri(it.rawUri) }
            .filter { it.isNotEmpty() }
            .distinct()
        val groupLabel = group?.profileTitle?.takeIf { it.isNotBlank() } ?: group?.name ?: "group"
        val slug = sanitizeFileSlug(groupLabel, "group")
        saveUrisToDownloadsTxt(
            fileNamePrefix = "ekstremistov_${slug}_${uris.size}",
            uris = uris,
            successSummary = "Сохранено ${uris.size} конфигов группы",
            onResult = onResult
        )
    }

    fun exportSingleConfigToClipboard(server: VpnServer): Boolean {
        if (VpnRuntimeState.isEmergencyProtocol(server.protocol)) return false
        val uri = SubscriptionParser.normalizeRawUri(server.rawUri)
        if (uri.isEmpty()) return false
        val ctx = getApplication<Application>()
        return runCatching {
            val clipboard = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            clipboard.setPrimaryClip(ClipData.newPlainText("Экстремистов.net · ${server.name}", uri))
            DiagnosticLogger.info(LogCategory.IMPORT, "Скопирован конфиг «${server.name}» в буфер обмена")
            true
        }.onFailure { err ->
            DiagnosticLogger.error(LogCategory.IMPORT, "Ошибка копирования конфига «${server.name}»", err)
        }.getOrDefault(false)
    }

    fun exportSingleConfigToDownloadsTxt(server: VpnServer, onResult: (Boolean, String) -> Unit) {
        if (VpnRuntimeState.isEmergencyProtocol(server.protocol)) {
            onResult(false, "Экстренный модуль не имеет URI для экспорта")
            return
        }
        val uri = SubscriptionParser.normalizeRawUri(server.rawUri)
        if (uri.isEmpty()) {
            onResult(false, "У этого конфига отсутствует строка для экспорта")
            return
        }
        val slug = sanitizeFileSlug(server.name, "config")
        saveUrisToDownloadsTxt(
            fileNamePrefix = "ekstremistov_$slug",
            uris = listOf(uri),
            successSummary = "Конфиг «${server.name}» сохранён",
            onResult = onResult
        )
    }

    fun deleteAllConfigs() {
        val active = VpnRuntimeState.activeServer.value
        val activeIsRegular = active != null && !VpnRuntimeState.isEmergencyProtocol(active.protocol)
        if (activeIsRegular && (connectionState.value == ConnectionState.CONNECTED ||
                connectionState.value == ConnectionState.CONNECTING ||
                connectionState.value == ConnectionState.SWITCHING)
        ) {
            stopVpnService()
        }
        if (_watchdogSettings.value.freeExperimentalServersEnabled) {
            val updatedSettings = _watchdogSettings.value.copy(freeExperimentalServersEnabled = false)
            _watchdogSettings.value = updatedSettings
            SubscriptionParser.saveWatchdogSettings(getApplication(), updatedSettings)
        }
        val onlyEmergency = applyByeDpiPinning(emptyList(), _watchdogSettings.value)
        _servers.value = onlyEmergency
        _configGroups.value = emptyList()
        VpnRuntimeState.serverPool = onlyEmergency
        SubscriptionParser.saveServers(getApplication(), onlyEmergency)
        SubscriptionParser.saveGroups(getApplication(), emptyList())
        if (activeIsRegular) {
            val next = onlyEmergency.firstOrNull()
            VpnRuntimeState.setActiveServer(next)
            SubscriptionParser.saveActiveServerId(getApplication(), next?.id)
        }
        _pingSummary.value = null
        DiagnosticLogger.info(LogCategory.IMPORT, "Все подписки и конфиги удалены пользователем")
    }

    fun deleteGroup(groupId: String) {
        val targetGroup = _configGroups.value.firstOrNull { it.id == groupId }
        val active = VpnRuntimeState.activeServer.value
        val activeInGroup = active != null &&
            !VpnRuntimeState.isEmergencyProtocol(active.protocol) &&
            active.groupId == groupId
        if (activeInGroup && (connectionState.value == ConnectionState.CONNECTED ||
                connectionState.value == ConnectionState.CONNECTING ||
                connectionState.value == ConnectionState.SWITCHING)
        ) {
            stopVpnService()
        }
        if (groupId == ExperimentalFreeServers.FREE_GROUP_ID && _watchdogSettings.value.freeExperimentalServersEnabled) {
            val updatedSettings = _watchdogSettings.value.copy(freeExperimentalServersEnabled = false)
            _watchdogSettings.value = updatedSettings
            SubscriptionParser.saveWatchdogSettings(getApplication(), updatedSettings)
        }

        val updatedGroups = _configGroups.value.filterNot { it.id == groupId }
        val remainingRegular = _servers.value.filter {
            !VpnRuntimeState.isEmergencyProtocol(it.protocol) && it.groupId != groupId
        }
        val updatedServers = applyByeDpiPinning(remainingRegular, _watchdogSettings.value)
        _configGroups.value = updatedGroups
        _servers.value = updatedServers
        VpnRuntimeState.serverPool = updatedServers
        SubscriptionParser.saveGroups(getApplication(), updatedGroups)
        SubscriptionParser.saveServers(getApplication(), updatedServers)

        if (activeInGroup) {
            val next = VpnRuntimeState.selectPreferredInitialServer(updatedServers)
            VpnRuntimeState.setActiveServer(next)
            SubscriptionParser.saveActiveServerId(getApplication(), next?.id)
        }
        DiagnosticLogger.info(
            LogCategory.IMPORT,
            "Удалена группа «${targetGroup?.profileTitle ?: targetGroup?.name ?: groupId}»"
        )
    }

    fun refreshSubscription(groupId: String, onMessage: (String) -> Unit = {}) {
        val group = _configGroups.value.firstOrNull { it.id == groupId && it.isSubscription } ?: return
        val url = group.url?.trim().orEmpty()
        if (url.isEmpty()) {
            onMessage("У этой подписки отсутствует URL для обновления")
            return
        }
        if (_refreshingGroupId.value != null) return

        viewModelScope.launch {
            _refreshingGroupId.value = groupId
            try {
                val msg = refreshSingleSubscriptionInternal(group, url)
                onMessage(msg)
            } finally {
                _refreshingGroupId.value = null
            }
        }
    }

    fun refreshAllSubscriptions(onMessage: (String) -> Unit = {}) {
        val subs = _configGroups.value.filter { it.isSubscription && !it.url.isNullOrBlank() }
        if (subs.isEmpty()) {
            onMessage("Нет добавленных подписок для обновления")
            return
        }
        if (_refreshingGroupId.value != null) return

        viewModelScope.launch {
            var okCount = 0
            var totalServers = 0
            for (sub in subs) {
                val url = sub.url?.trim().orEmpty()
                if (url.isEmpty()) continue
                _refreshingGroupId.value = sub.id
                val result = refreshSingleSubscriptionInternal(sub, url)
                if (!result.startsWith("Ошибка")) {
                    okCount++
                    totalServers += _servers.value.count { it.groupId == sub.id }
                }
            }
            _refreshingGroupId.value = null
            onMessage("Обновлено подписок: $okCount из ${subs.size} (серверов: $totalServers)")
        }
    }

    private suspend fun refreshSingleSubscriptionInternal(group: ConfigGroup, url: String): String {
        val fetchResult = SubscriptionParser.fetchSubscriptionUrl(url)
        return fetchResult.fold(
            onSuccess = { fetched ->
                val resolvedTitle = fetched.profileTitle ?: group.profileTitle
                val updatedGroup = group.copy(
                    name = resolvedTitle ?: group.name,
                    profileTitle = resolvedTitle,
                    uploadBytes = fetched.uploadBytes ?: group.uploadBytes,
                    downloadBytes = fetched.downloadBytes ?: group.downloadBytes,
                    totalBytes = fetched.totalBytes ?: group.totalBytes,
                    expireEpochSec = fetched.expireEpochSec ?: group.expireEpochSec,
                    profileUpdateIntervalHours = fetched.profileUpdateIntervalHours ?: group.profileUpdateIntervalHours,
                    supportUrl = fetched.supportUrl ?: group.supportUrl,
                    webPageUrl = fetched.webPageUrl ?: group.webPageUrl,
                    announceText = fetched.announceText ?: group.announceText,
                    lastUpdatedMillis = System.currentTimeMillis()
                )
                val parsedFresh = SubscriptionParser.parseSubscriptionPayload(
                    rawText = fetched.body,
                    subscriptionName = updatedGroup.profileTitle ?: updatedGroup.name,
                    groupId = group.id
                )
                if (parsedFresh.isEmpty()) {
                    return@fold "Ошибка: подписка «${group.name}» вернула 0 рабочих конфигов"
                }

                // Reconcile without duplicates: preserve server IDs and ping metrics for unchanged endpoints
                val oldByUri = _servers.value
                    .filter { !VpnRuntimeState.isEmergencyProtocol(it.protocol) && it.groupId == group.id }
                    .associateBy { SubscriptionParser.canonicalEndpointKey(it.rawUri) }

                val reconciled = parsedFresh.map { fresh ->
                    val prev = oldByUri[SubscriptionParser.canonicalEndpointKey(fresh.rawUri)]
                    if (prev != null) {
                        fresh.copy(
                            id = prev.id,
                            latencyMs = prev.latencyMs,
                            status = prev.status,
                            telegramOk = prev.telegramOk,
                            googleOk = prev.googleOk
                        )
                    } else {
                        fresh
                    }
                }

                // Replace ONLY servers belonging to this subscription group (no duplicate accumulation!)
                val otherRegular = _servers.value.filter {
                    !VpnRuntimeState.isEmergencyProtocol(it.protocol) && it.groupId != group.id
                }
                val mergedServers = applyByeDpiPinning(reconciled + otherRegular, _watchdogSettings.value)
                val updatedGroups = _configGroups.value.map { if (it.id == group.id) updatedGroup else it }

                _configGroups.value = updatedGroups
                _servers.value = mergedServers
                VpnRuntimeState.serverPool = mergedServers
                SubscriptionParser.saveGroups(getApplication(), updatedGroups)
                SubscriptionParser.saveServers(getApplication(), mergedServers)

                val currentActive = VpnRuntimeState.activeServer.value
                if (currentActive != null && currentActive.groupId == group.id) {
                    val kept = reconciled.firstOrNull { it.id == currentActive.id } ?: reconciled.firstOrNull()
                    if (kept != null) {
                        VpnRuntimeState.setActiveServer(kept)
                        SubscriptionParser.saveActiveServerId(getApplication(), kept.id)
                    }
                }

                val summary = "Подписка «${updatedGroup.name}» обновлена без дубликатов: ${reconciled.size} серверов"
                VpnRuntimeState.addLog("success", summary)
                summary
            },
            onFailure = { err ->
                "Ошибка обновления «${group.name}»: ${err.message ?: "сбой сети"}"
            }
        )
    }

    fun rescanRussianApps() {
        viewModelScope.launch(Dispatchers.IO) {
            val scanned = RuBypassEngine.scanInstalledRussianApps(getApplication())
            _russianApps.value = scanned
            val bypassedCount = scanned.count { it.bypassVpn }
            DiagnosticLogger.info(
                LogCategory.BYPASS,
                "Скан установленных приложений (РФ + Android Auto + свои): найдено ${scanned.size}, в обходе VPN: $bypassedCount"
            )
            syncRuntimeConfig()
        }
    }

    fun loadAllInstalledApps() {
        viewModelScope.launch(Dispatchers.IO) {
            _isLoadingInstalledApps.value = true
            val all = RuBypassEngine.scanAllInstalledApps(getApplication())
            _allInstalledApps.value = all
            _isLoadingInstalledApps.value = false
        }
    }

    fun addCustomBypassApp(app: InstalledAppInfo) {
        viewModelScope.launch(Dispatchers.IO) {
            RuBypassEngine.addCustomBypassPackage(getApplication(), app.packageName)
            DiagnosticLogger.info(
                LogCategory.BYPASS,
                "Добавлено пользовательское приложение в обход VPN: ${app.appName} (${app.packageName})"
            )
            val refreshed = RuBypassEngine.scanInstalledRussianApps(getApplication())
            _russianApps.value = refreshed
            syncRuntimeConfig()
        }
    }

    fun removeCustomBypassApp(packageName: String) {
        viewModelScope.launch(Dispatchers.IO) {
            RuBypassEngine.removeCustomBypassPackage(getApplication(), packageName)
            DiagnosticLogger.info(
                LogCategory.BYPASS,
                "Удалено пользовательское приложение из обхода VPN: $packageName"
            )
            val refreshed = RuBypassEngine.scanInstalledRussianApps(getApplication())
            _russianApps.value = refreshed
            syncRuntimeConfig()
        }
    }

    fun toggleRussianAppBypass(packageName: String) {
        val current = _russianApps.value.firstOrNull { it.packageName == packageName } ?: return
        val nextEnabled = !current.bypassVpn
        RuBypassEngine.setPackageBypassEnabled(getApplication(), packageName, nextEnabled)
        _russianApps.value = _russianApps.value.map {
            if (it.packageName == packageName) it.copy(bypassVpn = nextEnabled) else it
        }
        syncRuntimeConfig()
    }

    fun toggleDomainRule(ruleId: String) {
        _domainRules.value = _domainRules.value.map {
            if (it.id == ruleId) it.copy(enabled = !it.enabled) else it
        }
        syncRuntimeConfig()
    }

    fun addCustomDomainRule(domain: String) {
        val clean = domain.trim().lowercase()
            .removePrefix("https://")
            .removePrefix("http://")
            .substringBefore("/")
        if (clean.isEmpty()) return
        val newRule = RuDomainRule(
            id = "custom-$clean",
            pattern = clean,
            type = if (clean.startsWith(".")) "tld" else "domain",
            description = "Пользовательское правило обхода РФ",
            enabled = true
        )
        _domainRules.value = listOf(newRule) + _domainRules.value
        syncRuntimeConfig()
    }

    fun updateWatchdogSettings(settings: WatchdogSettings) {
        val prev = _watchdogSettings.value
        val sanitized = settings.copy(
            pingMaxResponseMs = settings.pingMaxResponseMs.coerceIn(30, 1500),
            autoReconnectIntervalMinutes = settings.autoReconnectIntervalMinutes.coerceIn(5, 120),
            pauseDurationMinutes = settings.pauseDurationMinutes.coerceIn(1, 720),
            byeDpiCmdArgs = settings.byeDpiCmdArgs.trim().ifBlank { ByeDpiCoreBridge.DEFAULT_ARGS },
            tgWsCustomCfDomain = settings.tgWsCustomCfDomain.trim()
                .lowercase()
                .removePrefix("https://")
                .removePrefix("http://")
                .removePrefix("wss://")
                .substringBefore("/")
                .trim('.')
        )
        val wasByeDpiActive = prev.experimentalFeaturesEnabled && prev.byeDpiEmergencyEnabled
        val isByeDpiActive = sanitized.experimentalFeaturesEnabled && sanitized.byeDpiEmergencyEnabled
        val wasTgWsActive = prev.experimentalFeaturesEnabled && prev.tgWsProxyEnabled
        val isTgWsActive = sanitized.experimentalFeaturesEnabled && sanitized.tgWsProxyEnabled
        val wasFreeServersActive = prev.experimentalFeaturesEnabled && prev.freeExperimentalServersEnabled
        val isFreeServersActive = sanitized.experimentalFeaturesEnabled && sanitized.freeExperimentalServersEnabled

        _watchdogSettings.value = sanitized
        SubscriptionParser.saveWatchdogSettings(getApplication(), sanitized)

        val currentRegular = _servers.value.filterNot { VpnRuntimeState.isEmergencyProtocol(it.protocol) }
        val (syncedGroups, syncedRegular) = applyExperimentalFreeServers(
            groups = _configGroups.value,
            regularServers = currentRegular,
            settings = sanitized
        )
        val pinnedServers = applyByeDpiPinning(syncedRegular, sanitized)
        _configGroups.value = syncedGroups
        _servers.value = pinnedServers
        VpnRuntimeState.serverPool = pinnedServers
        if (wasFreeServersActive != isFreeServersActive) {
            SubscriptionParser.saveGroups(getApplication(), syncedGroups)
            SubscriptionParser.saveServers(getApplication(), pinnedServers)
            DiagnosticLogger.info(
                LogCategory.IMPORT,
                if (isFreeServersActive) {
                    "Включены экспериментальные бесплатные серверы (${ExperimentalFreeServers.RAW_URIS.size} шт., без гарантий безопасности/скорости)"
                } else {
                    "Экспериментальные бесплатные серверы отключены и удалены из списка"
                }
            )
        }

        val currentActive = VpnRuntimeState.activeServer.value
        val activeDisabled = (currentActive?.protocol == VpnProtocol.BYEDPI && !isByeDpiActive) ||
            (currentActive?.protocol == VpnProtocol.TG_WS_PROXY && !isTgWsActive) ||
            (currentActive?.groupId == ExperimentalFreeServers.FREE_GROUP_ID && !isFreeServersActive)

        if (activeDisabled) {
            val state = connectionState.value
            if (state == ConnectionState.CONNECTED || state == ConnectionState.CONNECTING || state == ConnectionState.SWITCHING) {
                stopVpnService()
            }
            val next = VpnRuntimeState.selectPreferredInitialServer(pinnedServers, sanitized.deprioritizeRussiaInFailover)
            VpnRuntimeState.setActiveServer(next)
            SubscriptionParser.saveActiveServerId(getApplication(), next?.id)
        } else if (currentActive == null && pinnedServers.isNotEmpty()) {
            val next = VpnRuntimeState.selectPreferredInitialServer(pinnedServers, sanitized.deprioritizeRussiaInFailover)
            VpnRuntimeState.setActiveServer(next)
            SubscriptionParser.saveActiveServerId(getApplication(), next?.id)
        } else if (
            currentActive?.protocol == VpnProtocol.BYEDPI &&
            isByeDpiActive &&
            prev.byeDpiCmdArgs != sanitized.byeDpiCmdArgs
        ) {
            val updatedByeDpi = pinnedServers.firstOrNull { it.protocol == VpnProtocol.BYEDPI }
            if (updatedByeDpi != null) {
                VpnRuntimeState.setActiveServer(updatedByeDpi)
                if (connectionState.value == ConnectionState.CONNECTED) {
                    startVpnService()
                }
            }
        } else if (
            currentActive?.protocol == VpnProtocol.TG_WS_PROXY &&
            isTgWsActive &&
            prev.tgWsCustomCfDomain != sanitized.tgWsCustomCfDomain
        ) {
            val updatedTgWs = pinnedServers.firstOrNull { it.protocol == VpnProtocol.TG_WS_PROXY }
            if (updatedTgWs != null) {
                VpnRuntimeState.setActiveServer(updatedTgWs)
                if (connectionState.value == ConnectionState.CONNECTED) {
                    startVpnService()
                }
            }
        }

        if (wasByeDpiActive != isByeDpiActive) {
            DiagnosticLogger.info(
                LogCategory.BYEDPI,
                if (isByeDpiActive) {
                    "Экстренный режим ByeDPI включён (закреплён выше всех серверов · 0% в фоне)"
                } else {
                    "Экстренный режим ByeDPI отключён"
                }
            )
        }
        if (wasTgWsActive != isTgWsActive) {
            DiagnosticLogger.info(
                LogCategory.TG_WS,
                if (isTgWsActive) {
                    "Экстренный обход Telegram (TG WS Proxy) включён (закреплён вверху · 0% в фоне)"
                } else {
                    "Экстренный обход Telegram (TG WS Proxy) отключён"
                }
            )
        }
        if (prev.emergencyFallbackPriority != sanitized.emergencyFallbackPriority) {
            DiagnosticLogger.info(
                LogCategory.WATCHDOG,
                "Приоритет экстренного автовыбора при сбое VPN: ${sanitized.emergencyFallbackPriority.label}"
            )
        }

        if (!sanitized.autoReconnectOnError) {
            VpnAutoReconnectScheduler.cancel(getApplication())
        } else if (
            connectionState.value == ConnectionState.FAILED_CUTOFF &&
            (prev.autoReconnectOnError != sanitized.autoReconnectOnError ||
                prev.autoReconnectIntervalMinutes != sanitized.autoReconnectIntervalMinutes)
        ) {
            VpnAutoReconnectScheduler.scheduleAfterError(getApplication(), sanitized)
        }

        syncRuntimeConfig()
        QuickSettingsTileUpdater.requestUpdateAll(getApplication())
        if (connectionState.value == ConnectionState.CONNECTED) {
            val ctx = getApplication<Application>()
            val intent = Intent(ctx, RuFlowVpnService::class.java).apply {
                action = RuFlowVpnService.ACTION_REFRESH_NOTIFICATION
            }
            runCatching { ctx.startService(intent) }
        }
    }

    fun selectServer(server: VpnServer) {
        VpnRuntimeState.setActiveServer(server)
        SubscriptionParser.saveActiveServerId(getApplication(), server.id)
        VpnRuntimeState.setCutoffMessage(null)
        DiagnosticLogger.info(LogCategory.VPN, "Выбран профиль «${server.name}» (${server.protocol.label})")
        if (connectionState.value == ConnectionState.CONNECTED) {
            startVpnService()
        }
    }

    fun deleteServer(serverId: String) {
        if (serverId == ByeDpiCoreBridge.BYEDPI_SERVER_ID || serverId == TgWsProxyBridge.TG_WS_SERVER_ID) return
        val removedServer = _servers.value.firstOrNull { it.id == serverId }
        val updated = applyByeDpiPinning(_servers.value.filterNot { it.id == serverId })
        _servers.value = updated
        VpnRuntimeState.serverPool = updated
        SubscriptionParser.saveServers(getApplication(), updated)

        // Prune empty manual config group automatically (keep subscription groups so user can refresh)
        if (removedServer != null) {
            val group = _configGroups.value.firstOrNull { it.id == removedServer.groupId }
            if (group != null && !group.isSubscription && updated.none { it.groupId == group.id }) {
                val prunedGroups = _configGroups.value.filterNot { it.id == group.id }
                _configGroups.value = prunedGroups
                SubscriptionParser.saveGroups(getApplication(), prunedGroups)
            }
        }

        if (VpnRuntimeState.activeServer.value?.id == serverId) {
            val next = VpnRuntimeState.selectPreferredInitialServer(updated)
            VpnRuntimeState.setActiveServer(next)
            SubscriptionParser.saveActiveServerId(getApplication(), next?.id)
        }
    }

    fun startVpnService() {
        syncRuntimeConfig()
        val ctx = getApplication<Application>()
        val intent = Intent(ctx, RuFlowVpnService::class.java).apply {
            action = RuFlowVpnService.ACTION_START
        }
        runCatching {
            ContextCompat.startForegroundService(ctx, intent)
        }.onFailure { err ->
            DiagnosticLogger.error(LogCategory.VPN, "Не удалось запустить RuFlowVpnService: ${err.message}", err)
        }
    }

    fun stopVpnService() {
        val ctx = getApplication<Application>()
        val intent = Intent(ctx, RuFlowVpnService::class.java).apply {
            action = RuFlowVpnService.ACTION_STOP
        }
        runCatching {
            ctx.startService(intent)
        }.onFailure { err ->
            DiagnosticLogger.error(LogCategory.VPN, "Ошибка остановки RuFlowVpnService: ${err.message}", err)
        }
    }

    fun pauseVpnFor15Minutes() {
        val ctx = getApplication<Application>()
        val intent = Intent(ctx, RuFlowVpnService::class.java).apply {
            action = RuFlowVpnService.ACTION_PAUSE_15M
        }
        runCatching {
            ctx.startService(intent)
        }.onFailure { err ->
            DiagnosticLogger.error(LogCategory.VPN, "Ошибка паузы RuFlowVpnService на 15 мин: ${err.message}", err)
        }
    }

    fun triggerManualFailoverTest() {
        val ctx = getApplication<Application>()
        val intent = Intent(ctx, RuFlowVpnService::class.java).apply {
            action = RuFlowVpnService.ACTION_SWITCH_NEXT
        }
        runCatching { ctx.startService(intent) }
    }

    fun dismissCutoffBanner() {
        VpnRuntimeState.setCutoffMessage(null)
    }

    fun cancelPing() {
        pingJob?.cancel()
        pingJob = null
        _isPinging.value = false
        _pingSummary.value = "Проверка серверов остановлена"
        DiagnosticLogger.info(LogCategory.PING, "Пинг серверов остановлен пользователем")
    }

    fun pingSingleServer(server: VpnServer) {
        if (VpnRuntimeState.isEmergencyProtocol(server.protocol)) {
            _pingSummary.value = "${server.protocol.label} работает локально и не грузит фон; проверка выполняется при включении"
            return
        }
        val ctx = getApplication<Application>()
        // Individual server check via the small button next to a config always uses a fixed 4000 ms limit
        val fixedSingleLimitMs = ServerPinger.SINGLE_SERVER_FIXED_MAX_MS
        viewModelScope.launch {
            _pingingServerId.value = server.id
            if (!ServerPinger.hasRealInternetConnectivity(ctx, forceFresh = true)) {
                _pingSummary.value = "Нет рабочего подключения к интернету — проверка отменена"
                _pingingServerId.value = null
                return@launch
            }
            XrayCoreBridge.ensureCoreEnv(ctx)
            val (tested, errMsg) = ServerPinger.pingSingleServerReal(
                context = ctx,
                server = server,
                maxResponseMs = fixedSingleLimitMs,
                skipConnectivityProbe = true,
                verifyThroughXray = true,
                allowExtendedSingleServerLimit = true
            )
            val updated = applyByeDpiPinning(_servers.value.map { if (it.id == tested.id) tested else it })
            _servers.value = updated
            VpnRuntimeState.serverPool = updated
            SubscriptionParser.saveServers(ctx, updated)
            if (VpnRuntimeState.activeServer.value?.id == tested.id) {
                VpnRuntimeState.setActiveServer(tested)
            }
            val msg = if (tested.status == ServerStatus.HEALTHY) {
                "«${tested.name}» работает · реальный пинг ${tested.latencyMs} мс (лимит одиночной проверки ≤ $fixedSingleLimitMs мс)"
            } else {
                "«${tested.name}» не прошёл проверку (${errMsg ?: "сбой"})"
            }
            _pingSummary.value = msg
            DiagnosticLogger.info(LogCategory.PING, msg)
            _pingingServerId.value = null
        }
    }

    fun pingAllServers() {
        if (_isPinging.value) {
            cancelPing()
            return
        }
        if (_servers.value.isEmpty()) return

        val regularSnapshot = _servers.value.filterNot { VpnRuntimeState.isEmergencyProtocol(it.protocol) }
        if (regularSnapshot.isEmpty()) {
            _pingSummary.value = "Нет обычных VPN-серверов для пинга (экстренные режимы проверяются при подключении)"
            return
        }

        val ctx = getApplication<Application>()
        val limitMs = _watchdogSettings.value.pingMaxResponseMs.coerceIn(30, 1500)

        pingJob = viewModelScope.launch {
            _isPinging.value = true
            _pingSummary.value = "Проверяю наличие интернета..."
            if (!ServerPinger.hasRealInternetConnectivity(ctx, forceFresh = true)) {
                val offlineMsg = "Нет рабочего подключения к интернету — пинг серверов отменён"
                _pingSummary.value = offlineMsg
                DiagnosticLogger.warn(LogCategory.PING, offlineMsg)
                _isPinging.value = false
                pingJob = null
                return@launch
            }

            _pingSummary.value = "Реальный Xray-пинг (≤ $limitMs мс): 0 из ${regularSnapshot.size}..."
            DiagnosticLogger.info(
                LogCategory.PING,
                "Старт двухэтапного реального Xray-пинга для ${regularSnapshot.size} серверов (порог ≤ $limitMs мс)"
            )
            try {
                val testedRegular = ServerPinger.pingAllServersReal(
                    context = ctx,
                    servers = regularSnapshot,
                    maxResponseMs = limitMs,
                    maxConcurrency = 14,
                    onProgress = { checked, total, healthy ->
                        _pingSummary.value = "Проверено $checked из $total · рабочих (≤ $limitMs мс): $healthy"
                    }
                ).sortedWith(
                    compareBy<VpnServer> { it.status == ServerStatus.FAILED }
                        .thenBy { it.latencyMs ?: Int.MAX_VALUE }
                )
                val finalList = applyByeDpiPinning(testedRegular)
                _servers.value = finalList
                VpnRuntimeState.serverPool = finalList
                SubscriptionParser.saveServers(ctx, finalList)

                val healthy = testedRegular.filter { it.status == ServerStatus.HEALTHY }
                val best = healthy.firstOrNull()?.latencyMs
                val summary = if (healthy.isNotEmpty()) {
                    "Рабочих: ${healthy.size} из ${testedRegular.size} (≤ $limitMs мс) · лучший ${best ?: "—"} мс"
                } else {
                    "Проверено ${testedRegular.size} · рабочих быстрее $limitMs мс не найдено"
                }
                _pingSummary.value = summary
                DiagnosticLogger.info(LogCategory.PING, summary)

                val activeId = VpnRuntimeState.activeServer.value?.id
                if (activeId != null) {
                    finalList.firstOrNull { it.id == activeId }?.let { VpnRuntimeState.setActiveServer(it) }
                } else if (healthy.isNotEmpty()) {
                    VpnRuntimeState.setActiveServer(healthy.first())
                }
            } catch (_: CancellationException) {
                // Handled by cancelPing()
            } finally {
                _isPinging.value = false
                pingJob = null
            }
        }
    }

    fun importFromUrlOrText(input: String, groupName: String, onDone: (String) -> Unit) {
        val trimmed = input.trim()
        if (trimmed.isEmpty()) {
            _importStatus.value = "Вставьте ссылку на подписку или конфиг (vless://, vmess://, trojan://, ss://)"
            return
        }
        val isSubscriptionUrl = (trimmed.startsWith("http://") || trimmed.startsWith("https://")) &&
            !trimmed.contains("\n")

        viewModelScope.launch {
            _isImporting.value = true
            _importStatus.value = null

            if (isSubscriptionUrl) {
                val existingSub = _configGroups.value.firstOrNull {
                    it.isSubscription && it.url?.trim()?.equals(trimmed, ignoreCase = true) == true
                }
                if (existingSub != null) {
                    val msg = refreshSingleSubscriptionInternal(existingSub, trimmed)
                    _isImporting.value = false
                    if (msg.startsWith("Ошибка")) {
                        _importStatus.value = msg
                    } else {
                        onDone(msg)
                    }
                    return@launch
                }

                val fetchResult = SubscriptionParser.fetchSubscriptionUrl(trimmed)
                fetchResult.onSuccess { fetched ->
                    val fallbackHost = runCatching { URL(trimmed).host }.getOrNull().orEmpty().ifBlank { "Подписка" }
                    val finalName = groupName.trim()
                        .ifEmpty { fetched.profileTitle?.trim().orEmpty() }
                        .ifEmpty { fallbackHost }
                    val newGroup = ConfigGroup(
                        id = "sub-${UUID.randomUUID()}",
                        name = finalName,
                        isSubscription = true,
                        url = trimmed,
                        profileTitle = fetched.profileTitle ?: finalName,
                        uploadBytes = fetched.uploadBytes,
                        downloadBytes = fetched.downloadBytes,
                        totalBytes = fetched.totalBytes,
                        expireEpochSec = fetched.expireEpochSec,
                        profileUpdateIntervalHours = fetched.profileUpdateIntervalHours,
                        supportUrl = fetched.supportUrl,
                        webPageUrl = fetched.webPageUrl,
                        announceText = fetched.announceText,
                        lastUpdatedMillis = System.currentTimeMillis()
                    )
                    val parsed = SubscriptionParser.parseSubscriptionPayload(
                        rawText = fetched.body,
                        subscriptionName = newGroup.profileTitle ?: newGroup.name,
                        groupId = newGroup.id
                    )
                    if (parsed.isEmpty()) {
                        val msg = "В подписке не найдено поддерживаемых конфигов (vless/vmess/trojan/ss/hysteria2/awg)"
                        _importStatus.value = msg
                        DiagnosticLogger.warn(LogCategory.IMPORT, msg)
                    } else {
                        val existingRegular = _servers.value.filterNot { VpnRuntimeState.isEmergencyProtocol(it.protocol) }
                        val mergedServers = applyByeDpiPinning(parsed + existingRegular, _watchdogSettings.value)
                        val updatedGroups = listOf(newGroup) + _configGroups.value
                        _configGroups.value = updatedGroups
                        _servers.value = mergedServers
                        VpnRuntimeState.serverPool = mergedServers
                        SubscriptionParser.saveGroups(getApplication(), updatedGroups)
                        SubscriptionParser.saveServers(getApplication(), mergedServers)
                        if (VpnRuntimeState.activeServer.value == null) {
                            val first = parsed.first()
                            VpnRuntimeState.setActiveServer(first)
                            SubscriptionParser.saveActiveServerId(getApplication(), first.id)
                        }
                        val doneMsg = "Подписка «${newGroup.profileTitle ?: newGroup.name}»: добавлено ${parsed.size} серверов"
                        VpnRuntimeState.addLog("success", doneMsg)
                        _isImporting.value = false
                        onDone(doneMsg)
                        return@launch
                    }
                }.onFailure { err ->
                    _importStatus.value = err.message ?: "Ошибка загрузки подписки"
                }
            } else {
                val targetName = groupName.trim().ifEmpty { "Мои конфиги" }
                val existingGroup = _configGroups.value.firstOrNull {
                    !it.isSubscription && it.name.equals(targetName, ignoreCase = true)
                }
                val targetGroup = existingGroup ?: ConfigGroup(
                    id = "grp-${UUID.randomUUID()}",
                    name = targetName,
                    isSubscription = false,
                    lastUpdatedMillis = System.currentTimeMillis()
                )
                val parsed = SubscriptionParser.parseSubscriptionPayload(
                    rawText = trimmed,
                    subscriptionName = targetGroup.name,
                    groupId = targetGroup.id
                )
                if (parsed.isEmpty()) {
                    val msg = "Не найдено поддерживаемых конфигов (vless/vmess/trojan/ss/hysteria2/awg)"
                    _importStatus.value = msg
                    DiagnosticLogger.warn(LogCategory.IMPORT, msg)
                } else {
                    val existingRegular = _servers.value.filterNot { VpnRuntimeState.isEmergencyProtocol(it.protocol) }
                    val existingUrisInGroup = existingRegular
                        .filter { it.groupId == targetGroup.id }
                        .map { SubscriptionParser.canonicalEndpointKey(it.rawUri) }
                        .toHashSet()
                    val freshUnique = parsed.filter {
                        existingUrisInGroup.add(SubscriptionParser.canonicalEndpointKey(it.rawUri))
                    }
                    val skippedDups = parsed.size - freshUnique.size
                    val updatedGroups = if (existingGroup != null) {
                        _configGroups.value.map {
                            if (it.id == targetGroup.id) it.copy(lastUpdatedMillis = System.currentTimeMillis()) else it
                        }
                    } else {
                        listOf(targetGroup) + _configGroups.value
                    }
                    val mergedServers = applyByeDpiPinning(freshUnique + existingRegular, _watchdogSettings.value)
                    _configGroups.value = updatedGroups
                    _servers.value = mergedServers
                    VpnRuntimeState.serverPool = mergedServers
                    SubscriptionParser.saveGroups(getApplication(), updatedGroups)
                    SubscriptionParser.saveServers(getApplication(), mergedServers)
                    if (VpnRuntimeState.activeServer.value == null && freshUnique.isNotEmpty()) {
                        val first = freshUnique.first()
                        VpnRuntimeState.setActiveServer(first)
                        SubscriptionParser.saveActiveServerId(getApplication(), first.id)
                    }
                    val doneMsg = if (skippedDups > 0) {
                        "Группа «${targetGroup.name}»: добавлено ${freshUnique.size}, пропущено дубликатов: $skippedDups"
                    } else {
                        "Группа «${targetGroup.name}»: добавлено ${freshUnique.size} конфигов"
                    }
                    VpnRuntimeState.addLog("success", doneMsg)
                    _isImporting.value = false
                    onDone(doneMsg)
                    return@launch
                }
            }
            _isImporting.value = false
        }
    }

    fun importFromClipboard(groupName: String, onDone: (String) -> Unit) {
        val ctx = getApplication<Application>()
        val clipboard = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        val clip = clipboard?.primaryClip
        if (clip == null || clip.itemCount == 0) {
            _importStatus.value = "Буфер обмена пуст — сначала скопируйте конфиги или ссылку подписки"
            return
        }
        val sb = StringBuilder()
        for (i in 0 until clip.itemCount) {
            val part = clip.getItemAt(i)?.coerceToText(ctx)?.toString().orEmpty().trim()
            if (part.isNotEmpty()) {
                if (sb.isNotEmpty()) sb.append('\n')
                sb.append(part)
            }
        }
        val fullText = sb.toString().trim()
        if (fullText.isEmpty()) {
            _importStatus.value = "В буфере обмена нет текста"
            return
        }
        importFromUrlOrText(fullText, groupName, onDone)
    }

    fun importFromTxtFile(uri: Uri, groupName: String, onDone: (String) -> Unit) {
        viewModelScope.launch {
            _isImporting.value = true
            _importStatus.value = null
            val readResult = withContext(Dispatchers.IO) {
                runCatching {
                    val ctx = getApplication<Application>()
                    val displayName = resolveDocumentDisplayName(ctx, uri)
                    val maxBytes = 5 * 1024 * 1024
                    val text = ctx.contentResolver.openInputStream(uri)?.use { input ->
                        val buffer = ByteArray(16 * 1024)
                        val out = java.io.ByteArrayOutputStream()
                        var total = 0
                        while (true) {
                            val read = input.read(buffer)
                            if (read <= 0) break
                            total += read
                            if (total > maxBytes) {
                                error("Файл слишком большой (максимум 5 МБ)")
                            }
                            out.write(buffer, 0, read)
                        }
                        out.toString(Charsets.UTF_8.name())
                    } ?: error("Не удалось открыть выбранный файл")
                    val cleanText = text.removePrefix("\uFEFF").trim()
                    val derivedName = displayName
                        ?.substringBeforeLast('.')
                        ?.trim()
                        .orEmpty()
                    cleanText to derivedName
                }
            }
            readResult.onFailure { err ->
                _isImporting.value = false
                val msg = "Ошибка чтения файла: ${err.message ?: err.javaClass.simpleName}"
                _importStatus.value = msg
                DiagnosticLogger.warn(LogCategory.IMPORT, msg)
            }.onSuccess { (cleanText, derivedName) ->
                if (cleanText.isEmpty()) {
                    _isImporting.value = false
                    _importStatus.value = "Выбранный файл пуст"
                    return@onSuccess
                }
                val effectiveGroupName = groupName.trim().ifEmpty { derivedName }
                importFromUrlOrText(cleanText, effectiveGroupName, onDone)
            }
        }
    }

    private fun resolveDocumentDisplayName(context: Context, uri: Uri): String? {
        return runCatching {
            context.contentResolver.query(
                uri,
                arrayOf(OpenableColumns.DISPLAY_NAME),
                null,
                null,
                null
            )?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (idx >= 0) cursor.getString(idx) else null
                } else null
            }
        }.getOrNull() ?: uri.lastPathSegment?.substringAfterLast('/')
    }

    fun clearImportStatus() {
        _importStatus.value = null
    }

    private fun maybeAutoCheckForUpdates() {
        val ctx = getApplication<Application>()
        if (!AppUpdateManager.shouldRunAutoCheck(ctx)) return
        if (!ServerPinger.hasActiveInternet(ctx)) return
        checkForAppUpdates(manual = false)
    }

    fun saveUpdateGithubRepo(rawRepo: String, onDone: (String) -> Unit = {}) {
        val ctx = getApplication<Application>()
        val normalized = AppUpdateManager.saveConfiguredRepo(ctx, rawRepo)
        _appUpdateState.value = _appUpdateState.value.copy(
            githubRepo = normalized,
            errorMessage = null,
            statusMessage = if (AppUpdateManager.isValidRepoSlug(normalized)) {
                "Репозиторий сохранён: $normalized"
            } else {
                "Укажите репозиторий в формате owner/repo"
            }
        )
        if (AppUpdateManager.isValidRepoSlug(normalized)) {
            onDone("Репозиторий GitHub сохранён: $normalized")
        } else {
            onDone("Введите репозиторий в формате owner/repo")
        }
    }

    fun dismissUpdateBanner() {
        _appUpdateState.value = _appUpdateState.value.copy(bannerDismissed = true)
    }

    fun checkForAppUpdates(manual: Boolean = true, onDone: (String) -> Unit = {}) {
        val ctx = getApplication<Application>()
        val repo = _appUpdateState.value.githubRepo.ifBlank { AppUpdateManager.getConfiguredRepo(ctx) }
        if (!AppUpdateManager.isValidRepoSlug(repo)) {
            if (manual) {
                val msg = "Укажите GitHub-репозиторий (owner/repo) в настройках обновлений"
                _appUpdateState.value = _appUpdateState.value.copy(errorMessage = msg, statusMessage = null)
                onDone(msg)
            }
            return
        }
        if (!ServerPinger.hasActiveInternet(ctx)) {
            if (manual) {
                val msg = "Нет подключения к интернету для проверки GitHub Releases"
                _appUpdateState.value = _appUpdateState.value.copy(errorMessage = msg)
                onDone(msg)
            }
            return
        }
        if (_appUpdateState.value.isChecking || _appUpdateState.value.isDownloading) return

        updateJob?.cancel()
        updateJob = viewModelScope.launch {
            _appUpdateState.value = _appUpdateState.value.copy(
                githubRepo = repo,
                isChecking = true,
                errorMessage = null,
                statusMessage = if (manual) "Проверяю GitHub Releases ($repo)..." else null
            )

            val result = AppUpdateManager.checkLatestRelease(repo, BuildConfig.VERSION_NAME)
            val now = System.currentTimeMillis()
            AppUpdateManager.saveLastCheckMillis(ctx, now)

            result.onSuccess { rel ->
                val statusMsg = when {
                    rel.isNewer && rel.apkDownloadUrl != null ->
                        "Доступно обновление ${rel.tagName} (готово к установке)"
                    rel.isNewer ->
                        "Найден релиз ${rel.tagName} (откройте страницу Releases для загрузки)"
                    else ->
                        "Установлена актуальная версия (${BuildConfig.VERSION_NAME}, последний релиз: ${rel.tagName})"
                }
                _appUpdateState.value = _appUpdateState.value.copy(
                    githubRepo = rel.repoSlug,
                    isChecking = false,
                    updateAvailable = rel.isNewer,
                    bannerDismissed = if (rel.isNewer && manual) false else _appUpdateState.value.bannerDismissed,
                    latestTag = rel.tagName,
                    releaseTitle = rel.releaseTitle,
                    releaseNotes = rel.releaseNotes,
                    releasePageUrl = rel.releasePageUrl,
                    apkDownloadUrl = rel.apkDownloadUrl,
                    apkFileName = rel.apkFileName,
                    apkSizeBytes = rel.apkSizeBytes,
                    statusMessage = statusMsg,
                    errorMessage = null,
                    lastCheckedAtMillis = now
                )
                if (manual) onDone(statusMsg)
            }.onFailure { err ->
                val msg = err.message ?: "Ошибка проверки обновлений"
                _appUpdateState.value = _appUpdateState.value.copy(
                    isChecking = false,
                    errorMessage = if (manual) msg else null,
                    statusMessage = null,
                    lastCheckedAtMillis = now
                )
                if (manual) onDone(msg)
            }
        }
    }

    fun downloadAndInstallUpdate(context: Context, onFeedback: (String) -> Unit = {}) {
        val state = _appUpdateState.value
        val existingPath = state.downloadedApkPath
        if (!existingPath.isNullOrBlank()) {
            val file = File(existingPath)
            if (file.exists() && file.length() > 100_000L) {
                installApkFileWithFeedback(context, file, onFeedback)
                return
            }
        }

        val apkUrl = state.apkDownloadUrl
        if (apkUrl.isNullOrBlank()) {
            val releaseUrl = state.releasePageUrl
                ?: state.githubRepo.takeIf { AppUpdateManager.isValidRepoSlug(it) }?.let { "https://github.com/$it/releases" }
            if (!releaseUrl.isNullOrBlank()) {
                AppUpdateManager.openReleasesPage(context, releaseUrl)
                onFeedback("Открыта страница GitHub Releases")
            } else {
                onFeedback("APK-файл не найден в последнем релизе")
            }
            return
        }
        if (state.isDownloading) return

        updateJob?.cancel()
        updateJob = viewModelScope.launch {
            _appUpdateState.value = _appUpdateState.value.copy(
                isDownloading = true,
                downloadProgress = 0,
                errorMessage = null,
                statusMessage = "Скачивание ${state.apkFileName ?: "обновления"}..."
            )
            val downloadResult = AppUpdateManager.downloadReleaseApk(
                context = getApplication(),
                downloadUrl = apkUrl,
                fileName = state.apkFileName,
                onProgress = { pct ->
                    _appUpdateState.value = _appUpdateState.value.copy(
                        downloadProgress = pct,
                        statusMessage = "Скачивание обновления: $pct%"
                    )
                }
            )
            downloadResult.onSuccess { file ->
                _appUpdateState.value = _appUpdateState.value.copy(
                    isDownloading = false,
                    downloadProgress = 100,
                    downloadedApkPath = file.absolutePath,
                    statusMessage = "Обновление загружено (${file.name}). Запуск установки...",
                    errorMessage = null
                )
                installApkFileWithFeedback(context, file, onFeedback)
            }.onFailure { err ->
                val msg = err.message ?: "Не удалось скачать APK"
                _appUpdateState.value = _appUpdateState.value.copy(
                    isDownloading = false,
                    errorMessage = msg,
                    statusMessage = null
                )
                onFeedback(msg)
            }
        }
    }

    private fun installApkFileWithFeedback(context: Context, file: File, onFeedback: (String) -> Unit) {
        when (AppUpdateManager.launchApkInstaller(context, file)) {
            AppUpdateManager.InstallLaunchResult.LAUNCHED_INSTALLER -> {
                val msg = "Открыт системный установщик обновления"
                _appUpdateState.value = _appUpdateState.value.copy(statusMessage = msg, errorMessage = null)
                onFeedback(msg)
            }
            AppUpdateManager.InstallLaunchResult.NEEDS_INSTALL_PERMISSION -> {
                val msg = "Разрешите установку из этого источника в настройках Android и снова нажмите «Установить»"
                _appUpdateState.value = _appUpdateState.value.copy(statusMessage = msg, errorMessage = null)
                onFeedback(msg)
            }
            AppUpdateManager.InstallLaunchResult.FAILED -> {
                val msg = "Не удалось открыть установщик APK"
                _appUpdateState.value = _appUpdateState.value.copy(errorMessage = msg)
                onFeedback(msg)
            }
        }
    }

    fun openReleasesPage(context: Context) {
        val state = _appUpdateState.value
        val url = state.releasePageUrl
            ?: state.githubRepo.takeIf { AppUpdateManager.isValidRepoSlug(it) }?.let { "https://github.com/$it/releases" }
            ?: return
        AppUpdateManager.openReleasesPage(context, url)
    }

    private fun syncRuntimeConfig() {
        VpnRuntimeState.serverPool = _servers.value
        VpnRuntimeState.bypassedPackages = _russianApps.value
            .filter { it.bypassVpn }
            .map { it.packageName }
            .toSet()
        VpnRuntimeState.domainRules = _domainRules.value
        VpnRuntimeState.watchdogSettings = _watchdogSettings.value
    }
}
