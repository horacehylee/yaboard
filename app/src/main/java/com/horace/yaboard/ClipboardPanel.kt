package com.horace.yaboard

import android.content.Context
import android.content.SharedPreferences
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

// Clipboard sheet that takes the language keyboard's slot: the toolbar bar
// on top keeps the keyboard strip's geometry, then an on/off toggle and
// Pinned and Recent rows. Tap a row to paste; pin or delete from the row
// buttons. No search: history is capped at 50 items and pinned items are
// the fast path.
class ClipboardPanel(
    context: Context,
    private val theme: KeyboardTheme,
    private val store: ClipboardStore,
    private val prefs: SharedPreferences,
    private val onPaste: (String) -> Unit,
    private val onToolbar: (ToolbarAction) -> Unit,
) : LinearLayout(context) {

    private val column = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
    private val contentScroll = ScrollView(context)
    // One store read per sheet open.
    private var cachedItems: List<ClipItem>? = null

    init {
        orientation = LinearLayout.VERTICAL
        // Keyboard-body color: the toolbar band on top reads identical to
        // the keyboard strip, and the system rounds the IME window corners
        // for both.
        setBackgroundColor(theme.bg)
        addView(
            PanelUi.sheetToolbar(context, theme, ToolbarAction.CLIPBOARD, onToolbar),
            LayoutParams(LayoutParams.MATCH_PARENT, PanelUi.dp(context, 48)),
        )
        // The content keeps the sheet padding the toolbar band no longer has.
        val content = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(PanelUi.dp(context, 10), PanelUi.dp(context, 8), PanelUi.dp(context, 10), 0)
        }
        contentScroll.addView(column)
        // Dead zone above the sheet's bottom edge: a half-scrolled row never
        // touches the bar above it.
        contentScroll.clipToPadding = true
        contentScroll.setPadding(0, 0, 0, PanelUi.dp(context, 6))
        column.setPadding(0, 0, 0, PanelUi.dp(context, 6))
        content.addView(contentScroll, LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f))
        addView(content, LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f))
        refresh()
    }

    /** Re-reads the store, then redraws. Copy and edit paths call this. */
    fun reload() {
        cachedItems = null
        refresh()
    }

    fun refresh() {
        column.removeAllViews()

        if (!prefs.getBoolean("clip_on", true)) {
            column.addView(label("Clipboard history is off."))
            return
        }

        val items = cachedItems ?: store.load().also { cachedItems = it }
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
