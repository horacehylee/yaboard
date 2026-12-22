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
        val composer = CangjieComposer(chars, listOf(phrases), picked = { 0 }, typed = { _, _ -> 0 })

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
            picked = { 0 },
            typed = { _, _ -> 0 },
        )

        val top = composer.candidates("aa").first()

        assertEquals("昌", top.word)
    }

    @Test
    fun `a mistyped radical still lands the phrase`() {
        val composer = CangjieComposer(chars, listOf(phrases), picked = { 0 }, typed = { _, _ -> 0 })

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
            picked = { 0 },
            typed = { code, word -> if (code == "vkmonkrm" && word == "好久") 2 else 0 },
        )

        val top = composer.candidates("vkmonkrm").first()

        assertEquals("好久", top.word)
    }

    @Test
    fun `unmatched trailing codes commit the longest partial`() {
        val composer = CangjieComposer(chars, listOf(phrases), picked = { 0 }, typed = { _, _ -> 0 })

        val top = composer.candidates("ajzzz").first()

        assertEquals("早", top.word)
        assertEquals(2, top.consumed)
    }

    @Test
    fun `shipped tables compose 早晨 from its codes`() {
        val chars = PrefixEngine(asset("cangjie3.tsv"), typoTolerance = true)
        val phrases = PrefixEngine(asset("cangjie3-phrases.tsv"))
        val composer = CangjieComposer(chars, listOf(phrases), picked = { 0 }, typed = { _, _ -> 0 })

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
        val composer = CangjieComposer(chars, listOf(phrases), picked = { 0 }, typed = { _, _ -> 0 })

        assertEquals("你", composer.candidates("onf").first().word)
        assertEquals("你好", composer.candidates("onfvnd").first().word)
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
        val composer = CangjieComposer(chars, phrases, picked = { 0 }, typed = { _, _ -> 0 })

        // 唔該 lives only in the Cantonese table; 嘅 is starved in the char
        // table (weight 6) but huge in the Cantonese corpus.
        assertEquals("唔該", composer.candidates("rmmryryvo").first().word)
        assertEquals("嘅", composer.candidates("raiu").first().word)
    }

    private fun asset(name: String): String {
        for (dir in listOf("app/src/main/assets", "src/main/assets", "../app/src/main/assets")) {
            val f = File(dir, name)
            if (f.exists()) return f.readText()
        }
        error("asset $name not found from ${File("").absolutePath}")
    }
}
