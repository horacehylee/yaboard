package com.horace.yaboard

import android.content.Context
import android.content.SharedPreferences
import java.io.File
import java.util.concurrent.Executors

/**
 * Pure text helpers behind self-learning: edit distance, phrase matching and
 * per-token correction against learned counts. No Android types, so this
 * stays unit-testable.
 */
object LearnedText {
    const val PHRASE_MIN_COUNT = 3
    const val WORD_MIN_COUNT = 3
    private val punctuation = charArrayOf('.', ',', '?', '!', ';', ':')

    /** Storage keys and TSV columns never contain whitespace controls. */
    fun sanitize(text: String): String = text.replace(Regex("[\\t\\n\\r]"), " ").trim()

    fun editDistanceWithin(a: String, b: String, max: Int): Int {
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

    /**
     * Best learned phrase close enough to replace the whole utterance. The
     * allowance grows with length so short phrases stay strict and long ones
     * tolerate a few recognition errors. Requires PHRASE_MIN_COUNT uses.
     */
    fun matchPhrase(text: String, phrases: Map<String, Int>): String? {
        val allowance = 1 + text.length / 8
        var best: String? = null
        var bestCount = 0
        for ((phrase, count) in phrases) {
            if (count < PHRASE_MIN_COUNT) continue
            if (editDistanceWithin(text, phrase, allowance) > allowance) continue
            if (count > bestCount) {
                best = phrase
                bestCount = count
            }
        }
        return best
    }

    /**
     * Fixes single mistyped tokens against the learned dictionary. A token is
     * only rewritten when it was never learned itself and a learned word with
     * at least WORD_MIN_COUNT uses sits within 1-2 edits. Capitalization and
     * trailing punctuation survive.
     */
    fun correctTokens(text: String, words: Map<String, Int>): String =
        text.split(Regex("\\s+")).joinToString(" ") { token ->
            if (token.isEmpty()) token else correctToken(token, words)
        }

    private fun correctToken(token: String, words: Map<String, Int>): String {
        val core = token.trimEnd(*punctuation)
        if (core.isEmpty()) return token
        val lower = core.lowercase()
        if (words[lower] != null) return token
        val max = if (core.length <= 4) 1 else 2
        var best: String? = null
        var bestCount = WORD_MIN_COUNT - 1
        for ((word, count) in words) {
            if (count < WORD_MIN_COUNT) continue
            if (editDistanceWithin(lower, word, max) > max) continue
            if (count > bestCount) {
                best = word
                bestCount = count
            }
        }
        val fixed = best ?: return token
        val cased = if (core[0].isUpperCase()) fixed.replaceFirstChar { it.uppercase() } else fixed
        return cased + token.substring(core.length)
    }
}

/**
 * Local learning store. Word counts reuse the existing "pick:" prefs entries
 * (they already drive PrefixEngine boosts); bigrams and voice phrases live in
 * small TSV files under filesDir/learned. Everything stays app-private.
 */
class Learned internal constructor(private val dir: File, private val prefs: SharedPreferences) {

    constructor(context: Context, prefs: SharedPreferences) : this(File(context.filesDir, "learned"), prefs)

    companion object {
        // Dictionary weights sit near 100k; a word used once ranks below the
        // bulk of the dictionary, a word used three times competes with it.
        const val WORD_SCORE = 20_000.0
        const val BIGRAM_SCORE = 10.0
        private const val MAX_BIGRAMS_PER_PREV = 50
        private const val MAX_PHRASES = 2000
        private const val MAX_WORDS = 5000
        private const val MAX_PHRASE_LENGTH = 80

        @Volatile
        private var shared: Learned? = null

        /**
         * One store per process. The IME and settings screens share it, so a
         * removal in settings reaches a running keyboard immediately.
         */
        fun shared(context: Context): Learned = shared ?: synchronized(this) {
            shared ?: Learned(
                context.applicationContext,
                context.applicationContext.getSharedPreferences("yaboard", Context.MODE_PRIVATE),
            ).also { shared = it }
        }
    }

    private val bigramFile = File(dir, "bigrams.tsv")
    private val phraseFile = File(dir, "phrases.tsv")
    private val wordsFile = File(dir, "words.tsv")

    private val words = HashMap<String, Int>()
    private val bigrams = HashMap<String, HashMap<String, Int>>()
    private val phrases = HashMap<String, Int>()
    private val lock = Any()
    private val saver = Executors.newSingleThreadExecutor()
    private var savePending = false

