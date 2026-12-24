package com.example.arthva.ui.theme

import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle

private val scheme = lightColorScheme(
    primary = Emerald, background = Color.White, surface = Color.White,
    onSurface = Color.Black, onBackground = Color.Black, outline = Outline
)

@Composable
fun ArthvaTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = scheme,
        typography = Typography(bodyLarge = TextStyle(fontFamily = GoogleSans)),
        content = content
    )
}
