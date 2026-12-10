package com.oldlauncher.app.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density

val SosRed = Color(0xFFB3141B)
val DarkRed = Color(0xFF6B0409)
val CallGreen = Color(0xFF14653A)
val WarningYellow = Color(0xFFFFD43B)
val Ink = Color(0xFF101418)
val WidgetBacking = Color(0xFF26352D)

private val Light = lightColorScheme(
    primary = CallGreen,
    onPrimary = Color.White,
    primaryContainer = Color(0xFFD5EBDD),
    onPrimaryContainer = Ink,
    secondaryContainer = Color(0xFFD5EBDD),
    onSecondaryContainer = Ink,
    background = Color(0xFFEFF2F0),
    onBackground = Ink,
    surface = Color.White,
    onSurface = Ink,
    surfaceVariant = Color(0xFFDDE3DF),
    onSurfaceVariant = Color(0xFF39423D),
    surfaceContainerHigh = Color.White,
    surfaceContainerHighest = Color(0xFFDDE3DF),
    outline = Color(0xFF66706A),
    error = SosRed,
    onError = Color.White,
)

private val Dark = darkColorScheme(
    primary = Color(0xFF8BDBAA),
    onPrimary = Ink,
    primaryContainer = Color(0xFF1C4A30),
    onPrimaryContainer = Color.White,
    secondaryContainer = Color(0xFF1C4A30),
    onSecondaryContainer = Color.White,
    background = Color.Black,
    onBackground = Color.White,
    surface = Color(0xFF1B201D),
    onSurface = Color.White,
    surfaceVariant = Color(0xFF2E3531),
    onSurfaceVariant = Color(0xFFD3DBD6),
    surfaceContainerHigh = Color(0xFF1B201D),
    surfaceContainerHighest = Color(0xFF2E3531),
    outline = Color(0xFF9AA59F),
    error = Color(0xFFFFB3AE),
    onError = Ink,
)

/** [textScale] sets the smallest allowed text size. A larger size chosen in Android's settings still wins. */
@Composable
fun LauncherTheme(dark: Boolean, textScale: Float, content: @Composable () -> Unit) {
    val density = LocalDensity.current
    MaterialTheme(colorScheme = if (dark) Dark else Light) {
        CompositionLocalProvider(
            LocalDensity provides Density(density.density, maxOf(density.fontScale, textScale)),
            content = content,
        )
    }
}
