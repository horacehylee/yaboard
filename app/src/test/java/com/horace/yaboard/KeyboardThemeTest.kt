package com.horace.yaboard

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class KeyboardThemeTest {

    @Test
    fun mixEndpointsAreExact() {
        val from = 0xFF112233.toInt()
        val to = 0xFF445566.toInt()
        assertEquals(from, KeyboardThemes.mix(from, to, 0f))
        assertEquals(to, KeyboardThemes.mix(from, to, 1f))
    }

    @Test
    fun systemPaletteFollowsNight() {
        assertEquals(0xFFF1F3F4.toInt(), KeyboardThemes.palette("system", isNight = false).bg)
        assertEquals(0xFF373A3F.toInt(), KeyboardThemes.palette("system", isNight = true).bg)
    }

    @Test
    fun coloredPalettesKeepBaseAsBackground() {
        val yellow = 0xFFF9AB00.toInt()
        val blue = 0xFF1A73E8.toInt()
        assertTrue(KeyboardThemes.luminance(yellow) > 0.55f)
        assertTrue(KeyboardThemes.luminance(blue) <= 0.55f)
        assertEquals(yellow, KeyboardThemes.colored(yellow).bg)
        assertEquals(blue, KeyboardThemes.colored(blue).bg)
    }

    @Test
    fun onAccentAdaptsToAccentBrightness() {
        assertEquals(0xFFFFFFFF.toInt(), KeyboardThemes.onAccentFor(0xFF4C8DF6.toInt()))
        assertEquals(0xFF0B0E11.toInt(), KeyboardThemes.onAccentFor(0xFFFFFFFF.toInt()))
    }

    @Test
    fun darkDefaultUsesWhiteOnAccentAndPlainIcons() {
        val theme = KeyboardThemes.skeleton(night = true, accent = KeyboardThemes.DEFAULT_ACCENT)
        assertEquals(0xFFFFFFFF.toInt(), theme.onAccent)
        assertEquals(0xFFB0B1B3.toInt(), theme.hint)
        assertEquals(0xFF292E32.toInt(), theme.toolbarBg)
    }

    @Test
    fun unknownIdFallsBackToSystem() {
        assertEquals(0xFF373A3F.toInt(), KeyboardThemes.palette("bogus", isNight = true).bg)
    }
}
