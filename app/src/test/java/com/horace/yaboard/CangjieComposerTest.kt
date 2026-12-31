package com.horace.yaboard

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import java.io.File
import org.junit.Test

/**
 * Drives the composer over fixture tables shaped like the shipped
 * cangjie3.tsv and cangjie3-phrases.tsv (code\tword\tweight).
 */
class CangjieComposerTest {

    private val chars = engine(
        "a\t日\t90",
        "aj\t早\t95",
        "ammv\t晨\t90",
        "amv\t慢\t80",
        "hapi\t的\t98",
    )
    private val phrases = engine(
        "ajammv\t早晨\t347",
        "ammvhapi\t晨的\t150",
    )

    @Test
    fun `concatenated codes compose a phrase candidate`() {
        val composer = CangjieComposer(chars, listOf(phrases), engine(), picked = { 0 }, typed = { _, _ -> 0 })

        val top = composer.candidates("ajammv").first()

        assertEquals("早晨", top.word)
        assertEquals(6, top.consumed)
    }

    @Test
    fun `unknown phrases still compose from characters`() {
        // 日日 has no phrase entry; the chain a+a still composes.
        val composer = CangjieComposer(
            engine("a\t日\t90", "aa\t昌\t85"),
            listOf(engine()),
            engine(),
            picked = { 0 },
            typed = { _, _ -> 0 },
        )

        val top = composer.candidates("aa").first()

        assertEquals("昌", top.word)
    }

    @Test
    fun `a mistyped radical still lands the phrase`() {
        val composer = CangjieComposer(chars, listOf(phrases), engine(), picked = { 0 }, typed = { _, _ -> 0 })

        // 晨 is ammv; the v arrived as w.
        val top = composer.candidates("ajamwv").first()

        assertEquals("早晨", top.word)
    }

    @Test
    fun `a learned full-code combo outranks everything`() {
        // 好久 is not in the phrase table; two prior commits teach it.
        val chars2 = engine("vkmo\t好\t92", "nkrm\t久\t91", "vkmo\t江\t60")
        val composer = CangjieComposer(
            chars2,
            listOf(engine()),
            engine(),
            picked = { 0 },
            typed = { code, word -> if (code == "vkmonkrm" && word == "好久") 2 else 0 },
        )

        val top = composer.candidates("vkmonkrm").first()

        assertEquals("好久", top.word)
    }

    @Test
    fun `unmatched trailing codes commit the longest partial`() {
        val composer = CangjieComposer(chars, listOf(phrases), engine(), picked = { 0 }, typed = { _, _ -> 0 })

        val top = composer.candidates("ajzzz").first()

        assertEquals("早", top.word)
        assertEquals(2, top.consumed)
    }

    @Test
    fun `shipped tables compose 早晨 from its codes`() {
        val chars = PrefixEngine(asset("cangjie3.tsv"), typoTolerance = true)
        val phrases = PrefixEngine(asset("cangjie3-phrases.tsv"))
        val bigrams = PrefixEngine(asset("cangjie3-bigrams.tsv"))
        val composer = CangjieComposer(chars, listOf(phrases), bigrams, picked = { 0 }, typed = { _, _ -> 0 })

        val top = composer.candidates("ajammv").first()

        assertEquals("早晨", top.word)
        assertEquals(6, top.consumed)
        assertTrue(composer.candidates("aja").isNotEmpty())
    }

    @Test
    fun `shipped tables keep single chars and phrases over partial-code chains`() {
        // 你 = onf; the chain 人+愻 must not bury it, and 你好 = onfvnd must
        // top its radical chains (人+魟+好).
        val chars = PrefixEngine(asset("cangjie3.tsv"), typoTolerance = true)
        val phrases = PrefixEngine(asset("cangjie3-phrases.tsv"))
        val composer = CangjieComposer(chars, listOf(phrases), engine(), picked = { 0 }, typed = { _, _ -> 0 })

        assertEquals("你", composer.candidates("onf").first().word)
        assertEquals("你好", composer.candidates("onfvnd").first().word)
    }

    @Test
    fun `bigram weight reorders char chains`() {
        val chars = engine("oa\t你\t90", "ob\t好\t90", "ob\t們\t85")
        val learned = CangjieComposer(chars, listOf(engine()), engine("你\t們\t500"), picked = { 0 }, typed = { _, _ -> 0 })
        assertEquals("你們", learned.candidates("oaob").first().word)

        val plain = CangjieComposer(chars, listOf(engine()), engine(), picked = { 0 }, typed = { _, _ -> 0 })
        assertEquals("你好", plain.candidates("oaob").first().word)
    }

    @Test
    fun `shipped tables pin exact full-code chars and phrases`() {
        val chars = PrefixEngine(asset("cangjie3.tsv"), typoTolerance = true)
        val phrases = listOf(
            PrefixEngine(asset("cangjie3-phrases.tsv")),
            PrefixEngine(asset("cangjie3-cantonese.tsv")),
        )
        val composer = CangjieComposer(chars, phrases, PrefixEngine(asset("cangjie3-bigrams.tsv")), picked = { 0 }, typed = { _, _ -> 0 })

        // oin is 今's exact code; radical re-reads (人+之) must stay below.
        assertEquals("今", composer.candidates("oin").first().word)
        assertEquals("今日", composer.candidates("oina").first().word)
        // srh is a partial code of 聖; its own merit still leads.
        assertEquals("聖", composer.candidates("srh").first().word)
    }

