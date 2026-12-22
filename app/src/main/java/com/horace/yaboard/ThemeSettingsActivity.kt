package com.horace.yaboard

import android.content.res.Configuration
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.appbar.MaterialToolbar
import com.google.android.material.R as MaterialR
import com.google.android.material.color.MaterialColors
import com.google.android.material.dialog.MaterialAlertDialogBuilder

// Gboard-style theme picker: preview tiles grouped into custom, presets and
// colors, plus a small dialog that builds a custom theme from a base
// skeleton and an accent swatch.
class ThemeSettingsActivity : AppCompatActivity() {

    private val prefs by lazy { getSharedPreferences("yaboard", MODE_PRIVATE) }

    private sealed interface Row {
        data class Header(val label: String) : Row
        data class Tile(val id: String, val label: String, val palette: KeyboardTheme, val selected: Boolean) : Row
    }

    private var rows: List<Row> = emptyList()
    private lateinit var adapter: Adapter

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_theme_settings)
        findViewById<MaterialToolbar>(R.id.toolbar).setNavigationOnClickListener { finish() }
        adapter = Adapter()
        val list = findViewById<RecyclerView>(R.id.list)
        list.layoutManager = GridLayoutManager(this, 3).apply {
            spanSizeLookup = object : GridLayoutManager.SpanSizeLookup() {
                override fun getSpanSize(position: Int): Int =
                    if (rows.getOrNull(position) is Row.Header) 3 else 1
            }
        }
        list.adapter = adapter
        rebuild()
    }

    private fun isNight(): Boolean =
        (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES

    private fun rebuild() {
        val current = prefs.getString("theme_id", KeyboardThemes.DEFAULT_ID)
        val out = mutableListOf<Row>()
        out += Row.Header("Custom")
        out += Row.Tile("custom_new", "New theme", KeyboardThemes.skeleton(true, KeyboardThemes.DEFAULT_ACCENT), false)
        if (prefs.contains("custom_accent")) {
            out += Row.Tile("custom", "Custom", KeyboardThemes.resolve(prefs, isNight()), current == "custom")
        }
        out += Row.Header("Presets")
        for ((id, label) in KeyboardThemes.presets) {
            out += Row.Tile(id, label, KeyboardThemes.palette(id, isNight()), id == current)
        }
        out += Row.Header("Colors")
        for (color in KeyboardThemes.colors) {
            out += Row.Tile(color.id, color.label, KeyboardThemes.colored(color.hex), color.id == current)
        }
        rows = out
        adapter.notifyDataSetChanged()
    }

    private fun onTile(row: Row.Tile) {
        if (row.id == "custom_new") {
            openEditor()
            return
        }
        prefs.edit().putString("theme_id", row.id).apply()
        rebuild()
    }

    // The custom theme is a base skeleton (light/dark) plus one accent from a
    // curated swatch grid; KeyboardThemes derives every other role from those.
    private fun openEditor() {
        var night = (prefs.getString("custom_base", "dark") ?: "dark") != "light"
        var accent = prefs.getInt("custom_accent", KeyboardThemes.DEFAULT_ACCENT)

        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(24), dp(12), dp(24), 0)
        }
        box.addView(caption("Base"))
        val lightChip = baseChip("Light")
        val darkChip = baseChip("Dark")
        val baseRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        baseRow.addView(
            lightChip,
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                setMargins(0, 0, dp(4), 0)
            },
        )
        baseRow.addView(
            darkChip,
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                setMargins(dp(4), 0, 0, 0)
            },
        )
        box.addView(baseRow)
        box.addView(caption("Accent color"))
        val swatches = mutableListOf<Pair<View, Int>>()
        fun redraw() {
            styleBaseChip(lightChip, !night, accent)
            styleBaseChip(darkChip, night, accent)
            for ((view, color) in swatches) view.background = swatchDrawable(color, color == accent)
        }
        for (chunk in KeyboardThemes.customSwatches.chunked(SWATCH_COLUMNS)) {
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            for (color in chunk) {
                val cell = View(this)
                cell.setOnClickListener { accent = color; redraw() }
                row.addView(cell, LinearLayout.LayoutParams(0, dp(36), 1f).apply {
                    setMargins(dp(4), dp(4), dp(4), dp(4))
                })
                swatches += cell to color
            }
            box.addView(row, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        }
        redraw()

        MaterialAlertDialogBuilder(this)
            .setTitle("Custom theme")
            .setView(box)
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Save") { _, _ ->
                prefs.edit()
                    .putString("theme_id", "custom")
                    .putString("custom_base", if (night) "dark" else "light")
                    .putInt("custom_accent", accent)
                    .apply()
                rebuild()
            }
            .show()
    }

    private fun baseChip(label: String): TextView = TextView(this).apply {
        text = label
        gravity = Gravity.CENTER
        textSize = 14f
        setPadding(dp(12), dp(10), dp(12), dp(10))
    }

    private fun styleBaseChip(chip: TextView, selected: Boolean, accent: Int) {
        val theme = KeyboardThemes.skeleton(isNight(), accent)
        chip.background = PanelUi.pill(this, if (selected) accent else theme.pressed)
        chip.setTextColor(if (selected) KeyboardThemes.onAccentFor(accent) else theme.hint)
    }

    private fun swatchDrawable(color: Int, selected: Boolean): GradientDrawable =
        GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(color)
            if (selected) setStroke(dp(3), 0xFFFFFFFF.toInt())
        }

    private fun caption(text: String): TextView = TextView(this).apply {
        this.text = text
        textSize = 14f
        setTypeface(typeface, Typeface.BOLD)
        setPadding(0, dp(16), 0, dp(8))
    }

    // Gboard-style preview: background fill, space-bar pill, accent dot, and
    // a check chip when selected. The "+" tile opens the custom editor.
    private fun renderTile(frame: FrameLayout, row: Row.Tile) {
        frame.removeAllViews()
        if (row.id == "custom_new") {
            frame.background = GradientDrawable().apply {
                setColor(KeyboardThemes.skeleton(true, KeyboardThemes.DEFAULT_ACCENT).bg)
                cornerRadius = dp(20).toFloat()
            }
            val plus = TextView(this).apply {
                text = "+"
                textSize = 40f
                gravity = Gravity.CENTER
                setTextColor(KeyboardThemes.DEFAULT_ACCENT)
            }
            frame.addView(
                plus,
                FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT,
                ),
            )
        } else {
            val theme = row.palette
            frame.background = GradientDrawable().apply {
                setColor(theme.bg)
                cornerRadius = dp(20).toFloat()
                if (row.selected) setStroke(dp(2), theme.accentText)
            }
            val bar = View(this).apply { background = PanelUi.pill(this@ThemeSettingsActivity, theme.pill) }
            frame.addView(
                bar,
                FrameLayout.LayoutParams(dp(44), dp(10), Gravity.BOTTOM or Gravity.START).apply {
                    setMargins(dp(12), 0, 0, dp(12))
                },
            )
            val dot = View(this).apply {
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(theme.accent)
                }
            }
            frame.addView(
                dot,
                FrameLayout.LayoutParams(dp(12), dp(12), Gravity.BOTTOM or Gravity.END).apply {
                    setMargins(0, 0, dp(12), dp(12))
                },
            )
            if (row.selected) {
                val check = TextView(this).apply {
                    text = "✓"
                    textSize = 15f
                    gravity = Gravity.CENTER
                    setTypeface(typeface, Typeface.BOLD)
                    setTextColor(theme.onAccent)
                    background = GradientDrawable().apply {
                        shape = GradientDrawable.OVAL
                        setColor(theme.accent)
                    }
                }
                frame.addView(check, FrameLayout.LayoutParams(dp(32), dp(32), Gravity.CENTER))
            }
        }
        frame.contentDescription = row.label
        frame.setOnClickListener { onTile(row) }
    }

    private fun headerView(): TextView = TextView(this).apply {
        textSize = 14f
        setTypeface(typeface, Typeface.BOLD)
        setTextColor(MaterialColors.getColor(this, MaterialR.attr.colorOnSurfaceVariant))
        setPadding(dp(4), dp(20), dp(4), dp(8))
    }

    private fun dp(value: Int): Int = PanelUi.dp(this, value)

    private inner class Adapter : RecyclerView.Adapter<Adapter.Holder>() {
        override fun getItemCount(): Int = rows.size

        override fun getItemViewType(position: Int): Int =
            if (rows[position] is Row.Header) TYPE_HEADER else TYPE_TILE

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder {
            val view = if (viewType == TYPE_HEADER) {
                headerView()
            } else {
                FrameLayout(this@ThemeSettingsActivity).also { frame ->
                    frame.layoutParams = RecyclerView.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        dp(96),
                    ).apply { setMargins(dp(4), dp(6), dp(4), dp(6)) }
                }
            }
            return Holder(view)
        }

        override fun onBindViewHolder(holder: Holder, position: Int) {
            when (val row = rows[position]) {
                is Row.Header -> (holder.itemView as TextView).text = row.label
                is Row.Tile -> renderTile(holder.itemView as FrameLayout, row)
            }
        }

        inner class Holder(itemView: View) : RecyclerView.ViewHolder(itemView)
    }

    private companion object {
        const val TYPE_HEADER = 0
        const val TYPE_TILE = 1
        const val SWATCH_COLUMNS = 6
    }
}
