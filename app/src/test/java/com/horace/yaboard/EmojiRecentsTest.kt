package com.horace.yaboard

import org.junit.Assert.assertEquals
import org.junit.Test

/** Frequency ranking the recents strip depends on: stable head, churning tail. */
class EmojiRecentsTest {

    @Test
    fun `reuse increments the count and ranks above lower counts`() {
        val uses = listOf(EmojiUse("a", 1), EmojiUse("b", 3))

        assertEquals(listOf(EmojiUse("b", 3), EmojiUse("a", 2)), recordEmojiUse(uses, "a"))
    }

    @Test
    fun `new emoji appends and ties keep insertion order`() {
        val uses = listOf(EmojiUse("a", 2), EmojiUse("b", 1))

        assertEquals(
            listOf(EmojiUse("a", 2), EmojiUse("b", 1), EmojiUse("c", 1)),
            recordEmojiUse(uses, "c"),
        )
    }

    @Test
    fun `cap keeps the new emoji and drops the least used tail`() {
        val uses = (1..16).map { EmojiUse("e$it", 2) } + EmojiUse("old", 1)

        val updated = recordEmojiUse(uses, "new")

        assertEquals(16, updated.size)
        assertEquals("new", updated.last().emoji)
        assertEquals(false, updated.any { it.emoji == "old" })
    }

    @Test
    fun `a full strip keeps frequent emojis when a new emoji enters`() {
        val uses = (1..16).map { EmojiUse("e$it", 2) }

        val updated = recordEmojiUse(uses, "new")

        assertEquals(16, updated.size)
        assertEquals("new", updated.last().emoji)
        assertEquals(true, updated.any { it.emoji == "e1" })
        assertEquals(false, updated.any { it.emoji == "e16" })
    }

    @Test
    fun `repeated use accumulates`() {
        var uses = emptyList<EmojiUse>()

        repeat(3) { uses = recordEmojiUse(uses, "x") }

        assertEquals(listOf(EmojiUse("x", 3)), uses)
    }
}
