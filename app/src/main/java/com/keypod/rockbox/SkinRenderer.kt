package com.keypod.rockbox

import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffColorFilter
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import java.util.Calendar
import kotlin.math.log10
import kotlin.math.roundToInt

/**
 * Fit: Adaptive. Where a theme's parts go on a canvas of [w1] x [h1] instead of its own [w0] x [h0]:
 * parts in the first third of an axis stay, parts in the last third move by all the extra room,
 * parts between move in proportion; [top] theme pixels are kept free for the camera.
 */
class Adapt(val w0: Int, val h0: Int, val w1: Int, val h1: Int, val top: Int) {
    fun fx(v: Float) = v + (w1 - w0) * ((v - w0 / 3f) / (w0 / 3f)).coerceIn(0f, 1f)
    fun fy(v: Float) = top + v + (h1 - h0 - top) * ((v - h0 / 3f) / (h0 / 3f)).coerceIn(0f, 1f)
    /** big parts (half an axis or more) and the menu area grow edge to edge; the rest keep their size */
    fun place(x: Int, y: Int, w: Int, h: Int, growX: Boolean, growY: Boolean, out: RectF): RectF {
        val l = if (growX) fx(x.toFloat()) else fx(x + w / 2f) - w / 2f
        val r = if (growX) fx((x + w).toFloat()) else l + w
        val t = if (growY) fy(y.toFloat()) else fy(y + h / 2f) - h / 2f
        val b = if (growY) fy((y + h).toFloat()) else t + h
        // whole theme pixels keep pixel art and fonts sharp
        return out.apply { set(l.roundToInt().toFloat(), t.roundToInt().toFloat(), r.roundToInt().toFloat(), b.roundToInt().toFloat()) }
    }
    fun grows(v: SkinVp) = (v.kind == VpKind.UI || v.w >= w0 / 2) to (v.kind == VpKind.UI || v.h >= h0 / 2)
    fun place(v: SkinVp, out: RectF = RectF()): RectF { val (gx, gy) = grows(v); return place(v.x, v.y, v.w, v.h, gx, gy, out) }
    /** album art grows only when the screen gains room both ways, so it stays square and clear of its neighbours */
    val artScale get() = maxOf(1f, minOf(w1 / w0.toFloat(), (h1 - top) / h0.toFloat()))
}

/**
 * Draws a [Skin] the way Rockbox's skin engine does (apps/gui/skin_engine/skin_render.c):
 * viewports in order, each line evaluated left to right with its conditionals and sublines,
 * pictures and album art on top. The canvas must already be in theme pixels.
 */
class SkinRenderer(private val theme: Theme, private val skin: Skin) {
    /** Fit: Adaptive placement, null = the theme's own size */
    var adapt: Adapt? = null
    /** Adaptive background: mirror the picture past its edges (true) or stretch it to the screen */
    var mirror = true
    /** where the viewport being drawn sits, and whether it grew in each direction */
    private val placed = RectF()
    private var growX = false
    private var growY = false
    private val orig = Rect()
    private var uiLabel: String? = null
    private var hasUiLabel = false
    private val vars = HashMap<String, IntArray>() // value, last change (ms)
    private val bmp = Paint().apply { isFilterBitmap = false }
    private val art = Paint(Paint.FILTER_BITMAP_FLAG)
    private val fill = Paint()
    private val src = Rect()
    private val dst = RectF()
    private var st = SkinState()
    private var now = 0L
    private var first = true

    /** when the next frame is due (sublines, scrolling text, clock); Long.MAX_VALUE = only on change */
    var nextFrame = Long.MAX_VALUE
        private set

    // per viewport while drawing
    private var vp: SkinVp? = null
    private var refresh = true
    private var lineNo = 0
    private var style: TextStyle? = null
    private var aaPending = false
    private val segs = arrayOf(StringBuilder(), StringBuilder(), StringBuilder())
    private var seg = 0
    private var noBreak = false
    private var scroll = false

    /** what clearing a viewport shows: the backdrop picture plus anything drawn with %VB */
    private val back: android.graphics.Bitmap = android.graphics.Bitmap.createBitmap(theme.lcdW, theme.lcdH, android.graphics.Bitmap.Config.ARGB_8888)
    private val backCanvas = Canvas(back)
    private var hasBack = false

