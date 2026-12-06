package ru.ruflow.v2raytun

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.net.VpnService
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.core.content.ContextCompat
import ru.ruflow.v2raytun.core.DiagnosticLogger
import ru.ruflow.v2raytun.model.LogCategory
import ru.ruflow.v2raytun.ui.MainAppScreen
import ru.ruflow.v2raytun.ui.MainViewModel
import ru.ruflow.v2raytun.ui.theme.RuFlowTheme

class MainActivity : ComponentActivity() {

    companion object {
        const val EXTRA_AUTO_CONNECT = "ru.ruflow.v2raytun.EXTRA_AUTO_CONNECT"
    }

    private val viewModel: MainViewModel by viewModels()

    private var vpnConsentInFlight = false

    private val vpnPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        vpnConsentInFlight = false
        if (result.resultCode == Activity.RESULT_OK) {
            DiagnosticLogger.info(LogCategory.VPN, "Разрешение VpnService получено пользователем")
            viewModel.startVpnService()
        } else {
            DiagnosticLogger.warn(LogCategory.VPN, "Пользователь отклонил запрос VpnService (resultCode=${result.resultCode})")
        }
    }

    private val notificationPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        DiagnosticLogger.info(LogCategory.SYSTEM, "Разрешение POST_NOTIFICATIONS: $granted")
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(Color.BLACK),
            navigationBarStyle = SystemBarStyle.dark(Color.BLACK)
        )

        requestNotificationsPermissionIfNeeded()

        setContent {
            val themeMode by viewModel.themeMode.collectAsState()
            val dynamicColor by viewModel.dynamicColor.collectAsState()
            RuFlowTheme(themeMode = themeMode, dynamicColor = dynamicColor) {
                MainAppScreen(
                    viewModel = viewModel,
                    onRequestStartVpn = { launchVpnWithConsent() }
                )
            }
        }

        handleAutoConnectIntent(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleAutoConnectIntent(intent)
    }

    private fun handleAutoConnectIntent(intent: Intent?) {
        if (intent?.getBooleanExtra(EXTRA_AUTO_CONNECT, false) == true) {
            intent.removeExtra(EXTRA_AUTO_CONNECT)
            launchVpnWithConsent()
        }
    }

    private fun launchVpnWithConsent() {
        if (vpnConsentInFlight) return
        val prepareIntent = runCatching { VpnService.prepare(this) }
            .onFailure { err ->
                DiagnosticLogger.error(LogCategory.VPN, "Ошибка VpnService.prepare(): ${err.message}", err)
            }
            .getOrNull()

        if (prepareIntent != null) {
            vpnConsentInFlight = true
            vpnPermissionLauncher.launch(prepareIntent)
        } else {
            viewModel.startVpnService()
        }
    }

    private fun requestNotificationsPermissionIfNeeded() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) {
                notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
    }
}
