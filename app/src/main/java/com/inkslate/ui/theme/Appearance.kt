package com.inkslate.ui.theme

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.inkslate.core.ThemeChoice

/** The person's choice of light or dark. Compose state, so the whole app changes as it is picked. */
object Appearance {
    private const val FILE = "appearance"
    private const val KEY = "theme"

    var theme by mutableStateOf(ThemeChoice.SYSTEM)
        private set

    fun load(context: Context) {
        theme = ThemeChoice.named(
            context.getSharedPreferences(FILE, Context.MODE_PRIVATE).getString(KEY, null), ThemeChoice.SYSTEM
        )
    }

    fun choose(context: Context, choice: ThemeChoice) {
        theme = choice
        context.getSharedPreferences(FILE, Context.MODE_PRIVATE).edit().putString(KEY, choice.name).apply()
    }
}
