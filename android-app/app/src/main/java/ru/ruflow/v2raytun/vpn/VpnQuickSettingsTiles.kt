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
import ru.ruflow.v2raytun.MainActivity
import ru.ruflow.v2raytun.core.DiagnosticLogger
import ru.ruflow.v2raytun.model.ConnectionState
import ru.ruflow.v2raytun.model.LogCategory
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

object QuickSettingsTileUpdater {
    fun requestUpdateAll(context: Context) {
        runCatching {
            TileService.requestListeningState(
                context,
                ComponentName(context, VpnToggleTileService::class.java)
            )
        }
        runCatching {
            TileService.requestListeningState(
                context,
                ComponentName(context, VpnPauseTileService::class.java)
            )
        }
    }
}

/**
 * Quick Settings Tile #1: Full VPN ON / Full VPN OFF.
 */
class VpnToggleTileService : TileService() {

    override fun onStartListening() {
        super.onStartListening()
        VpnRuntimeState.hydrateFromStorage(this)
        renderTileState()
    }

    override fun onClick() {
        super.onClick()
        VpnRuntimeState.hydrateFromStorage(this)
        val state = VpnRuntimeState.connectionState.value
        val isActive = state == ConnectionState.CONNECTED ||
            state == ConnectionState.CONNECTING ||
            state == ConnectionState.SWITCHING

        if (isActive) {
            DiagnosticLogger.info(LogCategory.VPN, "Quick Settings (Вкл/Выкл): полное отключение VPN")
            val stopIntent = Intent(this, RuFlowVpnService::class.java).apply {
                action = RuFlowVpnService.ACTION_STOP
            }
            runCatching { startService(stopIntent) }
            updateTileAppearance(
                state = Tile.STATE_INACTIVE,
                label = "Экстремистов.net",
                subtitle = "Отключение..."
            )
            return
        }

        // Check if system VPN consent is already granted
        val prepareIntent = runCatching { VpnService.prepare(this) }.getOrNull()
        if (prepareIntent != null) {
            DiagnosticLogger.info(LogCategory.VPN, "Quick Settings (Вкл/Выкл): требуется разрешение VPN, открываю приложение")
            openMainActivityForConsent()
            return
        }

        if (VpnRuntimeState.serverPool.isEmpty()) {
            DiagnosticLogger.warn(LogCategory.VPN, "Quick Settings (Вкл/Выкл): нет серверов, открываю приложение")
            openMainActivityForConsent(autoConnect = false)
            return
        }

        DiagnosticLogger.info(LogCategory.VPN, "Quick Settings (Вкл/Выкл): запуск VPN")
        val startIntent = Intent(this, RuFlowVpnService::class.java).apply {
            action = RuFlowVpnService.ACTION_START
        }
        runCatching {
            ContextCompat.startForegroundService(this, startIntent)
        }.onFailure { err ->
            DiagnosticLogger.error(LogCategory.VPN, "Ошибка запуска VPN из Quick Settings: ${err.message}", err)
        }
        updateTileAppearance(
            state = Tile.STATE_ACTIVE,
            label = "Экстремистов.net",
            subtitle = "Подключение..."
        )
    }

    private fun renderTileState() {
        val state = VpnRuntimeState.connectionState.value
        val activeServer = VpnRuntimeState.activeServer.value
        when (state) {
            ConnectionState.CONNECTED -> updateTileAppearance(
                state = Tile.STATE_ACTIVE,
                label = "Экстремистов.net",
                subtitle = activeServer?.name ?: "Подключён"
            )
            ConnectionState.CONNECTING -> updateTileAppearance(
                state = Tile.STATE_ACTIVE,
                label = "Экстремистов.net",
                subtitle = "Подключение..."
            )
            ConnectionState.SWITCHING -> updateTileAppearance(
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
                updateTileAppearance(
                    state = Tile.STATE_INACTIVE,
                    label = "Экстремистов.net",
                    subtitle = subtitle
                )
            }
            ConnectionState.DISCONNECTED, ConnectionState.FAILED_CUTOFF -> updateTileAppearance(
                state = Tile.STATE_INACTIVE,
                label = "Экстремистов.net",
                subtitle = "Отключён"
            )
        }
    }

