package com.keypod

import android.graphics.Bitmap
import android.graphics.Camera
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.text.TextPaint
import android.text.TextUtils

/**
 * iPod classic drawing kit. Colours, gloss bars, scrubber diamond, play/pause and battery follow
 * ipod-classic-js by Tanner Villarete (MIT), redrawn for Android's Canvas.
 */
class Skin {
    val text = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { typeface = Typeface.create("sans-serif", Typeface.BOLD); textSize = 12.5f }
    val small = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { typeface = Typeface.create("sans-serif", Typeface.BOLD); textSize = 10f }
    val thin = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { typeface = Typeface.create("sans-serif", Typeface.NORMAL); textSize = 10.5f }
    val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 1f }
    val bmp = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
    val path = Path()
    private val src = Rect()
    val dst = RectF()
    private val camera = Camera()
    private val matrix = Matrix()
    var defaultArt: Bitmap? = null

    fun grad(y0: Float, y1: Float, c0: Long, c1: Long) =
        LinearGradient(0f, y0, 0f, y1, c0.toInt(), c1.toInt(), Shader.TileMode.CLAMP)

    fun ellipsize(s: String, p: TextPaint, w: Float) = TextUtils.ellipsize(s, p, maxOf(0f, w), TextUtils.TruncateAt.END).toString()

    /** Centre-cropped art, or the iPod's default artwork. */
    fun art(c: Canvas, b: Bitmap?, l: Float, t: Float, r: Float, btm: Float, alpha: Int = 255) {
        val img = b ?: defaultArt
        dst.set(l, t, r, btm)
        if (img == null) { fill.shader = grad(t, btm, 0xFFE4E7EB, 0xFFA9B0BA); c.drawRect(dst, fill); fill.shader = null; return }
        val ar = (r - l) / (btm - t); val br = img.width / img.height.toFloat()
        if (br > ar) { val w = (img.height * ar).toInt(); src.set((img.width - w) / 2, 0, (img.width + w) / 2, img.height) }
        else { val h = (img.width / ar).toInt(); src.set(0, (img.height - h) / 2, img.width, (img.height + h) / 2) }
        bmp.alpha = alpha
        c.drawBitmap(img, src, dst, bmp)
        bmp.alpha = 255
    }

    /** Art with the glassy floor reflection under it; [bg] is the colour the reflection fades into. */
    fun reflected(c: Canvas, b: Bitmap?, l: Float, t: Float, size: Float, bg: Int, alpha: Int = 255) {
        art(c, b, l, t, l + size, t + size, alpha)
        val fade = size * 0.3f
        c.save()
        c.clipRect(l, t + size, l + size, t + size + fade)
        c.translate(0f, 2 * (t + size))
        c.scale(1f, -1f)
        art(c, b, l, t, l + size, t + size, alpha * 110 / 255)
        c.restore()
        fill.shader = LinearGradient(0f, t + size, 0f, t + size + fade, bg and 0x00FFFFFF or 0x33000000, bg, Shader.TileMode.CLAMP)
        c.drawRect(l, t + size, l + size, t + size + fade, fill)
        fill.shader = null
    }

    /** Draws [block] turned around the vertical axis through [cx], with perspective. */
    fun rotateY(c: Canvas, deg: Float, cx: Float, cy: Float, block: () -> Unit) {
        c.save()
        camera.save(); camera.rotateY(deg); camera.getMatrix(matrix); camera.restore()
        matrix.preTranslate(-cx, -cy); matrix.postTranslate(cx, cy)
        c.concat(matrix)
        block()
        c.restore()
    }

    /** Title bar: light steel gradient with a blue-grey rule (iPod classic 6G). */
    /** Title bar: light steel gradient with a blue-grey rule; content stays between [l] and [r] (camera cutout). */
    fun header(c: Canvas, w: Float, h: Float, title: String, playing: Boolean?, battery: Int, charging: Boolean, l: Float = 0f, r: Float = w) {
        // dark and OLED keep the steel shine, just turned down
        fill.shader = when (Pal.mode) {
            Pal.DARK -> grad(0f, h, 0xFF4A4E55, 0xFF2A2D32)
            Pal.OLED -> grad(0f, h, 0xFF26282C, 0xFF000000)
            else -> grad(0f, h, 0xFFFEFFFF, 0xFFB1B6B9)
        }
        c.drawRect(0f, 0f, w, h, fill); fill.shader = null
        line.color = if (Pal.dark) 0xFF3B4A55.toInt() else 0xFF7995A3.toInt(); c.drawLine(0f, h - 0.5f, w, h - 0.5f, line)
        val cy = h / 2
        val bx = r - 27f
        battery(c, bx, cy - 5f, battery, charging)
        when (playing) {
            true -> play(c, bx - 13f, cy, 9f)
            false -> pause(c, bx - 13f, cy, 9f)
            null -> {}
        }
        text.color = Pal.c(0xFF000000)
        c.drawText(ellipsize(title, text, bx - 18f - (l + 6f)), l + 6f, cy + 4.5f, text)
    }

    private fun blueIcon(top: Float, bottom: Float) =
        LinearGradient(0f, top, 0f, bottom, intArrayOf(0xFF58C7EF.toInt(), 0xFF3E86AE.toInt(), 0xFF4381A8.toInt()), floatArrayOf(0f, 0.55f, 1f), Shader.TileMode.CLAMP)

    fun play(c: Canvas, x: Float, cy: Float, h: Float) {
        fill.shader = blueIcon(cy - h / 2, cy + h / 2)
        path.reset(); path.moveTo(x, cy - h / 2); path.lineTo(x + h * 0.85f, cy); path.lineTo(x, cy + h / 2); path.close()
        c.drawPath(path, fill); fill.shader = null
    }

    fun pause(c: Canvas, x: Float, cy: Float, h: Float) {
        fill.shader = blueIcon(cy - h / 2, cy + h / 2)
        dst.set(x, cy - h / 2, x + h * 0.32f, cy + h / 2); c.drawRoundRect(dst, 0.8f, 0.8f, fill)
        dst.set(x + h * 0.5f, cy - h / 2, x + h * 0.82f, cy + h / 2); c.drawRoundRect(dst, 0.8f, 0.8f, fill)
        fill.shader = null
    }

    /** Dark glossy shell with a green (or red below 20 %) glossy charge level. */
    fun battery(c: Canvas, x: Float, y: Float, level: Int, charging: Boolean) {
        val w = 20f; val h = 10f
        fill.shader = grad(y, y + h, 0xFF54585B, 0xFF9A9DA0); c.drawRect(x, y, x + w, y + h, fill)
        val lv = level.coerceIn(0, 100) / 100f
        val base = if (level > 20 || charging) 0xFFA5E07F else 0xFFD17F6B
        fill.shader = LinearGradient(0f, y, 0f, y + h,
            intArrayOf(base.toInt(), blend(base, 0xFFFFFFFF, 0.5f), base.toInt(), blend(base, 0xFF000000, 0.35f)),
            floatArrayOf(0.1f, 0.25f, 0.45f, 0.85f), Shader.TileMode.CLAMP)
        c.drawRect(x + 1f, y + 1f, x + 1f + (w - 2f) * lv, y + h - 1f, fill)
        fill.shader = null
        line.color = 0xFF626262.toInt(); c.drawRect(x, y, x + w, y + h, line)
        fill.color = 0xFF626262.toInt(); c.drawRect(x + w, y + 3f, x + w + 1.8f, y + h - 3f, fill)
        if (charging) {
            fill.color = 0xFFFFFFFF.toInt()
            val bx = x + w / 2
            path.reset(); path.moveTo(bx + 1.5f, y + 0.5f); path.lineTo(bx - 3f, y + 5.5f); path.lineTo(bx - 0.3f, y + 5.5f)
            path.lineTo(bx - 1.5f, y + h - 0.5f); path.lineTo(bx + 3f, y + 4.5f); path.lineTo(bx + 0.3f, y + 4.5f); path.close()
            c.drawPath(path, fill)
        }
    }

    /** Progress/volume bar: grey glass track with the blue gloss fill; [diamond] = scrubbing. */
    fun gloss(c: Canvas, l: Float, y: Float, r: Float, h: Float, f: Float, diamond: Boolean) {
        val x = l + (r - l) * f.coerceIn(0f, 1f)
        fill.color = Pal.c(0xFFFFFFFF); c.drawRect(l, y, r, y + h, fill)
        fill.shader = LinearGradient(0f, y, 0f, y + h, intArrayOf(0x38575757, 0x12FFFFFF, 0x00FBFBFB, 0x3B242424),
            floatArrayOf(0f, 0.45f, 0.55f, 1f), Shader.TileMode.CLAMP)
        c.drawRect(l, y, r, y + h, fill)
        if (!diamond && x > l) {
            fill.shader = LinearGradient(0f, y, 0f, y + h, intArrayOf(0xFF3C94DE.toInt(), 0xFF17A1E9.toInt(), 0xFF18A0EA.toInt(), 0xFF2DD7FF.toInt()),
                floatArrayOf(0f, 0.45f, 0.55f, 1f), Shader.TileMode.CLAMP)
            c.drawRect(l, y, x, y + h, fill)
        }
        fill.shader = null
        line.color = Pal.c(0xFF9DA3A8); c.drawRect(l, y, r, y + h, line)
        if (diamond) {
            val d = h * 0.9f
            fill.shader = RadialGradient(x, y + h / 2, d, 0xFF2DD7FF.toInt(), 0xFF18A0EA.toInt(), Shader.TileMode.CLAMP)
            path.reset(); path.moveTo(x, y + h / 2 - d); path.lineTo(x + d, y + h / 2); path.lineTo(x, y + h / 2 + d); path.lineTo(x - d, y + h / 2); path.close()
            c.drawPath(path, fill); fill.shader = null
        }
    }

    /** Speaker with waves (the now-playing marker on a list row). */
    fun speaker(c: Canvas, x: Float, cy: Float, color: Int) {
        fill.color = color
        c.drawRect(x, cy - 2f, x + 2.5f, cy + 2f, fill)
        path.reset(); path.moveTo(x + 1.5f, cy - 2f); path.lineTo(x + 5f, cy - 4.5f); path.lineTo(x + 5f, cy + 4.5f); path.lineTo(x + 1.5f, cy + 2f); path.close()
        c.drawPath(path, fill)
        line.color = color; line.strokeWidth = 1.1f
        dst.set(x + 3f, cy - 3f, x + 9f, cy + 3f); c.drawArc(dst, -50f, 100f, false, line)
        dst.set(x + 3f, cy - 5.5f, x + 12f, cy + 5.5f); c.drawArc(dst, -50f, 100f, false, line)
        line.strokeWidth = 1f
    }

    companion object {
        fun blend(a: Long, b: Long, t: Float): Int {
            fun ch(v: Long, sh: Int) = ((v shr sh) and 0xFF).toInt()
            fun mix(sh: Int) = (ch(a, sh) + (ch(b, sh) - ch(a, sh)) * t).toInt()
            return (0xFF shl 24) or (mix(16) shl 16) or (mix(8) shl 8) or mix(0)
        }
    }
}
