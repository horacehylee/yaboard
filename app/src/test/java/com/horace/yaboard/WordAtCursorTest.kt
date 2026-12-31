package com.horace.yaboard

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** The word the cursor sits on, for Gboard-style re-entry of edited words. */
class WordAtCursorTest {

    @Test
    fun `word at the cursor end is extracted`() {
        assertEquals("wor", WordAtCursor.at("hello wor", ""))
    }

    @Test
    fun `cursor after a space yields no word`() {
        assertNull(WordAtCursor.at("hello ", ""))
        assertNull(WordAtCursor.at("", ""))
    }

    @Test
    fun `cursor after punctuation yields no word`() {
        assertNull(WordAtCursor.at("test,", ""))
        assertNull(WordAtCursor.at("hi.", ""))
    }

    @Test
    fun `apostrophes and hyphens stay part of the word`() {
        assertEquals("don't", WordAtCursor.at("i said don't", ""))
        assertEquals("e-mai", WordAtCursor.at("e-mai", ""))
    }

    @Test
    fun `digits stay part of the word`() {
        assertEquals("123", WordAtCursor.at("abc 123", ""))
    }

    @Test
    fun `cursor mid-word yields no word`() {
        assertNull(WordAtCursor.at("test", "ing"))
    }

    @Test
    fun `cursor at the word end with trailing space still yields the word`() {
        assertEquals("test", WordAtCursor.at("test", " "))
    }
}
