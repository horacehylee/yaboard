package com.horace.yaboard

data class EmojiUse(val emoji: String, val count: Int)

/**
 * Frequency-ordered emoji recents: count up, then stable sort by count desc.
 * Insertion order breaks ties, so frequently used emojis keep the position
 * you learned and the cap only ever drops the least used tail. Pure and
 * unit-testable, like mergedClips; JSON lives in EmojiOverlay.
 */
internal fun recordEmojiUse(uses: List<EmojiUse>, emoji: String): List<EmojiUse> {
    val updated = if (uses.any { it.emoji == emoji }) {
        uses.map { if (it.emoji == emoji) it.copy(count = it.count + 1) else it }
    } else {
        uses + EmojiUse(emoji, 1)
    }
    val ranked = updated.sortedByDescending { it.count }.take(16)
    // A fresh emoji must still enter a full strip: the tail entry yields to it.
    return if (ranked.any { it.emoji == emoji }) ranked
    else ranked.dropLast(1) + updated.last { it.emoji == emoji }
}
