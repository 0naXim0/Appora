package com.appora.app.ui.theme

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.semantics.role
import com.appora.app.data.repo.ThemePalette

/*
 * Colour system
 * -------------
 * 1. Neutrals: the navy family (dark) and the off-white family (light). Every
 *    role of the Material scheme is set explicitly, so no component falls back
 *    to the baseline purple of the library.
 * 2. Accents: one of seven palettes (see [PaletteColors]); only the primary,
 *    secondary and tertiary tones change, the neutrals stay, which keeps the
 *    app recognisable across palettes.
 * 3. Status colours ([ApporaColors]): success, warning, danger, info and the
 *    hero gradient. Each has a value tuned for the active mode, because a
 *    colour that reads on navy (light tones) fails on white and vice versa.
 *
 * Every text/background pair below is checked for WCAG AA contrast (4.5:1 for
 * text, 3:1 for borders and icons) by ThemeContrastTest and scripts/theme_contrast.py.
 */

// ── Neutrals: dark navy ──────────────────────────────────────────────────────
internal val DarkBackground = Color(0xFF070B18)
internal val DarkSurface = Color(0xFF0E1428)
internal val DarkSurfaceDim = Color(0xFF070B18)
internal val DarkSurfaceBright = Color(0xFF2B3350)
internal val DarkSurfaceVariant = Color(0xFF161D35)
internal val DarkSurfaceContainerLowest = Color(0xFF04070F)
internal val DarkSurfaceContainerLow = Color(0xFF0B101F)
internal val DarkSurfaceContainer = Color(0xFF121931)
internal val DarkSurfaceContainerHigh = Color(0xFF1A2240)
internal val DarkSurfaceContainerHighest = Color(0xFF232B4A)
internal val DarkOnBackground = Color(0xFFEDF0FF)
internal val DarkOnSurface = Color(0xFFE4E7F5)
internal val DarkOnSurfaceVariant = Color(0xFFA6ADCB)
internal val DarkOutline = Color(0xFF6F7697)
internal val DarkOutlineVariant = Color(0xFF26304F)
internal val DarkInverseSurface = Color(0xFFE4E7F5)
internal val DarkInverseOnSurface = Color(0xFF121931)
internal val DarkError = Color(0xFFFFB4AB)
internal val DarkOnError = Color(0xFF690005)
internal val DarkErrorContainer = Color(0xFF93000A)
internal val DarkOnErrorContainer = Color(0xFFFFDAD6)

// ── Neutrals: AMOLED (true black) ────────────────────────────────────────────
internal val AmoledBackground = Color(0xFF000000)
internal val AmoledSurface = Color(0xFF070A12)
internal val AmoledSurfaceDim = Color(0xFF000000)
internal val AmoledSurfaceBright = Color(0xFF272E48)
internal val AmoledSurfaceVariant = Color(0xFF111626)
internal val AmoledSurfaceContainerLowest = Color(0xFF000000)
internal val AmoledSurfaceContainerLow = Color(0xFF060911)
internal val AmoledSurfaceContainer = Color(0xFF0B0F1B)
internal val AmoledSurfaceContainerHigh = Color(0xFF141929)
internal val AmoledSurfaceContainerHighest = Color(0xFF1D2338)
internal val AmoledOutlineVariant = Color(0xFF1B2233)

// ── Neutrals: light ──────────────────────────────────────────────────────────
internal val LightBackground = Color(0xFFF5F6FB)
internal val LightSurface = Color(0xFFFFFFFF)
internal val LightSurfaceDim = Color(0xFFE3E6F0)
internal val LightSurfaceBright = Color(0xFFFFFFFF)
internal val LightSurfaceVariant = Color(0xFFE9ECF7)
internal val LightSurfaceContainerLowest = Color(0xFFFFFFFF)
internal val LightSurfaceContainerLow = Color(0xFFF3F5FB)
internal val LightSurfaceContainer = Color(0xFFEAEDF7)
internal val LightSurfaceContainerHigh = Color(0xFFE4E8F3)
internal val LightSurfaceContainerHighest = Color(0xFFDDE2EF)
internal val LightOnBackground = Color(0xFF0B1024)
internal val LightOnSurface = Color(0xFF171A2C)
internal val LightOnSurfaceVariant = Color(0xFF525A78)
internal val LightOutline = Color(0xFF767F9E)
internal val LightOutlineVariant = Color(0xFFD5DAEA)
internal val LightInverseSurface = Color(0xFF171A2C)
internal val LightInverseOnSurface = Color(0xFFF3F5FB)
internal val LightError = Color(0xFFBA1A1A)
internal val LightOnError = Color(0xFFFFFFFF)
internal val LightErrorContainer = Color(0xFFFFDAD6)
internal val LightOnErrorContainer = Color(0xFF410002)

