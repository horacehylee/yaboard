package com.horace.yaboard

import android.inputmethodservice.InputMethodService
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.widget.FrameLayout

class ImeService : InputMethodService(), KeyboardListener {

    private enum class Mode { EN, YUE }

    private var mode = Mode.EN
    private var shift = false
    private var candidates: List<Candidate> = emptyList()
    private val buffer = StringBuilder()

    private var keyboard: KeyboardView? = null
    private var voicePanel: VoicePanel? = null
    private var engine: JyutpingEngine? = null
    private var engineLoading = false

    private val prefs by lazy { getSharedPreferences("yaboard", MODE_PRIVATE) }
    private val mainHandler = android.os.Handler(android.os.Looper.getMainLooper())

    override fun onCreateInputView(): View {
        val root = FrameLayout(this)
        keyboard = KeyboardView(this).also {
            it.listener = this
            root.addView(
                it,
                FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    Gravity.BOTTOM,
                ),
            )
        }
        window?.window?.decorView?.setBackgroundColor(0)
        return root
    }

    override fun onStartInput(attribute: EditorInfo?, restarting: Boolean) {
        super.onStartInput(attribute, restarting)
        if (!restarting) clearBuffer()
    }

    override fun onKey(output: String) {
        val text = if (shift) output.uppercase() else output
        when (mode) {
            Mode.EN -> currentInputConnection?.commitText(text, 1)
            Mode.YUE -> {
                buffer.append(text)
                refreshCandidates()
            }
        }
        consumeShift()
        keyboard?.setShift(shift)
    }

    override fun onShift() {
        shift = !shift
        keyboard?.setShift(shift)
    }

    override fun onBackspace() {
        if (mode == Mode.YUE && buffer.isNotEmpty()) {
            buffer.deleteCharAt(buffer.length - 1)
            refreshCandidates()
        } else {
            sendDownUpKeyEvents(KeyEvent.KEYCODE_DEL)
        }
    }

    override fun onMode() {
        mode = if (mode == Mode.EN) Mode.YUE else Mode.EN
        clearBuffer()
        keyboard?.setMode(if (mode == Mode.YUE) 1 else 0)
        if (mode == Mode.YUE) ensureEngine {}
    }

    override fun onMic() {
        showVoice()
    }

    override fun onSpace() {
        if (mode == Mode.YUE) {
            if (candidates.isNotEmpty()) {
                commitCandidate(candidates.first().word)
            } else if (buffer.isNotEmpty()) {
                currentInputConnection?.commitText(buffer.toString(), 1)
                clearBuffer()
            } else {
                currentInputConnection?.commitText(" ", 1)
            }
        } else {
            currentInputConnection?.commitText(" ", 1)
        }
    }

    override fun onEnter() {
        sendDownUpKeyEvents(KeyEvent.KEYCODE_ENTER)
    }

    override fun onCandidate(word: String) {
        commitCandidate(word)
    }

    private fun refreshCandidates() {
        if (mode != Mode.YUE || buffer.isEmpty()) {
            candidates = emptyList()
            keyboard?.setCandidates(candidates, buffer.toString())
            return
        }
        ensureEngine {
            candidates = engine?.candidates(buffer.toString(), picked()) ?: emptyList()
            keyboard?.setCandidates(candidates, buffer.toString())
        }
    }

    // Loads the dictionary off the UI thread on first Jyutping use.
    private fun ensureEngine(onReady: () -> Unit) {
        if (engine != null) {
            onReady()
        } else if (!engineLoading) {
            engineLoading = true
            val appContext = applicationContext
            Thread {
                engine = JyutpingEngine(appContext)
                engineLoading = false
                mainHandler.post { refreshCandidates() }
            }.start()
        }
    }

    private fun commitCandidate(word: String) {
        currentInputConnection?.commitText(word, 1)
        val key = "pick:$word"
        prefs.edit().putInt(key, prefs.getInt(key, 0) + 1).apply()
        clearBuffer()
    }

    private fun picked(): Map<String, Int> {
        val out = HashMap<String, Int>()
        for ((k, v) in prefs.all) {
            if (k.startsWith("pick:") && v is Int) out[k.removePrefix("pick:")] = v
        }
        return out
    }

    private fun clearBuffer() {
        buffer.setLength(0)
        candidates = emptyList()
        keyboard?.setCandidates(candidates, "")
    }

    private fun consumeShift() {
        if (shift) shift = false
    }

    private fun showVoice() {
        val root = keyboard?.parent as? FrameLayout ?: return
        if (voicePanel == null) {
            voicePanel = VoicePanel(
                this,
                onFinish = { text ->
                    currentInputConnection?.commitText(text, 1)
                    hideVoice()
                },
                onCancel = { hideVoice() },
            ).also {
                root.addView(it, FrameLayout.LayoutParams(-1, -2))
                it.visibility = View.GONE
            }
        }
        keyboard?.visibility = View.GONE
        voicePanel?.visibility = View.VISIBLE
    }

    private fun hideVoice() {
        voicePanel?.visibility = View.GONE
        keyboard?.visibility = View.VISIBLE
    }
}
