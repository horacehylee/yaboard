package com.horace.yaboard

import android.content.Intent
import android.inputmethodservice.InputMethodService
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.widget.FrameLayout

class ImeService : InputMethodService(), KeyboardListener {

    private enum class Mode(val label: String, val cjk: Boolean, val persist: String) {
        EN("EN", false, "EN"),
        CANGJIE("倉", true, "CJ3"),
        QUICK("速", true, "QUICK"),
    }

    private var mode = Mode.EN
    private var shift = false
    private var capitalizeFirst = false
    private var symbolsOn = false
    private var candidates: List<Candidate> = emptyList()
    private val buffer = StringBuilder()

    private var keyboard: KeyboardView? = null
    private var voicePanel: VoicePanel? = null
    private val engines = HashMap<String, PrefixEngine>()

    private val prefs by lazy { getSharedPreferences("yaboard", MODE_PRIVATE) }
    private val mainHandler = Handler(Looper.getMainLooper())

    override fun onCreate() {
        super.onCreate()
        mode = prefs.getString("mode", null)?.let { saved ->
            Mode.entries.firstOrNull { it.persist == saved }
        } ?: Mode.EN
    }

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
        keyboard?.setMode(mode.label, mode.cjk)
        return root
    }

    override fun onStartInput(attribute: EditorInfo?, restarting: Boolean) {
        super.onStartInput(attribute, restarting)
        if (!restarting) clearBuffer()
        updateEnterIcon()
    }

    private fun updateEnterIcon() {
        val action = currentInputEditorInfo?.imeOptions?.and(EditorInfo.IME_MASK_ACTION)
            ?: EditorInfo.IME_ACTION_UNSPECIFIED
        val icon = when (action) {
            EditorInfo.IME_ACTION_SEARCH -> EnterIcon.SEARCH
            EditorInfo.IME_ACTION_SEND -> EnterIcon.SEND
            EditorInfo.IME_ACTION_GO -> EnterIcon.GO
            else -> EnterIcon.ENTER
        }
        keyboard?.setEnterIcon(icon)
    }

    override fun onKey(output: String) {
        if (symbolsOn) {
            currentInputConnection?.commitText(output, 1)
            return
        }
        if (buffer.isEmpty()) capitalizeFirst = shift
        buffer.append(if (shift) output.uppercase() else output)
        consumeShift()
        refreshCandidates()
        keyboard?.setShift(shift)
    }

    override fun onShift() {
        shift = !shift
        keyboard?.setShift(shift)
    }

    override fun onBackspace() {
        if (buffer.isNotEmpty()) {
            buffer.deleteCharAt(buffer.length - 1)
            refreshCandidates()
        } else {
            sendDownUpKeyEvents(KeyEvent.KEYCODE_DEL)
        }
    }

    override fun onMode() {
        mode = when (mode) {
            Mode.EN -> Mode.CANGJIE
            Mode.CANGJIE -> Mode.QUICK
            Mode.QUICK -> Mode.EN
        }
        prefs.edit().putString("mode", mode.persist).apply()
        clearBuffer()
        keyboard?.setMode(mode.label, mode.cjk)
    }

    override fun onSpace() {
        when {
            buffer.isEmpty() -> currentInputConnection?.commitText(" ", 1)
            candidates.isNotEmpty() -> commitText(displayWord(candidates.first().word), trailingSpace = mode == Mode.EN)
            else -> commitText(displayWord(buffer.toString()), trailingSpace = mode == Mode.EN)
        }
        clearBuffer()
    }

    override fun onEnter() {
        if (buffer.isNotEmpty()) {
            currentInputConnection?.commitText(displayWord(buffer.toString()), 1)
            clearBuffer()
        }
        val action = currentInputEditorInfo?.imeOptions?.and(EditorInfo.IME_MASK_ACTION)
            ?: EditorInfo.IME_ACTION_UNSPECIFIED
        val actionable = action == EditorInfo.IME_ACTION_GO ||
            action == EditorInfo.IME_ACTION_SEARCH ||
            action == EditorInfo.IME_ACTION_SEND ||
            action == EditorInfo.IME_ACTION_NEXT ||
            action == EditorInfo.IME_ACTION_DONE
        if (actionable) {
            currentInputConnection?.performEditorAction(action)
        } else {
            sendDownUpKeyEvents(KeyEvent.KEYCODE_ENTER)
        }
    }

    override fun onCandidate(word: String) {
        commitText(displayWord(word), trailingSpace = mode == Mode.EN)
        val key = "pick:$word"
        prefs.edit().putInt(key, prefs.getInt(key, 0) + 1).apply()
        clearBuffer()
    }

    override fun onSymbolsToggle() {
        symbolsOn = !symbolsOn
        clearBuffer()
        keyboard?.setSymbols(symbolsOn)
    }

    override fun onToolbar(action: ToolbarAction) {
        when (action) {
            ToolbarAction.MIC -> showVoice()
            ToolbarAction.SETTINGS -> startActivity(
                Intent(this, SettingsActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            )
            else -> Unit
        }
    }

    override fun onBottom(action: BottomAction) {
        when (action) {
            BottomAction.HIDE -> requestHideSelf(0)
            BottomAction.SWITCH_IME -> {
                val imm = getSystemService(INPUT_METHOD_SERVICE) as android.view.inputmethod.InputMethodManager
                imm.showInputMethodPicker()
            }
        }
    }

    private fun refreshCandidates() {
        val query = buffer.toString().lowercase()
        candidates = when (mode) {
            Mode.EN -> engine("english.tsv").candidates(query, picked())
            Mode.CANGJIE -> engine("cangjie3.tsv").candidates(query, picked())
            Mode.QUICK -> engine("quick3.tsv").candidates(query, picked())
        }
        keyboard?.setCandidates(candidates, buffer.toString())
    }

    private fun engine(asset: String, maxKeyLength: Int = 0): PrefixEngine =
        engines.getOrPut("$asset#$maxKeyLength") { PrefixEngine(this, asset, maxKeyLength = maxKeyLength) }

    private fun displayWord(word: String): String {
        if (mode != Mode.EN || !capitalizeFirst || word.isEmpty()) return word
        return word.replaceFirstChar { it.uppercase() }
    }

    private fun commitText(text: String, trailingSpace: Boolean = false) {
        currentInputConnection?.commitText(if (trailingSpace) "$text " else text, 1)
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
        capitalizeFirst = false
        candidates = emptyList()
        keyboard?.setCandidates(emptyList(), "")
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