    @Test
    fun `continuation chips surface the next char of known phrases`() {
        val chars = PrefixEngine(asset("cangjie3.tsv"), typoTolerance = true)
        val phrases = listOf(
            PrefixEngine(asset("cangjie3-phrases.tsv")),
            PrefixEngine(asset("cangjie3-cantonese.tsv")),
        )
        val composer = CangjieComposer(chars, phrases, PrefixEngine(asset("cangjie3-bigrams.tsv")), picked = { 0 }, typed = { _, _ -> 0 })

        assertEquals("誕", composer.continuationChips("聖", "srhg").first())
        assertEquals(emptyList<String>(), composer.continuationChips("聖", ""))
    }

    @Test
    fun `suppression bans a phrase and demotes it to the tail`() {
        // 早晨 is the exact ajammv phrase; 日晨 is the character chain, a
        // distinct candidate of the same code.
        val chars2 = engine("aj\t日\t95", "ammv\t晨\t90")
        val phrases2 = engine("ajammv\t早晨\t347")
        val muted = CangjieComposer(
            chars2, listOf(phrases2), engine(),
            picked = { 0 }, typed = { _, _ -> 0 },
            suppression = { if (it == "早晨") 1 else 0 },
        )
        val out = muted.candidates("ajammv")
        assertEquals("日晨", out.first().word)
        assertEquals("早晨", out.last().word)

        val banned = CangjieComposer(
            chars2, listOf(phrases2), engine(),
            picked = { 0 }, typed = { _, _ -> 0 },
            suppression = { if (it == "早晨") 2 else 0 },
        )
        assertTrue(banned.candidates("ajammv").none { it.word == "早晨" })
    }

    @Test
    fun `chain typing off still corrects a mistyped code`() {
        // 晨 is ammv; the v arrived as w. The chars engine carries the same
        // typoTolerance the IME builds cangjie3.tsv with.
        val composer = CangjieComposer(
            PrefixEngine("ammv\t晨\t90", typoTolerance = true),
            listOf(engine()),
            engine(),
            picked = { 0 },
            typed = { _, _ -> 0 },
        )

        val top = composer.candidates("ammw", chainTyping = false).first()

        assertEquals("晨", top.word)
        assertEquals(4, top.consumed)
    }

    @Test
    fun `chain typing off keeps exact phrase pins`() {
        val composer = CangjieComposer(chars, listOf(phrases), engine(), picked = { 0 }, typed = { _, _ -> 0 })

        val top = composer.candidates("ajammv", chainTyping = false).first()

        assertEquals("早晨", top.word)
        assertEquals(6, top.consumed)
    }

    @Test
    fun `chain typing off offers no multi-character chains`() {
        val chars2 = engine("oa\t你\t90", "ob\t女\t90")
        val composer = CangjieComposer(chars2, listOf(engine()), engine(), picked = { 0 }, typed = { _, _ -> 0 })

        // The default keeps Gboard-style chains across characters.
        assertEquals("你女", composer.candidates("oaob").first().word)

        // Chain typing off: one code run is one character; 你女 never composes.
        val plain = composer.candidates("oaob", chainTyping = false)
        assertTrue(plain.isNotEmpty())
        assertTrue(plain.none { it.word.length > 1 })
    }

    private fun engine(vararg rows: String) =
        PrefixEngine(rows.sortedBy { it.substringBefore('\t') }.joinToString("\n"))

    @Test
    fun `shipped cantonese table surfaces hk words and starved chars`() {
        val chars = PrefixEngine(asset("cangjie3.tsv"), typoTolerance = true)
        val phrases = listOf(
            PrefixEngine(asset("cangjie3-phrases.tsv")),
            PrefixEngine(asset("cangjie3-cantonese.tsv")),
        )
        val composer = CangjieComposer(chars, phrases, PrefixEngine(asset("cangjie3-bigrams.tsv")), picked = { 0 }, typed = { _, _ -> 0 })

        // 唔該 lives only in the Cantonese table; Cantonese particles now
        // carry their corpus weight inside the char table itself (嘅 = raiu,
        // 嘢 = rwgn per ibus).
        assertEquals("唔該", composer.candidates("rmmryryvo").first().word)
        assertEquals("嘅", composer.candidates("raiu").first().word)
        assertEquals("嘢", composer.candidates("rwgn").first().word)
    }

    private fun asset(name: String): String {
        for (dir in listOf("app/src/main/assets", "src/main/assets", "../app/src/main/assets")) {
            val f = File(dir, name)
            if (f.exists()) return f.readText()
        }
        error("asset $name not found from ${File("").absolutePath}")
    }
}
