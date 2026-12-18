package io.github.warleysr.dechainer.ui.theme

import android.app.Activity
import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat
import io.github.warleysr.dechainer.data.AppThemePreset
import io.github.warleysr.dechainer.data.ThemeConfig
import io.github.warleysr.dechainer.data.ThemeMode
import io.github.warleysr.dechainer.data.ThemeSettings

private val defaultLightScheme = lightColorScheme(
    primary = primaryLight,
    onPrimary = onPrimaryLight,
    primaryContainer = primaryContainerLight,
    onPrimaryContainer = onPrimaryContainerLight,
    secondary = secondaryLight,
    onSecondary = onSecondaryLight,
    secondaryContainer = secondaryContainerLight,
    onSecondaryContainer = onSecondaryContainerLight,
    tertiary = tertiaryLight,
    onTertiary = onTertiaryLight,
    tertiaryContainer = tertiaryContainerLight,
    onTertiaryContainer = onTertiaryContainerLight,
    error = errorLight,
    onError = onErrorLight,
    errorContainer = errorContainerLight,
    onErrorContainer = onErrorContainerLight,
    background = backgroundLight,
    onBackground = onBackgroundLight,
    surface = surfaceLight,
    onSurface = onSurfaceLight,
    surfaceVariant = surfaceVariantLight,
    onSurfaceVariant = onSurfaceVariantLight,
    outline = outlineLight,
    outlineVariant = outlineVariantLight,
    scrim = scrimLight,
    inverseSurface = inverseSurfaceLight,
    inverseOnSurface = inverseOnSurfaceLight,
    inversePrimary = inversePrimaryLight,
    surfaceDim = surfaceDimLight,
    surfaceBright = surfaceBrightLight,
    surfaceContainerLowest = surfaceContainerLowestLight,
    surfaceContainerLow = surfaceContainerLowLight,
    surfaceContainer = surfaceContainerLight,
    surfaceContainerHigh = surfaceContainerHighLight,
    surfaceContainerHighest = surfaceContainerHighestLight,
)

private val defaultDarkScheme = darkColorScheme(
    primary = primaryDark,
    onPrimary = onPrimaryDark,
    primaryContainer = primaryContainerDark,
    onPrimaryContainer = onPrimaryContainerDark,
    secondary = secondaryDark,
    onSecondary = onSecondaryDark,
    secondaryContainer = secondaryContainerDark,
    onSecondaryContainer = onSecondaryContainerDark,
    tertiary = tertiaryDark,
    onTertiary = onTertiaryDark,
    tertiaryContainer = tertiaryContainerDark,
    onTertiaryContainer = onTertiaryContainerDark,
    error = errorDark,
    onError = onErrorDark,
    errorContainer = errorContainerDark,
    onErrorContainer = onErrorContainerDark,
    background = backgroundDark,
    onBackground = onBackgroundDark,
    surface = surfaceDark,
    onSurface = onSurfaceDark,
    surfaceVariant = surfaceVariantDark,
    onSurfaceVariant = onSurfaceVariantDark,
    outline = outlineDark,
    outlineVariant = outlineVariantDark,
    scrim = scrimDark,
    inverseSurface = inverseSurfaceDark,
    inverseOnSurface = inverseOnSurfaceDark,
    inversePrimary = inversePrimaryDark,
    surfaceDim = surfaceDimDark,
    surfaceBright = surfaceBrightDark,
    surfaceContainerLowest = surfaceContainerLowestDark,
    surfaceContainerLow = surfaceContainerLowDark,
    surfaceContainer = surfaceContainerDark,
    surfaceContainerHigh = surfaceContainerHighDark,
    surfaceContainerHighest = surfaceContainerHighestDark,
)

