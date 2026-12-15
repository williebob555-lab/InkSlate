package com.inkslate.desktop

import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.test.*
import androidx.compose.foundation.layout.Column
import com.inkslate.core.ThemeChoice
import org.junit.After
import org.junit.Assert.*
import org.junit.Test

@OptIn(ExperimentalTestApi::class)
class ThemeChoiceTest {
    @After fun restore() = Appearance.choose(ThemeChoice.DARK)

    @Test fun `picking a theme in Settings changes the app at once and is kept`() = runDesktopComposeUiTest(width = 700, height = 300) {
        var background = Color.Unspecified
        setContent { InkSlateTheme { background = MaterialTheme.colorScheme.background; Column { ThemeSection() } } }
        assertTrue("dark until someone chooses", background.luminance() < .2f)
        onNodeWithText("Dark").performClick()
        onNodeWithText("Light").performClick()
        waitForIdle()
        assertTrue(background.luminance() > .8f)
        assertEquals(ThemeChoice.LIGHT, Appearance.theme)
        assertEquals("LIGHT", DesktopPrefs.get("theme"))
    }

    @Test fun `system follows the device and the others do not`() {
        for (system in listOf(true, false)) {
            assertEquals(system, ThemeChoice.SYSTEM.isDark(system))
            assertTrue(ThemeChoice.DARK.isDark(system)); assertFalse(ThemeChoice.LIGHT.isDark(system))
        }
        assertEquals(ThemeChoice.SYSTEM, ThemeChoice.named("nonsense", ThemeChoice.SYSTEM))
    }
}