    init {
        for ((key, value) in prefs.all) {
            if (key.startsWith("pick:") && value is Int) words[key.removePrefix("pick:")] = value
        }
        synchronized(lock) {
            // words.tsv is authoritative once written; pick: prefs seed the
            // counts this build inherited from earlier versions.
            for (parts in lines(wordsFile)) if (parts.size == 2) {
                parts[1].toIntOrNull()?.let { words[parts[0]] = it }
            }
            for (parts in lines(bigramFile)) if (parts.size == 3) {
                parts[2].toIntOrNull()?.let { bigrams.getOrPut(parts[0]) { HashMap() }[parts[1]] = it }
            }
            for (parts in lines(phraseFile)) if (parts.size == 2) {
                parts[1].toIntOrNull()?.let { phrases[parts[0]] = it }
            }
        }
    }

    /** One more use of a committed word. Counts persist in words.tsv for boosts. */
    fun learnWord(word: String) {
        val clean = LearnedText.sanitize(word).lowercase()
        if (clean.isEmpty()) return
        synchronized(lock) {
            bump(words, clean, MAX_WORDS)?.let { evicted ->
                // Legacy pref entries are no longer written; drop evicted ones
                // so a restart cannot resurrect them.
                prefs.edit().remove("pick:$evicted").apply()
            }
        }
    }

    fun learnBigram(prev: String, next: String) {
        val p = LearnedText.sanitize(prev)
        val n = LearnedText.sanitize(next)
        if (p.isEmpty() || n.isEmpty()) return
        synchronized(lock) {
            bump(bigrams.getOrPut(p) { HashMap() }, n, MAX_BIGRAMS_PER_PREV)
        }
        scheduleSave()
    }

    fun learnPhrase(phrase: String) {
        val clean = LearnedText.sanitize(phrase)
        if (clean.isEmpty() || clean.length > MAX_PHRASE_LENGTH) return
        synchronized(lock) { bump(phrases, clean, MAX_PHRASES) }
        scheduleSave()
    }

    /** Learned words matching a typed prefix, most used first. */
    fun wordsStarting(prefix: String, limit: Int = 12): List<Pair<String, Int>> =
        synchronized(lock) {
            words.entries
                .filter { it.key.startsWith(prefix, ignoreCase = true) }
                .sortedByDescending { it.value }
                .take(limit)
                .map { it.key to it.value }
        }

    /** Whether any learned count exists for the word. */
    fun hasWord(word: String): Boolean =
        synchronized(lock) { words.containsKey(word.lowercase()) }

    /** Everything learned, most used first, for the settings review screens. */
    fun allWords(): List<Pair<String, Int>> = synchronized(lock) {
        words.entries
            .sortedWith(compareByDescending<Map.Entry<String, Int>> { it.value }.thenBy { it.key })
            .map { it.key to it.value }
    }

    fun allPhrases(): List<Pair<String, Int>> = synchronized(lock) {
        phrases.entries
            .sortedWith(compareByDescending<Map.Entry<String, Int>> { it.value }.thenBy { it.key })
            .map { it.key to it.value }
    }

    /** Snapshot of word counts driving PrefixEngine boosts. */
    fun picks(): Map<String, Int> = synchronized(lock) { HashMap(words) }

    /** Forgets a word and every learned pair that mentions it. */
    fun removeWord(word: String) {
        val clean = LearnedText.sanitize(word).lowercase()
        if (clean.isEmpty()) return
        synchronized(lock) {
            words.remove(clean)
            bigrams.remove(clean)
            for (inner in bigrams.values) inner.remove(clean)
        }
        prefs.edit().remove("pick:$clean").apply()
        scheduleSave()
    }

    /** Renames a word, merging its count into the target and moving pairs along. */
    fun renameWord(from: String, to: String) {
        val source = LearnedText.sanitize(from).lowercase()
        val target = LearnedText.sanitize(to).lowercase()
        if (source.isEmpty() || target.isEmpty() || source == target) return
        synchronized(lock) {
            val count = words.remove(source) ?: return
            val total = count + (words[target] ?: 0)
            words[target] = total
            renameBigramEntries(source, target)
        }
        scheduleSave()
    }

    fun removePhrase(phrase: String) {
        val clean = LearnedText.sanitize(phrase)
        if (clean.isEmpty()) return
        synchronized(lock) { phrases.remove(clean) }
        scheduleSave()
    }

    fun renamePhrase(from: String, to: String) {
        val source = LearnedText.sanitize(from)
        val target = LearnedText.sanitize(to)
        if (source.isEmpty() || target.isEmpty() || source == target) return
        synchronized(lock) {
            val count = phrases.remove(source) ?: return
            phrases[target] = (phrases[target] ?: 0) + count
        }
        scheduleSave()
    }

