package com.vedalibrary.app.ui.theme

import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

/** Material 3 Expressive: dynamic color (только светлая тема) + edge-to-edge + dark/light автоматом.
 *  Тёмная тема — тёмно-серая (не чёрная) с белым текстом: так глаза меньше устают при чтении.
 *  Dynamic color — только с Android 12 (API 31) и только для светлой темы: ниже вызов роняет
 *  приложение на старте, а dynamic dark уводит фон в чёрный. */
private val DarkBg = Color(0xFF2B2B2B)
private val DarkSurface = Color(0xFF2B2B2B)
private val DarkContainerLowest = Color(0xFF262626)
private val DarkContainer = Color(0xFF303030)
private val DarkContainerHigh = Color(0xFF353535)
private val DarkContainerHighest = Color(0xFF3A3A3A)
private val OnDark = Color(0xFFFFFFFF)
private val OnDarkVariant = Color(0xFFE0E0E0)

private val DarkGrayScheme = darkColorScheme(
    primary = Color(0xFFAFC8FF),
    onPrimary = Color(0xFF1A1A1A),
    primaryContainer = Color(0xFF3A4A6B),
    onPrimaryContainer = Color(0xFFDCE6FF),
    secondary = Color(0xFFC8C6C0),
    onSecondary = Color(0xFF1A1A1A),
    tertiary = Color(0xFFE8C0C8),
    onTertiary = Color(0xFF1A1A1A),
    background = DarkBg,
    onBackground = OnDark,
    surface = DarkSurface,
    onSurface = OnDark,
    surfaceVariant = DarkContainer,
    onSurfaceVariant = OnDarkVariant,
    surfaceContainerLowest = DarkContainerLowest,
    surfaceContainerLow = DarkSurface,
    surfaceContainer = DarkContainer,
    surfaceContainerHigh = DarkContainerHigh,
    surfaceContainerHighest = DarkContainerHighest,
    outline = Color(0xFF8A8A8A),
    outlineVariant = Color(0xFF4D4D4D),
    error = Color(0xFFFFB4AB),
    onError = Color(0xFF1A1A1A),
)

@Composable
fun VedaLibraryTheme(dynamicColor: Boolean = true, darkTheme: Boolean = androidx.compose.foundation.isSystemInDarkTheme(), content: @Composable () -> Unit) {
    val useDynamic = dynamicColor && android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.S
    val scheme = when {
        darkTheme -> DarkGrayScheme
        useDynamic -> dynamicLightColorScheme(androidx.compose.ui.platform.LocalContext.current)
        else -> lightColorScheme()
    }
    MaterialTheme(colorScheme = scheme, typography = Typography(), content = content)
}