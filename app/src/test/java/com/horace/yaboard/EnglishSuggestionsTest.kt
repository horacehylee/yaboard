package com.horace.yaboard

import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** Space-snap ranking: extensions beat edit-distance fixes, typos still fix. */
class EnglishSuggestionsTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private fun learned(): Learned = Learned(tmp.newFolder(), FakePrefs())

    @Test
    fun `snap prefers the prefix extension over the shorter correction`() {
        val engine = PrefixEngine("test\ttest\t95\ntesting\ttesting\t40")

        assertEquals("testing", EnglishSuggestions.snap(engine, learned(), "testi"))
    }

    @Test
    fun `snap keeps a real word untouched`() {
        val engine = PrefixEngine("test\ttest\t95\ntesting\ttesting\t40")

        assertEquals("test", EnglishSuggestions.snap(engine, learned(), "test"))
    }

    @Test
    fun `snap still fixes a typo when no extension exists`() {
        val engine = PrefixEngine("test\ttest\t95", typoTolerance = true)

        assertEquals("test", EnglishSuggestions.snap(engine, learned(), "tesr"))
    }

    @Test
    fun `snap passes through unknown words`() {
        val engine = PrefixEngine("test\ttest\t95")

        assertEquals("xzqv", EnglishSuggestions.snap(engine, learned(), "xzqv"))
    }

    @Test
    fun `snap never touches digit strings`() {
        val engine = PrefixEngine("8450\t8450\t10", typoTolerance = true)

        assertEquals("840", EnglishSuggestions.snap(engine, learned(), "840"))
    }
}
