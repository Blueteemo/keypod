package com.keypod

import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.RadialGradient
import android.graphics.Shader
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

/**
 * Brick, the iPod game: turn the wheel to move the paddle, select to serve.
 * Field, colours and points follow ipod-classic-js's Brick (340 x 260 field, 5 x 8 bricks).
 */
class Brick : Custom("Brick") {
    private enum class Phase { READY, PLAYING, OVER }

    private val rows = 5
    private val cols = 8
    private val bricks = BooleanArray(rows * cols) { true }
    private val colors = listOf(0xFFFFC4C4 to 0xFFEF1A1A, 0xFFFFCAA1 to 0xFFFF781E, 0xFFFEF2BD to 0xFFF0C31F, 0xFFA7FFD1 to 0xFF17C870, 0xFF8CC8FF to 0xFF0064DE)
    private val points = intArrayOf(7, 5, 3, 1, 1)

    private var phase = Phase.READY
    private var lives = 3
    private var score = 0
    private var level = 1
    private var paddle = 170f // centre, in field units
    private var bx = 0f
    private var by = 0f
    private var vx = 0f
    private var vy = 0f
    private var last = 0L

    override val animating get() = phase == Phase.PLAYING

    override fun act(a: Act, v: PodView) {
        when (a) {
            Act.UP, Act.LEFT, Act.PREV -> paddle = (paddle - 14f).coerceIn(35f, 305f)
            Act.DOWN, Act.RIGHT, Act.NEXT -> paddle = (paddle + 14f).coerceIn(35f, 305f)
            Act.SELECT, Act.PLAY -> when (phase) {
                Phase.READY -> serve()
                Phase.OVER -> { reset(); phase = Phase.READY }
                Phase.PLAYING -> {}
            }
            Act.BACK -> v.back()
            else -> {}
        }
        if (phase == Phase.READY) { bx = paddle; by = 260f - 3f - 8f - 7f }
    }

    private fun reset() { bricks.fill(true); lives = 3; score = 0; level = 1 }

    private fun serve() {
        val speed = 2f * 60f * (1f + (level - 1) * 0.15f) // field units per second
        val ang = Math.PI / 4
        vx = (speed * cos(ang)).toFloat() * if (paddle > 170f) -1 else 1
        vy = -(speed * sin(ang)).toFloat()
        bx = paddle; by = 260f - 3f - 8f - 7f
        last = 0L
        phase = Phase.PLAYING
    }

    private fun step(dt: Float) {
        bx += vx * dt; by += vy * dt
        if (bx < 6f) { bx = 6f; vx = abs(vx) }
        if (bx > 334f) { bx = 334f; vx = -abs(vx) }
        if (by < 6f) { by = 6f; vy = abs(vy) }
        val py = 260f - 3f - 8f
        if (vy > 0 && by + 6f >= py && by < py + 8f && abs(bx - paddle) <= 35f + 6f) {
            // bounce angle depends on where the ball hits the paddle, kept between 30° and 150°
            val rel = ((bx - paddle) / 41f).coerceIn(-1f, 1f)
            val ang = Math.PI / 2 - rel * (Math.PI / 3)
            val sp = kotlin.math.hypot(vx, vy)
            vx = (sp * cos(ang)).toFloat(); vy = -(sp * sin(ang)).toFloat()
            by = py - 6f
        }
        if (by > 266f) {
            lives--
            phase = if (lives <= 0) Phase.OVER else Phase.READY
            bx = paddle; by = py - 7f
            return
        }
        val bw = (340f - 3f * (cols + 1)) / cols
        for (r in 0 until rows) for (col in 0 until cols) {
            val i = r * cols + col
            if (!bricks[i]) continue
            val l = 3f + col * (bw + 3f); val t = 6f + 22f + r * (12f + 3f)
            if (bx + 6f > l && bx - 6f < l + bw && by + 6f > t && by - 6f < t + 12f) {
                bricks[i] = false
                score += points[r]
                val fromSide = minOf(abs(bx - l), abs(bx - (l + bw))) < minOf(abs(by - t), abs(by - (t + 12f)))
                if (fromSide) vx = -vx else vy = -vy
                if (bricks.none { it }) { level++; bricks.fill(true); phase = Phase.READY }
                return
            }
        }
    }

    override fun draw(c: Canvas, v: PodView, k: Skin, w: Float, top: Float, h: Float) {
        if (phase == Phase.PLAYING) {
            val now = android.os.SystemClock.uptimeMillis()
            val dt = if (last == 0L) 0.016f else ((now - last).coerceIn(1L, 50L) / 1000f)
            last = now
            // small sub-steps so a fast ball can't jump through a brick
            repeat(4) { if (phase == Phase.PLAYING) step(dt / 4) }
        } else if (phase == Phase.READY) { bx = paddle; by = 260f - 3f - 8f - 7f }

        val fw = w; val fh = h - top
        val sx = fw / 340f; val sy = fh / 260f
        k.fill.shader = k.grad(top, h, 0xFF40A2F7, 0xFF8DCCFE); c.drawRect(0f, top, w, h, k.fill); k.fill.shader = null
        c.save(); c.translate(0f, top); c.scale(sx, sy)
        val bw = (340f - 3f * (cols + 1)) / cols
        for (r in 0 until rows) for (col in 0 until cols) {
            if (!bricks[r * cols + col]) continue
            val l = 3f + col * (bw + 3f); val t = 6f + 22f + r * (12f + 3f)
            k.fill.color = 0x4D000000; c.drawRect(l, t + 2f, l + bw, t + 14f, k.fill)
            k.fill.shader = LinearGradient(0f, t, 0f, t + 12f, colors[r].first.toInt(), colors[r].second.toInt(), Shader.TileMode.CLAMP)
            c.drawRect(l, t, l + bw, t + 12f, k.fill); k.fill.shader = null
        }
        val py = 260f - 3f - 8f
        k.fill.shader = LinearGradient(0f, py, 0f, py + 8f, intArrayOf(0xFFC7C7C7.toInt(), 0xFF555555.toInt(), 0xFF6F6F6F.toInt()), null, Shader.TileMode.CLAMP)
        k.dst.set(paddle - 35f, py, paddle + 35f, py + 8f); c.drawRoundRect(k.dst, 3f, 3f, k.fill); k.fill.shader = null
        if (phase != Phase.OVER) {
            k.fill.shader = RadialGradient(bx - 1.5f, by - 1.5f, 6f, intArrayOf(0xFFABABAB.toInt(), 0xFF626262.toInt(), 0xFF434343.toInt()), floatArrayOf(0.05f, 0.3f, 1f), Shader.TileMode.CLAMP)
            c.drawCircle(bx, by, 6f, k.fill); k.fill.shader = null
        }
        c.restore()
        k.small.color = 0xFFFFFFFF.toInt()
        c.drawText("Score $score", 6f, top + 13f, k.small)
        val lv = "Level $level  \u2665 $lives"
        c.drawText(lv, w - 6f - k.small.measureText(lv), top + 13f, k.small)
        val msg = when (phase) { Phase.READY -> "Press select to serve"; Phase.OVER -> "Game over \u2013 select for a new game"; else -> null }
        if (msg != null) {
            k.text.color = 0xFFFFFFFF.toInt()
            c.drawText(msg, (w - k.text.measureText(msg)) / 2, top + fh * 0.62f, k.text)
        }
    }
}