    /** Draws the whole skin; returns the viewport the menu goes in (Rockbox's UI viewport), if the skin has one. */
    fun render(c: Canvas, state: SkinState, clock: Long): SkinVp? {
        st = state; now = clock; nextFrame = clock + 1000 // the clock and progress tick every second
        val others = skin.viewports.size > 1
        // the backdrop layer first: background colour, backdrop picture, %VB viewports
        fill.shader = null; fill.color = theme.bg
        backCanvas.drawRect(0f, 0f, theme.lcdW.toFloat(), theme.lcdH.toFloat(), fill)
        val pic = skin.backdrop ?: theme.backdrop
        pic?.let { backCanvas.drawBitmap(it, 0f, 0f, bmp) }
        hasBack = pic != null
        val ad = adapt
        adapt = null // the backdrop layer is drawn at the theme's own size, then fitted as a whole
        for (v in skin.viewports) if (v.onBackdrop && !(v.kind == VpKind.HIDEABLE && v.hidden)) { renderViewport(backCanvas, v, true); hasBack = true }
        adapt = ad
        drawBack(c)
        for (v in skin.viewports) {
            if (v.kind == VpKind.HIDEABLE && v.hidden) continue
            if (v.onBackdrop) continue
            val draw = when (v.kind) {
                VpKind.DEFAULT -> !others
                VpKind.UI -> false
                else -> true
            }
            renderViewport(c, v, draw)
        }
        first = false
        val ui = skin.viewports.filter { it.kind == VpKind.UI }
        return (if (hasUiLabel) ui.firstOrNull { it.label == uiLabel } else null) ?: ui.firstOrNull { it.label == null } ?: ui.firstOrNull()
    }

    /** The font a viewport writes with. */
    fun fontOf(v: SkinVp): SkinFont = skin.fonts[v.fontId] ?: theme.uiFont

    /** The backdrop layer over the whole canvas: as is, or fitted to Adaptive's size by mirroring or stretching. */
    private fun drawBack(c: Canvas) {
        val a = adapt ?: return c.drawBitmap(back, 0f, 0f, bmp)
        if (!mirror) { dst.set(0f, 0f, a.w1.toFloat(), a.h1.toFloat()); c.drawBitmap(back, null, dst, bmp); return }
        // the picture from the top-left, then flipped copies wherever it would end, so its edges carry on
        var j = 0; var y = 0
        while (y < a.h1) {
            var i = 0; var x = 0
            while (x < a.w1) {
                c.save(); c.translate(x.toFloat(), y.toFloat())
                c.scale(if (i % 2 == 1) -1f else 1f, if (j % 2 == 1) -1f else 1f, a.w0 / 2f, a.h0 / 2f)
                c.drawBitmap(back, 0f, 0f, bmp); c.restore()
                x += a.w0; i++
            }
            y += a.h0; j++
        }
    }

    /** Fit: Adaptive — where a viewport goes (the menu area for KeyPod's list). */
    fun placed(v: SkinVp): RectF = adapt?.place(v) ?: RectF(v.x.toFloat(), v.y.toFloat(), (v.x + v.w).toFloat(), (v.y + v.h).toFloat())

    /** Clears an area the way Rockbox clears a viewport: back to the backdrop, else the background colour. */
    fun clear(c: Canvas, x: Int, y: Int, w: Int, h: Int, bg: Int = theme.bg) {
        if (adapt != null) { c.save(); c.clipRect(x, y, x + w, y + h); drawBack(c); c.restore(); return }
        if (hasBack) {
            src.set(x, y, x + w, y + h); dst.set(x.toFloat(), y.toFloat(), (x + w).toFloat(), (y + h).toFloat())
            c.drawBitmap(back, src, dst, bmp)
        } else { fill.shader = null; fill.color = bg; c.drawRect(x.toFloat(), y.toFloat(), (x + w).toFloat(), (y + h).toFloat(), fill) }
    }

    /** One viewport on its own, over whatever is already drawn (KeyPod Layout's icons). */
    fun renderOne(c: Canvas, v: SkinVp, state: SkinState, clock: Long) {
        st = state; now = clock; nextFrame = clock + 1000
        renderViewport(c, v, true, clear = false)
    }

