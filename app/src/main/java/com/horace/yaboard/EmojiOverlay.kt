package com.horace.yaboard

import android.content.Context
import android.content.SharedPreferences
import android.view.Gravity
import android.view.View
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.horace.yaboard.PanelUi.dp
import org.json.JSONArray

// Gboard-style emoji sheet: floats above the keyboard with recents on top,
// category quick-jump chips, a scrollable grid, and search pinned to the
// bottom. The keyboard below types into the search pill.
class EmojiOverlay(
    context: Context,
    private val theme: KeyboardTheme,
    private val prefs: SharedPreferences,
    private val onEmoji: (String) -> Unit,
) : LinearLayout(context) {

    private val column = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
    private val scroll = ScrollView(context)
    private val recentRow = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }
    private val recentStrip = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        visibility = View.GONE
    }
    private val chipsRow = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }
    private val searchPill = TextView(context).apply {
        textSize = 15f
        setTextColor(theme.hint)
        gravity = Gravity.CENTER_VERTICAL
        background = PanelUi.pill(context, theme.pill)
        setPadding(dp(context, 12), dp(context, 6), dp(context, 12), dp(context, 6))
    }
    private var query = ""
    private var category: String? = null
    private var cellSize = 0
    // Chips only rebuild when their active-state inputs change, not per keystroke.
    private var chipsKey: Pair<String?, Boolean>? = null

    init {
        orientation = LinearLayout.VERTICAL
        background = sheet(context)
        val pad = dp(context, 10)
        setPadding(pad, dp(context, 8), pad, dp(context, 6))
        searchPill.setCompoundDrawablesRelativeWithIntrinsicBounds(PanelUi.drawable(context, R.drawable.ic_search, theme.hint, 18), null, null, null)
        searchPill.compoundDrawablePadding = dp(context, 8)
        recentStrip.addView(label("Recent"))
        recentStrip.addView(HorizontalScrollView(context).apply {
            isHorizontalScrollBarEnabled = false
            addView(recentRow)
        }, LayoutParams(LayoutParams.MATCH_PARENT, dp(context, 40)))
        addView(recentStrip)
        addView(HorizontalScrollView(context).apply {
            isHorizontalScrollBarEnabled = false
            addView(chipsRow)
        })
        scroll.addView(column)
        // Dead zone above the search pill: a half-scrolled row never touches it.
        scroll.clipToPadding = true
        scroll.setPadding(0, 0, 0, dp(context, 6))
        column.setPadding(0, 0, 0, dp(context, 6))
        // Grid area absorbs the sheet height: ImeService gives the sheet a
        // fixed budget, so the search row always sits flush at the bottom.
        addView(scroll, LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f))
        addView(searchRow())
        refresh()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        val measured = (w - paddingLeft - paddingRight) / 8
        if (measured > 0 && measured != cellSize) {
            cellSize = measured
            refresh()
        }
    }

    fun typeChar(c: String) {
        query += c
        refreshResults()
    }

    fun backspace() {
        if (query.isNotEmpty()) query = query.dropLast(1)
        refreshResults()
    }

    fun reset() {
        query = ""
        category = null
        refresh()
    }

    /** Full rebuild: open, category change or emoji tap. */
    fun refresh() {
        searchPill.text = if (query.isEmpty()) "Search emoji" else query
        buildChips()
        buildRecent()
        rebuildResults()
    }

    // Keystroke path: only the match grid changes; chips and recents keep
    // their built state so typing into the sheet stays cheap.
    private fun refreshResults() {
        searchPill.text = if (query.isEmpty()) "Search emoji" else query
        buildChips()
        rebuildResults()
    }

    private fun rebuildResults() {
        column.removeAllViews()
        val tokens = query.lowercase().split(" ").filter { it.isNotBlank() }
        when {
            tokens.isNotEmpty() -> {
                val matches = Emoji.categories.flatMap { (name, entries) ->
                    entries.filter { e -> tokens.all { t -> e.keywords.contains(t) || name.lowercase().contains(t) } }
                }.map { it.emoji }
                if (matches.isEmpty()) column.addView(label("No matches")) else grid(matches).forEach { column.addView(it) }
            }
            category != null -> {
                val name = category!!
                column.addView(label(name))
                grid(Emoji.categories.firstOrNull { it.first == name }?.second?.map { it.emoji }.orEmpty())
                    .forEach { column.addView(it) }
            }
            else -> Emoji.categories.forEach { (name, entries) ->
                column.addView(label(name))
                grid(entries.map { it.emoji }).forEach { column.addView(it) }
            }
        }
    }

    private fun buildChips() {
        val key = category to query.isEmpty()
        if (key == chipsKey) return
        chipsKey = key
        chipsRow.removeAllViews()
        chip("All", category == null && query.isEmpty()) {
            category = null
            query = ""
            refresh()
        }
        for ((name, _) in Emoji.categories) {
            chip(name, category == name && query.isEmpty()) {
                category = if (category == name) null else name
                query = ""
                refresh()
            }
        }
    }

    private fun buildRecent() {
        // Recents never change mid-search; the strip keeps its built state.
        if (query.isNotEmpty()) return
        val recents = recents()
        recentStrip.visibility = View.VISIBLE
        recentRow.removeAllViews()
        for (emoji in recents) {
            recentRow.addView(
                TextView(context).apply {
                    text = emoji
                    textSize = 24f
                    gravity = Gravity.CENTER
                    setOnClickListener {
                        recordRecent(emoji)
                        onEmoji(emoji)
                        refresh()
                    }
                },
                LayoutParams(dp(context, 40), dp(context, 40)),
            )
        }
    }

    private fun chip(text: String, active: Boolean, onClick: () -> Unit) {
        chipsRow.addView(
            TextView(context).apply {
                this.text = text
                textSize = 13f
                setTextColor(if (active) theme.onAccent else theme.hint)
                background = PanelUi.pill(context, if (active) theme.accent else theme.pressed)
                setPadding(dp(context, 12), dp(context, 5), dp(context, 12), dp(context, 5))
                setOnClickListener { onClick() }
            },
        )
        chipsRow.addView(View(context), LayoutParams(dp(context, 6), 1))
    }

    private fun searchRow(): View {
        val row = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL }
        searchPill.layoutParams = LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f)
        row.addView(searchPill)
        row.addView(PanelUi.icon(context, R.drawable.ic_close, theme.hint).apply {
            setPadding(dp(context, 12), dp(context, 6), dp(context, 4), dp(context, 6))
            setOnClickListener { reset() }
        })
        return row
    }

    private fun label(value: String): TextView = TextView(context).apply {
        text = value
        setTextColor(theme.hint)
        textSize = 13f
        setPadding(dp(context, 4), dp(context, 8), 0, dp(context, 2))
        layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, dp(context, 24)).apply {
            gravity = Gravity.CENTER_VERTICAL
        }
    }

    private fun grid(emojis: List<String>): List<View> =
        emojis.chunked(8).map { chunk ->
            LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                for (emoji in chunk) {
                    addView(
                        TextView(context).apply {
                            text = emoji
                            textSize = 26f
                            gravity = Gravity.CENTER
                            setOnClickListener {
                                recordRecent(emoji)
                                onEmoji(emoji)
                                refresh()
                            }
                        },
                        LayoutParams(cellSize, cellSize),
                    )
                }
            }
        }

    private fun recents(): List<String> {
        val out = mutableListOf<String>()
        runCatching {
            val array = JSONArray(prefs.getString("emoji_recent", null) ?: "[]")
            for (i in 0 until array.length()) out += array.getString(i)
        }
        return out
    }

    private fun recordRecent(emoji: String) {
        val updated = listOf(emoji) + recents().filter { it != emoji }
        val array = JSONArray()
        updated.take(16).forEach { array.put(it) }
        prefs.edit().putString("emoji_recent", array.toString()).apply()
    }

    private fun sheet(context: Context): android.graphics.drawable.GradientDrawable =
        android.graphics.drawable.GradientDrawable().apply {
            // Toolbar-colored sheet: rounded top, square bottom so it reads
            // as a continuous extension of the keyboard below.
            setColor(theme.toolbarBg)
            cornerRadii = floatArrayOf(
                dp(context, 16).toFloat(), dp(context, 16).toFloat(),
                dp(context, 16).toFloat(), dp(context, 16).toFloat(),
                0f, 0f, 0f, 0f,
            )
        }

}