private val liquidGlassLightScheme = lightColorScheme(
    primary = glassPrimaryLight,
    onPrimary = glassOnPrimaryLight,
    primaryContainer = glassPrimaryContainerLight,
    onPrimaryContainer = glassOnPrimaryContainerLight,
    secondary = glassSecondaryLight,
    onSecondary = glassOnSecondaryLight,
    secondaryContainer = glassSecondaryContainerLight,
    onSecondaryContainer = glassOnSecondaryContainerLight,
    tertiary = glassTertiaryLight,
    onTertiary = glassOnTertiaryLight,
    tertiaryContainer = glassTertiaryContainerLight,
    onTertiaryContainer = glassOnTertiaryContainerLight,
    error = errorLight,
    onError = onErrorLight,
    errorContainer = errorContainerLight,
    onErrorContainer = onErrorContainerLight,
    background = glassBackgroundLight,
    onBackground = glassOnBackgroundLight,
    surface = glassSurfaceLight,
    onSurface = glassOnSurfaceLight,
    surfaceVariant = glassSurfaceVariantLight,
    onSurfaceVariant = glassOnSurfaceVariantLight,
    outline = glassOutlineLight,
    outlineVariant = glassOutlineVariantLight,
    scrim = scrimLight,
    surfaceContainerLowest = glassSurfaceContainerLowestLight,
    surfaceContainerLow = glassSurfaceContainerLowLight,
    surfaceContainer = glassSurfaceContainerLight,
    surfaceContainerHigh = glassSurfaceContainerHighLight,
    surfaceContainerHighest = glassSurfaceContainerHighestLight,
)

private val liquidGlassDarkScheme = darkColorScheme(
    primary = glassPrimaryDark,
    onPrimary = glassOnPrimaryDark,
    primaryContainer = glassPrimaryContainerDark,
    onPrimaryContainer = glassOnPrimaryContainerDark,
    secondary = glassSecondaryDark,
    onSecondary = glassOnSecondaryDark,
    secondaryContainer = glassSecondaryContainerDark,
    onSecondaryContainer = glassOnSecondaryContainerDark,
    tertiary = glassTertiaryDark,
    onTertiary = glassOnTertiaryDark,
    tertiaryContainer = glassTertiaryContainerDark,
    onTertiaryContainer = glassOnTertiaryContainerDark,
    error = errorDark,
    onError = onErrorDark,
    errorContainer = errorContainerDark,
    onErrorContainer = onErrorContainerDark,
    background = glassBackgroundDark,
    onBackground = glassOnBackgroundDark,
    surface = glassSurfaceDark,
    onSurface = glassOnSurfaceDark,
    surfaceVariant = glassSurfaceVariantDark,
    onSurfaceVariant = glassOnSurfaceVariantDark,
    outline = glassOutlineDark,
    outlineVariant = glassOutlineVariantDark,
    scrim = scrimDark,
    surfaceContainerLowest = glassSurfaceContainerLowestDark,
    surfaceContainerLow = glassSurfaceContainerLowDark,
    surfaceContainer = glassSurfaceContainerDark,
    surfaceContainerHigh = glassSurfaceContainerHighDark,
    surfaceContainerHighest = glassSurfaceContainerHighestDark,
)

private val slateLightScheme = lightColorScheme(
    primary = slatePrimaryLight,
    onPrimary = slateOnPrimaryLight,
    primaryContainer = slatePrimaryContainerLight,
    onPrimaryContainer = slateOnPrimaryContainerLight,
    secondary = slateSecondaryLight,
    onSecondary = slateOnSecondaryLight,
    secondaryContainer = slateSecondaryContainerLight,
    onSecondaryContainer = slateOnSecondaryContainerLight,
    tertiary = slateTertiaryLight,
    onTertiary = slateOnTertiaryLight,
    tertiaryContainer = slateTertiaryContainerLight,
    onTertiaryContainer = slateOnTertiaryContainerLight,
    error = errorLight,
    onError = onErrorLight,
    errorContainer = errorContainerLight,
    onErrorContainer = onErrorContainerLight,
    background = slateBackgroundLight,
    onBackground = slateOnBackgroundLight,
    surface = slateSurfaceLight,
    onSurface = slateOnSurfaceLight,
    surfaceVariant = slateSurfaceVariantLight,
    onSurfaceVariant = slateOnSurfaceVariantLight,
    outline = slateOutlineLight,
    outlineVariant = slateOutlineVariantLight,
    scrim = scrimLight,
    surfaceContainerLowest = Color.White,
    surfaceContainerLow = slateSurfaceContainerLowLight,
    surfaceContainer = slateSurfaceContainerLight,
    surfaceContainerHigh = slateSurfaceContainerHighLight,
    surfaceContainerHighest = slateSurfaceContainerHighestLight,
)

