package ru.ruflow.v2raytun.vpn

import android.app.PendingIntent
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.VpnService
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import ru.ruflow.v2raytun.MainActivity
import ru.ruflow.v2raytun.core.DiagnosticLogger
import ru.ruflow.v2raytun.model.ConnectionState
import ru.ruflow.v2raytun.model.LogCategory
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

object QuickSettingsTileUpdater {
    fun requestUpdateAll(context: Context) {
        val appCtx = context.applicationContext
        runCatching {
            TileService.requestListeningState(
                appCtx,
                ComponentName(appCtx, VpnToggleTileService::class.java)
            )
        }
        runCatching {
            TileService.requestListeningState(
                appCtx,
                ComponentName(appCtx, VpnPauseTileService::class.java)
            )
        }
    }
}

private fun TileService.openMainActivityFromTile(autoConnect: Boolean, requestCode: Int) {
    val intent = Intent(this, MainActivity::class.java).apply {
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        if (autoConnect) putExtra(MainActivity.EXTRA_AUTO_CONNECT, true)
    }
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
        val pi = PendingIntent.getActivity(
            this,
            requestCode,
            intent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        startActivityAndCollapse(pi)
    } else {
        @Suppress("DEPRECATION")
        startActivityAndCollapse(intent)
    }
}

private fun TileService.applyTileAppearance(state: Int, label: String, subtitle: String) {
    val tile = qsTile ?: return
    // Guarantee tiles are always ACTIVE or INACTIVE (never gray/unclickable)
    tile.state = if (state == Tile.STATE_ACTIVE) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
    tile.label = label
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
        tile.subtitle = subtitle
    }
    tile.updateTile()
}

private fun TileService.startVpnFromTile(
    tileName: String,
    requestCode: Int
): Boolean {
    val prepareIntent = runCatching { VpnService.prepare(this) }.getOrNull()
    if (prepareIntent != null) {
        DiagnosticLogger.info(LogCategory.VPN, "Quick Settings ($tileName): требуется разрешение VPN, открываю приложение")
        openMainActivityFromTile(autoConnect = true, requestCode = requestCode)
        return false
    }

    if (VpnRuntimeState.serverPool.isEmpty()) {
        DiagnosticLogger.warn(LogCategory.VPN, "Quick Settings ($tileName): нет серверов, открываю приложение")
        openMainActivityFromTile(autoConnect = false, requestCode = requestCode + 1)
        return false
    }

    DiagnosticLogger.info(LogCategory.VPN, "Quick Settings ($tileName): запуск VPN")
    VpnRuntimeState.setConnectionState(ConnectionState.CONNECTING, this)
    val startIntent = Intent(this, RuFlowVpnService::class.java).apply {
        action = RuFlowVpnService.ACTION_START
    }
    return runCatching {
        ContextCompat.startForegroundService(this, startIntent)
        true
    }.onFailure { err ->
        DiagnosticLogger.error(LogCategory.VPN, "Ошибка запуска VPN из Quick Settings ($tileName): ${err.message}", err)
    }.getOrDefault(false)
}

/**
 * Quick Settings Tile #1: Full VPN ON / Full VPN OFF.
 * Synchronizes both via live StateFlow AND periodic OS `TRANSPORT_VPN` reconciliation while the QS panel is open,
 * so it NEVER desynchronizes even if Android kills/restarts the UI process in background.
 */
class VpnToggleTileService : TileService() {

    private var observeJob: Job? = null
    private val tileScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    override fun onTileAdded() {
        super.onTileAdded()
        VpnRuntimeState.hydrateLightweightForTile(this)
        renderTileState()
    }

    override fun onStartListening() {
        super.onStartListening()
        VpnRuntimeState.hydrateLightweightForTile(this)
        renderTileState()
        observeJob?.cancel()
        observeJob = tileScope.launch {
            launch {
                combine(
                    VpnRuntimeState.connectionState,
                    VpnRuntimeState.activeServer,
                    VpnRuntimeState.pauseResumeAtMillis
                ) { _, _, _ -> Unit }.collect {
                    renderTileState()
                }
            }
            // While QS shade is open, re-verify actual Android VPN transport every 1.2s so tile never lags or desyncs
            while (isActive) {
                delay(1200L)
                VpnRuntimeState.hydrateLightweightForTile(this@VpnToggleTileService)
                renderTileState()
            }
        }
    }

