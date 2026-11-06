package com.keypod

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.media.AudioManager
import android.text.TextPaint
import android.text.TextUtils
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import kotlin.math.abs
import kotlin.math.ceil

private const val TB = 20f // title bar height in iPod pixels

private fun grad(y0: Float, y1: Float, c0: Long, c1: Long) =
    LinearGradient(0f, y0, 0f, y1, c0.toInt(), c1.toInt(), Shader.TileMode.CLAMP)

fun time(ms: Long): String { val s = maxOf(0L, ms) / 1000; return "%d:%02d".format(s / 60, s % 60) }

/** The whole UI: one view drawn in iPod pixels (short side = 240) scaled to the real screen. */
@SuppressLint("ViewConstructor")
class PodView(private val app: MainActivity) : View(app) {
    val stack = ArrayList<Screen>()
    val top: Screen get() = stack.last()
    var battery = 100
    var charging = false

    private var s = 1f
    private var lw = 320f
    private var lh = 240f
    private val ticker = Ticker(20f)
    private val slop = ViewConfiguration.get(app).scaledTouchSlop
    private var downX = 0f
    private var downY = 0f
    private var lastY = 0f
    private var moved = false
    private var flashMsg: String? = null
    private var flashUntil = 0L
    private var volumeUntil = 0L
    private val audio = app.getSystemService(android.content.Context.AUDIO_SERVICE) as AudioManager

