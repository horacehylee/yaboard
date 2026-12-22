package com.horace.yaboard

import android.content.Context

/**
 * Prefix lookup over a pre-sorted TSV (key, word, weight) kept as raw UTF-8
 * bytes with an offset index, so memory cost is the file size plus one int
 * per record. Exact matches outrank prefixes; ties prefer shorter words.
 */
class PrefixEngine(
    context: Context,
    assetName: String,
    private val fuzzy: Boolean = false,
    private val maxKeyLength: Int = 0, // 0 = no limit
    private val typoTolerance: Boolean = false,
) {

    private val bytes: ByteArray
    private val offsets: IntArray

    init {
        bytes = context.assets.open(assetName).readBytes()
        val starts = ArrayList<Int>()
        var i = 0
        while (i < bytes.size) {
            if (i == 0 || bytes[i - 1] == '\n'.code.toByte()) {
                if (maxKeyLength == 0 || keyLengthAt(i) <= maxKeyLength) starts.add(i)
            }
            i++
        }
        offsets = starts.toIntArray()
    }

    fun candidates(
        input: String,
        picked: (String) -> Int,
        limit: Int = 12,
        typoScan: Boolean = true,
    ): List<Candidate> {
        if (input.isEmpty()) return emptyList()
        val query = input.lowercase()
        val queries = linkedSetOf(query).apply {
            if (fuzzy) {
                if (query.startsWith("n")) add("l" + query.substring(1))
                if (query.startsWith("l")) add("n" + query.substring(1))
                if (query.startsWith("ng")) add(query.substring(2)) else add("ng$query")
            }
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
        // Typo tolerance walks every record in the dictionary, so it only
        // runs when the prefix lookup came up thin; thick hit lists already
        // have better-ranked candidates and the scan would just burn the
        // keystroke's frame budget.
        if (typoTolerance && typoScan && query.length >= 3 && hits.size < 5) collectTypos(query, picked, hits)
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

    /** True when a record key equals the query exactly (autocorrect guard). */
    fun hasExact(key: String): Boolean {
        val kb = key.lowercase().toByteArray(Charsets.UTF_8)
        val i = lowerBound(kb)
        return i < offsets.size && compareKey(offsets[i], kb) == 0
    }

    private class Hit(var score: Double, var exact: Boolean)

    private fun collectRecord(start: Int, queryLen: Int, picked: (String) -> Int, hits: HashMap<String, Hit>) {
        var end = start
        while (bytes[end] != '\n'.code.toByte()) end++
        var tab1 = start
        while (bytes[tab1] != '\t'.code.toByte()) tab1++
        var tab2 = end - 1
        while (bytes[tab2] != '\t'.code.toByte()) tab2--
        val weight = parseWeight(tab2 + 1, end)
        val exact = tab1 - start == queryLen
        val word = String(bytes, tab1 + 1, tab2 - tab1 - 1, Charsets.UTF_8)
        val score = weight * (1.0 + 2.0 * picked(word))
        val hit = hits[word]
        if (hit == null) {
            hits[word] = Hit(score, exact)
        } else {
            if (score > hit.score) hit.score = score
            if (exact) hit.exact = true
        }
    }

    // Bounded edit-distance corrections so typos like "helo" surface "hello".
    private fun collectTypos(query: String, picked: (String) -> Int, hits: HashMap<String, Hit>) {
        val max = if (query.length <= 4) 1 else 2
        for (off in offsets) {
            var end = off
            while (bytes[end] != '\t'.code.toByte()) end++
            // Byte length prefilter: dictionary keys are ASCII, so no String
            // allocation until edit distance actually runs.
            if (Math.abs(end - off - query.length) > max) continue
            val key = String(bytes, off, end - off, Charsets.UTF_8)
            val d = editDistanceWithin(query, key, max)
            if (d !in 1..max) continue
            var lineEnd = off
            while (bytes[lineEnd] != '\n'.code.toByte()) lineEnd++
            var tab1 = off
            while (bytes[tab1] != '\t'.code.toByte()) tab1++
            var wt2 = lineEnd - 1
            while (bytes[wt2] != '\t'.code.toByte()) wt2--
            val w = parseWeight(wt2 + 1, lineEnd)
            val word = String(bytes, tab1 + 1, wt2 - tab1 - 1, Charsets.UTF_8)
            val score = w / (1.0 + 3.0 * d) * (1.0 + 2.0 * picked(word))
            val hit = hits[word]
            if (hit == null) hits[word] = Hit(score, false) else if (score > hit.score) hit.score = score
        }
    }

    private fun editDistanceWithin(a: String, b: String, max: Int): Int {
        if (Math.abs(a.length - b.length) > max) return max + 1
        val dp = IntArray(b.length + 1) { it }
        for (i in 1..a.length) {
            var prev = dp[0]
            dp[0] = i
            var rowMin = dp[0]
            for (j in 1..b.length) {
                val old = dp[j]
                val cur = minOf(old + 1, dp[j - 1] + 1, prev + if (a[i - 1] == b[j - 1]) 0 else 1)
                dp[j] = cur
                prev = old
                if (cur < rowMin) rowMin = cur
            }
            if (rowMin > max) return max + 1
        }
        return dp[b.length]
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

    private fun keyLengthAt(recordStart: Int): Int {
        var end = recordStart
        while (bytes[end] != '\t'.code.toByte() && end < bytes.size) end++
        return end - recordStart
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
