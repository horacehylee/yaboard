package com.horace.yaboard

import org.junit.Assert.assertEquals
import org.junit.Test

class StartupModeTest {

    @Test
    fun unsetPrefsDefaultToEnglish() {
        assertEquals("EN", startupModePersist(null, null, null))
    }

    @Test
    fun fixedLanguageAlwaysWins() {
        assertEquals("QUICK", startupModePersist("QUICK", "CJ3", "CJ3"))
        assertEquals("CJ3", startupModePersist("CJ3", "QUICK", "QUICK"))
    }

    @Test
    fun lastKeepsTheToggledLanguage() {
        assertEquals("QUICK", startupModePersist("LAST", "QUICK", "QUICK"))
        assertEquals("CJ3", startupModePersist("LAST", "CJ3", null))
    }

    @Test
    fun lastFallsBackToEnglishWithoutSavedMode() {
        assertEquals("EN", startupModePersist("LAST", null, "QUICK"))
        assertEquals("EN", startupModePersist("LAST", "EN", "QUICK"))
    }

    @Test
    fun unknownStartupValueFallsBackToEnglish() {
        assertEquals("EN", startupModePersist("bogus", "bogus", "bogus"))
    }
}
