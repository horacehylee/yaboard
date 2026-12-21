package com.horace.yaboard

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class LearnedTest {

    @Test
    fun `phrase match replaces a close variant after enough uses`() {
        val phrases = mapOf("good morning" to 5)
        assertEquals("good morning", LearnedText.matchPhrase("good moring", phrases))
    }

    @Test
    fun `phrase match ignores rare phrases`() {
        val phrases = mapOf("good morning" to 2)
        assertNull(LearnedText.matchPhrase("good moring", phrases))
    }

    @Test
    fun `phrase match ignores unrelated text`() {
        val phrases = mapOf("good morning" to 5)
        assertNull(LearnedText.matchPhrase("call me later today", phrases))
    }

    @Test
    fun `token correction fixes learned words`() {
        val words = mapOf("hello" to 4, "world" to 6)
        assertEquals("hello world", LearnedText.correctTokens("helo world", words))
    }

    @Test
    fun `token correction keeps capitalization and punctuation`() {
        val words = mapOf("hello" to 4)
        assertEquals("Hello there.", LearnedText.correctTokens("Helo there.", words))
    }

    @Test
    fun `token correction leaves stored words alone`() {
        val words = mapOf("the" to 9)
        assertEquals("the cat", LearnedText.correctTokens("the cat", words))
    }

    @Test
    fun `token correction needs three uses`() {
        val words = mapOf("hello" to 2)
        assertEquals("helo", LearnedText.correctTokens("helo", words))
    }

    @Test
    fun `token correction rejects distant guesses`() {
        val words = mapOf("hello" to 9)
        assertEquals("xyzq", LearnedText.correctTokens("xyzq", words))
    }

    @Test
    fun `sanitize strips storage-hostile characters`() {
        assertEquals("a b c", LearnedText.sanitize("a\tb\nc"))
    }

    @Test
    fun `edit distance reports exact bounds`() {
        assertEquals(1, LearnedText.editDistanceWithin("abc", "abd", 1))
        assertEquals(2, LearnedText.editDistanceWithin("abc", "xyz", 1))
    }
}
