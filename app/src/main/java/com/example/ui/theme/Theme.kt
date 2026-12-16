package com.example.ui.theme

import android.app.Activity
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat

private val DarkColorScheme = darkColorScheme(
    primary = ComicVermilion,
    onPrimary = OnComicVermilion,
    primaryContainer = ComicVermilionContainer,
    onPrimaryContainer = OnComicVermilionContainer,
    secondary = HalftoneAmber,
    onSecondary = OnHalftoneAmber,
    secondaryContainer = HalftoneAmberContainer,
    onSecondaryContainer = OnHalftoneAmberContainer,
    tertiary = DriveCyan,
    onTertiary = OnDriveCyan,
    tertiaryContainer = DriveCyanContainer,
    onTertiaryContainer = OnDriveCyanContainer,
    background = InkObsidian,
    onBackground = PaperCream,
    surface = InkSurface,
    onSurface = PaperCream,
    surfaceVariant = InkSurfaceElevated,
    onSurfaceVariant = PaperMuted,
    surfaceContainerLowest = InkObsidian,
    surfaceContainerLow = InkSurface,
    surfaceContainer = InkSurfaceElevated,
    surfaceContainerHigh = InkSurfaceHigh,
    surfaceContainerHighest = InkOutline,
    outline = InkOutline,
    outlineVariant = InkOutlineSubtle
)

private val LightColorScheme = lightColorScheme(
    primary = PrintVermilion,
    onPrimary = PrintPaperSurface,
    primaryContainer = PrintVermilionContainer,
    onPrimaryContainer = PrintInk,
    secondary = PrintAmber,
    onSecondary = PrintPaperSurface,
    secondaryContainer = PrintAmberContainer,
    onSecondaryContainer = PrintInk,
    tertiary = PrintCyan,
    onTertiary = PrintPaperSurface,
    tertiaryContainer = PrintCyanContainer,
    onTertiaryContainer = PrintInk,
    background = PrintPaperBg,
    onBackground = PrintInk,
    surface = PrintPaperSurface,
    onSurface = PrintInk,
    surfaceVariant = PrintPaperVariant,
    onSurfaceVariant = PrintInkMuted,
    surfaceContainerLowest = PrintPaperSurface,
    surfaceContainerLow = PrintPaperBg,
    surfaceContainer = PrintPaperVariant,
    surfaceContainerHigh = PrintPaperHigh,
    surfaceContainerHighest = PrintOutline,
    outline = PrintOutline,
    outlineVariant = PrintPaperHigh
)

val QuadriBoxShapes = Shapes(
    extraSmall = RoundedCornerShape(6.dp),
    small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(14.dp),
    large = RoundedCornerShape(20.dp),
    extraLarge = RoundedCornerShape(28.dp)
)

@Composable
fun QuadriBoxTheme(
    darkTheme: Boolean = true,
    useSystemTheme: Boolean = false,
    content: @Composable () -> Unit
) {
    val resolvedDark = if (useSystemTheme) isSystemInDarkTheme() else darkTheme
    val colorScheme = if (resolvedDark) DarkColorScheme else LightColorScheme

    val view = LocalView.current
    if (!view.isInEditMode) {
        SideEffect {
            val window = (view.context as? Activity)?.window
            if (window != null) {
                WindowCompat.getInsetsController(window, view).apply {
                    isAppearanceLightStatusBars = !resolvedDark
                    isAppearanceLightNavigationBars = !resolvedDark
                }
            }
        }
    }

    MaterialTheme(
        colorScheme = colorScheme,
        typography = QuadriBoxTypography,
        shapes = QuadriBoxShapes,
        content = content
    )
}
