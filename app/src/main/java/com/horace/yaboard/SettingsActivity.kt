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
import android.widget.Toast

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

        val voiceStatus = TextView(this).apply { setPadding(0, pad, 0, pad) }
        val voicePrefs = getSharedPreferences("yaboard", MODE_PRIVATE)
        val cleanupButton = Button(this).apply {
            text = "Voice cleanup: ${VoiceCleanup.mode(voicePrefs).label}"
            setOnClickListener {
                val next = when (VoiceCleanup.mode(voicePrefs)) {
                    VoiceCleanupMode.OFF -> VoiceCleanupMode.CONSERVATIVE
                    VoiceCleanupMode.CONSERVATIVE -> VoiceCleanupMode.AGGRESSIVE
                    VoiceCleanupMode.AGGRESSIVE -> VoiceCleanupMode.OFF
                }
                voicePrefs.edit().putString("voice_cleanup", next.stored).apply()
                text = "Voice cleanup: ${next.label}"
            }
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
            addView(action("Download Cantonese voice model") {
                downloadVoice(VoiceMode.CANTONESE, voiceStatus)
            })
            addView(action("Download English voice model") {
                downloadVoice(VoiceMode.ENGLISH, voiceStatus)
            })
            addView(cleanupButton)
            addView(action("Switch keyboard") {
                (getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager).showInputMethodPicker()
            })
            addView(voiceStatus)
        }
        setContentView(root)
    }

    private fun downloadVoice(mode: VoiceMode, status: TextView) {
        val downloader = ModelDownloader(this)
        if (downloader.isReady(mode)) {
            status.text = "Model already downloaded."
            return
        }
        status.text = "Downloading ${if (mode == VoiceMode.CANTONESE) "Cantonese" else "English"} model…"
        Thread {
            try {
                downloader.download(mode) { done, total ->
                    if (total > 0) {
                        runOnUiThread {
                            status.text = "Downloading %.1f / %.1f MB".format(done / 1048576.0, total / 1048576.0)
                        }
                    }
                }
                runOnUiThread { status.text = "Model downloaded." }
            } catch (error: Exception) {
                runOnUiThread {
                    status.text = "Download failed: ${error.message}"
                    Toast.makeText(this, status.text, Toast.LENGTH_LONG).show()
                }
            }
        }.start()
    }

    private fun action(label: String, onClick: () -> Unit): Button =
        Button(this).apply {
            text = label
            setOnClickListener { onClick() }
        }
}
