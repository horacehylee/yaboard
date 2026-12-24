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
        // Suppression levels for user-demoted suggestions.
        const val SUPPRESS_MUTE = 1
        const val SUPPRESS_BAN = 2
        private const val MAX_BIGRAMS_PER_PREV = 50
        private const val MAX_PHRASES = 2000
        private const val MAX_WORDS = 5000
        private const val MAX_TYPED_PER_CODE = 50
        private const val MAX_PHRASE_LENGTH = 80
        private const val SAVE_DELAY_MS = 2000L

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
    private val typedFile = File(dir, "typed.tsv")
    private val suppressedFile = File(dir, "suppressed.tsv")

    private val words = HashMap<String, Int>()
    private val bigrams = HashMap<String, HashMap<String, Int>>()
    private val phrases = HashMap<String, Int>()
    private val typed = HashMap<String, HashMap<String, Int>>()
    private val suppressed = HashMap<String, Int>()
    private val lock = Any()
    private var savePending = false
    private var wordsDirty = false
    private var bigramsDirty = false
    private var phrasesDirty = false
    private var typedDirty = false
    private var suppressedDirty = false
    // Daemon so a pending debounced save never blocks JVM exit in tests.
    private val saver = Executors.newSingleThreadExecutor { r ->
        Thread(r, "yaboard-learned-saver").apply { isDaemon = true }
    }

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
            for (parts in lines(typedFile)) if (parts.size == 3) {
                parts[2].toIntOrNull()?.let { typed.getOrPut(parts[0]) { HashMap() }[parts[1]] = it }
            }
            for (parts in lines(phraseFile)) if (parts.size == 2) {
                parts[1].toIntOrNull()?.let { phrases[parts[0]] = it }
            }
            // Suppression entries carry no counts, so decay never touches them.
            for (parts in lines(suppressedFile)) if (parts.size == 2) {
                parts[1].toIntOrNull()?.let { suppressed[parts[0]] = it }
            }
            // Session decay: halve counts so stale picks fade instead of
            // ruling rankings forever; recent use re-earns them. Voice
            // phrases stay untouched (they are user corrections, not
            // frequency), and one-use typed combos drop entirely.
            decayCounts(words)
            for (nexts in bigrams.values) decayCounts(nexts)
            for (nexts in typed.values) {
                for (key in nexts.keys.toList()) {
                    val halved = (nexts[key] ?: 0) / 2
                    if (halved == 0) nexts.remove(key) else nexts[key] = halved
                }
            }
            wordsDirty = words.isNotEmpty()
            bigramsDirty = bigrams.isNotEmpty()
            typedDirty = typed.isNotEmpty()
        }
    }

    private fun <K> decayCounts(map: HashMap<K, Int>) {
        for (key in map.keys) map[key] = maxOf(1, (map[key] ?: 0) / 2)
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
            wordsDirty = true
        }
        // Persist per burst; without this a killed IME process loses counts.
        scheduleSave()
    }

    fun learnBigram(prev: String, next: String) {
        val p = LearnedText.sanitize(prev)
        val n = LearnedText.sanitize(next)
        if (p.isEmpty() || n.isEmpty()) return
        synchronized(lock) {
            bump(bigrams.getOrPut(p) { HashMap() }, n, MAX_BIGRAMS_PER_PREV)
            bigramsDirty = true
        }
        scheduleSave()
    }

    fun learnPhrase(phrase: String) {
        val clean = LearnedText.sanitize(phrase)
        if (clean.isEmpty() || clean.length > MAX_PHRASE_LENGTH) return
        synchronized(lock) {
            bump(phrases, clean, MAX_PHRASES)
            phrasesDirty = true
        }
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

    /** Live count for one word; candidate boosts call this instead of copying the store. */
    fun countOf(word: String): Int = synchronized(lock) { words[word.lowercase()] ?: 0 }

    /** Forgets a word and every learned pair that mentions it. */
    fun removeWord(word: String) {
        val clean = LearnedText.sanitize(word).lowercase()
        if (clean.isEmpty()) return
        synchronized(lock) {
            words.remove(clean)
            bigrams.remove(clean)
            for (inner in bigrams.values) inner.remove(clean)
            removeTypedEntries(clean)
            wordsDirty = true
            bigramsDirty = true
            typedDirty = true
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
            renameTypedEntries(source, target)
            wordsDirty = true
            bigramsDirty = true
            typedDirty = true
        }
        scheduleSave()
    }

    fun removePhrase(phrase: String) {
        val clean = LearnedText.sanitize(phrase)
        if (clean.isEmpty()) return
        synchronized(lock) {
            phrases.remove(clean)
            phrasesDirty = true
        }
        scheduleSave()
    }

    fun renamePhrase(from: String, to: String) {
        val source = LearnedText.sanitize(from)
        val target = LearnedText.sanitize(to)
        if (source.isEmpty() || target.isEmpty() || source == target) return
        synchronized(lock) {
            val count = phrases.remove(source) ?: return
            phrases[target] = (phrases[target] ?: 0) + count
            phrasesDirty = true
        }
        scheduleSave()
    }

    /** Restores an entry at a known count; used by the review screens' undo. */
    fun setWordCount(word: String, count: Int) {
        val clean = LearnedText.sanitize(word).lowercase()
        if (clean.isEmpty() || count <= 0) return
        synchronized(lock) {
            words[clean] = count
            wordsDirty = true
        }
        scheduleSave()
    }

    fun setPhraseCount(phrase: String, count: Int) {
        val clean = LearnedText.sanitize(phrase)
        if (clean.isEmpty() || count <= 0 || clean.length > MAX_PHRASE_LENGTH) return
        synchronized(lock) {
            phrases[clean] = count
            phrasesDirty = true
        }
        scheduleSave()
    }

    /** Suppression level: 0 normal, 1 muted (ranked last), 2 banned (hidden). */
    fun suppressionLevel(word: String): Int =
        synchronized(lock) { suppressed[word.lowercase()] ?: 0 }

    /** Demotes (banned = false) or hides (banned = true) a suggestion everywhere. */
    fun setSuppressed(word: String, banned: Boolean) {
        val clean = LearnedText.sanitize(word).lowercase()
        if (clean.isEmpty()) return
        synchronized(lock) {
            suppressed[clean] = if (banned) SUPPRESS_BAN else SUPPRESS_MUTE
            suppressedDirty = true
        }
        scheduleSave()
    }

    /** Restores a suggestion the user suppressed. */
    fun removeSuppressed(word: String) {
        val clean = LearnedText.sanitize(word).lowercase()
        if (clean.isEmpty()) return
        synchronized(lock) {
            suppressed.remove(clean)
            suppressedDirty = true
        }
        scheduleSave()
    }

    /** Every suppressed entry: banned first, then muted, alphabetical within a level. */
    fun allSuppressed(): List<Pair<String, Int>> = synchronized(lock) {
        suppressed.entries
            .sortedWith(compareByDescending<Map.Entry<String, Int>> { it.value }.thenBy { it.key })
            .map { it.key to it.value }
    }

    /** Forgets one learned code-to-phrase combo without touching the phrase elsewhere. */
    fun removeTypedPair(code: String, phrase: String) {
        val clean = LearnedText.sanitize(code).lowercase()
        if (clean.isEmpty()) return
        synchronized(lock) {
            typed[clean]?.remove(LearnedText.sanitize(phrase))
            typedDirty = true
        }
        scheduleSave()
    }

    /** Wipes every learned word, pair, phrase and typed combo. */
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
            typed.clear()
            suppressed.clear()
            wordsDirty = true
            bigramsDirty = true
            phrasesDirty = true
            typedDirty = true
            suppressedDirty = true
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

    /** Typed combos are word-keyed; removals and renames sweep them too. */
    private fun removeTypedEntries(word: String) {
        for (nexts in typed.values) nexts.remove(word)
        typed.entries.removeAll { it.value.isEmpty() }
    }

    private fun renameTypedEntries(from: String, to: String) {
        for (nexts in typed.values) {
            nexts.remove(from)?.let { moved ->
                nexts[to] = (nexts[to] ?: 0) + moved
            }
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
     * Remembers which phrase a full Cangjie code buffer produced, so the
     * composer boosts the user's usual combos on the same keystrokes.
     */
    fun learnTyped(code: String, phrase: String) {
        val c = LearnedText.sanitize(code).lowercase()
        val p = LearnedText.sanitize(phrase)
        if (c.isEmpty() || p.isEmpty()) return
        synchronized(lock) {
            bump(typed.getOrPut(c) { HashMap() }, p, MAX_TYPED_PER_CODE)
            typedDirty = true
        }
        scheduleSave()
    }

    /** Uses of a full code buffer that produced [phrase]. */
    fun typedCount(code: String, phrase: String): Int =
        synchronized(lock) { typed[code.lowercase()]?.get(phrase) ?: 0 }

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

    // One debounced write per burst: while a save is queued, mutations only
    // flip dirty flags, and the flush serializes whatever is current.
    private fun scheduleSave() {
        synchronized(lock) {
            if (savePending) return
            savePending = true
        }
        saver.execute {
            try {
                Thread.sleep(SAVE_DELAY_MS)
            } catch (_: InterruptedException) {
            }
            flush()
        }
    }

    /** Writes mutated stores to disk immediately. Called on service shutdown. */
    fun flush() {
        synchronized(lock) {
            savePending = false
            if (!wordsDirty && !bigramsDirty && !phrasesDirty && !typedDirty && !suppressedDirty) return
            val wordSnapshot = if (wordsDirty) serializeWords() else null
            val bigramSnapshot = if (bigramsDirty) serializeBigrams() else null
            val phraseSnapshot = if (phrasesDirty) serializePhrases() else null
            val typedSnapshot = if (typedDirty) serializeTyped() else null
            val suppressedSnapshot = if (suppressedDirty) serializeSuppressed() else null
            wordsDirty = false
            bigramsDirty = false
            phrasesDirty = false
            typedDirty = false
            suppressedDirty = false
            dir.mkdirs()
            wordSnapshot?.let { wordsFile.writeText(it) }
            bigramSnapshot?.let { bigramFile.writeText(it) }
            phraseSnapshot?.let { phraseFile.writeText(it) }
            typedSnapshot?.let { typedFile.writeText(it) }
            suppressedSnapshot?.let { suppressedFile.writeText(it) }
        }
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

    private fun serializeTyped(): String = buildString {
        for ((code, nexts) in typed) {
            for ((phrase, count) in nexts) append(code).append('\t').append(phrase).append('\t').append(count).append('\n')
        }
    }

    private fun serializeSuppressed(): String = buildString {
        for ((word, level) in suppressed) append(word).append('\t').append(level).append('\n')
    }

    private fun lines(file: File): List<List<String>> =
        if (file.exists()) file.readLines().map { it.split('\t') } else emptyList()
}

/**
 * Applies user suppression to a ranked candidate list: banned words drop,
 * muted words keep their order but rank behind everything else. The literal
 * what-you-typed candidate always passes through.
 */
fun List<Candidate>.applySuppression(levelOf: (String) -> Int): List<Candidate> {
    if (isEmpty()) return this
    val keep = ArrayList<Candidate>(size)
    val muted = ArrayList<Candidate>()
    for (c in this) {
        if (c.literal) {
            keep.add(c)
            continue
        }
        when (levelOf(c.word.lowercase())) {
            Learned.SUPPRESS_BAN -> Unit
            Learned.SUPPRESS_MUTE -> muted.add(c)
            else -> keep.add(c)
        }
    }
    return keep + muted
}
