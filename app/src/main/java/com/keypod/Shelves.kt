package com.keypod

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.os.SystemClock
import android.text.TextPaint
import android.text.TextUtils
import com.ctify.player.player.PlayerHub
import kotlinx.coroutines.launch

/** One tile on a shelf: a cover (or a coloured square with a glyph), a title and a grey line. */
class Card(
    val title: String,
    val sub: String? = null,
    val cover: String? = null,
    val audio: String? = null,
    val glyph: String? = null,
    val tint: Int = 0xFF3C8CE7.toInt(),
    val onLong: (() -> Unit)? = null,
    val go: () -> Unit,
)

/** A list row as a card, so shelves reuse the menus' rows (their select and hold menus). */
fun Item.card(glyph: String? = null, tint: Int = 0xFF3C8CE7.toInt()) = Card(label, sub, cover, audio, glyph, tint, onLong, onSelect)

/**
 * A row of cards under a title. [chips] shelves are a strip of buttons (Search, Genres…) instead of
 * covers. [seeAll] adds a last card that opens the full list.
 */
class Shelf(val title: String, val chips: Boolean = false, val seeAll: (() -> Unit)? = null, val load: suspend () -> List<Card>) {
    internal var cards: List<Card> = emptyList()
    /** 0 loading, 1 ready, 2 failed */
    internal var state = 0
    internal var col = 0
    internal var x = Glide()
    internal fun all(): List<Card> = cards + listOfNotNull(seeAll?.takeIf { cards.isNotEmpty() }?.let { Card("See All", glyph = "\u2192", tint = 0xFF8A93A0.toInt(), go = it) })
}

/** A value that glides to where it's sent (ease-out), for the shelves' scrolling. */
internal class Glide {
    private var from = 0f
    private var to = 0f
    private var at = 0L
    fun now(): Float { val p = ((SystemClock.uptimeMillis() - at) / 240f).coerceIn(0f, 1f); return from + (to - from) * ease(p) }
    fun go(v: Float) { if (v == to) return; from = now(); to = v; at = SystemClock.uptimeMillis() }
    val moving get() = SystemClock.uptimeMillis() - at < 260
}

/**
 * A modern home made of shelves, like a streaming app's front page but driven by the wheel: turning
 * moves from card to card along a shelf and on to the next one; left and right jump between shelves.
 * Shelves load on their own and drop out when empty. With a Rockbox style the plain list is used instead.
 */
