package com.keypod

import android.graphics.Canvas
import com.ctify.player.data.Track
import com.ctify.player.player.PlayerHub
import kotlin.math.abs
import kotlin.math.sign

/**
 * Cover Flow: albums side by side, the centre one facing you and the rest turned 70° away,
 * with floor reflections (layout after ipod-classic-js). The wheel flips through; select turns
 * the album round to its track list, select again plays, menu turns it back.
 */
class CoverFlow(private val albums: List<List<Track>>, private val play: (List<Track>, Int) -> Unit) : Custom(uiText("Cover Flow")) {
    private var index = 0
    private var pos = 0f
    private var flipped = false
    private var flip = 0f
    private var sel = 0
    private var top = 0
    private var last = 0L

    /** on the last album (turning on leaves the strip) / showing an album's back */
    val atEnd get() = index >= albums.size - 1
    val turned get() = flipped

    override val animating get() = abs(pos - index) > 0.002f || abs(flip - (if (flipped) 1f else 0f)) > 0.002f

    override fun act(a: Act, v: PodView) {
        if (flipped) {
            val n = albums[index].size
            when (a) {
                Act.UP, Act.LEFT -> if (sel > 0) { sel--; v.app.tick() }
                Act.DOWN, Act.RIGHT -> if (sel < n - 1) { sel++; v.app.tick() }
                Act.SELECT -> play(albums[index], sel)
                Act.BACK -> flipped = false
                Act.PLAY -> PlayerHub.togglePlay()
                Act.NEXT -> PlayerHub.next()
                Act.PREV -> PlayerHub.previous()
                else -> {}
            }
            return
        }
        when (a) {
            Act.UP, Act.LEFT -> if (index > 0) { index--; v.app.tick() }
            Act.DOWN, Act.RIGHT -> if (index < albums.size - 1) { index++; v.app.tick() }
            Act.SELECT -> if (albums.isNotEmpty()) { flipped = true; sel = 0; top = 0 }
            Act.BACK -> v.back()
            Act.PLAY -> PlayerHub.togglePlay()
            Act.NEXT -> PlayerHub.next()
            Act.PREV -> PlayerHub.previous()
            else -> {}
        }
    }

    override fun draw(c: Canvas, v: PodView, k: Skin, w: Float, top: Float, h: Float) {
        k.fill.shader = k.grad(top, h, 0xFF000000, 0xFF1C1E21); c.drawRect(0f, top, w, h, k.fill); k.fill.shader = null
        if (albums.isEmpty()) {
            k.text.color = 0xFF9A9A9A.toInt()
            c.drawText(uiText("No albums"), (w - k.text.measureText(uiText("No albums"))) / 2, (top + h) / 2, k.text)
            return
        }
        // ease towards the chosen album and flip state so it feels like the iPod
        val now = android.os.SystemClock.uptimeMillis()
        val dt = if (last == 0L) 16L else (now - last).coerceIn(1L, 50L)
        last = now
        pos += (index - pos) * minOf(1f, dt / 90f)
        if (abs(pos - index) < 0.002f) pos = index.toFloat()
        val target = if (flipped) 1f else 0f
        flip += (target - flip) * minOf(1f, dt / 110f)
        if (abs(flip - target) < 0.002f) flip = target

        val size = minOf((h - top) * 0.55f, w * 0.46f)
        val cx = w / 2
        val y = top + (h - top) * 0.1f
        val near = size * 0.62f
        val step = size * 0.27f
        val visible = ((w / 2 - near) / step).toInt() + 3
        val others = (255 * (1f - flip)).toInt()
        val order = (index - visible..index + visible).filter { it in albums.indices }.sortedByDescending { abs(it - pos) }
        for (i in order) {
            val off = i - pos
            val clamp = off.coerceIn(-1f, 1f)
            val x = cx + if (abs(off) <= 1f) off * near else sign(off) * (near + (abs(off) - 1f) * step)
            val sz = size * (1f - 0.12f * abs(clamp))
            val t = albums[i][0]
            val b = Art.get(v.context, t.coverUri, t.uri, minOf(Art.px, 600)) { v.invalidate() }
            if (i == index && flip > 0f) continue // drawn on top, turning
            if (others <= 2) continue
            k.rotateY(c, -70f * clamp, x, y + sz / 2) {
                k.reflected(c, b, x - sz / 2, y + (size - sz) / 2, sz, 0xFF0A0B0C.toInt(), if (i == index) 255 else others)
            }
        }
        if (flip > 0f) {
            // turn round the vertical axis and grow a little; past 90° the back (track list) shows
            val t = albums[index][0]
            val b = Art.get(v.context, t.coverUri, t.uri, minOf(Art.px, 600)) { v.invalidate() }
            val sz = size * (1f + 0.3f * flip)
            val l = cx - sz / 2; val tp = y + (size - sz) / 2 + size * 0.06f * flip
            if (flip < 0.5f) k.rotateY(c, -180f * flip, cx, tp + sz / 2) { k.reflected(c, b, l, tp, sz, 0xFF0A0B0C.toInt()) }
            else k.rotateY(c, 180f - 180f * flip, cx, tp + sz / 2) { backside(c, k, albums[index], l, tp, sz) }
        }
        k.text.color = 0xFFFFFFFF.toInt(); k.text.alpha = others
        val cur = albums[index][0]
        val t1 = k.ellipsize(cur.album, k.text, w - 20f)
        c.drawText(t1, (w - k.text.measureText(t1)) / 2, h - 24f, k.text)
        k.thin.color = 0xFFB8BCC2.toInt(); k.thin.alpha = others
        val t2 = k.ellipsize(cur.artist, k.thin, w - 20f)
        c.drawText(t2, (w - k.thin.measureText(t2)) / 2, h - 9f, k.thin)
        k.text.alpha = 255; k.thin.alpha = 255
    }

