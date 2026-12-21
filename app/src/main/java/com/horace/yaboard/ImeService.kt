package com.horace.yaboard

import android.content.Intent
import android.content.ClipboardManager
import android.content.ClipDescription
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.os.Build
import android.os.SystemClock
import android.inputmethodservice.InputMethodService
import android.os.Bundle
import android.util.Size
import android.view.Gravity
import android.view.WindowManager
import android.widget.FrameLayout
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InlineSuggestionsRequest
import android.view.inputmethod.InlineSuggestionsResponse
import android.widget.LinearLayout
import android.widget.`inline`.InlinePresentationSpec

class ImeService : InputMethodService(), KeyboardListener {

    private enum class Mode(val label: String, val cjk: Boolean, val persist: String) {
        EN("EN", false, "EN"),
        CANGJIE("倉", true, "CJ3"),
        QUICK("速", true, "QUICK"),
    }

    private var mode = Mode.EN
    private var shift = false
    private var capsLock = false
    private var lastShiftTap = 0L
    private var capitalizeFirst = false
    private var symbolsOn = false
    private var candidates: List<Candidate> = emptyList()
    private val buffer = StringBuilder()
    private var lastCommitted = ""

    private var keyboard: KeyboardView? = null
    private var chipView: ComposeChipView? = null
    private var inputStack: LinearLayout? = null
    private var autofillRow: LinearLayout? = null
    private var clipboardPanel: ClipboardPanel? = null
    private var emojiOverlay: EmojiOverlay? = null
    private var clipListener: ClipboardManager.OnPrimaryClipChangedListener? = null
    private var voiceEngine: VoiceEngine? = null
    private var voiceActive = false
    private val engines = HashMap<String, PrefixEngine>()

    private val prefs by lazy { getSharedPreferences("yaboard", MODE_PRIVATE) }
    private val clipboardStore by lazy { ClipboardStore(prefs) }
    private val learned by lazy { Learned.shared(this) }

    override fun onCreate() {
        super.onCreate()
        val saved = prefs.getString("mode", null)?.let { s ->
            Mode.entries.firstOrNull { it.persist == s }
        }
        mode = if (saved == Mode.EN || saved == null) Mode.EN else chosenCjk()
        syncVoiceEngine()
    }

