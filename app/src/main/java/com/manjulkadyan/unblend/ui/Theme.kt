package com.manjulkadyan.unblend.ui

import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import com.manjulkadyan.unblend.R

/** Colour tokens from the Unblend design system. Mark and restored are never decorative. */
@Immutable
data class UnblendColors(
    val ground: Color,
    val surface: Color,
    val sunken: Color,
    val canvas: Color,
    val ink: Color,
    val inkMuted: Color,
    val onInk: Color,
    val onCanvas: Color,
    val line: Color,
    val lineStrong: Color,
    val mark: Color,
    val markFilm: Color,
    val restored: Color,
    val restoredFilm: Color,
    val scrim: Color,
    val checkerA: Color,
    val checkerB: Color,
    /** The two-colour logo: red half disc (still blended), blue squares (pixels back), ink line. */
    val logoDisc: Color,
    val logoSquares: Color,
    val logoLine: Color,
    val isDark: Boolean,
)

val LightColors = UnblendColors(
    ground = Color(0xFFF2F2F1),
    surface = Color(0xFFFFFFFF),
    sunken = Color(0xFFE6E6E5),
    canvas = Color(0xFF767676),
    ink = Color(0xFF171717),
    inkMuted = Color(0xFF5C5C5C),
    onInk = Color(0xFFFFFFFF),
    onCanvas = Color(0xFFFFFFFF),
    line = Color(0xFFD6D6D6),
    lineStrong = Color(0xFF858585),
    mark = Color(0xFFB0102C),
    markFilm = Color(0x80B0102C),
    restored = Color(0xFF0A58A8),
    restoredFilm = Color(0x660A58A8),
    scrim = Color(0x7A000000),
    checkerA = Color(0xFFFFFFFF),
    checkerB = Color(0xFFCCCCCC),
    logoDisc = Color(0xFFB0102C),
    logoSquares = Color(0xFF0A58A8),
    logoLine = Color(0xFF171717),
    isDark = false,
)

val DarkColors = UnblendColors(
    ground = Color(0xFF1A1A1A),
    surface = Color(0xFF262626),
    sunken = Color(0xFF121212),
    canvas = Color(0xFF3A3A3A),
    ink = Color(0xFFEDEDED),
    inkMuted = Color(0xFFA6A6A6),
    onInk = Color(0xFF171717),
    onCanvas = Color(0xFFEDEDED),
    line = Color(0xFF383838),
    lineStrong = Color(0xFF757575),
    mark = Color(0xFFFF6B81),
    markFilm = Color(0x80FF4060),
    restored = Color(0xFF7AB4F0),
    restoredFilm = Color(0x737AB4F0),
    scrim = Color(0xA3000000),
    checkerA = Color(0xFF4A4A4A),
    checkerB = Color(0xFF333333),
    logoDisc = Color(0xFFFF6B81),
    logoSquares = Color(0xFF7AB4F0),
    logoLine = Color(0xFFEDEDED),
    isDark = true,
)

private val PlexSans = FontFamily(
    Font(R.font.ibm_plex_sans_regular, FontWeight.Normal),
    Font(R.font.ibm_plex_sans_medium, FontWeight.Medium),
    Font(R.font.ibm_plex_sans_semibold, FontWeight.SemiBold),
)

private val PlexDevanagari = FontFamily(
    Font(R.font.ibm_plex_sans_devanagari_regular, FontWeight.Normal),
    Font(R.font.ibm_plex_sans_devanagari_medium, FontWeight.Medium),
    Font(R.font.ibm_plex_sans_devanagari_semibold, FontWeight.SemiBold),
)

/** Type scale from the design system. */
@Immutable
class UnblendType(family: FontFamily) {
    val titleLg = TextStyle(fontFamily = family, fontWeight = FontWeight.SemiBold, fontSize = 28.sp, lineHeight = 36.sp, letterSpacing = (-0.01).em)
    val title = TextStyle(fontFamily = family, fontWeight = FontWeight.SemiBold, fontSize = 22.sp, lineHeight = 30.sp)
    val heading = TextStyle(fontFamily = family, fontWeight = FontWeight.SemiBold, fontSize = 18.sp, lineHeight = 26.sp)
    val bodyStrong = TextStyle(fontFamily = family, fontWeight = FontWeight.Medium, fontSize = 16.sp, lineHeight = 24.sp)
    val body = TextStyle(fontFamily = family, fontWeight = FontWeight.Normal, fontSize = 16.sp, lineHeight = 24.sp)
    val label = TextStyle(fontFamily = family, fontWeight = FontWeight.Medium, fontSize = 15.sp, lineHeight = 20.sp)
    val bodySm = TextStyle(fontFamily = family, fontWeight = FontWeight.Normal, fontSize = 14.sp, lineHeight = 21.sp)
    val caption = TextStyle(fontFamily = family, fontWeight = FontWeight.Medium, fontSize = 12.sp, lineHeight = 18.sp)
}

object Space {
    val xs = 4.dp
    val s = 8.dp
    val m = 12.dp
    val l = 16.dp
    val xl = 24.dp
    val xxl = 32.dp
    val xxxl = 48.dp
    val huge = 64.dp
}

object Size {
    val icon = 24.dp
    val touch = 48.dp
    val bar = 56.dp
    val thumb = 64.dp
    val button = 48.dp
}

object Radius {
    val control = 4.dp
    val menu = 8.dp
    val sheet = 16.dp
}

object Motion {
    val easing = CubicBezierEasing(0.2f, 0f, 0f, 1f)
    const val SHORT = 120
    const val MEDIUM = 160
    const val LONG = 200
}

val LocalColors = staticCompositionLocalOf { LightColors }
val LocalType = staticCompositionLocalOf { UnblendType(PlexSans) }

object Ub {
    val colors: UnblendColors @Composable get() = LocalColors.current
    val type: UnblendType @Composable get() = LocalType.current
}

enum class ThemeMode { SYSTEM, LIGHT, DARK }

@Composable
fun UnblendTheme(mode: ThemeMode = ThemeMode.SYSTEM, content: @Composable () -> Unit) {
    val dark = when (mode) {
        ThemeMode.SYSTEM -> isSystemInDarkTheme()
        ThemeMode.LIGHT -> false
        ThemeMode.DARK -> true
    }
    val c = if (dark) DarkColors else LightColors
    val hindi = LocalConfiguration.current.locales[0]?.language == "hi"
    val type = UnblendType(if (hindi) PlexDevanagari else PlexSans)
    val scheme = if (dark) {
        darkColorScheme(
            primary = c.ink, onPrimary = c.onInk, background = c.ground, onBackground = c.ink,
            surface = c.surface, onSurface = c.ink, onSurfaceVariant = c.inkMuted,
            surfaceContainerLow = c.surface, surfaceContainer = c.surface, surfaceContainerHigh = c.surface,
            outline = c.lineStrong, outlineVariant = c.line, scrim = c.scrim, error = c.mark,
        )
    } else {
        lightColorScheme(
            primary = c.ink, onPrimary = c.onInk, background = c.ground, onBackground = c.ink,
            surface = c.surface, onSurface = c.ink, onSurfaceVariant = c.inkMuted,
            surfaceContainerLow = c.surface, surfaceContainer = c.surface, surfaceContainerHigh = c.surface,
            outline = c.lineStrong, outlineVariant = c.line, scrim = c.scrim, error = c.mark,
        )
    }
    CompositionLocalProvider(LocalColors provides c, LocalType provides type) {
        MaterialTheme(colorScheme = scheme, content = content)
    }
}
