package com.horace.yaboard

/**
 * English suggestion strip, shared by the IME and the settings
 * troubleshooter so both answer from one implementation.
 */
object EnglishSuggestions {

    // Dictionary candidates first, learned words fill the gaps, the literal
    // what-you-typed chip always leads. The pick counts come through a live
    // lookup so no store copy is made.
    fun strip(
        engine: PrefixEngine,
        learned: Learned,
        query: String,
        typed: String,
        typoScan: Boolean,
    ): List<Candidate> {
        val merged = HashMap<String, Candidate>()
        for (c in engine.candidates(query, learned::countOf, typoScan = typoScan)) {
            merged[c.word.lowercase()] = c
        }
        for ((word, count) in learned.wordsStarting(query)) {
            merged.putIfAbsent(word, Candidate(word, Learned.WORD_SCORE * count))
        }
        val rest = merged.values.filter { !it.word.equals(typed, true) }.sortedByDescending { it.score }
        return listOf(Candidate(typed, 1e9, literal = true)) + rest.applySuppression(learned::suppressionLevel)
    }

    // Space snaps a misspelled word to its best dictionary candidate; real
    // words (static or learned) pass through untouched. The typo scan runs
    // here, once per word, since the keystroke path no longer pays it.
    fun snap(engine: PrefixEngine, learned: Learned, typedRaw: String): String {
        val typed = typedRaw.lowercase()
        if (engine.hasExact(typed)) return typedRaw
        if (learned.hasWord(typed)) return typedRaw
        // Digit and symbol strings are literal content (phone numbers,
        // amounts): the dictionary must never "correct" them.
        if (typed.none { it.isLetter() }) return typedRaw
        val options = strip(engine, learned, typed, typedRaw, typoScan = true)
            .drop(1)
        // A typed prefix of a real word is an intentional extension ("testi"
        // → "testing"), not a typo: the extension outranks edit-distance
        // fixes so finishing a word survives the space.
        options.firstOrNull { c -> c.word.lowercase().startsWith(typed) }?.let { return it.word }
        val max = if (typed.length >= 6) 2 else 1
        return options
            .firstOrNull { c ->
                c.word.lowercase() != typed &&
                    LearnedText.editDistanceWithin(typed, c.word.lowercase(), max) <= max
            }?.word ?: typedRaw
    }
}
