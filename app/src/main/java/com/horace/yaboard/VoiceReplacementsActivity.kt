package com.horace.yaboard

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.recyclerview.widget.ItemTouchHelper
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.appbar.MaterialToolbar
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.snackbar.Snackbar

/**
 * Editor for voice word swaps (e.g. 喺→係, 啲→d, or a mis-heard English
 * name). Tap a row to edit either side, swipe to remove it, plus action
 * adds a rule. The shared store hands edits to a running keyboard at once.
 */
class VoiceReplacementsActivity : AppCompatActivity() {

    companion object {
        fun intent(context: Context): Intent =
            Intent(context, VoiceReplacementsActivity::class.java)
    }

    private class Entry(val from: String, val to: String)

    private val entries = ArrayList<Entry>()
    private val shown = ArrayList<Entry>()
    private lateinit var adapter: Adapter
    private lateinit var emptyView: TextView
    private lateinit var searchInput: EditText

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_learned)
        val toolbar = findViewById<MaterialToolbar>(R.id.toolbar)
        toolbar.setTitle(R.string.replacements_title)
        toolbar.setNavigationOnClickListener { finish() }
        toolbar.inflateMenu(R.menu.menu_replacements)
        toolbar.setOnMenuItemClickListener { item ->
            if (item.itemId == R.id.action_add) {
                editDialog(null)
                true
            } else {
                false
            }
        }
        emptyView = findViewById(R.id.empty_view)
        searchInput = findViewById(R.id.search_input)
        searchInput.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) = Unit
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) = Unit
            override fun afterTextChanged(s: Editable?) = applyFilter()
        })
        val list = findViewById<RecyclerView>(R.id.list)
        adapter = Adapter()
        list.layoutManager = LinearLayoutManager(this)
        list.adapter = adapter
        ItemTouchHelper(object : ItemTouchHelper.SimpleCallback(0, ItemTouchHelper.LEFT or ItemTouchHelper.RIGHT) {
            override fun onMove(
                recyclerView: RecyclerView,
                viewHolder: RecyclerView.ViewHolder,
                target: RecyclerView.ViewHolder,
            ): Boolean = false

            override fun onSwiped(viewHolder: RecyclerView.ViewHolder, direction: Int) {
                val position = viewHolder.bindingAdapterPosition
                if (position != RecyclerView.NO_POSITION) forget(position)
            }
        }).attachToRecyclerView(list)
        reload()
    }

    private fun reload() {
        entries.clear()
        entries += VoiceReplacements.shared(this).all().map { Entry(it.first, it.second) }
        applyFilter()
    }

    private fun applyFilter() {
        val query = searchInput.text.toString().trim()
        shown.clear()
        shown += entries.filter { it.from.contains(query, true) || it.to.contains(query, true) }
        adapter.notifyDataSetChanged()
        emptyView.visibility = if (shown.isEmpty()) View.VISIBLE else View.GONE
        if (entries.isNotEmpty() && shown.isNotEmpty()) return
        if (entries.isEmpty()) {
            emptyView.setText(R.string.replacements_empty)
        } else {
            emptyView.text = "No matches"
        }
    }

    private fun forget(position: Int) {
        val entry = shown[position]
        VoiceReplacements.shared(this).remove(entry.from)
        shown.removeAt(position)
        adapter.notifyItemRemoved(position)
        Snackbar.make(findViewById(R.id.list), "Removed ${entry.from}", Snackbar.LENGTH_LONG)
            .setAction("Undo") {
                VoiceReplacements.shared(this).set(entry.from, entry.to)
                reload()
            }
            .show()
    }

    private fun editDialog(entry: Entry?) {
        val pad = (24 * resources.displayMetrics.density).toInt()
        val fromInput = EditText(this).apply {
            hint = "Recognized word"
            setText(entry?.from ?: "")
        }
        val toInput = EditText(this).apply {
            hint = "Preferred spelling"
            setText(entry?.to ?: "")
        }
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad / 2, pad, 0)
            addView(fromInput, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
            addView(toInput, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        }
        MaterialAlertDialogBuilder(this)
            .setTitle(if (entry == null) "Add replacement" else "Edit replacement")
            .setView(container)
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Save") { _, _ ->
                val from = fromInput.text.toString().trim()
                val to = toInput.text.toString().trim()
                if (from.isNotEmpty() && to.isNotEmpty()) {
                    val store = VoiceReplacements.shared(this)
                    if (entry != null && from != entry.from) store.remove(entry.from)
                    store.set(from, to)
                    reload()
                }
            }
            .show()
    }

    // Nested (not inner): Kotlin forbids class declarations inside inner classes.
    private class Holder(view: View) : RecyclerView.ViewHolder(view) {
        val text: TextView = view.findViewById(R.id.entry_text)
        val count: TextView = view.findViewById(R.id.entry_count)
    }

    private inner class Adapter : RecyclerView.Adapter<Holder>() {

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder {
            val view = LayoutInflater.from(parent.context).inflate(R.layout.item_learned, parent, false)
            return Holder(view).also { holder ->
                view.setOnClickListener {
                    val position = holder.bindingAdapterPosition
                    if (position != RecyclerView.NO_POSITION) editDialog(shown[position])
                }
            }
        }

        override fun getItemCount(): Int = shown.size

        override fun onBindViewHolder(holder: Holder, position: Int) {
            val entry = shown[position]
            holder.text.text = entry.from
            holder.count.text = getString(R.string.replacements_arrow, entry.to)
        }
    }
}
