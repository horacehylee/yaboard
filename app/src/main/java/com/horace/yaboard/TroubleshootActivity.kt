package com.horace.yaboard

import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import com.google.android.material.appbar.MaterialToolbar
import com.google.android.material.button.MaterialButton
import com.google.android.material.button.MaterialButtonToggleGroup
import java.util.concurrent.Executors

/**
 * Settings screen that replays the keyboard's suggestion pipeline for a
 * typed query and applies the offered fixes in place: restore a hidden
 * word, teach a missing one, retype the right code, or switch the Chinese
 * mode. Engines load on the worker; the IME keeps its own instances.
 */
class TroubleshootActivity : AppCompatActivity() {

    private lateinit var modeGroup: MaterialButtonToggleGroup
    private lateinit var queryInput: EditText
    private lateinit var targetInput: EditText
    private lateinit var resultView: LinearLayout

    private val worker = Executors.newSingleThreadExecutor()
    private val mainHandler = android.os.Handler(android.os.Looper.getMainLooper())
    private val learned by lazy { Learned.shared(this) }
    private var troubleshooter: Troubleshooter? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_troubleshoot)
        val toolbar = findViewById<MaterialToolbar>(R.id.toolbar)
        toolbar.setNavigationOnClickListener { finish() }

        modeGroup = findViewById(R.id.mode_group)
        queryInput = findViewById(R.id.query_input)
        targetInput = findViewById(R.id.target_input)
        resultView = findViewById(R.id.result)
        findViewById<Button>(R.id.diagnose).setOnClickListener { diagnose() }
    }

    private fun mode(): Troubleshooter.Mode = when (modeGroup.checkedButtonId) {
        R.id.mode_en -> Troubleshooter.Mode.EN
        R.id.mode_quick -> Troubleshooter.Mode.QUICK
        else -> Troubleshooter.Mode.CANGJIE
    }

    private fun diagnose() {
        val query = queryInput.text.toString()
        val target = targetInput.text.toString()
        worker.execute {
            val ts = troubleshooter ?: buildTroubleshooter().also { troubleshooter = it }
            val d = ts.diagnose(mode(), query, target)
            mainHandler.post { show(d) }
        }
    }

    private fun buildTroubleshooter(): Troubleshooter = Troubleshooter(
        chars = PrefixEngine(this, "cangjie3.tsv", typoTolerance = true),
        quick = PrefixEngine(this, "quick3.tsv"),
        english = PrefixEngine(this, "english.tsv", typoTolerance = true),
        phrases = listOf(
            PrefixEngine(this, "cangjie3-phrases.tsv"),
            PrefixEngine(this, "cangjie3-cantonese.tsv"),
        ),
        bigrams = PrefixEngine(this, "cangjie3-bigrams.tsv"),
        learned = learned,
    )

    private fun show(d: Troubleshooter.Diagnosis) {
        resultView.removeAllViews()
        resultView.addView(banner(d))
        if (d.strip.isNotEmpty()) {
            resultView.addView(caption("Suggestion strip, as the keyboard shows it"))
            resultView.addView(stripRow(d))
        }
        for ((name, value) in d.rows) {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(0, dp(12), 0, dp(12))
            }
            row.addView(label(name, 14f, bold = true, color = attr(android.R.attr.textColorPrimary)))
            row.addView(label(value, 14f, color = attr(android.R.attr.textColorSecondary)))
            resultView.addView(row)
        }
        if (d.fixes.isNotEmpty()) {
            resultView.addView(caption("Fix it here"))
            for (fix in d.fixes) {
                val b = MaterialButton(this, null, android.R.attr.borderlessButtonStyle)
                b.text = fix.label
                b.isAllCaps = false
                b.setOnClickListener { apply(fix) }
                resultView.addView(b)
            }
        }
    }

    private fun banner(d: Troubleshooter.Diagnosis): View {
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(14), dp(16), dp(14))
            setBackgroundColor(colorFor(d.tone))
        }
        card.addView(label(d.title, 18f, bold = true, color = attr(android.R.attr.textColorPrimary)))
        card.addView(label(d.body, 14f, topPad = dp(4), color = attr(android.R.attr.textColorPrimary)))
        return card
    }

    private fun stripRow(d: Troubleshooter.Diagnosis): View {
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        for (item in d.strip) {
            val chip = TextView(this).apply {
                text = if (item.score.isEmpty()) item.word else "${item.word}  ${item.score}"
                textSize = 16f
                val pad = dp(12)
                setPadding(pad, dp(8), pad, dp(8))
                gravity = Gravity.CENTER
                if (item.top) {
                    setTypeface(typeface, android.graphics.Typeface.BOLD)
                }
            }
            row.addView(chip)
        }
        return row
    }

    private fun apply(fix: Troubleshooter.Fix) {
        when (fix.kind) {
            Troubleshooter.FixKind.RESTORE -> {
                learned.removeSuppressed(fix.code)
                toast("Restored ${fix.code}")
                diagnose()
            }
            Troubleshooter.FixKind.TEACH -> {
                learned.learnWord(fix.code)
                toast("Taught “${fix.code}”")
                diagnose()
            }
            Troubleshooter.FixKind.RETYPE -> {
                queryInput.setText(fix.code)
                diagnose()
            }
            Troubleshooter.FixKind.SETMODE -> {
                getSharedPreferences("yaboard", MODE_PRIVATE).edit().putString("cjk", fix.cjkMode).apply()
                toast("Chinese mode set; the keyboard picks it up next time it opens")
            }
        }
    }

    private fun toast(text: String) = Toast.makeText(this, text, Toast.LENGTH_SHORT).show()

    private fun caption(text: String): View =
        label(text, 13f, topPad = dp(16), color = attr(android.R.attr.textColorSecondary))

    private fun label(text: String, size: Float, bold: Boolean = false, topPad: Int = 0, color: Int): TextView =
        TextView(this).apply {
            setText(text)
            textSize = size
            if (bold) setTypeface(typeface, android.graphics.Typeface.BOLD)
            if (topPad > 0) setPadding(0, topPad, 0, 0)
            setTextColor(color)
        }

    private fun colorFor(tone: Troubleshooter.Tone): Int = when (tone) {
        Troubleshooter.Tone.GOOD -> 0x1A2E7D32
        Troubleshooter.Tone.WARN -> 0x1AB45309
        Troubleshooter.Tone.BAD -> 0x1AB3261E
    }

    private fun attr(resId: Int): Int =
        androidx.core.content.ContextCompat.getColor(this, android.util.TypedValue().let {
            theme.resolveAttribute(resId, it, true)
            it.resourceId
        })

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()
}
