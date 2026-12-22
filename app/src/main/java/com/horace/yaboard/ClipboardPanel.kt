package com.horace.yaboard

import android.content.Context
import android.content.SharedPreferences
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

// Gboard-style clipboard sheet: header with on/off toggle, Pinned and Recent
// sections, and a search pill pinned to the bottom. The keyboard below types
// into the pill; tap a row to paste, pin or delete with the row buttons.
class ClipboardPanel(
    context: Context,
    private val theme: KeyboardTheme,
    private val store: ClipboardStore,
    private val prefs: SharedPreferences,
    private val onPaste: (String) -> Unit,
) : LinearLayout(context) {

    private val column = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
    private val contentScroll = ScrollView(context)
    private val searchPill = TextView(context).apply {
        textSize = 15f
        setTextColor(theme.hint)
        gravity = Gravity.CENTER_VERTICAL
        background = PanelUi.pill(context, theme.pill)
        setPadding(PanelUi.dp(context, 12), PanelUi.dp(context, 6), PanelUi.dp(context, 12), PanelUi.dp(context, 6))
    }
    private var query = ""
    // One store read per sheet open; keystrokes filter the cached list.
    private var cachedItems: List<ClipItem>? = null

    init {
        orientation = LinearLayout.VERTICAL
        // Rounded-top sheet in the toolbar color, flush above the keyboard.
        background = android.graphics.drawable.GradientDrawable().apply {
            setColor(theme.toolbarBg)
            cornerRadii = floatArrayOf(
                PanelUi.dp(context, 16).toFloat(), PanelUi.dp(context, 16).toFloat(),
                PanelUi.dp(context, 16).toFloat(), PanelUi.dp(context, 16).toFloat(),
                0f, 0f, 0f, 0f,
            )
        }
        val pad = PanelUi.dp(context, 10)
        setPadding(pad, pad, pad, PanelUi.dp(context, 6))
        searchPill.setCompoundDrawablesRelativeWithIntrinsicBounds(PanelUi.drawable(context, R.drawable.ic_search, theme.hint, 18), null, null, null)
        searchPill.compoundDrawablePadding = PanelUi.dp(context, 8)
        contentScroll.addView(column)
        // Dead zone above the search pill: a half-scrolled row never touches it.
        contentScroll.clipToPadding = true
        contentScroll.setPadding(0, 0, 0, PanelUi.dp(context, 6))
        column.setPadding(0, 0, 0, PanelUi.dp(context, 6))
        addView(contentScroll, LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f))
        addView(searchRow())
        refresh()
    }

    fun typeChar(c: String) {
        query += c
        refresh()
    }

    fun backspace() {
        if (query.isNotEmpty()) query = query.dropLast(1)
        refresh()
    }

    /** Re-reads the store, then redraws. Copy and edit paths call this. */
    fun reload() {
        cachedItems = null
        refresh()
    }

    fun reset() {
        query = ""
        cachedItems = null
        refresh()
    }

    fun refresh() {
        searchPill.text = if (query.isEmpty()) "Search clipboard" else query
        column.removeAllViews()

        if (!prefs.getBoolean("clip_on", true)) {
            column.addView(label("Clipboard history is off."))
            return
        }

        val base = cachedItems ?: store.load().also { cachedItems = it }
        val items = base.filter { it.text.lowercase().contains(query.lowercase()) }
        if (query.isNotEmpty() && items.isEmpty()) {
            column.addView(label("No matches"))
            return
        }

        val pinned = items.filter { it.pinned }
        val recent = items.filter { !it.pinned }
        if (pinned.isNotEmpty()) {
            column.addView(label("Pinned"))
            pinned.forEach { column.addView(row(it)) }
        }
        if (recent.isNotEmpty()) {
            column.addView(label("Recent"))
            recent.forEach { column.addView(row(it)) }
        }
        if (items.isEmpty()) {
            column.addView(label("Copy text while typing and it shows up here."))
        }
    }

    private fun label(value: String): TextView = text(value, theme.hint, 14f).apply {
        setPadding(0, PanelUi.dp(context, 10), 0, PanelUi.dp(context, 4))
    }

    private fun row(item: ClipItem): View {
        val row = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        background = PanelUi.pill(context, theme.pill)
            setPadding(PanelUi.dp(context, 12), PanelUi.dp(context, 6), PanelUi.dp(context, 4), PanelUi.dp(context, 6))
        }
        row.addView(text(item.text, theme.text, 16f).apply {
            maxLines = 3
            ellipsize = TextUtils.TruncateAt.END
            setOnClickListener { onPaste(item.text) }
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        })
        row.addActionIcon(R.drawable.ic_pin, if (item.pinned) theme.accent else theme.hint) {
            store.setPinned(item.text, !item.pinned)
            reload()
        }
        row.addActionIcon(R.drawable.ic_close, theme.hint) {
            store.delete(item.text)
            reload()
        }
        val wrap = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        wrap.addView(
            row,
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
                .apply { topMargin = PanelUi.dp(context, 4) },
        )
        return wrap
    }

    private fun searchRow(): View {
        val row = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL }
        searchPill.layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        row.addView(searchPill)
        row.addView(PanelUi.icon(context, R.drawable.ic_close, theme.hint).apply {
            setPadding(PanelUi.dp(context, 12), PanelUi.dp(context, 6), PanelUi.dp(context, 4), PanelUi.dp(context, 6))
            setOnClickListener { reset() }
        })
        return row
    }

    private fun text(value: String, color: Int, size: Float): TextView =
        TextView(context).apply {
            this.text = value
            setTextColor(color)
            textSize = size
        }

    private fun LinearLayout.addActionIcon(res: Int, color: Int, onClick: () -> Unit) {
        addView(
            PanelUi.icon(context, res, color).apply {
                setPadding(PanelUi.dp(context, 10), PanelUi.dp(context, 4), PanelUi.dp(context, 10), PanelUi.dp(context, 4))
                setOnClickListener { onClick() }
            },
        )
    }
}
