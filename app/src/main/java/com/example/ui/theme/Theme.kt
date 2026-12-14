package com.example.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

private val DiscoveryDarkColorScheme = darkColorScheme(
    primary = CyanLuminous,
    onPrimary = DeepSpaceBackground,
    primaryContainer = CyanContainerDark,
    onPrimaryContainer = IceText,
    secondary = IndigoElectric,
    onSecondary = DeepSpaceBackground,
    secondaryContainer = IndigoContainerDark,
    onSecondaryContainer = IceText,
    tertiary = TealSpark,
    onTertiary = DeepSpaceBackground,
    background = DeepSpaceBackground,
    onBackground = IceText,
    surface = DeepSpaceSurface,
    onSurface = IceText,
    surfaceVariant = DeepSpaceSurfaceVariant,
    onSurfaceVariant = SlateMuted,
    surfaceContainerHigh = DeepSpaceSurfaceHigh,
    outline = OutlineDark,
    error = ErrorDark,
    onError = DeepSpaceBackground,
    errorContainer = ErrorContainerDark,
    onErrorContainer = IceText
)

private val DiscoveryLightColorScheme = lightColorScheme(
    primary = SapphirePrimary,
    onPrimary = Color.White,
    primaryContainer = SapphireContainerLight,
    onPrimaryContainer = InkText,
    secondary = IndigoSecondary,
    onSecondary = Color.White,
    secondaryContainer = IndigoContainerLight,
    onSecondaryContainer = InkText,
    tertiary = TealAccent,
    onTertiary = Color.White,
    background = AlabasterBackground,
    onBackground = InkText,
    surface = PureSurface,
    onSurface = InkText,
    surfaceVariant = SoftSurfaceVariant,
    onSurfaceVariant = SlateSubtle,
    surfaceContainerHigh = SoftSurfaceHigh,
    outline = OutlineLight,
    error = ErrorLight,
    onError = Color.White,
    errorContainer = ErrorContainerLight,
    onErrorContainer = InkText
)

private val DiscoveryShapes = Shapes(
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(18.dp),
    large = RoundedCornerShape(24.dp),
    extraLarge = RoundedCornerShape(30.dp)
)

@Composable
fun DiscoveryAiTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit
) {
    val colorScheme = if (darkTheme) DiscoveryDarkColorScheme else DiscoveryLightColorScheme

    MaterialTheme(
        colorScheme = colorScheme,
        typography = DiscoveryTypography,
        shapes = DiscoveryShapes,
        content = content
    )
}
