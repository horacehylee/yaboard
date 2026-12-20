package com.horace.yaboard

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.view.MotionEvent
import android.view.View

data class Candidate(val word: String, val score: Double)

interface KeyboardListener {
    fun onKey(output: String)
    fun onShift()
    fun onBackspace()
    fun onMode()
    fun onSpace()
    fun onEnter()
    fun onCandidate(word: String)
    fun onSymbolsToggle()
    fun onToolbar(action: ToolbarAction)
}

class KeyboardView(context: Context) : View(context) {

    var listener: KeyboardListener? = null

    private var symbolsOn = false
    private var cjkMode = false
    private var shift = false
    private var candidates: List<Candidate> = emptyList()
    private var modeLabel = "EN"
    private var enterIcon = EnterIcon.ENTER

    private val rows get() = if (symbolsOn) Layouts.symbols() else Layouts.letters()
    private val keyRects = ArrayList<KeyRect>()
    private val candRects = ArrayList<Pair<Candidate, RectF>>()
    private val toolbarRects = ArrayList<Pair<ToolbarAction, RectF>>()
    private val pointerKey = HashMap<Int, KeyRect>()
    private val pointerCand = HashMap<Int, Candidate>()
    private var voiceActive = false
    private var voiceStatus = ""
    private val voiceBackRect = RectF()
    private val density = resources.displayMetrics.density
    private var composingRow = ""
    private var composingVisible = false
    private val composeRowHeight = 30f * density

    private val keyHeight = 46f * density
    private val stripHeight = 48f * density
    private val gap = 1.5f * density
    private val pad = 7f * density
    private val corner = 10f * density

