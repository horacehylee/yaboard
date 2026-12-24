package com.horace.yaboard

import android.content.SharedPreferences
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/**
 * Drives the real store through the same calls the IME makes on commits and
 * voice finals, including persistence across a simulated restart.
 */
class LearnedStoreTest {

    @get:Rule
    val tmp = TemporaryFolder()

    @Test
    fun `committed words surface as candidates ranked by use`() {
        val store = Learned(tmp.newFolder(), FakePrefs())
        repeat(3) { store.learnWord("hello") }
        repeat(1) { store.learnWord("helo") }

        assertEquals(listOf("hello" to 3, "helo" to 1), store.wordsStarting("hel"))
    }

    @Test
    fun `commits teach next-word chips`() {
        val store = Learned(tmp.newFolder(), FakePrefs())
        store.learnBigram("hello", "world")
        store.learnBigram("hello", "world")
        store.learnBigram("hello", "there")

        assertEquals(listOf("world" to 2, "there" to 1), store.nextWords("hello"))
    }

    @Test
    fun `voice finals teach a phrase that repairs a later garbled repeat`() {
        val store = Learned(tmp.newFolder(), FakePrefs())
        val dictated = "good morning how are you"

        // First dictation: nothing learned yet, text passes through untouched.
        assertEquals(dictated, store.correctVoice(dictated, chinese = false))
        repeat(3) { store.learnVoice(store.correctVoice(dictated, chinese = false), chinese = false) }

        // A later dictation drops the n; the learned phrase restores it.
        assertEquals(dictated, store.correctVoice("good moring how are you", chinese = false))
    }

    @Test
    fun `voice word learning fixes single garbled tokens`() {
        val store = Learned(tmp.newFolder(), FakePrefs())
        repeat(3) { store.learnVoice("meeting tomorrow", chinese = false) }

        assertEquals("meeting tomorrow", store.correctVoice("meating tomorrow", chinese = false))
    }

    @Test
    fun `chinese voice keeps phrases only`() {
        val store = Learned(tmp.newFolder(), FakePrefs())
        repeat(3) { store.learnVoice("唔該晒你", chinese = true) }

        assertEquals("唔該晒你", store.correctVoice("唔該晒你", chinese = true))
        assertEquals(emptyList<Pair<String, Int>>(), store.wordsStarting(""))
    }

    @Test
    fun `learning survives a restart`() {
        val dir: File = tmp.newFolder()
        val prefs = FakePrefs()
        val first = Learned(dir, prefs)
        repeat(6) { first.learnVoice("see you later", chinese = false) }
        first.flush()

        // Simulated process death: a brand new store over the same storage.
        // Load decay halves the counts (6 -> 3), still enough to rank and
        // to repair tokens.
        val second = Learned(dir, prefs)
        assertEquals(listOf("later" to 3), second.nextWords("you"))
        assertEquals("see you later", second.correctVoice("see yuo later", chinese = false))
    }

    @Test
    fun `load decay halves counts and drops single-use typed combos`() {
        val dir: File = tmp.newFolder()
        val first = Learned(dir, FakePrefs())
        repeat(4) { first.learnWord("hello") }
        first.learnTyped("vkmo", "once")
        first.flush()

        val second = Learned(dir, FakePrefs())
        assertEquals(listOf("hello" to 2), second.allWords())
        assertEquals(0, second.typedCount("vkmo", "once"))
    }

    @Test
    fun `flush leaves readable tsv files`() {
        val dir: File = tmp.newFolder()
        val store = Learned(dir, FakePrefs())
        repeat(2) { store.learnWord("hello") }
        store.learnBigram("hello", "world")
        store.learnPhrase("good morning")
        store.flush()

        assertTrue(File(dir, "words.tsv").readText().contains("hello\t2"))
        val bigrams = File(dir, "bigrams.tsv").readText()
        val phrases = File(dir, "phrases.tsv").readText()
        assertTrue(bigrams.contains("hello\tworld\t1"))
        assertTrue(phrases.contains("good morning\t1"))
    }

    @Test
    fun `rename merges counts and moves pairs`() {
        val store = Learned(tmp.newFolder(), FakePrefs())
        repeat(3) { store.learnWord("helo") }
        repeat(5) { store.learnWord("hello") }
        repeat(2) { store.learnBigram("helo", "world") }
        repeat(1) { store.learnBigram("hello", "world") }

        store.renameWord("helo", "hello")

        assertEquals(listOf("hello" to 8), store.allWords())
        assertEquals(listOf("world" to 3), store.nextWords("hello"))
    }

    @Test
    fun `full-code commits remember the phrase they produced`() {
        val dir: File = tmp.newFolder()
        val store = Learned(dir, FakePrefs())
        store.learnTyped("ajammv", "早晨")
        store.learnTyped("ajammv", "早晨")

        assertEquals(2, store.typedCount("ajammv", "早晨"))
        assertEquals(0, store.typedCount("ajammv", "早上"))

        store.flush()
        assertTrue(File(dir, "typed.tsv").readText().contains("ajammv\t早晨\t2"))
        // Reload decay halves the combo (2 -> 1) but keeps it remembered.
        assertEquals(1, Learned(dir, FakePrefs()).typedCount("ajammv", "早晨"))
    }

