package ru.ruflow.v2raytun.ui

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.BugReport
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Dns
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.Language
import androidx.compose.material.icons.rounded.OpenInNew
import androidx.compose.material.icons.rounded.PowerSettingsNew
import androidx.compose.material.icons.rounded.PriorityHigh
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.RssFeed
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.Smartphone
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material.icons.rounded.SystemUpdate
import androidx.compose.material.icons.rounded.UploadFile
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import ru.ruflow.v2raytun.core.ExperimentalFreeServers
import ru.ruflow.v2raytun.core.RuBypassEngine
import ru.ruflow.v2raytun.core.ServerPinger
import ru.ruflow.v2raytun.model.AppUpdateState
import ru.ruflow.v2raytun.model.ConfigGroup
import ru.ruflow.v2raytun.model.ConnectionState
import ru.ruflow.v2raytun.model.CoreSelfCheck
import ru.ruflow.v2raytun.model.DiagnosticLogRecord
import ru.ruflow.v2raytun.model.EmergencyFallbackPriority
import ru.ruflow.v2raytun.model.InstalledAppInfo
import ru.ruflow.v2raytun.model.LogCategory
import ru.ruflow.v2raytun.model.LogSeverity
import ru.ruflow.v2raytun.model.RuDomainRule
import ru.ruflow.v2raytun.model.RussianApp
import ru.ruflow.v2raytun.model.ServerStatus
import ru.ruflow.v2raytun.model.ThemeMode
import ru.ruflow.v2raytun.model.VpnProtocol
import ru.ruflow.v2raytun.model.VpnServer
import ru.ruflow.v2raytun.model.WatchdogSettings
import ru.ruflow.v2raytun.vpn.ByeDpiCoreBridge
import ru.ruflow.v2raytun.vpn.TgWsProxyBridge
import ru.ruflow.v2raytun.ui.theme.AmberWarning
import ru.ruflow.v2raytun.ui.theme.CrimsonCutoff
import ru.ruflow.v2raytun.ui.theme.EmeraldConnected
import ru.ruflow.v2raytun.ui.theme.V2RayAccentBlue
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin

private val OrangeSwitching = Color(0xFFF97316)

/**
 * Material 3 Expressive 8-leaf clover shape (Pixel setup style).
 * Renders 8 plump scalloped lobes that smoothly rotate while connecting or searching for a server.
 */
private object EightLeafCloverShape : Shape {
    override fun createOutline(
        size: Size,
        layoutDirection: LayoutDirection,
        density: Density
    ): Outline {
        val cx = size.width / 2f
        val cy = size.height / 2f
        val maxRadius = minOf(size.width, size.height) / 2f
        val steps = 160
        val path = Path()
        for (i in 0 until steps) {
            val theta = (2.0 * PI * i) / steps
            val wave = (0.5 - 0.5 * cos(8.0 * theta)).coerceIn(0.0, 1.0)
            val radius = maxRadius * (0.87 + 0.13 * wave.pow(0.65)).toFloat()
            val x = cx + radius * cos(theta).toFloat()
            val y = cy + radius * sin(theta).toFloat()
            if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
        }
        path.close()
        return Outline.Generic(path)
    }
}

/**
 * Material 3 Expressive rounded triangle shape used when VPN has stopped due to an error.
 */
private object RoundedTriangleShape : Shape {
    override fun createOutline(
        size: Size,
        layoutDirection: LayoutDirection,
        density: Density
    ): Outline {
        val w = size.width
        val h = size.height
        val v0x = w * 0.50f
        val v0y = h * 0.00f
        val v1x = w * 1.00f
        val v1y = h * 0.96f
        val v2x = w * 0.00f
        val v2y = h * 0.96f
        val corner = 0.15f

        fun lerp(a: Float, b: Float, t: Float) = a + (b - a) * t

        val path = Path().apply {
            moveTo(lerp(v0x, v1x, corner), lerp(v0y, v1y, corner))
            lineTo(lerp(v1x, v0x, corner), lerp(v1y, v0y, corner))
            quadraticTo(v1x, v1y, lerp(v1x, v2x, corner), lerp(v1y, v2y, corner))
            lineTo(lerp(v2x, v1x, corner), lerp(v2y, v1y, corner))
            quadraticTo(v2x, v2y, lerp(v2x, v0x, corner), lerp(v2y, v0y, corner))
            lineTo(lerp(v0x, v2x, corner), lerp(v0y, v2y, corner))
            quadraticTo(v0x, v0y, lerp(v0x, v1x, corner), lerp(v0y, v1y, corner))
            close()
        }
        return Outline.Generic(path)
    }
}

private sealed interface ExportChoiceTarget {
    data object All : ExportChoiceTarget
    data class Group(val groupId: String, val groupName: String, val count: Int) : ExportChoiceTarget
    data class Single(val server: VpnServer) : ExportChoiceTarget
}

