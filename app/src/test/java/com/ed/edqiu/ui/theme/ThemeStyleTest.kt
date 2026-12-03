package com.ed.edqiu.ui.theme

import org.junit.Assert.assertEquals
import org.junit.Test

class ThemeStyleTest {
    @Test
    fun missingOrUnknownStyleKeepsTheExistingClassicAppearance() {
        assertEquals(ThemeStyle.CLASSIC, ThemeStyle.fromStorage(null))
        assertEquals(ThemeStyle.CLASSIC, ThemeStyle.fromStorage(""))
        assertEquals(ThemeStyle.CLASSIC, ThemeStyle.fromStorage("legacy-value"))
    }

    @Test
    fun storedStyleRoundTripsWithoutChangingThemeModeValues() {
        assertEquals(ThemeStyle.CLASSIC, ThemeStyle.fromStorage("classic"))
        assertEquals(ThemeStyle.COUI, ThemeStyle.fromStorage("coui"))

        // Existing light/dark preference values stay independent and backward compatible.
        assertEquals(ThemeMode.SYSTEM, ThemeMode.fromStorage(null))
        assertEquals(ThemeMode.LIGHT, ThemeMode.fromStorage("light"))
        assertEquals(ThemeMode.DARK, ThemeMode.fromStorage("dark"))
    }
}
