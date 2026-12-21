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
 * learned entry, swipe to forget it; deletions offer undo.
 */
class LearnedListActivity : AppCompatActivity() {

    companion object {
        const val EXTRA_WORDS = "words"

        fun intent(context: Context, words: Boolean): Intent =
            Intent(context, LearnedListActivity::class.java).putExtra(EXTRA_WORDS, words)
    }

    private class Entry(val text: String, val count: Int)

    private val entries = ArrayList<Entry>()
    private val shown = ArrayList<Entry>()
    private lateinit var adapter: Adapter
    private lateinit var emptyView: TextView
    private lateinit var searchInput: EditText
    private var words = true

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_learned)
        words = intent.getBooleanExtra(EXTRA_WORDS, true)
        val toolbar = findViewById<MaterialToolbar>(R.id.toolbar)
        toolbar.setTitle(if (words) R.string.learned_title_words else R.string.learned_title_phrases)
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
        val all = if (words) store.allWords() else store.allPhrases()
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
            emptyView.setText(if (words) R.string.learned_empty_words else R.string.learned_empty_phrases)
        } else {
            emptyView.text = "No matches"
        }
    }

    private fun forget(position: Int) {
        val entry = shown[position]
        val store = Learned.shared(this)
        if (words) store.removeWord(entry.text) else store.removePhrase(entry.text)
        shown.removeAt(position)
        adapter.notifyItemRemoved(position)
        Snackbar.make(findViewById(R.id.list), "Removed ${entry.text}", Snackbar.LENGTH_LONG)
            .setAction("Undo") {
                if (words) store.setWordCount(entry.text, entry.count) else store.setPhraseCount(entry.text, entry.count)
                reload()
            }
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
            .setMessage(if (words) "The use count moves to the new spelling." else null)
            .setView(container)
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Rename") { _, _ ->
                val text = input.text.toString().trim()
                if (text.isNotEmpty() && text != entry.text) {
                    val store = Learned.shared(this)
                    if (words) store.renameWord(entry.text, text) else store.renamePhrase(entry.text, text)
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
                    if (position != RecyclerView.NO_POSITION) renameDialog(shown[position])
                }
            }
        }

        override fun getItemCount(): Int = shown.size

        override fun onBindViewHolder(holder: Holder, position: Int) {
            val entry = shown[position]
            holder.text.text = entry.text
            holder.count.text = if (entry.count == 1) "used once" else "used ${entry.count} times"
        }
    }
}