/**
 * The six key tones of a palette. The light tones are dark enough to be read
 * as text on every light surface and to carry white text as a button; the
 * dark tones are light enough to be read on every dark surface.
 */
internal class PaletteColors(
    val primaryLight: Color,
    val secondaryLight: Color,
    val tertiaryLight: Color,
    val primaryDark: Color,
    val secondaryDark: Color,
    val tertiaryDark: Color
)

internal fun paletteColors(palette: ThemePalette): PaletteColors = when (palette) {
    ThemePalette.AURORA -> PaletteColors(
        Color(0xFF3B4BD8), Color(0xFF7C3AED), Color(0xFF06748E),
        Color(0xFF7C8AFF), Color(0xFFA78BFA), Color(0xFF22D3EE)
    )
    ThemePalette.OCEAN -> PaletteColors(
        Color(0xFF2461E6), Color(0xFF0E7490), Color(0xFF0F766E),
        Color(0xFF7DD3FC), Color(0xFF67E8F9), Color(0xFF5EEAD4)
    )
    ThemePalette.FOREST -> PaletteColors(
        Color(0xFF147B3B), Color(0xFF0F766E), Color(0xFF4A770E),
        Color(0xFF86EFAC), Color(0xFF5EEAD4), Color(0xFFBEF264)
    )
    ThemePalette.SUNSET -> PaletteColors(
        Color(0xFFBE400C), Color(0xFFBE123C), Color(0xFFAD5009),
        Color(0xFFFDBA74), Color(0xFFFB7185), Color(0xFFFCD34D)
    )
    ThemePalette.ROSE -> PaletteColors(
        Color(0xFFBE123C), Color(0xFFA21CAF), Color(0xFFC9246D),
        Color(0xFFF9A8D4), Color(0xFFE879F9), Color(0xFFFDA4AF)
    )
    ThemePalette.GOLD -> PaletteColors(
        Color(0xFF975C07), Color(0xFFAD5009), Color(0xFF9A3412),
        Color(0xFFFDE047), Color(0xFFFCD34D), Color(0xFFFDBA74)
    )
    ThemePalette.GRAPHITE -> PaletteColors(
        Color(0xFF334155), Color(0xFF475569), Color(0xFF5C6B80),
        Color(0xFFCBD5E1), Color(0xFF94A3B8), Color(0xFF93C5FD)
    )
}

/** A light accent mixed toward white: the pale container behind dark text of the same hue. */
internal fun Color.lightContainer(): Color = lerp(this, Color.White, 0.84f)

/** A light accent mixed toward black: the dark text that goes on top of [lightContainer]. */
internal fun Color.lightOnContainer(): Color = lerp(this, Color.Black, 0.52f)

/** A dark accent mixed toward black: the deep container behind light text of the same hue. */
internal fun Color.darkContainer(): Color = lerp(this, Color.Black, 0.64f)

/** A dark accent mixed toward white: the light text that goes on top of [darkContainer]. */
internal fun Color.darkOnContainer(): Color = lerp(this, Color.White, 0.35f)

/** The almost-black text that sits on a dark accent used as a button. */
internal fun Color.darkOn(): Color = lerp(this, Color.Black, 0.86f)

/**
 * Colours for states and highlights. Everything here is readable in the mode
 * it was built for: light-mode values are dark tones for white surfaces,
 * dark-mode values are light tones for navy surfaces.
 */
