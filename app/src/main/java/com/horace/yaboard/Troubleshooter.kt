package com.horace.yaboard

/**
 * Read-only replay of the keyboard's suggestion pipeline for one typed
 * query: the same engines, merges, and suppression the IME runs. Produces
 * a verdict, the strip the keyboard would show, evidence rows, and the
 * fixes that exist in the app. Nothing here writes user data; the caller
 * applies the returned fixes to the learned store or mode preference.
 */
class Troubleshooter(
    private val chars: PrefixEngine,
    private val quick: PrefixEngine,
    private val english: PrefixEngine,
    private val phrases: List<PrefixEngine>,
    private val bigrams: PrefixEngine,
    val learned: Learned,
) {
    enum class Mode { EN, CANGJIE, QUICK }
    enum class Tone { GOOD, WARN, BAD }
    enum class FixKind { RESTORE, TEACH, RETYPE, SETMODE }

    // RETYPE carries the code to fill into the query field; SETMODE carries
    // the Cangjie/Quick persist value for the "cjk" preference.
    data class Fix(val kind: FixKind, val label: String, val code: String = "", val cjkMode: String = "")
    data class StripItem(val word: String, val score: String = "", val top: Boolean = false)
    data class Diagnosis(
        val tone: Tone,
        val title: String,
        val body: String,
        val strip: List<StripItem>,
        val rows: List<Pair<String, String>>,
        val fixes: List<Fix>,
    )

    private val composer by lazy {
        CangjieComposer(chars, phrases, bigrams, learned::countOf, learned::typedCount, learned::suppressionLevel)
    }

    fun diagnose(mode: Mode, rawQuery: String, rawTarget: String): Diagnosis {
        val query = rawQuery.trim().lowercase()
        if (query.isEmpty()) {
            return Diagnosis(Tone.WARN, "Type a query first", "Enter the letters or code you typed on the keyboard.", emptyList(), emptyList(), emptyList())
        }
        return when (mode) {
            Mode.EN -> diagnoseEn(query, rawTarget.trim())
            Mode.CANGJIE -> diagnoseCjk(mode, query, rawTarget.trim(), chars, "cangjie3.tsv")
            Mode.QUICK -> diagnoseCjk(mode, query, rawTarget.trim(), quick, "quick3.tsv")
        }
    }

    private fun diagnoseCjk(mode: Mode, query: String, target: String, table: PrefixEngine, asset: String): Diagnosis {
        val candidates = when (mode) {
            Mode.CANGJIE -> composer.candidates(query)
            else -> quick.candidates(query, learned::countOf).applySuppression(learned::suppressionLevel)
        }
        val strip = candidates.mapIndexed { i, c ->
            StripItem(c.word, if (mode == Mode.CANGJIE) "%.2f".format(c.score) else "%.0f".format(c.score), i == 0)
        }
        val rows = ArrayList<Pair<String, String>>()
        val weight = table.weightOf(query)
        rows.add(asset to if (weight != null) "code $query exists, weight ${weight.toInt()}" else "no code $query")
        if (target.isNotEmpty()) {
            rows.add("Learned" to buildString {
                append("uses of $target: ${learned.countOf(target)}")
                if (mode == Mode.CANGJIE) append(", typed combo: ${learned.typedCount(query, target)}")
            })
            val level = learned.suppressionLevel(target)
            if (level == Learned.SUPPRESS_BAN) {
                rows.add("Suppression" to "$target is banned")
                return Diagnosis(
                    Tone.BAD,
                    "$target is hidden",
                    "You chose “Never suggest” for it, so every strip drops it before ranking.",
                    strip, rows, listOf(Fix(FixKind.RESTORE, "Restore $target", code = target)),
                )
            }
            if (level == Learned.SUPPRESS_MUTE) {
                rows.add("Suppression" to "$target is muted")
                return Diagnosis(
                    Tone.WARN,
                    "$target is demoted to the tail",
                    "You chose “Suggest less” for it; it keeps its order but ranks behind everything else.",
                    strip, rows, listOf(Fix(FixKind.RESTORE, "Restore $target", code = target)),
                )
            }
            val rank = candidates.indexOfFirst { it.word == target }
            when {
                rank == 0 -> {
                    val exact = table.exactWords(query, learned::countOf).any { it.word == target }
                    return Diagnosis(
                        Tone.GOOD,
                        "$target is the top suggestion",
                        if (exact) "$asset has $query → $target as an exact key, so space commits it."
                        else "Composed from the $query chain; space commits it.",
                        strip, rows, emptyList(),
                    )
                }
                rank > 0 -> return Diagnosis(
                    Tone.WARN,
                    "$target is ranked ${rank + 1}",
                    "It is on the strip, behind ${strip[0].word}.",
                    strip, rows, emptyList(),
                )
                else -> {
                    rows.add("Result" to "not on the strip")
                    val fixes = retypeAndModeFixes(mode, query, target, table)
                    val tone = if (strip.isEmpty() && fixes.isEmpty()) Tone.BAD else Tone.WARN
                    val title = if (strip.isEmpty()) "Nothing matched $query" else "$target never appears for $query"
                    return Diagnosis(tone, title, NOT_FOUND_BODY, strip, rows, fixes)
                }
            }
        }
        val top = strip.firstOrNull()
        // An exact entry can sit under the query yet never reach the strip
        // because the user banned or muted it. Name it; the fix restores it.
        val suppressedExact = table.exactWords(query, learned::countOf)
            .firstOrNull { learned.suppressionLevel(it.word.lowercase()) != 0 }
        if (suppressedExact != null) {
            val word = suppressedExact.word
            val banned = learned.suppressionLevel(word.lowercase()) == Learned.SUPPRESS_BAN
            rows.add("Suppression" to "$word is ${if (banned) "banned" else "muted"}")
            return Diagnosis(
                if (banned) Tone.BAD else Tone.WARN,
                "$word is ${if (banned) "hidden" else "demoted to the tail"}",
                "$asset has $query → $word, but you suppressed it, so it never reaches the strip.",
                strip, rows, listOf(Fix(FixKind.RESTORE, "Restore $word", code = word)),
            )
        }
        return if (top == null) {
            val hint = "No $asset code, learned combo, or typo distance reaches any character. Enter the word you expected to see code and mode suggestions."
            Diagnosis(Tone.BAD, "Nothing matched $query", hint, strip, rows, emptyList())
        } else {
            val exact = table.exactWords(query, learned::countOf).isNotEmpty()
            Diagnosis(
                Tone.GOOD,
                "Top suggestion for $query is ${top.word}",
                if (exact) "The code matches a full entry exactly, so space commits ${top.word}."
                else "The strip composes the longest partial match; space commits ${top.word}.",
                strip, rows, emptyList(),
            )
        }
    }

    private fun diagnoseEn(query: String, target: String): Diagnosis {
        val candidates = EnglishSuggestions.strip(english, learned, query, query, typoScan = query.length >= 3)
        val strip = candidates.mapIndexed { i, c ->
            StripItem(c.word, if (c.literal) "typed" else "", i == 0)
        }
        val snap = EnglishSuggestions.snap(english, learned, query)
        val exact = english.hasExact(query) || learned.hasWord(query)
        val rows = ArrayList<Pair<String, String>>()
        rows.add("english.tsv" to if (english.hasExact(query)) "exact hit" else "no exact key")
        rows.add("Learned" to "uses of $query: ${learned.countOf(query)}")
        rows.add("Autocorrect" to if (snap.equals(query, true)) "passes through unchanged" else "on space: $query → $snap")
        val fixes = ArrayList<Fix>()
        if (!exact) fixes.add(Fix(FixKind.TEACH, "Teach keyboard “$query”", code = query))
        if (target.isEmpty()) {
            return if (exact) {
                Diagnosis(Tone.GOOD, "$query is a word", "Space keeps it as typed.", strip, rows, emptyList())
            } else {
                Diagnosis(
                    Tone.WARN,
                    "$query is not a word",
                    if (!snap.equals(query, true)) "The typo scan found $snap at edit distance 1. On space, autocorrect replaces $query with $snap."
                    else "No close match either; space commits it as typed.",
                    strip, rows, fixes,
                )
            }
        }
        val level = learned.suppressionLevel(target.lowercase())
        if (level == Learned.SUPPRESS_BAN) {
            rows.add("Suppression" to "$target is banned")
            fixes.add(0, Fix(FixKind.RESTORE, "Restore $target", code = target))
            return Diagnosis(Tone.BAD, "$target is hidden", "You chose “Never suggest” for it, so it never reaches the strip.", strip, rows, fixes)
        }
        if (level == Learned.SUPPRESS_MUTE) {
            rows.add("Suppression" to "$target is muted")
            fixes.add(0, Fix(FixKind.RESTORE, "Restore $target", code = target))
            return Diagnosis(Tone.WARN, "$target is demoted to the tail", "Muted suggestions rank behind everything else.", strip, rows, fixes)
        }
        val rank = candidates.indexOfFirst { it.word.equals(target, ignoreCase = true) }
        return when {
            rank == 0 -> Diagnosis(Tone.GOOD, "$target is the top suggestion", "The strip leads with it, so space commits it.", strip, rows, fixes)
            rank > 0 -> Diagnosis(Tone.WARN, "$target is ranked ${rank + 1}", "It is on the strip, behind ${strip[0].word}.", strip, rows, fixes)
            else -> {
                rows.add("Result" to "not on the strip")
                Diagnosis(Tone.WARN, "$target never appears for $query", NOT_FOUND_BODY, strip, rows, fixes)
            }
        }
    }

    // Off-line reverse lookup: where else does this word live? A hit in the
    // same table offers a retyped code; a hit in the other Chinese table
    // offers the mode switch (the "cjk" preference the globe key reads).
    private fun retypeAndModeFixes(mode: Mode, query: String, target: String, table: PrefixEngine): List<Fix> {
        val fixes = ArrayList<Fix>()
        val code = table.codeOf(target)
        if (code != null && code != query) fixes.add(Fix(FixKind.RETYPE, "Use code $code instead", code = code))
        val (otherTable, otherLabel, otherPersist) = when (mode) {
            Mode.QUICK -> Triple(chars, "Cangjie 倉", "CJ3")
            Mode.CANGJIE -> Triple(quick, "Quick 速", "QUICK")
            else -> Triple(null, "", "")
        }
        if (otherTable != null && otherTable.codeOf(target) != null) {
            fixes.add(Fix(FixKind.SETMODE, "Switch Chinese mode to $otherLabel", cjkMode = otherPersist))
        }
        return fixes
    }

    private companion object {
        const val NOT_FOUND_BODY =
            "Nothing in the dictionary, learned words, or typo scan reaches it. The fixes below use what the dictionaries do have."
    }
}
