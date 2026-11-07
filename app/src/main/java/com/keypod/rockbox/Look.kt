package com.keypod.rockbox

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import kotlin.math.abs

/**
 * Fit: KeyPod Layout. The parts of a theme that make sense outside its fixed screen (colours,
 * font, selector, background picture, battery and play-state icons, progress/volume bar pictures),
 * for KeyPod to draw its own layout with.
 */
class Look(val theme: Theme) {
    val font: SkinFont = theme.uiFont
    val bg = theme.bg
    /** some themes paint text with pictures and leave fg = bg; keep text readable */
    val fg = if (gap(theme.fg, bg) >= 0.3f) theme.fg else if (luma(bg) < 0.5f) Color.WHITE else Color.BLACK
    val selText = if (theme.selector == "pointer" || theme.selector == "inverse" || gap(theme.selText, theme.selStart) >= 0.25f) theme.selText
        else if (luma(theme.selStart) < 0.5f) Color.WHITE else Color.BLACK
    val backdrop: Bitmap? = theme.sbs?.backdrop ?: theme.backdrop

    private val sbs = theme.sbs?.let { SkinRenderer(theme, it) }
    /** the status-bar viewports that hold only the battery / the play state, drawn by the theme's own code */
    val battery = theme.sbs?.let { iconVp(it, "bl", BATTERY) }
    val playState = theme.sbs?.let { iconVp(it, "mp", PLAY) }
    val progress = theme.wps?.let { bar(it, "pb") }
    val volume = theme.wps?.let { bar(it, "pv") }

    private val px = Paint().apply { isFilterBitmap = false }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val src = Rect()
    private val dst = RectF()

    /** Background colour, then the theme's picture covering the area (cropped, never squashed). */
    fun background(c: Canvas, l: Float, t: Float, r: Float, b: Float) {
        fill.shader = null; fill.color = bg
        c.drawRect(l, t, r, b, fill)
        val img = backdrop ?: return
        val sc = maxOf((r - l) / img.width, (b - t) / img.height)
        val w = img.width * sc; val h = img.height * sc
        dst.set(l + (r - l - w) / 2, t + (b - t - h) / 2, 0f, 0f)
        dst.right = dst.left + w; dst.bottom = dst.top + h
        c.save(); c.clipRect(l, t, r, b); c.drawBitmap(img, null, dst, px); c.restore()
    }

    /** The highlighted row the way the theme's selector draws it. */
    fun selection(c: Canvas, l: Float, t: Float, r: Float, b: Float) {
        when (theme.selector) {
            "pointer" -> {}
            "bar (gradient)" -> { fill.shader = LinearGradient(l, 0f, r, 0f, theme.selStart, theme.selEnd, Shader.TileMode.CLAMP); c.drawRect(l, t, r, b, fill); fill.shader = null }
            "bar (inverse)", "inverse" -> { fill.color = fg; c.drawRect(l, t, r, b, fill) }
            else -> { fill.color = theme.selStart; c.drawRect(l, t, r, b, fill) }
        }
    }
    fun selectedText() = if (theme.selector == "pointer") fg else if (theme.selector.contains("inverse")) bg else selText

    fun ellipsize(s: String, w: Float): String {
        if (font.width(s) <= w) return s
        var e = s
        while (e.isNotEmpty() && font.width("$e\u2026") > w) e = e.dropLast(1)
        return "$e\u2026"
    }

    /** Draws [s] centred on the line [cy]. */
    fun text(c: Canvas, s: String, x: Float, cy: Float, color: Int, maxW: Float = Float.MAX_VALUE): Float {
        val e = ellipsize(s, maxW)
        font.draw(c, e, x, cy - font.height / 2f, color)
        return font.width(e)
    }

    /** Draws an icon viewport fitted into a box of height [h], its left edge at [x]; returns its width. */
    fun icon(c: Canvas, vp: SkinVp, state: SkinState, clock: Long, x: Float, cy: Float, h: Float): Float {
        val r = sbs ?: return 0f
        val raw = h / vp.h
        val sc = if (raw >= 1f) raw.toInt().toFloat() else raw // whole steps keep pixel art sharp
        c.save()
        c.translate(x, cy - vp.h * sc / 2)
        c.scale(sc, sc)
        c.translate(-vp.x.toFloat(), -vp.y.toFloat())
        r.renderOne(c, vp, state, clock)
        c.restore()
        return vp.w * sc
    }
    val nextFrame get() = sbs?.nextFrame ?: Long.MAX_VALUE

