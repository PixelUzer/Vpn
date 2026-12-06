package ru.ruflow.v2raytun.ui

import android.app.Application
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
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
import ru.ruflow.v2raytun.core.DiagnosticLogger
import ru.ruflow.v2raytun.core.RuBypassEngine
import ru.ruflow.v2raytun.core.ServerPinger
import ru.ruflow.v2raytun.core.SubscriptionParser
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
import ru.ruflow.v2raytun.vpn.VpnRuntimeState
import ru.ruflow.v2raytun.vpn.XrayCoreBridge

class MainViewModel(application: Application) : AndroidViewModel(application) {

    private val prefs = application.getSharedPreferences("ruflow_ui_prefs", Context.MODE_PRIVATE)

    val connectionState: StateFlow<ConnectionState> = VpnRuntimeState.connectionState
    val activeServer: StateFlow<VpnServer?> = VpnRuntimeState.activeServer
    val cutoffMessage: StateFlow<String?> = VpnRuntimeState.cutoffMessage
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

    private var pingJob: Job? = null

    init {
        DiagnosticLogger.init(application)
        val loadedServers = applyByeDpiPinning(
            SubscriptionParser.loadServers(application),
            _watchdogSettings.value
        )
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
            clipboard.setPrimaryClip(ClipData.newPlainText("экстремистов.net Diagnostic Report", report))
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
                    putExtra(Intent.EXTRA_SUBJECT, "экстремистов.net — отчёт об ошибках")
                    putExtra(Intent.EXTRA_TEXT, reportText)
                    putExtra(Intent.EXTRA_STREAM, uri)
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
                activityContext.startActivity(Intent.createChooser(sendIntent, "Отправить лог диагностики"))
            } else {
                val sendIntent = Intent(Intent.ACTION_SEND).apply {
                    type = "text/plain"
                    putExtra(Intent.EXTRA_SUBJECT, "экстремистов.net — отчёт об ошибках")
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

        _watchdogSettings.value = sanitized
        SubscriptionParser.saveWatchdogSettings(getApplication(), sanitized)

        val pinnedServers = applyByeDpiPinning(_servers.value, sanitized)
        _servers.value = pinnedServers
        VpnRuntimeState.serverPool = pinnedServers

        val currentActive = VpnRuntimeState.activeServer.value
        val activeDisabled = (currentActive?.protocol == VpnProtocol.BYEDPI && !isByeDpiActive) ||
            (currentActive?.protocol == VpnProtocol.TG_WS_PROXY && !isTgWsActive)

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
        val updated = applyByeDpiPinning(_servers.value.filterNot { it.id == serverId })
        _servers.value = updated
        VpnRuntimeState.serverPool = updated
        SubscriptionParser.saveServers(getApplication(), updated)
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
        if (!ServerPinger.hasActiveInternet(ctx)) {
            _pingSummary.value = "Нет подключения к интернету — проверка невозможна"
            return
        }
        viewModelScope.launch {
            _pingingServerId.value = server.id
            val (tested, errMsg) = ServerPinger.pingSingleServerReal(ctx, server)
            val updated = applyByeDpiPinning(_servers.value.map { if (it.id == tested.id) tested else it })
            _servers.value = updated
            VpnRuntimeState.serverPool = updated
            SubscriptionParser.saveServers(ctx, updated)
            if (VpnRuntimeState.activeServer.value?.id == tested.id) {
                VpnRuntimeState.setActiveServer(tested)
            }
            val msg = if (tested.status == ServerStatus.HEALTHY) {
                "«${tested.name}» работает · ${tested.latencyMs} мс (через Xray)"
            } else {
                "«${tested.name}» не отвечает (${errMsg ?: "сбой"})"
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
        if (!ServerPinger.hasActiveInternet(ctx)) {
            val offlineMsg = "Нет подключения к интернету — реальный Xray-пинг отменён"
            _pingSummary.value = offlineMsg
            DiagnosticLogger.warn(LogCategory.PING, offlineMsg)
            return
        }

        pingJob = viewModelScope.launch {
            _isPinging.value = true
            _pingSummary.value = "Реальный Xray-пинг 0 из ${regularSnapshot.size}..."
            DiagnosticLogger.info(
                LogCategory.PING,
                "Старт реального Xray-пинга (measureOutboundDelay) для ${regularSnapshot.size} серверов"
            )
            try {
                val testedRegular = ServerPinger.pingAllServersReal(
                    context = ctx,
                    servers = regularSnapshot,
                    maxConcurrency = 8,
                    onProgress = { checked, total, healthy ->
                        _pingSummary.value = "Проверено $checked из $total · рабочих: $healthy"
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
                    "Рабочих: ${healthy.size} из ${testedRegular.size} · лучший ${best ?: "—"} мс (реальный Xray)"
                } else {
                    "Проверено ${testedRegular.size} · рабочие серверы не найдены"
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

    fun importFromUrlOrText(input: String, subName: String, onDone: () -> Unit) {
        val trimmed = input.trim()
        if (trimmed.isEmpty()) {
            _importStatus.value = "Вставьте ссылку на подписку или конфиг (vless://, vmess://, trojan://, ss://)"
            return
        }
        viewModelScope.launch {
            _isImporting.value = true
            _importStatus.value = null
            val payloadResult = if (
                (trimmed.startsWith("http://") || trimmed.startsWith("https://")) &&
                !trimmed.contains("\n")
            ) {
                SubscriptionParser.fetchSubscriptionUrl(trimmed)
            } else {
                Result.success(trimmed)
            }

            payloadResult.onSuccess { rawPayload ->
                val parsed = SubscriptionParser.parseSubscriptionPayload(
                    rawPayload,
                    subName.trim().ifEmpty { "Подписка" }
                )
                if (parsed.isEmpty()) {
                    val msg = "Не найдено поддерживаемых конфигов (vless/vmess/trojan/ss/hysteria2/awg)"
                    _importStatus.value = msg
                    DiagnosticLogger.warn(LogCategory.IMPORT, msg)
                } else {
                    val existingRegular = _servers.value.filterNot { VpnRuntimeState.isEmergencyProtocol(it.protocol) }
                    val merged = applyByeDpiPinning(parsed + existingRegular)
                    _servers.value = merged
                    VpnRuntimeState.serverPool = merged
                    SubscriptionParser.saveServers(getApplication(), merged)
                    if (VpnRuntimeState.activeServer.value == null) {
                        val first = parsed.first()
                        VpnRuntimeState.setActiveServer(first)
                        SubscriptionParser.saveActiveServerId(getApplication(), first.id)
                    }
                    VpnRuntimeState.addLog(
                        "success",
                        "Добавлено ${parsed.size} серверов из «${subName.ifBlank { "Импорт" }}»."
                    )
                    _isImporting.value = false
                    onDone()
                    return@launch
                }
            }.onFailure { err ->
                _importStatus.value = err.message ?: "Ошибка загрузки подписки"
            }
            _isImporting.value = false
        }
    }

    fun clearImportStatus() {
        _importStatus.value = null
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