    private fun renderViewport(c: Canvas, v: SkinVp, draw: Boolean, clear: Boolean = true) {
        vp = v; refresh = draw; lineNo = 0; style = null; aaPending = false
        skin.images.forEach { it.display = -1 }
        val a = adapt
        if (a != null) { a.place(v, placed); a.grows(v).let { growX = it.first; growY = it.second } }
        else { placed.set(v.x.toFloat(), v.y.toFloat(), (v.x + v.w).toFloat(), (v.y + v.h).toFloat()); growX = false; growY = false }
        if (draw && clear && c !== backCanvas) {
            if (a != null && !growX && !growY && hasBack) {
                // a part carries the slice of the background picture that was behind it
                orig.set(v.x, v.y, v.x + v.w, v.y + v.h); c.drawBitmap(back, orig, placed, bmp)
            } else if (a != null) { c.save(); c.clipRect(placed); drawBack(c); c.restore() }
            else clear(c, v.x, v.y, v.w, v.h, v.bg)
        }
        c.save()
        c.clipRect(placed)
        c.translate(placed.left, placed.top)
        for (n in v.node.lines) {
            segs.forEach { it.setLength(0) }
            seg = 0; noBreak = false; scroll = false
            evalNode(c, n, first)
            if (draw) writeLine(c, v)
            if (!noBreak) lineNo++
        }
        if (aaPending) drawAlbumArt(c, v)
        for (img in skin.images) if (img.display >= 0 && img.display < img.subs) drawImage(c, v, img, img.display, ix(img.x, img.bitmap.width), iy(img.y, img.subHeight))
        c.restore()
    }

    // ---------- evaluation ----------

    private fun evalNode(c: Canvas, n: Node, force: Boolean) {
        when (n) {
            is Line -> evalLine(c, n, force)
            is Alternator -> evalAlt(c, n, force)
            else -> {}
        }
    }

    private fun evalLine(c: Canvas, l: Line, force: Boolean) {
        for (it in l.items) when (it) {
            is Text -> segs[seg].append(it.s)
            is Tag -> {
                if (it.info.nobreak) noBreak = true
                when (it.name) {
                    "s" -> scroll = true
                    "al", "aL", "ax" -> seg = 0
                    "ac" -> seg = 1
                    "ar", "aR" -> seg = 2
                    else -> if (!nonText(c, it)) value(it, null).text?.let { s -> segs[seg].append(s) }
                }
            }
            is Cond -> evalCond(c, it, force)
            else -> {}
        }
    }

    private fun evalCond(c: Canvas, k: Cond, force: Boolean) {
        val n = k.branches.size
        val v = condIndex(k.tag, n)
        val last = k.last
        k.last = v
        if (n == 1 && v == -1) {
            if (last == 0) hide(k.branches[0])
            return
        }
        if (n > 1 && last >= 0 && v != last && last < n) hide(k.branches[last])
        val b = k.branches.getOrNull(v) ?: return
        evalNode(c, b, force || v != last)
    }

    private fun evalAlt(c: Canvas, a: Alternator, force: Boolean) {
        if (a.lines.isEmpty()) return
        var changed = false
        if (force || a.current < 0) { a.current = a.lines.size - 1; changed = true }
        if (changed || now >= a.nextChange) {
            val start = a.current
            var tryLine = start
            do {
                tryLine = (tryLine + 1) % a.lines.size
                val l = a.lines[tryLine]
                if (l.items.isNotEmpty()) {
                    val t = timeout(l)
                    if (t > 0) { a.current = tryLine; a.nextChange = now + t; break }
                }
            } while (tryLine != start)
        }
        nextFrame = minOf(nextFrame, a.nextChange)
        evalLine(c, a.lines[a.current.coerceIn(0, a.lines.size - 1)], force || changed)
    }

    /** How long a subline stays, in ms (%t, default 2 s). */
    private fun timeout(l: Line): Long {
        var ms = 2000L
        for (it in l.items) {
            if (it is Tag && it.name == "t") {
                ms = when (val p = it.params.getOrNull(0)) { is PDec -> p.tenths * 100L; is PInt -> p.n * 1000L; else -> ms }
            } else if (it is Cond) {
                val v = condIndex(it.tag, it.branches.size)
                if (v >= 0) (it.branches.getOrNull(v) as? Line)?.let { b ->
                    if (b.items.any { x -> x is Tag && x.name == "t" }) ms = maxOf(ms, timeout(b))
                }
            }
        }
        return ms
    }

    /** Rockbox's evaluate_conditional: which branch (0-based), or -1 for a false one-branch %?xx<...>. */
    private fun condIndex(t: Tag, n: Int): Int {
        val r = value(t, maxOf(2, n))
        var i = r.num
        if (i == -1) i = if (n == 1) (if (!r.text.isNullOrEmpty()) 1 else 0) else (if (!r.text.isNullOrEmpty()) 1 else n)
        else if (i > n || i < 1) i = n
        return i - 1
    }