@Immutable
class ApporaColors internal constructor(
    val isDark: Boolean,
    val success: Color,
    val onSuccess: Color,
    val successContainer: Color,
    val onSuccessContainer: Color,
    val warning: Color,
    val onWarning: Color,
    val warningContainer: Color,
    val onWarningContainer: Color,
    val danger: Color,
    val onDanger: Color,
    val dangerContainer: Color,
    val onDangerContainer: Color,
    val info: Color,
    val onInfo: Color,
    val infoContainer: Color,
    val onInfoContainer: Color,
    /** Tints for decorative icons; never used for text. */
    val accentBlue: Color,
    val accentViolet: Color,
    val accentCyan: Color,
    /**
     * The saturated brand tones, identical in both modes. They are dark enough
     * for white text, so the logo tile and the placeholder icon keep their
     * look in light mode without losing contrast.
     */
    val brandPrimary: Color,
    val brandSecondary: Color,
    val brandTertiary: Color,
    /** Start and end of the hero gradient (hero cards, onboarding, about card). */
    val heroStart: Color,
    val heroEnd: Color,
    /** A tone deeper than [heroStart], used as the top of full-screen gradients. */
    val heroDeep: Color,
    /** Text on the hero gradient. */
    val onHero: Color,
    /** Secondary text on the hero gradient. */
    val onHeroMuted: Color,
    /** The background of an icon or chip drawn on the hero gradient. */
    val heroContainer: Color,
    /** The border of an outlined control on the hero gradient. */
    val heroOutline: Color
)

internal fun apporaColors(palette: PaletteColors, dark: Boolean): ApporaColors {
    val heroStart: Color
    val heroEnd: Color
    val heroDeep: Color
    val onHero: Color
    val onHeroMuted: Color
    if (dark) {
        heroStart = lerp(palette.primaryDark, Color.Black, 0.60f)
        heroEnd = lerp(palette.secondaryDark, Color.Black, 0.62f)
        heroDeep = lerp(palette.primaryDark, Color.Black, 0.72f)
        onHero = Color(0xFFFFFFFF)
        onHeroMuted = lerp(heroStart, Color.White, 0.74f)
    } else {
        heroStart = lerp(palette.primaryLight, Color.White, 0.86f)
        heroEnd = lerp(palette.secondaryLight, Color.White, 0.86f)
        heroDeep = lerp(palette.primaryLight, Color.White, 0.93f)
        onHero = LightOnSurface
        onHeroMuted = LightOnSurfaceVariant
    }
    return if (dark) {
        ApporaColors(
            isDark = true,
            success = Color(0xFF34D399),
            onSuccess = Color(0xFF06301F),
            successContainer = Color(0xFF0E3B2E),
            onSuccessContainer = Color(0xFFB9F6DC),
            warning = Color(0xFFFBBF24),
            onWarning = Color(0xFF3B2E0B),
            warningContainer = Color(0xFF3B2E0B),
            onWarningContainer = Color(0xFFFFE39A),
            danger = Color(0xFFFB7185),
            onDanger = Color(0xFF4A0A16),
            dangerContainer = Color(0xFF46121C),
            onDangerContainer = Color(0xFFFFD9DE),
            info = Color(0xFF38BDF8),
            onInfo = Color(0xFF0C2E44),
            infoContainer = Color(0xFF0C2E44),
            onInfoContainer = Color(0xFFC4EDFF),
            accentBlue = palette.primaryDark,
            accentViolet = palette.secondaryDark,
            accentCyan = palette.tertiaryDark,
            brandPrimary = palette.primaryLight,
            brandSecondary = palette.secondaryLight,
            brandTertiary = palette.tertiaryLight,
            heroStart = heroStart,
            heroEnd = heroEnd,
            heroDeep = heroDeep,
            onHero = onHero,
            onHeroMuted = onHeroMuted,
            heroContainer = lerp(heroStart, Color.White, 0.09f),
            heroOutline = lerp(heroStart, Color.White, 0.16f)
        )
    } else {
        ApporaColors(
            isDark = false,
            success = Color(0xFF047655),
            onSuccess = Color(0xFFFFFFFF),
            successContainer = Color(0xFFD1FAE5),
            onSuccessContainer = Color(0xFF064E3B),
            warning = Color(0xFFAA4E09),
            onWarning = Color(0xFFFFFFFF),
            warningContainer = Color(0xFFFEF3C7),
            onWarningContainer = Color(0xFF78350F),
            danger = Color(0xFFBE123C),
            onDanger = Color(0xFFFFFFFF),
            dangerContainer = Color(0xFFFFE4E6),
            onDangerContainer = Color(0xFF881337),
            info = Color(0xFF0369A1),
            onInfo = Color(0xFFFFFFFF),
            infoContainer = Color(0xFFE0F2FE),
            onInfoContainer = Color(0xFF0C4A6E),
            accentBlue = palette.primaryLight,
            accentViolet = palette.secondaryLight,
            accentCyan = palette.tertiaryLight,
            brandPrimary = palette.primaryLight,
            brandSecondary = palette.secondaryLight,
            brandTertiary = palette.tertiaryLight,
            heroStart = heroStart,
            heroEnd = heroEnd,
            heroDeep = heroDeep,
            onHero = onHero,
            onHeroMuted = onHeroMuted,
            heroContainer = lerp(heroStart, Color.Black, 0.06f),
            heroOutline = lerp(heroStart, Color.Black, 0.12f)
        )
    }
}

