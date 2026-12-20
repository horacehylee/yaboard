package com.horace.yaboard

import org.junit.Assert.assertEquals
import org.junit.Test

class VoiceCleanupTest {
    @Test
    fun removesEnglishHesitationsAndImmediateRepeats() {
        assertEquals(
            "send the file",
            VoiceCleanup.clean("um send the the file", VoiceCleanupMode.CONSERVATIVE, false),
        )
    }

    @Test
    fun aggressiveModeRemovesEnglishFillerPhrases() {
        assertEquals(
            "send it",
            VoiceCleanup.clean("you know, like send basically it", VoiceCleanupMode.AGGRESSIVE, false),
        )
    }

    @Test
    fun removesCantoneseHesitationCharacters() {
        assertEquals(
            "你好",
            VoiceCleanup.clean("呃嗯你好", VoiceCleanupMode.CONSERVATIVE, true),
        )
    }

    @Test
    fun offModeKeepsTextUnchanged() {
        assertEquals("um 呃", VoiceCleanup.clean("um 呃", VoiceCleanupMode.OFF, true))
    }
}
