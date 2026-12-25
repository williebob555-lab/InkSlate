package com.inksheets.desktop

import androidx.compose.material3.Typography
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.platform.Font
import java.io.File

/** The letters of a system whose own are wide (Verdana's widths are those of DejaVu Sans, common on Linux). */
internal val wideType: Typography = File("C:/Windows/Fonts/verdana.ttf").takeIf { it.exists() }?.let { f ->
    val w = FontFamily(Font(f)); val t = Typography()
    Typography(t.displayLarge.copy(fontFamily = w), t.displayMedium.copy(fontFamily = w), t.displaySmall.copy(fontFamily = w),
        t.headlineLarge.copy(fontFamily = w), t.headlineMedium.copy(fontFamily = w), t.headlineSmall.copy(fontFamily = w),
        t.titleLarge.copy(fontFamily = w), t.titleMedium.copy(fontFamily = w), t.titleSmall.copy(fontFamily = w),
        t.bodyLarge.copy(fontFamily = w), t.bodyMedium.copy(fontFamily = w), t.bodySmall.copy(fontFamily = w),
        t.labelLarge.copy(fontFamily = w), t.labelMedium.copy(fontFamily = w), t.labelSmall.copy(fontFamily = w))
} ?: Typography()

/** A dock button by its name, whether that stands on one line or, where letters are wide, one word over the other. */
internal fun androidx.compose.ui.test.SemanticsNodeInteractionsProvider.onDockName(name: String) =
    onNode(androidx.compose.ui.test.hasText(name) or androidx.compose.ui.test.hasText(name.replaceFirst(' ', '\n')))