    override fun onStopListening() {
        observeJob?.cancel()
        observeJob = null
        super.onStopListening()
    }

    override fun onDestroy() {
        observeJob?.cancel()
        tileScope.cancel()
        super.onDestroy()
    }

    override fun onClick() {
        super.onClick()
        VpnRuntimeState.hydrateLightweightForTile(this)
        val state = VpnRuntimeState.connectionState.value
        val isActive = state == ConnectionState.CONNECTED ||
            state == ConnectionState.CONNECTING ||
            state == ConnectionState.SWITCHING ||
            VpnRuntimeState.hasActiveSystemVpnTransport(this)

        if (isActive) {
            DiagnosticLogger.info(LogCategory.VPN, "Quick Settings (Вкл/Выкл): полное отключение VPN")
            VpnRuntimeState.tunnelEstablishedInProcess = false
            VpnRuntimeState.setPauseResumeAtMillis(null, this)
            VpnRuntimeState.setConnectionState(ConnectionState.DISCONNECTED, this)
            val stopIntent = Intent(this, RuFlowVpnService::class.java).apply {
                action = RuFlowVpnService.ACTION_STOP
            }
            runCatching { startService(stopIntent) }
            applyTileAppearance(
                state = Tile.STATE_INACTIVE,
                label = "Экстремистов.net",
                subtitle = "Отключён"
            )
            QuickSettingsTileUpdater.requestUpdateAll(this)
            return
        }

        if (startVpnFromTile(tileName = "Вкл/Выкл", requestCode = 401)) {
            applyTileAppearance(
                state = Tile.STATE_ACTIVE,
                label = "Экстремистов.net",
                subtitle = "Подключение..."
            )
            QuickSettingsTileUpdater.requestUpdateAll(this)
        } else {
            renderTileState()
        }
    }

    private fun renderTileState() {
        val state = VpnRuntimeState.connectionState.value
        val activeServer = VpnRuntimeState.activeServer.value
        when (state) {
            ConnectionState.CONNECTED -> applyTileAppearance(
                state = Tile.STATE_ACTIVE,
                label = "Экстремистов.net",
                subtitle = activeServer?.name ?: "Подключён"
            )
            ConnectionState.CONNECTING -> applyTileAppearance(
                state = Tile.STATE_ACTIVE,
                label = "Экстремистов.net",
                subtitle = "Подключение..."
            )
            ConnectionState.SWITCHING -> applyTileAppearance(
                state = Tile.STATE_ACTIVE,
                label = "Экстремистов.net",
                subtitle = "Автосмена..."
            )
            ConnectionState.PAUSED -> {
                val resumeAt = VpnRuntimeState.pauseResumeAtMillis.value
                val subtitle = if (resumeAt != null) {
                    val time = SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(resumeAt))
                    "Пауза до $time"
                } else {
                    "На паузе"
                }
                applyTileAppearance(
                    state = Tile.STATE_INACTIVE,
                    label = "Экстремистов.net",
                    subtitle = subtitle
                )
            }
            ConnectionState.DISCONNECTED, ConnectionState.FAILED_CUTOFF -> applyTileAppearance(
                state = Tile.STATE_INACTIVE,
                label = "Экстремистов.net",
                subtitle = "Отключён"
            )
        }
    }
}

/**
 * Quick Settings Tile #2: Timed Pause / Smart Start VPN.
 * - VPN ON -> tile is LIT (STATE_ACTIVE). Tap turns tile DIM (STATE_INACTIVE) and starts the configured pause timer.
 * - Pause timer ends & VPN restarts -> tile automatically lights back up (STATE_ACTIVE).
 * - VPN OFF without timer (DISCONNECTED / FAILED_CUTOFF) -> tile is DIM & clickable (STATE_INACTIVE); tap starts VPN normally.
 * - Tap while already PAUSED -> cancels timer and starts VPN immediately.
 */
class VpnPauseTileService : TileService() {

    private var observeJob: Job? = null
    private val tileScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    override fun onTileAdded() {
        super.onTileAdded()
        VpnRuntimeState.hydrateLightweightForTile(this)
        renderTileState()
    }

