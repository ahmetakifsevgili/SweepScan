package com.sweepscan.ui.theme

import android.content.Context
import androidx.appcompat.app.AppCompatDelegate
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.sweepscan.R

/**
 * SweepScan's design language: the stock room's own two signs, the **label** on a box and the
 * **plate** at the end of a row, on a flat light ground. Lists are ruled by lines; there are no
 * cards, shadows or gradients.
 *
 * - [Palette.Act] (blue) is the one thing to do on a screen.
 * - [Palette.Hit] (yellow) is the shelf being looked for and nothing else.
 * - [Palette.Ok] and [Palette.Bad] always come with a word.
 *
 * The same colours for Views are in values/colors.xml and values-night/colors.xml.
 */
object Palette {
    @Immutable
    private class Tones(
        val bg: Color, val sub: Color, val ink: Color, val mut: Color, val line: Color, val act: Color, val onAct: Color,
        val plate: Color, val onPlate: Color, val paper: Color, val ok: Color, val bad: Color, val warn: Color, val onWarn: Color,
    )

    private val light = Tones(
        bg = Color(0xFFFFFFFF), sub = Color(0xFFEEF2F4), ink = Color(0xFF14202A), mut = Color(0xFF51606B), line = Color(0xFFCDD6DB),
        act = Color(0xFF0B4FB3), onAct = Color(0xFFFFFFFF), plate = Color(0xFF14202A), onPlate = Color(0xFFFFFFFF), paper = Color(0xFFFFFFFF),
        ok = Color(0xFF0E6B3A), bad = Color(0xFFB3261E), warn = Color(0xFFFFF1B8), onWarn = Color(0xFF14202A),
    )
    private val dark = Tones(
        bg = Color(0xFF12191E), sub = Color(0xFF1B242B), ink = Color(0xFFEAF0F3), mut = Color(0xFFA3B2BB), line = Color(0xFF36444D),
        act = Color(0xFF8AB6FF), onAct = Color(0xFF0A1E3D), plate = Color(0xFFEAF0F3), onPlate = Color(0xFF12191E), paper = Color(0xFF1B242B),
        ok = Color(0xFF6CCB95), bad = Color(0xFFFF9C92), warn = Color(0xFF4A3D00), onWarn = Color(0xFFFFF1B8),
    )
    private val now get() = if (Themes.dark) dark else light

    val Bg get() = now.bg

    /** A quieter ground: the suggested row, a disabled button. */
    val Sub get() = now.sub
    val Ink get() = now.ink
    val Mut get() = now.mut
    val Line get() = now.line
    val Act get() = now.act
    val OnAct get() = now.onAct
    val Plate get() = now.plate
    val OnPlate get() = now.onPlate
    val Paper get() = now.paper
    val Ok get() = now.ok
    val Bad get() = now.bad
    val Warn get() = now.warn
    val OnWarn get() = now.onWarn

    /** The shelf looked for. The same in both themes; text on it is [OnHit]. */
    val Hit = Color(0xFFFFD400)
    val OnHit = Color(0xFF14202A)

    /** Verdict bands (right box, wrong box): white text in both themes. */
    val OkBand = Color(0xFF0E6B3A)
    val BadBand = Color(0xFFB3261E)
}

/** Light unless the operator picks dark (Ayarlar → Görünüm); applied at once on every screen. */
object Themes {
    private const val KEY = "dark_theme"
    var dark by mutableStateOf(false)
        private set

    fun load(c: Context) {
        dark = prefs(c).getBoolean(KEY, false)
        apply()
    }

    fun set(c: Context, on: Boolean) {
        dark = on
        prefs(c).edit().putBoolean(KEY, on).apply()
        apply()
    }

    /** The Views screens (camera, map, dialogs) follow through the night resources. */
    private fun apply() =
        AppCompatDelegate.setDefaultNightMode(if (dark) AppCompatDelegate.MODE_NIGHT_YES else AppCompatDelegate.MODE_NIGHT_NO)

