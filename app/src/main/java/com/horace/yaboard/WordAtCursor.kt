package com.horace.yaboard

/**
 * English word extraction at the cursor, powering Gboard-style re-entry:
 * after a cursor move or a backspace into a committed word, the word the
 * cursor sits on returns to the composing state so the strip keeps
 * suggesting it. Pure logic, no Android types.
 */
object WordAtCursor {

    /**
     * The word ending at the cursor, or null when none applies: cursor right
     * after a separator, cursor mid-word ([after] starts with a word char, so
     * the user is editing inside a word and suggestions would guess wrong),
     * or nothing typed yet. Apostrophes and hyphens count as word content
     * ("don't", "e-mail").
     */
    fun at(before: String, after: String): String? {
        if (after.isNotEmpty() && isWordChar(after.first())) return null
        var start = before.length
        while (start > 0 && isWordChar(before[start - 1])) start--
        return if (start == before.length) null else before.substring(start)
    }

    private fun isWordChar(c: Char): Boolean =
        c.isLetterOrDigit() || c == '\'' || c == '-'
}
