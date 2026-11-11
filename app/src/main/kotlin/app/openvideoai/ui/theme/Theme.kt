package app.openvideoai.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

/** "Reel" identity: warm darkroom black + ember, serif display type, monospace technical labels. */
data class ReelColors(
    val bg: Color, val surface: Color, val raised: Color, val line: Color,
    val ink: Color, val muted: Color, val ember: Color, val onEmber: Color,
    val ok: Color, val warn: Color, val err: Color, val dark: Boolean,
)

val ReelDark = ReelColors(Color(0xFF0D0C0B), Color(0xFF151311), Color(0xFF1D1A17), Color(0xFF2A2623), Color(0xFFF1E9DC), Color(0xFF9A9186), Color(0xFFFFB347), Color(0xFF1A1100), Color(0xFF6FD3A4), Color(0xFFFFD166), Color(0xFFFF7A6B), true)
val ReelLight = ReelColors(Color(0xFFF4EFE6), Color(0xFFFBF8F2), Color(0xFFEAE3D6), Color(0xFFD6CCBA), Color(0xFF1B1713), Color(0xFF6B6359), Color(0xFFB35C00), Color(0xFFFFFFFF), Color(0xFF1E7A52), Color(0xFF8A6100), Color(0xFFB3261E), false)

val LocalReel = staticCompositionLocalOf { ReelDark }

object Type {
    val display = TextStyle(fontFamily = FontFamily.Serif, fontWeight = FontWeight.Normal, fontSize = 30.sp, lineHeight = 36.sp)
    val title = TextStyle(fontFamily = FontFamily.Serif, fontWeight = FontWeight.Normal, fontSize = 20.sp, lineHeight = 26.sp)
    val body = TextStyle(fontFamily = FontFamily.Default, fontSize = 15.sp, lineHeight = 21.sp)
    val small = TextStyle(fontFamily = FontFamily.Default, fontSize = 13.sp, lineHeight = 18.sp)
    val mono = TextStyle(fontFamily = FontFamily.Monospace, fontSize = 11.sp, lineHeight = 15.sp, letterSpacing = 1.2.sp)
    val monoBig = TextStyle(fontFamily = FontFamily.Monospace, fontSize = 13.sp, letterSpacing = 0.8.sp, fontWeight = FontWeight.Medium)
}

@Composable
fun ReelTheme(mode: String = "system", content: @Composable () -> Unit) {
    val dark = when (mode) { "dark" -> true; "light" -> false; else -> isSystemInDarkTheme() }
    val c = if (dark) ReelDark else ReelLight
    val scheme = if (dark) darkColorScheme(primary = c.ember, onPrimary = c.onEmber, background = c.bg, surface = c.surface, onSurface = c.ink, onBackground = c.ink, surfaceVariant = c.raised, outline = c.line, error = c.err)
                 else lightColorScheme(primary = c.ember, onPrimary = c.onEmber, background = c.bg, surface = c.surface, onSurface = c.ink, onBackground = c.ink, surfaceVariant = c.raised, outline = c.line, error = c.err)
    CompositionLocalProvider(LocalReel provides c) { MaterialTheme(colorScheme = scheme, content = content) }
}

val reel: ReelColors @Composable get() = LocalReel.current