    /** Turns off what a branch that's no longer taken had switched on (its pictures, its viewports). */
    private fun hide(n: Node) {
        when (n) {
            is Line -> n.items.forEach(::hide)
            is Alternator -> n.lines.forEach(::hide)
            is Cond -> n.branches.forEach(::hide)
            is Tag -> when (n.name) {
                "xd" -> (n.data as? ImgShow)?.img?.display = -1
                "Vd" -> n.str(0)?.let { l -> skin.viewports.forEach { if (it.kind == VpKind.HIDEABLE && it.label == l) it.hidden = true } }
            }
            else -> {}
        }
    }

    /** Tags that draw or change state instead of producing text; true when handled. */
    private fun nonText(c: Canvas, t: Tag): Boolean {
        val v = vp ?: return false
        when (t.name) {
            "Vf" -> (t.data as? Int)?.let { v.fg = it }
            "Vb" -> (t.data as? Int)?.let { v.bg = it }
            "Vs" -> style = (t.data as? TextStyle)?.takeIf { it.kind != "clear" }
            "Vd" -> t.str(0)?.let { l -> skin.viewports.forEach { if (it.kind == VpKind.HIDEABLE && it.label == l) it.hidden = false } }
            "VI" -> { uiLabel = t.str(0); hasUiLabel = true }
            "dr" -> if (refresh) (t.data as? Rectangle)?.let { r ->
                val c0 = r.c0 ?: v.fg; val c1 = r.c1 ?: c0
                val rx = ix(r.x, r.w).toFloat(); val ry = iy(r.y, r.h).toFloat()
                fill.shader = if (c0 != c1) LinearGradient(rx, 0f, rx + r.w, 0f, c0, c1, Shader.TileMode.CLAMP) else null
                fill.color = c0
                c.drawRect(rx, ry, rx + r.w, ry + r.h, fill)
                fill.shader = null
            }
            "x" -> (t.data as? SkinImage)?.let { it.display = 0; it.vp = v }
            "xd", "x9" -> (t.data as? ImgShow)?.let { s ->
                if (s.token == null) s.img.display = s.sub else {
                    val r = value(s.token, s.img.subs)
                    var a = r.num
                    if (a == -1) a = if (!r.text.isNullOrEmpty()) 1 else 2
                    a = a - 1 + s.offset
                    s.img.display = if (a >= 0 && a < s.img.subs) a else -1
                }
                s.img.vp = v
            }
            "Cd" -> aaPending = true
            "vs" -> {
                val name = t.str(0) ?: return true
                val op = t.str(1) ?: "set"
                val x = t.int(2) ?: 0
                val max = t.int(3) ?: 0
                val cur = vars.getOrPut(name) { intArrayOf(1, 0) }
                var nv = if (op == "set") x else cur[0] + if (op == "dec") -x else x
                if (op != "set" && max > 0) { if (nv > max) nv = 1 else if (nv < 1) nv = max }
                cur[0] = maxOf(1, nv); cur[1] = (now and 0x7FFFFFFF).toInt()
            }
            "Lb", "Vp", "wi", "T", "Tl", "Vg", "VB", "pm" -> {}
            else -> {
                val bar = t.data as? Bar ?: return false
                if (refresh) drawBar(c, v, bar)
            }
        }
        return true
    }

    // ---------- values (Rockbox's get_token_value) ----------

    class V(val text: String?, val num: Int = -1)

    private fun num(n: Int, text: String = n.toString()) = V(text, n)

    private fun time(ms: Long): String {
        val s = (ms / 1000).coerceAtLeast(0)
        return if (s >= 3600) "%d:%02d:%02d".format(s / 3600, s / 60 % 60, s % 60) else "%d:%02d".format(s / 60, s % 60)
    }

    private fun volumeDb(): Int = if (st.volume <= 0) -74 else (20 * log10(st.volume / maxOf(1, st.volumeMax).toDouble())).roundToInt().coerceIn(-73, 0)

