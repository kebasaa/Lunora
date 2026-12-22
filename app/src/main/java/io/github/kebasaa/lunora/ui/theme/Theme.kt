package io.github.kebasaa.lunora.ui.theme

import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.Color

val Night = Color(0xFF0B1020)
/** Background while a night is tracked: almost black, so the room stays dark. */
val DeepNight = Color(0xFF04060B)
val NightSurface = Color(0xFF1A2236)
val Dawn = Color(0xFFF2A65A)
val Moon = Color(0xFFC9D3E6)
val Track = Color(0xFF2C3650)

/** Sleep depth is one blue ramp, light to dark; being awake is the warm exception. */
val StageAwake = Dawn
val StageRem = Color(0xFFA9BCF5)
val StageLight = Color(0xFF6F8BE8)
val StageDeep = Color(0xFF4460CC)

private val scheme = darkColorScheme(
    primary = Dawn,
    onPrimary = Color(0xFF2B1600),
    primaryContainer = Color(0xFF5A3A16),
    onPrimaryContainer = Color(0xFFFFDDBD),
    secondary = Moon,
    onSecondary = Color(0xFF17203A),
    secondaryContainer = Color(0xFF35415F),
    onSecondaryContainer = Color(0xFFE6ECF8),
    tertiary = StageRem,
    onTertiary = Color(0xFF17203A),
    background = Night,
    onBackground = Color(0xFFEDF1FA),
    surface = NightSurface,
    onSurface = Color(0xFFEDF1FA),
    surfaceVariant = Color(0xFF283149),
    onSurfaceVariant = Color(0xFFB4BFD6),
    outline = Color(0xFF6B7796),
    outlineVariant = Color(0xFF364161),
    surfaceContainerLowest = Color(0xFF0E1426),
    surfaceContainerLow = Color(0xFF161D31),
    surfaceContainer = Color(0xFF151C2F),
    surfaceContainerHigh = Color(0xFF212A42),
    surfaceContainerHighest = Color(0xFF2B3551),
)

@Composable
fun LunoraTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = scheme) {
        // Without this, text outside a Surface is black on the night background.
        CompositionLocalProvider(LocalContentColor provides scheme.onBackground, content = content)
    }
}
