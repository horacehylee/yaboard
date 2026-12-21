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
import android.content.SharedPreferences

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
        val cjkButton = Button(this).apply {
            text = "Chinese mode: ${cjkLabel(voicePrefs)}"
            setOnClickListener {
                val next = if (voicePrefs.getString("cjk", null) == "QUICK") "CJ3" else "QUICK"
                voicePrefs.edit().putString("cjk", next).apply()
                text = "Chinese mode: ${cjkLabel(voicePrefs)}"
            }
        }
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
        val retentionButton = Button(this).apply {
            text = "Clipboard history: ${voicePrefs.getString("clip_days", "5")} days"
            setOnClickListener {
                val next = when (voicePrefs.getString("clip_days", "5")) {
                    "1" -> "5"
                    "5" -> "30"
                    else -> "1"
                }
                voicePrefs.edit().putString("clip_days", next).apply()
                text = "Clipboard history: $next days"
            }
        }
        val captureButton = Button(this).apply {
            text = "Clipboard capture: ${if (voicePrefs.getBoolean("clip_on", true)) "On" else "Off"}"
            setOnClickListener {
                val next = !voicePrefs.getBoolean("clip_on", true)
                voicePrefs.edit().putBoolean("clip_on", next).apply()
                text = "Clipboard capture: ${if (next) "On" else "Off"}"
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
            addView(cjkButton)
            addView(captureButton)
            addView(retentionButton)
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

    private fun cjkLabel(prefs: SharedPreferences): String =
        if (prefs.getString("cjk", null) == "QUICK") "Quick" else "Cangjie 3"
}
