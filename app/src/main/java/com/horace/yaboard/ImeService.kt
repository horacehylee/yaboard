package com.horace.yaboard

import android.content.Intent
import android.content.ClipboardManager
import android.content.ClipDescription
import android.content.Context
import android.content.BroadcastReceiver
import android.content.IntentFilter
import android.content.pm.ApplicationInfo
import android.content.res.Configuration
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.inputmethodservice.InputMethodService
import android.os.Bundle
import android.util.Log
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
import androidx.core.content.ContextCompat
import java.util.concurrent.Executors
import java.util.concurrent.ConcurrentHashMap

private const val DEBUG_STATE_ACTION = "com.horace.yaboard.DEBUG_STATE"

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
    // True once a digit/symbol was typed on the symbols page; with the user
    // setting on, the next space then returns to the language keyboard.
    private var symbolsTyped = false
    private var candidates: List<Candidate> = emptyList()
    private val buffer = StringBuilder()
    private var lastCommitted = ""
    // Codes the last commit consumed; phrase-table prefix source for chips.
    private var lastCommittedCode = ""
    private var lastCorrection: Pair<String, String>? = null
    // Field-emptiness seen at the last selection update; a transition to
    // empty means the app (send button, programmatic clear) rewrote the field.
    private var fieldWasEmpty = true

    private var keyboard: KeyboardView? = null
    private var chipView: ComposeChipView? = null
    private var inputStack: LinearLayout? = null
    private var autofillRow: LinearLayout? = null
    private var clipboardPanel: ClipboardPanel? = null
    private var emojiOverlay: EmojiOverlay? = null
    private var clipListener: ClipboardManager.OnPrimaryClipChangedListener? = null
    private var voiceEngine: VoiceEngine? = null
    private var voiceActive = false
    private var voicePreparing = false
    private val engines = ConcurrentHashMap<String, PrefixEngine>()
    // Composes Gboard-style phrase candidates for the Cangjie code buffer.
    private val cangjieComposer by lazy {
        CangjieComposer(
            chars = engine("cangjie3.tsv", typoTolerance = true),
            phrases = listOf(
                engine("cangjie3-phrases.tsv"),
                engine("cangjie3-cantonese.tsv"),
            ),
            bigrams = engine("cangjie3-bigrams.tsv"),
            picked = learned::countOf,
            typed = learned::typedCount,
            suppression = learned::suppressionLevel,
        )
    }
    // Typo refinement runs off the input thread; prefix hits stay synchronous.
    private val candidateExecutor = Executors.newSingleThreadExecutor()
    private val mainHandler = Handler(Looper.getMainLooper())
    private var refinementSeq = 0L
    private var appliedTheme: KeyboardTheme? = null

    // Debug builds answer com.horace.yaboard.DEBUG_STATE broadcasts with the
    // live keyboard state as logcat text (YaBoardState / YaBoardKeys tags):
    // the scripted smoke harness verifies through this, not screenshots.
    private val debugReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            try {
                dumpDebugState()
            } catch (t: Throwable) {
                Log.e("YaBoardDbg", "state dump failed", t)
            }
        }
    }

    private val prefs by lazy { getSharedPreferences("yaboard", MODE_PRIVATE) }
    private val clipboardStore by lazy { ClipboardStore(prefs) }
    private val learned by lazy { Learned.shared(this) }
