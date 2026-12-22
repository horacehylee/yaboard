package com.horace.yaboard

import android.content.SharedPreferences
import org.json.JSONArray
import org.json.JSONObject

data class ClipItem(val text: String, val time: Long, val pinned: Boolean)

// Clipboard history lives as one JSON string in prefs. Pinned items sort
// first and never expire; unpinned items age out after the retention days.
class ClipboardStore(private val prefs: SharedPreferences) {

    fun load(): List<ClipItem> {
        val items = mutableListOf<ClipItem>()
        runCatching {
            val array = JSONArray(prefs.getString("clips", null) ?: "[]")
            for (i in 0 until array.length()) {
                val o = array.getJSONObject(i)
                items += ClipItem(o.getString("text"), o.getLong("time"), o.getBoolean("pinned"))
            }
        }
        val cutoff = System.currentTimeMillis() - retentionDays() * 86_400_000L
        val purged = items.filter { it.pinned || it.time >= cutoff }
        val unpinned = purged.filter { !it.pinned }.take(50)
        val out = purged.filter { it.pinned } + unpinned
        if (out.size != items.size) save(out)
        return out
    }

    // Newest first. Re-copying the newest clip is a no-op: window-show
    // capture must not rewrite the store for an unchanged clipboard.
    fun add(text: String): Boolean {
        val merged = mergedClips(load(), text, System.currentTimeMillis()) ?: return false
        save(merged)
        return true
    }

    fun setPinned(text: String, pinned: Boolean) {
        save(load().map { if (it.text == text) it.copy(pinned = pinned, time = System.currentTimeMillis()) else it })
    }

    fun delete(text: String) {
        save(load().filter { it.text != text })
    }

    private fun retentionDays(): Long = prefs.getString("clip_days", null)?.toLongOrNull() ?: 5L

    private fun save(items: List<ClipItem>) {
        val array = JSONArray()
        for (item in items) {
            array.put(JSONObject().put("text", item.text).put("time", item.time).put("pinned", item.pinned))
        }
        prefs.edit().putString("clips", array.toString()).apply()
    }
}

/** Pure dedupe and pin-preservation rule, unit-testable without Android. */
internal fun mergedClips(existing: List<ClipItem>, text: String, now: Long): List<ClipItem>? {
    if (existing.firstOrNull()?.text == text) return null
    val keptPin = existing.firstOrNull { it.text == text }?.pinned ?: false
    return listOf(ClipItem(text, now, keptPin)) + existing.filter { it.text != text }
}
