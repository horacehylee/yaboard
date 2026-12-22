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
        repeat(3) { first.learnVoice("see you later", chinese = false) }
        first.flush()

        // Simulated process death: a brand new store over the same storage.
        val second = Learned(dir, prefs)
        assertEquals(listOf("later" to 3), second.nextWords("you"))
        assertEquals("see you later", second.correctVoice("see yuo later", chinese = false))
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
        assertEquals(listOf("legacy" to 7), store.allWords())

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
}

/** Minimal in-memory SharedPreferences: only what Learned reads and writes. */
private class FakePrefs : SharedPreferences {
    val map = HashMap<String, Any?>()

    // Android hands callers a copy; the live map would break remove-while-iterating.
    override fun getAll(): Map<String, *> = HashMap(map)
    override fun getString(key: String, defValue: String?): String? = map[key] as? String ?: defValue
    override fun getStringSet(key: String, defValues: MutableSet<String>?): MutableSet<String>? =
        @Suppress("UNCHECKED_CAST")
        (map[key] as? Set<String>)?.toMutableSet() ?: defValues

    override fun getInt(key: String, defValue: Int): Int = map[key] as? Int ?: defValue
    override fun getLong(key: String, defValue: Long): Long = map[key] as? Long ?: defValue
    override fun getFloat(key: String, defValue: Float): Float = map[key] as? Float ?: defValue
    override fun getBoolean(key: String, defValue: Boolean): Boolean = map[key] as? Boolean ?: defValue
    override fun contains(key: String): Boolean = map.containsKey(key)
    override fun edit(): SharedPreferences.Editor = FakeEditor()
    override fun registerOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) = Unit
    override fun unregisterOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) = Unit

    private inner class FakeEditor : SharedPreferences.Editor {
        override fun putString(key: String, value: String?): SharedPreferences.Editor = apply { map[key] = value }
        override fun putStringSet(key: String, values: MutableSet<String>?): SharedPreferences.Editor = apply { map[key] = values }
        override fun putInt(key: String, value: Int): SharedPreferences.Editor = apply { map[key] = value }
        override fun putLong(key: String, value: Long): SharedPreferences.Editor = apply { map[key] = value }
        override fun putFloat(key: String, value: Float): SharedPreferences.Editor = apply { map[key] = value }
        override fun putBoolean(key: String, value: Boolean): SharedPreferences.Editor = apply { map[key] = value }
        override fun remove(key: String): SharedPreferences.Editor = apply { map.remove(key) }
        override fun clear(): SharedPreferences.Editor = apply { map.clear() }
        override fun commit(): Boolean = true
        override fun apply() = Unit
    }
}