private fun resolveShortErrorSummary(cutoffMessage: String?, isDeviceOffline: Boolean): String {
    if (isDeviceOffline) return "Нет интернета"
    val msg = cutoffMessage?.lowercase().orEmpty()
    return when {
        msg.contains("интернет") || msg.contains("сети") -> "Нет интернета"
        msg.contains("нет сохранённых серверов") -> "Нет конфигов"
        msg.contains("рабочие") || msg.contains("нет рабочих") -> "Нет рабочих конфигов"
        msg.contains("establish") || msg.contains("разрешение") -> "Нет разрешения VPN"
        msg.contains("ядро") || msg.contains("xray") || msg.contains("byedpi") || msg.contains("tg ws") -> "Ошибка ядра"
        else -> "Ошибка VPN"
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MainAppScreen(
    viewModel: MainViewModel,
    onRequestStartVpn: () -> Unit
) {
    var selectedTab by remember { mutableIntStateOf(0) }
    var showAddDialog by remember { mutableStateOf(false) }
    var showAddCustomAppDialog by remember { mutableStateOf(false) }
    var showDeleteAllDialog by remember { mutableStateOf(false) }
    var exportTarget by remember { mutableStateOf<ExportChoiceTarget?>(null) }

    val context = LocalContext.current
    val snackbarHostState = remember { SnackbarHostState() }
    val coroutineScope = rememberCoroutineScope()

    val connectionState by viewModel.connectionState.collectAsState()
    val activeServer by viewModel.activeServer.collectAsState()
    val cutoffMessage by viewModel.cutoffMessage.collectAsState()
    val serviceDeviceOffline by viewModel.deviceInternetOffline.collectAsState()
    val pauseResumeAtMillis by viewModel.pauseResumeAtMillis.collectAsState()

    // Live OS connectivity observer so turning off Wi-Fi/LTE immediately flips the VPN button
    // into the red error triangle with "Нет интернета".
    var systemNetworkOffline by remember { mutableStateOf(!ServerPinger.hasActiveInternet(context)) }
    DisposableEffect(context) {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                systemNetworkOffline = false
            }

            override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) {
                systemNetworkOffline = !caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            }

            override fun onLost(network: Network) {
                systemNetworkOffline = !ServerPinger.hasActiveInternet(context)
            }
        }
        val registered = runCatching {
            cm?.registerDefaultNetworkCallback(callback)
            true
        }.getOrDefault(false)
        onDispose {
            if (registered) {
                runCatching { cm?.unregisterNetworkCallback(callback) }
            }
        }
    }
    val isDeviceOffline = systemNetworkOffline || serviceDeviceOffline

    val servers by viewModel.servers.collectAsState()
    val configGroups by viewModel.configGroups.collectAsState()
    val refreshingGroupId by viewModel.refreshingGroupId.collectAsState()
    val russianApps by viewModel.russianApps.collectAsState()
    val allInstalledApps by viewModel.allInstalledApps.collectAsState()
    val isLoadingInstalledApps by viewModel.isLoadingInstalledApps.collectAsState()
    val domainRules by viewModel.domainRules.collectAsState()
    val watchdogSettings by viewModel.watchdogSettings.collectAsState()
    val diagnosticRecords by viewModel.diagnosticRecords.collectAsState()
    val selfCheck by viewModel.selfCheck.collectAsState()
    val isPinging by viewModel.isPinging.collectAsState()
    val pingingServerId by viewModel.pingingServerId.collectAsState()
    val pingSummary by viewModel.pingSummary.collectAsState()
    val themeMode by viewModel.themeMode.collectAsState()
    val dynamicColor by viewModel.dynamicColor.collectAsState()
    val isImporting by viewModel.isImporting.collectAsState()
    val importStatus by viewModel.importStatus.collectAsState()
    val appUpdateState by viewModel.appUpdateState.collectAsState()

    val errorCount = remember(diagnosticRecords) {
        diagnosticRecords.count { it.severity == LogSeverity.ERROR || it.severity == LogSeverity.CRASH }
    }

    val tabTitle = when (selectedTab) {
        0 -> "Экстремистов.net"
        1 -> "Приложения РФ"
        2 -> "Сайты РФ"
        3 -> "Настройки и тема"
        else -> "Диагностика и логи"
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        text = tabTitle,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.surface,
                    titleContentColor = MaterialTheme.colorScheme.onSurface
                ),
                actions = {
                    if (selectedTab == 3 || appUpdateState.updateAvailable) {
                        IconButton(
                            onClick = {
                                if (appUpdateState.updateAvailable) {
                                    selectedTab = 3
                                    viewModel.downloadAndInstallUpdate(context) { msg ->
                                        coroutineScope.launch { snackbarHostState.showSnackbar(msg) }
                                    }
                                } else {
                                    viewModel.checkForAppUpdates(manual = true) { msg ->
                                        coroutineScope.launch { snackbarHostState.showSnackbar(msg) }
                                    }
                                }
                            }
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.SystemUpdate,
                                contentDescription = "Проверить обновления",
                                tint = if (appUpdateState.updateAvailable) EmeraldConnected
                                else MaterialTheme.colorScheme.primary
                            )
                        }
                    }
                    Button(
                        onClick = {
                            viewModel.clearImportStatus()
                            showAddDialog = true
                        },
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                        shape = RoundedCornerShape(12.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary),
                        modifier = Modifier.padding(end = 10.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Add,
                            contentDescription = "Добавить сервер или подписку",
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(text = "Добавить", fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
            )
        },
        bottomBar = {
            NavigationBar(
                containerColor = MaterialTheme.colorScheme.surface,
                tonalElevation = 0.dp
            ) {
                NavigationBarItem(
                    selected = selectedTab == 0,
                    onClick = { selectedTab = 0 },
                    icon = { Icon(Icons.Rounded.Dns, contentDescription = null) },
                    label = { Text("Серверы", maxLines = 1, fontSize = 11.sp) }
                )
                NavigationBarItem(
                    selected = selectedTab == 1,
                    onClick = { selectedTab = 1 },
                    icon = { Icon(Icons.Rounded.Smartphone, contentDescription = null) },
                    label = { Text("Прил. РФ", maxLines = 1, fontSize = 11.sp) }
                )
                NavigationBarItem(
                    selected = selectedTab == 2,
                    onClick = { selectedTab = 2 },
                    icon = { Icon(Icons.Rounded.Language, contentDescription = null) },
                    label = { Text("Сайты РФ", maxLines = 1, fontSize = 11.sp) }
                )
                NavigationBarItem(
                    selected = selectedTab == 3,
                    onClick = { selectedTab = 3 },
                    icon = { Icon(Icons.Rounded.Settings, contentDescription = null) },
                    label = { Text("Настр.", maxLines = 1, fontSize = 11.sp) }
                )
                NavigationBarItem(
                    selected = selectedTab == 4,
                    onClick = { selectedTab = 4 },
                    icon = {
                        Icon(
                            imageVector = Icons.Rounded.BugReport,
                            contentDescription = null,
                            tint = if (errorCount > 0 && selectedTab != 4) CrimsonCutoff
                            else MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    },
                    label = {
                        Text(
                            text = if (errorCount > 0) "Логи ($errorCount)" else "Логи",
                            maxLines = 1,
                            fontSize = 11.sp
                        )
                    }
                )
            }
        }
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            when (selectedTab) {
                0 -> HomeServersTab(
                    connectionState = connectionState,
                    activeServer = activeServer,
                    cutoffMessage = cutoffMessage,
                    isDeviceOffline = isDeviceOffline,
                    pauseResumeAtMillis = pauseResumeAtMillis,
                    pauseDurationMinutes = watchdogSettings.pauseDurationMinutes,
                    servers = servers,
                    configGroups = configGroups,
                    refreshingGroupId = refreshingGroupId,
                    isPinging = isPinging,
                    pingingServerId = pingingServerId,
                    pingSummary = pingSummary,
                    onToggleVpn = {
                        if (connectionState == ConnectionState.CONNECTED ||
                            connectionState == ConnectionState.CONNECTING ||
                            connectionState == ConnectionState.SWITCHING
                        ) {
                            viewModel.stopVpnService()
                        } else {
                            onRequestStartVpn()
                        }
                    },
                    onPause15Min = { viewModel.pauseVpnFor15Minutes() },
                    onStopCompletely = { viewModel.stopVpnService() },
                    onPingAll = { viewModel.pingAllServers() },
                    onPingSingleServer = { viewModel.pingSingleServer(it) },
                    onExportSingleServer = { server ->
                        exportTarget = ExportChoiceTarget.Single(server)
                    },
                    onSelectServer = { viewModel.selectServer(it) },
                    onDeleteServer = { viewModel.deleteServer(it) },
                    onRefreshSubscription = { groupId ->
                        viewModel.refreshSubscription(groupId) { msg ->
                            coroutineScope.launch { snackbarHostState.showSnackbar(msg) }
                        }
                    },
                    onRefreshAllSubscriptions = {
                        viewModel.refreshAllSubscriptions { msg ->
                            coroutineScope.launch { snackbarHostState.showSnackbar(msg) }
                        }
                    },
                    onDeleteGroup = { groupId ->
                        viewModel.deleteGroup(groupId)
                        coroutineScope.launch { snackbarHostState.showSnackbar("Группа удалена") }
                    },
                    onExportGroup = { groupId ->
                        val grp = configGroups.firstOrNull { it.id == groupId }
                        val grpName = grp?.profileTitle?.takeIf { it.isNotBlank() } ?: grp?.name ?: "Группа"
                        val count = servers
                            .filter {
                                it.protocol != VpnProtocol.BYEDPI &&
                                    it.protocol != VpnProtocol.TG_WS_PROXY &&
                                    it.groupId == groupId
                            }
                            .map { it.rawUri.trim() }
                            .filter { it.isNotEmpty() }
                            .distinct()
                            .size
                        if (count > 0) {
                            exportTarget = ExportChoiceTarget.Group(groupId, grpName, count)
                        } else {
                            coroutineScope.launch {
                                snackbarHostState.showSnackbar("В группе нет конфигов для экспорта")
                            }
                        }
                    },
                    onExportAll = {
                        exportTarget = ExportChoiceTarget.All
                    },
                    onRequestDeleteAll = { showDeleteAllDialog = true },
                    onOpenImport = { showAddDialog = true },
                    onDismissCutoff = { viewModel.dismissCutoffBanner() },
                    appUpdateState = appUpdateState,
                    onDownloadAndInstallUpdate = {
                        viewModel.downloadAndInstallUpdate(context) { msg ->
                            coroutineScope.launch { snackbarHostState.showSnackbar(msg) }
                        }
                    },
                    onDismissUpdateBanner = { viewModel.dismissUpdateBanner() }
                )

                1 -> RussianAppsTab(
                    apps = russianApps,
                    onToggleBypass = { viewModel.toggleRussianAppBypass(it) },
                    onRemoveCustomApp = { viewModel.removeCustomBypassApp(it) },
                    onRescan = { viewModel.rescanRussianApps() },
                    onOpenAddCustomApp = {
                        viewModel.loadAllInstalledApps()
                        showAddCustomAppDialog = true
                    }
                )

                2 -> RussianSitesTab(
                    rules = domainRules,
                    onToggleRule = { viewModel.toggleDomainRule(it) },
                    onAddDomain = { viewModel.addCustomDomainRule(it) }
                )

                3 -> WatchdogSettingsTab(
                    settings = watchdogSettings,
                    themeMode = themeMode,
                    dynamicColor = dynamicColor,
                    appUpdateState = appUpdateState,
                    onUpdateSettings = { viewModel.updateWatchdogSettings(it) },
                    onChangeTheme = { viewModel.setThemeMode(it) },
                    onToggleDynamicColor = { viewModel.setDynamicColor(it) },
                    onTestFailover = { viewModel.triggerManualFailoverTest() },
                    onSaveGithubRepo = { repo ->
                        viewModel.saveUpdateGithubRepo(repo) { msg ->
                            coroutineScope.launch { snackbarHostState.showSnackbar(msg) }
                        }
                    },
                    onCheckUpdates = {
                        viewModel.checkForAppUpdates(manual = true) { msg ->
                            coroutineScope.launch { snackbarHostState.showSnackbar(msg) }
                        }
                    },
                    onDownloadAndInstallUpdate = {
                        viewModel.downloadAndInstallUpdate(context) { msg ->
                            coroutineScope.launch { snackbarHostState.showSnackbar(msg) }
                        }
                    },
                    onOpenReleasesPage = { viewModel.openReleasesPage(context) }
                )

                else -> DiagnosticLogsTab(
                    selfCheck = selfCheck,
                    records = diagnosticRecords,
                    onRefreshCheck = { viewModel.refreshSelfCheck() },
                    onCopyReport = {
                        val ok = viewModel.copyDiagnosticReport()
                        coroutineScope.launch {
                            snackbarHostState.showSnackbar(
                                if (ok) "Отчёт об ошибках скопирован в буфер обмена"
                                else "Не удалось скопировать отчёт"
                            )
                        }
                    },
                    onShareLogs = { viewModel.shareDiagnosticLogFile(context) },
                    onClearLogs = { viewModel.clearDiagnosticLogs() }
                )
            }
        }
    }

    if (showAddDialog) {
        AddSubscriptionDialog(
            isImporting = isImporting,
            errorText = importStatus,
            onDismiss = { showAddDialog = false },
            onImportFromClipboard = { name ->
                viewModel.importFromClipboard(name) { msg ->
                    showAddDialog = false
                    coroutineScope.launch { snackbarHostState.showSnackbar(msg) }
                }
            },
            onImportFromTxtFile = { uri, name ->
                viewModel.importFromTxtFile(uri, name) { msg ->
                    showAddDialog = false
                    coroutineScope.launch { snackbarHostState.showSnackbar(msg) }
                }
            },
            onSubmit = { urlOrConfigs, name ->
                viewModel.importFromUrlOrText(urlOrConfigs, name) { msg ->
                    showAddDialog = false
                    coroutineScope.launch { snackbarHostState.showSnackbar(msg) }
                }
            }
        )
    }

    if (showDeleteAllDialog) {
        AlertDialog(
            onDismissRequest = { showDeleteAllDialog = false },
            title = { Text("Удалить все конфиги?", fontWeight = FontWeight.Bold) },
            text = {
                Text(
                    text = "Будут удалены все подписки и сохранённые конфиги. Экстренные модули (ByeDPI / TG WS Proxy), если включены в настройках, останутся на месте.",
                    fontSize = 13.sp
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        showDeleteAllDialog = false
                        viewModel.deleteAllConfigs()
                        coroutineScope.launch { snackbarHostState.showSnackbar("Все конфиги и подписки удалены") }
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = CrimsonCutoff)
                ) {
                    Text("Удалить всё", color = Color.White)
                }
            },
            dismissButton = {
                TextButton(onClick = { showDeleteAllDialog = false }) {
                    Text("Отмена")
                }
            }
        )
    }

    exportTarget?.let { target ->
        val exportableAllCount = remember(servers) {
            servers
                .filterNot { it.protocol == VpnProtocol.BYEDPI || it.protocol == VpnProtocol.TG_WS_PROXY }
                .map { it.rawUri.trim() }
                .filter { it.isNotEmpty() }
                .distinct()
                .size
        }

        val dialogTitle = when (target) {
            ExportChoiceTarget.All -> "Экспорт всех конфигов ($exportableAllCount шт.)"
            is ExportChoiceTarget.Group -> "Экспорт «${target.groupName}» (${target.count} шт.)"
            is ExportChoiceTarget.Single -> "Экспорт конфига"
        }
        val dialogSubtitle = when (target) {
            ExportChoiceTarget.All -> "Выберите, как экспортировать все сохранённые конфиги:"
            is ExportChoiceTarget.Group -> "Выберите способ экспорта конфигов этой группы / подписки:"
            is ExportChoiceTarget.Single -> "«${target.server.name}» — скопировать в буфер или сохранить в .txt:"
        }

        AlertDialog(
            onDismissRequest = { exportTarget = null },
            title = { Text(dialogTitle, fontWeight = FontWeight.Bold) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        text = dialogSubtitle,
                        fontSize = 13.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Button(
                        onClick = {
                            exportTarget = null
                            when (target) {
                                ExportChoiceTarget.All -> {
                                    val count = viewModel.exportAllConfigsToClipboard()
                                    coroutineScope.launch {
                                        snackbarHostState.showSnackbar(
                                            if (count > 0) "Все конфиги ($count шт.) скопированы в буфер обмена"
                                            else "Нет конфигов для экспорта"
                                        )
                                    }
                                }
                                is ExportChoiceTarget.Group -> {
                                    val count = viewModel.exportGroupConfigsToClipboard(target.groupId)
                                    coroutineScope.launch {
                                        snackbarHostState.showSnackbar(
                                            if (count > 0) "Скопировано конфигов «${target.groupName}»: $count шт."
                                            else "В группе нет конфигов для экспорта"
                                        )
                                    }
                                }
                                is ExportChoiceTarget.Single -> {
                                    val ok = viewModel.exportSingleConfigToClipboard(target.server)
                                    coroutineScope.launch {
                                        snackbarHostState.showSnackbar(
                                            if (ok) "Конфиг «${target.server.name}» скопирован в буфер обмена"
                                            else "Не удалось скопировать конфиг"
                                        )
                                    }
                                }
                            }
                        },
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.ContentCopy,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("Скопировать в буфер обмена", fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                    }
                    FilledTonalButton(
                        onClick = {
                            exportTarget = null
                            when (target) {
                                ExportChoiceTarget.All -> {
                                    viewModel.exportAllConfigsToDownloadsTxt { _, msg ->
                                        coroutineScope.launch { snackbarHostState.showSnackbar(msg) }
                                    }
                                }
                                is ExportChoiceTarget.Group -> {
                                    viewModel.exportGroupConfigsToDownloadsTxt(target.groupId) { _, msg ->
                                        coroutineScope.launch { snackbarHostState.showSnackbar(msg) }
                                    }
                                }
                                is ExportChoiceTarget.Single -> {
                                    viewModel.exportSingleConfigToDownloadsTxt(target.server) { _, msg ->
                                        coroutineScope.launch { snackbarHostState.showSnackbar(msg) }
                                    }
                                }
                            }
                        },
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Folder,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("Сохранить .txt файл в Загрузки", fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
            },
            confirmButton = {},
            dismissButton = {
                TextButton(onClick = { exportTarget = null }) {
                    Text("Отмена")
                }
            }
        )
    }

    if (showAddCustomAppDialog) {
        val existingPackages = remember(russianApps) { russianApps.map { it.packageName }.toSet() }
        AddCustomAppDialog(
            installedApps = allInstalledApps,
            isLoading = isLoadingInstalledApps,
            alreadyAddedPackages = existingPackages,
            onAddApp = { app ->
                viewModel.addCustomBypassApp(app)
                coroutineScope.launch {
                    snackbarHostState.showSnackbar("«${app.appName}» добавлено в обход VPN")
                }
            },
            onDismiss = { showAddCustomAppDialog = false }
        )
    }
}

@Composable
private fun HomeServersTab(
    connectionState: ConnectionState,
    activeServer: VpnServer?,
    cutoffMessage: String?,
    isDeviceOffline: Boolean,
    pauseResumeAtMillis: Long?,
    pauseDurationMinutes: Int,
    servers: List<VpnServer>,
    configGroups: List<ConfigGroup>,
    refreshingGroupId: String?,
    isPinging: Boolean,
    pingingServerId: String?,
    pingSummary: String?,
    onToggleVpn: () -> Unit,
    onPause15Min: () -> Unit,
    onStopCompletely: () -> Unit,
    onPingAll: () -> Unit,
    onPingSingleServer: (VpnServer) -> Unit,
    onExportSingleServer: (VpnServer) -> Unit,
    onSelectServer: (VpnServer) -> Unit,
    onDeleteServer: (String) -> Unit,
    onRefreshSubscription: (String) -> Unit,
    onRefreshAllSubscriptions: () -> Unit,
    onDeleteGroup: (String) -> Unit,
    onExportGroup: (String) -> Unit,
    onExportAll: () -> Unit,
    onRequestDeleteAll: () -> Unit,
    onOpenImport: () -> Unit,
    onDismissCutoff: () -> Unit,
    appUpdateState: AppUpdateState,
    onDownloadAndInstallUpdate: () -> Unit,
    onDismissUpdateBanner: () -> Unit
) {
    var searchQuery by remember { mutableStateOf("") }
    var collapsedGroupIds by remember { mutableStateOf(setOf<String>()) }

    val filteredServers = remember(servers, searchQuery) {
        val q = searchQuery.trim().lowercase()
        if (q.isEmpty()) servers
        else servers.filter {
            it.name.lowercase().contains(q) ||
                it.host.lowercase().contains(q) ||
                it.protocol.label.lowercase().contains(q) ||
                it.subscriptionName.lowercase().contains(q)
        }
    }

    val emergencyServers = remember(filteredServers) {
        filteredServers.filter {
            it.protocol == VpnProtocol.BYEDPI || it.protocol == VpnProtocol.TG_WS_PROXY
        }
    }
    val regularServers = remember(servers) {
        servers.filterNot {
            it.protocol == VpnProtocol.BYEDPI || it.protocol == VpnProtocol.TG_WS_PROXY
        }
    }
    val regularFilteredByGroup = remember(filteredServers) {
        filteredServers
            .filterNot { it.protocol == VpnProtocol.BYEDPI || it.protocol == VpnProtocol.TG_WS_PROXY }
            .groupBy { it.groupId }
    }
    val hasSubscriptions = remember(configGroups) { configGroups.any { it.isSubscription } }
    val orderedGroups = remember(configGroups, regularFilteredByGroup) {
        val knownIds = configGroups.map { it.id }.toSet()
        val orphanGroups = regularFilteredByGroup.keys
            .filterNot { it in knownIds }
            .map { orphanId ->
                val sampleName = regularFilteredByGroup[orphanId]?.firstOrNull()?.subscriptionName ?: "Мои конфиги"
                ConfigGroup(id = orphanId, name = sampleName, isSubscription = false)
            }
        (configGroups + orphanGroups).sortedByDescending { it.isSubscription }
    }

    val isConnected = connectionState == ConnectionState.CONNECTED
    val isConnecting = connectionState == ConnectionState.CONNECTING
    val isSwitching = connectionState == ConnectionState.SWITCHING
    val isPaused = connectionState == ConnectionState.PAUSED
    val isCutoff = connectionState == ConnectionState.FAILED_CUTOFF
    val isErrorTriangle = isCutoff || isDeviceOffline
    val shortErrorLabel = remember(cutoffMessage, isDeviceOffline) {
        resolveShortErrorSummary(cutoffMessage, isDeviceOffline)
    }
    val isSpinning = !isErrorTriangle && (isConnecting || isSwitching)

    val resumeTimeText = remember(pauseResumeAtMillis) {
        pauseResumeAtMillis?.let {
            SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(it))
        }
    }

    val targetHeroColor = when {
        isErrorTriangle -> CrimsonCutoff
        connectionState == ConnectionState.CONNECTING || connectionState == ConnectionState.CONNECTED -> EmeraldConnected
        connectionState == ConnectionState.SWITCHING -> OrangeSwitching
        connectionState == ConnectionState.PAUSED -> AmberWarning
        else -> MaterialTheme.colorScheme.primary
    }

    val heroColor by animateColorAsState(
        targetValue = targetHeroColor,
        animationSpec = tween(durationMillis = 360),
        label = "vpnHeroColor"
    )

    // Smooth Pixel-style continuous rotation while connecting/searching, decelerating cleanly to a freeze when connected
    val cloverRotation = remember { Animatable(0f) }
    LaunchedEffect(isSpinning) {
        if (isSpinning) {
            while (true) {
                cloverRotation.animateTo(
                    targetValue = cloverRotation.value + 360f,
                    animationSpec = tween(durationMillis = 4800, easing = LinearEasing)
                )
            }
        } else if (cloverRotation.value != 0f) {
            cloverRotation.animateTo(
                targetValue = cloverRotation.value + 14f,
                animationSpec = tween(durationMillis = 420, easing = FastOutSlowInEasing)
            )
        }
    }

    val heroButtonLabel = when {
        isErrorTriangle -> if (isConnected || isConnecting || isSwitching) "Отключить VPN" else "Включить VPN"
        connectionState == ConnectionState.CONNECTED -> "Отключить VPN"
        connectionState == ConnectionState.CONNECTING -> "Подключение..."
        connectionState == ConnectionState.SWITCHING -> "Поиск сервера..."
        connectionState == ConnectionState.PAUSED -> "Включить сейчас"
        else -> "Включить VPN"
    }

    val readoutLabel = when {
        isDeviceOffline -> "Нет интернета на устройстве"
        isCutoff -> "VPN отключён · $shortErrorLabel"
        isConnected -> "Подключён к серверу"
        isConnecting -> "Подключение к серверу..."
        isSwitching -> "Потеря сети · поиск другого сервера..."
        isPaused -> "Пауза $pauseDurationMinutes мин · автозапуск в ${resumeTimeText ?: "скоро"}"
        activeServer != null -> "Выбранный профиль (VPN отключён)"
        else -> "Профиль не выбран"
    }

    val readoutColor = when {
        isErrorTriangle -> CrimsonCutoff
        isConnected || isConnecting -> EmeraldConnected
        isSwitching -> OrangeSwitching
        isPaused -> AmberWarning
        else -> MaterialTheme.colorScheme.onSurfaceVariant
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        if (appUpdateState.updateAvailable && !appUpdateState.bannerDismissed) {
            item(key = "app_update_banner") {
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = MaterialTheme.colorScheme.primary.copy(alpha = 0.14f),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.45f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                imageVector = Icons.Rounded.SystemUpdate,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(20.dp)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "Доступно обновление ${appUpdateState.latestTag ?: ""}".trim(),
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 13.sp,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                                Text(
                                    text = appUpdateState.statusMessage ?: "Новая релизная версия в GitHub Releases",
                                    fontSize = 11.sp,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            if (!appUpdateState.isDownloading) {
                                IconButton(onClick = onDismissUpdateBanner, modifier = Modifier.size(28.dp)) {
                                    Icon(
                                        imageVector = Icons.Rounded.Close,
                                        contentDescription = "Скрыть",
                                        modifier = Modifier.size(16.dp)
                                    )
                                }
                            }
                        }
                        if (appUpdateState.isDownloading) {
                            LinearProgressIndicator(
                                progress = { (appUpdateState.downloadProgress / 100f).coerceIn(0f, 1f) },
                                modifier = Modifier.fillMaxWidth().height(5.dp).clip(RoundedCornerShape(4.dp))
                            )
                        } else {
                            Button(
                                onClick = onDownloadAndInstallUpdate,
                                shape = RoundedCornerShape(10.dp),
                                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text(
                                    text = if (!appUpdateState.downloadedApkPath.isNullOrBlank()) {
                                        "Установить обновление"
                                    } else {
                                        "Скачать и обновить"
                                    },
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.SemiBold
                                )
                            }
                        }
                    }
                }
            }
        }

        if (cutoffMessage != null) {
            item(key = "cutoff_banner") {
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = CrimsonCutoff.copy(alpha = 0.14f),
                    border = BorderStroke(1.dp, CrimsonCutoff.copy(alpha = 0.55f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(14.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                imageVector = Icons.Rounded.WarningAmber,
                                contentDescription = null,
                                tint = CrimsonCutoff
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = shortErrorLabel,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                        }
                        Spacer(modifier = Modifier.height(6.dp))
                        Text(
                            text = cutoffMessage,
                            fontSize = 13.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Spacer(modifier = Modifier.height(8.dp))
                        TextButton(onClick = onDismissCutoff) {
                            Text("Понятно")
                        }
                    }
                }
            }
        }

        // Material 3 Expressive (Pixel setup style) Animated Hero VPN Toggle + Active Server Readout
        item(key = "hero_vpn_button") {
            Surface(
                shape = RoundedCornerShape(24.dp),
                color = MaterialTheme.colorScheme.surfaceVariant,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 26.dp, horizontal = 16.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    val activeShape: Shape = if (isErrorTriangle) RoundedTriangleShape else EightLeafCloverShape
                    val activeRotation = if (isErrorTriangle) 0f else cloverRotation.value
                    val haloWidth = if (isErrorTriangle) 252.dp else 210.dp
                    val haloHeight = if (isErrorTriangle) 232.dp else 210.dp
                    val buttonWidth = if (isErrorTriangle) 230.dp else 190.dp
                    val buttonHeight = if (isErrorTriangle) 210.dp else 190.dp

                    Box(
                        modifier = Modifier.size(width = haloWidth, height = haloHeight),
                        contentAlignment = Alignment.Center
                    ) {
                        // Outer soft halo in matching Material 3 Expressive shape
                        Box(
                            modifier = Modifier
                                .size(width = haloWidth, height = haloHeight)
                                .graphicsLayer {
                                    rotationZ = if (isErrorTriangle) 0f else -activeRotation * 0.45f
                                }
                                .clip(activeShape)
                                .background(heroColor.copy(alpha = 0.18f))
                        )

                        // Rotating (or frozen) main expressive button surface
                        Box(
                            modifier = Modifier
                                .size(width = buttonWidth, height = buttonHeight)
                                .graphicsLayer {
                                    rotationZ = activeRotation
                                }
                                .clip(activeShape)
                                .background(heroColor)
                                .clickable(onClick = onToggleVpn)
                        )

                        // Upright foreground icon + label + concise error reason inside the red triangle
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.Center,
                            modifier = Modifier
                                .size(width = buttonWidth, height = buttonHeight)
                                .padding(
                                    top = if (isErrorTriangle) 50.dp else 0.dp,
                                    bottom = if (isErrorTriangle) 16.dp else 0.dp,
                                    start = if (isErrorTriangle) 24.dp else 18.dp,
                                    end = if (isErrorTriangle) 24.dp else 18.dp
                                )
                        ) {
                            Icon(
                                imageVector = if (isErrorTriangle) {
                                    Icons.Rounded.PriorityHigh
                                } else {
                                    Icons.Rounded.PowerSettingsNew
                                },
                                contentDescription = heroButtonLabel,
                                tint = Color.White,
                                modifier = Modifier.size(if (isErrorTriangle) 50.dp else 54.dp)
                            )
                            Spacer(modifier = Modifier.height(if (isErrorTriangle) 4.dp else 6.dp))
                            Text(
                                text = heroButtonLabel,
                                color = Color.White,
                                fontWeight = FontWeight.Bold,
                                fontSize = 15.sp,
                                textAlign = TextAlign.Center,
                                maxLines = 1
                            )
                            if (isErrorTriangle) {
                                Spacer(modifier = Modifier.height(3.dp))
                                Text(
                                    text = shortErrorLabel,
                                    color = Color.White.copy(alpha = 0.92f),
                                    fontWeight = FontWeight.Medium,
                                    fontSize = 12.sp,
                                    lineHeight = 14.sp,
                                    textAlign = TextAlign.Center,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(18.dp))

                    Text(
                        text = readoutLabel,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = readoutColor
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = activeServer?.name ?: "Добавьте сервер или подписку",
                        fontSize = 20.sp,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        textAlign = TextAlign.Center
                    )
                    if (activeServer != null) {
                        Spacer(modifier = Modifier.height(4.dp))
                        val subtitleText = when (activeServer.protocol) {
                            VpnProtocol.BYEDPI -> "ByeDPI · Локальный обход DPI (без VPN-сервера)"
                            VpnProtocol.TG_WS_PROXY -> "TG WS Proxy · Обход Telegram через WebSocket"
                            else -> {
                                val pingText = activeServer.latencyMs?.let { "$it мс" } ?: "не проверен"
                                "${activeServer.protocol.label} · ${activeServer.host} · $pingText"
                            }
                        }
                        Text(
                            text = subtitleText,
                            fontSize = 12.sp,
                            fontFamily = FontFamily.Monospace,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    if (isConnected) {
                        Spacer(modifier = Modifier.height(10.dp))
                        TextButton(onClick = onPause15Min) {
                            Text("Отключить на $pauseDurationMinutes мин", fontSize = 13.sp)
                        }
                    } else if (isPaused) {
                        Spacer(modifier = Modifier.height(10.dp))
                        TextButton(onClick = onStopCompletely) {
                            Text("Отменить паузу и выключить", fontSize = 13.sp)
                        }
                    }
                }
            }
        }

        // v2rayNG-style Search + Ping toolbar + Bulk Config Management Row
        item(key = "ping_and_search") {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    OutlinedTextField(
                        value = searchQuery,
                        onValueChange = { searchQuery = it },
                        placeholder = { Text("Поиск среди ${servers.size} профилей...", fontSize = 13.sp) },
                        leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null) },
                        singleLine = true,
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.weight(1f)
                    )
                    FilledTonalButton(
                        onClick = onPingAll,
                        enabled = servers.isNotEmpty(),
                        shape = RoundedCornerShape(14.dp),
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 16.dp)
                    ) {
                        if (isPinging) {
                            Icon(
                                imageVector = Icons.Rounded.Close,
                                contentDescription = "Остановить пинг",
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Стоп", fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                        } else {
                            Icon(
                                imageVector = Icons.Rounded.Speed,
                                contentDescription = "Реальный Xray-пинг серверов",
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Пинг", fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                        }
                    }
                }

                if (regularServers.isNotEmpty() || configGroups.isNotEmpty()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        if (hasSubscriptions) {
                            FilledTonalButton(
                                onClick = onRefreshAllSubscriptions,
                                enabled = refreshingGroupId == null,
                                shape = RoundedCornerShape(12.dp),
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Refresh,
                                    contentDescription = "Обновить все подписки",
                                    modifier = Modifier.size(16.dp)
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("Обновить подписки", fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                            }
                        }
                        OutlinedButton(
                            onClick = onExportAll,
                            enabled = regularServers.isNotEmpty(),
                            shape = RoundedCornerShape(12.dp),
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.ContentCopy,
                                contentDescription = "Экспортировать все конфиги",
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Экспорт всех", fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                        }
                        OutlinedButton(
                            onClick = onRequestDeleteAll,
                            shape = RoundedCornerShape(12.dp),
                            border = BorderStroke(1.dp, CrimsonCutoff.copy(alpha = 0.5f)),
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.DeleteOutline,
                                contentDescription = "Удалить все конфиги",
                                tint = CrimsonCutoff,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Удалить все", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = CrimsonCutoff)
                        }
                    }
                }

                if (pingSummary != null) {
                    Text(
                        text = pingSummary,
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }

        // Pinned Emergency Modules (always above Subscriptions & Config Groups)
        if (emergencyServers.isNotEmpty()) {
            items(
                items = emergencyServers,
                key = { it.id }
            ) { server ->
                V2RayNgServerCard(
                    server = server,
                    isSelected = activeServer?.id == server.id,
                    isTesting = pingingServerId == server.id,
                    onClick = { onSelectServer(server) },
                    onPingSingle = { onPingSingleServer(server) },
                    onExportSingle = { onExportSingleServer(server) },
                    onDelete = { onDeleteServer(server.id) }
                )
            }
        }

        // Empty State when no servers and no groups exist
        if (servers.isEmpty() && configGroups.isEmpty()) {
            item(key = "empty_servers") {
                Surface(
                    shape = RoundedCornerShape(18.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(24.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Text(
                            text = "Список профилей пуст",
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 16.sp
                        )
                        Spacer(modifier = Modifier.height(6.dp))
                        Text(
                            text = "Нажмите «+ Добавить» в правом верхнем углу, чтобы добавить подписку с автообновлением или группу отдельных конфигов (vless://, vmess://, trojan://, ss://).",
                            fontSize = 13.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = TextAlign.Center
                        )
                        Spacer(modifier = Modifier.height(14.dp))
                        Button(onClick = onOpenImport) {
                            Icon(Icons.Rounded.Add, contentDescription = null)
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Добавить сервер / подписку")
                        }
                    }
                }
            }
        } else {
            // Grouped Subscriptions & Manual Config Groups
            orderedGroups.forEach { group ->
                val groupServers = regularFilteredByGroup[group.id].orEmpty()
                if (searchQuery.isNotBlank() && groupServers.isEmpty()) return@forEach
                val isCollapsed = group.id in collapsedGroupIds

                item(key = "group_hdr_${group.id}") {
                    if (group.isSubscription) {
                        SubscriptionGroupHeaderCard(
                            group = group,
                            serverCount = groupServers.size,
                            isCollapsed = isCollapsed,
                            isRefreshing = refreshingGroupId == group.id,
                            onToggleCollapse = {
                                collapsedGroupIds = if (isCollapsed) collapsedGroupIds - group.id else collapsedGroupIds + group.id
                            },
                            onRefresh = { onRefreshSubscription(group.id) },
                            onExport = { onExportGroup(group.id) },
                            onDelete = { onDeleteGroup(group.id) }
                        )
                    } else {
                        ManualConfigGroupHeaderCard(
                            group = group,
                            serverCount = groupServers.size,
                            isCollapsed = isCollapsed,
                            onToggleCollapse = {
                                collapsedGroupIds = if (isCollapsed) collapsedGroupIds - group.id else collapsedGroupIds + group.id
                            },
                            onExport = { onExportGroup(group.id) },
                            onDelete = { onDeleteGroup(group.id) }
                        )
                    }
                }

                if (!isCollapsed && groupServers.isNotEmpty()) {
                    items(
                        items = groupServers,
                        key = { it.id }
                    ) { server ->
                        V2RayNgServerCard(
                            server = server,
                            isSelected = activeServer?.id == server.id,
                            isTesting = pingingServerId == server.id,
                            onClick = { onSelectServer(server) },
                            onPingSingle = { onPingSingleServer(server) },
                            onExportSingle = { onExportSingleServer(server) },
                            onDelete = { onDeleteServer(server.id) }
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun SubscriptionGroupHeaderCard(
    group: ConfigGroup,
    serverCount: Int,
    isCollapsed: Boolean,
    isRefreshing: Boolean,
    onToggleCollapse: () -> Unit,
    onRefresh: () -> Unit,
    onExport: () -> Unit,
    onDelete: () -> Unit
) {
    val displayTitle = group.profileTitle?.takeIf { it.isNotBlank() } ?: group.name
    val usedBytes = (group.uploadBytes ?: 0L) + (group.downloadBytes ?: 0L)
    val totalBytes = group.totalBytes ?: 0L
    val hasTrafficInfo = group.uploadBytes != null || group.downloadBytes != null || totalBytes > 0L
    val usageRatio = if (totalBytes > 0L) (usedBytes.toFloat() / totalBytes.toFloat()).coerceIn(0f, 1f) else 0f
    val progressColor = when {
        usageRatio >= 0.9f -> CrimsonCutoff
        usageRatio >= 0.72f -> AmberWarning
        else -> EmeraldConnected
    }

    val expiryLabel = remember(group.expireEpochSec) {
        formatSubscriptionExpiryRu(group.expireEpochSec)
    }
    val updatedLabel = remember(group.lastUpdatedMillis) {
        SimpleDateFormat("dd.MM HH:mm", Locale.getDefault()).format(Date(group.lastUpdatedMillis))
    }

    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.28f),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.45f)),
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onToggleCollapse)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = MaterialTheme.colorScheme.primary.copy(alpha = 0.18f),
                    modifier = Modifier.size(34.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = Icons.Rounded.RssFeed,
                            contentDescription = "Подписка",
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }
                Spacer(modifier = Modifier.width(10.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = displayTitle,
                        fontWeight = FontWeight.Bold,
                        fontSize = 15.sp,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = "Подписка · $serverCount серв. · обн. $updatedLabel",
                        fontSize = 11.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                IconButton(
                    onClick = onRefresh,
                    enabled = !isRefreshing,
                    modifier = Modifier.size(34.dp)
                ) {
                    if (isRefreshing) {
                        CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                    } else {
                        Icon(
                            imageVector = Icons.Rounded.Refresh,
                            contentDescription = "Обновить подписку",
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(19.dp)
                        )
                    }
                }
                IconButton(onClick = onExport, modifier = Modifier.size(34.dp)) {
                    Icon(
                        imageVector = Icons.Rounded.ContentCopy,
                        contentDescription = "Скопировать конфиги подписки",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(17.dp)
                    )
                }
                IconButton(onClick = onDelete, modifier = Modifier.size(34.dp)) {
                    Icon(
                        imageVector = Icons.Rounded.DeleteOutline,
                        contentDescription = "Удалить подписку",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(18.dp)
                    )
                }
                Icon(
                    imageVector = if (isCollapsed) Icons.Rounded.ExpandMore else Icons.Rounded.ExpandLess,
                    contentDescription = if (isCollapsed) "Развернуть" else "Свернуть",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(20.dp)
                )
            }

            if (hasTrafficInfo || expiryLabel != null) {
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f))
                if (hasTrafficInfo) {
                    val usedText = formatBytesRu(usedBytes)
                    val totalText = if (totalBytes > 0L) formatBytesRu(totalBytes) else "Безлимит"
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "Трафик: $usedText / $totalText",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        if (totalBytes > 0L) {
                            val remainingBytes = (totalBytes - usedBytes).coerceAtLeast(0L)
                            Text(
                                text = "осталось ${formatBytesRu(remainingBytes)}",
                                fontSize = 11.sp,
                                color = progressColor,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    }
                    if (totalBytes > 0L) {
                        LinearProgressIndicator(
                            progress = { usageRatio },
                            color = progressColor,
                            trackColor = MaterialTheme.colorScheme.surfaceVariant,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(6.dp)
                                .clip(RoundedCornerShape(4.dp))
                        )
                    }
                }
                if (expiryLabel != null) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = expiryLabel.first,
                            fontSize = 12.sp,
                            color = if (expiryLabel.second) CrimsonCutoff else MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        if (group.profileUpdateIntervalHours != null) {
                            Text(
                                text = "интервал ${group.profileUpdateIntervalHours} ч",
                                fontSize = 11.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }

            if (!group.announceText.isNullOrBlank()) {
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = MaterialTheme.colorScheme.surface.copy(alpha = 0.65f),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = group.announceText,
                        fontSize = 11.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                    )
                }
            }
        }
    }
}

@Composable
private fun ManualConfigGroupHeaderCard(
    group: ConfigGroup,
    serverCount: Int,
    isCollapsed: Boolean,
    onToggleCollapse: () -> Unit,
    onExport: () -> Unit,
    onDelete: () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surfaceVariant,
        border = BorderStroke(
            width = 1.dp,
            color = if (group.id == ExperimentalFreeServers.FREE_GROUP_ID) {
                AmberWarning.copy(alpha = 0.55f)
            } else {
                MaterialTheme.colorScheme.outlineVariant
            }
        ),
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onToggleCollapse)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Surface(
                    shape = RoundedCornerShape(9.dp),
                    color = if (group.id == ExperimentalFreeServers.FREE_GROUP_ID) {
                        AmberWarning.copy(alpha = 0.2f)
                    } else {
                        MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.55f)
                    },
                    modifier = Modifier.size(32.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = if (group.id == ExperimentalFreeServers.FREE_GROUP_ID) {
                                Icons.Rounded.WarningAmber
                            } else {
                                Icons.Rounded.Folder
                            },
                            contentDescription = "Группа конфигов",
                            tint = if (group.id == ExperimentalFreeServers.FREE_GROUP_ID) {
                                AmberWarning
                            } else {
                                MaterialTheme.colorScheme.onSecondaryContainer
                            },
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
                Spacer(modifier = Modifier.width(10.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = group.name,
                        fontWeight = FontWeight.Bold,
                        fontSize = 14.sp,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = "Конфиги · $serverCount шт.",
                        fontSize = 11.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                IconButton(onClick = onExport, modifier = Modifier.size(34.dp)) {
                    Icon(
                        imageVector = Icons.Rounded.ContentCopy,
                        contentDescription = "Экспортировать группу",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(17.dp)
                    )
                }
                IconButton(onClick = onDelete, modifier = Modifier.size(34.dp)) {
                    Icon(
                        imageVector = Icons.Rounded.DeleteOutline,
                        contentDescription = "Удалить группу",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(18.dp)
                    )
                }
                Icon(
                    imageVector = if (isCollapsed) Icons.Rounded.ExpandMore else Icons.Rounded.ExpandLess,
                    contentDescription = if (isCollapsed) "Развернуть" else "Свернуть",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(20.dp)
                )
            }
            if (!group.announceText.isNullOrBlank()) {
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = AmberWarning.copy(alpha = 0.14f),
                    border = BorderStroke(1.dp, AmberWarning.copy(alpha = 0.35f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = group.announceText,
                        fontSize = 11.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                    )
                }
            }
        }
    }
}

private fun formatBytesRu(bytes: Long): String {
    val safe = bytes.coerceAtLeast(0L)
    val kb = 1024.0
    val mb = kb * 1024.0
    val gb = mb * 1024.0
    val tb = gb * 1024.0
    return when {
        safe >= tb -> String.format(Locale.US, "%.2f ТБ", safe / tb)
        safe >= gb -> String.format(Locale.US, "%.2f ГБ", safe / gb)
        safe >= mb -> String.format(Locale.US, "%.1f МБ", safe / mb)
        safe >= kb -> String.format(Locale.US, "%.0f КБ", safe / kb)
        else -> "$safe Б"
    }
}

private fun formatSubscriptionExpiryRu(expireEpochSec: Long?): Pair<String, Boolean>? {
    if (expireEpochSec == null || expireEpochSec <= 0L) return null
    val expireMs = expireEpochSec * 1000L
    val dateStr = SimpleDateFormat("dd.MM.yyyy", Locale.getDefault()).format(Date(expireMs))
    val diffMs = expireMs - System.currentTimeMillis()
    if (diffMs <= 0L) {
        return "Истекла $dateStr" to true
    }
    val days = (diffMs / (24L * 60L * 60L * 1000L)).toInt()
    val suffix = when {
        days >= 1 -> "осталось $days дн."
        else -> {
            val hours = (diffMs / (60L * 60L * 1000L)).toInt().coerceAtLeast(1)
            "осталось $hours ч."
        }
    }
    return "Действует до $dateStr · $suffix" to (days <= 3)
}

@Composable
private fun V2RayNgServerCard(
    server: VpnServer,
    isSelected: Boolean,
    isTesting: Boolean,
    onClick: () -> Unit,
    onPingSingle: () -> Unit,
    onExportSingle: () -> Unit,
    onDelete: () -> Unit
) {
    val isByeDpi = server.protocol == VpnProtocol.BYEDPI
    val isTgWs = server.protocol == VpnProtocol.TG_WS_PROXY
    val isEmergency = isByeDpi || isTgWs
    // Classic v2rayNG profile card with crisp Material 3 surface + left selection accent bar
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surfaceVariant,
        border = BorderStroke(
            width = if (isSelected) 1.5.dp else 1.dp,
            color = when {
                isSelected -> EmeraldConnected
                isEmergency -> MaterialTheme.colorScheme.primary.copy(alpha = 0.5f)
                else -> MaterialTheme.colorScheme.outlineVariant
            }
        ),
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(IntrinsicSize.Min),
            verticalAlignment = Alignment.CenterVertically
        ) {
            // Iconic v2rayNG selection stripe
            Box(
                modifier = Modifier
                    .width(5.dp)
                    .fillMaxHeight()
                    .background(
                        when {
                            isSelected -> EmeraldConnected
                            isEmergency -> MaterialTheme.colorScheme.primary.copy(alpha = 0.65f)
                            else -> Color.Transparent
                        }
                    )
            )

            Row(
                modifier = Modifier
                    .weight(1f)
                    .padding(start = 12.dp, end = 8.dp, top = 12.dp, bottom = 12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = server.name,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 15.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        text = when {
                            isByeDpi -> "ByeDPI · Локальный обход DPI (без VPN · 0% в фоне)"
                            isTgWs -> "TG WS Proxy · Обход Telegram (tg-ws-proxy-rs · 0% в фоне)"
                            else -> "${server.protocol.label} · ${server.host}:${server.port}"
                        },
                        fontSize = 12.sp,
                        fontFamily = if (isEmergency) FontFamily.Default else FontFamily.Monospace,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                Spacer(modifier = Modifier.width(8.dp))

                val latencyLabel = when {
                    server.status == ServerStatus.FAILED -> "Сбой"
                    isEmergency && server.latencyMs != null -> "${server.latencyMs} мс"
                    isTgWs -> "ТГ-обход"
                    isByeDpi -> "Экстренный"
                    server.latencyMs != null -> "${server.latencyMs} мс"
                    else -> "—"
                }
                val latencyColor = when {
                    server.status == ServerStatus.FAILED -> CrimsonCutoff
                    isEmergency -> if (isSelected) EmeraldConnected else MaterialTheme.colorScheme.primary
                    server.latencyMs != null && server.latencyMs < 120 -> EmeraldConnected
                    server.latencyMs != null -> AmberWarning
                    else -> MaterialTheme.colorScheme.onSurfaceVariant
                }
                if (isTesting) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(16.dp),
                        strokeWidth = 2.dp
                    )
                } else {
                    Text(
                        text = latencyLabel,
                        fontSize = if (isEmergency && server.latencyMs == null && server.status != ServerStatus.FAILED) 11.sp else 13.sp,
                        fontWeight = FontWeight.Bold,
                        fontFamily = if (isEmergency && server.latencyMs == null) FontFamily.Default else FontFamily.Monospace,
                        color = latencyColor
                    )
                }

                if (isSelected) {
                    Spacer(modifier = Modifier.width(4.dp))
                    Icon(
                        imageVector = Icons.Rounded.Check,
                        contentDescription = "Активный сервер",
                        tint = EmeraldConnected,
                        modifier = Modifier.size(18.dp)
                    )
                }

                if (!isEmergency) {
                    IconButton(onClick = onPingSingle, enabled = !isTesting, modifier = Modifier.size(32.dp)) {
                        Icon(
                            imageVector = Icons.Rounded.Speed,
                            contentDescription = "Проверить сервер через Xray",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(17.dp)
                        )
                    }

                    IconButton(onClick = onExportSingle, modifier = Modifier.size(32.dp)) {
                        Icon(
                            imageVector = Icons.Rounded.ContentCopy,
                            contentDescription = "Скопировать или сохранить конфиг",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(16.dp)
                        )
                    }

                    IconButton(onClick = onDelete, modifier = Modifier.size(32.dp)) {
                        Icon(
                            imageVector = Icons.Rounded.DeleteOutline,
                            contentDescription = "Удалить профиль",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(17.dp)
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun RussianAppsTab(
    apps: List<RussianApp>,
    onToggleBypass: (String) -> Unit,
    onRemoveCustomApp: (String) -> Unit,
    onRescan: () -> Unit,
    onOpenAddCustomApp: () -> Unit
) {
    val bypassedCount = apps.count { it.bypassVpn }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        item(key = "ru_apps_header") {
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = MaterialTheme.colorScheme.surfaceVariant,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Обход VPN (РФ, Умный дом, Android Auto)",
                                fontWeight = FontWeight.Bold,
                                fontSize = 15.sp
                            )
                            Spacer(modifier = Modifier.height(4.dp))
                            Text(
                                text = "Только установленные на телефоне: ${apps.size} · в обходе VPN: $bypassedCount",
                                fontSize = 12.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        FilledTonalButton(onClick = onRescan, shape = RoundedCornerShape(12.dp)) {
                            Icon(Icons.Rounded.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("Скан", fontSize = 12.sp)
                        }
                    }

                    Button(
                        onClick = onOpenAddCustomApp,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Добавить своё приложение в обход VPN", fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }

        if (apps.isEmpty()) {
            item(key = "no_installed_ru_apps") {
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = "Установленные российские приложения или Android Auto не найдены. Нажмите «Добавить своё приложение», чтобы выбрать любое приложение вручную.",
                        fontSize = 13.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(16.dp)
                    )
                }
            }
        } else {
            items(items = apps, key = { it.packageName }) { app ->
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = app.appName,
                                fontWeight = FontWeight.SemiBold,
                                fontSize = 14.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = "${app.packageName} · ${app.category}",
                                fontSize = 11.sp,
                                fontFamily = FontFamily.Monospace,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        if (app.isCustom) {
                            IconButton(
                                onClick = { onRemoveCustomApp(app.packageName) },
                                modifier = Modifier.size(34.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.DeleteOutline,
                                    contentDescription = "Удалить из обхода",
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }
                        Switch(
                            checked = app.bypassVpn,
                            onCheckedChange = { onToggleBypass(app.packageName) }
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun RussianSitesTab(
    rules: List<RuDomainRule>,
    onToggleRule: (String) -> Unit,
    onAddDomain: (String) -> Unit
) {
    var testInput by remember { mutableStateOf("mos.ru") }
    var newDomainInput by remember { mutableStateOf("") }
    val (isDirect, reason) = remember(testInput, rules) {
        RuBypassEngine.shouldBypassDomain(testInput, rules)
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        item(key = "domain_tester") {
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = MaterialTheme.colorScheme.surfaceVariant,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Проверка маршрута сайта", fontWeight = FontWeight.Bold, fontSize = 15.sp)
                    OutlinedTextField(
                        value = testInput,
                        onValueChange = { testInput = it },
                        label = { Text("Домен (mos.ru, gosuslugi.ru, avito.ru...)") },
                        singleLine = true,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.fillMaxWidth()
                    )
                    Text(
                        text = reason,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = if (isDirect) EmeraldConnected else V2RayAccentBlue
                    )
                }
            }
        }

        item(key = "add_custom_domain") {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                OutlinedTextField(
                    value = newDomainInput,
                    onValueChange = { newDomainInput = it },
                    placeholder = { Text("Добавить сайт (пример: nalog.ru)") },
                    singleLine = true,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.weight(1f)
                )
                Button(
                    onClick = {
                        onAddDomain(newDomainInput)
                        newDomainInput = ""
                    }
                ) {
                    Text("ОК")
                }
            }
        }

        items(items = rules, key = { it.id }) { rule ->
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = MaterialTheme.colorScheme.surfaceVariant,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = rule.pattern,
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 14.sp,
                            fontFamily = FontFamily.Monospace
                        )
                        Text(
                            text = rule.description,
                            fontSize = 12.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(
                        checked = rule.enabled,
                        onCheckedChange = { onToggleRule(rule.id) }
                    )
                }
            }
        }
    }
}

@Composable
private fun WatchdogSettingsTab(
    settings: WatchdogSettings,
    themeMode: ThemeMode,
    dynamicColor: Boolean,
    appUpdateState: AppUpdateState,
    onUpdateSettings: (WatchdogSettings) -> Unit,
    onChangeTheme: (ThemeMode) -> Unit,
    onToggleDynamicColor: (Boolean) -> Unit,
    onTestFailover: () -> Unit,
    onSaveGithubRepo: (String) -> Unit,
    onCheckUpdates: () -> Unit,
    onDownloadAndInstallUpdate: () -> Unit,
    onOpenReleasesPage: () -> Unit
) {
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item(key = "github_updates_card") {
            var repoInput by remember(appUpdateState.githubRepo) {
                mutableStateOf(appUpdateState.githubRepo)
            }
            val sizeMb = remember(appUpdateState.apkSizeBytes) {
                appUpdateState.apkSizeBytes?.let { bytes ->
                    String.format(Locale.US, "%.1f МБ", bytes / (1024.0 * 1024.0))
                }
            }

            Surface(
                shape = RoundedCornerShape(18.dp),
                color = MaterialTheme.colorScheme.surfaceVariant,
                border = BorderStroke(
                    width = 1.dp,
                    color = if (appUpdateState.updateAvailable) {
                        MaterialTheme.colorScheme.primary.copy(alpha = 0.55f)
                    } else {
                        MaterialTheme.colorScheme.outlineVariant
                    }
                ),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = Icons.Rounded.SystemUpdate,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(20.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Обновления с GitHub Releases",
                                fontWeight = FontWeight.Bold,
                                fontSize = 15.sp
                            )
                            Text(
                                text = "Текущая версия: ${appUpdateState.currentVersionName} (release #${appUpdateState.currentVersionCode})",
                                fontSize = 11.sp,
                                fontFamily = FontFamily.Monospace,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        OutlinedTextField(
                            value = repoInput,
                            onValueChange = { repoInput = it },
                            label = { Text("GitHub репозиторий (owner/repo)", fontSize = 12.sp) },
                            placeholder = { Text("PixelUzer/ekstremistov-net-vpn", fontSize = 12.sp) },
                            singleLine = true,
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.weight(1f)
                        )
                        Button(
                            onClick = { onSaveGithubRepo(repoInput) },
                            shape = RoundedCornerShape(12.dp)
                        ) {
                            Text("ОК")
                        }
                    }

                    if (!appUpdateState.statusMessage.isNullOrBlank()) {
                        Text(
                            text = appUpdateState.statusMessage,
                            fontSize = 12.sp,
                            color = if (appUpdateState.updateAvailable) EmeraldConnected else MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    if (!appUpdateState.errorMessage.isNullOrBlank()) {
                        Text(
                            text = appUpdateState.errorMessage,
                            fontSize = 12.sp,
                            color = CrimsonCutoff
                        )
                    }

                    if (appUpdateState.updateAvailable && !appUpdateState.releaseNotes.isNullOrBlank()) {
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = MaterialTheme.colorScheme.background,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                text = appUpdateState.releaseNotes.take(450),
                                fontSize = 11.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(10.dp)
                            )
                        }
                    }

                    if (appUpdateState.isDownloading) {
                        LinearProgressIndicator(
                            progress = { (appUpdateState.downloadProgress / 100f).coerceIn(0f, 1f) },
                            modifier = Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(4.dp))
                        )
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        FilledTonalButton(
                            onClick = onCheckUpdates,
                            enabled = !appUpdateState.isChecking && !appUpdateState.isDownloading,
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.weight(1f)
                        ) {
                            if (appUpdateState.isChecking) {
                                CircularProgressIndicator(modifier = Modifier.size(14.dp), strokeWidth = 2.dp)
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("Поиск...", fontSize = 12.sp, maxLines = 1)
                            } else {
                                Icon(Icons.Rounded.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("Проверить обновления", fontSize = 12.sp, maxLines = 1)
                            }
                        }

                        if (appUpdateState.updateAvailable) {
                            Button(
                                onClick = onDownloadAndInstallUpdate,
                                enabled = !appUpdateState.isDownloading,
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier.weight(1f)
                            ) {
                                val label = when {
                                    !appUpdateState.downloadedApkPath.isNullOrBlank() -> "Установить"
                                    sizeMb != null -> "Обновить ($sizeMb)"
                                    else -> "Обновить"
                                }
                                Text(label, fontSize = 12.sp, maxLines = 1)
                            }
                        } else if (appUpdateState.githubRepo.isNotBlank()) {
                            OutlinedButton(
                                onClick = onOpenReleasesPage,
                                shape = RoundedCornerShape(12.dp)
                            ) {
                                Icon(Icons.Rounded.OpenInNew, contentDescription = null, modifier = Modifier.size(15.dp))
                                Spacer(modifier = Modifier.width(4.dp))
                                Text("Releases", fontSize = 12.sp, maxLines = 1)
                            }
                        }
                    }

                    Text(
                        text = "Проверка выполняется только при запуске (не чаще 1 раза в 12 ч) или по кнопке — без фоновой нагрузки. Устанавливается только релизная сборка APK поверх текущей с сохранением конфигов.",
                        fontSize = 11.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }

        item(key = "theme_card") {
            Surface(
                shape = RoundedCornerShape(18.dp),
                color = MaterialTheme.colorScheme.surfaceVariant,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("Material 3 и True Dark AMOLED", fontWeight = FontWeight.Bold, fontSize = 15.sp)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        ThemeMode.entries.forEach { mode ->
                            val selected = themeMode == mode
                            Button(
                                onClick = { onChangeTheme(mode) },
                                modifier = Modifier.weight(1f),
                                shape = RoundedCornerShape(12.dp),
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = if (selected) MaterialTheme.colorScheme.primary
                                    else MaterialTheme.colorScheme.background,
                                    contentColor = if (selected) Color.White
                                    else MaterialTheme.colorScheme.onSurface
                                ),
                                contentPadding = PaddingValues(vertical = 10.dp, horizontal = 4.dp)
                            ) {
                                Text(mode.label, fontSize = 12.sp, maxLines = 1)
                            }
                        }
                    }
                    HorizontalDivider()
                    SettingSwitchRow(
                        title = "Material You (Dynamic Color, сохраняя #000 в AMOLED)",
                        checked = dynamicColor,
                        onCheckedChange = onToggleDynamicColor
                    )
                }
            }
        }

        item(key = "watchdog_card") {
            var pingThresholdInput by remember(settings.pingMaxResponseMs) {
                mutableStateOf(settings.pingMaxResponseMs.toString())
            }
            val pingPresets = listOf(50, 80, 120, 200)

            Surface(
                shape = RoundedCornerShape(18.dp),
                color = MaterialTheme.colorScheme.surfaceVariant,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("Watchdog автопереключения (Telegram + Google)", fontWeight = FontWeight.Bold, fontSize = 15.sp)
                    Text(
                        text = "Проверяет доступность Telegram и Google. При отсутствии интернета на устройстве перебор серверов сразу останавливается. Если рабочих нет — полностью отключает VPN и отправляет уведомление Android 16.",
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    HorizontalDivider()
                    SettingSwitchRow(
                        title = "Автопереключение Watchdog",
                        checked = settings.enabled,
                        onCheckedChange = { onUpdateSettings(settings.copy(enabled = it)) }
                    )
                    SettingSwitchRow(
                        title = "Пинг Telegram (api.telegram.org)",
                        checked = settings.checkTelegram,
                        onCheckedChange = { onUpdateSettings(settings.copy(checkTelegram = it)) }
                    )
                    SettingSwitchRow(
                        title = "Пинг Google (www.google.com)",
                        checked = settings.checkGoogle,
                        onCheckedChange = { onUpdateSettings(settings.copy(checkGoogle = it)) }
                    )
                    SettingSwitchRow(
                        title = "Отключить VPN, если рабочих нет",
                        checked = settings.autoDisconnectWhenEmpty,
                        onCheckedChange = { onUpdateSettings(settings.copy(autoDisconnectWhenEmpty = it)) }
                    )
                    HorizontalDivider()
                    Text(
                        text = "Макс. время ответа сервера (пинг): ${settings.pingMaxResponseMs} мс",
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 13.sp,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = "Если сервер не отвечает за указанное время, проверка сразу переходит к следующему. Быстрые пресеты: 50 / 80 / 120 / 200 мс (ручной ввод 30–1500 мс, по умолчанию 120 мс).",
                        fontSize = 11.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        pingPresets.forEach { ms ->
                            FilterChip(
                                selected = settings.pingMaxResponseMs == ms,
                                onClick = {
                                    pingThresholdInput = ms.toString()
                                    onUpdateSettings(settings.copy(pingMaxResponseMs = ms))
                                },
                                label = { Text("${ms}мс", fontSize = 11.sp, maxLines = 1) },
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        OutlinedTextField(
                            value = pingThresholdInput,
                            onValueChange = { value ->
                                pingThresholdInput = value.filter { it.isDigit() }.take(4)
                            },
                            label = { Text("Порог пинга (30–1500 мс)", fontSize = 12.sp) },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            singleLine = true,
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.weight(1f)
                        )
                        Button(
                            onClick = {
                                val parsed = pingThresholdInput.toIntOrNull()?.coerceIn(30, 1500)
                                if (parsed != null) {
                                    pingThresholdInput = parsed.toString()
                                    onUpdateSettings(settings.copy(pingMaxResponseMs = parsed))
                                }
                            },
                            shape = RoundedCornerShape(12.dp)
                        ) {
                            Text("ОК")
                        }
                    }
                    HorizontalDivider()
                    SettingSwitchRow(
                        title = "Серверы в РФ (Москва / Россия) — в конец автосмены",
                        checked = settings.deprioritizeRussiaInFailover,
                        onCheckedChange = { onUpdateSettings(settings.copy(deprioritizeRussiaInFailover = it)) }
                    )
                    Text(
                        text = "При автопереключении серверы РФ пробуются только как крайний вариант, если зарубежные недоступны. Порядок в основном списке после пинга не меняется. В фоне при выключенном экране Watchdog автоматически замедляется до 5–8 мин для экономии заряда.",
                        fontSize = 11.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    OutlinedButton(
                        onClick = onTestFailover,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("Проверить переключение на следующий сервер")
                    }
                }
            }
        }

        item(key = "auto_reconnect_card") {
            var reconnectMinutesInput by remember(settings.autoReconnectIntervalMinutes) {
                mutableStateOf(settings.autoReconnectIntervalMinutes.toString())
            }
            val reconnectPresets = listOf(5, 10, 15, 20, 30)

            Surface(
                shape = RoundedCornerShape(18.dp),
                color = MaterialTheme.colorScheme.surfaceVariant,
                border = BorderStroke(
                    width = 1.dp,
                    color = if (settings.autoReconnectOnError) {
                        MaterialTheme.colorScheme.primary.copy(alpha = 0.45f)
                    } else {
                        MaterialTheme.colorScheme.outlineVariant
                    }
                ),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        text = "Авто-восстановление после ошибки",
                        fontWeight = FontWeight.Bold,
                        fontSize = 15.sp
                    )
                    SettingSwitchRow(
                        title = "Автоматически включать VPN после сбоя",
                        checked = settings.autoReconnectOnError,
                        onCheckedChange = { enabled ->
                            onUpdateSettings(settings.copy(autoReconnectOnError = enabled))
                        }
                    )
                    Text(
                        text = "Если VPN отключился по ошибке (а не вручную), раз в указанное время приложение проверит наличие интернета и попытается найти рабочий сервер. Если сети нет — поиск даже не запускается.",
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    if (settings.autoReconnectOnError) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            reconnectPresets.forEach { mins ->
                                FilterChip(
                                    selected = settings.autoReconnectIntervalMinutes == mins,
                                    onClick = {
                                        reconnectMinutesInput = mins.toString()
                                        onUpdateSettings(settings.copy(autoReconnectIntervalMinutes = mins))
                                    },
                                    label = { Text("${mins}м", fontSize = 12.sp, maxLines = 1) },
                                    modifier = Modifier.weight(1f)
                                )
                            }
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            OutlinedTextField(
                                value = reconnectMinutesInput,
                                onValueChange = { value ->
                                    reconnectMinutesInput = value.filter { it.isDigit() }.take(3)
                                },
                                label = { Text("Интервал (5–120 мин)", fontSize = 12.sp) },
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                singleLine = true,
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier.weight(1f)
                            )
                            Button(
                                onClick = {
                                    val parsed = reconnectMinutesInput.toIntOrNull()?.coerceIn(5, 120)
                                    if (parsed != null) {
                                        reconnectMinutesInput = parsed.toString()
                                        onUpdateSettings(settings.copy(autoReconnectIntervalMinutes = parsed))
                                    }
                                },
                                shape = RoundedCornerShape(12.dp)
                            ) {
                                Text("ОК")
                            }
                        }
                        Text(
                            text = "По умолчанию: каждые 15 мин. При активном режиме энергосбережения Android интервал автоматически увеличивается минимум до 20 мин.",
                            fontSize = 11.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }

        item(key = "notification_pause_card") {
            var customMinutesInput by remember(settings.pauseDurationMinutes) {
                mutableStateOf(settings.pauseDurationMinutes.toString())
            }
            val presets = listOf(5, 10, 15, 30, 60)

            Surface(
                shape = RoundedCornerShape(18.dp),
                color = MaterialTheme.colorScheme.surfaceVariant,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        text = "Пауза VPN из уведомления",
                        fontWeight = FontWeight.Bold,
                        fontSize = 15.sp
                    )
                    Text(
                        text = "Через сколько минут туннель автоматически включится обратно после нажатия «Откл. на ${settings.pauseDurationMinutes} мин» в уведомлении.",
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        presets.forEach { mins ->
                            FilterChip(
                                selected = settings.pauseDurationMinutes == mins,
                                onClick = {
                                    customMinutesInput = mins.toString()
                                    onUpdateSettings(settings.copy(pauseDurationMinutes = mins))
                                },
                                label = { Text("${mins}м", fontSize = 12.sp, maxLines = 1) },
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        OutlinedTextField(
                            value = customMinutesInput,
                            onValueChange = { value ->
                                customMinutesInput = value.filter { it.isDigit() }.take(3)
                            },
                            label = { Text("Своё время (1–720 мин)", fontSize = 12.sp) },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            singleLine = true,
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.weight(1f)
                        )
                        Button(
                            onClick = {
                                val parsed = customMinutesInput.toIntOrNull()?.coerceIn(1, 720)
                                if (parsed != null) {
                                    customMinutesInput = parsed.toString()
                                    onUpdateSettings(settings.copy(pauseDurationMinutes = parsed))
                                }
                            },
                            shape = RoundedCornerShape(12.dp)
                        ) {
                            Text("ОК")
                        }
                    }
                }
            }
        }

        item(key = "experimental_features_card") {
            var byeDpiArgsInput by remember(settings.byeDpiCmdArgs) {
                mutableStateOf(settings.byeDpiCmdArgs)
            }
            var tgWsCfDomainInput by remember(settings.tgWsCustomCfDomain) {
                mutableStateOf(settings.tgWsCustomCfDomain)
            }

            Surface(
                shape = RoundedCornerShape(18.dp),
                color = MaterialTheme.colorScheme.surfaceVariant,
                border = BorderStroke(
                    width = 1.dp,
                    color = if (settings.experimentalFeaturesEnabled) {
                        MaterialTheme.colorScheme.primary.copy(alpha = 0.45f)
                    } else {
                        MaterialTheme.colorScheme.outlineVariant
                    }
                ),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        text = "Экспериментальные функции",
                        fontWeight = FontWeight.Bold,
                        fontSize = 15.sp
                    )
                    SettingSwitchRow(
                        title = "Включить экспериментальные функции",
                        checked = settings.experimentalFeaturesEnabled,
                        onCheckedChange = { enabled ->
                            onUpdateSettings(settings.copy(experimentalFeaturesEnabled = enabled))
                        }
                    )
                    Text(
                        text = "По умолчанию экспериментальные модули скрыты и отключены. В простое не запускаются и не расходуют заряд.",
                        fontSize = 11.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )

                    if (settings.experimentalFeaturesEnabled) {
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                        SettingSwitchRow(
                            title = "Экстренный режим ByeDPI (обход DPI без VPN)",
                            checked = settings.byeDpiEmergencyEnabled,
                            onCheckedChange = { enabled ->
                                onUpdateSettings(settings.copy(byeDpiEmergencyEnabled = enabled))
                            }
                        )
                        Text(
                            text = "Интеграция ByeDPI / ByeByeDPI: доступ к заблокированным ресурсам без рабочего VPN-конфига. Закрепляется выше всех серверов с флагом 🇷🇺, в фоне не грузит систему. Логи пишутся на вкладку «Логи» → ByeDPI.",
                            fontSize = 11.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )

                        if (settings.byeDpiEmergencyEnabled) {
                            Text(
                                text = "Стратегия обхода DPI (ciadpi):",
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            ByeDpiCoreBridge.PRESETS.chunked(2).forEach { rowPresets ->
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    rowPresets.forEach { (label, args) ->
                                        FilterChip(
                                            selected = settings.byeDpiCmdArgs.trim() == args,
                                            onClick = {
                                                byeDpiArgsInput = args
                                                onUpdateSettings(settings.copy(byeDpiCmdArgs = args))
                                            },
                                            label = { Text(label, fontSize = 12.sp, maxLines = 1) },
                                            modifier = Modifier.weight(1f)
                                        )
                                    }
                                }
                            }
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                OutlinedTextField(
                                    value = byeDpiArgsInput,
                                    onValueChange = { byeDpiArgsInput = it },
                                    label = { Text("Аргументы ByeDPI", fontSize = 12.sp) },
                                    singleLine = true,
                                    shape = RoundedCornerShape(12.dp),
                                    modifier = Modifier.weight(1f)
                                )
                                Button(
                                    onClick = {
                                        val clean = byeDpiArgsInput.trim().ifBlank { ByeDpiCoreBridge.DEFAULT_ARGS }
                                        byeDpiArgsInput = clean
                                        onUpdateSettings(settings.copy(byeDpiCmdArgs = clean))
                                    },
                                    shape = RoundedCornerShape(12.dp)
                                ) {
                                    Text("ОК")
                                }
                            }
                        }

                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                        SettingSwitchRow(
                            title = "Обход Telegram без VPN (TG WS Proxy)",
                            checked = settings.tgWsProxyEnabled,
                            onCheckedChange = { enabled ->
                                onUpdateSettings(settings.copy(tgWsProxyEnabled = enabled))
                            }
                        )
                        Text(
                            text = "На базе valnesfjord/tg-ws-proxy-rs: туннелирует трафик Telegram MTProto через WebSocket (wss://kws*.web.telegram.org/apiws) без VPN-конфигов, остальные сайты идут напрямую. Закрепляется вверху списка с флагом 🇷🇺, 0% нагрузки в фоне. Логи: «Логи» → TG WS.",
                            fontSize = 11.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )

                        if (settings.tgWsProxyEnabled) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                OutlinedTextField(
                                    value = tgWsCfDomainInput,
                                    onValueChange = { tgWsCfDomainInput = it },
                                    label = { Text("Cloudflare-домен (необяз.)", fontSize = 12.sp) },
                                    placeholder = { Text("по умолч. web.telegram.org", fontSize = 12.sp) },
                                    singleLine = true,
                                    shape = RoundedCornerShape(12.dp),
                                    modifier = Modifier.weight(1f)
                                )
                                Button(
                                    onClick = {
                                        val clean = tgWsCfDomainInput.trim()
                                        tgWsCfDomainInput = clean
                                        onUpdateSettings(settings.copy(tgWsCustomCfDomain = clean))
                                    },
                                    shape = RoundedCornerShape(12.dp)
                                ) {
                                    Text("ОК")
                                }
                            }
                            Text(
                                text = "Локальный адрес при работе: ${TgWsProxyBridge.TG_WS_HOST}:${TgWsProxyBridge.TG_WS_PORT} (подхватывается автоматически через туннель, настройка в Telegram не требуется).",
                                fontSize = 11.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }

                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                        SettingSwitchRow(
                            title = "Бесплатные серверы (${ExperimentalFreeServers.RAW_URIS.size} шт.)",
                            checked = settings.freeExperimentalServersEnabled,
                            onCheckedChange = { enabled ->
                                onUpdateSettings(settings.copy(freeExperimentalServersEnabled = enabled))
                            }
                        )
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = AmberWarning.copy(alpha = 0.14f),
                            border = BorderStroke(1.dp, AmberWarning.copy(alpha = 0.45f)),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier.padding(10.dp),
                                verticalAlignment = Alignment.Top
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.WarningAmber,
                                    contentDescription = null,
                                    tint = AmberWarning,
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(
                                    text = ExperimentalFreeServers.DISCLAIMER_TEXT,
                                    fontSize = 11.sp,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                            }
                        }

                        if (settings.byeDpiEmergencyEnabled && settings.tgWsProxyEnabled) {
                            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                            Text(
                                text = "Автовыбор при сбое всех VPN-серверов:",
                                fontSize = 13.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                text = "Выберите, что Watchdog запустит автоматически, если ни один VPN-сервер из подписки не ответил.",
                                fontSize = 11.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            EmergencyFallbackPriority.entries.chunked(2).forEach { rowItems ->
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    rowItems.forEach { priority ->
                                        FilterChip(
                                            selected = settings.emergencyFallbackPriority == priority,
                                            onClick = {
                                                onUpdateSettings(settings.copy(emergencyFallbackPriority = priority))
                                            },
                                            label = { Text(priority.label, fontSize = 12.sp, maxLines = 1) },
                                            modifier = Modifier.weight(1f)
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun DiagnosticLogsTab(
    selfCheck: CoreSelfCheck?,
    records: List<DiagnosticLogRecord>,
    onRefreshCheck: () -> Unit,
    onCopyReport: () -> Unit,
    onShareLogs: () -> Unit,
    onClearLogs: () -> Unit
) {
    var filterMode by remember { mutableStateOf("ALL") } // ALL | ERRORS | CORE | VPN | BYEDPI | TG_WS

    val filtered = remember(records, filterMode) {
        when (filterMode) {
            "ERRORS" -> records.filter {
                it.severity == LogSeverity.ERROR || it.severity == LogSeverity.CRASH || it.severity == LogSeverity.WARN
            }
            "CORE" -> records.filter { it.category == LogCategory.CORE }
            "VPN" -> records.filter { it.category == LogCategory.VPN || it.category == LogCategory.WATCHDOG }
            "BYEDPI" -> records.filter { it.category == LogCategory.BYEDPI }
            "TG_WS" -> records.filter { it.category == LogCategory.TG_WS }
            else -> records
        }
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        // Core & Android 16 Self-Check Diagnostic Card
        item(key = "self_check_card") {
            Surface(
                shape = RoundedCornerShape(18.dp),
                color = MaterialTheme.colorScheme.surfaceVariant,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "Самодиагностика v2rayNG Core",
                            fontWeight = FontWeight.Bold,
                            fontSize = 15.sp,
                            modifier = Modifier.weight(1f)
                        )
                        IconButton(onClick = onRefreshCheck, modifier = Modifier.size(32.dp)) {
                            Icon(Icons.Rounded.Refresh, contentDescription = "Обновить диагностику", modifier = Modifier.size(18.dp))
                        }
                    }

                    if (selfCheck != null) {
                        DiagStatusLine(
                            label = "Android / ABI",
                            value = "Android ${selfCheck.androidVersion} (API ${selfCheck.apiLevel}) · ${selfCheck.supportedAbis}",
                            ok = true
                        )
                        DiagStatusLine(
                            label = "Ядро Xray (libv2ray.aar)",
                            value = selfCheck.libv2rayVersion,
                            ok = selfCheck.libv2rayPresent
                        )
                        DiagStatusLine(
                            label = "Базы маршрутизации РФ",
                            value = "geoip.dat: ${if (selfCheck.geoipReady) "ОК" else "НЕТ"} · geosite.dat: ${if (selfCheck.geositeReady) "ОК" else "НЕТ"}",
                            ok = selfCheck.geoipReady && selfCheck.geositeReady
                        )
                        if (selfCheck.lastCrashTimestamp != null) {
                            DiagStatusLine(
                                label = "Последний краш",
                                value = selfCheck.lastCrashTimestamp,
                                ok = false
                            )
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Button(
                            onClick = onCopyReport,
                            modifier = Modifier.weight(1f),
                            shape = RoundedCornerShape(12.dp),
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 10.dp)
                        ) {
                            Icon(Icons.Rounded.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Скопировать отчёт", fontSize = 12.sp, maxLines = 1)
                        }
                        FilledTonalButton(
                            onClick = onShareLogs,
                            shape = RoundedCornerShape(12.dp),
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp)
                        ) {
                            Icon(Icons.Rounded.Share, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("Файл", fontSize = 12.sp, maxLines = 1)
                        }
                        OutlinedButton(
                            onClick = onClearLogs,
                            shape = RoundedCornerShape(12.dp),
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 10.dp)
                        ) {
                            Icon(Icons.Rounded.DeleteOutline, contentDescription = "Очистить логи", modifier = Modifier.size(16.dp))
                        }
                    }
                }
            }
        }

        // Filter Chips (scrollable horizontally for ByeDPI & TG WS categories)
        item(key = "log_filters") {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                listOf(
                    "ALL" to "Все (${records.size})",
                    "ERRORS" to "Ошибки",
                    "BYEDPI" to "ByeDPI",
                    "TG_WS" to "TG WS",
                    "CORE" to "Xray",
                    "VPN" to "VPN"
                ).forEach { (id, label) ->
                    FilterChip(
                        selected = filterMode == id,
                        onClick = { filterMode = id },
                        label = { Text(label, fontSize = 12.sp, maxLines = 1) }
                    )
                }
            }
        }

        if (filtered.isEmpty()) {
            item(key = "no_logs") {
                Text(
                    text = "Записей по выбранному фильтру пока нет.",
                    fontSize = 13.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(vertical = 12.dp)
                )
            }
        } else {
            items(items = filtered, key = { it.id }) { rec ->
                val sevColor = when (rec.severity) {
                    LogSeverity.CRASH, LogSeverity.ERROR -> CrimsonCutoff
                    LogSeverity.WARN -> AmberWarning
                    LogSeverity.INFO -> EmeraldConnected
                    LogSeverity.DEBUG -> MaterialTheme.colorScheme.onSurfaceVariant
                }
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant,
                    border = BorderStroke(
                        1.dp,
                        if (rec.severity == LogSeverity.ERROR || rec.severity == LogSeverity.CRASH)
                            CrimsonCutoff.copy(alpha = 0.5f)
                        else MaterialTheme.colorScheme.outlineVariant
                    ),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = "[${rec.severity.tag}] ${rec.category.label}",
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold,
                                fontFamily = FontFamily.Monospace,
                                color = sevColor
                            )
                            Text(
                                text = rec.timestamp,
                                fontSize = 10.sp,
                                fontFamily = FontFamily.Monospace,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Text(
                            text = rec.message,
                            fontSize = 12.sp,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        if (!rec.stackTrace.isNullOrBlank()) {
                            Surface(
                                shape = RoundedCornerShape(8.dp),
                                color = MaterialTheme.colorScheme.background,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text(
                                    text = rec.stackTrace.take(900),
                                    fontSize = 10.sp,
                                    fontFamily = FontFamily.Monospace,
                                    color = CrimsonCutoff,
                                    modifier = Modifier.padding(8.dp)
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun DiagStatusLine(label: String, value: String, ok: Boolean) {
    Column {
        Text(text = label, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(
            text = value,
            fontSize = 12.sp,
            fontFamily = FontFamily.Monospace,
            fontWeight = FontWeight.SemiBold,
            color = if (ok) EmeraldConnected else CrimsonCutoff
        )
    }
}

@Composable
private fun SettingSwitchRow(
    title: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(text = title, fontSize = 14.sp, modifier = Modifier.weight(1f))
        Spacer(modifier = Modifier.width(8.dp))
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}

@Composable
private fun AddSubscriptionDialog(
    isImporting: Boolean,
    errorText: String?,
    onDismiss: () -> Unit,
    onImportFromClipboard: (String) -> Unit,
    onImportFromTxtFile: (Uri, String) -> Unit,
    onSubmit: (String, String) -> Unit
) {
    var inputText by remember { mutableStateOf("") }
    var groupName by remember { mutableStateOf("") }

    val txtFilePicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri != null) {
            onImportFromTxtFile(uri, groupName)
        }
    }

    val looksLikeSubscriptionUrl = remember(inputText) {
        val t = inputText.trim()
        (t.startsWith("http://") || t.startsWith("https://")) && !t.contains("\n")
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Добавить подписку или конфиги", fontWeight = FontWeight.Bold) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = groupName,
                    onValueChange = { groupName = it },
                    label = {
                        Text(
                            if (looksLikeSubscriptionUrl) "Название подписки (необяз.)"
                            else "Название группы конфигов"
                        )
                    },
                    placeholder = {
                        Text(
                            if (looksLikeSubscriptionUrl) "Подтянется из шапки подписки"
                            else "Например: Мои конфиги (или имя .txt)",
                            fontSize = 13.sp
                        )
                    },
                    singleLine = true,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedButton(
                    onClick = {
                        txtFilePicker.launch(
                            arrayOf("text/plain", "text/*", "application/octet-stream")
                        )
                    },
                    enabled = !isImporting,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(
                        imageVector = Icons.Rounded.UploadFile,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Импорт из .txt файла", fontSize = 12.sp)
                }
                OutlinedButton(
                    onClick = { onImportFromClipboard(groupName) },
                    enabled = !isImporting,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(
                        imageVector = Icons.Rounded.ContentCopy,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Импорт напрямую из буфера (600+ без обрезки)", fontSize = 12.sp)
                }
                OutlinedTextField(
                    value = inputText,
                    onValueChange = { inputText = it },
                    label = { Text("Ссылка https://... или vless:// / vmess:// / trojan://") },
                    minLines = 4,
                    maxLines = 6,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth()
                )
                Text(
                    text = if (looksLikeSubscriptionUrl) {
                        "Определена подписка: шапка с трафиком, сроком действия и названием подтянется автоматически. При обновлении дубликаты не создаются."
                    } else {
                        "Можно выбрать .txt файл с конфигами или вставить их из буфера. Если название группы не указано, при импорте из файла оно возьмётся из имени .txt."
                    },
                    fontSize = 11.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                if (errorText != null) {
                    Text(text = errorText, color = CrimsonCutoff, fontSize = 12.sp)
                }
            }
        },
        confirmButton = {
            Button(
                onClick = { onSubmit(inputText, groupName) },
                enabled = !isImporting
            ) {
                if (isImporting) {
                    CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp, color = Color.White)
                } else {
                    Text("Добавить")
                }
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Отмена")
            }
        }
    )
}

@Composable
private fun AddCustomAppDialog(
    installedApps: List<InstalledAppInfo>,
    isLoading: Boolean,
    alreadyAddedPackages: Set<String>,
    onAddApp: (InstalledAppInfo) -> Unit,
    onDismiss: () -> Unit
) {
    var query by remember { mutableStateOf("") }
    var showSystemApps by remember { mutableStateOf(false) }

    val filtered = remember(installedApps, query, showSystemApps) {
        val q = query.trim().lowercase()
        installedApps.filter { app ->
            (showSystemApps || !app.isSystemApp) &&
                (q.isEmpty() ||
                    app.appName.lowercase().contains(q) ||
                    app.packageName.lowercase().contains(q))
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Добавить приложение в обход", fontWeight = FontWeight.Bold) },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    placeholder = { Text("Поиск приложения...", fontSize = 13.sp) },
                    leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null) },
                    singleLine = true,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth()
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Показать системные (${installedApps.count { it.isSystemApp }})",
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.weight(1f)
                    )
                    Switch(
                        checked = showSystemApps,
                        onCheckedChange = { showSystemApps = it }
                    )
                }

                if (isLoading) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(180.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        CircularProgressIndicator()
                    }
                } else {
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 320.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        items(items = filtered, key = { it.packageName }) { app ->
                            val isAdded = alreadyAddedPackages.contains(app.packageName)
                            Surface(
                                shape = RoundedCornerShape(10.dp),
                                color = MaterialTheme.colorScheme.surfaceVariant,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable(enabled = !isAdded) { onAddApp(app) }
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 10.dp, vertical = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = app.appName,
                                            fontSize = 13.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Text(
                                            text = app.packageName,
                                            fontSize = 10.sp,
                                            fontFamily = FontFamily.Monospace,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                    Spacer(modifier = Modifier.width(8.dp))
                                    if (isAdded) {
                                        Icon(
                                            imageVector = Icons.Rounded.Check,
                                            contentDescription = "Уже в обходе",
                                            tint = EmeraldConnected,
                                            modifier = Modifier.size(18.dp)
                                        )
                                    } else {
                                        Icon(
                                            imageVector = Icons.Rounded.Add,
                                            contentDescription = "Добавить",
                                            tint = MaterialTheme.colorScheme.primary,
                                            modifier = Modifier.size(20.dp)
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text("Готово")
            }
        }
    )
}
