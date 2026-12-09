package com.appora.app.ui.theme

import android.graphics.drawable.ColorDrawable
import android.os.Build
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.appora.app.ApporaApp
import com.appora.app.data.repo.AppSettings
import com.appora.app.data.repo.ThemeMode
import com.appora.app.data.repo.ThemePalette
import kotlinx.coroutines.launch

/**
 * Scheme for a palette on the light neutrals. The containers are mixed from
 * the key tones, so every palette has a complete, matching set of roles.
 */
internal fun lightScheme(palette: PaletteColors): ColorScheme = lightColorScheme(
    primary = palette.primaryLight,
    onPrimary = Color.White,
    primaryContainer = palette.primaryLight.lightContainer(),
    onPrimaryContainer = palette.primaryLight.lightOnContainer(),
    inversePrimary = palette.primaryDark,
    secondary = palette.secondaryLight,
    onSecondary = Color.White,
    secondaryContainer = palette.secondaryLight.lightContainer(),
    onSecondaryContainer = palette.secondaryLight.lightOnContainer(),
    tertiary = palette.tertiaryLight,
    onTertiary = Color.White,
    tertiaryContainer = palette.tertiaryLight.lightContainer(),
    onTertiaryContainer = palette.tertiaryLight.lightOnContainer(),
    error = LightError,
    onError = LightOnError,
    errorContainer = LightErrorContainer,
    onErrorContainer = LightOnErrorContainer,
    background = LightBackground,
    onBackground = LightOnBackground,
    surface = LightSurface,
    onSurface = LightOnSurface,
    surfaceVariant = LightSurfaceVariant,
    onSurfaceVariant = LightOnSurfaceVariant,
    surfaceTint = palette.primaryLight,
    inverseSurface = LightInverseSurface,
    inverseOnSurface = LightInverseOnSurface,
    outline = LightOutline,
    outlineVariant = LightOutlineVariant,
    scrim = Color.Black,
    surfaceBright = LightSurfaceBright,
    surfaceContainer = LightSurfaceContainer,
    surfaceContainerHigh = LightSurfaceContainerHigh,
    surfaceContainerHighest = LightSurfaceContainerHighest,
    surfaceContainerLow = LightSurfaceContainerLow,
    surfaceContainerLowest = LightSurfaceContainerLowest,
    surfaceDim = LightSurfaceDim
)

/**
 * Scheme for a palette on the navy neutrals, or on true black for the AMOLED
 * mode. The accents are the light tones; their containers are the same hues
 * mixed toward black, as deep as the navy surfaces.
 */
internal fun darkScheme(palette: PaletteColors, amoled: Boolean): ColorScheme {
    val background = if (amoled) AmoledBackground else DarkBackground
    val surface = if (amoled) AmoledSurface else DarkSurface
    val surfaceDim = if (amoled) AmoledSurfaceDim else DarkSurfaceDim
    val surfaceBright = if (amoled) AmoledSurfaceBright else DarkSurfaceBright
    val surfaceVariant = if (amoled) AmoledSurfaceVariant else DarkSurfaceVariant
    val containerLowest = if (amoled) AmoledSurfaceContainerLowest else DarkSurfaceContainerLowest
    val containerLow = if (amoled) AmoledSurfaceContainerLow else DarkSurfaceContainerLow
    val container = if (amoled) AmoledSurfaceContainer else DarkSurfaceContainer
    val containerHigh = if (amoled) AmoledSurfaceContainerHigh else DarkSurfaceContainerHigh
    val containerHighest = if (amoled) AmoledSurfaceContainerHighest else DarkSurfaceContainerHighest
    val outlineVariant = if (amoled) AmoledOutlineVariant else DarkOutlineVariant
    return darkColorScheme(
        primary = palette.primaryDark,
        onPrimary = palette.primaryDark.darkOn(),
        primaryContainer = palette.primaryDark.darkContainer(),
        onPrimaryContainer = palette.primaryDark.darkOnContainer(),
        inversePrimary = palette.primaryLight,
        secondary = palette.secondaryDark,
        onSecondary = palette.secondaryDark.darkOn(),
        secondaryContainer = palette.secondaryDark.darkContainer(),
        onSecondaryContainer = palette.secondaryDark.darkOnContainer(),
        tertiary = palette.tertiaryDark,
        onTertiary = palette.tertiaryDark.darkOn(),
        tertiaryContainer = palette.tertiaryDark.darkContainer(),
        onTertiaryContainer = palette.tertiaryDark.darkOnContainer(),
        error = DarkError,
        onError = DarkOnError,
        errorContainer = DarkErrorContainer,
        onErrorContainer = DarkOnErrorContainer,
        background = background,
        onBackground = DarkOnBackground,
        surface = surface,
        onSurface = DarkOnSurface,
        surfaceVariant = surfaceVariant,
        onSurfaceVariant = DarkOnSurfaceVariant,
        surfaceTint = palette.primaryDark,
        inverseSurface = DarkInverseSurface,
        inverseOnSurface = DarkInverseOnSurface,
        outline = DarkOutline,
        outlineVariant = outlineVariant,
        scrim = Color.Black,
        surfaceBright = surfaceBright,
        surfaceContainer = container,
        surfaceContainerHigh = containerHigh,
        surfaceContainerHighest = containerHighest,
        surfaceContainerLow = containerLow,
        surfaceContainerLowest = containerLowest,
        surfaceDim = surfaceDim
    )
}