    private val bgPaint = Paint().apply { color = C_BG }
    private val pillPaint = Paint().apply { color = C_PILL }
    private val accentPaint = Paint().apply { color = C_ACCENT_BG }
    private val pressedPaint = Paint().apply { color = C_PRESSED }
    private val candPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = C_TEXT
        textAlign = Paint.Align.CENTER
    }
    private val iconPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = C_HINT
        textAlign = Paint.Align.CENTER
    }
    private val dividerPaint = Paint().apply { color = C_PRESSED; strokeWidth = density }
    private val composeRowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = C_ACCENT_TEXT
        textAlign = Paint.Align.LEFT
    }
    private val underlinePaint = Paint().apply { color = C_ACCENT_TEXT }
    private val keyPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = C_TEXT
        textAlign = Paint.Align.CENTER
        typeface = Typeface.DEFAULT
    }
    private val hintPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = C_HINT }
    private val enterPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFFFFFFFF.toInt()
        textAlign = Paint.Align.CENTER
    }

    private class KeyRect(val key: Key, val hit: RectF, val draw: RectF)

    init {
        textPaints()
        minimumHeight = calcHeight()
    }

    private fun calcHeight(): Int =
        (pad * 2 + (if (composingVisible) composeRowHeight + gap else 0f) + stripHeight + 4 * keyHeight + 3 * gap).toInt()

    private fun contentTop(): Float = pad + (if (composingVisible) composeRowHeight + gap else 0f)

    // CJK composing code (radicals) previews on its own row above the strip;
    // the target field stays untouched until a word commits.
    fun setComposing(text: String) {
        composingRow = text
        val visible = cjkMode && text.isNotEmpty()
        if (visible != composingVisible) {
            composingVisible = visible
            minimumHeight = calcHeight()
            requestLayout()
            layoutKeys()
            layoutCandidates()
            layoutToolbar()
        }
        invalidate()
    }

    private fun textPaints() {
        keyPaint.textSize = keyHeight * 0.40f
        hintPaint.textSize = keyHeight * 0.22f
        candPaint.textSize = stripHeight * 0.44f
        iconPaint.textSize = stripHeight * 0.46f
        enterPaint.textSize = keyHeight * 0.40f
        composeRowPaint.textSize = composeRowHeight * 0.7f
        underlinePaint.strokeWidth = density
    }

    private val micRect = RectF()

    fun setShift(on: Boolean) {
        shift = on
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

    fun setSymbols(on: Boolean) {
        symbolsOn = on
        layoutKeys()
        invalidate()
    }

    // Voice mode: strip turns into the Gboard voice bar, keyboard stays usable.
    fun setVoice(active: Boolean, status: String) {
        voiceActive = active
        voiceStatus = status
        invalidate()
    }

    fun setCandidates(list: List<Candidate>) {
        candidates = list.take(5)
        layoutCandidates()
        invalidate()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        layoutKeys()
        layoutCandidates()
        layoutToolbar()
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
            for ((i, key) in row.keys.withIndex()) {
                val w = widths[i]
                val hit = RectF(x, y, x + w, y + keyHeight)
                keyRects.add(KeyRect(key, hit, hit))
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
        if (candidates.isEmpty()) return
        val rightZone = if (cjkMode) stripHeight * 0.8f else micRect.width()
        val left = pad
        val right = width - pad - rightZone - gap
        // Gboard rule: equal cells, evenly spaced dividers; a word that cannot
        // fit its cell shrinks the row until the remaining words fit (down to
        // one full-width, centered suggestion).
        var count = candidates.size
        while (count > 1) {
            val cellW = (right - left) / count
            if (candidates.take(count).all { candPaint.measureText(it.word) <= cellW - pad }) break
            count--
        }
        val cellW = (right - left) / count
        candidates.take(count).forEachIndexed { i, cand ->
            candRects.add(cand to RectF(left + cellW * i, top, left + cellW * (i + 1), bottom))
        }
    }

    private fun layoutToolbar() {
        toolbarRects.clear()
        val width = width.toFloat()
        if (width <= 0) return
        val actions = ToolbarAction.entries
        val top = contentTop()
        val bottom = contentTop() + stripHeight
        val inner = width - pad * 2
        actions.forEachIndexed { i, action ->
            val cx = pad + inner * (0.08f + 0.21f * i)
            val rect = RectF(cx - stripHeight / 2, top, cx + stripHeight / 2, bottom)
            toolbarRects.add(action to rect)
        }
        micRect.set(width - pad - stripHeight, top, width - pad, bottom)
    }

    override fun onDraw(canvas: Canvas) {
        // The composing row's area stays transparent so the app shows
        // through behind the code pill, like Gboard.
        canvas.drawRect(0f, contentTop(), width.toFloat(), height.toFloat(), bgPaint)
        drawComposeRow(canvas)
        drawStrip(canvas)
        drawKeys(canvas)
    }

    private fun drawComposeRow(canvas: Canvas) {
        if (!composingVisible || composingRow.isEmpty()) return
        val textWidth = composeRowPaint.measureText(composingRow)
        val pill = RectF(pad, pad, pad + textWidth + pad * 2f, pad + composeRowHeight)
        canvas.drawRoundRect(pill, corner, corner, pillPaint)
        val baseline = pill.centerY() - (composeRowPaint.descent() + composeRowPaint.ascent()) / 2f
        canvas.drawText(composingRow, pill.centerX() - textWidth / 2f, baseline, composeRowPaint)
        canvas.drawLine(
            pill.centerX() - textWidth / 2f,
            pill.bottom - density * 3f,
            pill.centerX() + textWidth / 2f,
            pill.bottom - density * 3f,
            underlinePaint,
        )
    }

    private fun drawStrip(canvas: Canvas) {
        val midY = contentTop() + stripHeight / 2
        if (voiceActive) {
            drawVoiceStrip(canvas)
            return
        }
        if (candidates.isEmpty()) {
            if (toolbarRects.isEmpty()) layoutToolbar()
            val glyphs = mapOf(
                ToolbarAction.GRID to "▦",
                ToolbarAction.EMOJI to "☺",
                ToolbarAction.CLIPBOARD to "✎",
                ToolbarAction.SETTINGS to "⚙",
                ToolbarAction.MIC to "🎙",
            )
            for ((action, rect) in toolbarRects) {
                canvas.drawText(glyphs[action].orEmpty(), rect.centerX(), midY + iconPaint.textSize / 3, iconPaint)
            }
        } else {
            for ((cand, rect) in candRects) {
                canvas.drawText(cand.word, rect.centerX(), midY + candPaint.textSize / 3, candPaint)
            }
            for (i in 1 until candRects.size) {
                val x = candRects[i].second.left
                canvas.drawLine(x, midY - stripHeight * 0.25f, x, midY + stripHeight * 0.25f, dividerPaint)
            }
            if (cjkMode) {
                iconPaint.textSize = stripHeight * 0.5f
                canvas.drawText("⌄", width - pad - stripHeight * 0.4f, midY + iconPaint.textSize / 3, iconPaint)
                iconPaint.textSize = stripHeight * 0.46f
            } else {
                canvas.drawText("🎙", micRect.centerX(), midY + iconPaint.textSize / 3, iconPaint)
            }
        }
    }

    // Gboard-style voice bar: back arrow, live status, active mic pill.
    private fun drawVoiceStrip(canvas: Canvas) {
        val midY = contentTop() + stripHeight / 2
        voiceBackRect.set(pad, contentTop(), pad + stripHeight, contentTop() + stripHeight)
        iconPaint.textSize = stripHeight * 0.5f
        canvas.drawText("←", voiceBackRect.centerX(), midY + iconPaint.textSize / 3, iconPaint)
        val statusX = (voiceBackRect.right + micRect.left) / 2f
        canvas.drawText(voiceStatus, statusX, midY + candPaint.textSize / 3, candPaint)
        val pill = RectF(micRect.left + gap, micRect.top + gap, micRect.right - gap, micRect.bottom - gap)
        canvas.drawRoundRect(pill, pill.height() / 2f, pill.height() / 2f, accentPaint)
        enterPaint.textSize = stripHeight * 0.44f
        canvas.drawText("🎙", pill.centerX(), midY + enterPaint.textSize / 3, enterPaint)
        iconPaint.textSize = stripHeight * 0.46f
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
                        canvas.drawText(key.output, kr.draw.right - pad * 2, kr.draw.top + hintPaint.textSize * 1.4f, hintPaint)
                        hintPaint.textAlign = Paint.Align.LEFT
                    } else {
                        keyPaint.textSize = keyHeight * 0.40f
                        val label = if (shift && key.output.length == 1) key.output.uppercase() else key.label
                        canvas.drawText(label, cx, cy, keyPaint)
                        if (key.hint.isNotEmpty() && key.hint != key.label) {
                            hintPaint.textAlign = Paint.Align.RIGHT
                            canvas.drawText(key.hint, kr.draw.right - pad * 2, kr.draw.top + hintPaint.textSize * 1.4f, hintPaint)
                            hintPaint.textAlign = Paint.Align.LEFT
                        }
                    }
                }
                KeyKind.SPACE -> {
                    val pill = RectF(kr.draw.left + pad, kr.draw.top + pad, kr.draw.right - pad, kr.draw.bottom - pad)
                    if (pressed) canvas.drawRoundRect(pill, corner, corner, pressedPaint) else canvas.drawRoundRect(pill, corner, corner, pillPaint)
                    keyPaint.textSize = keyHeight * 0.30f
                    canvas.drawText(modeLabel, pill.centerX(), pill.centerY() - (keyPaint.descent() + keyPaint.ascent()) / 2, keyPaint)
                }
                KeyKind.SYMBOLS_TOGGLE -> {
                    val pill = RectF(kr.draw.left + pad, kr.draw.top + pad, kr.draw.right - pad, kr.draw.bottom - pad)
                    if (pressed) canvas.drawRoundRect(pill, corner, corner, pressedPaint) else canvas.drawRoundRect(pill, corner, corner, pillPaint)
                    keyPaint.textSize = keyHeight * 0.32f
                    val label = if (symbolsOn) "ABC" else "123"
                    canvas.drawText(label, pill.centerX(), pill.centerY() - (keyPaint.descent() + keyPaint.ascent()) / 2, keyPaint)
                }
                KeyKind.ENTER -> {
                    val pill = RectF(kr.draw.left + pad, kr.draw.top + pad, kr.draw.right - pad, kr.draw.bottom - pad)
                    if (pressed) canvas.drawRoundRect(pill, corner, corner, pressedPaint) else canvas.drawRoundRect(pill, corner, corner, accentPaint)
                    enterPaint.textAlign = Paint.Align.CENTER
                    canvas.drawText(enterIcon.glyph, pill.centerX(), pill.centerY() - (enterPaint.descent() + enterPaint.ascent()) / 2, enterPaint)
                }
                KeyKind.SHIFT, KeyKind.BACKSPACE, KeyKind.LANG -> {
                    if (pressed) canvas.drawRoundRect(kr.draw, corner, corner, pressedPaint)
                    val paint = if (key.kind == KeyKind.SHIFT && shift) iconPaint.apply { color = C_ACCENT_TEXT } else iconPaint
                    paint.textSize = keyHeight * 0.46f
                    canvas.drawText(key.label, kr.draw.centerX(), kr.draw.centerY() - (paint.descent() + paint.ascent()) / 2, paint)
                    if (key.kind == KeyKind.SHIFT && shift) iconPaint.color = C_HINT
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
        if (voiceActive && event.actionMasked == MotionEvent.ACTION_DOWN && pressVoice(event)) return true
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN -> press(event)
            MotionEvent.ACTION_MOVE -> drag(event)
            MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP -> release(event)
            MotionEvent.ACTION_CANCEL -> clearPointers()
        }
        return true
    }

    private fun press(event: MotionEvent) {
        val id = event.getPointerId(event.actionIndex)
        val x = event.getX(event.actionIndex)
        val y = event.getY(event.actionIndex)
        hitKey(x, y)?.let { kr ->
            when (kr.key.kind) {
                KeyKind.SHIFT -> listener?.onShift()
                KeyKind.LANG -> listener?.onMode()
                KeyKind.ENTER -> listener?.onEnter()
                KeyKind.SYMBOLS_TOGGLE -> listener?.onSymbolsToggle()
                else -> pointerKey[id] = kr
            }
            return
        }
        hitCandidate(x, y)?.let {
            pointerCand[id] = it
            return
        }
        hitToolbar(x, y)?.let {
            listener?.onToolbar(it)
            return
        }
    }

    private fun drag(event: MotionEvent) {
        for (i in 0 until event.pointerCount) {
            val id = event.getPointerId(i)
            val x = event.getX(i)
            val y = event.getY(i)
            val kr = hitKey(x, y)
            val cand = hitCandidate(x, y)
            if (kr != null) {
                if (pointerKey[id] !== kr) pointerKey[id] = kr
            } else {
                pointerKey.remove(id)
            }
            if (cand != null) {
                pointerCand[id] = cand
            } else if (kr == null) {
                pointerCand.remove(id)
            }
        }
        invalidate()
    }

    private fun release(event: MotionEvent) {
        val idx = if (event.actionMasked == MotionEvent.ACTION_UP) 0 else event.actionIndex
        val id = event.getPointerId(idx)
        val kr = pointerKey.remove(id)
        val cand = pointerCand.remove(id)
        if (event.actionMasked == MotionEvent.ACTION_UP) clearPointers()
        if (cand != null) {
            listener?.onCandidate(cand.word)
        } else if (kr != null) {
            when (kr.key.kind) {
                KeyKind.CHAR -> listener?.onKey(kr.key.output)
                KeyKind.SPACE -> listener?.onSpace()
                KeyKind.BACKSPACE -> listener?.onBackspace()
                else -> Unit
            }
        }
        invalidate()
    }

    private fun clearPointers() {
        pointerKey.clear()
        pointerCand.clear()
        invalidate()
    }

    private fun hitKey(x: Float, y: Float): KeyRect? = keyRects.firstOrNull { it.hit.contains(x, y) }
    private fun hitCandidate(x: Float, y: Float): Candidate? = candRects.firstOrNull { it.second.contains(x, y) }?.first
    private fun hitToolbar(x: Float, y: Float): ToolbarAction? {
        if (candidates.isNotEmpty()) {
            return if (micRect.contains(x, y)) ToolbarAction.MIC else null
        }
        return toolbarRects.firstOrNull { it.second.contains(x, y) }?.first
    }
    private companion object {
        val C_BG = 0xFF111417.toInt()
        val C_PILL = 0xFF3C4043.toInt()
        val C_PRESSED = 0xFF5F6368.toInt()
        val C_ACCENT_BG = 0xFF4C8DF6.toInt()
        val C_TEXT = 0xFFE8EAED.toInt()
        val C_HINT = 0xFF9AA0A6.toInt()
        val C_ACCENT_TEXT = 0xFF8AB4F8.toInt()
    }
}

