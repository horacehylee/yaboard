package com.horace.yaboard

import android.content.Intent
import android.inputmethodservice.InputMethodService
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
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
    private var voiceRecognizer: SpeechRecognizer? = null
    private var voiceActive = false
    private var voiceFallbackToDefaultLanguage = false
    private val engines = HashMap<String, PrefixEngine>()

    private val prefs by lazy { getSharedPreferences("yaboard", MODE_PRIVATE) }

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
        mode = when (mode) {
            Mode.EN -> Mode.CANGJIE
            Mode.CANGJIE -> Mode.QUICK
            Mode.QUICK -> Mode.EN
        }
        prefs.edit().putString("mode", mode.persist).apply()
        lastCommitted = ""
        clearBuffer()
        keyboard?.setMode(mode.label, mode.cjk)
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

    // Gboard-style continuous dictation: the keyboard stays visible, words
    // stream into the field as partial results, and the mic button toggles.
    private fun startVoice() {
        if (voiceActive) return
        val recognizer = SpeechRecognizer.createOnDeviceSpeechRecognizer(this)
        recognizer.setRecognitionListener(voiceListener)
        voiceRecognizer = recognizer
        voiceActive = true
        keyboard?.setVoice(true, "Listening…")
        startListening()
    }

    private fun startListening() {
        voiceRecognizer?.startListening(
            Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                if (!voiceFallbackToDefaultLanguage) {
                    putExtra(RecognizerIntent.EXTRA_LANGUAGE, "yue-Hant-HK")
                }
                putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, false)
                putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
                putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
            },
        )
    }

    private fun stopVoice() {
        voiceRecognizer?.stopListening()
        voiceRecognizer?.destroy()
        voiceRecognizer = null
        voiceActive = false
        currentInputConnection?.finishComposingText()
        keyboard?.setVoice(false, "")
    }

    private fun voicePartial(text: String) {
        currentInputConnection?.setComposingText(text, 1)
        keyboard?.setVoice(true, text)
    }

    private fun voiceFinal(text: String) {
        currentInputConnection?.setComposingText(text, 1)
        currentInputConnection?.finishComposingText()
    }

    private val voiceListener = object : RecognitionListener {
        override fun onReadyForSpeech(params: Bundle?) {
            keyboard?.setVoice(true, "Listening…")
        }

        override fun onBeginningOfSpeech() = Unit
        override fun onRmsChanged(rmsdB: Float) = Unit
        override fun onBufferReceived(buffer: ByteArray?) = Unit

        override fun onPartialResults(partialResults: Bundle?) {
            partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                ?.firstOrNull()
                ?.let { voicePartial(it) }
        }

        override fun onEndOfSpeech() = Unit

        override fun onError(error: Int) {
            if (!voiceActive) return
            // Language packs (Cantonese, some emulator images) may be missing:
            // retry once with the device default language, else keep the bar
            // alive with the error so the user can stop via the mic button.
            if (!voiceFallbackToDefaultLanguage) {
                voiceFallbackToDefaultLanguage = true
                startListening()
            } else {
                keyboard?.setVoice(true, "Error $error")
            }
        }

        override fun onResults(results: Bundle?) {
            val text = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()
            if (text.isNullOrEmpty()) return
            voiceFinal(text)
            if (voiceActive) startListening()
        }

        override fun onEvent(eventType: Int, params: Bundle?) = Unit
    }
}