private val slateDarkScheme = darkColorScheme(
    primary = slatePrimaryDark,
    onPrimary = slateOnPrimaryDark,
    primaryContainer = slatePrimaryContainerDark,
    onPrimaryContainer = slateOnPrimaryContainerDark,
    secondary = slateSecondaryDark,
    onSecondary = slateOnSecondaryDark,
    secondaryContainer = slateSecondaryContainerDark,
    onSecondaryContainer = slateOnSecondaryContainerDark,
    tertiary = slateTertiaryDark,
    onTertiary = slateOnTertiaryDark,
    tertiaryContainer = slateTertiaryContainerDark,
    onTertiaryContainer = slateOnTertiaryContainerDark,
    error = errorDark,
    onError = onErrorDark,
    errorContainer = errorContainerDark,
    onErrorContainer = onErrorContainerDark,
    background = slateBackgroundDark,
    onBackground = slateOnBackgroundDark,
    surface = slateSurfaceDark,
    onSurface = slateOnSurfaceDark,
    surfaceVariant = slateSurfaceVariantDark,
    onSurfaceVariant = slateOnSurfaceVariantDark,
    outline = slateOutlineDark,
    outlineVariant = slateOutlineVariantDark,
    scrim = scrimDark,
    surfaceContainerLowest = Color(0xFF0C0E10),
    surfaceContainerLow = slateSurfaceContainerLowDark,
    surfaceContainer = slateSurfaceContainerDark,
    surfaceContainerHigh = slateSurfaceContainerHighDark,
    surfaceContainerHighest = slateSurfaceContainerHighestDark,
)

private val terracottaLightScheme = lightColorScheme(
    primary = terraPrimaryLight,
    onPrimary = terraOnPrimaryLight,
    primaryContainer = terraPrimaryContainerLight,
    onPrimaryContainer = terraOnPrimaryContainerLight,
    secondary = terraSecondaryLight,
    onSecondary = terraOnSecondaryLight,
    secondaryContainer = terraSecondaryContainerLight,
    onSecondaryContainer = terraOnSecondaryContainerLight,
    tertiary = terraTertiaryLight,
    onTertiary = terraOnTertiaryLight,
    tertiaryContainer = terraTertiaryContainerLight,
    onTertiaryContainer = terraOnTertiaryContainerLight,
    error = errorLight,
    onError = onErrorLight,
    errorContainer = errorContainerLight,
    onErrorContainer = onErrorContainerLight,
    background = terraBackgroundLight,
    onBackground = terraOnBackgroundLight,
    surface = terraSurfaceLight,
    onSurface = terraOnSurfaceLight,
    surfaceVariant = terraSurfaceVariantLight,
    onSurfaceVariant = terraOnSurfaceVariantLight,
    outline = terraOutlineLight,
    outlineVariant = terraOutlineVariantLight,
    scrim = scrimLight,
    surfaceContainerLowest = Color.White,
    surfaceContainerLow = terraSurfaceContainerLowLight,
    surfaceContainer = terraSurfaceContainerLight,
    surfaceContainerHigh = terraSurfaceContainerHighLight,
    surfaceContainerHighest = terraSurfaceContainerHighestLight,
)

private val terracottaDarkScheme = darkColorScheme(
    primary = terraPrimaryDark,
    onPrimary = terraOnPrimaryDark,
    primaryContainer = terraPrimaryContainerDark,
    onPrimaryContainer = terraOnPrimaryContainerDark,
    secondary = terraSecondaryDark,
    onSecondary = terraOnSecondaryDark,
    secondaryContainer = terraSecondaryContainerDark,
    onSecondaryContainer = terraOnSecondaryContainerDark,
    tertiary = terraTertiaryDark,
    onTertiary = terraOnTertiaryDark,
    tertiaryContainer = terraTertiaryContainerDark,
    onTertiaryContainer = terraOnTertiaryContainerDark,
    error = errorDark,
    onError = onErrorDark,
    errorContainer = errorContainerDark,
    onErrorContainer = onErrorContainerDark,
    background = terraBackgroundDark,
    onBackground = terraOnBackgroundDark,
    surface = terraSurfaceDark,
    onSurface = terraOnSurfaceDark,
    surfaceVariant = terraSurfaceVariantDark,
    onSurfaceVariant = terraOnSurfaceVariantDark,
    outline = terraOutlineDark,
    outlineVariant = terraOutlineVariantDark,
    scrim = scrimDark,
    surfaceContainerLowest = Color(0xFF100C0B),
    surfaceContainerLow = terraSurfaceContainerLowDark,
    surfaceContainer = terraSurfaceContainerDark,
    surfaceContainerHigh = terraSurfaceContainerHighDark,
    surfaceContainerHighest = terraSurfaceContainerHighestDark,
)

