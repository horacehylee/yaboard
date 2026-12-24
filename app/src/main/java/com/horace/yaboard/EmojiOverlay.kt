package com.horace.yaboard

import android.content.Context
import android.content.SharedPreferences
import android.view.Gravity
import android.view.View
import android.util.TypedValue
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.horace.yaboard.PanelUi.dp
import org.json.JSONArray
import org.json.JSONObject

// Emoji sheet that takes the language keyboard's slot: the toolbar bar on
// top keeps the keyboard strip's exact geometry, then recents, category
// chips and a scrollable grid. No search: the sheet has no keyboard under
// it, and recents plus categories cover lookup. Recents rank by use count
// and re-sort only when the sheet opens, so the strip never reflows while
// you are tapping.
class EmojiOverlay(
    context: Context,
    private val theme: KeyboardTheme,
    private val prefs: SharedPreferences,
    private val onEmoji: (String) -> Unit,
    private val onToolbar: (ToolbarAction) -> Unit,
) : LinearLayout(context) {

    private val column = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
    private val scroll = ScrollView(context)
    private val recentRow = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }
    private val recentStrip = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        visibility = View.GONE
    }
    private val chipsRow = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }
    private var category: String? = null
    private var cellSize = 0
    // The content wrapper owns the sheet's side padding; the cell width
    // must subtract it or the 8th column overflows past the edge.
    private val contentPad = dp(context, 10)
    // The grid's vertical scrollbar overlays this much of the right edge,
    // so the cells inset by it: full rows end before the scrollbar zone and
    // partial rows left-pack from the same left edge, keeping the block
    // aligned and the scrollbar never covering a glyph.
    private val scrollbarWidth = run {
        val value = TypedValue()
        context.theme.resolveAttribute(android.R.attr.scrollbarSize, value, true)
        TypedValue.complexToDimensionPixelSize(value.data, context.resources.displayMetrics)
    }

    init {
        orientation = LinearLayout.VERTICAL
        // Keyboard-body color like KeyboardView's surface: the toolbar band
        // on top reads identical to the keyboard strip, and the system
        // rounds the IME window corners for both.
        setBackgroundColor(theme.bg)
        addView(
            PanelUi.sheetToolbar(context, theme, ToolbarAction.EMOJI, onToolbar),
            LayoutParams(LayoutParams.MATCH_PARENT, dp(context, 48)),
        )
        // The content keeps the sheet padding the toolbar band no longer has.
        val content = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(contentPad, dp(context, 8), contentPad, 0)
        }
        recentStrip.addView(label("Recent"))
        recentStrip.addView(HorizontalScrollView(context).apply {
            isHorizontalScrollBarEnabled = false
            addView(recentRow)
        }, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        content.addView(recentStrip)
        content.addView(HorizontalScrollView(context).apply {
            isHorizontalScrollBarEnabled = false
            addView(chipsRow)
        })
        scroll.addView(column)
        // Dead zone above the sheet's bottom edge: a half-scrolled row never
        // touches the bar above it.
        scroll.clipToPadding = true
        scroll.setPadding(0, 0, 0, dp(context, 6))
        column.setPadding(0, 0, 0, dp(context, 6))
        // Grid area absorbs the sheet height so the bar always sits flush
        // at the top of the keyboard slot.
        content.addView(scroll, LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f))
        addView(content, LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f))
        refresh()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        val measured = (w - paddingLeft - paddingRight - 2 * contentPad - scrollbarWidth) / 8
        if (measured > 0 && measured != cellSize) {
            cellSize = measured
            refresh()
        }
    }

    /** Reopening clears the category so the sheet starts at All. */
    fun reset() {
        category = null
        refresh()
    }

    /** Full rebuild: open, category change or emoji tap. */
    fun refresh() {
        buildChips()
        buildRecent()
        rebuildResults()
    }

    private fun rebuildResults() {
        column.removeAllViews()
        val emojis = when (val name = category) {
            null -> Emoji.categories.flatMap { (_, entries) -> entries.map { it.emoji } }
            else -> Emoji.categories.firstOrNull { it.first == name }?.second?.map { it.emoji } ?: emptyList()
        }
        if (emojis.isEmpty()) column.addView(label("No matches")) else grid(emojis).forEach { column.addView(it) }
    }

    private fun buildChips() {
        chipsRow.removeAllViews()
        chip("All", category == null) { toggleCategory(null) }
        for ((name, _) in Emoji.categories) {
            chip(name, category == name) { toggleCategory(name) }
        }
    }

    private fun toggleCategory(name: String?) {
        category = if (category == name) null else name
        refresh()
    }

    private fun buildRecent() {
        val recents = recents()
        recentStrip.visibility = View.VISIBLE
        recentRow.removeAllViews()
        // Same cell metrics as the grid: matching padding, tap target and
        // glyph size, so recents read as one more grid row.
        val cell = if (cellSize > 0) cellSize else dp(context, 44)
        for (emoji in recents) {
            recentRow.addView(
                TextView(context).apply {
                    text = emoji
                    textSize = 26f
                    gravity = Gravity.CENTER
                    setOnClickListener {
                        recordRecent(emoji)
                        onEmoji(emoji)
                    }
                },
                LayoutParams(cell, cell),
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
                            }
                        },
                        LayoutParams(cellSize, cellSize),
                    )
                }
            }
        }

    // Counts live under "emoji_freq" as [{"e":emoji,"c":count},...]; the old
    // move-to-front MRU array seeds the counts once at 1, in its own order.
    private fun loadUses(): List<EmojiUse> {
        prefs.getString("emoji_freq", null)?.let { json ->
            val out = mutableListOf<EmojiUse>()
            runCatching {
                val array = JSONArray(json)
                for (i in 0 until array.length()) {
                    val o = array.getJSONObject(i)
                    out += EmojiUse(o.getString("e"), o.getInt("c"))
                }
            }
            return out
        }
        val legacy = mutableListOf<String>()
        runCatching {
            val array = JSONArray(prefs.getString("emoji_recent", null) ?: "[]")
            for (i in 0 until array.length()) legacy += array.getString(i)
        }
        return legacy.map { EmojiUse(it, 1) }
    }

    private fun recents(): List<String> = loadUses().map { it.emoji }

    private fun recordRecent(emoji: String) {
        val updated = recordEmojiUse(loadUses(), emoji)
        val array = JSONArray()
        updated.forEach { array.put(JSONObject().put("e", it.emoji).put("c", it.count)) }
        prefs.edit().putString("emoji_freq", array.toString()).apply()
    }

}
