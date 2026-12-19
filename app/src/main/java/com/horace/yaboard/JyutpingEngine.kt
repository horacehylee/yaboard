package com.horace.yaboard

import android.content.Context

/**
 * Toneless Jyutping prefix lookup over a pre-sorted TSV (key, word, weight).
 * The asset stays as raw UTF-8 bytes with an offset index, so memory cost is
 * the file size plus one int per record, not hundreds of Java strings.
 * Keys are syllables concatenated without tones, so the typed buffer matches
 * as a plain prefix. Fuzzy variants cover common Cantonese merges.
 */
class JyutpingEngine(context: Context) {

    private val bytes: ByteArray
    private val offsets: IntArray

    init {
        bytes = context.assets.open("cantonese.tsv").readBytes()
        var records = 0
        for (b in bytes) if (b == '\n'.code.toByte()) records++
        offsets = IntArray(records)
        var record = 0
        for (i in bytes.indices) {
            if (bytes[i] == '\n'.code.toByte() && i + 1 < bytes.size) offsets[record++] = i + 1
        }
    }

    fun candidates(input: String, picked: Map<String, Int>, limit: Int = 12): List<Candidate> {
        if (input.isEmpty()) return emptyList()
        val query = input.lowercase()
        val queries = linkedSetOf(query).apply {
            if (query.startsWith("n")) add("l" + query.substring(1))
            if (query.startsWith("l")) add("n" + query.substring(1))
            if (query.startsWith("ng")) add(query.substring(2)) else add("ng$query")
        }
        val hits = HashMap<String, Hit>()
        for (q in queries) {
            val qb = q.toByteArray(Charsets.UTF_8)
            var i = lowerBound(qb)
            while (i < offsets.size && keyStartsWith(offsets[i], qb)) {
                collectRecord(offsets[i], qb.size, picked, hits)
                i++
            }
        }
        val exacts = ArrayList<Candidate>()
        val partials = ArrayList<Candidate>()
        for ((word, hit) in hits) {
            (if (hit.exact) exacts else partials).add(Candidate(word, hit.score))
        }
        val order = compareByDescending<Candidate> { it.score }.thenBy { it.word.length }
        exacts.sortWith(order)
        partials.sortWith(order)
        return (exacts + partials).take(limit)
    }

    private class Hit(var score: Double, var exact: Boolean)

    private fun collectRecord(start: Int, queryLen: Int, picked: Map<String, Int>, hits: HashMap<String, Hit>) {
        var end = start
        while (bytes[end] != '\n'.code.toByte()) end++
        var tab1 = start
        while (bytes[tab1] != '\t'.code.toByte()) tab1++
        var tab2 = end - 1
        while (bytes[tab2] != '\t'.code.toByte()) tab2--
        val weight = parseWeight(tab2 + 1, end)
        val exact = tab1 - start == queryLen
        val word = String(bytes, tab1 + 1, tab2 - tab1 - 1, Charsets.UTF_8)
        val score = weight * (1.0 + 2.0 * (picked[word] ?: 0))
        val hit = hits[word]
        if (hit == null) {
            hits[word] = Hit(score, exact)
        } else {
            if (score > hit.score) hit.score = score
            if (exact) hit.exact = true
        }
    }

    private fun lowerBound(query: ByteArray): Int {
        var lo = 0
        var hi = offsets.size
        while (lo < hi) {
            val mid = (lo + hi) ushr 1
            if (compareKey(offsets[mid], query) < 0) lo = mid + 1 else hi = mid
        }
        return lo
    }

    private fun compareKey(recordStart: Int, query: ByteArray): Int {
        var end = recordStart
        while (bytes[end] != '\t'.code.toByte()) end++
        val keyLen = end - recordStart
        val n = minOf(keyLen, query.size)
        for (j in 0 until n) {
            val a = bytes[recordStart + j].toInt() and 0xFF
            val b = query[j].toInt() and 0xFF
            if (a != b) return a - b
        }
        return keyLen - query.size
    }

    private fun keyStartsWith(recordStart: Int, query: ByteArray): Boolean {
        var end = recordStart
        while (bytes[end] != '\t'.code.toByte()) end++
        if (end - recordStart < query.size) return false
        for (j in query.indices) {
            if (bytes[recordStart + j] != query[j]) return false
        }
        return true
    }

    private fun parseWeight(from: Int, to: Int): Int {
        var value = 0
        var negative = false
        for (i in from until to) {
            val b = bytes[i].toInt()
            if (b == '-'.code) {
                negative = true
            } else if (b in '0'.code..'9'.code) {
                value = value * 10 + (b - '0'.code)
            }
        }
        return if (negative) -value else value
    }
}