    /** A progress or volume bar: the theme's bar pictures stretched to the box, else flat theme colours. */
    fun bar(c: Canvas, b: Bar?, l: Float, t: Float, r: Float, h: Float, frac: Float) {
        val f = frac.coerceIn(0f, 1f)
        val img = b?.image
        if (img == null) {
            fill.shader = null; fill.style = Paint.Style.STROKE; fill.strokeWidth = 1f; fill.color = fg
            c.drawRect(l + 0.5f, t + 0.5f, r - 0.5f, t + h - 0.5f, fill)
            fill.style = Paint.Style.FILL
            c.drawRect(l + 2f, t + 2f, l + 2f + (r - l - 4f) * f, t + h - 2f, fill)
            return
        }
        b.backdrop?.let { bk -> src.set(0, 0, bk.bitmap.width, bk.subHeight); dst.set(l, t, r, t + h); c.drawBitmap(bk.bitmap, src, dst, px) }
        val fw = (img.bitmap.width * f).toInt()
        if (fw > 0) { src.set(0, 0, fw, img.subHeight); dst.set(l, t, l + (r - l) * f, t + h); c.drawBitmap(img.bitmap, src, dst, px) }
        b.slider?.let { s ->
            val sw = s.bitmap.width * h / s.subHeight
            val x = l + (r - l - sw) * f
            src.set(0, 0, s.bitmap.width, s.subHeight); dst.set(x, t, x + sw, t + h); c.drawBitmap(s.bitmap, src, dst, px)
        }
    }

    companion object {
        private val BATTERY = setOf("bl", "bc", "bp", "bs", "bt", "bv", "mh")
        private val PLAY = setOf("mp", "mh", "mm", "ps", "mr", "rp")
        private val STRUCTURE = setOf("xd", "t", "if", "and", "or", "V", "Vf", "Vb", "Vs", "ar", "al", "ac", "aL", "aR", "s", "xl", "Vd", "VI")

        fun luma(c: Int) = (0.299f * Color.red(c) + 0.587f * Color.green(c) + 0.114f * Color.blue(c)) / 255f
        fun gap(a: Int, b: Int) = abs(luma(a) - luma(b))

        private fun walk(n: Node, tags: MutableSet<String>, onTag: (Tag) -> Unit = {}): Boolean {
            var text = false
            when (n) {
                is Text -> if (n.s.isNotBlank()) text = true
                is Tag -> { tags += n.name; onTag(n); n.params.forEach { p -> if (p is PCode) text = walk(p.node, tags, onTag) || text } }
                is Line -> n.items.forEach { text = walk(it, tags, onTag) || text }
                is Alternator -> n.lines.forEach { text = walk(it, tags, onTag) || text }
                is Cond -> { text = walk(n.tag, tags, onTag) || text; n.branches.forEach { text = walk(it, tags, onTag) || text } }
                is Viewport -> n.lines.forEach { text = walk(it, tags, onTag) || text }
            }
            return text
        }

        /** A viewport whose only job is the icon for [key]: it draws pictures, no text, nothing else. */
        private fun iconVp(skin: Skin, key: String, allowed: Set<String>): SkinVp? = skin.viewports.firstOrNull { v ->
            if (v.w > 120 || v.h > 60) return@firstOrNull false
            val tags = HashSet<String>()
            val text = v.node.lines.any { walk(it, tags) }
            !text && key in tags && "xd" in tags && tags.all { it in allowed || it in STRUCTURE }
        }

        private fun bar(skin: Skin, kind: String): Bar? {
            var found: Bar? = null
            skin.viewports.forEach { v -> v.node.lines.forEach { l -> walk(l, HashSet()) { t -> (t.data as? Bar)?.let { if (it.kind == kind && it.horizontal && it.image != null && found == null) found = it } } } }
            return found
        }
    }
}