/**
 * Builds the colour scheme for the saved appearance settings.
 *
 * @param dark the mode to build for; AMOLED is the dark mode on true black.
 * @param dynamicColor Android's wallpaper-derived palette replaces the accents
 * when the device supports it; the neutrals and the status colours stay ours.
 */
internal fun apporaScheme(
    palette: ThemePalette,
    dark: Boolean,
    amoled: Boolean,
    dynamicColor: Boolean,
    dynamicLight: () -> ColorScheme,
    dynamicDark: () -> ColorScheme
): ColorScheme {
    if (dynamicColor) {
        val scheme = if (dark) dynamicDark() else dynamicLight()
        // Keep our readable neutrals and outlines: the wallpaper palette only
        // supplies the accents, otherwise inputs and borders lose contrast again.
        val base = if (dark) darkScheme(paletteColors(palette), amoled) else lightScheme(paletteColors(palette))
        return scheme.copy(
            background = base.background,
            onBackground = base.onBackground,
            surface = base.surface,
            onSurface = base.onSurface,
            surfaceVariant = base.surfaceVariant,
            onSurfaceVariant = base.onSurfaceVariant,
            surfaceDim = base.surfaceDim,
            surfaceBright = base.surfaceBright,
            surfaceContainerLowest = base.surfaceContainerLowest,
            surfaceContainerLow = base.surfaceContainerLow,
            surfaceContainer = base.surfaceContainer,
            surfaceContainerHigh = base.surfaceContainerHigh,
            surfaceContainerHighest = base.surfaceContainerHighest,
            outline = base.outline,
            outlineVariant = base.outlineVariant,
            inverseSurface = base.inverseSurface,
            inverseOnSurface = base.inverseOnSurface
        )
    }
    return if (dark) darkScheme(paletteColors(palette), amoled) else lightScheme(paletteColors(palette))
}

@Composable
fun ApporaTheme(content: @Composable () -> Unit) {
    val context = LocalContext.current
    val container = (context.applicationContext as ApporaApp).container
    // The repository keeps the last read settings, so the theme starts in the
    // saved appearance instead of flashing the default one on every launch.
    val initial = remember { container.settingsRepository.snapshot }
    val settings by container.settingsRepository.settings
        .collectAsStateWithLifecycle(initialValue = initial ?: AppSettings())

    val dark = when (settings.theme) {
        ThemeMode.SYSTEM -> isSystemInDarkTheme()
        ThemeMode.LIGHT -> false
        ThemeMode.DARK, ThemeMode.AMOLED -> true
    }
    val amoled = dark && settings.theme == ThemeMode.AMOLED
    val palette = settings.palette
    val dynamic = settings.dynamicColor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S

    val colors = remember(palette, dark) { apporaColors(paletteColors(palette), dark) }
    val scheme = remember(palette, dark, amoled, dynamic, context) {
        apporaScheme(
            palette = palette,
            dark = dark,
            amoled = amoled,
            dynamicColor = dynamic,
            dynamicLight = { dynamicLightColorScheme(context) },
            dynamicDark = { dynamicDarkColorScheme(context) }
        )
    }

    CompositionLocalProvider(LocalApporaColors provides colors) {
        MaterialTheme(
            colorScheme = scheme,
            typography = AppTypography,
            shapes = AppShapes,
            content = {
                // A full-size Surface at the theme root does two things: it paints
                // the real background color under edge-to-edge, and — more
                // importantly — it provides LocalContentColor for the entire tree.
                // Screens are composed of plain Row/Column layouts, so without this
                // any icon that did not set an explicit tint inherited the raw
                // default (black), which was invisible on the dark navy surfaces.
                Surface(
                    color = scheme.background,
                    contentColor = scheme.onBackground,
                    modifier = Modifier.fillMaxSize()
                ) {
                    content()
                }
            }
        )
    }

    // The system bars and the window background follow the app's theme, not
    // the system's own dark mode setting, and change with it while the app is
    // open (a light theme on a phone in dark mode keeps dark, visible icons).
    val view = LocalView.current
    if (!view.isInEditMode) {
        SideEffect {
            val window = view.context.findActivity()?.window ?: return@SideEffect
            WindowCompat.getInsetsController(window, view).apply {
                isAppearanceLightStatusBars = !dark
                isAppearanceLightNavigationBars = !dark
            }
            window.setBackgroundDrawable(ColorDrawable(scheme.background.toArgb()))
        }
    }
}