    private fun value(t: Tag, limit: Int?): V {
        val lim = limit ?: 1
        val now = this.now
        return when (t.name) {
            "if" -> lif(t)
            "and", "or" -> {
                var trues = 0
                for (p in t.params) {
                    val tok = (p as? PCode)?.node as? Tag ?: return V(null)
                    if (!value(tok, limit).text.isNullOrEmpty()) trues++ else if (t.name == "and") return V(null)
                }
                V(if (trues > 0) "true" else null)
            }
            "ss" -> {
                val tok = (t.params.getOrNull(2) as? PCode)?.node as? Tag ?: return V(null)
                val s = value(tok, limit).text ?: return V(null)
                val start = t.int(0) ?: 0
                val len = t.int(1) ?: -1
                if (s.length < start) return V(null)
                val from = if (start < 0) (s.length + start).coerceAtLeast(0) else start
                val to = if (len < 0 || from + len > s.length) s.length else from + len
                val out = s.substring(from, to)
                val expect = t.str(3) == "number"
                V(out, if (expect && limit != null && out.firstOrNull()?.isDigit() == true) (out.takeWhile { it.isDigit() }.toIntOrNull() ?: 0) + 1 else -1)
            }
            "pe" -> num(st.playlistSize)
            "pp" -> num(st.playlistPos)
            "pP" -> {
                if (st.playlistSize <= 0) return V(null)
                val pct = st.playlistPos * 100 / st.playlistSize
                V(pct.toString(), if (limit != null && limit != VALUE_ONLY) st.playlistPos * limit / st.playlistSize else pct)
            }
            "pn" -> V("KeyPod")
            "ps" -> V(if (st.shuffle) "s" else null)
            "pv" -> {
                val db = volumeDb()
                val n = when {
                    limit == null -> -1
                    limit == VALUE_ONLY -> db
                    db <= -74 -> 1
                    db == 0 -> limit - 1
                    else -> (limit - 3) * (db + 74 - 1) / 73 + 2
                }
                V(db.toString(), n)
            }
            "C" -> V(if (st.art != null) "C" else null)
            "bl" -> {
                val l = st.battery
                V(l.toString(), if (limit == null) -1 else if (limit == VALUE_ONLY) l else maxOf(lim, 3).let { (it - 2) * l / 100 + 2 })
            }
            "bv" -> V("4.00")
            "bt" -> V("?h ?m")
            "bp" -> V(if (st.plugged) "p" else null)
            "bc" -> V(if (st.charging) "c" else null)
            "mp" -> { val n = st.status + 1; V((n - 1).toString(), n) }
            "mm" -> V(st.repeat.toString(), st.repeat + 1)
            "cc" -> V("c")
            "xf" -> V("0", 1)
            "Sp", "Ss" -> V("100.0")
            "lh" -> V(if (st.busy) "h" else null)
            "mv" -> {
                val tenths = (t.params.getOrNull(0) as? PDec)?.tenths ?: 10
                V(if (st.volumeChangedAt > 0 && now - st.volumeChangedAt < tenths * 100L) "v" else null)
            }
            "pS" -> {
                val tenths = (t.params.getOrNull(0) as? PDec)?.tenths ?: 100
                V(if (st.status != 0 && st.elapsedMs < tenths * 100L) "S" else null)
            }
            "pE" -> {
                val tenths = (t.params.getOrNull(0) as? PDec)?.tenths ?: 100
                V(if (st.lengthMs > 0 && st.lengthMs - st.elapsedMs < tenths * 100L) "E" else null)
            }
            "pc" -> V(time(st.elapsedMs), if (limit == VALUE_ONLY) (st.elapsedMs / 1000).toInt() else -1)
            "pr" -> V(time(st.lengthMs - st.elapsedMs), if (limit == VALUE_ONLY) ((st.lengthMs - st.elapsedMs) / 1000).toInt() else -1)
            "pt", "Pt" -> V(time(st.lengthMs), if (limit == VALUE_ONLY) (st.lengthMs / 1000).toInt() else -1)
            "px" -> {
                val pct = if (st.lengthMs > 0) (st.elapsedMs * 100 / st.lengthMs).toInt() else 0
                V(pct.toString(), if (limit == null) -1 else if (limit == VALUE_ONLY) pct else if (st.lengthMs > 0) (lim * st.elapsedMs / st.lengthMs + 1).toInt() else 1)
            }
            "rp", "rr", "ra" -> V("0", 1)
            "Lt" -> V(st.listTitle)
            "cs" -> num(st.activity)
            "Sx" -> V(t.str(0))
            "vg" -> num(vars[t.str(0)]?.get(0) ?: 1)
            "vl" -> {
                val v = vars[t.str(0)] ?: return V(null)
                val tenths = (t.params.getOrNull(1) as? PDec)?.tenths ?: 10
                V(if (((now and 0x7FFFFFFF) - v[1]) < tenths * 100L) "t" else null)
            }
            "QT", "Qt", "QR", "Qr", "QB", "Qb", "QL", "Ql", "St" -> V("")
            "ia" -> V(st.artist); "Ia" -> V(st.nextArtist)
            "it" -> V(st.title); "It" -> V(st.nextTitle)
            "id" -> V(st.album); "Id" -> V(st.nextAlbum)
            "iA" -> V(st.albumArtist.ifEmpty { st.artist })
            "ig" -> V(st.genre.ifEmpty { null })
            "iy" -> V(st.year.ifEmpty { null }, st.year.toIntOrNull() ?: -1)
            "in" -> V(st.trackNumber.ifEmpty { null })
            "ic", "iG", "ik", "iC", "iv", "Ic", "IA", "IG", "Ig", "Ik", "In", "Iv", "Iy", "IC" -> V(null)
            "fn", "fm" -> V(st.fileName.ifEmpty { st.title })
            "Fn", "Fm" -> V(st.nextTitle)
            "fp" -> V(st.path)
            "fc" -> V(st.codec.ifEmpty { null })
            "fb" -> V(st.bitrate.ifEmpty { null })
            "fk" -> V("44")
            "ff" -> V("44100")
            "fs", "fv", "Fb", "Fc", "Ff", "Fk", "Fp", "Fs", "Fv", "ft" -> V(null)
            "d", "D" -> V(when (t.int(0) ?: 1) { 1 -> st.album; 2 -> st.artist; else -> "Music" })
            "cf" -> V(if (st.is24h) "0" else "1", if (st.is24h) 1 else 2)
            "cd", "ce", "cH", "ck", "cI", "cl", "cm", "cM", "cS", "cy", "cY", "cP", "cp", "ca", "cb", "cu", "cw" -> rtc(t.name)
            else -> V(null)
        }
    }

