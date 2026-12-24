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
 * Review screen for the keyboard's self-learning. Tap a row to rename a
 * learned entry, swipe to forget it; deletions offer undo. The blocked mode
 * lists suppressed suggestions instead: tap to restore or switch between
 * "suggest less" and "never suggest".
 */
class LearnedListActivity : AppCompatActivity() {

    companion object {
        const val EXTRA_MODE = "mode"

        const val MODE_WORDS = "words"
        const val MODE_PHRASES = "phrases"
        const val MODE_BLOCKED = "blocked"

        fun intent(context: Context, mode: String): Intent =
            Intent(context, LearnedListActivity::class.java).putExtra(EXTRA_MODE, mode)
    }

    private class Entry(val text: String, val count: Int)

    private val entries = ArrayList<Entry>()
    private val shown = ArrayList<Entry>()
    private lateinit var adapter: Adapter
    private lateinit var emptyView: TextView
    private lateinit var searchInput: EditText
    private var mode = MODE_WORDS

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_learned)
        mode = intent.getStringExtra(EXTRA_MODE) ?: MODE_WORDS
        val toolbar = findViewById<MaterialToolbar>(R.id.toolbar)
        toolbar.setTitle(
            when (mode) {
                MODE_PHRASES -> R.string.learned_title_phrases
                MODE_BLOCKED -> R.string.learned_title_blocked
                else -> R.string.learned_title_words
            },
        )
        toolbar.setNavigationOnClickListener { finish() }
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
        val store = Learned.shared(this)
        val all = when (mode) {
            MODE_PHRASES -> store.allPhrases()
            MODE_BLOCKED -> store.allSuppressed()
            else -> store.allWords()
        }
        entries.clear()
        entries += all.map { Entry(it.first, it.second) }
        applyFilter()
    }

    private fun applyFilter() {
        val query = searchInput.text.toString().trim()
        shown.clear()
        shown += entries.filter { it.text.contains(query, ignoreCase = true) }
        adapter.notifyDataSetChanged()
        emptyView.visibility = if (shown.isEmpty()) View.VISIBLE else View.GONE
        if (entries.isNotEmpty() && shown.isNotEmpty()) return
        if (entries.isEmpty()) {
            emptyView.setText(
                when (mode) {
                    MODE_PHRASES -> R.string.learned_empty_phrases
                    MODE_BLOCKED -> R.string.learned_empty_blocked
                    else -> R.string.learned_empty_words
                },
            )
        } else {
            emptyView.text = "No matches"
        }
    }

    private fun forget(position: Int) {
        val entry = shown[position]
        val store = Learned.shared(this)
        when (mode) {
            MODE_PHRASES -> store.removePhrase(entry.text)
            MODE_BLOCKED -> store.removeSuppressed(entry.text)
            else -> store.removeWord(entry.text)
        }
        shown.removeAt(position)
        adapter.notifyItemRemoved(position)
        Snackbar.make(findViewById(R.id.list), "Removed ${entry.text}", Snackbar.LENGTH_LONG)
            .setAction("Undo") {
                when (mode) {
                    MODE_PHRASES -> store.setPhraseCount(entry.text, entry.count)
                    MODE_BLOCKED -> store.setSuppressed(entry.text, banned = entry.count == Learned.SUPPRESS_BAN)
                    else -> store.setWordCount(entry.text, entry.count)
                }
                reload()
            }
            .show()
    }

    // Blocked rows: tap switches between "suggest less" and "never suggest".
    private fun levelDialog(entry: Entry) {
        val banned = entry.count == Learned.SUPPRESS_BAN
        val options = arrayOf("Restore", if (banned) "Suggest less" else "Never suggest")
        MaterialAlertDialogBuilder(this)
            .setTitle(entry.text)
            .setItems(options) { _, which ->
                val store = Learned.shared(this)
                if (which == 0) store.removeSuppressed(entry.text)
                else store.setSuppressed(entry.text, banned = !banned)
                reload()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun renameDialog(entry: Entry) {
        val input = EditText(this)
        input.setText(entry.text)
        input.setSelection(input.text.length)
        val pad = (24 * resources.displayMetrics.density).toInt()
        val container = LinearLayout(this)
        container.setPadding(pad, pad / 2, pad, 0)
        container.addView(
            input,
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT),
        )
        MaterialAlertDialogBuilder(this)
            .setTitle("Rename")
            .setMessage(if (mode == MODE_WORDS) "The use count moves to the new spelling." else null)
            .setView(container)
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Rename") { _, _ ->
                val text = input.text.toString().trim()
                if (text.isNotEmpty() && text != entry.text) {
                    val store = Learned.shared(this)
                    if (mode == MODE_WORDS) store.renameWord(entry.text, text) else store.renamePhrase(entry.text, text)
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
                    if (position != RecyclerView.NO_POSITION) {
                        when (mode) {
                            MODE_BLOCKED -> levelDialog(shown[position])
                            else -> renameDialog(shown[position])
                        }
                    }
                }
            }
        }

        override fun getItemCount(): Int = shown.size

        override fun onBindViewHolder(holder: Holder, position: Int) {
            val entry = shown[position]
            holder.text.text = entry.text
            holder.count.text = when (mode) {
                MODE_BLOCKED ->
                    if (entry.count == Learned.SUPPRESS_BAN) "never suggested" else "suggested less"
                else ->
                    if (entry.count == 1) "used once" else "used ${entry.count} times"
            }
        }
    }
}