    /** The back of the album: its title and a short scrolling track list. */
    private fun backside(c: Canvas, k: Skin, album: List<Track>, l: Float, t: Float, sz: Float) {
        k.dst.set(l, t, l + sz, t + sz)
        k.fill.shader = k.grad(t, t + sz, 0xFFF4F5F7, 0xFFD3D7DC); c.drawRoundRect(k.dst, 4f, 4f, k.fill); k.fill.shader = null
        k.line.color = 0xFF8D939B.toInt(); c.drawRoundRect(k.dst, 4f, 4f, k.line)
        val head = 26f
        k.small.color = 0xFF000000.toInt()
        c.drawText(k.ellipsize(album[0].album, k.small, sz - 10f), l + 5f, t + 12f, k.small)
        k.thin.color = 0xFF55595F.toInt(); val oldSize = k.thin.textSize; k.thin.textSize = 9f
        c.drawText(k.ellipsize(album[0].artist, k.thin, sz - 10f), l + 5f, t + 22f, k.thin)
        k.line.color = 0xFFB0B5BC.toInt(); c.drawLine(l + 3f, t + head, l + sz - 3f, t + head, k.line)
        val rh = 14f
        val rows = ((sz - head - 2f) / rh).toInt().coerceAtLeast(1)
        if (sel < top) top = sel
        if (sel >= top + rows) top = sel - rows + 1
        for (r in 0 until rows) {
            val i = top + r
            if (i >= album.size) break
            val ry = t + head + 1f + r * rh
            val on = i == sel
            if (on) { k.fill.shader = k.grad(ry, ry + rh, 0xFF3CB8FF, 0xFF347AB5); c.drawRect(l + 1f, ry, l + sz - 1f, ry + rh, k.fill); k.fill.shader = null }
            k.thin.color = if (on) 0xFFFFFFFF.toInt() else 0xFF1A1A1A.toInt()
            c.drawText(k.ellipsize(album[i].title, k.thin, sz - 40f), l + 5f, ry + rh - 4f, k.thin)
            val d = time(album[i].durationMs)
            c.drawText(d, l + sz - 5f - k.thin.measureText(d), ry + rh - 4f, k.thin)
        }
        k.thin.textSize = oldSize
    }
}
