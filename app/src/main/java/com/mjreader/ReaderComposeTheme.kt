package com.mjreader

import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import dev.mjbase.ui.MjDefaults
import dev.mjbase.ui.MjTheme
import dev.mjbase.ui.MjThemeMode

@Composable
internal fun ReaderComposeTheme(
    theme: ReaderOptions,
    primary: Int = theme.accent(),
    content: @Composable () -> Unit,
) {
    val light = theme.light()
    val mode = if (light) MjThemeMode.Light else MjThemeMode.Dark
    val defaults = if (light) MjDefaults.lightColorScheme else MjDefaults.darkColorScheme
    val palette = defaults.copy(
        primary = Color(primary), onPrimary = Color(theme.onAccent()),
        primaryContainer = Color(theme.selection()), onPrimaryContainer = Color(theme.onSelection()),
        background = Color(theme.background()), onBackground = Color(theme.ink()),
        surface = Color(theme.surface()), onSurface = Color(theme.ink()),
        onSurfaceVariant = Color(theme.muted()), surfaceContainerHigh = Color(theme.surfaceHigh()),
        surfaceContainerHighest = Color(theme.surfaceHigh()),
        outline = Color(theme.outline()), error = Color(theme.error()),
    )
    MjTheme(mode, lightColors = palette, darkColors = palette, content = content)
}
