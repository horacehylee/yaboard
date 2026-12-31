package com.horace.yaboard

import kotlin.math.ln

/**
 * Composes Chinese candidates from a Cangjie code buffer, Gboard style: a
 * beam search segments the buffer into per-character codes (max 5 letters)
 * and scores char chains, while exact phrase-table keys for the whole buffer
 * carry multi-character words. When an accumulated code matches a phrase
 * key, the chain fuses into that word so radical soups never rival phrases,
 * and full-code commits the user made before boost their usual combos
 * (see Learned.learnTyped).
 *
 * Ranking rules that keep the strip intuitive: a buffer that exactly matches
 * a char or phrase key pins that candidate (full-code intent beats soup),
 * one-letter segments only match the radicals themselves, and chain joints
 * score with a char-bigram model so real sequences outrank junk.
 */
class CangjieComposer(
    private val chars: PrefixEngine,
    private val phrases: List<PrefixEngine>,
    private val bigrams: PrefixEngine,
    private val picked: (String) -> Int,
    private val typed: (code: String, phrase: String) -> Int,
    // Learned.SUPPRESS_MUTE demotes to the list tail, SUPPRESS_BAN drops.
    private val suppression: (String) -> Int = { 0 },
) {

    fun candidates(code: String, limit: Int = 12, chainTyping: Boolean = true): List<Candidate> {
        if (code.isEmpty()) return emptyList()
        val q = code.lowercase()
        val merged = HashMap<String, Candidate>()
        for (c in phraseWords(q, limit)) {
            putMax(merged, Candidate(c.word, lnNode(c.score) + EXACT_PIN + typedBoost(q, c.word), q.length, fromExact = true))
        }
        // The whole buffer is a char key: pin it (oin pins 今 above chains
        // like 人永 that reinterpret the code as radicals + prefix chars).
        for (c in chars.exactWords(q, picked, limit)) {
            putMax(merged, Candidate(c.word, lnNode(c.score) + EXACT_PIN + typedBoost(q, c.word), q.length, fromExact = true))
        }
        for (b in beams(q, chainTyping)) {
            putMax(merged, Candidate(b.text, b.score + typedBoost(b.code, b.text), b.consumed, fromExact = b.keyExact))
        }
        return merged.values
            .sortedWith(compareByDescending<Candidate> { it.score }.thenBy { it.word.length })
            .applySuppression(suppression)
            .take(limit)
    }

    private class Beam(
        val code: String,
        val text: String,
        val score: Double,
        val consumed: Int,
        val exact: Boolean,
        val keyExact: Boolean,
        val segments: Int,
    )

    private fun beams(q: String, chainTyping: Boolean): List<Beam> {
        val at = HashMap<Int, MutableList<Beam>>()
        at[0] = mutableListOf(Beam("", "", 0.0, 0, exact = true, keyExact = true, segments = 0))
        for (pos in 0 until q.length) {
            val starts = at[pos] ?: continue
            starts.sortByDescending { it.score }
            for (beam in starts.take(BEAM_WIDTH)) {
                // Chain typing off: a code run holds exactly one character,
                // so beams never extend past the first segment. Exact phrase
                // keys still fuse when the accumulated code matches one.
                if (!chainTyping && beam.segments > 0) continue
                for (len in 1..minOf(MAX_CODE, q.length - pos)) {
                    val seg = q.substring(pos, pos + len)
                    // Single-letter codes are the 24 radicals themselves
                    // (日, 十, 一...). They commit fine as one char but never
                    // chain into others, or every code string would also parse
                    // as its own radical soup.
                    if (len == 1 && beam.segments > 0) continue
                    var fuzzy = false
                    var options = chars.candidates(seg, picked, limit = SEGMENT_CANDIDATES, typoScan = false)
                    // A one-letter segment is the radical itself; prefix hits
                    // of one letter are five-letter codes (緊) masquerading
                    // as 尸 and poisoning every chain after it.
                    if (len == 1) options = options.filter { it.fromExact }
                    if (options.isEmpty() && seg.length >= FUZZY_MIN) {
                        // A segment matching nothing is usually a mistyped
                        // radical; one bounded edit recovers the char.
                        options = chars.candidates(seg, picked, limit = 3, typoScan = true)
                        fuzzy = options.isNotEmpty()
                    }
                    for (c in options) {
                        val code = beam.code + seg
                        val at2 = at.getOrPut(pos + len) { mutableListOf() }
                        // The segment penalty applies when the beam is built,
                        // so beam-width pruning compares penalized scores;
                        // pruning raw sums first would drop single-char parses
                        // whenever chains of common chars accumulate more log
                        // weight (人+愻 beating 你).
                        val chainPenalty = if (beam.segments > 0) CHAIN_PENALTY else 0.0
                        at2.add(
                            Beam(
                                code,
                                beam.text + c.word,
                                beam.score + lnNode(c.score) - chainPenalty + bigramTerm(beam.text, c.word),
                                pos + len,
                                exact = beam.exact && !fuzzy,
                                keyExact = beam.keyExact && !fuzzy && c.fromExact,
                                segments = beam.segments + 1,
                            ),
                        )
                        // When the accumulated code exactly matches a phrase
                        // key, the chars so far fuse into that word instead of
                        // staying a radical chain (日十 fuses to 早). Without
                        // fusion, soup chains of radical chars would rival
                        // phrases.
                        val fused = phraseWords(code, 1).firstOrNull()
                        if (fused != null) {
                            at2.add(
                                Beam(
                                    code,
                                    fused.word,
                                    lnNode(fused.score),
                                    pos + len,
                                    exact = beam.exact && !fuzzy,
                                    keyExact = true,
                                    segments = 1,
                                ),
                            )
                        }
                    }
                }
            }
        }
        val full = at[q.length]
        if (!full.isNullOrEmpty()) {
            full.sortByDescending { it.score }
            return full.take(BEAM_WIDTH)
        }
        // Nothing consumes the whole buffer: offer the best longest partial
        // composition and let the IME keep the tail codes composing. Exact
        // segments win over fuzzy guesses so garbage tails never get
        // committed as guessed characters.
        return at.values.flatten()
            .let { all -> all.filter { it.exact }.ifEmpty { all } }
            .groupBy { it.consumed }
            .maxByOrNull { it.key }
            ?.value?.sortedByDescending { it.score }?.take(BEAM_WIDTH)
            .orEmpty()
    }

    private fun typedBoost(code: String, word: String): Double =
        Learned.WORD_SCORE * typed(code, word) / 3.0

    // Character-bigram language model over chain joints: real sequences
    // (聖誕) outscore soup (聖部), unknown pairs pay a small penalty.
    private fun bigramTerm(prevText: String, next: String): Double {
        if (prevText.isEmpty() || next.length != 1) return 0.0
        val weight = bigrams.weightOfPair(prevText.takeLast(1), next) ?: return -BIGRAM_MISS
        return lnNode(weight) * BIGRAM_GAIN
    }

    /**
     * Next-word chips from the phrase tables: phrases whose code starts with
     * the committed word's code, each hit's remainder as a chip (聖 with
     * code srhg surfaces 誕 from 聖誕, 賢 from 聖賢...).
     */
    fun continuationChips(lastWord: String, lastCode: String): List<String> {
        if (lastWord.isEmpty() || lastCode.isEmpty()) return emptyList()
        val out = ArrayList<String>()
        val hits = phrases.flatMap { it.candidates(lastCode.lowercase(), picked, limit = 12) }
            .sortedByDescending { it.score }
        for (c in hits) {
            if (!c.word.startsWith(lastWord) || c.word.length <= lastWord.length) continue
            val rest = c.word.substring(lastWord.length)
            if (out.none { it == rest }) out.add(rest)
            if (out.size >= CHIP_LIMIT) return out
        }
        return out
    }

    /** Exact phrase-key hits across every phrase table, best first. */
    private fun phraseWords(q: String, limit: Int): List<Candidate> =
        phrases.flatMap { it.exactWords(q, picked, limit) }
            .sortedWith(compareByDescending<Candidate> { it.score }.thenBy { it.word.length })
            .take(limit)

    /** Dictionary weights are frequencies; log sums compare segmentations. */
    private fun lnNode(score: Double): Double = ln(score.coerceAtLeast(1.0))

    private fun putMax(merged: HashMap<String, Candidate>, c: Candidate) {
        val existing = merged[c.word]
        if (existing == null || c.score > existing.score) {
            merged[c.word] = c.copy(fromExact = c.fromExact || existing?.fromExact == true)
        }
    }

    companion object {
        private const val BEAM_WIDTH = 8
        // Longest Cangjie code; also the buffer cap the IME enforces when
        // chain typing is off.
        const val MAX_CODE = 5
        private const val SEGMENT_CANDIDATES = 6
        private const val FUZZY_MIN = 3
        private const val CHAIN_PENALTY = 7.0
    private const val EXACT_PIN = 1.0
    private const val BIGRAM_GAIN = 0.2
    private const val BIGRAM_MISS = 1.5
    private const val CHIP_LIMIT = 8
    }
}
