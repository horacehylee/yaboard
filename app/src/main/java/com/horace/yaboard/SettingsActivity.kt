package com.horace.yaboard

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.provider.Settings
import android.view.View
import android.view.inputmethod.InputMethodManager
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.preference.Preference
import androidx.preference.PreferenceFragmentCompat
import com.google.android.material.button.MaterialButton
import com.google.android.material.card.MaterialCardView
import com.google.android.material.dialog.MaterialAlertDialogBuilder

class SettingsActivity : AppCompatActivity() {

    private lateinit var setupCard: MaterialCardView
    private lateinit var setupText: TextView
    private lateinit var setupButton: MaterialButton

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_settings)
        if (savedInstanceState == null) {
            supportFragmentManager.beginTransaction()
                .replace(R.id.settings_container, SettingsFragment())
                .commit()
        }
        setupCard = findViewById(R.id.setup_card)
        setupText = findViewById(R.id.setup_text)
        setupButton = findViewById(R.id.setup_button)
        setupButton.setOnClickListener {
            if (!keyboardEnabled()) {
                startActivity(Intent(Settings.ACTION_INPUT_METHOD_SETTINGS))
            } else {
                requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), 1)
            }
        }
    }

    override fun onResume() {
        super.onResume()
        refreshSetupCard()
    }

    private fun keyboardEnabled(): Boolean =
        (getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager)
            .enabledInputMethodList.any { it.packageName == packageName }

    private fun micGranted(): Boolean =
        ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED

    // Status-driven setup: the card lists only the missing step and hides
    // itself once the keyboard is on and the microphone granted.
    private fun refreshSetupCard() {
        val keyboard = keyboardEnabled()
        val mic = micGranted()
        if (keyboard && mic) {
            setupCard.visibility = View.GONE
            return
        }
        setupCard.visibility = View.VISIBLE
        setupText.text = if (!keyboard) {
            "YaBoard is not turned on yet. Enable it in system keyboard settings to start typing."
        } else {
            "Voice input needs microphone access."
        }
        setupButton.text = if (!keyboard) "Open keyboard settings" else "Grant microphone"
    }

    class SettingsFragment : PreferenceFragmentCompat() {

        private val downloading = HashSet<VoiceMode>()

        override fun onCreatePreferences(savedInstanceState: Bundle?, rootKey: String?) {
            // The IME reads its settings from the "yaboard" prefs file; keep that name.
            preferenceManager.sharedPreferencesName = "yaboard"
            setPreferencesFromResource(R.xml.preferences, rootKey)
            // Rows without icons must not reserve invisible icon space; that
            // phantom indent is the "everything drifted right" tell.
            walk(preferenceScreen) { preference -> preference.isIconSpaceReserved = false }
            try {
                findPreference<Preference>("version")?.summary =
                    requireContext().packageManager.getPackageInfo(requireContext().packageName, 0).versionName
            } catch (_: PackageManager.NameNotFoundException) {
            }
            // A destructive row should read as destructive before the dialog appears.
            // setTitle drops the assignment when TextUtils.equals sees the
            // same content, so null the title out first or the color span
            // never lands.
            val clearRow = findPreference<Preference>("clear_learned")
            val spanned = android.text.SpannableString("Clear learned data")
            spanned.setSpan(
                android.text.style.ForegroundColorSpan(
                    androidx.core.content.ContextCompat.getColor(requireContext(), R.color.yb_error),
                ),
                0,
                spanned.length,
                android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE,
            )
            clearRow?.title = null
            clearRow?.title = spanned

            findPreference<Preference>("mic")?.setOnPreferenceClickListener {
                requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), 1)
                true
            }
            findPreference<Preference>("theme")?.setOnPreferenceClickListener {
                startActivity(Intent(requireContext(), ThemeSettingsActivity::class.java))
                true
            }
            findPreference<Preference>("switch_keyboard")?.setOnPreferenceClickListener {
                (requireContext().getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager)
                    .showInputMethodPicker()
                true
            }
            findPreference<Preference>("voice_model_cantonese")?.setOnPreferenceClickListener {
                downloadVoice(it, VoiceMode.CANTONESE)
                true
            }
            findPreference<Preference>("voice_model_english")?.setOnPreferenceClickListener {
                downloadVoice(it, VoiceMode.ENGLISH)
                true
            }
            findPreference<Preference>("learned_words")?.setOnPreferenceClickListener {
                startActivity(LearnedListActivity.intent(requireContext(), LearnedListActivity.MODE_WORDS))
                true
            }
            findPreference<Preference>("learned_phrases")?.setOnPreferenceClickListener {
                startActivity(LearnedListActivity.intent(requireContext(), LearnedListActivity.MODE_PHRASES))
                true
            }
            findPreference<Preference>("hidden_suggestions")?.setOnPreferenceClickListener {
                startActivity(LearnedListActivity.intent(requireContext(), LearnedListActivity.MODE_BLOCKED))
                true
            }
            findPreference<Preference>("voice_replacements")?.setOnPreferenceClickListener {
                startActivity(VoiceReplacementsActivity.intent(requireContext()))
                true
            }
            findPreference<Preference>("troubleshoot")?.setOnPreferenceClickListener {
                startActivity(android.content.Intent(requireContext(), TroubleshootActivity::class.java))
                true
            }
            findPreference<Preference>("clear_learned")?.setOnPreferenceClickListener {
                confirmClear()
                true
            }
        }

        override fun onResume() {
            super.onResume()
            refreshRows()
        }

        override fun onRequestPermissionsResult(
            requestCode: Int,
            permissions: Array<out String>,
            grantResults: IntArray,
        ) {
            super.onRequestPermissionsResult(requestCode, permissions, grantResults)
            refreshRows()
        }

        private fun refreshRows() {
            val store = Learned.shared(requireContext())
            findPreference<Preference>("mic")?.summary =
                if (micGranted()) "Granted" else "Needed for voice input"
            findPreference<Preference>("learned_words")?.summary =
                "${store.allWords().size} words learned"
            findPreference<Preference>("learned_phrases")?.summary =
                "${store.allPhrases().size} phrases learned"
            findPreference<Preference>("hidden_suggestions")?.summary =
                "${store.allSuppressed().size} hidden"
            findPreference<Preference>("voice_replacements")?.summary =
                "${VoiceReplacements.shared(requireContext()).all().size} rules"
            findPreference<Preference>("voice_model_cantonese")?.summary = modelSummary(VoiceMode.CANTONESE)
            findPreference<Preference>("voice_model_english")?.summary = modelSummary(VoiceMode.ENGLISH)
            findPreference<Preference>("theme")?.summary =
                KeyboardThemes.label(preferenceManager.sharedPreferences?.getString("theme_id", KeyboardThemes.DEFAULT_ID))
        }

        private fun micGranted(): Boolean =
            ContextCompat.checkSelfPermission(requireContext(), Manifest.permission.RECORD_AUDIO) ==
                PackageManager.PERMISSION_GRANTED

        private fun modelSummary(mode: VoiceMode): String =
            if (ModelDownloader(requireContext()).isReady(mode)) "Downloaded" else "Tap to download"

        // The row itself is the download button; progress shows in the row
        // summary instead of a detached status line.
        private fun downloadVoice(pref: Preference, mode: VoiceMode) {
            if (mode in downloading) return
            val downloader = ModelDownloader(requireContext())
            if (downloader.isReady(mode)) {
                pref.summary = "Downloaded"
                return
            }
            downloading += mode
            pref.isEnabled = false
            pref.summary = "Downloading…"
            Thread {
                try {
                    downloader.download(mode) { done, total ->
                        if (total > 0) {
                            requireActivity().runOnUiThread {
                                pref.summary = "Downloading %.1f / %.1f MB".format(done / 1048576.0, total / 1048576.0)
                            }
                        }
                    }
                    requireActivity().runOnUiThread { pref.summary = "Downloaded" }
                } catch (error: Exception) {
                    requireActivity().runOnUiThread {
                        pref.summary = "Download failed. Tap to retry"
                        Toast.makeText(requireContext(), "Download failed: ${error.message}", Toast.LENGTH_LONG).show()
                    }
                } finally {
                    requireActivity().runOnUiThread {
                        downloading -= mode
                        pref.isEnabled = true
                    }
                }
            }.start()
        }

        private fun confirmClear() {
            MaterialAlertDialogBuilder(requireContext())
                .setTitle("Clear learned data")
                .setMessage("Deletes every learned word, phrase and next-word pair. The keyboard starts learning from zero.")
                .setNegativeButton("Cancel", null)
                .setPositiveButton("Clear") { _, _ ->
                    Learned.shared(requireContext()).clearAll()
                    Toast.makeText(requireContext(), "Learned data cleared", Toast.LENGTH_SHORT).show()
                    refreshRows()
                }
                .show()
        }

        private fun walk(group: androidx.preference.PreferenceGroup, visit: (Preference) -> Unit) {
            for (index in 0 until group.preferenceCount) {
                val preference = group.getPreference(index)
                visit(preference)
                if (preference is androidx.preference.PreferenceGroup) walk(preference, visit)
            }
        }
    }
}