    private fun prefs(c: Context) = c.getSharedPreferences("settings", Context.MODE_PRIVATE)
}

/** Atkinson Hyperlegible Next: 0 and O, 1 and l and I never look alike. Barlow Condensed on the plates. */
@OptIn(ExperimentalTextApi::class)
object Faces {
    private fun sans(w: FontWeight) = Font(R.font.atkinson_next, w, variationSettings = FontVariation.Settings(FontVariation.weight(w.weight)))
    val Sans: FontFamily = FontFamily(sans(FontWeight.Normal), sans(FontWeight.Medium), sans(FontWeight.SemiBold), sans(FontWeight.Bold))
    val Sign: FontFamily = FontFamily(Font(R.font.barlow_condensed_bold, FontWeight.Bold))
}

private fun style(size: Int, line: Int, weight: FontWeight = FontWeight.Normal) =
    TextStyle(fontFamily = Faces.Sans, fontSize = size.sp, lineHeight = line.sp, fontWeight = weight)

private val Type = Typography(
    displayLarge = style(84, 88, FontWeight.Bold),
    displayMedium = style(46, 50, FontWeight.Bold),
    displaySmall = style(32, 36, FontWeight.Bold),
    headlineMedium = style(26, 30, FontWeight.SemiBold),
    headlineSmall = style(24, 28, FontWeight.SemiBold),
    titleLarge = style(20, 25, FontWeight.SemiBold),
    titleMedium = style(18, 23, FontWeight.SemiBold),
    titleSmall = style(16, 21, FontWeight.SemiBold),
    bodyLarge = style(16, 23),
    bodyMedium = style(15, 21),
    bodySmall = style(14, 19),
    labelLarge = style(17, 21, FontWeight.SemiBold),
    labelMedium = style(14, 18, FontWeight.SemiBold),
    labelSmall = style(13, 17, FontWeight.Medium),
)

/** Model codes and barcodes: digits line up ("tnum"). */
val CodeStyle = style(17, 22, FontWeight.SemiBold).copy(fontFeatureSettings = "tnum")

/** The plate's letters. */
val SignStyle = TextStyle(fontFamily = Faces.Sign, fontWeight = FontWeight.Bold)

private val Corner = RoundedCornerShape(4.dp)
private val Shape = Shapes(extraSmall = Corner, small = Corner, medium = Corner, large = Corner, extraLarge = RoundedCornerShape(6.dp))

/** Spacing steps (dp): 4, 8, 12, 16, 24. */
object Space {
    val xs = 4.dp
    val s = 8.dp
    val m = 12.dp
    val l = 16.dp
    val xl = 24.dp
}

@Composable
fun SweepTheme(content: @Composable () -> Unit) {
    val base = if (Themes.dark) darkColorScheme() else lightColorScheme()
    val colors = base.copy(
        primary = Palette.Act, onPrimary = Palette.OnAct, primaryContainer = Palette.Sub, onPrimaryContainer = Palette.Ink,
        secondary = Palette.Act, onSecondary = Palette.OnAct, secondaryContainer = Palette.Sub, onSecondaryContainer = Palette.Ink,
        tertiary = Palette.Act, onTertiary = Palette.OnAct,
        background = Palette.Bg, onBackground = Palette.Ink, surface = Palette.Bg, onSurface = Palette.Ink,
        surfaceVariant = Palette.Sub, onSurfaceVariant = Palette.Mut, surfaceTint = Palette.Bg,
        surfaceContainerLowest = Palette.Bg, surfaceContainerLow = Palette.Bg, surfaceContainer = Palette.Bg,
        surfaceContainerHigh = Palette.Bg, surfaceContainerHighest = Palette.Sub,
        outline = Palette.Mut, outlineVariant = Palette.Line, error = Palette.Bad, onError = Palette.Bg,
    )
    MaterialTheme(colorScheme = colors, typography = Type, shapes = Shape, content = content)
}