    private fun updateTileAppearance(state: Int, label: String, subtitle: String) {
        val tile = qsTile ?: return
        tile.state = state
        tile.label = label
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            tile.subtitle = subtitle
        }
        tile.updateTile()
    }

    private fun openMainActivityForConsent(autoConnect: Boolean = true) {
        val intent = Intent(this, MainActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            if (autoConnect) putExtra(MainActivity.EXTRA_AUTO_CONNECT, true)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            val pi = PendingIntent.getActivity(
                this,
                401,
                intent,
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            )
            startActivityAndCollapse(pi)
        } else {
            @Suppress("DEPRECATION")
            startActivityAndCollapse(intent)
        }
    }
}

/**
 * Quick Settings Tile #2: Pause VPN for the configured duration from Settings
 * (or resume immediately when already paused).
 */
class VpnPauseTileService : TileService() {

    override fun onStartListening() {
        super.onStartListening()
        VpnRuntimeState.hydrateFromStorage(this)
        renderTileState()
    }

    override fun onClick() {
        super.onClick()
        VpnRuntimeState.hydrateFromStorage(this)
        val state = VpnRuntimeState.connectionState.value
        val pauseMinutes = VpnRuntimeState.watchdogSettings.pauseDurationMinutes.coerceIn(1, 720)

        when (state) {
            ConnectionState.CONNECTED, ConnectionState.CONNECTING, ConnectionState.SWITCHING -> {
                DiagnosticLogger.info(LogCategory.VPN, "Quick Settings (Пауза): пауза VPN на $pauseMinutes мин")
                val pauseIntent = Intent(this, RuFlowVpnService::class.java).apply {
                    action = RuFlowVpnService.ACTION_PAUSE_15M
                }
                runCatching {
                    ContextCompat.startForegroundService(this, pauseIntent)
                }.onFailure { err ->
                    DiagnosticLogger.error(LogCategory.VPN, "Ошибка паузы VPN из Quick Settings: ${err.message}", err)
                }
                updateTileAppearance(
                    state = Tile.STATE_ACTIVE,
                    label = "Пауза VPN",
                    subtitle = "На $pauseMinutes мин"
                )
            }
            ConnectionState.PAUSED -> {
                DiagnosticLogger.info(LogCategory.VPN, "Quick Settings (Пауза): досрочное включение VPN")
                val resumeIntent = Intent(this, RuFlowVpnService::class.java).apply {
                    action = RuFlowVpnService.ACTION_START
                }
                runCatching {
                    ContextCompat.startForegroundService(this, resumeIntent)
                }.onFailure { err ->
                    DiagnosticLogger.error(LogCategory.VPN, "Ошибка возобновления VPN из Quick Settings: ${err.message}", err)
                }
                updateTileAppearance(
                    state = Tile.STATE_INACTIVE,
                    label = "Пауза VPN",
                    subtitle = "Включение..."
                )
            }
            ConnectionState.DISCONNECTED, ConnectionState.FAILED_CUTOFF -> {
                // VPN is already fully off; refresh unavailable state clearly
                renderTileState()
            }
        }
    }

    private fun renderTileState() {
        val state = VpnRuntimeState.connectionState.value
        val pauseMinutes = VpnRuntimeState.watchdogSettings.pauseDurationMinutes.coerceIn(1, 720)

        when (state) {
            ConnectionState.PAUSED -> {
                val resumeAt = VpnRuntimeState.pauseResumeAtMillis.value
                val subtitle = if (resumeAt != null) {
                    val time = SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(resumeAt))
                    "До $time"
                } else {
                    "На $pauseMinutes мин"
                }
                updateTileAppearance(
                    state = Tile.STATE_ACTIVE,
                    label = "Пауза VPN",
                    subtitle = subtitle
                )
            }
            ConnectionState.CONNECTED, ConnectionState.CONNECTING, ConnectionState.SWITCHING -> {
                updateTileAppearance(
                    state = Tile.STATE_INACTIVE,
                    label = "Пауза VPN",
                    subtitle = "На $pauseMinutes мин"
                )
            }
            ConnectionState.DISCONNECTED, ConnectionState.FAILED_CUTOFF -> {
                updateTileAppearance(
                    state = Tile.STATE_UNAVAILABLE,
                    label = "Пауза VPN",
                    subtitle = "VPN выкл · ${pauseMinutes}м"
                )
            }
        }
    }

    private fun updateTileAppearance(state: Int, label: String, subtitle: String) {
        val tile = qsTile ?: return
        tile.state = state
        tile.label = label
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            tile.subtitle = subtitle
        }
        tile.updateTile()
    }
}