    override fun onCreateInputView(): View {
        // The chip band above the toolbar is part of the input view but is
        // never painted: it stays transparent, the app shows through it, and
        // onComputeInsets tells the system the visible keyboard starts below
        // it. Window height is therefore constant and nothing jumps.
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.BOTTOM
        }
        autofillRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(0xFF111417.toInt())
            visibility = View.GONE
        }
        root.addView(
            autofillRow,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ),
        )
        emojiOverlay = EmojiOverlay(
            this,
            prefs,
            onEmoji = { emoji -> currentInputConnection?.commitText(emoji, 1) },
        ).apply { visibility = View.GONE }
        root.addView(
            emojiOverlay,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ),
        )
        // The band sits between the panels and the keyboard; the chip hangs
        // in it above the toolbar, Gboard style.
        clipboardPanel = ClipboardPanel(
            this,
            clipboardStore,
            prefs,
            onPaste = { text ->
                currentInputConnection?.commitText(text, 1)
                closePanels()
            },
        ).apply { visibility = View.GONE }
        root.addView(
            clipboardPanel,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                PanelUi.dp(this, 300),
            ),
        )
        chipView = ComposeChipView(this)
        root.addView(
            chipView,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                chipBandHeight(),
            ),
        )
        val frame = FrameLayout(this)
        keyboard = KeyboardView(this).also {
            it.listener = this
            frame.addView(
                it,
                FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                ),
            )
        }
        root.addView(frame)
        keyboard?.setMode(mode.label, mode.cjk)
        // Clipboard history is a floating sheet too: the keyboard and its
        // toolbar stay visible below with the clipboard button activated.
        window?.window?.decorView?.setBackgroundColor(0)
        return root
    }

    private fun chipBandHeight(): Int = dp(32)

    // The band above the toolbar is transparent, so the app's visible area
    // only ends where the toolbar starts, not where the input view starts.
    override fun onComputeInsets(outInsets: Insets) {
        super.onComputeInsets(outInsets)
        // Band first; any open panel pushes the visible top up, and its row
        // collapses the band entirely (chip hidden, panel flush with keys).
        var contentTop = if (chipView?.visibility == View.VISIBLE) chipBandHeight() else 0
        autofillRow?.takeIf { it.visibility == View.VISIBLE }?.let {
            contentTop += if (it.height > 0) it.height else PanelUi.dp(this, 40)
        }
        emojiOverlay?.takeIf { it.visibility == View.VISIBLE }?.let {
            contentTop += if (it.height > 0) it.height else PanelUi.dp(this, 200)
        }
        clipboardPanel?.takeIf { it.visibility == View.VISIBLE }?.let {
            contentTop += PanelUi.dp(this, 300)
        }
        outInsets.contentTopInsets = contentTop
        outInsets.visibleTopInsets = contentTop
    }

    // The chip band collapses while a panel is open so the sheet sits flush
    // with the keyboard; the band only exists for the raw typing surface.
    private fun updateChipVisibility() {
        val panelOpen = emojiOverlay?.visibility == View.VISIBLE ||
            clipboardPanel?.visibility == View.VISIBLE
        chipView?.visibility = if (panelOpen) View.GONE else View.VISIBLE
    }
    override fun onWindowShown() {
        super.onWindowShown()
        val cm = getSystemService(CLIPBOARD_SERVICE) as ClipboardManager
        if (clipListener == null) {
            clipListener = ClipboardManager.OnPrimaryClipChangedListener { captureClip() }
            cm.addPrimaryClipChangedListener(clipListener)
        }
        captureClip()
    }

    override fun onWindowHidden() {
        super.onWindowHidden()
        clipListener?.let {
            (getSystemService(CLIPBOARD_SERVICE) as ClipboardManager).removePrimaryClipChangedListener(it)
        }
        clipListener = null
    }

    // Default IME is the Android 10+ clipboard exemption; capture only while
    // the keyboard window is visible (listener registered in onWindowShown).
    private fun captureClip() {
        if (!prefs.getBoolean("clip_on", true)) return
        val cm = getSystemService(CLIPBOARD_SERVICE) as ClipboardManager
        val clip = cm.primaryClip ?: return
        if (Build.VERSION.SDK_INT >= 33 &&
            clip.description.extras?.getBoolean(ClipDescription.EXTRA_IS_SENSITIVE) == true
        ) {
            return
        }
        val text = clip.getItemAt(0).coerceToText(this)?.toString() ?: return
        if (text.isBlank()) return
        clipboardStore.add(text)
        if (clipboardPanel?.visibility == View.VISIBLE) clipboardPanel?.refresh()
    }

    override fun onDestroy() {
        voiceEngine?.release()
        voiceEngine = null
        learned.flush()
        super.onDestroy()
    }

    override fun onStartInput(attribute: EditorInfo?, restarting: Boolean) {
        super.onStartInput(attribute, restarting)
        closePanels()
        keyboard?.hapticsEnabled = prefs.getBoolean("haptics", false)
        if (!restarting) {
            lastCommitted = ""
            clearBuffer()
        }
        clearAutofillRow()
        updateEnterIcon()
    }

    // Inline autofill (Android 11+): the platform fills this row with opaque
    // suggestion views from the user's password manager (Bitwarden etc.).
    // Credentials never pass through YaBoard; the platform handles taps.
    override fun onCreateInlineSuggestionsRequest(uiExtras: Bundle): InlineSuggestionsRequest? {
        val height = dp(48)
        val spec = InlinePresentationSpec.Builder(
            Size(dp(220), height),
            Size(dp(300), height),
        ).build()
        return InlineSuggestionsRequest.Builder(listOf(spec))
            .setMaxSuggestionCount(3)
            .build()
    }

    override fun onInlineSuggestionsResponse(response: InlineSuggestionsResponse): Boolean {
        val row = autofillRow ?: return false
        row.removeAllViews()
        val suggestions = response.inlineSuggestions
        if (suggestions.isEmpty()) {
            row.visibility = View.GONE
            return false
        }
        val size = Size(dp(220), dp(48))
        for (suggestion in suggestions) {
            suggestion.inflate(this, size, mainExecutor) { view ->
                row.addView(view)
                row.visibility = View.VISIBLE
            }
        }
        return true
    }

    private fun clearAutofillRow() {
        autofillRow?.let {
            it.removeAllViews()
            it.visibility = View.GONE
        }
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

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
        if (emojiOverlay?.visibility == View.VISIBLE) {
            emojiOverlay?.typeChar(output.lowercase())
            return
        }
        if (clipboardPanel?.visibility == View.VISIBLE) {
            clipboardPanel?.typeChar(output.lowercase())
            return
        }
        if (symbolsOn) {
            currentInputConnection?.commitText(output, 1)
            return
        }
        if (buffer.isEmpty()) capitalizeFirst = shift
        buffer.append(if (shift) output.uppercase() else output)
        consumeShift()
        if (mode == Mode.EN) {
            updateComposing()
            chipView?.code = ""
        } else {
            chipView?.code = buffer.map { Layouts.radicals[it] ?: it }.joinToString("")
        }
        refreshCandidates()
        keyboard?.setShift(shift, capsLock)
    }

    override fun onShift() {
        val now = SystemClock.uptimeMillis()
        when {
            capsLock -> {
                capsLock = false
                shift = false
            }
            shift && now - lastShiftTap < 350 -> capsLock = true
            else -> shift = !shift
        }
        lastShiftTap = now
        keyboard?.setShift(shift, capsLock)
    }

    // Long-press alternates commit straight into the field: the digit on EN
    // keys, the latin letter on CJK keys (bypassing the composing buffer).
    override fun onAlt(text: String) {
        when {
            emojiOverlay?.visibility == View.VISIBLE -> emojiOverlay?.typeChar(text)
            clipboardPanel?.visibility == View.VISIBLE -> clipboardPanel?.typeChar(text)
            else -> currentInputConnection?.commitText(text, 1)
        }
    }

    override fun onBackspace() {
        if (emojiOverlay?.visibility == View.VISIBLE) {
            emojiOverlay?.backspace()
            return
        }
        if (clipboardPanel?.visibility == View.VISIBLE) {
            clipboardPanel?.backspace()
            return
        }
        if (buffer.isNotEmpty()) {
            buffer.deleteCharAt(buffer.length - 1)
            when {
                buffer.isEmpty() && mode == Mode.EN -> {
                    currentInputConnection?.setComposingText("", 1)
                    currentInputConnection?.finishComposingText()
                    chipView?.code = ""
                }
                buffer.isEmpty() -> { chipView?.code = "" }
                mode == Mode.EN -> updateComposing()
                else -> { chipView?.code = buffer.map { Layouts.radicals[it] ?: it }.joinToString("") }
            }
            refreshCandidates()
        } else {
            sendDownUpKeyEvents(KeyEvent.KEYCODE_DEL)
        }
    }

    override fun onMode() {
        if (voiceActive) stopVoice()
        mode = if (mode == Mode.EN) chosenCjk() else Mode.EN
        prefs.edit().putString("mode", mode.persist).apply()
        lastCommitted = ""
        clearBuffer()
        keyboard?.setMode(mode.label, mode.cjk)
        syncVoiceEngine()
    }

    // The language key toggles EN with the one enabled Chinese mode
    // (Cangjie 3 by default; Quick can be picked in YaBoard settings).
    private fun chosenCjk(): Mode =
        Mode.entries.firstOrNull { it.cjk && it.persist == prefs.getString("cjk", null) }
            ?: Mode.CANGJIE

    override fun onSpace() {
        if (emojiOverlay?.visibility == View.VISIBLE) {
            emojiOverlay?.typeChar(" ")
            return
        }
        if (clipboardPanel?.visibility == View.VISIBLE) {
            clipboardPanel?.typeChar(" ")
            return
        }
        when {
            mode == Mode.EN -> {
                if (buffer.isNotEmpty()) {
                    commitFinal(displayWord(buffer.toString()), trailingSpace = true)
                } else {
                    // Double space after a word becomes ". " (Gboard habit).
                    val before = currentInputConnection?.getTextBeforeCursor(2, 0)?.toString() ?: ""
                    if (before.length == 2 && before[0].isLetterOrDigit() && before[1] == ' ') {
                        currentInputConnection?.deleteSurroundingText(1, 0)
                        currentInputConnection?.commitText(". ", 1)
                    } else {
                        currentInputConnection?.commitText(" ", 1)
                    }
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
        if (emojiOverlay?.visibility == View.VISIBLE) return
        if (clipboardPanel?.visibility == View.VISIBLE) return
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
        if (emojiOverlay?.visibility == View.VISIBLE) return
        if (clipboardPanel?.visibility == View.VISIBLE) return
        if (mode == Mode.EN) {
            commitFinal(displayWord(word), trailingSpace = true)
        } else {
            commitCjk(word)
        }
        clearBuffer()
        refreshCandidates()
    }

    override fun onSymbolsToggle() {
        if (emojiOverlay?.visibility == View.VISIBLE) return
        if (clipboardPanel?.visibility == View.VISIBLE) return
        symbolsOn = !symbolsOn
        clearBuffer()
        keyboard?.setSymbols(symbolsOn)
    }

    override fun onToolbar(action: ToolbarAction) {
        when (action) {
            ToolbarAction.MIC -> if (voiceActive) stopVoice() else startVoice()
            ToolbarAction.BACK -> stopVoice()
            ToolbarAction.EMOJI -> toggleEmojiOverlay()
            ToolbarAction.CLIPBOARD -> toggleClipboardSheet()
            ToolbarAction.SETTINGS -> startActivity(
                Intent(this, SettingsActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            )
            else -> Unit
        }
    }

    // The emoji and clipboard sheets float above the keyboard, Gboard-style:
    // the keyboard and its toolbar stay visible with the page button active.
    private fun toggleEmojiOverlay() {
        val showing = emojiOverlay?.visibility == View.VISIBLE
        closePanels()
        if (showing) return
        currentInputConnection?.finishComposingText()
        clearBuffer()
        emojiOverlay?.reset()
        emojiOverlay?.visibility = View.VISIBLE
        keyboard?.setActiveToolbar(ToolbarAction.EMOJI)
        updateChipVisibility()
        // Rebuild after the first layout pass: children added before the view
        // is attached can miss the initial draw on a cold IME process.
        emojiOverlay?.post { emojiOverlay?.refresh() }
    }

    private fun closePanels() {
        clipboardPanel?.visibility = View.GONE
        clipboardPanel?.reset()
        emojiOverlay?.visibility = View.GONE
        emojiOverlay?.reset()
        keyboard?.setActiveToolbar(null)
        keyboard?.visibility = View.VISIBLE
        updateChipVisibility()
    }

    private fun toggleClipboardSheet() {
        val showing = clipboardPanel?.visibility == View.VISIBLE
        closePanels()
        if (showing) return
        currentInputConnection?.finishComposingText()
        clearBuffer()
        captureClip()
        clipboardPanel?.refresh()
        clipboardPanel?.visibility = View.VISIBLE
        keyboard?.setActiveToolbar(ToolbarAction.CLIPBOARD)
        updateChipVisibility()
    }

    private fun refreshCandidates() {
        val query = buffer.toString().lowercase()
        candidates = when {
            buffer.isNotEmpty() -> when (mode) {
                Mode.EN -> englishCandidates(query)
                Mode.CANGJIE -> engine("cangjie3.tsv").candidates(query, picked())
                Mode.QUICK -> engine("quick3.tsv").candidates(query, picked())
            }
            lastCommitted.isNotEmpty() -> nextChips()
            else -> emptyList()
        }
        keyboard?.setCandidates(candidates)
    }

    // English suggestions merge the static dictionary with the learned user
    // dictionary; words typed or dictated before float up as they gain uses.
    private fun englishCandidates(query: String): List<Candidate> {
        val merged = HashMap<String, Candidate>()
        for (c in engine("english.tsv", typoTolerance = true).candidates(query, picked())) {
            merged[c.word.lowercase()] = c
        }
        for ((word, count) in learned.wordsStarting(query)) {
            merged.putIfAbsent(word, Candidate(word, Learned.WORD_SCORE * count))
        }
        val typed = displayWord(buffer.toString())
        val rest = merged.values.filter { !it.word.equals(typed, true) }.sortedByDescending { it.score }
        return listOf(Candidate(typed, 1e9)) + rest
    }

    // After a commit the strip shows next-word chips: learned bigrams first,
    // then the hand-curated Chinese predictions the store has not seen yet.
    private fun nextChips(): List<Candidate> {
        val chips = ArrayList<Candidate>()
        for ((word, count) in learned.nextWords(lastCommitted)) {
            chips.add(Candidate(word, if (mode.cjk) Learned.BIGRAM_SCORE * count else count.toDouble()))
        }
        if (mode.cjk) {
            for (word in Predictions.forWord(lastCommitted)) {
                if (chips.none { it.word == word }) chips.add(Candidate(word, 1.0))
            }
        }
        return chips
    }

    // Commits a Chinese word directly (the code preview lives on the
    // keyboard's own row, never in the field) and arms next-word prediction.
    private fun commitCjk(word: String) {
        currentInputConnection?.commitText(word, 1)
        learned.learnWord(word)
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
        learned.learnWord(text)
        lastCommitted = text.lowercase()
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
        chipView?.code = ""
    }

    private fun consumeShift() {
        if (shift && !capsLock) shift = false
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
        // Learned phrases and words fix recurring recognition errors; the
        // corrected text is what gets committed and learned.
        val corrected = learned.correctVoice(cleaned, chinese = mode.cjk)
        if (corrected.isEmpty()) return
        currentInputConnection?.setComposingText(corrected, 1)
        currentInputConnection?.finishComposingText()
        // English dictation streams one final per pause; keep the words apart.
        if (!mode.cjk && !fieldEndsWithWhitespace()) currentInputConnection?.commitText(" ", 1)
        learned.learnVoice(corrected, chinese = mode.cjk)
        if (!mode.cjk) lastCommitted = corrected.split(Regex("\\s+")).last().lowercase()
        refreshCandidates()
        keyboard?.setVoice(voiceActive, corrected)
    }

    /** Empty field or trailing whitespace already separates the next dictation run. */
    private fun fieldEndsWithWhitespace(): Boolean {
        val before = currentInputConnection?.getTextBeforeCursor(1, 0)?.toString() ?: ""
        return before.isEmpty() || before.last().isWhitespace()
    }
}

// Transparent strip above the keyboard that hangs the composing code chip
// over the app (Gboard style). The view always keeps its height so the
// keyboard never resizes while a code is being typed.
private class ComposeChipView(context: Context) : View(context) {
    var code: String = ""
        set(value) {
            field = value
            invalidate()
        }

    private val density = context.resources.displayMetrics.density
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = PanelUi.ACCENT
        textSize = 16 * context.resources.displayMetrics.density
    }
    private val pillPaint = Paint().apply { color = PanelUi.BG }
    private val linePaint = Paint().apply {
        color = PanelUi.ACCENT
        strokeWidth = 1.5f * context.resources.displayMetrics.density
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (code.isEmpty()) return
        val d = density
        val textWidth = textPaint.measureText(code)
        val rect = RectF(2f * d, 4f * d, 2f * d + textWidth + 14f * d, height - 2f * d)
        canvas.drawRoundRect(rect, 10f * d, 10f * d, pillPaint)
        val baseline = rect.centerY() - (textPaint.descent() + textPaint.ascent()) / 2f
        canvas.drawText(code, rect.left + 6f * d, baseline, textPaint)
        canvas.drawLine(
            rect.left + 6f * d,
            rect.bottom - 1.5f * d,
            rect.left + 6f * d + textWidth,
            rect.bottom - 1.5f * d,
            linePaint,
        )
    }
}
