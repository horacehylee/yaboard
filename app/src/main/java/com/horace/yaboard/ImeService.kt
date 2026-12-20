package com.horace.yaboard

import android.content.Intent
import android.inputmethodservice.InputMethodService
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
    private var lastCommitted = ""

    private var keyboard: KeyboardView? = null
    private var voiceEngine: VoiceEngine? = null
    private var voiceActive = false
    private val engines = HashMap<String, PrefixEngine>()

    private val prefs by lazy { getSharedPreferences("yaboard", MODE_PRIVATE) }

    override fun onCreate() {
        super.onCreate()
        mode = prefs.getString("mode", null)?.let { saved ->
            Mode.entries.firstOrNull { it.persist == saved }
        } ?: Mode.EN
        syncVoiceEngine()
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

    override fun onDestroy() {
        voiceEngine?.release()
        voiceEngine = null
        super.onDestroy()
    }

    override fun onStartInput(attribute: EditorInfo?, restarting: Boolean) {
        super.onStartInput(attribute, restarting)
        if (!restarting) {
            lastCommitted = ""
            clearBuffer()
        }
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
        if (mode == Mode.EN) {
            updateComposing()
            keyboard?.setComposing("")
        } else {
            keyboard?.setComposing(buffer.map { Layouts.radicals[it] ?: it }.joinToString(""))
        }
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
            when {
                buffer.isEmpty() && mode == Mode.EN -> {
                    currentInputConnection?.setComposingText("", 1)
                    currentInputConnection?.finishComposingText()
                    keyboard?.setComposing("")
                }
                buffer.isEmpty() -> keyboard?.setComposing("")
                mode == Mode.EN -> updateComposing()
                else -> keyboard?.setComposing(buffer.map { Layouts.radicals[it] ?: it }.joinToString(""))
            }
            refreshCandidates()
        } else {
            sendDownUpKeyEvents(KeyEvent.KEYCODE_DEL)
        }
    }

    override fun onMode() {
        if (voiceActive) stopVoice()
        mode = when (mode) {
            Mode.EN -> Mode.CANGJIE
            Mode.CANGJIE -> Mode.QUICK
            Mode.QUICK -> Mode.EN
        }
        prefs.edit().putString("mode", mode.persist).apply()
        lastCommitted = ""
        clearBuffer()
        keyboard?.setMode(mode.label, mode.cjk)
        syncVoiceEngine()
    }

    override fun onSpace() {
        when {
            mode == Mode.EN -> {
                if (buffer.isNotEmpty()) {
                    commitFinal(displayWord(buffer.toString()), trailingSpace = true)
                } else {
                    currentInputConnection?.commitText(" ", 1)
                }
                clearBuffer()
            }
            buffer.isNotEmpty() -> {
                val word = candidates.firstOrNull()?.word ?: buffer.toString()
                commitCjk(word)
                clearBuffer()
            }
            else -> currentInputConnection?.commitText(" ", 1)
        }
        refreshCandidates()
    }

    override fun onEnter() {
        if (buffer.isNotEmpty()) {
            if (mode == Mode.EN) {
                commitFinal(displayWord(buffer.toString()))
            } else {
                currentInputConnection?.commitText(displayWord(buffer.toString()), 1)
                lastCommitted = buffer.toString()
            }
            clearBuffer()
        }
        refreshCandidates()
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
        if (mode == Mode.EN) {
            commitFinal(displayWord(word), trailingSpace = true)
        } else {
            commitCjk(word)
        }
        val key = "pick:$word"
        prefs.edit().putInt(key, prefs.getInt(key, 0) + 1).apply()
        clearBuffer()
        refreshCandidates()
    }

    override fun onSymbolsToggle() {
        symbolsOn = !symbolsOn
        clearBuffer()
        keyboard?.setSymbols(symbolsOn)
    }

    override fun onToolbar(action: ToolbarAction) {
        when (action) {
            ToolbarAction.MIC -> if (voiceActive) stopVoice() else startVoice()
            ToolbarAction.BACK -> stopVoice()
            ToolbarAction.SETTINGS -> startActivity(
                Intent(this, SettingsActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            )
            else -> Unit
        }
    }

    private fun refreshCandidates() {
        val query = buffer.toString().lowercase()
        candidates = when {
            buffer.isNotEmpty() -> when (mode) {
                Mode.EN -> {
                    val list = engine("english.tsv", typoTolerance = true).candidates(query, picked())
                    val typed = displayWord(buffer.toString())
                    if (typed.isNotEmpty() && list.firstOrNull()?.word != typed) {
                        listOf(Candidate(typed, 1e9)) + list.filter { !it.word.equals(typed, true) }
                    } else {
                        list
                    }
                }
                Mode.CANGJIE -> engine("cangjie3.tsv").candidates(query, picked())
                Mode.QUICK -> engine("quick3.tsv").candidates(query, picked())
            }
            mode.cjk && lastCommitted.isNotEmpty() ->
                Predictions.forWord(lastCommitted).map { Candidate(it, 1.0) }
            else -> emptyList()
        }
        keyboard?.setCandidates(candidates)
    }

    // Commits a Chinese word directly (the code preview lives on the
    // keyboard's own row, never in the field) and arms next-word prediction.
    private fun commitCjk(word: String) {
        currentInputConnection?.commitText(word, 1)
        lastCommitted = word
    }

    private fun engine(asset: String, maxKeyLength: Int = 0, typoTolerance: Boolean = false): PrefixEngine =
        engines.getOrPut("$asset#$maxKeyLength#$typoTolerance") {
            PrefixEngine(this, asset, maxKeyLength = maxKeyLength, typoTolerance = typoTolerance)
        }

    private fun displayWord(word: String): String {
        if (mode != Mode.EN || !capitalizeFirst || word.isEmpty()) return word
        return word.replaceFirstChar { it.uppercase() }
    }

    private fun updateComposing() {
        currentInputConnection?.setComposingText(displayWord(buffer.toString()), 1)
    }

    private fun commitFinal(text: String, trailingSpace: Boolean = false) {
        val ic = currentInputConnection ?: return
        ic.setComposingText(text, 1)
        ic.finishComposingText()
        if (trailingSpace) ic.commitText(" ", 1)
    }

    private fun picked(): Map<String, Int> {
        val out = HashMap<String, Int>()
        for ((k, v) in prefs.all) {
            if (k.startsWith("pick:") && v is Int) out[k.removePrefix("pick:")] = v
        }
        return out
    }

    private fun clearBuffer() {
        if (mode == Mode.EN) currentInputConnection?.finishComposingText()
        buffer.setLength(0)
        capitalizeFirst = false
        candidates = emptyList()
        keyboard?.setCandidates(emptyList())
        keyboard?.setComposing("")
    }

    private fun consumeShift() {
        if (shift) shift = false
    }

    // The selected typing mode chooses the offline ASR model automatically.
    private fun syncVoiceEngine() {
        val target = if (mode == Mode.EN) VoiceMode.ENGLISH else VoiceMode.CANTONESE
        if (voiceEngine?.mode != target) {
            voiceEngine?.release()
            voiceEngine = VoiceEngine(
                this,
                target,
                onStatus = { text -> keyboard?.setVoice(voiceActive, text) },
                onPartial = ::voicePartial,
                onFinal = ::voiceFinal,
                onStopped = ::voiceStopped,
            )
        }
    }

    // Gboard-style continuous dictation: keyboard stays visible, live text goes
    // into the field, and the active mic button stops recognition.
    private fun startVoice() {
        if (voiceActive) return
        val engine = voiceEngine ?: return
        keyboard?.setVoice(true, "Checking voice model…")
        if (!engine.ensureModel()) return
        voiceActive = true
        engine.start()
    }

    private fun stopVoice() {
        voiceActive = false
        voiceEngine?.stop()
        currentInputConnection?.finishComposingText()
        keyboard?.setVoice(false, "")
    }

    private fun voiceStopped() {
        voiceActive = false
        currentInputConnection?.finishComposingText()
        keyboard?.setVoice(false, "")
    }

    private fun voicePartial(text: String) {
        if (!voiceActive) return
        currentInputConnection?.setComposingText(text, 1)
        keyboard?.setVoice(true, text)
    }

    private fun voiceFinal(text: String) {
        val cleaned = VoiceCleanup.clean(text, VoiceCleanup.mode(prefs), mode.cjk)
        if (cleaned.isEmpty()) return
        currentInputConnection?.setComposingText(cleaned, 1)
        currentInputConnection?.finishComposingText()
        // English dictation streams one final per pause; keep the words apart.
        if (!mode.cjk && !fieldEndsWithWhitespace()) currentInputConnection?.commitText(" ", 1)
        keyboard?.setVoice(voiceActive, cleaned)
    }

    /** Empty field or trailing whitespace already separates the next dictation run. */
    private fun fieldEndsWithWhitespace(): Boolean {
        val before = currentInputConnection?.getTextBeforeCursor(1, 0)?.toString() ?: ""
        return before.isEmpty() || before.last().isWhitespace()
    }
}
