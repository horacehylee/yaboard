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
    fun onBottom(action: BottomAction)
}

class KeyboardView(context: Context) : View(context) {

    var listener: KeyboardListener? = null

    private var symbolsOn = false
    private var cjkMode = false
    private var shift = false
    private var composing = ""
    private var candidates: List<Candidate> = emptyList()
    private var modeLabel = "EN"
    private var enterIcon = EnterIcon.ENTER

    private val rows get() = if (symbolsOn) Layouts.symbols() else Layouts.letters()
    private val keyRects = ArrayList<KeyRect>()
    private val candRects = ArrayList<Pair<Candidate, RectF>>()
    private val toolbarRects = ArrayList<Pair<ToolbarAction, RectF>>()
    private val bottomRects = ArrayList<Pair<BottomAction, RectF>>()
    private val pointerKey = HashMap<Int, KeyRect>()
    private val pointerCand = HashMap<Int, Candidate>()

    private val density = resources.displayMetrics.density
    private val keyHeight = 46f * density
    private val stripHeight = 48f * density
    private val bottomHeight = 34f * density
    private val gap = 3f * density
    private val pad = 3f * density
    private val corner = 10f * density

    private val bgPaint = Paint().apply { color = C_BG }
    private val pillPaint = Paint().apply { color = C_PILL }
    private val accentPaint = Paint().apply { color = C_ACCENT_BG }
    private val pressedPaint = Paint().apply { color = C_PRESSED }
    private val candPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = C_TEXT }
    private val composePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = C_ACCENT_TEXT }
    private val iconPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = C_HINT }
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
        minimumHeight = (pad * 2 + stripHeight + 4 * keyHeight + 3 * gap + bottomHeight).toInt()
    }

    private fun textPaints() {
        keyPaint.textSize = keyHeight * 0.40f
        hintPaint.textSize = keyHeight * 0.22f
        candPaint.textSize = stripHeight * 0.44f
        composePaint.textSize = stripHeight * 0.44f
        iconPaint.textSize = stripHeight * 0.46f
        enterPaint.textSize = keyHeight * 0.40f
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

    fun setCandidates(list: List<Candidate>, composingText: String) {
        candidates = list.take(5)
        composing = composingText
        layoutCandidates()
        invalidate()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        layoutKeys()
        layoutCandidates()
        layoutToolbar()
        layoutBottom()
    }

    private fun layoutKeys() {
        keyRects.clear()
        val width = width.toFloat()
        if (width <= 0) return
        val unit = (width - pad * 2) / 10f
        for ((r, row) in rows.withIndex()) {
            val rowWeight = row.keys.sumOf { it.weight.toDouble() }.toFloat()
            val usable = width - pad * 2 - row.offset * unit - (row.keys.size - 1) * gap
            var x = pad + row.offset * unit
            val y = pad + stripHeight + gap + r * (keyHeight + gap)
            for (key in row.keys) {
                val w = usable * key.weight / rowWeight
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
        var x = pad * 2 + if (composing.isEmpty()) 0f else composePaint.measureText(composing) + pad * 2
        val top = pad
        val bottom = pad + stripHeight
        for (cand in candidates) {
            val w = candPaint.measureText(cand.word) + pad * 6
            if (x + w > width * 0.86f) break
            candRects.add(cand to RectF(x, top, x + w, bottom))
            x += w + gap
        }
    }

    private fun layoutToolbar() {
        toolbarRects.clear()
        val width = width.toFloat()
        if (width <= 0) return
        val actions = ToolbarAction.entries
        val top = pad
        val bottom = pad + stripHeight
        actions.forEachIndexed { i, action ->
            val cx = width * (0.08f + 0.21f * i)
            val rect = RectF(cx - stripHeight / 2, top, cx + stripHeight / 2, bottom)
            toolbarRects.add(action to rect)
        }
        micRect.set(width - pad * 2 - stripHeight / 2, top, width - pad * 2 + stripHeight / 2, bottom)
    }

    private fun layoutBottom() {
        bottomRects.clear()
        val width = width.toFloat()
        if (width <= 0) return
        val top = height - bottomHeight
        bottomRects.add(BottomAction.HIDE to RectF(0f, top.toFloat(), width * 0.16f, height.toFloat()))
        bottomRects.add(BottomAction.SWITCH_IME to RectF(width * 0.84f, top.toFloat(), width, height.toFloat()))
    }

    override fun onDraw(canvas: Canvas) {
        canvas.drawPaint(bgPaint)
        drawStrip(canvas)
        drawKeys(canvas)
        drawBottom(canvas)
    }

    private fun drawStrip(canvas: Canvas) {
        val midY = pad + stripHeight / 2
        if (candidates.isEmpty() && composing.isEmpty()) {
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
            if (composing.isNotEmpty()) {
                canvas.drawText(composing, pad * 2, midY + composePaint.textSize / 3, composePaint)
            }
            for ((cand, rect) in candRects) {
                if (rect === candRects.firstOrNull()?.second) {
                    canvas.drawRoundRect(rect, corner, corner, pillPaint)
                }
                canvas.drawText(cand.word, rect.centerX(), midY + candPaint.textSize / 3, candPaint)
            }
            canvas.drawText("🎙", micRect.centerX(), midY + iconPaint.textSize / 3, iconPaint)
        }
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
                KeyKind.MODE, KeyKind.SYMBOLS_TOGGLE -> {
                    val pill = RectF(kr.draw.left + pad, kr.draw.top + pad, kr.draw.right - pad, kr.draw.bottom - pad)
                    if (pressed) canvas.drawRoundRect(pill, corner, corner, pressedPaint) else canvas.drawRoundRect(pill, corner, corner, pillPaint)
                    keyPaint.textSize = keyHeight * 0.32f
                    val label = if (key.kind == KeyKind.MODE) modeLabel else if (symbolsOn) "ABC" else "123"
                    canvas.drawText(label, pill.centerX(), pill.centerY() - (keyPaint.descent() + keyPaint.ascent()) / 2, keyPaint)
                }
                KeyKind.ENTER -> {
                    val pill = RectF(kr.draw.left + pad, kr.draw.top + pad, kr.draw.right - pad, kr.draw.bottom - pad)
                    if (pressed) canvas.drawRoundRect(pill, corner, corner, pressedPaint) else canvas.drawRoundRect(pill, corner, corner, accentPaint)
                    enterPaint.textAlign = Paint.Align.CENTER
                    canvas.drawText(enterIcon.glyph, pill.centerX(), pill.centerY() - (enterPaint.descent() + enterPaint.ascent()) / 2, enterPaint)
                }
                KeyKind.SHIFT, KeyKind.BACKSPACE, KeyKind.GLOBE -> {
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

    private fun drawBottom(canvas: Canvas) {
        if (bottomRects.isEmpty()) layoutBottom()
        iconPaint.textSize = bottomHeight * 0.5f
        for ((action, rect) in bottomRects) {
            val glyph = if (action == BottomAction.HIDE) "⌄" else "🌐"
            canvas.drawText(glyph, rect.centerX(), rect.centerY() - (iconPaint.descent() + iconPaint.ascent()) / 2, iconPaint)
        }
        iconPaint.textSize = stripHeight * 0.46f
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        setMeasuredDimension(
            getDefaultSize(suggestedMinimumWidth, widthMeasureSpec),
            resolveSize(minimumHeight, heightMeasureSpec),
        )
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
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
                KeyKind.MODE -> listener?.onMode()
                KeyKind.GLOBE -> listener?.onBottom(BottomAction.SWITCH_IME)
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
        hitBottom(x, y)?.let {
            listener?.onBottom(it)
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
        if (candidates.isNotEmpty() || composing.isNotEmpty()) {
            return if (micRect.contains(x, y)) ToolbarAction.MIC else null
        }
        return toolbarRects.firstOrNull { it.second.contains(x, y) }?.first
    }
    private fun hitBottom(x: Float, y: Float): BottomAction? = bottomRects.firstOrNull { it.second.contains(x, y) }?.first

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