    private fun rtc(name: String): V {
        val c = Calendar.getInstance()
        val h = c.get(Calendar.HOUR_OF_DAY); val h12 = if (h % 12 == 0) 12 else h % 12
        val d = c.get(Calendar.DAY_OF_MONTH); val m = c.get(Calendar.MONTH) + 1
        val wd = c.get(Calendar.DAY_OF_WEEK) - 1
        return when (name) {
            "cd" -> V("%02d".format(d), d - 1)
            "ce" -> V("%2d".format(d), d - 1)
            "cH" -> V("%02d".format(h), h)
            "ck" -> V("%2d".format(h), h)
            "cI" -> V("%02d".format(h12), h12)
            "cl" -> V("%2d".format(h12), h12)
            "cm" -> V("%02d".format(m), m)
            "cM" -> c.get(Calendar.MINUTE).let { V("%02d".format(it), it) }
            "cS" -> c.get(Calendar.SECOND).let { V("%02d".format(it), it) }
            "cy" -> (c.get(Calendar.YEAR) % 100).let { V("%02d".format(it), it) }
            "cY" -> c.get(Calendar.YEAR).let { V("%04d".format(it), it) }
            "cP" -> V(if (h < 12) "AM" else "PM", if (h < 12) 0 else 1)
            "cp" -> V(if (h < 12) "am" else "pm", if (h < 12) 0 else 1)
            "ca" -> V(arrayOf("Sun", "Mon", "Tue", "Wed", "Thu", "Fri", "Sat")[wd])
            "cb" -> V(arrayOf("Jan", "Feb", "Mar", "Apr", "May", "Jun", "Jul", "Aug", "Sep", "Oct", "Nov", "Dec")[m - 1])
            "cu" -> V((wd + 1).toString(), if (wd == 0) 7 else wd)
            "cw" -> V(wd.toString(), wd + 1)
            else -> V(null)
        }
    }