    @Test
    fun `renaming or removing a word sweeps typed combos`() {
        val store = Learned(tmp.newFolder(), FakePrefs())
        store.learnWord("早晨")
        store.learnWord("helo")
        store.learnTyped("ajammv", "早晨")
        store.learnTyped("vkmo", "helo")

        store.renameWord("helo", "hello")
        assertEquals(1, store.typedCount("vkmo", "hello"))

        store.removeWord("早晨")
        assertEquals(0, store.typedCount("ajammv", "早晨"))
    }

    @Test
    fun `remove forgets the word and its pairs`() {
        val store = Learned(tmp.newFolder(), FakePrefs())
        repeat(3) { store.learnWord("hello") }
        store.learnWord("world")
        store.learnBigram("hello", "world")

        store.removeWord("hello")

        assertEquals(listOf("world" to 1), store.allWords())
        assertEquals(emptyList<Pair<String, Int>>(), store.nextWords("hello"))
    }

    @Test
    fun `undo restore puts a count back`() {
        val store = Learned(tmp.newFolder(), FakePrefs())
        store.setWordCount("yaboard", 3)

        assertEquals(listOf("yaboard" to 3), store.allWords())
    }

    @Test
    fun `legacy pick prefs seed counts and get no new writes`() {
        val prefs = FakePrefs()
        prefs.map["pick:legacy"] = 7
        val store = Learned(tmp.newFolder(), prefs)
        // Seeds decay like stored counts on load (7 -> 3).
        assertEquals(listOf("legacy" to 3), store.allWords())

        store.learnWord("fresh")
        store.flush()

        assertEquals(null, prefs.map["pick:fresh"])
    }

    @Test
    fun `clear wipes words phrases pairs and prefs`() {
        val prefs = FakePrefs()
        val dir: File = tmp.newFolder()
        val store = Learned(dir, prefs)
        repeat(3) { store.learnVoice("see you later", chinese = false) }
        store.flush()

        store.clearAll()

        assertEquals(emptyList<Pair<String, Int>>(), store.allWords())
        assertEquals(emptyList<Pair<String, Int>>(), store.allPhrases())
        assertEquals(emptyList<Pair<String, Int>>(), store.nextWords("see"))
        assertTrue(prefs.map.keys.none { it.startsWith("pick:") })
        assertEquals("", File(dir, "phrases.tsv").readText())
    }

    @Test
    fun `suppressed words persist across a restart`() {
        val dir: File = tmp.newFolder()
        val first = Learned(dir, FakePrefs())
        first.setSuppressed("helo", banned = true)
        first.setSuppressed("teh", banned = false)
        first.flush()

        val second = Learned(dir, FakePrefs())
        assertEquals(Learned.SUPPRESS_BAN, second.suppressionLevel("HELO"))
        assertEquals(Learned.SUPPRESS_MUTE, second.suppressionLevel("teh"))
        assertEquals(0, second.suppressionLevel("hello"))
    }

    @Test
    fun `removing suppression restores the word`() {
        val store = Learned(tmp.newFolder(), FakePrefs())
        store.setSuppressed("helo", banned = true)

        store.removeSuppressed("helo")

        assertEquals(0, store.suppressionLevel("helo"))
        assertEquals(emptyList<Pair<String, Int>>(), store.allSuppressed())
    }

    @Test
    fun `clear wipes suppression`() {
        val dir: File = tmp.newFolder()
        val store = Learned(dir, FakePrefs())
        store.setSuppressed("helo", banned = true)

        store.clearAll()

        assertEquals(emptyList<Pair<String, Int>>(), store.allSuppressed())
        assertEquals("", File(dir, "suppressed.tsv").readText())
    }

    @Test
    fun `removeTypedPair forgets one combo only`() {
        val store = Learned(tmp.newFolder(), FakePrefs())
        store.learnTyped("vkmo", "早晨")
        store.learnTyped("vkmo", "晚上")

        store.removeTypedPair("vkmo", "早晨")

        assertEquals(0, store.typedCount("vkmo", "早晨"))
        assertEquals(1, store.typedCount("vkmo", "晚上"))
    }

    @Test
    fun `applySuppression drops bans and demotes mutes`() {
        val store = Learned(tmp.newFolder(), FakePrefs())
        store.setSuppressed("bad", banned = true)
        store.setSuppressed("rare", banned = false)
        val list = listOf(
            Candidate("rare", 9.0),
            Candidate("good", 5.0),
            Candidate("bad", 8.0),
            Candidate("bad", 1e9, literal = true),
        )

        val out = list.applySuppression(store::suppressionLevel)

        assertEquals(listOf("good", "bad", "rare"), out.map { it.word })
    }
}
