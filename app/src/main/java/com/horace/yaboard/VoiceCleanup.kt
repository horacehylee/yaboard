package com.horace.yaboard

import android.content.SharedPreferences

/** Offline dictation cleanup level. Aggressive removes more hesitation words. */
enum class VoiceCleanupMode(val stored: String, val label: String) {
    OFF("off", "Off"),
    CONSERVATIVE("conservative", "Hesitation words"),
    AGGRESSIVE("aggressive", "Common fillers"),
}

/**
 * Cleans final ASR text without a network or second model. Partials stay raw
 * so the strip keeps the immediate transcription.
 */
object VoiceCleanup {
    private val englishConservative = setOf("um", "uh", "uhm", "erm", "hmm")
    private val englishAggressive = setOf("like", "basically")
    private val englishAggressivePhrases = setOf("you know", "i mean")
    private val punctuation = charArrayOf('.', ',', '?', '!', ';', ':')

    fun mode(prefs: SharedPreferences): VoiceCleanupMode =
        prefs.getString("voice_cleanup", VoiceCleanupMode.CONSERVATIVE.stored)
            ?.let { saved -> VoiceCleanupMode.entries.firstOrNull { it.stored == saved } }
            ?: VoiceCleanupMode.CONSERVATIVE

    fun clean(text: String, mode: VoiceCleanupMode, chinese: Boolean): String {
        if (mode == VoiceCleanupMode.OFF || text.isBlank()) return text.trim()
        val input = if (mode == VoiceCleanupMode.AGGRESSIVE && !chinese) {
            englishAggressivePhrases.fold(text) { current, phrase ->
                current.replace(Regex("\\b${Regex.escape(phrase)}\\b", RegexOption.IGNORE_CASE), "")
            }
        } else {
            text
        }
        return if (chinese) cleanChinese(text, mode) else cleanEnglish(input, mode)
    }

    private fun cleanEnglish(text: String, mode: VoiceCleanupMode): String {
        val allowed = if (mode == VoiceCleanupMode.AGGRESSIVE) {
            englishConservative + englishAggressive
        } else {
            englishConservative
        }
        val kept = ArrayList<String>()
        for (token in text.split(Regex("\\s+"))) {
            val word = token.trimEnd(*punctuation)
            if (word.isEmpty()) continue
            if (word.lowercase() in allowed) continue
            if (kept.isNotEmpty() && kept.last().trimEnd(*punctuation).equals(word, true)) continue
            kept.add(token)
        }
        return kept.joinToString(" ").trim()
    }

    private fun cleanChinese(text: String, mode: VoiceCleanupMode): String {
        var result = text.replace(Regex("[呃嗯]+"), "")
        if (mode == VoiceCleanupMode.AGGRESSIVE) {
            result = result.replace("嗰個", "").replace("即係", "")
        }
        // Chinese has no word spaces. Remove only accidental standalone repeats;
        // common reduplicated words such as 謝謝 stay intact.
        result = result.replace(Regex("我{2,}"), "我")
        return result.trim()
    }
}
