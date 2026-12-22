package io.github.kebasaa.lunora.ui.theme

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

val Night = Color(0xFF0B1020)
/** Background while a night is tracked: almost black, so the room stays dark. */
val DeepNight = Color(0xFF04060B)
val NightSurface = Color(0xFF1A2236)
val Dawn = Color(0xFFFFB37A)
val Rose = Color(0xFFF47F86)
val Mint = Color(0xFF8FD8C8)
private val Sun = Color(0xFFFFC27A)
val Moon = Color(0xFFC9D3E6)
val Track = Color(0x1FFFFFFF)

/** First light: the main button, the quality ring and everything else that should draw the eye. */
val DawnColors = listOf(Sun, Color(0xFFFF9A6B), Rose)
val DawnBrush = Brush.horizontalGradient(DawnColors)
val OnDawn = Color(0xFF33160A)

/** A card of tinted glass: lets the sky through and catches a little light at its edge. */
fun Modifier.glass(radius: Dp = 26.dp): Modifier {
    val shape = RoundedCornerShape(radius)
    return clip(shape)
        .background(Brush.verticalGradient(listOf(Color(0xB82C3658), Color(0xB81A213A))))
        .border(1.dp, Brush.verticalGradient(listOf(Color(0x2BFFFFFF), Color(0x0FFFFFFF))), shape)
}

/** Sleep depth is one blue ramp, light to dark; being awake is the warm exception. */
val StageAwake = Dawn
val StageRem = Color(0xFFA9BCF5)
val StageLight = Color(0xFF6F8BE8)
val StageDeep = Color(0xFF4460CC)

private val scheme = darkColorScheme(
    primary = Dawn,
    onPrimary = OnDawn,
    primaryContainer = Color(0xFF5A3A16),
    onPrimaryContainer = Color(0xFFFFDDBD),
    secondary = Moon,
    onSecondary = Color(0xFF17203A),
    secondaryContainer = Color(0xFF414D73),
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

private val type = Typography().let {
    it.copy(
        headlineMedium = it.headlineMedium.copy(fontSize = 32.sp, fontWeight = FontWeight.SemiBold, letterSpacing = (-0.4).sp),
        titleLarge = it.titleLarge.copy(fontWeight = FontWeight.SemiBold),
        titleMedium = it.titleMedium.copy(fontWeight = FontWeight.SemiBold),
    )
}

@Composable
fun LunoraTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = scheme, typography = type) {
        // Without this, text outside a Surface is black on the night background.
        CompositionLocalProvider(LocalContentColor provides scheme.onBackground, content = content)
    }
}