class ShelfScreen(title: String, private val fixed: List<Shelf>, private val later: (suspend () -> List<Shelf>)? = null) : Custom(title) {
    private var shelves: List<Shelf> = fixed
    private var started = false
    private var row = 0
    private var selAt = 0L
    private val y = Glide()
    /** where the highlighted card is, for the hold menu's flip */
    val cardRect = RectF()
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 2f }
    private val head = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { typeface = Typeface.DEFAULT_BOLD; textSize = 12f }
    private val name = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 10f }
    private val sub = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 8.5f; color = 0xFF7A8088.toInt() }
    private val glyphP = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; typeface = Typeface.DEFAULT_BOLD }
    private val r = RectF()

    private fun visible() = shelves.filter { it.state == 0 || it.state == 1 && it.cards.isNotEmpty() }
    private fun current(): Card? = visible().getOrNull(row)?.let { s -> s.all().getOrNull(s.col) }

    private fun start(v: PodView) {
        started = true
        fun load(s: Shelf) = v.scope.launch {
            runCatching { s.load() }.onSuccess { s.cards = it; s.state = 1 }.onFailure { s.state = 2 }
            v.invalidate()
        }
        shelves.forEach(::load)
        later?.let { more -> v.scope.launch { val extra = runCatching { more() }.getOrDefault(emptyList()); shelves = shelves + extra; extra.forEach(::load); v.invalidate() } }
    }

    override val animating: Boolean
        get() = y.moving || shelves.any { it.state == 0 || it.x.moving } || SystemClock.uptimeMillis() - selAt < 200

    override fun act(a: Act, v: PodView) {
        val rows = visible()
        val s = rows.getOrNull(row)
        val before = row to s?.col
        when (a) {
            Act.DOWN -> if (s != null) { if (s.col < s.all().size - 1) s.col++ else if (row < rows.size - 1) { row++; rows[row].col = 0 } }
            Act.UP -> if (s != null) { if (s.col > 0) s.col-- else if (row > 0) { row--; rows[row].col = rows[row].all().size - 1 } }
            Act.RIGHT -> if (row < rows.size - 1) row++
            Act.LEFT -> if (row > 0) row-- else v.back()
            Act.SELECT -> current()?.go?.invoke()
            Act.BACK -> v.back()
            Act.PLAY -> PlayerHub.togglePlay()
            Act.NEXT -> PlayerHub.next()
            Act.PREV -> PlayerHub.previous()
            else -> {}
        }
        if (before != (row to rows.getOrNull(row)?.col)) { selAt = SystemClock.uptimeMillis(); v.app.tick() }
    }

    /** a letter key jumps to the next shelf whose title starts with it */
    fun jump(ch: Char, v: PodView) {
        val rows = visible()
        val i = (1..rows.size).map { (row + it) % rows.size }.firstOrNull { rows[it].title.startsWith(ch, true) } ?: return
        row = i; selAt = SystemClock.uptimeMillis(); v.app.tick()
    }

    /** holding select: the card's own hold menu (Play, Shuffle, Download…) */
    fun hold() { current()?.onLong?.invoke() }
    fun holdArt(v: PodView) = current()?.let { c -> if (c.cover != null || c.audio != null) Art.get(v.app, c.cover, c.audio, 300) { v.invalidate() } else null }

    override fun draw(c: Canvas, v: PodView, k: Skin, w: Float, top: Float, h: Float) {
        if (!started) start(v)
        fill.shader = LinearGradient(0f, top, 0f, h, 0xFFFFFFFF.toInt(), 0xFFF1F3F6.toInt(), Shader.TileMode.CLAMP)
        c.drawRect(0f, top, w, h, fill); fill.shader = null
        val rows = visible()
        if (rows.isEmpty()) {
            name.color = 0xFF8A9098.toInt(); val m = if (shelves.any { it.state == 0 }) "Loading\u2026" else "Nothing here right now"
            c.drawText(m, (w - name.measureText(m)) / 2, (top + h) / 2, name); return
        }
        row = row.coerceIn(0, rows.size - 1)
        val size = minOf(78f, (w - 16f) / 3.4f)
        fun blockH(s: Shelf) = if (s.chips) 34f else 20f + size + 30f
        // keep the highlighted shelf in view, the one above peeking in
        var sy = 0f; rows.take(row).forEach { sy += blockH(it) }
        val view = h - top
        val want = (sy - (if (row > 0) 26f else 0f)).coerceAtMost(maxOf(0f, rows.sumOf { blockH(it).toDouble() }.toFloat() - view + 6f)).coerceAtLeast(0f)
        y.go(want)
        var by = top + 6f - y.now()
        val clock = SystemClock.uptimeMillis()
        rows.forEachIndexed { i, s ->
            val bh = blockH(s)
            if (by > h || by + bh < top) { by += bh; return@forEachIndexed }
            val on = i == row
            val cards = s.all()
            s.col = s.col.coerceIn(0, maxOf(0, cards.size - 1))
            if (s.chips) {
                // a strip of pill buttons
                var x = 8f
                val xs = cards.map { cd -> val cw = name.measureText(cd.title) + 22f; (x to cw).also { x += cw + 6f } }
                xs.getOrNull(s.col)?.let { (bx, cw) ->
                    // scroll just enough to show the highlighted pill and a bit of the next
                    val cur = s.x.now()
                    val t = when { bx + cw + 30f - cur > w -> bx + cw + 30f - w; bx - 8f < cur -> maxOf(0f, bx - 8f); else -> cur }
                    if (on) s.x.go(t)
                }
                val shift = s.x.now()
                cards.forEachIndexed { j, cd ->
                    val (bx0, cw) = xs[j]; val cx = bx0 - shift
                    if (cx > w || cx + cw < 0) return@forEachIndexed
                    r.set(cx, by + 6f, cx + cw, by + 28f)
                    val sel = on && j == s.col
                    if (sel) {
                        fill.shader = LinearGradient(0f, r.top, 0f, r.bottom, 0xFF3CB8FF.toInt(), 0xFF347AB5.toInt(), Shader.TileMode.CLAMP)
                        c.drawRoundRect(r, 11f, 11f, fill); fill.shader = null; cardRect.set(r)
                    } else {
                        fill.color = 0xFFE6E9EE.toInt(); c.drawRoundRect(r, 11f, 11f, fill)
                    }
                    name.color = if (sel) Color.WHITE else 0xFF2B2F35.toInt()
                    c.drawText(cd.title, cx + 11f, by + 21f, name)
                }
                by += bh; return@forEachIndexed
            }
            head.color = if (on) 0xFF2A69D3.toInt() else 0xFF1E2126.toInt()
            c.drawText(TextUtils.ellipsize(s.title, head, w - 16f, TextUtils.TruncateAt.END).toString(), 8f, by + 14f, head)
            val cy = by + 20f
            if (s.state == 0) {
                // grey tiles breathing while the shelf loads
                val a = 0.55f + 0.45f * ((kotlin.math.sin(clock / 260.0) + 1) / 2).toFloat()
                fill.color = 0xFFDDE1E6.toInt(); fill.alpha = (255 * a).toInt()
                for (j in 0 until 4) { r.set(8f + j * (size + 8f), cy, 8f + j * (size + 8f) + size, cy + size); c.drawRoundRect(r, 5f, 5f, fill) }
                fill.alpha = 255; by += bh; return@forEachIndexed
            }
            // keep the highlighted card in view with the next one peeking
            val step = size + 8f
            val target = (s.col * step - (w - size) / 2 + 8f).coerceIn(0f, maxOf(0f, cards.size * step + 8f - w))
            s.x.go(target)
            val sx = s.x.now()
            cards.forEachIndexed { j, cd ->
                val x = 8f + j * step - sx
                if (x > w || x + size < 0) return@forEachIndexed
                val sel = on && j == s.col
                val grow = if (sel) 1f + 0.06f * ease((clock - selAt) / 160f) else 1f
                val gs = size * grow
                r.set(x + (size - gs) / 2, cy + (size - gs) / 2, x + (size + gs) / 2, cy + (size + gs) / 2)
                if (cd.cover != null || cd.audio != null) {
                    k.art(c, Art.get(v.app, cd.cover, cd.audio, 160) { v.invalidate() }, r.left, r.top, r.right, r.bottom)
                } else {
                    fill.shader = LinearGradient(0f, r.top, 0f, r.bottom, lighter(cd.tint), cd.tint, Shader.TileMode.CLAMP)
                    c.drawRoundRect(r, 6f, 6f, fill); fill.shader = null
                    val g = cd.glyph ?: cd.title.take(1)
                    glyphP.textSize = if (g.length > 2) gs * 0.22f else gs * 0.38f
                    val b = android.graphics.Rect(); glyphP.getTextBounds(g, 0, g.length, b)
                    c.drawText(g, r.centerX() - glyphP.measureText(g) / 2, r.centerY() - b.exactCenterY(), glyphP)
                }
                if (sel) { stroke.color = 0xFF2A69D3.toInt(); r.inset(-2f, -2f); c.drawRoundRect(r, 7f, 7f, stroke); cardRect.set(x, cy, x + size, cy + size) }
                name.color = if (sel) 0xFF2A69D3.toInt() else 0xFF1E2126.toInt(); name.isFakeBoldText = sel
                c.drawText(TextUtils.ellipsize(cd.title, name, size, TextUtils.TruncateAt.END).toString(), x, cy + size + 13f, name)
                name.isFakeBoldText = false
                cd.sub?.let { t -> c.drawText(TextUtils.ellipsize(t, sub, size, TextUtils.TruncateAt.END).toString(), x, cy + size + 24f, sub) }
            }
            by += bh
        }
    }

    private fun lighter(c: Int) = Color.rgb(minOf(255, Color.red(c) + 50), minOf(255, Color.green(c) + 50), minOf(255, Color.blue(c) + 50))
}
