package com.horace.yaboard

import android.content.Context
import android.graphics.Canvas
import android.graphics.drawable.Drawable
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.text.TextUtils
import android.text.TextPaint
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import kotlin.math.max
import kotlin.math.min

data class Candidate(
    val word: String,
    val score: Double,
    val consumed: Int = 0,
    // True when the candidate matched a dictionary key exactly; commits of
    // anything else never reach the learner.
    val fromExact: Boolean = false,
    // True for the literal what-you-typed chip. It never arms the action
    // menu, and suppression keeps it visible: banning a dictionary word must
    // not hide the user's own composition.
    val literal: Boolean = false,
)

// Actions behind the strip chip's long-press menu. SUGGEST_LESS demotes the
// word to the end of every candidate list; NEVER hides it outright.
enum class CandidateAction { SUGGEST_LESS, NEVER, FORGET_CODE }

interface KeyboardListener {
    fun onKey(output: String)
    fun onAlt(text: String)
    fun onShift()
    fun onBackspace()
    fun onMode()
    fun onSpace()
    fun onEnter()
    fun onCandidate(word: String)
    fun onCandidateAction(word: String, action: CandidateAction)
    fun onSymbolsToggle()
    fun onToolbar(action: ToolbarAction)
}

class KeyboardView(context: Context, private val theme: KeyboardTheme) : View(context) {

    var listener: KeyboardListener? = null
    // Off by default; ImeService mirrors the "haptics" setting each session.
    var hapticsEnabled = false

    private var symbolsOn = false
    private var cjkMode = false
    private var shift = false
    private var candidates: List<Candidate> = emptyList()
    private var allCandidates: List<Candidate> = emptyList()
    private var suggestionsExpanded = false
    // When set, the strip shows the toolbar even though candidates exist.
    // The strip's left arrow sets it; a refreshed candidate list clears it.
    private var toolbarMode = false
    private val panelRects = ArrayList<Pair<Candidate, RectF>>()
    private var modeLabel = "EN"
    private var enterIcon = EnterIcon.ENTER
    private var activeToolbar: ToolbarAction? = null

    private val rows get() =
        when {
            !symbolsOn -> Layouts.letters()
            symbolsPage == 0 -> Layouts.symbols()
            else -> Layouts.symbolsExtra()
        }
    private val keyRects = ArrayList<KeyRect>()
    private val candRects = ArrayList<Pair<Candidate, RectF>>()
    private val toolbarRects = ArrayList<Pair<ToolbarAction, RectF>>()
    private val pointerKey = HashMap<Int, KeyRect>()
    private val pointerCand = HashMap<Int, Candidate>()
    // Per-pointer key that already committed at touch-down; cleared once the
    // finger drags off it so a sliding gesture never fires further keys.
    private val committedKeys = HashMap<Int, KeyRect>()
    private var voiceActive = false
    private var voiceStatus = ""
    private var voiceListening = false
    private var voiceLevel = 0f
    private val voiceBackRect = RectF()
    private val voicePillRect = RectF()
    // Rolling amplitude history: one sample lands per 50ms tick, newest at
    // voiceHead, drawn right to left so the timeline flows away from the mic.
    private var voiceHistory = FloatArray(0)
    private var voiceHead = 0
    private var lastSampleAt = 0f
    // Last frame time of the ~20fps voice wave loop.
    private var lastVoiceFrame = 0L
    private var shiftLock = false
    private var symbolsPage = 0
    private var longPressKey: KeyRect? = null
    private var longPressPointer = -1
    private var longPressAlt: String? = null
    // Strip chip long-press: arms on touch-down, opens the action menu at
    // 400ms; the arming finger's later release must not commit the chip.
    private var armCand: Candidate? = null
    private var armCandPointer = -1
    private var actionMenu: CandidateMenu? = null
    private var menuPressed = -1
    private val iconCache = HashMap<Int, Drawable?>()
    private val repeatHandler = Handler(Looper.getMainLooper())
    private var repeatRunnable: Runnable? = null
    private val density = resources.displayMetrics.density

    // Key geometry matched to Gboard (52dp keys, 4dp row gap); the toolbar
    // strip matches Gboard's 48dp and sits flush with the top of the
    // keyboard surface.
    private val keyHeight = 52f * density
    private val stripHeight = 48f * density
    private val gap = 4f * density
    private val pad = 7f * density
    private val corner = 10f * density

