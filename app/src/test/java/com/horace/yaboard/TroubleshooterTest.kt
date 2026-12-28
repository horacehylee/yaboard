package com.horace.yaboard

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * Drives the troubleshooter over fixture tables shaped like the shipped
 * assets (code\tword\tweight), so verdicts and fixes stay honest to the
 * same engine calls the keyboard makes.
 */
class TroubleshooterTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private fun troubleshooter(
        chars: String = "omg\t全\t440\nomgn\t倒\t559\n",
        phrases: String = "",
        quick: String = "mg\t全\t440\n",
        english: String = "hello\thello\t900\nhelp\thelp\t400\nheld\theld\t380\n",
    ): Troubleshooter {
        val learned = Learned(tmp.newFolder(), FakePrefs())
        return Troubleshooter(
            chars = PrefixEngine(chars),
            quick = PrefixEngine(quick),
            english = PrefixEngine(english, typoTolerance = true),
            phrases = listOf(PrefixEngine(phrases)),
            bigrams = PrefixEngine(""),
            learned = learned,
        )
    }

    @Test
    fun `an exact cangjie code reports its word as the top suggestion`() {
        val d = troubleshooter().diagnose(Troubleshooter.Mode.CANGJIE, "omg", "全")

        assertEquals(Troubleshooter.Tone.GOOD, d.tone)
        assertEquals("全", d.strip.first().word)
        assertTrue(d.strip.first().top)
        assertTrue(d.fixes.isEmpty())
    }

    @Test
    fun `a banned word reports hidden and offers the restore fix`() {
        val t = troubleshooter()
        t.learned.setSuppressed("全", banned = true)

        val d = t.diagnose(Troubleshooter.Mode.CANGJIE, "omg", "全")

        assertEquals(Troubleshooter.Tone.BAD, d.tone)
        assertFalse(d.strip.any { it.word == "全" })
        assertEquals(Troubleshooter.FixKind.RESTORE, d.fixes.single().kind)

        t.learned.removeSuppressed("全")
        assertEquals(Troubleshooter.Tone.GOOD, t.diagnose(Troubleshooter.Mode.CANGJIE, "omg", "全").tone)
    }

    @Test
    fun `a wrong quick code suggests the real code and the cangjie mode`() {
        val d = troubleshooter().diagnose(Troubleshooter.Mode.QUICK, "omg", "全")

        assertEquals(Troubleshooter.Tone.WARN, d.tone)
        val kinds = d.fixes.map { it.kind }
        assertTrue(Troubleshooter.FixKind.RETYPE in kinds)
        assertTrue(Troubleshooter.FixKind.SETMODE in kinds)
        assertEquals("mg", d.fixes.first { it.kind == Troubleshooter.FixKind.RETYPE }.code)
        assertEquals("CJ3", d.fixes.first { it.kind == Troubleshooter.FixKind.SETMODE }.cjkMode)
    }

    @Test
    fun `a missing english word offers to teach itself and names the correction`() {
        val t = troubleshooter()

        val misspelled = t.diagnose(Troubleshooter.Mode.EN, "helo", "")
        assertEquals("helo", misspelled.strip.first().word)
        assertEquals("hello", misspelled.strip[1].word)
        assertEquals(Troubleshooter.FixKind.TEACH, misspelled.fixes.single().kind)
        assertEquals("helo", misspelled.fixes.single().code)

        val exact = t.diagnose(Troubleshooter.Mode.EN, "hello", "")
        assertEquals(Troubleshooter.Tone.GOOD, exact.tone)
        assertTrue(exact.fixes.isEmpty())
    }
}
