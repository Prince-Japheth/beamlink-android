package com.beamlink.mobile.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color

@Immutable
data class ApplePalette(
    val isDark: Boolean,
    val background: Color,
    val card: Color,
    val secondaryFill: Color,
    val tabBar: Color,
    val label: Color,
    val secondaryLabel: Color,
    val tertiaryLabel: Color,
    val separator: Color,
    val blue: Color,
    val green: Color,
    val indigo: Color,
    val orange: Color,
    val red: Color,
    val gray: Color,
    val switchOff: Color,
    val thumb: Color = Color.White
)

private val AppleLightPalette = ApplePalette(
    isDark = false,
    background = Color(0xFFF2F2F7),
    card = Color(0xFFFFFFFF),
    secondaryFill = Color(0xFFE5E5EA),
    tabBar = Color(0xFFF9F9F9),
    label = Color(0xFF000000),
    secondaryLabel = Color(0xFF8E8E93),
    tertiaryLabel = Color(0xFFAEAEB2),
    separator = Color(0xFFD1D1D6),
    blue = Color(0xFF007AFF),
    green = Color(0xFF34C759),
    indigo = Color(0xFF5856D6),
    orange = Color(0xFFFF9500),
    red = Color(0xFFFF3B30),
    gray = Color(0xFF8E8E93),
    switchOff = Color(0xFFE9E9EB)
)

private val AppleDarkPalette = ApplePalette(
    isDark = true,
    background = Color(0xFF000000),
    card = Color(0xFF1C1C1E),
    secondaryFill = Color(0xFF2C2C2E),
    tabBar = Color(0xFF161618),
    label = Color(0xFFFFFFFF),
    secondaryLabel = Color(0xFF8E8E93),
    tertiaryLabel = Color(0xFF636366),
    separator = Color(0xFF38383A),
    blue = Color(0xFF0A84FF),
    green = Color(0xFF30D158),
    indigo = Color(0xFF5E5CE6),
    orange = Color(0xFFFF9F0A),
    red = Color(0xFFFF453A),
    gray = Color(0xFF8E8E93),
    switchOff = Color(0xFF39393D)
)

val LocalAppleColors = staticCompositionLocalOf { AppleDarkPalette }

object AppleTheme {
    val colors: ApplePalette
        @Composable
        get() = LocalAppleColors.current
}

@Composable
fun BeamLinkTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit
) {
    val palette = if (darkTheme) AppleDarkPalette else AppleLightPalette
    val materialScheme = if (darkTheme) {
        darkColorScheme(
            primary = palette.blue,
            onPrimary = Color.White,
            secondary = palette.green,
            background = palette.background,
            surface = palette.card,
            onBackground = palette.label,
            onSurface = palette.label,
            surfaceVariant = palette.secondaryFill,
            onSurfaceVariant = palette.secondaryLabel,
            error = palette.red
        )
    } else {
        lightColorScheme(
            primary = palette.blue,
            onPrimary = Color.White,
            secondary = palette.green,
            background = palette.background,
            surface = palette.card,
            onBackground = palette.label,
            onSurface = palette.label,
            surfaceVariant = palette.secondaryFill,
            onSurfaceVariant = palette.secondaryLabel,
            error = palette.red
        )
    }

    CompositionLocalProvider(LocalAppleColors provides palette) {
        MaterialTheme(
            colorScheme = materialScheme,
            content = content
        )
    }
}