    /** %if(tag, op, operand[, options]) */
    private fun lif(t: Tag): V {
        val tok = (t.params.getOrNull(0) as? PCode)?.node as? Tag ?: return V(null)
        val opts = t.int(3) ?: VALUE_ONLY
        val r = value(tok, opts)
        var a = r.num
        var numberSet = true
        if (a == -1 && tok.name != "pv") { a = if (!r.text.isNullOrEmpty()) 1 else 0; numberSet = false }
        val op = t.str(1)?.trim().orEmpty()
        val b: Int
        when (val p = t.params.getOrNull(2)) {
            is PStr -> { val out = r.text ?: return V(null); a = out.compareTo(p.s).coerceIn(-1, 1); b = 0 }
            is PInt -> {
                if (!numberSet) r.text?.let { s -> s.trim().let { x -> if (x.firstOrNull()?.isDigit() == true || (x.startsWith("-") && x.getOrNull(1)?.isDigit() == true)) a = x.takeWhile { ch -> ch.isDigit() || ch == '-' }.toIntOrNull() ?: a } }
                b = p.n
            }
            is PPct -> b = p.tenths
            is PDec -> b = p.tenths
            is PCode -> {
                val other = p.node as? Tag ?: return V(null)
                val o = value(other, opts)
                if (o.num == -1 && tok.name != "pv") {
                    if (r.text == null || o.text == null) return V(if (op.startsWith("=")) null else "neq")
                    val eq = r.text == o.text
                    if (op == "=" || op == "==") return V(if (eq) "eq" else null)
                    if (op == "!=") return V(if (!eq) "neq" else null)
                    b = if (!o.text.isNullOrEmpty()) 1 else 0
                } else b = o.num
            }
            else -> b = -1
        }
        val ok = when (op) {
            "=", "==" -> a == b
            "!=" -> a != b
            ">=" -> a >= b
            "<=" -> a <= b
            ">" -> a > b
            "<" -> a < b
            else -> false
        }
        return V(if (ok) "t" else null)
    }

    // ---------- drawing ----------

    /** Adaptive: where something at [x] (width [w]) inside the current viewport goes once the viewport grew */
    private fun ix(x: Int, w: Int): Int { val a = adapt; val v = vp; if (a == null || v == null || !growX) return x; return (a.fx(v.x + x + w / 2f) - placed.left - w / 2f).roundToInt() }
    private fun iy(y: Int, h: Int): Int { val a = adapt; val v = vp; if (a == null || v == null || !growY) return y; return (a.fy(v.y + y + h / 2f) - placed.top - h / 2f).roundToInt() }

    private fun font(v: SkinVp): SkinFont = skin.fonts[v.fontId] ?: theme.uiFont

    private fun writeLine(c: Canvas, v: SkinVp) {
        if (segs.all { it.isEmpty() } && style?.kind != "invert") return
        val f = font(v)
        val h = f.height
        if (lineNo * h >= v.h) return
        val y = iy(lineNo * h, h).toFloat()
        val vw = placed.width()
        var color = v.fg
        when (style?.kind) {
            "invert" -> { if (segs.all { it.isEmpty() }) return; fill.color = v.fg; c.drawRect(0f, y, vw, y + h, fill); color = v.bg }
            "color" -> color = style!!.color
            "gradient" -> {
                fill.shader = LinearGradient(0f, 0f, vw, 0f, theme.selStart, theme.selEnd, Shader.TileMode.CLAMP)
                c.drawRect(0f, y, vw, y + h, fill); fill.shader = null
                color = theme.selText
            }
        }
        val left = segs[0].toString(); val center = segs[1].toString(); val right = segs[2].toString()
        if (left.isNotEmpty()) {
            val w = f.width(left)
            if (scroll && w > vw) {
                // Rockbox scrolls lines that don't fit; loop the text with a gap
                val gap = 40f
                val off = ((now / 1000f) * 30f) % (w + gap)
                f.draw(c, left, -off, y, color)
                f.draw(c, left, -off + w + gap, y, color)
                nextFrame = minOf(nextFrame, now + 33)
            } else f.draw(c, left, 0f, y, color)
        }
        if (center.isNotEmpty()) f.draw(c, center, ((vw - f.width(center)) / 2f).coerceAtLeast(0f), y, color)
        if (right.isNotEmpty()) f.draw(c, right, vw - f.width(right), y, color)
    }

    private fun drawImage(c: Canvas, v: SkinVp, img: SkinImage, sub: Int, x: Int = img.x, y: Int = img.y, w: Int = img.bitmap.width, h: Int = img.subHeight, sx: Int = 0, sy: Int = 0) {
        val top = sub * img.subHeight + sy
        src.set(sx, top, sx + w, top + h)
        dst.set(x.toFloat(), y.toFloat(), (x + w).toFloat(), (y + h).toFloat())
        if (img.mono) {
            if (!hasBack) { fill.color = v.bg; c.drawRect(dst, fill) }
            bmp.colorFilter = PorterDuffColorFilter(v.fg, PorterDuff.Mode.SRC_IN)
            c.drawBitmap(img.bitmap, src, dst, bmp)
            bmp.colorFilter = null
        } else c.drawBitmap(img.bitmap, src, dst, bmp)
    }