@Immutable
data class DechainerThemeStyle(
    val preset: AppThemePreset = AppThemePreset.DEFAULT,
    val isDark: Boolean = false,
    val pureBlack: Boolean = false
) {
    val isLiquidGlass: Boolean get() = preset == AppThemePreset.LIQUID_GLASS
}

val LocalDechainerThemeStyle = staticCompositionLocalOf { DechainerThemeStyle() }

@Immutable
data class ColorFamily(
    val color: Color,
    val onColor: Color,
    val colorContainer: Color,
    val onColorContainer: Color
)

val unspecified_scheme = ColorFamily(
    Color.Unspecified, Color.Unspecified, Color.Unspecified, Color.Unspecified
)

fun ColorScheme.withPureBlack(): ColorScheme = copy(
    background = Color.Black,
    surface = Color.Black,
    surfaceDim = Color.Black,
    surfaceContainerLowest = Color.Black,
    surfaceContainerLow = Color(0xFF0C0D0F),
    surfaceContainer = Color(0xFF121417),
    surfaceContainerHigh = Color(0xFF1A1D21),
    surfaceContainerHighest = Color(0xFF22262B)
)

@Composable
fun resolveColorScheme(
    preset: AppThemePreset,
    darkTheme: Boolean,
    pureBlack: Boolean
): ColorScheme {
    val base = when (preset) {
        AppThemePreset.MATERIAL_YOU -> {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val context = LocalContext.current
                if (darkTheme) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
            } else {
                if (darkTheme) defaultDarkScheme else defaultLightScheme
            }
        }
        AppThemePreset.LIQUID_GLASS -> if (darkTheme) liquidGlassDarkScheme else liquidGlassLightScheme
        AppThemePreset.SLATE -> if (darkTheme) slateDarkScheme else slateLightScheme
        AppThemePreset.TERRACOTTA -> if (darkTheme) terracottaDarkScheme else terracottaLightScheme
        AppThemePreset.DEFAULT -> if (darkTheme) defaultDarkScheme else defaultLightScheme
    }
    return if (darkTheme && pureBlack && preset != AppThemePreset.LIQUID_GLASS) {
        base.withPureBlack()
    } else {
        base
    }
}

@Composable
fun DechainerTheme(
    darkTheme: Boolean? = null,
    overrideConfig: ThemeConfig? = null,
    content: @Composable () -> Unit
) {
    val context = LocalContext.current
    val persistedConfig by ThemeSettings.config.collectAsState()
    val config = overrideConfig ?: run {
        ThemeSettings.ensureLoaded(context)
        persistedConfig
    }

    val systemDark = isSystemInDarkTheme()
    val isDark = darkTheme ?: when (config.mode) {
        ThemeMode.SYSTEM -> systemDark
        ThemeMode.LIGHT -> false
        ThemeMode.DARK -> true
    }

    val colorScheme = resolveColorScheme(
        preset = config.preset,
        darkTheme = isDark,
        pureBlack = config.pureBlack
    )

    val view = LocalView.current
    if (!view.isInEditMode) {
        SideEffect {
            val window = (view.context as? Activity)?.window
            if (window != null) {
                val controller = WindowCompat.getInsetsController(window, view)
                controller.isAppearanceLightStatusBars = !isDark
                controller.isAppearanceLightNavigationBars = !isDark
            }
        }
    }

    val style = DechainerThemeStyle(
        preset = config.preset,
        isDark = isDark,
        pureBlack = config.pureBlack && isDark && config.preset != AppThemePreset.LIQUID_GLASS
    )

    CompositionLocalProvider(
        LocalDechainerThemeStyle provides style,
        LocalContentColor provides colorScheme.onBackground
    ) {
        MaterialTheme(
            colorScheme = colorScheme,
            typography = AppTypography,
            content = content
        )
    }
}