    private val text = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { typeface = Typeface.create("sans-serif", Typeface.BOLD); textSize = 12.5f }
    private val small = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { typeface = Typeface.create("sans-serif", Typeface.BOLD); textSize = 10f }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 1f }
    private val bmp = Paint(Paint.FILTER_BITMAP_FLAG)
    private val path = Path()
    private val src = Rect()
    private val dst = RectF()

    init { isFocusable = true; isFocusableInTouchMode = true }

    fun push(scr: Screen) { stack += scr; invalidate() }

    fun back() {
        if (stack.size > 1) { stack.removeAt(stack.size - 1); (top as? ListScreen)?.refresh(); invalidate() }
        else app.moveTaskToBack(true)
    }

    fun flash(msg: String) { flashMsg = msg; flashUntil = now() + 1500; invalidate(); postInvalidateDelayed(1600) }

    private fun now() = android.os.SystemClock.uptimeMillis()

    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) {
        s = podScale(w, h); lw = w / s; lh = h / s
    }

    // ---------- input ----------

    fun act(a: Act) {
        when (val t = top) {
            is ListScreen -> when (a) {
                Act.UP -> move(t, -1)
                Act.DOWN -> move(t, 1)
                Act.SELECT, Act.RIGHT -> t.items.getOrNull(t.sel)?.onSelect?.invoke()
                Act.BACK, Act.LEFT -> back()
                Act.PLAY -> app.playPause()
                Act.NEXT -> app.player?.seekToNext()
                Act.PREV -> app.player?.seekToPrevious()
            }
            is NowPlaying -> when (a) {
                Act.UP, Act.DOWN -> wheelNow(t, if (a == Act.DOWN) 1 else -1)
                Act.SELECT -> t.scrub = !t.scrub
                Act.BACK -> if (t.scrub) t.scrub = false else back()
                Act.PLAY -> app.playPause()
                Act.NEXT, Act.RIGHT -> app.player?.seekToNext()
                Act.PREV, Act.LEFT -> app.player?.seekToPrevious()
            }
            is KeyTest -> if (a == Act.BACK) back()
        }
        invalidate()
    }

    fun longSelect() {
        val t = top as? ListScreen ?: return
        t.items.getOrNull(t.sel)?.onLong?.invoke()
    }

    /** Letter keys jump to the first entry with that letter (QWERTY phones). */
    fun jump(c: Char) {
        val t = top as? ListScreen ?: return
        val i = t.items.indexOfFirst { sortKey(it.label).startsWith(c.lowercaseChar()) }
        if (i >= 0) { t.sel = i; app.tick(); invalidate() }
    }

    fun log(msg: String) {
        val t = top as? KeyTest ?: return
        t.log.add(0, msg)
        if (t.log.size > 30) t.log.removeAt(t.log.size - 1)
        invalidate()
    }

    private fun move(t: ListScreen, d: Int) {
        val n = (t.sel + d).coerceIn(0, maxOf(0, t.items.size - 1))
        if (n != t.sel) { t.sel = n; app.tick() }
    }

    private fun wheelNow(t: NowPlaying, d: Int) {
        val p = app.player ?: return
        app.tick()
        if (t.scrub) {
            p.seekTo((p.currentPosition + d * 5000L).coerceIn(0L, maxOf(0L, p.duration)))
        } else {
            audio.adjustStreamVolume(AudioManager.STREAM_MUSIC, if (d > 0) AudioManager.ADJUST_RAISE else AudioManager.ADJUST_LOWER, 0)
            volumeUntil = now() + 1500
            postInvalidateDelayed(1600)
        }
    }

    private fun wheel(n: Int) = repeat(abs(n)) { act(if (n > 0) Act.DOWN else Act.UP) }

    override fun onGenericMotionEvent(e: MotionEvent): Boolean {
        if (e.action == MotionEvent.ACTION_SCROLL) {
            val v = e.getAxisValue(MotionEvent.AXIS_VSCROLL)
            if (top is KeyTest) { log("scroll v=%.2f src=0x%x".format(v, e.source)); return true }
            if (v != 0f) wheel(if (v > 0) -ceil(abs(v)).toInt() else ceil(abs(v)).toInt())
            return true
        }
        return super.onGenericMotionEvent(e)
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> { downX = e.x; downY = e.y; lastY = e.y; moved = false; ticker.reset(); ticker.step = rowH() * s }
            MotionEvent.ACTION_MOVE -> {
                if (abs(e.y - downY) > slop) moved = true
                if (moved) {
                    if (top is KeyTest) log("drag dy=%.0f src=0x%x".format(e.y - lastY, e.source))
                    else wheel(ticker.feed(lastY - e.y))
                    lastY = e.y
                }
            }
            MotionEvent.ACTION_UP -> if (!moved) tap(e.x / s, e.y / s)
        }
        return true
    }

    private fun tap(x: Float, y: Float) {
        if (y < TB) return act(Act.BACK)
        when (val t = top) {
            is ListScreen -> {
                if (stack.size == 1 && isSplit(lw, lh) && x > lw / 2) return
                val i = t.top + ((y - TB) / rowH()).toInt()
                if (i < t.items.size) { t.sel = i; act(Act.SELECT) }
            }
            is NowPlaying -> act(Act.PLAY)
            is KeyTest -> log("tap %.0f,%.0f".format(x, y))
        }
    }

    // ---------- drawing ----------

    private fun rows() = maxOf(3, ((lh - TB) / 22f).toInt())
    private fun rowH() = (lh - TB) / rows()

    override fun onDraw(c: Canvas) {
        c.save()
        c.scale(s, s)
        fill.shader = null; fill.color = 0xFFFFFFFF.toInt()
        c.drawRect(0f, 0f, lw, lh, fill)
        when (val t = top) {
            is ListScreen -> {
                val split = stack.size == 1 && isSplit(lw, lh)
                drawList(c, t, if (split) lw / 2 else lw)
                if (split) drawPane(c)
            }
            is NowPlaying -> drawNow(c, t)
            is KeyTest -> drawKeys(c, t)
        }
        drawTitle(c)
        flashMsg?.let { if (now() < flashUntil) drawFlash(c, it) else flashMsg = null }
        c.restore()
        if (top is NowPlaying && app.player?.isPlaying == true) postInvalidateDelayed(500)
    }

    private fun drawTitle(c: Canvas) {
        fill.shader = grad(0f, TB, 0xFFFDFDFD, 0xFFC4CAD2)
        c.drawRect(0f, 0f, lw, TB, fill)
        fill.shader = null
        line.color = 0xFF7C8590.toInt()
        c.drawLine(0f, TB - 0.5f, lw, TB - 0.5f, line)
        text.color = 0xFF000000.toInt()
        val title = TextUtils.ellipsize(top.title, text, lw - 70, TextUtils.TruncateAt.END).toString()
        c.drawText(title, (lw - text.measureText(title)) / 2, 14.5f, text)
        // play state, left
        val p = app.player
        fill.color = 0xFF2F6FD0.toInt()
        if (p != null && p.mediaItemCount > 0) {
            if (p.isPlaying) {
                path.reset(); path.moveTo(7f, 5.5f); path.lineTo(15f, 10f); path.lineTo(7f, 14.5f); path.close()
                c.drawPath(path, fill)
            } else { c.drawRect(7f, 5.5f, 9.8f, 14.5f, fill); c.drawRect(12f, 5.5f, 14.8f, 14.5f, fill) }
        }
        // battery, right
        val bx = lw - 26f
        line.color = 0xFF4A525C.toInt()
        c.drawRect(bx, 5.5f, bx + 18f, 14.5f, line)
        fill.color = 0xFF4A525C.toInt()
        c.drawRect(bx + 18f, 8f, bx + 20f, 12f, fill)
        val lvl = battery.coerceIn(0, 100) / 100f
        fill.shader = if (battery <= 20 && !charging) grad(6f, 14f, 0xFFF08A7A, 0xFFC8281A) else grad(6f, 14f, 0xFFA8E890, 0xFF3CA82A)
        c.drawRect(bx + 1.5f, 7f, bx + 1.5f + 15f * lvl, 13f, fill)
        fill.shader = null
    }

    private fun drawList(c: Canvas, t: ListScreen, w: Float) {
        val items = t.items
        val vis = rows(); val rh = rowH()
        if (t.sel < t.top) t.top = t.sel
        if (t.sel >= t.top + vis) t.top = t.sel - vis + 1
        t.top = t.top.coerceIn(0, maxOf(0, items.size - vis))
        val bar = items.size > vis
        val rw = if (bar) w - 8f else w
        if (items.isEmpty()) {
            text.color = 0xFF8A8A8A.toInt()
            val msg = if (Library.songs.isEmpty()) "No music found" else "Empty"
            c.drawText(msg, (w - text.measureText(msg)) / 2, TB + (lh - TB) / 2, text)
        }
        for (i in 0 until vis) {
            val idx = t.top + i
            if (idx >= items.size) break
            val it = items[idx]
            val y = TB + i * rh
            val on = idx == t.sel
            if (on) {
                fill.shader = grad(y, y + rh, 0xFF6CABF5, 0xFF2A69D3)
                c.drawRect(0f, y, rw, y + rh, fill)
                fill.shader = null
            }
            text.color = if (on) 0xFFFFFFFF.toInt() else 0xFF000000.toInt()
            val label = TextUtils.ellipsize(it.label, text, rw - (if (it.arrow) 22 else 12), TextUtils.TruncateAt.END).toString()
            c.drawText(label, 6f, y + rh / 2 + 4.5f, text)
            if (it.arrow) {
                line.color = if (on) 0xFFFFFFFF.toInt() else 0xFF8A8A8A.toInt()
                line.strokeWidth = 2f
                val cx = rw - 9f; val cy = y + rh / 2
                c.drawLine(cx - 3f, cy - 4f, cx + 1f, cy, line); c.drawLine(cx + 1f, cy, cx - 3f, cy + 4f, line)
                line.strokeWidth = 1f
            }
        }
        if (bar) {
            val x = w - 8f; val h = lh - TB
            fill.color = 0xFFEDEDED.toInt(); c.drawRect(x, TB, w, lh, fill)
            line.color = 0xFF9A9A9A.toInt(); c.drawLine(x + 0.5f, TB, x + 0.5f, lh, line)
            val th = maxOf(12f, h * vis / items.size)
            val ty = TB + (h - th) * t.top / maxOf(1, items.size - vis)
            fill.shader = LinearGradient(x, 0f, w, 0f, 0xFF6CABF5.toInt(), 0xFF2A69D3.toInt(), Shader.TileMode.CLAMP)
            c.drawRect(x + 1.5f, ty + 1f, w - 1f, ty + th - 1f, fill)
            fill.shader = null
        }
    }

    private fun current(): Song? = app.player?.currentMediaItem?.mediaId?.toLongOrNull()?.let { Library.byId[it] }

    private fun drawArt(c: Canvas, b: Bitmap?, l: Float, t: Float, r: Float, btm: Float) {
        dst.set(l, t, r, btm)
        if (b == null) {
            fill.shader = grad(t, btm, 0xFFE4E7EB, 0xFFA9B0BA)
            c.drawRect(dst, fill); fill.shader = null
            text.color = 0xFFFFFFFF.toInt()
            val old = text.textSize; text.textSize = (btm - t) * 0.45f
            c.drawText("\u266A", (l + r - text.measureText("\u266A")) / 2, t + (btm - t) * 0.66f, text)
            text.textSize = old
            return
        }
        // center-crop into the box
        val ar = (r - l) / (btm - t); val br = b.width / b.height.toFloat()
        if (br > ar) { val w = (b.height * ar).toInt(); src.set((b.width - w) / 2, 0, (b.width + w) / 2, b.height) }
        else { val h = (b.width / ar).toInt(); src.set(0, (b.height - h) / 2, b.width, (b.height + h) / 2) }
        c.drawBitmap(b, src, dst, bmp)
    }

    private fun drawPane(c: Canvas) {
        val x = lw / 2
        val song = current() ?: Library.songs.firstOrNull()
        drawArt(c, song?.let { Art.get(app, it) { invalidate() } }, x, TB, lw, lh)
        fill.shader = LinearGradient(x, 0f, x + 6f, 0f, 0x55000000, 0, Shader.TileMode.CLAMP)
        c.drawRect(x, TB, x + 6f, lh, fill); fill.shader = null
    }

    private fun drawNow(c: Canvas, t: NowPlaying) {
        val p = app.player
        if (p == null || p.mediaItemCount == 0) {
            text.color = 0xFF8A8A8A.toInt()
            c.drawText("Nothing playing", (lw - text.measureText("Nothing playing")) / 2, lh / 2, text)
            return
        }
        val md = p.mediaMetadata
        val song = current()
        val art = song?.let { Art.get(app, it) { invalidate() } }
        small.color = 0xFF333333.toInt()
        c.drawText("${p.currentMediaItemIndex + 1} of ${p.mediaItemCount}", 8f, TB + 14f, small)
        val lines = listOf(md.title, md.artist, md.albumTitle).map { it?.toString().orEmpty() }
        val wide = isSplit(lw, lh)
        if (wide) {
            val a = minOf(lh * 0.5f, lw * 0.42f)
            val ay = TB + 22f
            drawArt(c, art, 10f, ay, 10f + a, ay + a)
            val tx = 20f + a; val tw = lw - tx - 8f
            lines.forEachIndexed { i, s ->
                text.color = if (i == 0) 0xFF000000.toInt() else 0xFF404040.toInt()
                c.drawText(TextUtils.ellipsize(s, text, tw, TextUtils.TruncateAt.END).toString(), tx, ay + 16f + i * 19f, text)
            }
        } else {
            val a = minOf(lw - 40f, (lh - TB) * 0.5f)
            val ay = TB + 22f
            drawArt(c, art, (lw - a) / 2, ay, (lw + a) / 2, ay + a)
            lines.forEachIndexed { i, s ->
                text.color = if (i == 0) 0xFF000000.toInt() else 0xFF404040.toInt()
                val e = TextUtils.ellipsize(s, text, lw - 16f, TextUtils.TruncateAt.END).toString()
                c.drawText(e, (lw - text.measureText(e)) / 2, ay + a + 20f + i * 18f, text)
            }
        }
        val by = lh - 30f
        if (now() < volumeUntil) {
            val v = audio.getStreamVolume(AudioManager.STREAM_MUSIC) / maxOf(1, audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC)).toFloat()
            bar(c, 24f, by, lw - 24f, v, false)
            small.color = 0xFF333333.toInt()
            c.drawText("\u2212", 10f, by + 8f, small); c.drawText("+", lw - 16f, by + 8f, small)
        } else {
            val dur = p.duration.takeIf { it > 0 } ?: 0L
            val pos = p.currentPosition
            bar(c, 10f, by, lw - 10f, if (dur > 0) pos / dur.toFloat() else 0f, t.scrub)
            small.color = 0xFF333333.toInt()
            c.drawText(time(pos), 10f, by + 22f, small)
            val rem = "-" + time(dur - pos)
            c.drawText(rem, lw - 10f - small.measureText(rem), by + 22f, small)
        }
    }

    private fun bar(c: Canvas, l: Float, y: Float, r: Float, f: Float, diamond: Boolean) {
        val h = 9f
        fill.shader = grad(y, y + h, 0xFFF2F2F2, 0xFFC6C6C6); c.drawRect(l, y, r, y + h, fill)
        val x = l + (r - l) * f.coerceIn(0f, 1f)
        if (!diamond) { fill.shader = grad(y, y + h, 0xFF8CC0F8, 0xFF2A69D3); c.drawRect(l, y, x, y + h, fill) }
        fill.shader = null
        line.color = 0xFF808890.toInt(); c.drawRect(l, y, r, y + h, line)
        if (diamond) {
            fill.color = 0xFF2A69D3.toInt()
            path.reset(); path.moveTo(x, y - 3f); path.lineTo(x + 5f, y + h / 2); path.lineTo(x, y + h + 3f); path.lineTo(x - 5f, y + h / 2); path.close()
            c.drawPath(path, fill)
        }
    }

    private fun drawKeys(c: Canvas, t: KeyTest) {
        small.color = 0xFF333333.toInt()
        c.drawText("Press keys, swipe, scroll. Back/* exits.", 6f, TB + 13f, small)
        t.log.forEachIndexed { i, s ->
            val y = TB + 28f + i * 13f
            if (y > lh - 2) return
            small.color = if (i == 0) 0xFF000000.toInt() else 0xFF707070.toInt()
            c.drawText(TextUtils.ellipsize(s, small, lw - 12f, TextUtils.TruncateAt.END).toString(), 6f, y, small)
        }
    }

    private fun drawFlash(c: Canvas, msg: String) {
        val w = minOf(lw - 20f, text.measureText(msg) + 24f)
        val l = (lw - w) / 2; val y = lh / 2 - 16f
        dst.set(l, y, l + w, y + 32f)
        fill.color = 0xE0303438.toInt(); c.drawRoundRect(dst, 6f, 6f, fill)
        text.color = 0xFFFFFFFF.toInt()
        val e = TextUtils.ellipsize(msg, text, w - 16f, TextUtils.TruncateAt.END).toString()
        c.drawText(e, (lw - text.measureText(e)) / 2, y + 20.5f, text)
    }
}
