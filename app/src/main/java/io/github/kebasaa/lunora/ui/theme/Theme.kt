package io.github.kebasaa.lunora.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

val Night = Color(0xFF141B2B)
val NightSurface = Color(0xFF1E2638)
val Dawn = Color(0xFFF2A65A)
val Moon = Color(0xFFC9D3E6)

private val scheme = darkColorScheme(
    primary = Dawn,
    onPrimary = Color(0xFF2B1600),
    secondary = Moon,
    background = Night,
    surface = NightSurface,
    surfaceVariant = Color(0xFF283149),
)

@Composable
fun LunoraTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = scheme, content = content)
}