    private fun drawAlbumArt(c: Canvas, v: SkinVp) {
        val aa = skin.albumArt ?: return
        val b = st.art ?: return
        // album art is drawn from the full-size cover, not shrunk to the theme's pixels
        // Adaptive: the art box moves with its place on screen and may grow, always square
        val a = adapt
        val k = a?.artScale ?: 1f
        val bw = aa.w * k; val bh = aa.h * k
        val bx = if (a == null) (aa.vp.x - v.x + aa.x).toFloat() else a.fx(aa.vp.x + aa.x + aa.w / 2f) - bw / 2 - placed.left
        val by = if (a == null) (aa.vp.y - v.y + aa.y).toFloat() else a.fy(aa.vp.y + aa.y + aa.h / 2f) - bh / 2 - placed.top
        val sc = minOf(bw / b.width, bh / b.height)
        val w = b.width * sc; val h = b.height * sc
        val ox = bx + when (aa.ha) { 'l' -> 0f; 'r' -> bw - w; else -> (bw - w) / 2 }
        val oy = by + when (aa.va) { 't' -> 0f; 'b' -> bh - h; else -> (bh - h) / 2 }
        dst.set(ox, oy, ox + w, oy + h)
        c.drawBitmap(b, null, dst, art)
    }

    private fun drawBar(c: Canvas, v: SkinVp, b: Bar) {
        val f = font(v)
        val h = if (b.h < 0) f.height else b.h
        val y = iy(if (b.y < 0) lineNo * f.height + maxOf(0, (f.height - h) / 2) else b.y, h)
        val bx = ix(b.x, b.w)
        val frac = when (b.kind) {
            "pb" -> if (st.lengthMs > 0) st.elapsedMs / st.lengthMs.toFloat() else 0f
            "pv" -> st.volume / maxOf(1, st.volumeMax).toFloat()
            "bl" -> st.battery / 100f
            "pP", "pX" -> if (st.playlistSize > 0) st.playlistPos / st.playlistSize.toFloat() else 0f
            else -> 0f
        }.coerceIn(0f, 1f)
        b.backdrop?.let { drawImage(c, v, it, 0, bx, y, minOf(b.w, it.bitmap.width), minOf(h, it.subHeight)) }
        var width = b.w; var height = h
        val sl = b.slider
        if (sl != null) { if (b.horizontal) width -= sl.bitmap.width else height -= sl.subHeight }
        if (!b.nobar) {
            val img = b.image
            if (img != null) {
                if (b.horizontal) {
                    val size = (width * frac).toInt().coerceIn(0, minOf(width, img.bitmap.width))
                    if (size > 0) {
                        val sx = if (b.invert) img.bitmap.width - size else 0
                        drawImage(c, v, img, 0, if (b.invert) bx + width - size else bx, y, size, minOf(height, img.subHeight), sx)
                    }
                } else {
                    val size = (height * frac).toInt().coerceIn(0, minOf(height, img.subHeight))
                    if (size > 0) drawImage(c, v, img, 0, bx, y + height - size, minOf(width, img.bitmap.width), size, 0, img.subHeight - size)
                }
            } else {
                fill.color = v.fg
                if (!b.noborder) {
                    fill.style = Paint.Style.STROKE; fill.strokeWidth = 1f
                    c.drawRect(bx + 0.5f, y + 0.5f, bx + width - 0.5f, y + height - 0.5f, fill)
                    fill.style = Paint.Style.FILL
                }
                if (!b.nofill) {
                    val inset = if (b.noborder) 0 else 1
                    if (b.horizontal) {
                        val iw = ((width - 2 * inset) * frac)
                        val x0 = if (b.invert) bx + width - inset - iw else (bx + inset).toFloat()
                        c.drawRect(x0, (y + inset).toFloat(), x0 + iw, (y + height - inset).toFloat(), fill)
                    } else {
                        val ih = ((height - 2 * inset) * frac)
                        c.drawRect((bx + inset).toFloat(), y + height - inset - ih, (bx + width - inset).toFloat(), (y + height - inset).toFloat(), fill)
                    }
                }
            }
        }
        if (sl != null) {
            if (b.horizontal) drawImage(c, v, sl, 0, bx + (width * frac).toInt(), y)
            else drawImage(c, v, sl, 0, bx, y + (height * (1 - frac)).toInt())
        }
    }

    companion object {
        /** Rockbox's TOKEN_VALUE_ONLY: ask a tag for its plain number */
        const val VALUE_ONLY = 0x7FFF
    }
}
