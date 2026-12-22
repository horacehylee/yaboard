package com.horace.yaboard

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** Drives the real store through the calls the IME and settings screen make. */
class VoiceReplacementsTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private fun store(): VoiceReplacements =
        VoiceReplacements(File(tmp.newFolder(), "replacements.tsv"))

    @Test
    fun `ships with cantonese spelling defaults`() {
        val store = store()
        assertEquals("我係度", store.apply("我喺度"))
        assertEquals("多d", store.apply("多啲"))
    }

    @Test
    fun `edits persist across a simulated restart`() {
        val file = File(tmp.newFolder(), "replacements.tsv")
        val first = VoiceReplacements(file)
        first.remove("喺")
        first.set("whatsapp", "WhatsApp")

        val second = VoiceReplacements(file)
        assertEquals("WhatsApp message", second.apply("whatsapp message"))
        assertEquals("多d", second.apply("多啲"))
        assertFalse(second.all().any { it.first == "喺" })
    }

    @Test
    fun `longest match wins`() {
        val store = store()
        store.set("a", "1")
        store.set("ab", "2")
        assertEquals("2", store.apply("ab"))
    }

    @Test
    fun `rules never chain into each other`() {
        val store = store()
        store.set("ab", "xy")
        store.set("y", "z")
        assertEquals("xy", store.apply("ab"))
    }

    @Test
    fun `empty or sanitized-out entries are refused`() {
        val store = store()
        store.set("  ", "x")
        store.set("ok", " ")
        assertTrue(store.all().none { it.first == "ok" })
    }
}
