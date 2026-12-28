package com.keypod

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import android.text.TextPaint
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * An ebook on the iPod screen: the wheel scrolls line by line (faster when turned fast),
 * select or next goes a page on, previous a page back; the place is kept.
 */
class Reader(private val book: Books.Saved) : Custom(book.title) {
    private class Line(val text: String, val at: Int, val gap: Boolean)

    private val paint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { typeface = Typeface.create("serif", Typeface.NORMAL); textSize = 13f; color = 0xFF1A1A1A.toInt() }
    private val small = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 9f; color = 0xFF8A8F96.toInt() }
    private var lines: List<Line>? = null
    private var wrappedFor = 0f
    private var first = 0
    private var perPage = 10
    private var view: PodView? = null
    private var loading = false

    private fun wrap(text: String, w: Float): List<Line> {
        val out = ArrayList<Line>()
        var at = 0
        for (para in text.split("\n")) {
            val p = para.trim()
            if (p.isEmpty()) { if (out.isNotEmpty() && !out.last().gap) out += Line("", at, true) }
            else wrapText(p, w, paint::measureText).forEach { out += Line(it, at, false) }
            at += para.length + 1
        }
        return out
    }

    override fun draw(c: Canvas, v: PodView, k: Skin, w: Float, top: Float, h: Float) {
        view = v
        c.drawColor(0xFFFBF8F1.toInt())
        val lh = paint.textSize * 1.42f
        perPage = ((h - top - 26f) / lh).toInt().coerceAtLeast(3)
        val l = lines
        if (l == null || wrappedFor != w) {
            if (!loading) {
                loading = true
                v.scope.launch {
                    val text = withContext(Dispatchers.IO) { runCatching { book.file.readText() }.getOrDefault("This book could not be opened.") }
                    val wrapped = withContext(Dispatchers.Default) { wrap(text, w - 20f) }
                    // keep the place across a re-wrap (or from last time)
                    val keepAt = lines?.getOrNull(first)?.at ?: Books.readAt(book.id)
                    lines = wrapped; wrappedFor = w; loading = false
                    first = wrapped.indexOfFirst { it.at >= keepAt }.let { if (it < 0) 0 else it }
                    v.invalidate()
                }
            }
            if (l == null) { c.drawText(uiText("Opening\u2026"), 10f, top + 24f, small); return }
        }
        var y = top + 8f + paint.textSize
        for (i in first until minOf(l.size, first + perPage)) {
            c.drawText(l[i].text, 10f, y, paint)
            y += lh
        }
        // where you are, like the iPod's notes reader
        val pct = if (l.size <= perPage) 100 else (100 * (first + perPage).coerceAtMost(l.size) / l.size)
        val page = uiFormat("Page {0} of {1}", first / perPage + 1, (l.size + perPage - 1) / perPage)
        c.drawText(page, 10f, h - 8f, small)
        val p = "$pct%"; c.drawText(p, w - 10f - small.measureText(p), h - 8f, small)
        small.color = 0xFFDDD8CC.toInt(); c.drawRect(60f + small.measureText(page) - 50f, h - 11f, w - 20f - small.measureText(p), h - 10f, small)
        small.color = 0xFF2A69D3.toInt(); c.drawRect(60f + small.measureText(page) - 50f, h - 11f, 10f + small.measureText(page) + (w - 30f - small.measureText(p) - small.measureText(page)) * pct / 100f, h - 10f, small)
        small.color = 0xFF8A8F96.toInt()
    }

    private fun go(to: Int) {
        val l = lines ?: return
        first = to.coerceIn(0, (l.size - perPage).coerceAtLeast(0))
        l.getOrNull(first)?.let { Books.setReadAt(book.id, it.at) }
        view?.invalidate()
    }

    override fun act(a: Act, v: PodView) {
        when (a) {
            Act.DOWN -> go(first + 1)
            Act.UP -> go(first - 1)
            Act.SELECT, Act.NEXT, Act.RIGHT -> go(first + perPage - 1)
            Act.PREV, Act.LEFT -> go(first - perPage + 1)
            Act.BACK -> v.back()
            else -> {}
        }
    }
}
