package com.inkslate.core

/** Light or dark, or whichever the device is using. Kept per device, like everything on screen. */
enum class ThemeChoice(val label: String) {
    SYSTEM("System"), LIGHT("Light"), DARK("Dark");

    fun isDark(systemDark: Boolean): Boolean = when (this) {
        SYSTEM -> systemDark
        LIGHT -> false
        DARK -> true
    }

    companion object {
        fun named(name: String?, fallback: ThemeChoice): ThemeChoice = entries.firstOrNull { it.name == name } ?: fallback
    }
}
