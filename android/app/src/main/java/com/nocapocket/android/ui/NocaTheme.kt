package com.nocapocket.android.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

private val NocaLightColors = lightColorScheme(
    primary = Color(0xFF526B53),
    onPrimary = Color(0xFFFCF9F2),
    primaryContainer = Color(0xFFEAEFE6),
    onPrimaryContainer = Color(0xFF283B29),
    background = Color(0xFFF7F3EA),
    onBackground = Color(0xFF2B2721),
    surface = Color(0xFFFCF9F2),
    onSurface = Color(0xFF2B2721),
    surfaceVariant = Color(0xFFF2ECE0),
    onSurfaceVariant = Color(0xFF6B6356),
    outline = Color(0xFFDFD7C5)
)

private val NocaDarkColors = darkColorScheme(
    primary = Color(0xFFA7C79E),
    onPrimary = Color(0xFF1A1815),
    primaryContainer = Color(0xFF263026),
    onPrimaryContainer = Color(0xFFB8D6AF),
    background = Color(0xFF1A1815),
    onBackground = Color(0xFFF3EDE2),
    surface = Color(0xFF221F1B),
    onSurface = Color(0xFFF3EDE2),
    surfaceVariant = Color(0xFF2B2621),
    onSurfaceVariant = Color(0xFF9C9385),
    outline = Color(0xFF3A342D)
)

@Composable
fun NocaPocketTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit
) {
    MaterialTheme(
        colorScheme = if (darkTheme) NocaDarkColors else NocaLightColors,
        content = content
    )
}
