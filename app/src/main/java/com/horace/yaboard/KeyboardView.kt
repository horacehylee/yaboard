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
    fun onMic()
    fun onSpace()
    fun onEnter()
    fun onCandidate(word: String)
}

class KeyboardView(context: Context) : View(context) {

    var listener: KeyboardListener? = null

    private val rows = Layouts.qwerty()
    private val keyRects = ArrayList<KeyRect>()
    private val candidateRects = ArrayList<Pair<Candidate, RectF>>()
    private val pointerKey = HashMap<Int, KeyRect>()
    private val pointerCand = HashMap<Int, Candidate>()

    private var mode = 0 // 0 = English, 1 = Jyutping
    private var shift = false
    private var composing = ""
    private var candidates: List<Candidate> = emptyList()

    private val density = resources.displayMetrics.density
    private val keyHeight = 52f * density
    private val candHeight = 40f * density
    private val gap = 3f * density
    private val pad = 3f * density
    private val corner = 8f * density

    private val bgPaint = Paint().apply { color = C_BG }
    private val keyPaint = Paint().apply { color = C_KEY }
    private val pressedPaint = Paint().apply { color = C_KEY_PRESSED }
    private val specialPaint = Paint().apply { color = C_SPECIAL }
    private val candHighlightPaint = Paint().apply { color = C_CAND_BG }
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = C_TEXT
        textAlign = Paint.Align.CENTER
        typeface = Typeface.DEFAULT_BOLD
    }
    private val candPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = C_TEXT }
    private val composePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = C_ACCENT }

    private class KeyRect(val key: Key, val rect: RectF)

    init {
        minimumHeight = (pad * 2 + candHeight + rows.size * keyHeight + (rows.size - 1) * gap).toInt()
        textPaint.textSize = keyHeight * 0.32f
        candPaint.textSize = candHeight * 0.42f
        composePaint.textSize = candHeight * 0.42f
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        setMeasuredDimension(
            getDefaultSize(suggestedMinimumWidth, widthMeasureSpec),
            resolveSize(minimumHeight, heightMeasureSpec),
        )
    }

    fun setMode(newMode: Int) {
        mode = newMode
        invalidate()
    }

    fun setShift(on: Boolean) {
        shift = on
        invalidate()
    }

    fun setCandidates(list: List<Candidate>, composingText: String) {
        candidates = list.take(9)
        composing = composingText
        layoutCandidates()
        invalidate()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        layoutKeys()
        layoutCandidates()
    }

    private fun layoutKeys() {
        keyRects.clear()
        val width = width.toFloat()
        if (width <= 0) return
        for ((r, row) in rows.withIndex()) {
            val rowWeight = row.sumOf { it.weight.toDouble() }.toFloat()
            val usable = width - pad * 2 - (row.size - 1) * gap
            var x = pad
            val y = pad + candHeight + gap + r * (keyHeight + gap)
            for (key in row) {
                val w = usable * key.weight / rowWeight
                val rect = RectF(x, y, x + w, y + keyHeight)
                keyRects.add(KeyRect(key, rect))
                x += w + gap
            }
        }
    }

    private fun layoutCandidates() {
        candidateRects.clear()
        val width = width.toFloat()
        if (width <= 0) return
        candPaint.textSize = candHeight * 0.42f
        var x = pad + if (composing.isEmpty()) 0f else composePaint.measureText(composing) + gap
        for (cand in candidates) {
            val w = candPaint.measureText(cand.word) + pad * 5
            if (x + w > width - pad) break
            candidateRects.add(cand to RectF(x, pad, x + w, pad + candHeight))
            x += w + gap
        }
    }

    override fun onDraw(canvas: Canvas) {
        canvas.drawPaint(bgPaint)
        composePaint.textSize = candHeight * 0.42f
        if (composing.isNotEmpty()) {
            canvas.drawText(composing, pad, pad + candHeight * 0.72f, composePaint)
        }
        candidates.forEachIndexed { i, cand ->
            val rect = candidateRects.getOrNull(i)?.second ?: return@forEachIndexed
            if (i == 0) canvas.drawRoundRect(rect, corner, corner, candHighlightPaint)
            val cx = rect.centerX()
            val cy = rect.centerY() - (candPaint.descent() + candPaint.ascent()) / 2f
            canvas.drawText(cand.word, cx, cy, candPaint)
        }
        textPaint.textSize = keyHeight * 0.32f
        for (kr in keyRects) {
            val pressed = pointerKey.containsValue(kr)
            val special = kr.key.kind != KeyKind.CHAR
            canvas.drawRoundRect(kr.rect, corner, corner, if (pressed) pressedPaint else if (special) specialPaint else keyPaint)
            val label = when {
                kr.key.kind == KeyKind.MODE -> if (mode == 0) "EN" else "粵"
                kr.key.kind == KeyKind.CHAR && shift -> kr.key.label.uppercase()
                else -> kr.key.label
            }
            if (kr.key.kind == KeyKind.MODE || kr.key.kind == KeyKind.CHAR && shift) {
                textPaint.color = C_ACCENT
            } else {
                textPaint.color = C_TEXT
            }
            val cx = kr.rect.centerX()
            val cy = kr.rect.centerY() - (textPaint.descent() + textPaint.ascent()) / 2f
            canvas.drawText(label, cx, cy, textPaint)
        }
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN -> press(event)
            MotionEvent.ACTION_MOVE -> drag(event)
            MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP -> release(event)
            MotionEvent.ACTION_CANCEL -> {
                pointerKey.clear()
                pointerCand.clear()
                invalidate()
            }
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
                KeyKind.MIC -> listener?.onMic()
                KeyKind.ENTER -> listener?.onEnter()
                else -> pointerKey[id] = kr
            }
        } ?: hitCandidate(x, y)?.let { pointerCand[id] = it }
        invalidate()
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
        if (event.actionMasked == MotionEvent.ACTION_UP) {
            pointerKey.clear()
            pointerCand.clear()
        }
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

    private fun hitKey(x: Float, y: Float): KeyRect? = keyRects.firstOrNull { it.rect.contains(x, y) }

    private fun hitCandidate(x: Float, y: Float): Candidate? =
        candidateRects.firstOrNull { it.second.contains(x, y) }?.first

    private companion object {
        val C_BG = 0xFF101418.toInt()
        val C_KEY = 0xFF262B31.toInt()
        val C_KEY_PRESSED = 0xFF3A4149.toInt()
        val C_SPECIAL = 0xFF1B2026.toInt()
        val C_CAND_BG = 0xFF2A3138.toInt()
        val C_TEXT = 0xFFE8EAED.toInt()
        val C_ACCENT = 0xFF8AB4F8.toInt()
    }
}
