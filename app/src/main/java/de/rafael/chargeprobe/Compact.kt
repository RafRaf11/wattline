package de.rafael.chargeprobe

import androidx.compose.material3.Typography
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.TextUnitType

/**
 * Compact UI, like Homeping (owner's wish, 2026-12-13): everything at 88 % (dp) and text at 77 %
 * (sp × density × fontScale), with line height 1.3 em instead of Material's fixed values.
 */
const val UI_SCALE = 0.88f

fun compactTypography(): Typography = Typography().run {
    fun TextStyle.c() = copy(lineHeight = TextUnit(1.3f, TextUnitType.Em))
    copy(displayLarge.c(), displayMedium.c(), displaySmall.c(), headlineLarge.c(), headlineMedium.c(), headlineSmall.c(),
        titleLarge.c(), titleMedium.c(), titleSmall.c(), bodyLarge.c(), bodyMedium.c(), bodySmall.c(),
        labelLarge.c(), labelMedium.c(), labelSmall.c())
}

@Composable
fun CompactScale(content: @Composable () -> Unit) {
    val d = LocalDensity.current
    CompositionLocalProvider(LocalDensity provides Density(d.density * UI_SCALE, d.fontScale * UI_SCALE), content = content)
}
