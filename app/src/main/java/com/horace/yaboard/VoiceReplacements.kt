package com.horace.yaboard

import android.content.Context
import java.io.File

/**
 * User-editable word swaps for finalized dictation text, stored as
 * `from\tto` lines. Ships with Horace's Cantonese spellings (喺→係,
 * 啲→d). One left-to-right scan with longest-match-first, so rules
 * never chain and the output is what gets committed and learned.
 */
internal class VoiceReplacements internal constructor(private val file: File) {

    private val lock = Any()
    private val map = LinkedHashMap<String, String>()

    init {
        if (file.exists()) {
            file.readLines().forEach { line ->
                val parts = line.split('\t', limit = 2)
                if (parts.size == 2 && parts[0].isNotEmpty() && parts[1].isNotEmpty()) {
                    map[parts[0]] = parts[1]
                }
            }
        } else {
            map.putAll(defaults)
            flush()
        }
    }

    fun all(): List<Pair<String, String>> =
        synchronized(lock) { map.entries.map { it.key to it.value } }

    fun set(from: String, to: String) {
        val key = LearnedText.sanitize(from)
        val value = LearnedText.sanitize(to)
        if (key.isEmpty() || value.isEmpty()) return
        synchronized(lock) { map[key] = value }
        flush()
    }

    fun remove(from: String) {
        val key = LearnedText.sanitize(from)
        if (key.isEmpty()) return
        synchronized(lock) { map.remove(key) }
        flush()
    }

    fun apply(text: String): String {
        val entries = synchronized(lock) { map.entries.sortedByDescending { it.key.length } }
        if (entries.isEmpty() || text.isEmpty()) return text
        val output = StringBuilder(text.length)
        var index = 0
        while (index < text.length) {
            val hit = entries.firstOrNull { text.regionMatches(index, it.key, 0, it.key.length) }
            if (hit == null) {
                output.append(text[index])
                index++
            } else {
                output.append(hit.value)
                index += hit.key.length
            }
        }
        return output.toString()
    }

    private fun flush() {
        file.parentFile?.mkdirs()
        file.writeText(buildString {
            for ((from, to) in synchronized(lock) { map }) append(from).append('\t').append(to).append('\n')
        })
    }

    companion object {
        private val defaults = listOf("喺" to "係", "啲" to "d")

        @Volatile
        private var shared: VoiceReplacements? = null

        /** One store per process, so settings edits reach a running keyboard. */
        fun shared(context: Context): VoiceReplacements = shared ?: synchronized(this) {
            shared ?: VoiceReplacements(
                File(File(context.applicationContext.filesDir, "learned"), "replacements.tsv"),
            ).also { shared = it }
        }
    }
}
