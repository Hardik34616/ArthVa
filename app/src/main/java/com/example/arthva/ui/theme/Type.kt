package com.example.arthva.ui.theme

import androidx.compose.ui.text.font.*
import com.example.arthva.R

@OptIn(androidx.compose.ui.text.ExperimentalTextApi::class)
val GoogleSans = FontFamily(
    Font(R.font.google_sans),
    Font(R.font.google_sans, FontWeight.Medium, variationSettings = FontVariation.Settings(FontVariation.weight(500))),
    Font(R.font.google_sans, FontWeight.SemiBold, variationSettings = FontVariation.Settings(FontVariation.weight(600))),
    Font(R.font.google_sans, FontWeight.Bold, variationSettings = FontVariation.Settings(FontVariation.weight(700)))
)


