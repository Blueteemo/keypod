package com.keypod

import android.graphics.Canvas
import com.ctify.player.data.Track
import com.ctify.player.player.PlayerHub
import kotlin.math.abs
import kotlin.math.sign

/**
 * Cover Flow: albums side by side, the centre one facing you and the rest turned 70° away,
 * with floor reflections (layout after ipod-classic-js). The wheel flips through, select opens.
 */
class CoverFlow(private val albums: List<List<Track>>, private val open: (List<Track>) -> Unit) : Custom("Cover Flow") {
    private var index = 0
    private var pos = 0f
    private var last = 0L

    override val animating get() = abs(pos - index) > 0.002f

    override fun act(a: Act, v: PodView) {
        when (a) {
            Act.UP, Act.LEFT -> if (index > 0) { index--; v.app.tick() }
            Act.DOWN, Act.RIGHT -> if (index < albums.size - 1) { index++; v.app.tick() }
            Act.SELECT -> albums.getOrNull(index)?.let(open)
            Act.BACK -> v.back()
            Act.PLAY -> PlayerHub.togglePlay()
            Act.NEXT -> PlayerHub.next()
            Act.PREV -> PlayerHub.previous()
        }
    }

    override fun draw(c: Canvas, v: PodView, k: Skin, w: Float, top: Float, h: Float) {
        k.fill.shader = k.grad(top, h, 0xFF000000, 0xFF1C1E21); c.drawRect(0f, top, w, h, k.fill); k.fill.shader = null
        if (albums.isEmpty()) {
            k.text.color = 0xFF9A9A9A.toInt()
            c.drawText("No albums", (w - k.text.measureText("No albums")) / 2, (top + h) / 2, k.text)
            return
        }
        // ease towards the chosen album so flicking feels like the iPod
        val now = android.os.SystemClock.uptimeMillis()
        val dt = if (last == 0L) 16L else (now - last).coerceIn(1L, 50L)
        last = now
        pos += (index - pos) * minOf(1f, dt / 90f)
        if (!animating) pos = index.toFloat()

        val size = minOf((h - top) * 0.55f, w * 0.46f)
        val cx = w / 2
        val y = top + (h - top) * 0.1f
        val near = size * 0.62f
        val step = size * 0.27f
        val visible = ((w / 2 - near) / step).toInt() + 3
        val order = (index - visible..index + visible).filter { it in albums.indices }.sortedByDescending { abs(it - pos) }
        for (i in order) {
            val off = i - pos
            val clamp = off.coerceIn(-1f, 1f)
            val x = cx + if (abs(off) <= 1f) off * near else sign(off) * (near + (abs(off) - 1f) * step)
            val scale = 1f - 0.12f * abs(clamp)
            val sz = size * scale
            val t = albums[i][0]
            val b = Art.get(v.context, t.coverUri, t.uri, 300) { v.invalidate() }
            k.rotateY(c, -70f * clamp, x, y + sz / 2) {
                k.reflected(c, b, x - sz / 2, y + (size - sz) / 2, sz, 0xFF0A0B0C.toInt())
            }
        }
        val cur = albums[index][0]
        k.text.color = 0xFFFFFFFF.toInt()
        val t1 = k.ellipsize(cur.album, k.text, w - 20f)
        c.drawText(t1, (w - k.text.measureText(t1)) / 2, h - 24f, k.text)
        k.thin.color = 0xFFB8BCC2.toInt()
        val t2 = k.ellipsize(cur.artist, k.thin, w - 20f)
        c.drawText(t2, (w - k.thin.measureText(t2)) / 2, h - 9f, k.thin)
    }
}