    private val bgPaint = Paint().apply { color = theme.bg }
    private val toolbarBgPaint = Paint().apply { color = theme.toolbarBg }
    private val pillPaint = Paint().apply { color = theme.pill }
    private val accentPaint = Paint().apply { color = theme.accent }
    private val pressedPaint = Paint().apply { color = theme.pressed }
    // TextPaint so TextUtils.ellipsize accepts it for the voice strip.
    private val candPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        color = theme.text
        textAlign = Paint.Align.CENTER
    }
    private val candAccentPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = theme.accentText
        textAlign = Paint.Align.CENTER
    }
    private val iconPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = theme.hint
        textAlign = Paint.Align.CENTER
    }
    private val wavePaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val dividerPaint = Paint().apply { color = theme.pressed; strokeWidth = density }
    private val underlinePaint = Paint().apply { color = theme.accentText }
    private val keyPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = theme.text
        textAlign = Paint.Align.CENTER
        typeface = Typeface.DEFAULT
    }
    private val hintPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = theme.hint }

    private class KeyRect(val key: Key, val hit: RectF, val draw: RectF)

    init {
        textPaints()
        minimumHeight = calcHeight()
    }

    private fun calcHeight(): Int =
        (pad + panelBlock() + stripHeight + 4 * keyHeight + 3 * gap).toInt()

    // Stable keyboard surface height, without the expanded-suggestion block.
    // Panels size themselves to this so the IME window height never changes.
    fun surfaceHeight(): Int = (pad + stripHeight + 4 * keyHeight + 3 * gap).toInt()

    // Expanded suggestions add two key-sized rows above the toolbar strip, so
    // the keyboard below never moves or resizes when the panel opens.
    private fun panelBlock(): Float = if (suggestionsExpanded) 2 * (keyHeight + gap) else 0f

    // Toolbar starts flush at the surface top (Gboard style); the pad applies
    // only to the bottom edge below the last key row.
    private fun contentTop(): Float = panelBlock()

    private fun textPaints() {
        keyPaint.textSize = keyHeight * 0.40f
        hintPaint.textSize = keyHeight * 0.22f
        candPaint.textSize = stripHeight * 0.44f
        candAccentPaint.textSize = stripHeight * 0.44f
        iconPaint.textSize = stripHeight * 0.46f
        underlinePaint.strokeWidth = density
    }

    private val micRect = RectF()

    fun setShift(on: Boolean, lock: Boolean = false) {
        shift = on
        shiftLock = lock
        invalidate()
    }

    fun setMode(label: String, cjk: Boolean) {
        modeLabel = label
        cjkMode = cjk
        invalidate()
    }

    fun setEnterIcon(icon: EnterIcon) {
        enterIcon = icon
        invalidate()
    }

    // Accent pill behind the toolbar icon whose page (emoji sheet) is open.
    fun setActiveToolbar(action: ToolbarAction?) {
        activeToolbar = action
        invalidate()
    }

    fun setSymbols(on: Boolean) {
        symbolsOn = on
        symbolsPage = 0
        layoutKeys()
        invalidate()
    }

    private fun icon(res: Int): Drawable? =
        iconCache.getOrPut(res) { context.getDrawable(res)?.mutate() }

    private fun drawIcon(canvas: Canvas, res: Int, cx: Float, cy: Float, size: Float, tint: Int) {
        val d = icon(res) ?: return
        d.setTint(tint)
        d.setBounds(
            (cx - size / 2).toInt(),
            (cy - size / 2).toInt(),
            (cx + size / 2).toInt(),
            (cy + size / 2).toInt(),
        )
        d.draw(canvas)
    }

    private fun tap() {
        if (hapticsEnabled) performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
    }

    // Long-press alternates: digits on EN letter keys (their hints), the
    // latin letter on CJK keys. Fires after 400ms; releasing on the key
    // commits the alternate instead of the primary output.
    private fun altFor(kr: KeyRect): String? = when {
        kr.key.kind != KeyKind.CHAR -> null
        cjkMode -> kr.key.output.takeIf { it.length == 1 }
        kr.key.hint.isNotEmpty() && kr.key.hint != kr.key.label -> kr.key.hint
        else -> null
    }

    private val longPressRunnable = Runnable {
        val kr = longPressKey
        val alt = kr?.let { altFor(it) }
        if (kr != null && alt != null) {
            longPressAlt = alt
            tap()
            invalidate()
        }
    }

    private val candLongPressRunnable = Runnable {
        val cand = armCand ?: return@Runnable
        armCand = null
        armCandPointer = -1
        openActionMenu(cand)
    }

    private fun clearLongPress() {
        repeatHandler.removeCallbacks(longPressRunnable)
        if (longPressAlt != null) {
            // The popup floats above its key: damage its band, not the whole
            // surface. Bounds mirror drawLongPressPopup.
            longPressKey?.draw?.let { r ->
                val left = r.centerX() - keyHeight * 0.45f
                val right = r.centerX() + keyHeight * 0.45f
                invalidateRect(RectF(left, r.top - keyHeight * 0.8f - 6f * density, right, r.top))
            }
            longPressAlt = null
        }
        longPressKey = null
        longPressPointer = -1
    }

    private fun armCandLongPress(cand: Candidate, pointer: Int) {
        if (cand.literal || actionMenu != null) return
        armCand = cand
        armCandPointer = pointer
        repeatHandler.postDelayed(candLongPressRunnable, 400)
    }

    private fun clearCandArm() {
        repeatHandler.removeCallbacks(candLongPressRunnable)
        armCand = null
        armCandPointer = -1
    }

    private fun CandidateAction.label(): String = when (this) {
        CandidateAction.SUGGEST_LESS -> "Suggest less"
        CandidateAction.NEVER -> "Never suggest"
        CandidateAction.FORGET_CODE -> "Forget this code"
    }

    // Menu floats below the strip over the keyboard body, aligned to the
    // chip; CJK adds the per-code forget for learned typed combos.
    private fun openActionMenu(cand: Candidate) {
        val items = buildList {
            add(CandidateAction.SUGGEST_LESS)
            add(CandidateAction.NEVER)
            if (cjkMode) add(CandidateAction.FORGET_CODE)
        }
        keyPaint.textSize = stripHeight * 0.30f
        val row = 44f * density
        val menuWidth = minOf(
            items.maxOf { keyPaint.measureText(it.label()) } + pad * 3,
            width - pad * 2,
        )
        val chip = candRects.firstOrNull { it.first == cand }?.second
            ?: panelRects.firstOrNull { it.first == cand }?.second
        val left = (chip?.left ?: pad).coerceIn(pad, width - pad - menuWidth)
        // Anchor under the pressed chip; keep the whole menu on the keyboard
        // surface when the chip sits near the bottom of a tall panel.
        val menuHeight = items.size * row
        val top = ((chip?.bottom ?: contentTop() + stripHeight) + gap)
            .coerceAtMost(height - pad - menuHeight)
        val itemRects = items.mapIndexed { i, _ ->
            RectF(left, top + i * row, left + menuWidth, top + (i + 1) * row)
        }
        actionMenu = CandidateMenu(cand, items, RectF(left, top, left + menuWidth, top + menuHeight), itemRects)
        menuPressed = -1
        tap()
        invalidate()
    }

    private fun dismissActionMenu() {
        val menu = actionMenu ?: return
        actionMenu = null
        menuPressed = -1
        invalidateRect(menu.bounds)
    }

    // While the menu is open every touch routes here: an item press
    // highlights it, its release fires the action, a press outside dismisses.
    private fun handleMenuTouch(event: MotionEvent) {
        val menu = actionMenu
        val x = event.getX(event.actionIndex)
        val y = event.getY(event.actionIndex)
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN -> {
                val index = menu?.itemRects?.indexOfFirst { it.contains(x, y) } ?: -1
                if (index < 0) {
                    dismissActionMenu()
                } else {
                    menuPressed = index
                    tap()
                    menu?.let { invalidateRect(it.bounds) }
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP -> {
                val pressed = menuPressed
                menuPressed = -1
                if (menu != null && pressed >= 0 && pressed < menu.items.size &&
                    menu.itemRects[pressed].contains(x, y)
                ) {
                    dismissActionMenu()
                    listener?.onCandidateAction(menu.cand.word, menu.items[pressed])
                } else {
                    menu?.let { invalidateRect(it.bounds) }
                }
                pointerCand.clear()
            }
            MotionEvent.ACTION_CANCEL -> {
                menuPressed = -1
                pointerCand.clear()
                menu?.let { invalidateRect(it.bounds) }
            }
        }
    }

    private fun drawActionMenu(canvas: Canvas) {
        val menu = actionMenu ?: return
        canvas.drawRoundRect(menu.bounds, corner, corner, pillPaint)
        keyPaint.textSize = stripHeight * 0.30f
        // Labels sit left-aligned inside rows; keyPaint centers by default
        // for the keyboard body, so flip and restore around the draws.
        keyPaint.textAlign = Paint.Align.LEFT
        val padX = pad * 1.5f
        menu.itemRects.forEachIndexed { i, rect ->
            if (i == menuPressed) canvas.drawRoundRect(rect, corner, corner, pressedPaint)
            val label = menu.items[i].label()
            canvas.drawText(label, rect.left + padX, rect.centerY() - (keyPaint.descent() + keyPaint.ascent()) / 2, keyPaint)
        }
        keyPaint.textAlign = Paint.Align.CENTER
    }

    private class CandidateMenu(
        val cand: Candidate,
        val items: List<CandidateAction>,
        val bounds: RectF,
        val itemRects: List<RectF>,
    )

    private fun drawLongPressPopup(canvas: Canvas) {
        val kr = longPressKey ?: return
        val alt = longPressAlt ?: return
        val w = keyHeight * 0.9f
        val h = keyHeight * 0.8f
        val rect = RectF(
            kr.draw.centerX() - w / 2,
            kr.draw.top - h - 6f * density,
            kr.draw.centerX() + w / 2,
            kr.draw.top - 6f * density,
        )
        canvas.drawRoundRect(rect, corner, corner, pressedPaint)
        keyPaint.textSize = keyHeight * 0.42f
        val label = if (!cjkMode && alt.length == 1 && shift) alt.uppercase() else alt
        canvas.drawText(label, rect.centerX(), rect.centerY() - (keyPaint.descent() + keyPaint.ascent()) / 2, keyPaint)
    }

    // Voice mode: strip turns into the Gboard voice bar, keyboard stays usable.
    fun setVoice(active: Boolean, status: String) {
        voiceActive = active
        voiceStatus = status
        if (!active) {
            voiceListening = false
            voiceHistory = FloatArray(0)
        }
        invalidateRect(stripRect())
    }

    /** Setup progress text; strip visibility is owned by setVoice. */
    fun setVoiceStatus(status: String) {
        voiceStatus = status
        invalidateRect(stripRect())
    }

    /** Live mic level, 0..1; drives the waveform bars while listening. */
    fun setVoiceLevel(level: Float) {
        voiceLevel = level.coerceIn(0f, 1f)
    }

    /** Dictation is actually capturing: bars replace the status text. */
    fun setVoiceListening(listening: Boolean) {
        voiceListening = listening
        invalidateRect(stripRect())
    }

    fun setCandidates(list: List<Candidate>) {
        dismissActionMenu()
        clearCandArm()
        toolbarMode = false
        allCandidates = list
        candidates = list.take(5)
        if (list.isEmpty()) suggestionsExpanded = false
        layoutCandidates()
        layoutPanel()
        // calcHeight only changes when the expanded panel toggles; setting
        // minimumHeight unconditionally would relayout the IME window on
        // every keystroke.
        val height = calcHeight()
        if (minimumHeight != height) minimumHeight = height
        // Typing changes the strip (and the panel, when expanded); the key
        // rows never move, so redrawing only the damaged area keeps
        // keystroke frames cheap.
        if (suggestionsExpanded) invalidate() else invalidateRect(stripRect())
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        layoutKeys()
        layoutCandidates()
        layoutToolbar()
        layoutPanel()
    }

    private fun layoutKeys() {
        keyRects.clear()
        val width = width.toFloat()
        if (width <= 0) return
        val avail = width - pad * 2
        val unit = (avail - 9f * gap) / 10f
        for ((r, row) in rows.withIndex()) {
            val base = row.keys.map { unit * it.weight }
            val extra = avail - base.sum() - (row.keys.size - 1) * gap
            val spaceIdx = row.keys.indexOfFirst { it.kind == KeyKind.SPACE }
            val widths = when {
                spaceIdx >= 0 -> base.toMutableList().also { it[spaceIdx] += extra }
                row.keys.last().kind == KeyKind.BACKSPACE ->
                    base.toMutableList().also { it[0] += extra / 2f; it[it.lastIndex] += extra / 2f }
                else -> base // pure-char row: centered
            }
            var x = pad + if (spaceIdx >= 0 || row.keys.last().kind == KeyKind.BACKSPACE) 0f else extra / 2f
            val y = contentTop() + stripHeight + gap + r * (keyHeight + gap)
        // Char rows reach the screen edges like Gboard: the centered 9-key
        // home row leaves ~20dp margins beside A and L, which would otherwise
        // drop every tap that drifts outward from them.
        val charRow = spaceIdx < 0 && row.keys.last().kind != KeyKind.BACKSPACE
        val stripBottom = contentTop() + stripHeight
        val viewBottom = height.toFloat()
            for ((i, key) in row.keys.withIndex()) {
                val w = widths[i]
                // Hit boxes extend half a gap past the drawn pill in every
                // direction (adjacent boxes meet at cell midpoints), so fast
            // taps that land between keys still register. The first row also
            // absorbs the sliver under the toolbar strip and the last one the
            // bottom pad, so no part of the keyboard surface is dead space.
                val e = gap / 2f
            val hit = RectF(
                if (charRow && i == 0) 0f else x - e,
                if (r == 0) stripBottom else y - e,
                if (charRow && i == row.keys.lastIndex) width else x + w + e,
                if (r == rows.lastIndex) viewBottom else y + keyHeight + e,
            )
                keyRects.add(KeyRect(key, hit, RectF(x, y, x + w, y + keyHeight)))
                x += w + gap
            }
        }
    }

    private fun layoutCandidates() {
        candRects.clear()
        val width = width.toFloat()
        if (width <= 0) return
        val top = contentTop()
        val bottom = contentTop() + stripHeight
        if (candidates.isEmpty() || toolbarMode) return
        // Both modes: the strip's right zone holds the mic/chevron slot, so
        // candidates must stop before it (the chevron circle is strip-wide).
        // The left zone holds the back-to-toolbar arrow.
        val rightZone = micRect.width()
        val left = pad + stripHeight
        val right = width - pad - rightZone - gap
        // Suggestions pack left in cells sized to their word, floored at the
        // 48dp touch-target minimum so single-char candidates stay tappable;
        // the first tap target never moves as candidates come and go, and
        // overflow drops off the right. The first cell is always kept so a
        // lone over-long word still shows.
        var x = left
        val minCell = 48f * density
        for (cand in candidates) {
            val w = maxOf(candPaint.measureText(cand.word) + pad * 2, minCell)
            if (candRects.isNotEmpty() && x + w > right) break
            candRects.add(cand to RectF(x, top, x + w, bottom))
            x += w
        }
    }

    private fun layoutToolbar() {
        toolbarRects.clear()
        val width = width.toFloat()
        if (width <= 0) return
        val top = contentTop()
        val bottom = contentTop() + stripHeight
        // Icons pack left in adjacent slots after the padding; mic pins the
        // right edge. The chevron reuses micRect, so the expand control
        // always sits where the mic does and nothing moves between the
        // toolbar and candidate states.
        micRect.set(width - pad - stripHeight, top, width - pad, bottom)
        listOf(ToolbarAction.SETTINGS, ToolbarAction.EMOJI, ToolbarAction.CLIPBOARD)
            .forEachIndexed { i, action ->
                val cx = pad + stripHeight / 2 + i * stripHeight
                toolbarRects.add(action to RectF(cx - stripHeight / 2, top, cx + stripHeight / 2, bottom))
            }
        toolbarRects.add(ToolbarAction.MIC to RectF(micRect.left, top, micRect.right, bottom))
    }

    // Expanded-suggestion panel: laid out below the strip in whole rows only,
    // so the sheet edge never slices through a word cell.
    private fun layoutPanel() {
        panelRects.clear()
        if (!suggestionsExpanded) return
        // Key-sized cells: 10 per row like the letter rows, two rows, showing
        // the candidates beyond the strip's top five.
        val top = contentTop() - panelBlock()
        val cols = 10
        val cellW = (width - pad * 2) / cols
        allCandidates.drop(5).take(20).forEachIndexed { i, cand ->
            val col = i % cols
            val row = i / cols
            panelRects.add(
                cand to RectF(
                    pad + cellW * col,
                    top + row * (keyHeight + gap),
                    pad + cellW * (col + 1),
                    top + row * (keyHeight + gap) + keyHeight,
                ),
            )
        }
    }

    private fun toggleSuggestions() {
        suggestionsExpanded = !suggestionsExpanded
        minimumHeight = calcHeight()
        requestLayout()
        layoutPanel()
        clearPointers()
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        // Full-bleed background: the pad strip above the toolbar stays dark so
        // the sheet reads as one continuous surface and the visible keyboard
        // body never moves while the composing chip appears or clears.
        canvas.drawRect(0f, 0f, width.toFloat(), contentTop(), bgPaint)
        canvas.drawRect(0f, contentTop(), width.toFloat(), height.toFloat(), bgPaint)
        // Toolbar band: its own slightly darker shade, Gboard style. The
        // candidate and voice strips share the band, so it covers all three.
        canvas.drawRect(0f, contentTop(), width.toFloat(), contentTop() + stripHeight, toolbarBgPaint)
        drawPanel(canvas)
        drawStrip(canvas)
        drawKeys(canvas)
        drawLongPressPopup(canvas)
        drawActionMenu(canvas)
    }

    private fun drawStrip(canvas: Canvas) {
        val midY = contentTop() + stripHeight / 2
        if (voiceActive) {
            drawVoiceStrip(canvas)
            return
        }
        if (candidates.isEmpty() || toolbarMode) {
            if (toolbarRects.isEmpty()) layoutToolbar()
            val icons = mapOf(
                ToolbarAction.EMOJI to R.drawable.ic_emoji,
                ToolbarAction.CLIPBOARD to R.drawable.ic_clipboard,
                ToolbarAction.SETTINGS to R.drawable.ic_settings,
                ToolbarAction.MIC to R.drawable.ic_mic,
            )
            for ((action, rect) in toolbarRects) {
                val active = action == activeToolbar
                if (active) {
                    // Slot-sized pill: the left-packed icons have no spare
                    // span, so a wider highlight would bleed into neighbors.
                    canvas.drawRoundRect(rect, stripHeight / 2, stripHeight / 2, pressedPaint)
                }
                drawIcon(
                    canvas,
                    icons[action] ?: R.drawable.ic_emoji,
                    rect.centerX(),
                    midY,
                    stripHeight * 0.46f,
                    if (active) theme.text else theme.hint,
                )
            }
        } else {
            // Left arrow exits suggestion mode; typing restores the strip.
            drawIcon(
                canvas,
                R.drawable.ic_arrow_back,
                pad + stripHeight / 2,
                midY,
                stripHeight * 0.46f,
                theme.hint,
            )
            for ((index, pair) in candRects.withIndex()) {
                val (cand, rect) = pair
                // First candidate is what space commits; tint it so the
                // shortcut is visible.
                val paint = if (index == 0) candAccentPaint else candPaint
                canvas.drawText(cand.word, rect.centerX(), midY + candPaint.textSize / 3, paint)
            }
            for (i in 1 until candRects.size) {
                val x = candRects[i].second.left
                canvas.drawLine(x, midY - stripHeight * 0.25f, x, midY + stripHeight * 0.25f, dividerPaint)
            }
            if (cjkMode) {
                if (suggestionsExpanded) {
                    canvas.drawRoundRect(micRect, stripHeight / 2, stripHeight / 2, pressedPaint)
                }
                drawIcon(
                    canvas,
                    if (suggestionsExpanded) R.drawable.ic_chevron_up else R.drawable.ic_chevron_down,
                    micRect.centerX(),
                    midY,
                    stripHeight * 0.44f,
                    if (suggestionsExpanded) theme.text else theme.hint,
                )
            } else {
            drawIcon(canvas, R.drawable.ic_mic, micRect.centerX(), midY, stripHeight * 0.46f, theme.hint)
            }
        }
    }

    // Gboard-style voice bar: back arrow, live status, active mic pill.
    // Animation only runs while dictation is capturing, ticks at ~20fps, and
    // damages just the strip band; the keyboard below never repaints here.
    private fun drawVoiceStrip(canvas: Canvas) {
        val midY = contentTop() + stripHeight / 2
        voiceBackRect.set(pad, contentTop(), pad + stripHeight, contentTop() + stripHeight)
        drawIcon(canvas, R.drawable.ic_arrow_back, voiceBackRect.centerX(), midY, stripHeight * 0.46f, theme.hint)
        val pitch = 3f * density
        // Listening fills the whole strip with the last 3 seconds of audio,
        // matching the silence cutoff that ends dictation; status text is
        // only for the non-dictating states (download, errors).
        val count = ((micRect.left - gap - voiceBackRect.right - gap) / pitch).toInt()
        if (voiceListening) {
            drawVoiceWave(canvas, midY, pitch, count)
        } else {
            // Left-aligned at the arrow edge and ellipsized so long setup
            // messages never run under the mic pill.
            val statusLeft = voiceBackRect.right + gap
            val avail = micRect.left - gap - statusLeft
            val shown = TextUtils.ellipsize(voiceStatus, candPaint, avail, TextUtils.TruncateAt.END)
            candPaint.textAlign = Paint.Align.LEFT
            canvas.drawText(shown, 0, shown.length, statusLeft, midY + candPaint.textSize / 3, candPaint)
            candPaint.textAlign = Paint.Align.CENTER
        }
        drawVoicePill(canvas, midY)
        if (voiceListening) scheduleVoiceFrame()
    }

    // Accent pill behind the mic: breathing while listening, solid otherwise.
    private fun drawVoicePill(canvas: Canvas, midY: Float) {
        val pulse = if (voiceListening) {
            val t = (SystemClock.uptimeMillis() % 900) / 900f
            0.6f + 0.4f * (0.5f + 0.5f * Math.sin(t * 2 * Math.PI).toFloat())
        } else 1f
        accentPaint.alpha = (255 * pulse).toInt()
        voicePillRect.set(micRect.left + gap, micRect.top + gap, micRect.right - gap, micRect.bottom - gap)
        canvas.drawRoundRect(voicePillRect, voicePillRect.height() / 2f, voicePillRect.height() / 2f, accentPaint)
        accentPaint.alpha = 255
        drawIcon(canvas, R.drawable.ic_mic, voicePillRect.centerX(), midY, stripHeight * 0.44f, theme.onAccent)
    }

    // 50ms cadence: the wave lerp smooths the larger steps, so dictation
    // costs a fifth of the vsync loop's draw work.
    private fun scheduleVoiceFrame() {
        val now = SystemClock.uptimeMillis()
        val delay = max(0L, lastVoiceFrame + 50 - now)
        lastVoiceFrame = now + delay
        val top = contentTop().toInt()
        postInvalidateDelayed(delay, 0, top, width, top + stripHeight.toInt() + 1)
    }

    // Waveform straight on the toolbar band: a rolling timeline of amplitude
    // samples, newest next to the mic pill and older bars flowing left;
    // quiet samples collapse to the 2dp dot floor like the approved
    // prototype.
    private fun drawVoiceWave(canvas: Canvas, midY: Float, pitch: Float, count: Int) {
        if (count < 2) return
        if (voiceHistory.size != count) {
            voiceHistory = FloatArray(count)
            voiceHead = 0
        }
        wavePaint.color = theme.text
        // Sample on a fixed schedule, not once per frame: the tick is
        // 3s/count and a late frame catches up by pushing every tick it
        // missed, so the ring always covers exactly the last 3 seconds no
        // matter how fast or slow frames arrive.
        val now = SystemClock.uptimeMillis()
        val tickMs = 3_000f / count
        var pushed = 0
        while (now - lastSampleAt >= tickMs && pushed < count) {
            val slot = (voiceHead + 1) % count
            val prev = voiceHistory[slot]
            voiceHistory[slot] = prev + (voiceLevel - prev) * 0.35f
            voiceHead = slot
            lastSampleAt += tickMs
            pushed++
        }
        if (pushed == count) lastSampleAt = now.toFloat() // long stall: resync
        val maxHeight = stripHeight - 8f * density
        val barWidth = 2f * density
        // 40dp alpha ramp at each end of the bar region, so the timeline
        // dissolves into the back arrow and the mic pill instead of
        // stopping hard.
        val fadeWidth = 40f * density
        val waveLeft = micRect.left - gap - count * pitch
        val waveRight = micRect.left - gap
        for (index in 0 until count) {
            val sample = voiceHistory[(voiceHead - (count - 1 - index) + 2 * count) % count]
            // Exaggerate so speech vs silence reads at a glance: mid speech
            // levels land above the halfway mark, quiet stays at the dot.
            val visual = min(1f, sample * 1.8f)
            val height = max(2f * density, visual * maxHeight)
            val left = waveLeft + index * pitch
            wavePaint.alpha =
                (255 * minOf(
                    1f,
                    (left - waveLeft) / fadeWidth,
                    (waveRight - left - barWidth) / fadeWidth,
                ).coerceAtLeast(0f)).toInt()
            canvas.drawRoundRect(
                left,
                midY - height / 2f,
                left + barWidth,
                midY + height / 2f,
                density,
                density,
                wavePaint,
            )
        }
        wavePaint.alpha = 255
    }

    private fun pressVoice(event: MotionEvent): Boolean {
        if (!voiceActive) return false
        val x = event.getX(event.actionIndex)
        val y = event.getY(event.actionIndex)
        if (voiceBackRect.contains(x, y)) {
            listener?.onToolbar(ToolbarAction.BACK)
            return true
        }
        if (micRect.contains(x, y)) {
            listener?.onToolbar(ToolbarAction.MIC)
            return true
        }
        return false
    }

    private fun drawKeys(canvas: Canvas) {
        for (kr in keyRects) {
            val key = kr.key
            val pressed = pointerKey.containsValue(kr)
            when (key.kind) {
                KeyKind.CHAR -> {
                    if (pressed) canvas.drawRoundRect(kr.draw, corner, corner, pressedPaint)
                    val cy = kr.draw.centerY() - (keyPaint.descent() + keyPaint.ascent()) / 2
                    val cx = kr.draw.centerX()
                    val cjkLabel = cjkMode && key.output.length == 1 && Layouts.radicals.containsKey(key.output[0])
                    if (cjkLabel) {
                        keyPaint.textSize = keyHeight * 0.36f
                        canvas.drawText(Layouts.radicals[key.output[0]].orEmpty(), cx, cy, keyPaint)
                        hintPaint.textAlign = Paint.Align.RIGHT
                        canvas.drawText(key.output, kr.draw.right - pad * 0.6f, kr.draw.top + hintPaint.textSize * 1.15f, hintPaint)
                        hintPaint.textAlign = Paint.Align.LEFT
                    } else {
                        keyPaint.textSize = keyHeight * 0.40f
                        val label = if (shift && key.output.length == 1) key.output.uppercase() else key.label
                        canvas.drawText(label, cx, cy, keyPaint)
                        if (key.hint.isNotEmpty() && key.hint != key.label) {
                            hintPaint.textAlign = Paint.Align.RIGHT
                            canvas.drawText(key.hint, kr.draw.right - pad * 0.6f, kr.draw.top + hintPaint.textSize * 1.15f, hintPaint)
                            hintPaint.textAlign = Paint.Align.LEFT
                        }
                    }
                }
                KeyKind.SPACE -> {
                    val pill = RectF(kr.draw.left + pad, kr.draw.top + pad, kr.draw.right - pad, kr.draw.bottom - pad)
                    if (pressed) canvas.drawRoundRect(pill, corner, corner, pressedPaint) else canvas.drawRoundRect(pill, corner, corner, pillPaint)
                    keyPaint.textSize = keyHeight * 0.30f
                    // Always the mode label (EN / 倉 / 速), consistent on
                    // every keyboard page.
                    val label = modeLabel
                    canvas.drawText(label, pill.centerX(), pill.centerY() - (keyPaint.descent() + keyPaint.ascent()) / 2, keyPaint)
                }
                KeyKind.SYMBOLS_TOGGLE -> {
                    val pill = RectF(kr.draw.left + pad, kr.draw.top + pad, kr.draw.right - pad, kr.draw.bottom - pad)
                    if (pressed) canvas.drawRoundRect(pill, corner, corner, pressedPaint) else canvas.drawRoundRect(pill, corner, corner, pillPaint)
                    // Label sits well inside the pill instead of touching its edges.
                    keyPaint.textSize = keyHeight * 0.26f
                    val label = if (symbolsOn) "ABC" else "123"
                    canvas.drawText(label, pill.centerX(), pill.centerY() - (keyPaint.descent() + keyPaint.ascent()) / 2, keyPaint)
                }
                KeyKind.PAGE_TOGGLE -> {
                    val pill = RectF(kr.draw.left + pad, kr.draw.top + pad, kr.draw.right - pad, kr.draw.bottom - pad)
                    if (pressed) canvas.drawRoundRect(pill, corner, corner, pressedPaint) else canvas.drawRoundRect(pill, corner, corner, pillPaint)
                    keyPaint.textSize = keyHeight * 0.24f
                    canvas.drawText(key.label, pill.centerX(), pill.centerY() - (keyPaint.descent() + keyPaint.ascent()) / 2, keyPaint)
                }
                KeyKind.ENTER -> {
                    val pill = RectF(kr.draw.left + pad, kr.draw.top + pad, kr.draw.right - pad, kr.draw.bottom - pad)
                    if (pressed) canvas.drawRoundRect(pill, corner, corner, pressedPaint) else canvas.drawRoundRect(pill, corner, corner, accentPaint)
        drawIcon(canvas, enterIcon.res, pill.centerX(), pill.centerY(), keyHeight * 0.46f, theme.onAccent)
                }
                KeyKind.SHIFT -> {
                    if (pressed) canvas.drawRoundRect(kr.draw, corner, corner, pressedPaint)
                    drawIcon(canvas, R.drawable.ic_shift, kr.draw.centerX(), kr.draw.centerY(), keyHeight * 0.5f, if (shift) theme.accentText else theme.hint)
                    if (shiftLock) {
                        canvas.drawCircle(kr.draw.centerX(), kr.draw.centerY() + keyHeight * 0.26f, 3f * density, accentPaint)
                    }
                }
                KeyKind.BACKSPACE -> {
                    if (pressed) canvas.drawRoundRect(kr.draw, corner, corner, pressedPaint)
                    drawIcon(canvas, R.drawable.ic_backspace, kr.draw.centerX(), kr.draw.centerY(), keyHeight * 0.5f, theme.hint)
                }
                KeyKind.LANG -> {
                    if (pressed) canvas.drawRoundRect(kr.draw, corner, corner, pressedPaint)
                    drawIcon(canvas, R.drawable.ic_globe, kr.draw.centerX(), kr.draw.centerY(), keyHeight * 0.46f, theme.hint)
                }
            }
        }
        textPaints()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        setMeasuredDimension(
            getDefaultSize(suggestedMinimumWidth, widthMeasureSpec),
            resolveSize(minimumHeight, heightMeasureSpec),
        )
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (actionMenu != null) {
            handleMenuTouch(event)
            return true
        }
        if (voiceActive && event.actionMasked == MotionEvent.ACTION_DOWN && pressVoice(event)) return true
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN -> press(event)
            MotionEvent.ACTION_MOVE -> drag(event)
            MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP -> release(event)
            MotionEvent.ACTION_CANCEL -> clearPointers()
        }
        return true
    }

    // Keys commit at touch-down (Gboard-style latency): CHAR and SPACE fire
    // here, not on release. A finger that drags off its key mid-gesture fires
    // nothing further, and a long-press alternate swaps out the just-typed
    // primary via backspace when the finger lifts on the same key.
    private fun press(event: MotionEvent) {
        val id = event.getPointerId(event.actionIndex)
        val x = event.getX(event.actionIndex)
        val y = event.getY(event.actionIndex)
        if (candidates.isNotEmpty() && !toolbarMode && backRect().contains(x, y)) {
            tap()
            showToolbar()
            return
        }
        if (cjkMode && candidates.isNotEmpty() && !toolbarMode && micRect.contains(x, y)) {
            // The strip chevron expands the full suggestion panel for the
            // current code, so a forgotten or mistyped radical is recoverable.
            tap()
            toggleSuggestions()
            return
        }
        if (suggestionsExpanded) {
            hitCandidate(x, y)?.let {
                pointerCand[id] = it
                armCandLongPress(it, id)
            }
            return
        }
        hitKey(x, y)?.let { kr ->
            when (kr.key.kind) {
                KeyKind.SHIFT -> { tap(); listener?.onShift() }
                KeyKind.LANG -> { tap(); listener?.onMode() }
                KeyKind.ENTER -> { tap(); listener?.onEnter() }
                KeyKind.SYMBOLS_TOGGLE -> { tap(); listener?.onSymbolsToggle() }
                KeyKind.PAGE_TOGGLE -> { tap(); symbolsPage = 1 - symbolsPage; layoutKeys(); invalidate() }
                KeyKind.BACKSPACE -> {
                    tap()
                    listener?.onBackspace()
                    startRepeat(kr)
                    pointerKey[id] = kr
                    invalidateRect(kr.draw)
                }
                KeyKind.SPACE -> {
                    tap()
                    pointerKey[id] = kr
                    committedKeys[id] = kr
                    listener?.onSpace()
                    invalidateRect(kr.draw)
                }
                else -> {
                    pointerKey[id] = kr
                    if (kr.key.kind == KeyKind.CHAR) {
                        tap()
                        committedKeys[id] = kr
                        listener?.onKey(kr.key.output)
                        invalidateRect(kr.draw)
                        clearLongPress()
                        longPressKey = kr
                        longPressPointer = id
                        repeatHandler.postDelayed(longPressRunnable, 400)
                    }
                }
            }
            return
        }
        hitCandidate(x, y)?.let {
            pointerCand[id] = it
            armCandLongPress(it, id)
            return
        }
        hitToolbar(x, y)?.let {
            tap()
            listener?.onToolbar(it)
            return
        }
    }

    // Exit suggestion mode: collapse the expanded panel first, then swap the
    // strip back to the toolbar. Composition state is untouched; the next
    // keypress refreshes candidates and restores the suggestion strip.
    private fun showToolbar() {
        if (suggestionsExpanded) toggleSuggestions()
        toolbarMode = true
        candRects.clear()
        invalidateRect(stripRect())
    }

    // Delete fires on touch-down, then repeats while the finger stays on
    // the key (Gboard timing: 350ms hold, then every 50ms).
    private fun startRepeat(kr: KeyRect) {
        stopRepeat()
        val runnable = object : Runnable {
            override fun run() {
                if (pointerKey.containsValue(kr)) {
                    listener?.onBackspace()
                    repeatHandler.postDelayed(this, 50)
                }
            }
        }
        repeatRunnable = runnable
        repeatHandler.postDelayed(runnable, 350)
    }

    private fun stopRepeat() {
        repeatRunnable?.let { repeatHandler.removeCallbacks(it) }
        repeatRunnable = null
    }

    // Key centers for scripted emulator taps (ime-key.ps1): visible keys
    // only, named by label or role, coordinates in screen pixels.
    fun debugKeyCenters(): String {
        val origin = IntArray(2)
        getLocationOnScreen(origin)
        return keyRects.joinToString(";") { keyRect ->
            "${keyName(keyRect.key)}:${keyRect.draw.centerX().toInt() + origin[0]},${keyRect.draw.centerY().toInt() + origin[1]}"
        }
    }

    private fun keyName(key: Key): String = when (key.kind) {
        KeyKind.CHAR -> key.label
        KeyKind.SHIFT -> "shift"
        KeyKind.BACKSPACE -> "del"
        KeyKind.LANG -> "globe"
        KeyKind.SPACE -> "space"
        KeyKind.ENTER -> "enter"
        KeyKind.SYMBOLS_TOGGLE -> "symbols"
        KeyKind.PAGE_TOGGLE -> "page"
    }

    // Expanded suggestions grid: plain cells on the keyboard surface, pressed
    // cell highlighted; commits through the same candidate path as the strip.
    private fun drawPanel(canvas: Canvas) {
        for ((cand, rect) in panelRects) {
            val pill = RectF(rect.left + gap / 2, rect.top, rect.right - gap / 2, rect.bottom)
            canvas.drawRoundRect(pill, corner, corner, if (pointerCand.containsValue(cand)) pressedPaint else pillPaint)
            canvas.drawText(cand.word, pill.centerX(), pill.centerY() - (candPaint.descent() + candPaint.ascent()) / 2, candPaint)
        }
    }

    private fun drag(event: MotionEvent) {
        for (i in 0 until event.pointerCount) {
            val id = event.getPointerId(i)
            val x = event.getX(i)
            val y = event.getY(i)
            val kr = if (suggestionsExpanded) null else hitKey(x, y)
            val cand = hitCandidate(x, y)
            if (id == longPressPointer && kr !== longPressKey) clearLongPress()
            if (id == armCandPointer && cand !== armCand) clearCandArm()
            if (committedKeys.containsKey(id) && kr !== committedKeys[id]) committedKeys.remove(id)
            val tracked = pointerKey[id]
            if (kr !== tracked) {
                if (kr == null) pointerKey.remove(id) else pointerKey[id] = kr
                tracked?.let { invalidateRect(it.draw) }
                kr?.let { invalidateRect(it.draw) }
            }
            val trackedCand = pointerCand[id]
            val candChanged = when {
                cand != null -> if (cand !== trackedCand) {
                    pointerCand[id] = cand
                    true
                } else false
                kr == null && trackedCand != null -> {
                    pointerCand.remove(id)
                    true
                }
                else -> false
            }
            // Only the expanded panel paints a pressed cell; strip cells do
            // not highlight under a sliding finger.
            if (candChanged && suggestionsExpanded) {
                invalidateRect(RectF(0f, contentTop(), width.toFloat(), contentTop() + panelBlock()))
            }
        }
    }

    private fun release(event: MotionEvent) {
        val idx = if (event.actionMasked == MotionEvent.ACTION_UP) 0 else event.actionIndex
        val id = event.getPointerId(idx)
        val kr = pointerKey.remove(id)
        committedKeys.remove(id)
        val cand = pointerCand.remove(id)
        val altFired = longPressAlt
        val altKey = longPressKey
        if (event.actionMasked == MotionEvent.ACTION_UP) clearPointers()
        if (cand != null) {
            clearCandArm()
            tap()
            listener?.onCandidate(cand.word)
        } else if (kr != null && kr.key.kind == KeyKind.CHAR) {
            clearLongPress()
            if (altFired != null && altKey === kr) {
                // The primary letter already went in at touch-down; the
                // alternate replaces it.
                tap()
                listener?.onBackspace()
                listener?.onAlt(altFired)
            }
        } else if (kr != null && kr.key.kind == KeyKind.BACKSPACE) {
            stopRepeat()
        }
        when {
            cand != null && suggestionsExpanded ->
                invalidateRect(RectF(0f, contentTop(), width.toFloat(), contentTop() + panelBlock()))
            kr != null -> invalidateRect(kr.draw)
        }
    }

    // Every keystroke ends here: damage just the pressed keys and panel
    // cells instead of repainting the whole surface on each touch release.
    private fun clearPointers() {
        stopRepeat()
        clearLongPress()
        clearCandArm()
        if (suggestionsExpanded && pointerCand.isNotEmpty()) {
            invalidateRect(RectF(0f, contentTop(), width.toFloat(), contentTop() + panelBlock()))
        }
        for (kr in pointerKey.values) invalidateRect(kr.draw)
        pointerKey.clear()
        pointerCand.clear()
        committedKeys.clear()
    }

    private fun hitKey(x: Float, y: Float): KeyRect? {
        keyRects.firstOrNull { it.hit.contains(x, y) }?.let { return it }
        // Containment miss: resolve to the nearest key center within one key
        // height, Gboard-style, so edge margins still type. Above the strip
        // belongs to the toolbar and candidates, not the keyboard.
        if (y < contentTop() + stripHeight) return null
        var best: KeyRect? = null
        var bestDist = Float.MAX_VALUE
        for (kr in keyRects) {
            val dx = x - kr.draw.centerX()
            val dy = y - kr.draw.centerY()
            val dist = dx * dx + dy * dy
            if (dist < bestDist) {
                bestDist = dist
                best = kr
            }
        }
        return best?.takeIf { bestDist <= keyHeight * keyHeight }
    }
    private fun hitCandidate(x: Float, y: Float): Candidate? =
        candRects.firstOrNull { it.second.contains(x, y) }?.first
            ?: panelRects.firstOrNull { it.second.contains(x, y) }?.first

    private fun stripRect(): RectF =
        RectF(0f, contentTop(), width.toFloat(), contentTop() + stripHeight)

    private fun backRect(): RectF {
        val top = contentTop()
        return RectF(pad, top, pad + stripHeight, top + stripHeight)
    }

    private fun invalidateRect(rect: RectF) {
        invalidate(rect.left.toInt(), rect.top.toInt(), rect.right.toInt() + 1, rect.bottom.toInt() + 1)
    }
    private fun hitToolbar(x: Float, y: Float): ToolbarAction? {
        return when {
            candidates.isEmpty() || toolbarMode ->
                toolbarRects.firstOrNull { it.second.contains(x, y) }?.first
            // Suggestion strip: EN keeps mic in the right zone; in CJK that
            // zone is the expand chevron (handled in press), so nothing here.
            !cjkMode && micRect.contains(x, y) -> ToolbarAction.MIC
            else -> null
        }
    }
}

