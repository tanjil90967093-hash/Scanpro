package com.example.ui.theme

import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext
import com.example.domain.model.ThemeMode

private val ScanProLightColorScheme = lightColorScheme(
    primary = EmeraldPrimaryLight,
    onPrimary = OnEmeraldPrimaryLight,
    primaryContainer = EmeraldPrimaryContainerLight,
    onPrimaryContainer = OnEmeraldPrimaryContainerLight,
    secondary = JadeSecondaryLight,
    onSecondary = OnJadeSecondaryLight,
    secondaryContainer = JadeSecondaryContainerLight,
    onSecondaryContainer = OnJadeSecondaryContainerLight,
    tertiary = TealTertiaryLight,
    onTertiary = OnTealTertiaryLight,
    tertiaryContainer = TealTertiaryContainerLight,
    onTertiaryContainer = OnTealTertiaryContainerLight,
    background = PaperBackgroundLight,
    onBackground = OnPaperBackgroundLight,
    surface = PaperSurfaceLight,
    onSurface = OnPaperSurfaceLight,
    surfaceVariant = MintSurfaceVariantLight,
    onSurfaceVariant = OnMintSurfaceVariantLight,
    surfaceContainerLowest = PaperSurfaceLight,
    surfaceContainerLow = PaperBackgroundLight,
    surfaceContainer = MintSurfaceVariantLight,
    surfaceContainerHigh = ColorTokens.SurfaceHighLight,
    surfaceContainerHighest = ColorTokens.SurfaceHighestLight,
    outline = SageOutlineLight,
    outlineVariant = SageOutlineVariantLight,
    error = ErrorLight,
    onError = OnErrorLight,
    errorContainer = ErrorContainerLight,
    onErrorContainer = OnErrorContainerLight
)

private val ScanProDarkColorScheme = darkColorScheme(
    primary = EmeraldPrimaryDark,
    onPrimary = OnEmeraldPrimaryDark,
    primaryContainer = EmeraldPrimaryContainerDark,
    onPrimaryContainer = OnEmeraldPrimaryContainerDark,
    secondary = JadeSecondaryDark,
    onSecondary = OnJadeSecondaryDark,
    secondaryContainer = JadeSecondaryContainerDark,
    onSecondaryContainer = OnJadeSecondaryContainerDark,
    tertiary = TealTertiaryDark,
    onTertiary = OnTealTertiaryDark,
    tertiaryContainer = TealTertiaryContainerDark,
    onTertiaryContainer = OnTealTertiaryContainerDark,
    background = ForestBackgroundDark,
    onBackground = OnForestBackgroundDark,
    surface = ForestSurfaceDark,
    onSurface = OnForestSurfaceDark,
    surfaceVariant = ForestSurfaceVariantDark,
    onSurfaceVariant = OnForestSurfaceVariantDark,
    surfaceContainerLowest = ForestBackgroundDark,
    surfaceContainerLow = ForestSurfaceDark,
    surfaceContainer = ForestSurfaceVariantDark,
    surfaceContainerHigh = ColorTokens.SurfaceHighDark,
    surfaceContainerHighest = ColorTokens.SurfaceHighestDark,
    outline = ForestOutlineDark,
    outlineVariant = ForestOutlineVariantDark,
    error = ErrorDark,
    onError = OnErrorDark,
    errorContainer = ErrorContainerDark,
    onErrorContainer = OnErrorContainerDark
)

private object ColorTokens {
    val SurfaceHighLight = androidx.compose.ui.graphics.Color(0xFFEDF6F1)
    val SurfaceHighestLight = androidx.compose.ui.graphics.Color(0xFFE1EFE7)
    val SurfaceHighDark = androidx.compose.ui.graphics.Color(0xFF20362C)
    val SurfaceHighestDark = androidx.compose.ui.graphics.Color(0xFF274236)
}

@Composable
fun ScanProTheme(
    themeMode: ThemeMode = ThemeMode.SYSTEM,
    dynamicColor: Boolean = false,
    content: @Composable () -> Unit
) {
    val darkTheme = when (themeMode) {
        ThemeMode.SYSTEM -> isSystemInDarkTheme()
        ThemeMode.LIGHT -> false
        ThemeMode.DARK -> true
    }

    val colorScheme = when {
        dynamicColor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> {
            val context = LocalContext.current
            if (darkTheme) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
        }
        darkTheme -> ScanProDarkColorScheme
        else -> ScanProLightColorScheme
    }

    MaterialTheme(
        colorScheme = colorScheme,
        typography = ScanProTypography,
        shapes = ScanProShapes,
        content = content
    )
}