    override fun onStartListening() {
        super.onStartListening()
        VpnRuntimeState.hydrateLightweightForTile(this)
        renderTileState()
        observeJob?.cancel()
        observeJob = tileScope.launch {
            launch {
                combine(
                    VpnRuntimeState.connectionState,
                    VpnRuntimeState.activeServer,
                    VpnRuntimeState.pauseResumeAtMillis
                ) { _, _, _ -> Unit }.collect {
                    renderTileState()
                }
            }
            while (isActive) {
                delay(1200L)
                VpnRuntimeState.hydrateLightweightForTile(this@VpnPauseTileService)
                renderTileState()
            }
        }
    }

    override fun onStopListening() {
        observeJob?.cancel()
        observeJob = null
        super.onStopListening()
    }

    override fun onDestroy() {
        observeJob?.cancel()
        tileScope.cancel()
        super.onDestroy()
    }

    override fun onClick() {
        super.onClick()
        VpnRuntimeState.hydrateLightweightForTile(this)
        val state = VpnRuntimeState.connectionState.value
        val pauseMinutes = VpnRuntimeState.watchdogSettings.pauseDurationMinutes.coerceIn(1, 720)
        val isVpnRunning = state == ConnectionState.CONNECTED ||
            state == ConnectionState.CONNECTING ||
            state == ConnectionState.SWITCHING ||
            (state != ConnectionState.PAUSED && VpnRuntimeState.hasActiveSystemVpnTransport(this))

        if (isVpnRunning) {
            DiagnosticLogger.info(LogCategory.VPN, "Quick Settings (Пауза): отключение VPN на $pauseMinutes мин")
            val resumeAt = System.currentTimeMillis() + pauseMinutes * 60_000L
            VpnRuntimeState.tunnelEstablishedInProcess = false
            VpnRuntimeState.setPauseResumeAtMillis(resumeAt, this)
            VpnRuntimeState.setConnectionState(ConnectionState.PAUSED, this)
            val pauseIntent = Intent(this, RuFlowVpnService::class.java).apply {
                action = RuFlowVpnService.ACTION_PAUSE_15M
            }
            runCatching {
                ContextCompat.startForegroundService(this, pauseIntent)
            }.onFailure { err ->
                DiagnosticLogger.error(LogCategory.VPN, "Ошибка паузы VPN из Quick Settings: ${err.message}", err)
            }
            val resumeTimeStr = SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(resumeAt))
            applyTileAppearance(
                state = Tile.STATE_INACTIVE,
                label = "Пауза VPN",
                subtitle = "Пауза до $resumeTimeStr"
            )
            QuickSettingsTileUpdater.requestUpdateAll(this)
        } else {
            val started = startVpnFromTile(
                tileName = if (state == ConnectionState.PAUSED) "Пауза · старт" else "Пауза · запуск VPN",
                requestCode = 403
            )
            if (started) {
                applyTileAppearance(
                    state = Tile.STATE_ACTIVE,
                    label = "Пауза VPN",
                    subtitle = "Подключение..."
                )
                QuickSettingsTileUpdater.requestUpdateAll(this)
            } else {
                renderTileState()
            }
        }
    }

    private fun renderTileState() {
        val state = VpnRuntimeState.connectionState.value
        val pauseMinutes = VpnRuntimeState.watchdogSettings.pauseDurationMinutes.coerceIn(1, 720)

        when (state) {
            ConnectionState.CONNECTED -> applyTileAppearance(
                state = Tile.STATE_ACTIVE,
                label = "Пауза VPN",
                subtitle = "Пауза на $pauseMinutes мин"
            )
            ConnectionState.CONNECTING -> applyTileAppearance(
                state = Tile.STATE_ACTIVE,
                label = "Пауза VPN",
                subtitle = "Подключение..."
            )
            ConnectionState.SWITCHING -> applyTileAppearance(
                state = Tile.STATE_ACTIVE,
                label = "Пауза VPN",
                subtitle = "Автосмена..."
            )
            ConnectionState.PAUSED -> {
                val resumeAt = VpnRuntimeState.pauseResumeAtMillis.value
                val subtitle = if (resumeAt != null) {
                    val time = SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(resumeAt))
                    "Пауза до $time"
                } else {
                    "Пауза $pauseMinutes мин"
                }
                applyTileAppearance(
                    state = Tile.STATE_INACTIVE,
                    label = "Пауза VPN",
                    subtitle = subtitle
                )
            }
            ConnectionState.DISCONNECTED, ConnectionState.FAILED_CUTOFF -> applyTileAppearance(
                state = Tile.STATE_INACTIVE,
                label = "Пауза VPN",
                subtitle = "Отключён"
            )
        }
    }
}
