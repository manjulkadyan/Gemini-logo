package com.manjulkadyan.unmark.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

private val Colors = darkColorScheme(
    primary = Color(0xFF4FD1C5),
    onPrimary = Color(0xFF00201D),
    secondary = Color(0xFF9AD0FF),
    background = Color(0xFF101418),
    surface = Color(0xFF161B20),
    surfaceVariant = Color(0xFF222A31),
    onBackground = Color(0xFFE3E8EC),
    onSurface = Color(0xFFE3E8EC),
    onSurfaceVariant = Color(0xFFB4BEC6),
)

@Composable
fun UnmarkTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = Colors, content = content)
}
