package xion.wakeuponlan.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

private val AmoledDarkColorScheme = darkColorScheme(
    primary = Color.White,
    onPrimary = Color.Black,
    primaryContainer = Color(0xFF1F1F1F),
    onPrimaryContainer = Color.White,
    secondary = Color(0xFF8E8E93),
    onSecondary = Color.Black,
    secondaryContainer = Color(0xFF181818),
    onSecondaryContainer = Color.White,
    tertiary = Color(0xFF3A3A3C),
    onTertiary = Color.White,
    background = Color(0xFF050505),
    onBackground = Color.White,
    surface = Color(0xFF0A0A0A),
    onSurface = Color.White,
    surfaceVariant = Color(0xFF141414),
    onSurfaceVariant = Color(0xFF8E8E93),
    surfaceContainerLow = Color(0xFF141414),
    surfaceContainerHigh = Color(0xFF1C1C1E),
    outline = Color(0xFF262626),
    error = Color(0xFFFF453A),
    onError = Color.White,
    errorContainer = Color(0xFF3A1212),
    onErrorContainer = Color(0xFFFF6961)
)

@Composable
fun WakeUpOnLanXionTheme(
    darkTheme: Boolean = true,
    dynamicColor: Boolean = false,
    content: @Composable () -> Unit
) {
    MaterialTheme(
        colorScheme = AmoledDarkColorScheme,
        typography = Typography,
        content = content
    )
}
