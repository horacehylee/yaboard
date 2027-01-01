package com.horace.yaboard

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class EnglishBackspaceTest {

    private val correction = "teh" to "the"

    @Test
    fun `snap followed by space reverts to the typed word`() {
        assertEquals("teh", EnglishBackspace.revertTarget("the ", correction))
    }

    @Test
    fun `no correction means a plain delete`() {
        assertNull(EnglishBackspace.revertTarget("the ", null))
    }

    @Test
    fun `a word other than the snap yields no revert`() {
        assertNull(EnglishBackspace.revertTarget("other ", correction))
    }

    @Test
    fun `cursor without the trailing space yields no revert`() {
        assertNull(EnglishBackspace.revertTarget("the", correction))
    }
}
