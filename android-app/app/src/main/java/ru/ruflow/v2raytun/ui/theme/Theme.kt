package ru.ruflow.v2raytun.ui.theme

import android.os.Build
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import ru.ruflow.v2raytun.model.ThemeMode

// v2rayNG-inspired Material 3 accents paired with True Dark AMOLED (#000000)
val EmeraldConnected = Color(0xFF10B981)
val V2RayAccentBlue = Color(0xFF3B82F6)
val AmberWarning = Color(0xFFF59E0B)
val CrimsonCutoff = Color(0xFFEF4444)

private val AmoledM3Scheme = darkColorScheme(
    primary = V2RayAccentBlue,
    onPrimary = Color.White,
    primaryContainer = Color(0xFF0E2444),
    onPrimaryContainer = Color(0xFFDBEAFE),
    secondary = EmeraldConnected,
    onSecondary = Color(0xFF022C22),
    secondaryContainer = Color(0xFF052E23),
    onSecondaryContainer = Color(0xFFD1FAE5),
    background = Color(0xFF000000),
    onBackground = Color(0xFFF4F4F5),
    surface = Color(0xFF000000),
    onSurface = Color(0xFFF4F4F5),
    surfaceVariant = Color(0xFF0A0A0D),
    onSurfaceVariant = Color(0xFFA1A1AA),
    surfaceContainerLowest = Color(0xFF000000),
    surfaceContainerLow = Color(0xFF070709),
    surfaceContainer = Color(0xFF0B0B0F),
    surfaceContainerHigh = Color(0xFF121217),
    surfaceContainerHighest = Color(0xFF18181F),
    outline = Color(0xFF27272A),
    outlineVariant = Color(0xFF18181B),
    error = CrimsonCutoff,
    onError = Color.White
)

private val DarkM3Scheme = darkColorScheme(
    primary = V2RayAccentBlue,
    onPrimary = Color.White,
    primaryContainer = Color(0xFF1E3A5F),
    onPrimaryContainer = Color(0xFFDBEAFE),
    secondary = EmeraldConnected,
    onSecondary = Color(0xFF022C22),
    background = Color(0xFF0F172A),
    onBackground = Color(0xFFF1F5F9),
    surface = Color(0xFF0F172A),
    onSurface = Color(0xFFF1F5F9),
    surfaceVariant = Color(0xFF1E293B),
    onSurfaceVariant = Color(0xFF94A3B8),
    outline = Color(0xFF334155),
    error = CrimsonCutoff,
    onError = Color.White
)

private val LightM3Scheme = lightColorScheme(
    primary = Color(0xFF1D4ED8),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFDBEAFE),
    onPrimaryContainer = Color(0xFF1E3A8A),
    secondary = Color(0xFF059669),
    onSecondary = Color.White,
    background = Color(0xFFF8FAFC),
    onBackground = Color(0xFF0F172A),
    surface = Color(0xFFFFFFFF),
    onSurface = Color(0xFF0F172A),
    surfaceVariant = Color(0xFFF1F5F9),
    onSurfaceVariant = Color(0xFF475569),
    outline = Color(0xFFCBD5E1),
    error = Color(0xFFDC2626),
    onError = Color.White
)

@Composable
fun RuFlowTheme(
    themeMode: ThemeMode,
    dynamicColor: Boolean = false,
    content: @Composable () -> Unit
) {
    val context = LocalContext.current
    val supportsDynamic = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S

    val colorScheme = when (themeMode) {
        ThemeMode.AMOLED -> {
            if (dynamicColor && supportsDynamic) {
                val dyn = dynamicDarkColorScheme(context)
                dyn.copy(
                    background = Color(0xFF000000),
                    surface = Color(0xFF000000),
                    surfaceContainerLowest = Color(0xFF000000),
                    surfaceContainerLow = Color(0xFF070709),
                    surfaceContainer = Color(0xFF0B0B0F),
                    surfaceVariant = Color(0xFF0A0A0D)
                )
            } else {
                AmoledM3Scheme
            }
        }
        ThemeMode.DARK -> {
            if (dynamicColor && supportsDynamic) dynamicDarkColorScheme(context) else DarkM3Scheme
        }
        ThemeMode.LIGHT -> {
            if (dynamicColor && supportsDynamic) dynamicLightColorScheme(context) else LightM3Scheme
        }
    }

    MaterialTheme(
        colorScheme = colorScheme,
        content = content
    )
}