private val replacements by lazy { VoiceReplacements.shared(this) }

    // Chain typing (連打) composes several characters from one code run. Off
    // by default: one character per commit, with next-character chips after.
    private fun chainTyping(): Boolean = prefs.getBoolean("chain_typing", false)

    override fun onCreate() {
        super.onCreate()
        mode = startupMode()
        val debuggable = (applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE) != 0
        Log.d("YaBoardDbg", "onCreate debuggable=$debuggable flags=0x${Integer.toHexString(applicationInfo.flags)}")
        if (debuggable) {
            ContextCompat.registerReceiver(
                this,
                debugReceiver,
                IntentFilter(DEBUG_STATE_ACTION),
                ContextCompat.RECEIVER_EXPORTED,
            )
            Log.d("YaBoardDbg", "debug receiver registered")
        }
        syncVoiceEngine()
        // Warm the learning store and the active mode's dictionary off the
        // input thread so the first keystroke does not pay their load cost.
        Thread {
            learned
            when (mode) {
                Mode.EN -> engine("english.tsv", typoTolerance = true)
                Mode.CANGJIE -> engine("cangjie3.tsv", typoTolerance = true)
                Mode.QUICK -> engine("quick3.tsv")
            }
            if (mode.cjk) {
                engine("cangjie3-phrases.tsv")
                engine("cangjie3-cantonese.tsv")
            }
        }.start()
    }

    override fun onCreateInputView(): View {
        val theme = currentTheme()
        appliedTheme = theme
        return buildInputView(theme)
    }

    // A changed theme rebuilds the whole input view (keyboard, sheets and
    // chip band) so nothing drifts; views are cheap and state resets only on
    // the rare change.
    override fun onStartInputView(info: EditorInfo?, restarting: Boolean) {
        super.onStartInputView(info, restarting)
        val theme = currentTheme()
        if (theme != appliedTheme) {
            appliedTheme = theme
            setInputView(buildInputView(theme))
        }
        // Sheets never survive an input session change: every field starts
        // from the language keyboard.
        closePanels()
    }

    private fun currentTheme(): KeyboardTheme =
        KeyboardThemes.resolve(prefs, isNight())

    private fun isNight(): Boolean =
        (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES

    private fun buildInputView(theme: KeyboardTheme): View {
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
            setBackgroundColor(theme.toolbarBg)
            visibility = View.GONE
        }
        root.addView(
            autofillRow,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ),
        )
        // Panels replace the keyboard in its slot, so the keyboard exists
        // first: each sheet is sized to the keyboard surface height, keeping
        // the window height identical whether a panel is open or not.
        val keyboardView = KeyboardView(this, theme).also { it.listener = this }
        keyboard = keyboardView
        // The chip band stays the first row so the reserved space above the
        // visible content is the same in every state; the chip hangs in it
        // above the toolbar, Gboard style.
        chipView = ComposeChipView(this, theme)
        root.addView(
            chipView,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                chipBandHeight(),
            ),
        )
        emojiOverlay = EmojiOverlay(
            this,
            theme,
            prefs,
            onEmoji = { emoji -> currentInputConnection?.commitText(emoji, 1) },
            onToolbar = { action -> onToolbar(action) },
        ).apply { visibility = View.GONE }
        root.addView(
            emojiOverlay,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                keyboardView.surfaceHeight(),
            ),
        )
        clipboardPanel = ClipboardPanel(
            this,
            theme,
            clipboardStore,
            prefs,
            onPaste = { text ->
                currentInputConnection?.commitText(text, 1)
                closePanels()
            },
            onToolbar = { action -> onToolbar(action) },
        ).apply { visibility = View.GONE }
        root.addView(
            clipboardPanel,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                keyboardView.surfaceHeight(),
            ),
        )
        val frame = FrameLayout(this)
        frame.addView(
            keyboardView,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ),
        )
        root.addView(frame)
        keyboard?.setMode(mode.label, mode.cjk)
        window?.window?.decorView?.setBackgroundColor(0)
        // The nav bar strip under the keyboard (collapse/switch affordances)
        // belongs to the IME window; tint it to the theme and flip its icons
        // to dark on light backgrounds for contrast.
        window?.window?.navigationBarColor = theme.bg
        if (Build.VERSION.SDK_INT >= 30) {
            val light = KeyboardThemes.luminance(theme.bg) > 0.5f
            window?.window?.insetsController?.setSystemBarsAppearance(
                if (light) android.view.WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS else 0,
                android.view.WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS,
            )
        }
        return root
    }

    private fun chipBandHeight(): Int = dp(32)

    // Offset from the window top to the first opaque row. Panels live in
    // the keyboard's slot behind the same 32dp band, so a panel's top equals
    // the keyboard's top: the inset is identical in every state and the app
    // viewport never moves.
    override fun onComputeInsets(outInsets: Insets) {
        super.onComputeInsets(outInsets)
        val contentTop = when {
            autofillRow?.visibility == View.VISIBLE -> autofillRow?.top ?: 0
            emojiOverlay?.visibility == View.VISIBLE -> emojiOverlay?.top ?: 0
            clipboardPanel?.visibility == View.VISIBLE -> clipboardPanel?.top ?: 0
            else -> chipBandHeight()
        }
        outInsets.contentTopInsets = contentTop
        outInsets.visibleTopInsets = contentTop
    }

    // The composing chip hides while a panel is open; the band keeps its
    // 32dp so the window never resizes between keyboard and panel states.
    private fun updateChipVisibility() {
        val panelOpen = emojiOverlay?.visibility == View.VISIBLE ||
            clipboardPanel?.visibility == View.VISIBLE
        chipView?.visibility = if (panelOpen) View.INVISIBLE else View.VISIBLE
    }
    override fun onWindowShown() {
        super.onWindowShown()
        // Re-apply the startup choice on every relaunch so settings changes
        // land without restarting the IME process, and always reopen on a
        // language keyboard, never the symbols page.
        mode = startupMode()
        closePanels()
        symbolsOn = false
        symbolsTyped = false
        keyboard?.setSymbols(false)
        keyboard?.setMode(mode.label, mode.cjk)
        syncVoiceEngine()
        val cm = getSystemService(CLIPBOARD_SERVICE) as ClipboardManager
        if (clipListener == null) {
            clipListener = ClipboardManager.OnPrimaryClipChangedListener { captureClip() }
            cm.addPrimaryClipChangedListener(clipListener)
        }
        captureClip()
    }

    override fun onWindowHidden() {
        super.onWindowHidden()
        // Dictation must not outlive the visible keyboard: the mic and decoder
        // would otherwise keep running unseen until the 5s silence timer fires.
        if (voiceActive) stopVoice()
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
        if (clipboardStore.add(text) && clipboardPanel?.visibility == View.VISIBLE) {
            clipboardPanel?.reload()
        }
    }

    override fun onDestroy() {
        if (applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE != 0) {
            unregisterReceiver(debugReceiver)
        }
        candidateExecutor.shutdownNow()
        voiceEngine?.release()
        voiceEngine = null
        learned.flush()
        super.onDestroy()
    }

    // One logcat line per tag: YaBoardState carries the editing state as
    // JSON, YaBoardKeys the visible key centers for ime-key.ps1 taps.
    private fun dumpDebugState() {
        val before = currentInputConnection?.getTextBeforeCursor(48, 0)?.toString() ?: ""
        val after = currentInputConnection?.getTextAfterCursor(48, 0)?.toString() ?: ""
        val cands = candidates.joinToString("|") { it.word }
        fun esc(s: String) = s.replace("\\", "\\\\")
            .replace("\"", "\\\"")
            .replace("\n", "\\n")
            .replace("\r", "\\r")
            .replace("\t", "\\t")
        Log.i(
            "YaBoardState",
            "{\"mode\":\"${mode.persist}\",\"buffer\":\"${esc(buffer.toString())}\"," +
                "\"candidates\":\"${esc(cands)}\",\"before\":\"${esc(before)}\",\"after\":\"${esc(after)}\"}",
        )
        Log.i("YaBoardKeys", keyboard?.debugKeyCenters() ?: "")
    }

    override fun onStartInput(attribute: EditorInfo?, restarting: Boolean) {
        super.onStartInput(attribute, restarting)
        closePanels()
        keyboard?.hapticsEnabled = prefs.getBoolean("haptics", false)
        if (!restarting) {
            lastCommitted = ""
            lastCorrection = null
            clearBuffer()
        }
        clearAutofillRow()
        checkExternalClear()
        updateEnterIcon()
    }

    // Gboard behavior: app-side actions (send button, programmatic clear)
    // rewrite the field without IME edits, arriving as a selection update or
    // a full input restart. Either way, a field that just went empty means
    // composing state and last-word chips are stale, so drop them.
    private fun checkExternalClear() {
        val fieldEmpty = isFieldEmpty()
        if (!fieldWasEmpty && fieldEmpty) {
            clearBuffer()
            lastCommitted = ""
            lastCommittedCode = ""
            lastCorrection = null
            refreshCandidates()
        }
        fieldWasEmpty = fieldEmpty
    }

    // Selection updates additionally catch apps that remove the composing
    // span (field rewrite) without restarting the input connection, and
    // re-extract the word at the cursor so the strip keeps suggesting it
    // after a cursor move (Gboard-style editing).
    override fun onUpdateSelection(
        oldSelStart: Int,
        oldSelEnd: Int,
        newSelStart: Int,
        newSelEnd: Int,
        candidatesStart: Int,
        candidatesEnd: Int,
    ) {
        super.onUpdateSelection(oldSelStart, oldSelEnd, newSelStart, newSelEnd, candidatesStart, candidatesEnd)
        if (voiceActive) return // voice owns the composing span
        if (mode == Mode.EN && buffer.isNotEmpty() && candidatesStart == -1) clearBuffer()
        checkExternalClear()
        extractWordAtCursor(newSelStart, newSelEnd, candidatesStart)
    }

    // After a cursor move the composing region is gone and the strip would
    // go blank; re-extract the word the cursor rests on into the composing
    // state. Skips selections, private fields, CJK code buffers and sheets.
    private fun extractWordAtCursor(selStart: Int, selEnd: Int, candidatesStart: Int) {
        if (mode != Mode.EN || symbolsOn) return
        if (emojiOverlay?.visibility == View.VISIBLE || clipboardPanel?.visibility == View.VISIBLE) return
        if (candidatesStart >= 0) return // composing region owned (ours while typing)
        if (selStart != selEnd) return // selection highlight, not a cursor
        if (buffer.isNotEmpty()) return // typing state owns the strip
        if (!fieldSupportsReentry()) return
        val ic = currentInputConnection ?: return
        val before = ic.getTextBeforeCursor(48, 0)?.toString() ?: return
        val after = ic.getTextAfterCursor(48, 0)?.toString() ?: return
        val word = WordAtCursor.at(before, after) ?: return
        ic.setComposingRegion(selStart - word.length, selStart)
        buffer.append(word)
        capitalizeFirst = false
        chipView?.code = ""
        refreshCandidates()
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
        val icon = when (enterActionId(currentInputEditorInfo)) {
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
            symbolsTyped = true
            return
        }
        // Comma and period are word terminators, not word content: the typed
        // word gets its normal commit (autocorrect for English, top candidate
        // for Chinese) and the punctuation lands right after it. With nothing
        // buffered the punctuation goes straight into the field, like space.
        if (output == "," || output == ".") {
            lastCorrection = null
            if (buffer.isNotEmpty()) {
                if (mode == Mode.EN) {
                    commitFinal(displayWord(EnglishSuggestions.snap(engine("english.tsv", typoTolerance = true), learned, buffer.toString())))
                } else {
                    val top = candidates.firstOrNull()
                    val learn = top != null && top.fromExact && top.consumed == buffer.length
                    commitCjk(
                        top?.word ?: buffer.toString(),
                        top?.consumed?.takeIf { it > 0 } ?: buffer.length,
                        learn,
                    )
                }
            }
            currentInputConnection?.commitText(output, 1)
            clearBuffer()
            refreshCandidates()
            return
        }
        // Chain typing off: a code run holds one character, so letters past
        // the Cangjie max never extend the buffer (space commits it).
        if (mode == Mode.CANGJIE && !chainTyping() && buffer.length >= CangjieComposer.MAX_CODE) return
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
        currentInputConnection?.commitText(text, 1)
    }

    override fun onBackspace() {
        if (buffer.isNotEmpty()) {
            lastCorrection = null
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
            val revert = lastCorrection
            lastCorrection = null
            if (mode == Mode.EN) {
                val before = currentInputConnection
                    ?.getTextBeforeCursor(48, 0)?.toString() ?: ""
                val typed = EnglishBackspace.revertTarget(before, revert)
                if (typed != null) {
                    currentInputConnection?.deleteSurroundingText(typed.length + 1, 0)
                    buffer.append(typed)
                    updateComposing()
                    chipView?.code = ""
                    refreshCandidates()
                    return
                }
            }
            sendDownUpKeyEvents(KeyEvent.KEYCODE_DEL)
        }
    }

    // Re-entry never touches private editors: passwords must stay unread,
    // and TYPE_NULL fields expect raw key events, not composing text.
    private fun fieldSupportsReentry(): Boolean {
        val info = currentInputEditorInfo ?: return false
        if ((info.inputType and EditorInfo.TYPE_MASK_CLASS) != EditorInfo.TYPE_CLASS_TEXT) return false
        val variation = info.inputType and EditorInfo.TYPE_MASK_VARIATION
        return variation != EditorInfo.TYPE_TEXT_VARIATION_PASSWORD &&
            variation != EditorInfo.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD &&
            variation != EditorInfo.TYPE_TEXT_VARIATION_WEB_PASSWORD
    }

    override fun onMode() {
        if (voiceActive) stopVoice()
        mode = if (mode == Mode.EN) chosenCjk() else Mode.EN
        prefs.edit().putString("mode", mode.persist).apply()
        lastCommitted = ""
        lastCommittedCode = ""
        lastCorrection = null
        clearBuffer()
        keyboard?.setMode(mode.label, mode.cjk)
        syncVoiceEngine()
    }

    // The language key toggles EN with the one enabled Chinese mode
    // (Cangjie 3 by default; Quick can be picked in YaBoard settings).
    private fun chosenCjk(): Mode =
        Mode.entries.firstOrNull { it.cjk && it.persist == prefs.getString("cjk", null) }
            ?: Mode.CANGJIE

    // The startup setting picks the keyboard shown on relaunch; "LAST" keeps
    // whatever mode the globe key last toggled to.
    private fun startupMode(): Mode =
        Mode.entries.firstOrNull {
            it.persist == startupModePersist(
                prefs.getString("startup_mode", null),
                prefs.getString("mode", null),
                prefs.getString("cjk", null),
            )
        } ?: Mode.EN

    override fun onSpace() {
        // Space closes a number/symbol run: commit the space and return to the
        // language keyboard (opt-out setting), so typing flows back to letters.
        if (symbolsOn) {
            currentInputConnection?.commitText(" ", 1)
            if (symbolsTyped && prefs.getBoolean("symbols_return", true)) {
                symbolsOn = false
                keyboard?.setSymbols(false)
            }
            symbolsTyped = false
            refreshCandidates()
            return
        }
        when {
            mode == Mode.EN -> {
                if (buffer.isNotEmpty()) {
                    // Fast typing commits the typed spelling; a misspelling
                    // snaps to the best dictionary candidate, and a backspace
                    // right after can undo the snap.
                    val typed = displayWord(buffer.toString())
                    val corrected = displayWord(EnglishSuggestions.snap(engine("english.tsv", typoTolerance = true), learned, buffer.toString()))
                    lastCorrection = if (corrected != typed) typed to corrected else null
                    commitFinal(corrected, trailingSpace = true)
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
                val top = candidates.firstOrNull()
                // Space commits the top candidate; only an exact full-code
                // match teaches the learner, so partial soup committed in a
                // hurry can never poison later rankings.
                val learn = top != null && top.fromExact && top.consumed == buffer.length
                commitCjk(
                    top?.word ?: buffer.toString(),
                    top?.consumed?.takeIf { it > 0 } ?: buffer.length,
                    learn,
                )
            }
            else -> currentInputConnection?.commitText(" ", 1)
        }
        refreshCandidates()
    }

    override fun onEnter() {
        if (emojiOverlay?.visibility == View.VISIBLE) return
        if (clipboardPanel?.visibility == View.VISIBLE) return
        lastCorrection = null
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
        val action = enterActionId(currentInputEditorInfo)
        if (action != null) {
            currentInputConnection?.performEditorAction(action)
        } else if (currentInputEditorInfo?.inputType == EditorInfo.TYPE_NULL) {
            // TYPE_NULL editors expect hardware-style key events, not text commits.
            sendDownUpKeyEvents(KeyEvent.KEYCODE_ENTER)
        } else {
            currentInputConnection?.commitText("\n", 1)
        }
    }

    override fun onCandidate(word: String) {
        if (emojiOverlay?.visibility == View.VISIBLE) return
        if (clipboardPanel?.visibility == View.VISIBLE) return
        lastCorrection = null
        if (mode == Mode.EN) {
            commitFinal(displayWord(word), trailingSpace = true)
            clearBuffer()
        } else {
            val consumed = candidates.firstOrNull { it.word == word }?.consumed?.takeIf { it > 0 }
                ?: buffer.length
            commitCjk(word, consumed, learn = true)
        }
        refreshCandidates()
    }

    override fun onSymbolsToggle() {
        if (emojiOverlay?.visibility == View.VISIBLE) return
        if (clipboardPanel?.visibility == View.VISIBLE) return
        symbolsOn = !symbolsOn
        symbolsTyped = false
        clearBuffer()
        keyboard?.setSymbols(symbolsOn)
    }

    override fun onToolbar(action: ToolbarAction) {
        Log.d("YaBoardDbg", "onToolbar $action")
        // Mic and settings drive the keyboard strip and voice bar, which
        // hide with the keyboard while a sheet is open; return to the
        // keyboard first.
        if (action == ToolbarAction.MIC || action == ToolbarAction.SETTINGS) closePanels()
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

    // The emoji sheet takes the keyboard's slot: the keyboard hides while
    // the sheet fills the keyboard surface, so nothing above or below moves.
    // Re-tapping EMOJI closes; CLIPBOARD swaps sheets in place.
    private fun toggleEmojiOverlay() {
        val showing = emojiOverlay?.visibility == View.VISIBLE
        closePanels()
        if (showing) return
        currentInputConnection?.finishComposingText()
        clearBuffer()
        emojiOverlay?.reset()
        emojiOverlay?.visibility = View.VISIBLE
        keyboard?.visibility = View.GONE
        keyboard?.setActiveToolbar(ToolbarAction.EMOJI)
        updateChipVisibility()
        // Rebuild after the first layout pass: children added before the view
        // is attached can miss the initial draw on a cold IME process.
        emojiOverlay?.post { emojiOverlay?.refresh() }
    }

    private fun closePanels() {
        clipboardPanel?.visibility = View.GONE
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
        keyboard?.visibility = View.GONE
        keyboard?.setActiveToolbar(ToolbarAction.CLIPBOARD)
        updateChipVisibility()
    }

    private fun refreshCandidates() {
        // Bumped on every refresh so a late refinement can never overwrite a
        // newer strip state (next-word chips after a commit included).
        refinementSeq += 1
        val query = buffer.toString().lowercase()
        candidates = when {
            buffer.isNotEmpty() -> when (mode) {
                Mode.EN -> if (query.none { it.isLetter() }) {
                    // Digits and symbols are literal content: no completion,
                    // no typo scan, the typed string is the only chip.
                    listOf(Candidate(query, 1e9, literal = true))
                } else EnglishSuggestions.strip(
                    engine("english.tsv", typoTolerance = true),
                    learned,
                    query,
                    displayWord(buffer.toString()),
                    typoScan = false,
                ).also { scheduleTypoRefinement(query) }
                Mode.CANGJIE -> cangjieComposer.candidates(query, chainTyping = chainTyping())
                Mode.QUICK -> engine("quick3.tsv")
                    .candidates(query, learned::countOf)
                    .applySuppression(learned::suppressionLevel)
            }
            lastCommitted.isNotEmpty() -> nextChips()
            else -> emptyList()
        }
        keyboard?.setCandidates(candidates)
    }

    // The full-dictionary typo scan is the one expensive lookup; it runs on a
    // worker and lands on the strip only if this word is still being typed.
    private fun scheduleTypoRefinement(query: String) {
        if (query.length < 3) return // the scan never triggers below 3 characters
        val seq = refinementSeq
        val typed = displayWord(buffer.toString())
        candidateExecutor.execute {
            val refined =
                EnglishSuggestions.strip(engine("english.tsv", typoTolerance = true), learned, query, typed, typoScan = true)
            mainHandler.post {
                if (seq == refinementSeq) {
                    candidates = refined
                    keyboard?.setCandidates(refined)
                }
            }
        }
    }

    // After a commit the strip shows next-word chips: learned bigrams first,
    // then phrase-table continuations of what was just typed (聖 surfaces
    // 誕 from 聖誕), then the hand-curated Chinese predictions.
    private fun nextChips(): List<Candidate> {
        val chips = ArrayList<Candidate>()
        for ((word, count) in learned.nextWords(lastCommitted)) {
            chips.add(Candidate(word, if (mode.cjk) Learned.BIGRAM_SCORE * count else count.toDouble()))
        }
        if (mode.cjk) {
            for (word in cangjieComposer.continuationChips(lastCommitted, lastCommittedCode)) {
                if (chips.none { it.word == word }) chips.add(Candidate(word, Learned.BIGRAM_SCORE / 2))
            }
            for (word in Predictions.forWord(lastCommitted)) {
                if (chips.none { it.word == word }) chips.add(Candidate(word, 1.0))
            }
        }
        return chips.applySuppression(learned::suppressionLevel)
    }

    override fun onCandidateAction(word: String, action: CandidateAction) {
        if (emojiOverlay?.visibility == View.VISIBLE) return
        if (clipboardPanel?.visibility == View.VISIBLE) return
        when (action) {
            CandidateAction.SUGGEST_LESS -> learned.setSuppressed(word, banned = false)
            CandidateAction.NEVER -> learned.setSuppressed(word, banned = true)
            CandidateAction.FORGET_CODE -> {
                // Drop only this code's learned combo; the phrase keeps its
                // dictionary weight under every other code.
                val consumed = candidates.firstOrNull { it.word == word }?.consumed?.takeIf { it > 0 } ?: return
                learned.removeTypedPair(buffer.take(consumed).toString().lowercase(), word)
            }
        }
        refreshCandidates()
    }

    // Commits a Chinese composition (phrase or char chain). Learning fires
    // only when [learn] says the commit was a deliberate exact pick: the
    // word, its adjacent char pairs for next-word chips, on a full code the
    // combo itself, and the pair with the previously committed character or
    // phrase (bigram ranks the next-chips strip; the joined phrase lands in
    // the learned phrase list). Codes the candidate did not consume keep
    // composing, Gboard style. The code preview lives on the keyboard's own
    // row, never in the field.
    private fun commitCjk(word: String, consumed: Int, learn: Boolean) {
        // The pair must be the previous commit against this one; lastCommitted
        // is reassigned below, so capture it first.
        val prevCommit = lastCommitted
        currentInputConnection?.commitText(word, 1)
        lastCommitted = word
        val take = consumed.coerceAtMost(buffer.length)
        val code = buffer.take(take).toString()
        lastCommittedCode = code
        if (learn) {
            learned.learnWord(word)
            for (i in 0 until word.length - 1) {
                learned.learnBigram(word[i].toString(), word[i + 1].toString())
            }
            if (take == buffer.length) learned.learnTyped(code, word)
            if (prevCommit.isNotEmpty()) {
                learned.learnBigram(prevCommit, word)
                learned.learnPhrase(prevCommit + word)
            }
        }
        buffer.delete(0, take)
        if (buffer.isEmpty()) clearBuffer() else {
            chipView?.code = buffer.map { Layouts.radicals[it] ?: it }.joinToString("")
        }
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

    private fun clearBuffer() {
        if (mode == Mode.EN) currentInputConnection?.finishComposingText()
        buffer.setLength(0)
        capitalizeFirst = false
        candidates = emptyList()
        keyboard?.setCandidates(emptyList())
        chipView?.code = ""
    }

    private fun isFieldEmpty(): Boolean {
        val ic = currentInputConnection ?: return true
        return ic.getTextBeforeCursor(1, 0).isNullOrEmpty() && ic.getTextAfterCursor(1, 0).isNullOrEmpty()
    }

    private fun consumeShift() {
        if (shift && !capsLock) shift = false
    }

    // The selected typing mode chooses the offline ASR model automatically.
    private fun syncVoiceEngine() {
        val target = if (mode == Mode.EN) VoiceMode.ENGLISH else VoiceMode.CANTONESE
        if (voiceEngine?.mode != target) {
            voiceEngine?.release()
            voicePreparing = false
            voiceEngine = VoiceEngine(
                this,
                target,
                onStatus = { text -> keyboard?.setVoiceStatus(text) },
                onLevel = { level -> keyboard?.setVoiceLevel(level) },
                onPartial = ::voicePartial,
                onFinal = ::voiceFinal,
                onStopped = ::voiceStopped,
                onSetupDone = ::voiceSetupDone,
            )
        }
    }

    // Gboard-style continuous dictation: keyboard stays visible, live text goes
    // into the field, and the active mic button stops recognition. Setup
    // (mic permission, model download) keeps the strip visible with status
    // text; the waveform only appears once dictation actually starts.
    private fun startVoice() {
        if (voiceActive) return
        val engine = voiceEngine ?: return
        Log.d("YaBoardDbg", "startVoice engine=${engine.mode}")
        voicePreparing = true
        keyboard?.setVoice(true, "Checking voice model…")
        if (!engine.ensureModel()) return
        voicePreparing = false
        voiceActive = true
        engine.start()
        keyboard?.setVoiceListening(true)
    }

    // Setup finished off-thread. Success goes straight into dictation so the
    // waveform appears without a second tap; failure leaves the error on the
    // strip for a manual retry tap.
    private fun voiceSetupDone(ok: Boolean) {
        if (!voicePreparing) return // canceled via back arrow, or mode switched
        voicePreparing = false
        if (ok && isInputViewShown) startVoice()
    }

    private fun stopVoice() {
        voiceActive = false
        voicePreparing = false
        voiceEngine?.stop()
        currentInputConnection?.finishComposingText()
        keyboard?.setVoiceListening(false)
        keyboard?.setVoice(false, "")
    }

    private fun voiceStopped() {
        voiceActive = false
        voicePreparing = false
        currentInputConnection?.finishComposingText()
        keyboard?.setVoiceListening(false)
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
        val replaced = replacements.apply(cleaned)
        // Learned phrases and words fix recurring recognition errors; the
        // corrected text is what gets committed and learned.
        val corrected = learned.correctVoice(replaced, chinese = mode.cjk)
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
private class ComposeChipView(context: Context, theme: KeyboardTheme) : View(context) {
    var code: String = ""
        set(value) {
            field = value
            invalidate()
        }

    private val density = context.resources.displayMetrics.density
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = theme.accent
        textSize = 16 * context.resources.displayMetrics.density
    }
    private val pillPaint = Paint().apply { color = theme.pill }
    private val linePaint = Paint().apply {
        color = theme.accent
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

// Gboard rule: Enter inserts a newline unless the editor offers an action
// that may replace it. The framework sets IME_FLAG_NO_ENTER_ACTION on
// multiline fields, so a chat box newlines instead of firing SEND.
fun enterActionId(info: EditorInfo?): Int? {
    if (info == null) return null
    if (info.imeOptions.and(EditorInfo.IME_FLAG_NO_ENTER_ACTION) != 0) return null
    if (info.actionLabel != null) return info.actionId
    val action = info.imeOptions.and(EditorInfo.IME_MASK_ACTION)
    return action.takeIf { it != EditorInfo.IME_ACTION_NONE }
}