    /** Restores an entry at a known count; used by the review screens' undo. */
    fun setWordCount(word: String, count: Int) {
        val clean = LearnedText.sanitize(word).lowercase()
        if (clean.isEmpty() || count <= 0) return
        synchronized(lock) { words[clean] = count }
        scheduleSave()
    }

    fun setPhraseCount(phrase: String, count: Int) {
        val clean = LearnedText.sanitize(phrase)
        if (clean.isEmpty() || count <= 0 || clean.length > MAX_PHRASE_LENGTH) return
        synchronized(lock) { phrases[clean] = count }
        scheduleSave()
    }

    /** Wipes every learned word, pair and phrase. */
    fun clearAll() {
        val editor = prefs.edit()
        for (key in prefs.all.keys) {
            if (key.startsWith("pick:")) editor.remove(key)
        }
        editor.apply()
        synchronized(lock) {
            words.clear()
            bigrams.clear()
            phrases.clear()
        }
        flush()
    }

    private fun renameBigramEntries(from: String, to: String) {
        bigrams.remove(from)?.let { moved ->
            val target = bigrams.getOrPut(to) { HashMap() }
            for ((next, count) in moved) target[next] = (target[next] ?: 0) + count
        }
        for (inner in bigrams.values) {
            val count = inner.remove(from)
            if (count != null) inner[to] = (inner[to] ?: 0) + count
        }
    }

    /** Learned next words after a committed word, most used first. */
    fun nextWords(prev: String, limit: Int = 8): List<Pair<String, Int>> =
        synchronized(lock) {
            bigrams[prev]?.entries
                ?.sortedByDescending { it.value }
                ?.take(limit)
                ?.map { it.key to it.value }
                ?: emptyList()
        }

    /**
     * Corrects a finalized utterance: whole-phrase match first (both
     * languages), then per-token fixes for English where word boundaries exist.
     */
    fun correctVoice(text: String, chinese: Boolean): String {
        val clean = LearnedText.sanitize(text)
        if (clean.isEmpty()) return clean
        val phrase = LearnedText.matchPhrase(clean, synchronized(lock) { phrases.toMap() })
        if (phrase != null && phrase != clean) return phrase
        return if (chinese) clean else LearnedText.correctTokens(clean, synchronized(lock) { words.toMap() })
    }

    /** Learns from accepted voice output. Chinese keeps phrases only (no word boundaries). */
    fun learnVoice(text: String, chinese: Boolean) {
        learnPhrase(text)
        if (chinese) return
        val tokens = LearnedText.sanitize(text).split(Regex("\\s+")).filter { it.isNotEmpty() }
        for (token in tokens) learnWord(token)
        for (i in 0 until tokens.size - 1) learnBigram(tokens[i].lowercase(), tokens[i + 1].lowercase())
    }

    /** Inserts or increments; at capacity a fresh low-count entry evicts the
     * weakest and returns its key so callers can drop persisted copies. */
    private fun <K> bump(map: HashMap<K, Int>, key: K, cap: Int): K? {
        val existing = map[key]
        if (existing == null && map.size >= cap) {
            val min = map.minByOrNull { it.value }
            if (min == null || min.value > 1) return null
            map.remove(min.key)
            map[key] = 1
            return min.key
        }
        map[key] = (existing ?: 0) + 1
        return null
    }

    // One write per burst: while a flush is queued or running, mutations only
    // flip the flag; the finished flush is followed by at most one more.
    private fun scheduleSave() {
        synchronized(lock) {
            if (savePending) return
            savePending = true
        }
        saver.execute { flush() }
    }

    /** Writes words, bigrams and phrases to disk immediately. Called on service shutdown. */
    fun flush() {
        synchronized(lock) { savePending = false }
        val wordSnapshot = synchronized(lock) { serializeWords() }
        val bigramSnapshot = synchronized(lock) { serializeBigrams() }
        val phraseSnapshot = synchronized(lock) { serializePhrases() }
        dir.mkdirs()
        wordsFile.writeText(wordSnapshot)
        bigramFile.writeText(bigramSnapshot)
        phraseFile.writeText(phraseSnapshot)
    }

    private fun serializeWords(): String = buildString {
        for ((word, count) in words) append(word).append('\t').append(count).append('\n')
    }

    private fun serializeBigrams(): String = buildString {
        for ((prev, nexts) in bigrams) {
            for ((next, count) in nexts) append(prev).append('\t').append(next).append('\t').append(count).append('\n')
        }
    }

    private fun serializePhrases(): String = buildString {
        for ((phrase, count) in phrases) append(phrase).append('\t').append(count).append('\n')
    }

    private fun lines(file: File): List<List<String>> =
        if (file.exists()) file.readLines().map { it.split('\t') } else emptyList()
}
