// Colors match the desktop app (client/src/theme.rs).
package rs.synctube

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import kotlin.math.pow

object Pal {
    val BG = Color(0xFF0C0B12)
    val PANEL = Color(0xFF13121C)
    val CARD = Color(0xFF1B1927)
    val RAISED = Color(0xFF282538)
    val FIELD = Color(0xFF191723)
    val BORDER = Color(0xFF363346)
    val TEXT = Color(0xFFF7F6FC)
    val TEXT_DIM = Color(0xFFBFBBCD)
    val TEXT_FAINT = Color(0xFF9994AB)
    val ACCENT = Color(0xFFB99CFF)
    val GOOD = Color(0xFF61E3B1)
    val WARN = Color(0xFFFFBE70)
    val BAD = Color(0xFFFF8895)
    val ON_ACCENT = Color(0xFF160E29)
}

private val scheme = darkColorScheme(
    primary = Pal.ACCENT,
    onPrimary = Pal.ON_ACCENT,
    primaryContainer = Pal.ACCENT.copy(alpha = 0.18f),
    onPrimaryContainer = Pal.TEXT,
    secondary = Pal.ACCENT,
    onSecondary = Pal.ON_ACCENT,
    secondaryContainer = Pal.ACCENT.copy(alpha = 0.18f),
    onSecondaryContainer = Pal.TEXT,
    background = Pal.BG,
    onBackground = Pal.TEXT,
    surface = Pal.PANEL,
    onSurface = Pal.TEXT,
    surfaceVariant = Pal.CARD,
    onSurfaceVariant = Pal.TEXT_DIM,
    surfaceContainerLowest = Pal.FIELD,
    surfaceContainerLow = Pal.PANEL,
    surfaceContainer = Pal.PANEL,
    surfaceContainerHigh = Pal.CARD,
    surfaceContainerHighest = Pal.CARD,
    outline = Pal.BORDER,
    outlineVariant = Pal.BORDER,
    error = Pal.BAD,
    onError = Pal.ON_ACCENT,
)

private val base = Typography()
private val type = base.copy(
    titleLarge = base.titleLarge.copy(fontWeight = FontWeight.SemiBold),
    titleMedium = base.titleMedium.copy(fontWeight = FontWeight.SemiBold),
    labelSmall = TextStyle(fontSize = 11.sp, letterSpacing = 0.4.sp, fontWeight = FontWeight.Medium),
)

val LocalAccent = compositionLocalOf { Pal.ACCENT }

private fun srgbLuminance(c: Color): Float {
    fun lin(v: Float) = if (v <= 0.04045f) v / 12.92f else ((v + 0.055f) / 1.055f).pow(2.4f)
    return 0.2126f * lin(c.red) + 0.7152f * lin(c.green) + 0.0722f * lin(c.blue)
}

/**
 * Turns a dominant thumbnail RGB into a readable accent on the dark surfaces
 * (mirrors desktop `client/src/theme.rs`).
 */
fun accentFromRgb(r: Int, g: Int, b: Int): Color {
    val hsv = FloatArray(3)
    android.graphics.Color.RGBToHSV(r.coerceIn(0, 255), g.coerceIn(0, 255), b.coerceIn(0, 255), hsv)
    if (hsv[1] < 0.14f) return Pal.ACCENT // grey / monochrome artwork -> brand accent
    hsv[1] = maxOf(hsv[1], 0.42f)
    hsv[2] = maxOf(hsv[2], 0.60f)
    var c = Color(android.graphics.Color.HSVToColor(hsv))
    repeat(40) {
        val l = srgbLuminance(c)
        c = when {
            l < 0.30f -> lerp(c, Color.White, 0.06f)
            l > 0.60f -> lerp(c, Color.Black, 0.04f)
            else -> return c
        }
    }
    return c
}

@Composable
fun SyncTubeTheme(accent: Color = Pal.ACCENT, content: @Composable () -> Unit) {
    val dynamicScheme = scheme.copy(
        primary = accent,
        primaryContainer = accent.copy(alpha = 0.18f),
        secondary = accent,
        secondaryContainer = accent.copy(alpha = 0.18f),
    )
    CompositionLocalProvider(LocalAccent provides accent) {
        MaterialTheme(colorScheme = dynamicScheme, typography = type, content = content)
    }
}
