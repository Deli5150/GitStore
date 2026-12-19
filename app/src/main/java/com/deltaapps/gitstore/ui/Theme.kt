package com.deltaapps.gitstore.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color

/** iOS-style system colors. */
@Immutable
data class StoreColors(
    val background: Color,
    val grouped: Color,
    val card: Color,
    val label: Color,
    val secondary: Color,
    val tertiary: Color,
    val separator: Color,
    val accent: Color,
    val fill: Color,
    val destructive: Color,
    val dark: Boolean,
)

private val Light = StoreColors(
    background = Color(0xFFFFFFFF),
    grouped = Color(0xFFF2F2F7),
    card = Color(0xFFFFFFFF),
    label = Color(0xFF000000),
    secondary = Color(0xFF8A8A8E),
    tertiary = Color(0xFFC4C4C7),
    separator = Color(0xFFD1D1D6),
    accent = Color(0xFF007AFF),
    fill = Color(0xFFEFEFF4),
    destructive = Color(0xFFFF3B30),
    dark = false,
)

private val Dark = StoreColors(
    background = Color(0xFF000000),
    grouped = Color(0xFF000000),
    card = Color(0xFF1C1C1E),
    label = Color(0xFFFFFFFF),
    secondary = Color(0xFF8D8D93),
    tertiary = Color(0xFF48484A),
    separator = Color(0xFF38383A),
    accent = Color(0xFF0A84FF),
    fill = Color(0xFF2C2C2E),
    destructive = Color(0xFFFF453A),
    dark = true,
)

val LocalStoreColors = staticCompositionLocalOf { Light }

object Store {
    val colors: StoreColors
        @Composable get() = LocalStoreColors.current
}

@Composable
fun GitStoreTheme(content: @Composable () -> Unit) {
    val dark = isSystemInDarkTheme()
    val c = if (dark) Dark else Light
    val scheme = if (dark) {
        darkColorScheme(
            primary = c.accent, background = c.background, surface = c.background,
            onBackground = c.label, onSurface = c.label, surfaceVariant = c.fill,
        )
    } else {
        lightColorScheme(
            primary = c.accent, background = c.background, surface = c.background,
            onBackground = c.label, onSurface = c.label, surfaceVariant = c.fill,
        )
    }
    MaterialTheme(colorScheme = scheme) {
        CompositionLocalProvider(LocalStoreColors provides c, content = content)
    }
}
