package com.laradroid.app.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

private val LaraDroidColors = lightColorScheme(
    primary = Color(0xFFD92D20),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFFFE1DC),
    onPrimaryContainer = Color(0xFF7A140C),
    secondary = Color(0xFF4B5563),
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFE5E7EB),
    onSecondaryContainer = Color(0xFF1F2937),
    background = Color(0xFFFFF8F6),
    onBackground = Color(0xFF1F2937),
    surface = Color.White,
    onSurface = Color(0xFF1F2937),
    surfaceVariant = Color(0xFFF5EDEA),
    onSurfaceVariant = Color(0xFF5B5560),
    error = Color(0xFFB42318)
)

@Composable
fun LaraDroidTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = LaraDroidColors,
        content = content
    )
}
