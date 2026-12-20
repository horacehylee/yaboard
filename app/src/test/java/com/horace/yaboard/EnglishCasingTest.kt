package com.horace.yaboard

import org.junit.Assert.assertEquals
import org.junit.Test

class EnglishCasingTest {
    @Test
    fun lowercasesAndCapitalizesSentences() {
        assertEquals(
            "Hello there. How are you?",
            EnglishCasing.apply("HELLO THERE. HOW ARE YOU?"),
        )
    }

    @Test
    fun capitalizesStandaloneI() {
        assertEquals(
            "This is what I need",
            EnglishCasing.apply("THIS IS WHAT I NEED"),
        )
    }

    @Test
    fun preservesCommonAcronyms() {
        assertEquals("Use the USB cable and CPU", EnglishCasing.apply("USE THE USB CABLE AND CPU"))
    }
}
