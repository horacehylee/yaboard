package com.horace.yaboard

import org.junit.Assert.assertEquals
import org.junit.Test

/** Dedupe and pin-preservation rules the IME capture path depends on. */
class ClipboardStoreTest {

    @Test
    fun `re-copying the newest clip skips the save`() {
        val existing = listOf(ClipItem("hello", 100L, false))

        assertEquals(null, mergedClips(existing, "hello", 200L))
    }

    @Test
    fun `re-copy keeps pin and moves the clip back to newest`() {
        val existing = listOf(
            ClipItem("second", 200L, false),
            ClipItem("first", 100L, true),
        )

        assertEquals(
            listOf(ClipItem("first", 300L, true), ClipItem("second", 200L, false)),
            mergedClips(existing, "first", 300L),
        )
    }
}
