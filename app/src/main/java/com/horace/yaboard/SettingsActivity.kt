package com.horace.yaboard

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.provider.Settings
import android.view.inputmethod.InputMethodManager
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView

class SettingsActivity : Activity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val d = resources.displayMetrics.density
        val pad = (16 * d).toInt()

        val title = TextView(this).apply {
            text = "YaBoard"
            textSize = 24f
            setPadding(0, 0, 0, pad)
        }
        val steps = TextView(this).apply {
            text = """
                1. Enable YaBoard in system keyboard settings.
                2. Grant microphone for voice input.
                3. Switch keyboard, then tap 粵 on the bottom row to type Jyutping.
            """.trimIndent()
        }

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad, pad, pad)
            addView(title)
            addView(steps, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
            addView(action("Enable keyboard") { startActivity(Intent(Settings.ACTION_INPUT_METHOD_SETTINGS)) })
            addView(action("Grant microphone") {
                requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), 1)
            })
            addView(action("Switch keyboard") {
                (getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager).showInputMethodPicker()
            })
        }
        setContentView(root)
    }

    private fun action(label: String, onClick: () -> Unit): Button =
        Button(this).apply {
            text = label
            setOnClickListener { onClick() }
        }
}
