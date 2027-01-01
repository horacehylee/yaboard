package com.horace.yaboard

/**
 * Empty-buffer backspace decision for English: the only case that changes
 * behavior is undoing the last space snap. Pure logic, no Android types.
 */
object EnglishBackspace {

    /**
     * The typed word to restore when the last snap sits before the cursor
     * ("corrected " pattern), else null: a plain single-char delete.
     */
    fun revertTarget(before: String, lastCorrection: Pair<String, String>?): String? {
        val (typed, corrected) = lastCorrection ?: return null
        return typed.takeIf { before == "$corrected " }
    }
}
