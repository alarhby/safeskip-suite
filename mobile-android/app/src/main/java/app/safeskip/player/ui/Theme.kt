package app.safeskip.player.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

val SafeSkipBg = Color(0xFF0D0F12)
val SafeSkipSurface = Color(0xFF14171D)
val SafeSkipElevated = Color(0xFF1B1F27)
val SafeSkipAmber = Color(0xFFF59E0B)
val SafeSkipTeal = Color(0xFF14B8A6)
val SafeSkipDanger = Color(0xFFEF4444)
val SafeSkipTextPrimary = Color(0xFFF3F4F6)
val SafeSkipTextSecondary = Color(0xFFA1A8B5)

private val SafeSkipColorScheme = darkColorScheme(
    primary = SafeSkipAmber,
    onPrimary = Color(0xFF111317),
    secondary = SafeSkipTeal,
    onSecondary = Color(0xFF0A1413),
    background = SafeSkipBg,
    onBackground = SafeSkipTextPrimary,
    surface = SafeSkipSurface,
    onSurface = SafeSkipTextPrimary,
    surfaceVariant = SafeSkipElevated,
    onSurfaceVariant = SafeSkipTextSecondary,
    error = SafeSkipDanger,
)

@Composable
fun SafeSkipTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = SafeSkipColorScheme,
        content = content,
    )
}