val LocalApporaColors = staticCompositionLocalOf {
    apporaColors(paletteColors(ThemePalette.AURORA), dark = true)
}

// ── Theme-aware shortcuts ────────────────────────────────────────────────────
// Kept as top-level names so existing call sites read the same; each resolves
// to the value of the active mode, so chips and icons stay readable in light mode.

val Success: Color
    @Composable
    @ReadOnlyComposable
    get() = LocalApporaColors.current.success

val SuccessContainer: Color
    @Composable
    @ReadOnlyComposable
    get() = LocalApporaColors.current.successContainer

val Warning: Color
    @Composable
    @ReadOnlyComposable
    get() = LocalApporaColors.current.warning

val WarningContainer: Color
    @Composable
    @ReadOnlyComposable
    get() = LocalApporaColors.current.warningContainer

val Danger: Color
    @Composable
    @ReadOnlyComposable
    get() = LocalApporaColors.current.danger

val DangerContainer: Color
    @Composable
    @ReadOnlyComposable
    get() = LocalApporaColors.current.dangerContainer

val Info: Color
    @Composable
    @ReadOnlyComposable
    get() = LocalApporaColors.current.info

val InfoContainer: Color
    @Composable
    @ReadOnlyComposable
    get() = LocalApporaColors.current.infoContainer

val AccentBlue: Color
    @Composable
    @ReadOnlyComposable
    get() = LocalApporaColors.current.accentBlue

val AccentViolet: Color
    @Composable
    @ReadOnlyComposable
    get() = LocalApporaColors.current.accentViolet

val AccentCyan: Color
    @Composable
    @ReadOnlyComposable
    get() = LocalApporaColors.current.accentCyan

val HeroGradientDeep: Color
    @Composable
    @ReadOnlyComposable
    get() = LocalApporaColors.current.heroDeep

val HeroGradientStart: Color
    @Composable
    @ReadOnlyComposable
    get() = LocalApporaColors.current.heroStart

val HeroGradientEnd: Color
    @Composable
    @ReadOnlyComposable
    get() = LocalApporaColors.current.heroEnd

/** Text drawn on the hero gradient. */
val HeroOn: Color
    @Composable
    @ReadOnlyComposable
    get() = LocalApporaColors.current.onHero

/** Secondary text drawn on the hero gradient. */
val HeroMuted: Color
    @Composable
    @ReadOnlyComposable
    get() = LocalApporaColors.current.onHeroMuted

/** Background of an icon chip drawn on the hero gradient. */
val HeroContainer: Color
    @Composable
    @ReadOnlyComposable
    get() = LocalApporaColors.current.heroContainer

/** Border of an outlined control drawn on the hero gradient. */
val HeroOutline: Color
    @Composable
    @ReadOnlyComposable
    get() = LocalApporaColors.current.heroOutline

/** The saturated brand gradient of the logo tile and the placeholder icon; white reads on it in both modes. */
@Composable
@ReadOnlyComposable
fun brandGradient(): Brush {
    val colors = LocalApporaColors.current
    return Brush.linearGradient(listOf(colors.brandPrimary, colors.brandSecondary, colors.brandTertiary))
}
