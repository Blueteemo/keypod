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
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import com.ctify.player.lyrics.Lrc
import com.ctify.player.lyrics.Lyrics
import com.ctify.player.lyrics.LyricsRepository
import com.ctify.player.player.NowState
import com.ctify.player.player.PlayerHub
import android.graphics.Color
import com.keypod.rockbox.Look
import com.keypod.rockbox.SkinFont
import com.keypod.rockbox.SkinRenderer
import com.keypod.rockbox.SkinState
import com.keypod.rockbox.Theme
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.abs


private fun grad(y0: Float, y1: Float, c0: Long, c1: Long) =
    LinearGradient(0f, y0, 0f, y1, c0.toInt(), c1.toInt(), Shader.TileMode.CLAMP)

/** The whole UI: one view drawn in iPod pixels (short side = 240) scaled to the real screen. */
@SuppressLint("ViewConstructor")
class PodView(val app: MainActivity) : View(app) {
    val stack = ArrayList<Screen>()
    val top: Screen get() = stack.last()
    var battery = 100
    var charging = false
    val scope = MainScope()

    private var s = 1f
    private var lw = 320f
    private var lh = 240f
    private val ticker = Ticker(20f)
    private val circle = CircleWheel(1f, 1f)
    /** title bar height and the free stretch of it beside the camera cutout, in iPod px */
    private var tb = 22f
    private var barL = 0f
    private var barR = 320f
    private val slop = ViewConfiguration.get(app).scaledTouchSlop
    private var downX = 0f
    private var downY = 0f
    private var lastY = 0f
    private var moved = false
    private var flashMsg: String? = null
    private var flashUntil = 0L
    private var volumeUntil = 0L

    /** "↓ 3" or "↓ 40%" while something downloads, shown in the title bar like the iPod's sync arrow */
    var downloading: String? = null
        set(v) { if (field != v) { field = v; invalidate() } }

    /** The phone's volume buttons: Android changes the volume, KeyPod shows its own bar for it. */
    fun volumeKey() { volumeUntil = uptime() + 1500; invalidate(); postInvalidateDelayed(1600) }
    private var searchJob: Job? = null
    private var lyricsFor: String? = null
    private var lyrics: Lyrics? = null
    private val audio = app.getSystemService(android.content.Context.AUDIO_SERVICE) as AudioManager

    private val text = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { typeface = Typeface.create("sans-serif", Typeface.BOLD); textSize = 12.5f }
    private val small = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { typeface = Typeface.create("sans-serif", Typeface.BOLD); textSize = 10f }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 1f }
    private val bmp = Paint(Paint.FILTER_BITMAP_FLAG)
    private val path = Path()
    private val src = Rect()
    private val dst = RectF()
    val k = Skin().apply { defaultArt = android.graphics.BitmapFactory.decodeResource(app.resources, R.drawable.default_artwork) }

    init { isFocusable = true; isFocusableInTouchMode = true }

    /** the Rockbox theme in use (Settings → Styles); null draws the iPod Classic look */
    var theme: Theme? = null
        set(v) {
            field = v
            sbsR = v?.sbs?.let { SkinRenderer(v, it) }
            wpsR = v?.wps?.let { SkinRenderer(v, it) }
            splitAt.clear(); frames.clear()
            invalidate()
        }
    /** Fit: KeyPod Layout — KeyPod's own layout dressed in the theme's parts */
    var look: Look? = null
        set(v) { field = v; invalidate() }
    private var sbsR: SkinRenderer? = null
    private var wpsR: SkinRenderer? = null
    private val skinState = SkinState()
    /** where the theme is drawn on screen: offset and scale from theme pixels */
    private var tx = 0f
    private var ty = 0f
    private var ts = 1f
    private var uiRect = Rect()
    private var nextQueueFor = -2
    private var uiFont: SkinFont? = null

    /** how the menus and Now Playing meet the screen; each can have its own (Settings → Styles) */
    var menuFit = Styles.Fit(Styles.ORIGINAL)
        set(v) { field = v; invalidate() }
    var playerFit = Styles.Fit(Styles.ORIGINAL)
        set(v) { field = v; invalidate() }
    /** the fit of the screen being shown (the one being opened while screens slide) */
    private fun fitNow() = if (top is NowPlaying) playerFit else menuFit
    /** Fit: Adaptive — the theme's parts placed for this screen's shape (com.keypod.rockbox.Adapt) */
    private var adaptive = false
    /** Adaptive's background picture: mirrored past its edges, or stretched */
    private var mirrorBack = true
    private var adapt: com.keypod.rockbox.Adapt? = null
    /** the themed canvas in theme pixels: the theme's own size, taller for Fill Screen, any shape for Adaptive */
    private var cw = 320f
    private var ch = 240f
    /** what a frame is drawn in before Fill Screen grows it: the canvas for Adaptive, else the theme's size */
    private var fw = 320
    private var fh = 240

    /** Fit: Fill Screen — the theme's own frames, made taller at a quiet row in each chosen third */
    private var fillScreen = false
    /** how the extra room is made in the theme's top, middle and bottom thirds (Styles.STRETCH, REPEAT, COLOUR, OFF) */
    private var fillModes = listOf(Styles.STRETCH, Styles.STRETCH, Styles.STRETCH)
    /** theme pixels added to the theme's height to fill a taller screen */
    private var gap = 0
    /** of [gap], what goes above the theme's top row so its status bar reaches up around the camera */
    private var topPad = 0
    /** the rows of the last frame that were made taller, empty = none */
    private var lastSplit = IntArray(0)
    /** rows to grow, how each grows, and the frame's background colour for COLOUR */
    private class Splits(val rows: IntArray, val how: List<String>, val color: Int)
    private val splitAt = HashMap<Any, Splits>()
    private val frames = HashMap<Any, Bitmap>()
    private val srcR = Rect()
    private val dstR = android.graphics.RectF()

    /** where theme row [y] lands after the stretch */
    private fun stretched(y: Int): Int {
        var d = topPad
        lastSplit.forEachIndexed { i, r -> if (y > r) d += share(i) }
        return y + d
    }
    private fun share(i: Int) = (gap - topPad) / lastSplit.size + if (i < (gap - topPad) % lastSplit.size) 1 else 0

    /**
     * Draws a theme frame through an offscreen copy at screen resolution, then puts it on screen
     * with a few quiet rows grown to add [gap]; [draw] returns the rows that may grow.
     */
    private fun split(c: Canvas, t: Theme, key: Any, skin: com.keypod.rockbox.Skin?, draw: (Canvas) -> IntRange) {
        lastSplit = IntArray(0)
        if (gap <= 0) { draw(c); return }
        val bw = kotlin.math.ceil(t.lcdW * ts).toInt(); val bh = kotlin.math.ceil(t.lcdH * ts).toInt()
        // one bitmap per kind of frame: the menu and Now Playing frames can be on screen together
        val b = frames[key]?.takeIf { it.width == bw && it.height == bh }
            ?: Bitmap.createBitmap(bw, bh, Bitmap.Config.ARGB_8888).also { frames[key] = it }
        b.eraseColor(t.bg)
        val fc = Canvas(b)
        fc.scale(ts, ts)
        val range = draw(fc)
        val sp = splitAt.getOrPut(Triple(key, range, fillModes)) { pickRows(b, t, skin, range) }
        lastSplit = sp.rows
        val w = t.lcdW.toFloat()
        var srcY = 0; var dstY = 0f
        // the top row grows up under the camera, so the bar's colours fill the cutout area
        if (topPad > 0) { srcR.set(0, 0, bw, 1); dstR.set(0f, 0f, w, topPad.toFloat()); c.drawBitmap(b, srcR, dstR, sysPaint); dstY = topPad.toFloat() }
        sp.rows.forEachIndexed { i, r ->
            val py = (r * ts).toInt().coerceIn(0, bh - 1)
            srcR.set(0, srcY, bw, py); dstR.set(0f, dstY, w, dstY + (py - srcY) / ts); c.drawBitmap(b, srcR, dstR, sysPaint)
            dstY = dstR.bottom
            val room = share(i).toFloat()
            when (sp.how[i]) {
                Styles.REPEAT -> {
                    // an 8-pixel strip tiles cleanly over the dither patterns pixel themes use; the frame
                    // carries on from the strip's own start below it, so the joins don't show
                    val band = minOf(bh - py, maxOf(1, (8 * ts).toInt()))
                    val bandH = band / ts
                    c.save(); c.clipRect(0f, dstY, w, dstY + room)
                    var y = dstY
                    while (y < dstY + room) { srcR.set(0, py, bw, py + band); dstR.set(0f, y, w, y + bandH); c.drawBitmap(b, srcR, dstR, sysPaint); y += bandH }
                    c.restore()
                }
                Styles.COLOUR -> { fill.shader = null; fill.color = sp.color; c.drawRect(0f, dstY, w, dstY + room, fill) }
                else -> { srcR.set(0, py, bw, py + 1); dstR.set(0f, dstY, w, dstY + room); c.drawBitmap(b, srcR, dstR, sysPaint) }
            }
            dstY += room; srcY = py
        }
        srcR.set(0, srcY, bw, bh); dstR.set(0f, dstY, w, dstY + (bh - srcY) / ts); c.drawBitmap(b, srcR, dstR, sysPaint)
    }

    /**
     * One row in each third of the theme that [fillModes] doesn't switch off: the row in [range]
     * that changes least from its neighbours, is most plain background and crosses no skin part.
     */
    private fun pickRows(b: Bitmap, t: Theme, skin: com.keypod.rockbox.Skin?, range: IntRange): Splits {
        val lo = range.first.coerceIn(1, t.lcdH - 2); val hi = range.last.coerceIn(lo, t.lcdH - 2)
        val row = IntArray(b.width); val up = IntArray(b.width); val dn = IntArray(b.width)
        fun diff(a: IntArray, c: IntArray): Long {
            var d = 0L
            for (i in a.indices step 2) { val x = a[i]; val y = c[i]; d += abs(Color.red(x) - Color.red(y)) + abs(Color.green(x) - Color.green(y)) + abs(Color.blue(x) - Color.blue(y)) }
            return d
        }
        val busyRow = b.width * 40L // what crossing a viewport costs
        // the frame's main colour: rows of plain background grow invisibly, rows through pictures smear them
        val counts = HashMap<Int, Int>()
        for (y in 0 until b.height step maxOf(1, b.height / 60)) for (x in 0 until b.width step maxOf(1, b.width / 60)) { val p = b.getPixel(x, y); counts[p] = (counts[p] ?: 0) + 1 }
        val main = counts.maxByOrNull { it.value }?.key ?: t.bg
        val scores = LongArray(hi - lo + 1)
        // rows through the album art never grow: a cut or smeared cover always looks broken
        val art = skin?.albumArt?.let { a -> (a.vp.y + a.y)..(a.vp.y + a.y + a.h) }
        fun ok(r: Int, how: String) = art == null || (r !in art && (how != Styles.REPEAT || (r + 7) !in art && !(r < art.first && r + 7 > art.last)))
        for (r in lo..hi) {
            val py = (r * ts).toInt()
            b.getPixels(row, 0, b.width, 0, py, b.width, 1)
            b.getPixels(up, 0, b.width, 0, maxOf(0, py - ts.toInt()), b.width, 1)
            b.getPixels(dn, 0, b.width, 0, minOf(b.height - 1, py + ts.toInt()), b.width, 1)
            var score = diff(row, up) + diff(row, dn)
            var other = 0
            for (i in row.indices step 2) if (row[i] != main) other++
            score += other * 120L
            skin?.viewports?.forEach { v -> if (v.kind != com.keypod.rockbox.VpKind.UI && v.h < t.lcdH / 2 && r > v.y && r < v.y + v.h) score += busyRow }
            scores[r - lo] = score * 64
        }
        // repeating copies a whole 8-row strip, so the whole strip has to be quiet, not just its first row
        fun cost(r: Int, how: String, mid: Int): Long {
            var s = scores[r - lo]
            if (how == Styles.REPEAT) for (k in 1 until 8) s += scores.getOrElse(r - lo + k) { busyRow * 64 }
            return s + abs(r - mid) // ties go to the middle of the third
        }
        val rows = ArrayList<Int>(); val how = ArrayList<String>()
        for (sec in 0..2) {
            val h = fillModes[sec]
            if (h == Styles.OFF) continue
            val a = maxOf(lo, sec * t.lcdH / 3); val z = minOf(hi, (sec + 1) * t.lcdH / 3 - 1)
            if (a > z) continue
            (a..z).filter { ok(it, h) }.minByOrNull { cost(it, h, (a + z) / 2) }?.let { rows += it; how += h }
        }
        // nothing chosen falls where it can go (a menu area inside one third, all thirds off)
        if (rows.isEmpty()) {
            val h = fillModes.firstOrNull { it != Styles.OFF } ?: Styles.STRETCH
            rows += (lo..hi).filter { ok(it, h) }.minByOrNull { cost(it, h, (lo + hi) / 2) } ?: hi; how += h
        }
        return Splits(rows.toIntArray(), how, main)
    }


    private val now: NowState? get() = PlayerHub.playback.value

    /** A menu change in progress: the old screen slides out while the new one slides in. */
    private class Slide(val from: Screen, val push: Boolean, val start: Long, val fade: Boolean = false, val flip: Boolean = false)

    /** the cover that flips over to show a hold-select menu on its back, while that menu is being opened */
    private var flipCard: Bitmap? = null
    private var flipAsked = 0L
    private var flipNone = false
    private val cam = android.graphics.Camera()
    private val camM = android.graphics.Matrix()
    /** where the cover sits on screen (selected row's thumbnail, or Now Playing's art): the flip starts there */
    private val flipFrom = RectF()
    private val artAt = RectF()
    /** how far Now Playing's cover is turned (it faces the text on wide screens), so the flip starts and lands at that angle */
    private var artTurn = 0f
    private var slide: Slide? = null
    /** set while drawing whenever something is mid-animation, so the next frame is scheduled */
    private var busy = false
    private var paneKind: Preview? = null
    private var panePrev: Preview? = null
    private var paneAt = 0L
    private var flashAt = 0L

    private fun progress(start: Long, ms: Long): Float {
        val p = ((uptime() - start) / ms.toFloat()).coerceIn(0f, 1f)
        if (p < 1f) busy = true
        return ease(p)
    }

    fun push(scr: Screen) {
        scr.openedAt = uptime()
        // a menu opened by holding select comes in on the back of the flipping cover
        val flip = uptime() - flipAsked < 200
        if (flip) { scr.card = flipCard; scr.flips = true; scr.cardFrom = RectF(flipFrom); flipAsked = 0 }
        if (stack.isNotEmpty()) slide = Slide(top, true, uptime(), fade = scr.welcome || top.welcome, flip = flip)
        stack += scr
        if (scr is ListScreen && scr !is SearchScreen) load(scr)
        invalidate()
    }

    /** (Re)loads a menu; old rows stay on screen until the new ones arrive. */
    fun load(scr: ListScreen) {
        scr.error = null
        if (scr.items.isEmpty()) scr.loading = true
        scope.launch {
            try {
                val rows = withContext(Dispatchers.IO) { scr.build() }
                scr.items = rows
                scr.sel = scr.sel.coerceIn(0, maxOf(0, rows.size - 1))
                rows.getOrNull(scr.autoCycle)?.choices?.let { c -> scr.sel = scr.autoCycle; scr.cycling = scr.autoCycle; scr.cycleAt = rows[scr.autoCycle].choice.coerceIn(0, maxOf(0, c.size - 1)) }
                scr.autoCycle = -1
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                scr.error = e.message?.take(80) ?: uiText("Couldn't load")
            }
            scr.loading = false
            invalidate()
        }
    }

    fun refreshAll() = stack.forEach { if (it is ListScreen && it !is SearchScreen) load(it) }

    /** Straight back to the main menu (the end of Setup). */
    fun home() {
        // the Welcome steps fade into the main menu
        if (stack.size > 1) slide = Slide(top, false, uptime(), fade = true)
        while (stack.size > 1) stack.removeAt(stack.size - 1)
        (stack.first() as? ListScreen)?.let { load(it) }
        invalidate()
    }

    /** the menus the playing queue was started from; Back on Now Playing walks through them again */
    var origin: List<Screen>? = null

    private fun backFromNow() {
        val o = origin
        // opened from somewhere else (main menu, Options): go back to where the music was picked
        if (!o.isNullOrEmpty() && stack.size >= 2 && stack[stack.size - 2] !== o.last()) {
            val gone = stack.removeAt(stack.size - 1)
            stack.clear(); stack.addAll(o)
            slide = Slide(gone, false, uptime())
            (top as? ListScreen)?.let { if (it !is SearchScreen) load(it) }
            invalidate()
        } else back()
    }

    fun back() {
        if (stack.size > 1) {
            val gone = stack.removeAt(stack.size - 1)
            slide = Slide(gone, false, uptime(), fade = gone.welcome || top.welcome, flip = gone.flips)
            (top as? ListScreen)?.let { if (it !is SearchScreen) load(it) }
            invalidate()
        } else app.moveTaskToBack(true)
    }

    fun flash(msg: String) { flashMsg = msg; flashAt = uptime(); flashUntil = flashAt + 1600; invalidate(); postInvalidateDelayed(1700) }

    // small popups: a pill that rises in near the bottom and fades away, and the heart after a like
    private var toastMsg: String? = null
    private var toastAt = 0L
    private var heartAt = 0L
    private var heartOn = true
    /** a short note that comes and goes by itself (e.g. no lyrics), without covering the screen */
    fun toast(msg: String) { if (theme != null) return flash(msg); toastMsg = msg; toastAt = uptime(); invalidate() }
    /** the heart that pops after liking, or shrinks away after unliking */
    fun heart(on: Boolean) {
        if (theme != null) return flash(if (on) uiText("\u2665 Liked") else uiText("Unliked"))
        heartOn = on; heartAt = uptime(); flashMsg = null; invalidate()
    }
    private val heartPath = Path()

    /** draws the popups; true while one is still moving */
    private fun drawPopups(c: Canvas): Boolean {
        val now = uptime()
        var moving = false
        toastMsg?.let { msg ->
            val age = now - toastAt
            if (age > 1900) { toastMsg = null; return@let }
            moving = true
            val e = ease(age / 240f); val o = 1f - ((age - 1550) / 350f).coerceIn(0f, 1f)
            val tw = minOf(lw - 30f, small.measureText(msg) + 22f)
            val l = (lw - tw) / 2; val y = lh - 36f + 10f * (1f - e)
            dst.set(l, y, l + tw, y + 20f)
            fill.color = 0xFF2B2F33.toInt(); fill.alpha = (225 * e * o).toInt(); c.drawRoundRect(dst, 10f, 10f, fill); fill.alpha = 255
            small.color = Color.WHITE; small.alpha = (255 * e * o).toInt()
            c.drawText(msg, (lw - small.measureText(msg)) / 2, y + 13.5f, small); small.alpha = 255
        }
        if (heartAt > 0) {
            val age = now - heartAt
            if (age > 950) heartAt = 0 else {
                moving = true
                val cx = lw / 2; val cy = tb + (lh - tb) * 0.45f
                val fade = 1f - ((age - 650) / 300f).coerceIn(0f, 1f)
                val sc = if (heartOn) {
                    // pops a little past its size and settles (ease-out-back)
                    val p = (age / 340f).coerceIn(0f, 1f) - 1f; 0.4f + 0.6f * (1f + 2.7f * p * p * p + 1.7f * p * p)
                } else 1f - 0.3f * ease(age / 700f)
                val r = 20f * sc
                heartPath.reset()
                heartPath.moveTo(cx, cy + r * 0.9f)
                heartPath.cubicTo(cx - r * 1.5f, cy - r * 0.1f, cx - r * 0.9f, cy - r * 1.25f, cx, cy - r * 0.45f)
                heartPath.cubicTo(cx + r * 0.9f, cy - r * 1.25f, cx + r * 1.5f, cy - r * 0.1f, cx, cy + r * 0.9f)
                heartPath.close()
                if (heartOn) {
                    fill.shader = LinearGradient(0f, cy - r, 0f, cy + r, 0xFFFF6F8E.toInt(), 0xFFE0244B.toInt(), Shader.TileMode.CLAMP)
                    fill.alpha = (255 * fade).toInt(); c.drawPath(heartPath, fill); fill.shader = null
                    // a ring of dots bursting out once
                    val b = ease(age / 480f); fill.color = 0xFFFF6F8E.toInt(); fill.alpha = (255 * (1f - b) * fade).toInt()
                    for (i in 0 until 8) {
                        val ang = Math.PI * 2 * i / 8 - Math.PI / 2
                        c.drawCircle(cx + (24f + 18f * b) * kotlin.math.cos(ang).toFloat(), cy + (24f + 18f * b) * kotlin.math.sin(ang).toFloat(), 2.2f * (1f - b * 0.6f), fill)
                    }
                    fill.alpha = 255
                } else {
                    line.color = 0xFF9AA0A8.toInt(); line.strokeWidth = 2f; line.style = Paint.Style.STROKE; line.alpha = (255 * fade * (1f - 0.4f * ease(age / 700f))).toInt()
                    c.drawPath(heartPath, line); line.strokeWidth = 1f; line.alpha = 255
                }
                val label = if (heartOn) uiText("Liked") else uiText("Unliked")
                small.color = if (heartOn) 0xFFE0244B.toInt() else 0xFF8A9098.toInt(); small.alpha = (255 * fade).toInt()
                c.drawText(label, cx - small.measureText(label) / 2, cy + 36f, small); small.alpha = 255
            }
        }
        return moving
    }

    private fun uptime() = android.os.SystemClock.uptimeMillis()

    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) = relayout()

    /** The hint strip takes the bottom of the screen; everything else draws above it. */
    fun relayout() {
        if (width == 0) return
        s = podScale(width, height); lw = width / s
        lh = height / s
        fitCutout()
        invalidate()
    }

    /**
     * Makes the title bar as tall as the camera cutout (at least 22 px) and keeps the title and
     * icons out of its way, e.g. a hole in the top-left corner pushes the title to the right.
     */
    private fun fitCutout() {
        tb = 22f; barL = 0f; barR = lw
        val rects = if (android.os.Build.VERSION.SDK_INT >= 28) rootWindowInsets?.displayCutout?.boundingRects.orEmpty() else emptyList()
        for (r in rects) {
            if (r.top > 4) continue // only cutouts on the top edge matter
            tb = maxOf(tb, 28f, r.bottom / s + 4f) // a roomier bar when there's a camera in it
            val l = r.left / s; val rt = r.right / s
            if (l < lw / 2) barL = maxOf(barL, rt + 4f) else barR = minOf(barR, l - 4f)
        }
    }

    override fun onApplyWindowInsets(insets: android.view.WindowInsets): android.view.WindowInsets {
        post { relayout() }
        return super.onApplyWindowInsets(insets)
    }

    // ---------- input ----------

    fun act(a: Act) {
        // hotkeys that work on every screen (not while learning or testing keys)
        if (top !is LearnKeys && top !is KeyTest) when (a) {
            Act.LIKE -> { app.menus.likeNow(); invalidate(); return }
            Act.DOWNLOAD -> { app.menus.downloadNow(); invalidate(); return }
            Act.OPTIONS -> { app.menus.options(); invalidate(); return }
            else -> {}
        }
        when (val t = top) {
            is SearchScreen if t.keyboard -> keyboard(t, a)
            is ListScreen if t.cycling >= 0 -> cycle(t, a)
            is ListScreen if t.inStrip && t.strip != null -> stripAct(t, t.strip!!, a)
            is ListScreen if t.tabs.isNotEmpty() && (a == Act.LEFT || a == Act.RIGHT) -> switchTab(t, if (a == Act.RIGHT) 1 else -1)
            is ListScreen -> when (a) {
                Act.UP -> move(t, -1)
                Act.DOWN -> move(t, 1)
                Act.SELECT, Act.RIGHT -> select(t)
                Act.BACK, Act.LEFT -> back()
                Act.PLAY -> PlayerHub.togglePlay()
                Act.NEXT -> PlayerHub.next()
                Act.PREV -> PlayerHub.previous()
                else -> {}
            }
            is PlayerOptions -> when (a) {
                Act.UP -> { t.sel = (t.sel - 1).coerceAtLeast(0); app.tick() }
                Act.DOWN -> { t.sel = (t.sel + 1).coerceAtMost(t.rows().size - 1); app.tick() }
                Act.SELECT, Act.RIGHT -> t.rows().getOrNull(t.sel)?.onSelect?.invoke()
                Act.BACK, Act.LEFT -> back()
                Act.PLAY -> PlayerHub.togglePlay()
                Act.NEXT -> PlayerHub.next()
                Act.PREV -> PlayerHub.previous()
                else -> {}
            }
            is NowPlaying -> when (a) {
                Act.UP, Act.DOWN -> wheelNow(t, if (a == Act.DOWN) 1 else -1)
                Act.SELECT -> {
                    val next = NowMode.entries[(t.mode.ordinal + 1) % NowMode.entries.size]
                    val tr = now?.track
                    // no lyrics: a small note comes and goes, the cover stays
                    if (next == NowMode.LYRICS && t !is PlayerOptions && (tr == null || lyricsFor == tr.id && lyrics?.found == false))
                        toast(if (tr == null) uiText("No lyrics for radio") else uiText("No lyrics found"))
                    else { t.mode = next; t.lyricTop = 0; app.tick() }
                }
                Act.BACK -> if (t.mode != NowMode.SCRUB) t.mode = NowMode.SCRUB else if (t is PlayerOptions) back() else backFromNow()
                Act.PLAY -> PlayerHub.togglePlay()
                Act.NEXT, Act.RIGHT -> PlayerHub.next()
                Act.PREV, Act.LEFT -> PlayerHub.previous()
                else -> {}
            }
            is KeyTest -> if (a == Act.BACK) back()
            is LearnKeys -> {}
            is Custom -> t.act(a, this)
        }
        invalidate()
    }

    /** The on-screen letter wheel: turn to pick, select to type, ✓ to see results, menu to close it. */
    private fun keyboard(t: SearchScreen, a: Act) {
        val keys = SearchScreen.KEYS
        when (a) {
            Act.UP, Act.LEFT, Act.PREV -> { t.key = (t.key - 1 + keys.size) % keys.size; app.tick() }
            Act.DOWN, Act.RIGHT, Act.NEXT -> { t.key = (t.key + 1) % keys.size; app.tick() }
            Act.SELECT -> when (val key = keys[t.key]) {
                "\u2713" -> { t.keyboard = false; if (t.query.toString() != t.ran) runSearch(t, 0) }
                "\u232B" -> erase()
                "\u2423" -> letter(' ')
                else -> letter(key[0].lowercaseChar())
            }
            Act.BACK -> if (t.query.isEmpty()) back() else t.keyboard = false
            Act.PLAY -> PlayerHub.togglePlay()
            else -> {}
        }
    }

    private fun select(t: ListScreen) {
        if (t is SearchScreen && t.query.toString() != t.ran) return runSearch(t, 0)
        if (t.error != null) return load(t)
        val it = t.items.getOrNull(t.sel) ?: return
        if (!it.enabled) { it.why?.let(::toast); return }
        it.choices?.let { c -> if (c.isNotEmpty()) { t.cycling = t.sel; t.cycleAt = it.choice.coerceIn(0, c.size - 1); app.tick(); return } }
        it.onSelect()
    }

    fun longSelect() {
        flipAsked = uptime()
        if (top is NowPlaying) flipFrom.set(artAt)
        flipCard = when (val t = top) {
            is ListScreen -> t.items.getOrNull(t.sel)?.let { if (it.cover != null || it.audio != null) Art.get(app, it.cover, it.audio, 300) { invalidate() } ?: Art.get(app, it.cover, it.audio, 96) { invalidate() } else null }
            is NowPlaying -> art()
            else -> null
        }
        when (val t = top) {
            is ListScreen -> t.items.getOrNull(t.sel)?.onLong?.invoke()
            is NowPlaying -> app.menus.nowActions()
            else -> {}
        }
    }

    /** Letters: type into search, else jump to the first row with that letter. */
    fun letter(c: Char): Boolean {
        if (top is NowPlaying && top !is PlayerOptions) return false
        val t = top as? ListScreen ?: return false
        if (t is SearchScreen) { t.query.append(c); runSearch(t, 450); invalidate(); return true }
        val i = t.items.indexOfFirst { sortKey(it.label).startsWith(c.lowercaseChar()) }
        if (i >= 0) { t.sel = i; app.tick(); invalidate() }
        return true
    }

    /** Backspace edits the search text; false lets it act as back. */
    fun erase(): Boolean {
        val t = top as? SearchScreen ?: return false
        if (t.query.isEmpty()) return false
        t.query.setLength(t.query.length - 1)
        runSearch(t, 450)
        invalidate()
        return true
    }

    /** choosing a row's value in place: the wheel cycles, select keeps it, back leaves it as it was */
    private fun cycle(t: ListScreen, a: Act) {
        val it = t.items.getOrNull(t.cycling)
        val c = it?.choices
        if (it == null || c.isNullOrEmpty()) { t.cycling = -1; return }
        when (a) {
            Act.UP, Act.LEFT -> { t.cycleAt = (t.cycleAt - 1 + c.size) % c.size; app.tick() }
            Act.DOWN, Act.RIGHT -> { t.cycleAt = (t.cycleAt + 1) % c.size; app.tick() }
            Act.SELECT -> { val i = t.cycleAt; t.cycling = -1; it.onChoose?.invoke(i) }
            Act.BACK -> { t.cycling = -1; it.onCancel?.invoke() }
            Act.PLAY -> PlayerHub.togglePlay()
            else -> {}
        }
    }

    /** types [q] into the search box and runs it (recent searches, See All) */
    fun searchFor(t: SearchScreen, q: String) { t.query.setLength(0); t.query.append(q); t.keyboard = false; runSearch(t, 0); invalidate() }

    private fun runSearch(t: SearchScreen, wait: Long) {
        searchJob?.cancel()
        val q = t.query.toString().trim()
        if (q.isEmpty()) { t.items = t.idle(); t.sel = t.items.indexOfFirst { !it.header }.coerceAtLeast(0); t.ran = ""; t.loading = false; t.error = null; return }
        searchJob = scope.launch {
            delay(wait)
            t.loading = true; t.error = null; invalidate()
            try {
                val rows = withContext(Dispatchers.IO) { t.run(q) }
                t.items = if (app.controls.profile == Profile.KEYPAD) listOf(Item(uiText("Edit Search\u2026"), arrow = false, preview = Preview.SEARCH) { t.keyboard = true }) + rows else rows
                t.ran = t.query.toString(); t.top = 0
                t.sel = t.items.indexOfFirst { !it.header }.coerceAtLeast(0)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                t.error = e.message?.take(80) ?: "Search failed"
            }
            t.loading = false
            invalidate()
        }
    }

    fun log(msg: String) {
        val t = top as? KeyTest ?: return
        t.log.add(0, msg)
        if (t.log.size > 30) t.log.removeAt(t.log.size - 1)
        invalidate()
    }

    /** Learn Keys: [code] is the key for the current step, null skips it. */
    fun learn(code: Int?) {
        val t = top as? LearnKeys ?: return
        if (code != null) t.learned[code] = t.steps[t.step].first
        t.step++
        app.tick()
        if (t.step >= t.steps.size) {
            // rebinding one action keeps the other learned keys; a new key replaces whatever it did before
            app.controls.learned = if (t.merge) app.controls.learned.filterKeys { it !in t.learned } + t.learned else t.learned.toMap()
            back()
            flash(uiText("Keys saved"))
        }
        invalidate()
    }

    private fun stripAct(t: ListScreen, st: CoverFlow, a: Act) {
        when {
            // past the last cover, or menu, drops back into the list
            (a == Act.DOWN || a == Act.RIGHT) && st.atEnd && !st.turned -> { t.inStrip = false; app.tick() }
            a == Act.BACK && !st.turned -> { t.inStrip = false; app.tick() }
            else -> st.act(a, this)
        }
    }

    private fun move(t: ListScreen, d: Int) {
        t.turnedAt = uptime()
        // up past the first row goes into the Cover Flow strip above
        if (d < 0 && t.strip != null && (0 until t.sel).all { t.items[it].header }) { t.inStrip = true; app.tick(); return }
        // section titles are passed over
        var n = (t.sel + d).coerceIn(0, maxOf(0, t.items.size - 1))
        while (t.items.getOrNull(n)?.header == true && n + d in t.items.indices) n += d
        if (t.items.getOrNull(n)?.header == true) n = t.sel
        if (n != t.sel) { t.sel = n; app.tick() }
        // lists that keep going fetch their next page a few rows before the end
        if (d > 0 && t.sel >= t.items.size - 4) t.onEnd?.invoke()
    }

    private fun wheelNow(t: NowPlaying, d: Int) {
        app.tick()
        when (t.mode) {
            NowMode.SCRUB -> {
                val st = now ?: return
                if (st.station != null) return
                PlayerHub.seek((st.progressMs + d * 5000).coerceIn(0, maxOf(0, st.durationMs.toInt())))
            }
            NowMode.LYRICS -> t.lyricTop = maxOf(0, t.lyricTop + d)
        }
    }

    private fun wheel(n: Int) {
        val m = if (app.controls.invert) -n else n
        repeat(abs(m)) { act(if (m > 0) Act.DOWN else Act.UP) }
    }

    private var scrollAcc = 0f
    private val scrollSpeed = Speed()

    override fun onGenericMotionEvent(e: MotionEvent): Boolean {
        if (e.action == MotionEvent.ACTION_SCROLL) {
            val v = e.getAxisValue(MotionEvent.AXIS_VSCROLL)
            if (top is KeyTest) { log("scroll v=%.2f src=0x%x dev=%s".format(v, e.source, e.device?.name)); return true }
            // scroll notches count toward clicks at the chosen sensitivity, faster spins move further;
            // a burst after lost events is capped and a stale remainder dropped, so nothing jumps
            val clicks = (-v / app.controls.speed).coerceIn(-2f, 2f)
            val g = scrollSpeed.feed(clicks, e.eventTime)
            if (g == 0f) scrollAcc = 0f
            scrollAcc += clicks * maxOf(1f, g)
            val n = scrollAcc.toInt()
            if (n != 0) { scrollAcc -= n; wheel(n) }
            return true
        }
        return super.onGenericMotionEvent(e)
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = e.x; downY = e.y; lastY = e.y; moved = false
                ticker.reset(); ticker.step = rowH((top as? ListScreen)) * s * app.controls.speed
                // 12 clicks per turn; half-row segments so finger and Scroll Assist jitter can't turn the wheel
                circle.step = (2 * Math.PI / 12).toFloat() * app.controls.speed
                circle.minSeg = rowH(null) * s / 2
                circle.reset(e.x, e.y)
                if (top is KeyTest) log("touch down %.0f,%.0f dev=%s".format(e.x, e.y, e.device?.name))
            }
            MotionEvent.ACTION_MOVE -> {
                if (kotlin.math.hypot(e.x - downX, e.y - downY) > slop) moved = true
                if (moved) {
                    if (top is KeyTest) log("drag %.0f,%.0f".format(e.x, e.y))
                    else if (app.controls.circular) wheel(circle.feed(e.x, e.y, e.eventTime))
                    else wheel(ticker.feed(lastY - e.y, e.eventTime))
                    lastY = e.y
                }
            }
            MotionEvent.ACTION_UP -> if (!moved) tap(e.x / s, e.y / s)
        }
        return true
    }

    private fun tap(x: Float, y: Float) {
        if (theme != null && (look == null || fitNow().mode != Styles.LAYOUT)) return tapThemed(x * s, y * s)
        if (y < tb) return act(Act.BACK)
        when (val t = top) {
            is ListScreen -> {
                if (stack.size == 1 && isSplit(lw, lh) && x > listW()) return
                val i = t.top + ((y - listTop(t)) / rowH(t)).toInt()
                if (y >= listTop(t) && i < t.items.size) { t.sel = i; act(Act.SELECT) }
            }
            is NowPlaying -> act(Act.PLAY)
            is KeyTest -> log("tap %.0f,%.0f".format(x, y))
            is LearnKeys -> {}
            is Custom -> act(Act.SELECT)
        }
    }

    // ---------- drawing ----------

    private fun listTop(t: ListScreen) = tb + (if (t.strip != null) stripH() else 0f) + (if (t is SearchScreen) rowH(null) else 0f) + (if (t.tabs.isNotEmpty()) 18f else 0f)
    /** two-line rows with a thumbnail when any row has a second line or art (as ipod-classic-js) */
    private fun tall(t: ListScreen?) = t != null && t.items.any { it.sub != null || it.cover != null }
    private fun rowH(t: ListScreen?): Float {
        val fh = look?.font?.height?.toFloat() ?: 0f
        val base = if (tall(t)) maxOf(34f * sizeF(), fh * 2 + 6f) else maxOf(22f * sizeF(), fh + 6f)
        val area = lh - (t?.let { listTop(it) + miniH(it) } ?: tb)
        return area / maxOf(3, (area / base).toInt())
    }
    private fun listW() = if (lw >= lh * 1.2f) lw / 2 else lw * 0.55f

    override fun onDraw(c: Canvas) {
        // the Welcome steps always look like KeyPod itself
        val welcome = top.welcome || slide?.from?.welcome == true
        theme?.let { if (!welcome && (look == null || fitNow().mode != Styles.LAYOUT)) { drawThemed(c, it); drawOptions(c); return } }
        c.save()
        c.scale(s, s)
        busy = false
        look?.let { fillSkinState(); it.background(c, 0f, 0f, lw, lh) }
        val sl = slide
        if (sl != null) {
            // both screens move together, 0.3 s like ipod-classic-js; the split main menu goes as one piece
            val p = progress(sl.start, if (sl.flip && theme == null) 500 else if (sl.fade) 500 else 300)
            if (p >= 1f) { slide = null; drawScreen(c, top) } else if (sl.flip && theme != null) {
                // with a style (KeyPod Layout too) the menu fades in, no flip
                val q = if (sl.push) p else 1f - p
                drawScreen(c, if (sl.push) sl.from else top)
                c.saveLayerAlpha(0f, tb, lw, lh, (255 * q).toInt()); drawScreen(c, if (sl.push) top else sl.from); c.restore()
            } else if (sl.flip) {
                if (sl.push) drawFlip(c, sl.from, top, top.card, top.cardFrom, p) else drawFlip(c, top, sl.from, sl.from.card, sl.from.cardFrom, 1f - p)
            } else if (sl.fade) {
                // Welcome: the old step fades out as the new one fades in
                c.saveLayerAlpha(0f, tb, lw, lh, (255 * (1f - p)).toInt()); drawScreen(c, sl.from); c.restore()
                c.saveLayerAlpha(0f, tb, lw, lh, (255 * p).toInt()); drawScreen(c, top); c.restore()
            } else {
                val dir = if (sl.push) -1f else 1f
                c.save(); c.clipRect(0f, tb, lw, lh)
                c.save(); c.translate(dir * lw * p, 0f); drawScreen(c, sl.from); c.restore()
                c.save(); c.translate(-dir * lw * (1f - p), 0f); drawScreen(c, top); c.restore()
                c.restore()
            }
        } else drawScreen(c, top)
        drawTitle(c)
        flashMsg?.let { if (uptime() < flashUntil) drawFlash(c, it) else flashMsg = null }
        if (drawPopups(c)) busy = true
        c.restore()
        drawOptions(c)
        val t = top
        when {
            busy || t is Custom && t.animating -> postInvalidateOnAnimation()
            t is NowPlaying && now?.isPlaying == true -> postInvalidateDelayed(400)
            // the main menu's Ken Burns slideshow pans slowly
            t is ListScreen && stack.size == 1 && isSplit(lw, lh) -> postInvalidateDelayed(66)
            // the mini player's bars move while a song plays
            t is ListScreen && now?.isPlaying == true && miniH(t) > 0f -> postInvalidateDelayed(120)
        }
    }

    /**
     * The hold-select flip: at [p] 0 only [under] shows; the cover grows into a card in the middle
     * and turns over (0..0.5), and its back, the [menu], turns the rest of the way while growing to
     * fill the screen (0.5..1). Run backwards when the menu closes.
     */
    private fun drawFlip(c: Canvas, under: Screen, menu: Screen, saved: Bitmap?, from: RectF?, p: Float) {
        drawScreen(c, under)
        // Now Playing may have moved on to another song while the menu was open: flip back onto its cover
        val card = (if (under is NowPlaying) art() else null) ?: saved
        // the cover itself lifts off, so its place (and Now Playing's reflection) is left empty
        val onNow = under is NowPlaying
        from?.takeIf { it.width() > 1f }?.let { r ->
            fill.shader = null; fill.color = look?.bg ?: Pal.c(0xFFFFFFFF)
            // Skin.reflected's floor is 0.3 of the cover tall
            c.drawRect(r.left - 1f, r.top - 1f, r.right + 1f, r.bottom + if (onNow) r.height() * 0.3f + 1f else 1f, fill)
        }
        fill.shader = null; fill.color = Color.argb((110 * minOf(1f, p * 2f)).toInt(), 0, 0, 0)
        c.drawRect(0f, tb, lw, lh, fill)
        val cx = lw / 2; val cy = tb + (lh - tb) / 2
        val side = minOf(lw, lh - tb) * 0.62f
        fun turnedAt(deg: Float, x: Float, y: Float, draw: () -> Unit) {
            cam.save(); cam.rotateY(deg); cam.getMatrix(camM); cam.restore()
            camM.preTranslate(-x, -y); camM.postTranslate(x, y)
            c.save(); c.concat(camM); draw(); c.restore()
        }
        fun turned(deg: Float, draw: () -> Unit) = turnedAt(deg, cx, cy, draw)
        if (p < 0.5f) {
            val q = p / 0.5f
            // the cover lifts off from where it is (the row's thumbnail or the player's art) to the middle, turning as it goes
            val src = from?.takeIf { it.width() > 1f } ?: RectF(cx - side * 0.3f, cy - side * 0.3f, cx + side * 0.3f, cy + side * 0.3f)
            val m = ease(minOf(1f, q * 1.25f))
            val s = src.width() + (side - src.width()) * m
            val mx = src.centerX() + (cx - src.centerX()) * m; val my = src.centerY() + (cy - src.centerY()) * m
            val r = RectF(mx - s / 2, my - s / 2, mx + s / 2, my + s / 2)
            val base = if (onNow) artTurn else 0f
            turnedAt(base + (90f - base) * q, mx, my) {
                // drawn exactly as the screen draws the cover (same crop, same default picture), so it
                // leaves and lands without a jump; Now Playing's reflection goes with it and fades as it lifts
                if (onNow && m < 1f) {
                    c.saveLayerAlpha(r.left, r.bottom, r.right, r.bottom + s * 0.3f, (255 * (1f - m)).toInt())
                    k.reflected(c, card, r.left, r.top, s, look?.bg ?: Pal.c(0xFFFFFFFF))
                    c.restore()
                }
                k.art(c, card, r.left, r.top, r.right, r.bottom)
            }
        } else {
            val q = (p - 0.5f) / 0.5f
            // the back starts the size of the card and opens out to the whole screen
            val w = side + (lw - side) * q; val h = side + (lh - tb - side) * q
            turned(-90f * (1f - q)) {
                c.save()
                c.clipRect(cx - w / 2, cy - h / 2, cx + w / 2, cy + h / 2)
                c.translate(cx, cy); c.scale(w / lw, h / (lh - tb)); c.translate(-cx, -cy)
                drawScreen(c, menu)
                c.restore()
            }
        }
    }

    private fun drawScreen(c: Canvas, scr: Screen) {
        fill.shader = null; fill.color = Pal.c(0xFFFFFFFF)
        // with a theme, lists and Now Playing sit on its background; the rest keep the iPod's white
        if (look == null || scr !is ListScreen && scr !is NowPlaying) c.drawRect(0f, tb, lw, lh, fill)
        when (scr) {
            is ListScreen -> {
                val split = scr === stack.first() && isSplit(lw, lh)
                drawList(c, scr, if (split) listW() else lw)
                if (split) drawPane(c, listW())
            }
            is NowPlaying -> drawNow(c, scr)
            is KeyTest -> drawKeys(c, scr)
            is LearnKeys -> drawLearn(c, scr)
            is Custom -> { c.save(); c.clipRect(0f, tb, lw, lh); scr.draw(c, this, k, lw, tb, lh); c.restore(); if (scr.animating) busy = true }
        }
    }

    private fun drawTitle(c: Canvas) {
        val st = now
        val playing = if (st?.track != null || st?.station != null) st.isPlaying else null
        // a heart left of the play state while the playing song is liked
        val liked = st?.track?.let { app.app.repository.isFavorite(it.id) } == true
        val L = look ?: run {
            k.header(c, lw, tb, top.title, playing, battery, charging, barL, barR)
            // left of the play/pause icon, where the iPod showed its sync arrow
            downloading?.let { d -> small.color = 0xFF2A69D3.toInt(); c.drawText(d, barR - 27f - 13f - 6f - small.measureText(d), tb / 2 + 4f, small) }
            if (liked) { small.color = 0xFFE0245E.toInt(); c.drawText("\u2665", barR - 27f - (if (playing != null) 13f else 0f) - 13f, tb / 2 + 4f, small) }
            return
        }
        // the theme's bar: a fine rule in its text colour, its own battery and play-state icons when it has them
        fill.shader = null; fill.color = L.fg and 0x00FFFFFF or 0x50000000
        c.drawRect(0f, tb - 1f, lw, tb, fill)
        val cy = tb / 2; val ih = minOf(tb - 6f, 16f); val clock = uptime()
        var r = barR - 6f
        val bv = L.battery
        if (bv != null) { val w = bv.w * (ih / bv.h).let { if (it >= 1f) it.toInt().toFloat() else it }; L.icon(c, bv, skinState, clock, r - w, cy, ih); r -= w + 4f }
        else { L.bar(c, null, r - 22f, cy - 5f, r, 10f, battery / 100f); r -= 26f }
        if (playing != null) {
            val pv = L.playState
            if (pv != null) { val w = pv.w * (ih / pv.h).let { if (it >= 1f) it.toInt().toFloat() else it }; L.icon(c, pv, skinState, clock, r - w, cy, ih); r -= w + 4f }
            else { r -= 10f; fill.color = L.fg; if (playing) { path.reset(); path.moveTo(r, cy - 4f); path.lineTo(r + 7f, cy); path.lineTo(r, cy + 4f); path.close(); c.drawPath(path, fill) } else { c.drawRect(r, cy - 4f, r + 2.5f, cy + 4f, fill); c.drawRect(r + 4.5f, cy - 4f, r + 7f, cy + 4f, fill) }; r -= 4f }
        }
        if (liked) { val hw = L.font.width("\u2665"); L.text(c, "\u2665", r - hw, cy, L.fg); r -= hw + 4f }
        downloading?.let { d -> val dw = L.font.width(d); L.text(c, d, r - dw, cy, L.fg); r -= dw + 4f }
        L.text(c, top.title, barL + 6f, cy, L.fg, r - barL - 10f)
        if (L.nextFrame < clock + 1000) postInvalidateDelayed((L.nextFrame - clock).coerceIn(16, 1000))
    }

    /** Text in the theme's font when a style uses KeyPod Layout, else the iPod's; [base] is the iPod baseline. */
    private fun say(c: Canvas, s: String, x: Float, base: Float, p: TextPaint, color: Int, maxW: Float = lw, center: Boolean = false): Float {
        val L = look
        if (L != null) {
            val e = L.ellipsize(s, maxW); val w = L.font.width(e)
            L.font.draw(c, e, if (center) x - w / 2 else x, base - p.textSize * 0.36f - L.font.height / 2f, color)
            return w
        }
        p.color = color
        val e = k.ellipsize(s, p, maxW); val w = p.measureText(e)
        c.drawText(e, if (center) x - w / 2 else x, base, p)
        return w
    }
    /** the iPod's colour, or the theme's text colour (full or dimmed) */
    private fun ink(classic: Long, dim: Boolean = false) = look?.let { if (dim) it.fg and 0x00FFFFFF or 0xA0000000.toInt() else it.fg } ?: Pal.c(classic)
    private fun inkOn(classic: Long) = look?.selectedText() ?: classic.toInt()

    private fun center(c: Canvas, msg: String, w: Float, y: Float) {
        say(c, msg, w / 2, y, text, ink(0xFF8A8A8A, dim = true), w - 16f, center = true)
    }

    /** ▸ that turns into ▾ as its group opens (and back), like a Finder disclosure triangle */
    private fun drawDisclosure(c: Canvas, cx: Float, cy: Float, open: Boolean, at: Long, clock: Long, on: Boolean) {
        val p = ease((clock - at) / GROW_MS.toFloat())
        if (p < 1f) busy = true
        val deg = 90f * if (open) p else 1f - p
        c.save(); c.rotate(deg, cx, cy)
        fill.color = if (on) inkOn(0xFFFFFFFF) else ink(0xFF6E7681, dim = true)
        val tri = android.graphics.Path().apply { moveTo(cx - 3f, cy - 5f); lineTo(cx + 4f, cy); lineTo(cx - 3f, cy + 5f); close() }
        c.drawPath(tri, fill)
        c.restore()
    }

    private fun drawList(c: Canvas, t: ListScreen, w: Float) {
        // Settings → Menu Size scales rows and type for the default look only (Now Playing keeps its own)
        val f = sizeF()
        text.textSize = 12.5f * f; small.textSize = 10f * f; k.thin.textSize = 10.5f * f
        try { drawListSized(c, t, w) } finally { text.textSize = 12.5f; small.textSize = 10f; k.thin.textSize = 10.5f }
    }

    private fun drawListSized(c: Canvas, t: ListScreen, w: Float) {
        val y0 = listTop(t)
        t.strip?.let { st ->
            // the Cover Flow strip above Music's list; framed in blue while the wheel is in it
            val sb = tb + stripH()
            c.save(); c.clipRect(0f, tb, w, sb); st.draw(c, this, k, w, tb, sb); c.restore()
            if (st.animating) busy = true
            if (t.inStrip) { line.color = 0xFF3CB8FF.toInt(); line.strokeWidth = 2f; c.drawRect(1f, tb + 1f, w - 1f, sb - 1f, line); line.strokeWidth = 1f }
        }
        val lh = lh - miniH(t)
        if (t is SearchScreen) {
            if (look == null) { fill.color = Pal.c(0xFFF2F4F7); c.drawRect(0f, tb, w, y0, fill) }
            line.color = ink(0xFFB8BEC6, dim = true); c.drawLine(0f, y0 - 0.5f, w, y0 - 0.5f, line)
            val q = TextUtils.ellipsize(t.query.toString() + "\u258F", text, w - 30f, TextUtils.TruncateAt.START).toString()
            small.color = look?.fg ?: 0xFF2A69D3.toInt(); c.drawText("\u2315", 6f, (if (t.tabs.isEmpty()) y0 else y0 - 18f) - rowH(null) / 2 + 4f, small)
            val qy = if (t.tabs.isEmpty()) y0 else y0 - 18f
            say(c, q, 20f, qy - rowH(null) / 2 + 4.5f, text, ink(0xFF000000), w - 30f)
            if (t.tabs.isNotEmpty()) drawTabs(c, t, w, qy, y0)
        } else if (t.tabs.isNotEmpty()) {
            if (look == null) { fill.color = Pal.c(0xFFF2F4F7); c.drawRect(0f, tb, w, y0, fill) }
            drawTabs(c, t, w, tb + 1f, y0)
        }
        val items = t.items
        val rh = rowH(t); var vis = ((lh - y0) / rh + 0.01f).toInt()
        val tallRows = tall(t)
        if (t.sel < t.top) t.top = t.sel
        if (t.sel >= t.top + vis) t.top = t.sel - vis + 1
        t.top = t.top.coerceIn(0, maxOf(0, items.size - vis))
        // the section title of the rows on screen stays pinned at the top, taking one row's place
        val pinned = if (t.top > 0 && items.getOrNull(t.top)?.header != true) (t.top - 1 downTo 0).firstOrNull { items[it].header }?.let { items[it] } else null
        if (pinned != null) {
            vis = maxOf(1, vis - 1)
            if (t.sel >= t.top + vis) t.top = t.sel - vis + 1
        }
        val bar = items.size > vis
        // the default look's scrollbar floats over the rows and fades; a style's stays put beside them
        val fading = look == null
        val rw = if (bar && !fading) w - 8f else w
        val mid = y0 + (lh - y0) / 2
        when {
            t.error != null -> { center(c, t.error!!, w, mid - 6f); say(c, uiText("Select to try again"), w / 2, mid + 12f, small, ink(0xFF8A8A8A, dim = true), w, center = true) }
            t.loading && items.isEmpty() -> center(c, uiText("Loading\u2026"), w, mid)
            items.isEmpty() -> center(c, t.empty, w, mid)
        }
        val playingId = now?.track?.id
        val clock = uptime()
        var cursor = y0 + if (pinned != null) rh else 0f
        c.save(); c.clipRect(0f, y0, w, lh)
        for (i in 0 until vis + 6) {
            val idx = t.top + i
            if (idx >= items.size || cursor >= lh) break
            val it = items[idx]
            // rows of an opening or closing group grow or shrink, pushing the rows below
            val grow = when {
                it.hideAt > 0 -> 1f - ease((clock - it.hideAt) / GROW_MS.toFloat())
                it.shownAt > 0 -> ease((clock - it.shownAt) / GROW_MS.toFloat())
                else -> 1f
            }
            if (grow < 1f) busy = true
            if (grow <= 0f) continue
            val y = cursor.also { cursor += rh * grow }
            // Welcome: rows fade in one after another
            val rowA = if (t.welcome) (255 * progress(t.openedAt + 200 + i * 90L, 420)).toInt() else 255
            if (rowA < 255) c.saveLayerAlpha(0f, y, w, y + rh, rowA)
            if (grow < 1f) { c.save(); c.clipRect(0f, y, w, y + rh * grow); c.translate(0f, -rh * (1f - grow)) }
            if (it.header) {
                // a section title: small grey capitals on a faint band
                if (look == null) { fill.color = Pal.c(0xFFF2F4F7); c.drawRect(0f, y, rw, y + rh, fill) }
                say(c, it.label.uppercase(), 6f, y + rh / 2 + 4f, small, ink(0xFF8A9098, dim = true), rw - 12f)
                if (grow < 1f) c.restore()
                if (rowA < 255) c.restore()
                continue
            }
            val on = idx == t.sel
            if (on) flipFrom.set(2f, y + 2f, 2f + rh - 4f, y + rh - 2f)
            if (on && !it.enabled && look == null) {
                // can't be used: the highlight is grey instead of blue
                fill.shader = grad(y, y + rh, 0xFFC9CED5, 0xFF9CA3AC)
                c.drawRect(0f, y, rw, y + rh, fill)
                fill.shader = null
            } else if (on && t.inStrip) {
                // the wheel is in the covers above: no highlight here
            } else if (on) look?.selection(c, 0f, y, rw, y + rh) ?: run {
                val d = it.dot
                fill.shader = if (d != null) LinearGradient(0f, y, 0f, y + rh, blendWhite(d, 0.3f), d, Shader.TileMode.CLAMP) else grad(y, y + rh, 0xFF3CB8FF, 0xFF347AB5)
                c.drawRect(0f, y, rw, y + rh, fill)
                fill.shader = null
            }
            if (on && look?.theme?.selector == "pointer") {
                fill.color = look!!.fg
                path.reset(); path.moveTo(2f, y + rh / 2 - 4f); path.lineTo(7f, y + rh / 2); path.lineTo(2f, y + rh / 2 + 4f); path.close(); c.drawPath(path, fill)
            }
            var x = if (it.child) 16f else 6f
            val lit = on && !t.inStrip
            if (it.unplayed || tallRows && items.any { r -> r.unplayed }) {
                // a blue dot: not played yet (rows without it keep the same indent)
                if (it.unplayed) { fill.color = if (lit) inkOn(0xFFFFFFFF) else 0xFF2A69D3.toInt(); c.drawCircle(x + 2.5f, y + rh / 2, 3f, fill) }
                x += 8f
            }
            if (it.icon != null && look == null) {
                val sz = 14f * sizeF()
                Icons.draw(c, it.icon, x, y + (rh - sz) / 2, sz, if (lit) 0xFFFFFFFF.toInt() else Pal.c(0xFF59626E), if (lit) 0xFF3A8FD0.toInt() else Pal.c(0xFFFFFFFF))
                x += sz + 7f
            }
            it.dot?.let { d ->
                fill.color = d; c.drawCircle(x + 4.5f, y + rh / 2, 4.5f, fill)
                if (lit) { line.color = 0xFFFFFFFF.toInt(); line.strokeWidth = 1.5f; c.drawCircle(x + 4.5f, y + rh / 2, 5.2f, line); line.strokeWidth = 1f }
                x += 16f
            }
            if (tallRows) {
                val th = rh - 4f
                if (it.cover != null || it.audio != null) {
                    k.art(c, Art.get(app, it.cover, it.audio, 96) { invalidate() }, 2f, y + 2f, 2f + th, y + 2f + th)
                    x += th + 1f
                }
            }
            var right = rw - (if (on && it.arrow && it.enabled) 18f else if (it.trackId != null && it.trackId == playingId) 20f else 8f)
            if (idx != t.cycling) right = drawRowEnd(c, it, right, y, rh, lit)
            it.marks?.let { m ->
                val mw = look?.font?.width(m) ?: small.measureText(m)
                say(c, m, right - mw, y + rh / 2 + 4f, small, if (on) inkOn(0xFFFFFFFF) else ink(0xFF8A8A8A, dim = true), mw + 1f)
                right -= mw + 4f
            }
            if (on && look?.theme?.selector == "pointer") x += 6f
            val fc = if (on) inkOn(0xFFFFFFFF) else if (it.why != null) ink(0xFF9A9EA5, dim = true) else ink(0xFF000000)
            if (tallRows && it.sub != null) {
                val fh = look?.font?.height?.toFloat() ?: 12f
                say(c, it.label, x, y + rh / 2 - 1.5f - maxOf(0f, fh - 12f) / 2, text, fc, right - x)
                say(c, it.sub, x, y + rh / 2 + 10.5f + maxOf(0f, fh - 12f) / 2, k.thin, if (on) inkOn(0xFFE6F2FF) else ink(0xFF646464, dim = true), right - x)
            } else if (idx == t.cycling && it.choices != null) {
                // choosing: the value sits between arrows and changes as the wheel turns
                val v = it.choices.getOrNull(t.cycleAt).orEmpty()
                val name = if (UiLocale.isChinese()) it.label.substringBefore("：").substringBefore(": ") + "：" else it.label.substringBefore(": ") + ": "
                say(c, name, x, y + rh / 2 + 4.5f, text, fc, right - x)
                val vx = x + (look?.font?.width(name) ?: text.measureText(name))
                say(c, "\u2039 $v \u203A", vx, y + rh / 2 + 4.5f, text, fc, right - vx - 10f)
                line.color = fc; line.strokeWidth = 1.5f
                val ax = rw - 9f; val cy = y + rh / 2
                c.drawLine(ax - 3f, cy - 3f, ax, cy - 6f, line); c.drawLine(ax, cy - 6f, ax + 3f, cy - 3f, line)
                c.drawLine(ax - 3f, cy + 3f, ax, cy + 6f, line); c.drawLine(ax, cy + 6f, ax + 3f, cy + 3f, line)
                line.strokeWidth = 1f
            } else say(c, it.label, x, y + rh / 2 + 4.5f, text, fc, right - x)
            if (on && it.arrow && it.enabled && idx != t.cycling) {
                // the iPod classic shows the arrow only on the highlighted row
                line.color = inkOn(0xFFFFFFFF); line.strokeWidth = 2f
                val cx = rw - 9f; val cy = y + rh / 2
                c.drawLine(cx - 3f, cy - 4f, cx + 1f, cy, line); c.drawLine(cx + 1f, cy, cx - 3f, cy + 4f, line)
                line.strokeWidth = 1f
            } else if (it.trackId != null && it.trackId == playingId) {
                k.speaker(c, rw - 17f, y + rh / 2, if (on) inkOn(0xFFFFFFFF) else ink(0xFF797979, dim = true))
            }
            it.open?.let { open -> drawDisclosure(c, rw - 10f, y + rh / 2, open, it.toggledAt, clock, on) }
            if (it.progress >= 0f) {
                val pl = x; val pr = rw - 14f; val py = y + rh - 3f
                fill.color = if (lit) 0x59FFFFFF else Pal.c(0xFFE2E5E9); c.drawRoundRect(pl, py, pr, py + 2f, 1f, 1f, fill)
                fill.color = if (lit) 0xFFFFFFFF.toInt() else 0xFF2A69D3.toInt(); c.drawRoundRect(pl, py, pl + (pr - pl) * it.progress.coerceIn(0f, 1f), py + 2f, 1f, 1f, fill)
            }
            if (it.child && !on) { line.color = look?.let { l -> l.fg and 0x00FFFFFF or 0x30000000 } ?: Pal.c(0xFFE2E5E9); c.drawLine(16f, y + rh - 0.5f, rw, y + rh - 0.5f, line) }
            if (grow < 1f) c.restore()
            if (rowA < 255) c.restore()
        }
        c.restore()
        pinned?.let { p ->
            if (look == null) { fill.color = Pal.c(0xFFF2F4F7); c.drawRect(0f, y0, w, y0 + rh, fill); line.color = Pal.c(0xFFE2E5E9); c.drawLine(0f, y0 + rh - 0.5f, w, y0 + rh - 0.5f, line) }
            say(c, p.label.uppercase(), 6f, y0 + rh / 2 + 4f, small, ink(0xFF8A9098, dim = true), w - 12f)
        }
        if (miniH(t) > 0f) drawMini(c, w, lh)
        if (t is SearchScreen && t.keyboard) drawKeyboard(c, t, w)
        if (t.loading && items.isNotEmpty()) { small.color = Pal.c(0xFF8A8A8A); c.drawText("\u2026", w - 18f, y0 - 6f, small) }
        // fading: shown while turning, gone ~1 s after the wheel stops
        val barA = if (!fading) 255 else (255 * (1f - ((uptime() - t.turnedAt - 900) / 300f).coerceIn(0f, 1f))).toInt()
        if (fading && uptime() - t.turnedAt < 1250) busy = true
        if (bar && barA > 0) {
            if (barA < 255) c.saveLayerAlpha(w - 8f, y0, w, lh, barA)
            val x = w - 8f; val h = lh - y0
            fill.color = look?.let { l -> l.fg and 0x00FFFFFF or 0x20000000 } ?: Pal.c(0xFFEDEDED); c.drawRect(x, y0, w, lh, fill)
            line.color = ink(0xFF9A9A9A, dim = true); c.drawLine(x + 0.5f, y0, x + 0.5f, lh, line)
            val th = maxOf(12f, h * vis / items.size)
            val ty = y0 + (h - th) * t.top / maxOf(1, items.size - vis)
            fill.shader = look?.let { l -> LinearGradient(x, 0f, w, 0f, l.fg, l.fg, Shader.TileMode.CLAMP) }
                ?: LinearGradient(x, 0f, w, 0f, 0xFF3CB8FF.toInt(), 0xFF347AB5.toInt(), Shader.TileMode.CLAMP)
            c.drawRect(x + 1.5f, ty + 1f, w - 1f, ty + th - 1f, fill)
            fill.shader = null
            if (barA < 255) c.restore()
        }
    }

    /** Settings → Menu Size: 0 compact, 1 standard, 2 large; Rockbox styles keep their own font */
    private fun sizeF() = if (look != null) 1f else when (app.controls.menuSize) { 0 -> 0.9f; 2 -> 1.27f; else -> 1f }

    private fun stripH() = minOf(124f, (lh - tb) * 0.34f)

    /** the mini player under menus: default look only, while something is loaded */
    private fun miniH(t: ListScreen) = if (look == null && theme == null && (now?.track != null || now?.station != null) && !t.welcome) 24f * sizeF() else 0f

    private fun drawMini(c: Canvas, w: Float, top: Float) {
        val st = now ?: return
        val h = 24f * sizeF()
        fill.shader = LinearGradient(0f, top, 0f, top + h, Pal.c(0xFFF6F7F9), Pal.c(0xFFDFE3E8), Shader.TileMode.CLAMP); c.drawRect(0f, top, w, top + h, fill); fill.shader = null
        line.color = Pal.c(0xFFB9C0C8); c.drawLine(0f, top + 0.5f, w, top + 0.5f, line)
        val cy = top + h / 2
        // three bars that move while it plays
        fill.color = 0xFF2A69D3.toInt()
        val t0 = uptime() / 1000f
        for (i in 0..2) {
            val bh = if (st.isPlaying) 2f + 8f * (0.5f + 0.5f * kotlin.math.sin(t0 * 7f + i * 2.1f)) else 3f
            c.drawRect(8f + i * 4f, cy + 5f - bh, 10.5f + i * 4f, cy + 5f, fill)
        }
        val title = st.track?.let { tr -> tr.title + " \u2013 " + tr.artist } ?: st.station?.name.orEmpty()
        say(c, title, 26f, cy + 4f, small, Pal.c(0xFF000000), w - 26f - 20f)
        if (st.isPlaying) k.pause(c, w - 15f, cy, 8f) else k.play(c, w - 14f, cy, 8f)
    }

    /** the right end of a row: switch, value, badge; returns where the label must stop */
    private fun drawRowEnd(c: Canvas, it: Item, right0: Float, y: Float, rh: Float, lit: Boolean): Float {
        var right = right0
        val cy = y + rh / 2
        it.switch?.let { on ->
            val l = right - 26f
            dst.set(l, cy - 7f, right, cy + 7f)
            fill.color = if (on) 0xFF3FAE6A.toInt() else Pal.c(0xFFC9CED5); c.drawRoundRect(dst, 7f, 7f, fill)
            if (lit) { line.color = 0xFFFFFFFF.toInt(); line.strokeWidth = 1.5f; c.drawRoundRect(dst, 7f, 7f, line); line.strokeWidth = 1f }
            fill.color = 0xFFFFFFFF.toInt(); c.drawCircle(if (on) right - 7f else l + 7f, cy, 5f, fill)
            right = l - 6f
        }
        it.value?.let { v ->
            val vw = minOf(small.measureText(v), (right - 40f) / 2)
            say(c, v, right - vw, cy + 4f, small, if (lit) inkOn(0xFFFFFFFF) else ink(0xFF6B7380, dim = true), vw + 1f)
            right -= vw + 8f
        }
        if (it.badge > 0) {
            val b = if (it.badge > 99) "99+" else it.badge.toString()
            val bw = maxOf(16f, small.measureText(b) + 8f)
            dst.set(right - bw, cy - 7f, right, cy + 7f)
            fill.color = if (lit) 0xFFFFFFFF.toInt() else 0xFFE5484D.toInt(); c.drawRoundRect(dst, 7f, 7f, fill)
            small.color = if (lit) 0xFFE5484D.toInt() else 0xFFFFFFFF.toInt(); c.drawText(b, right - bw / 2 - small.measureText(b) / 2, cy + 3.5f, small)
            right -= bw + 6f
        }
        return right
    }

    private fun blendWhite(c: Int, f: Float): Int {
        fun ch(sh: Int) = (((c shr sh) and 0xFF) + (255 - ((c shr sh) and 0xFF)) * f).toInt()
        return (0xFF shl 24) or (ch(16) shl 16) or (ch(8) shl 8) or ch(0)
    }

    /** the engine tabs under the search box; the chosen one is filled, the strip slides to keep it in view */
    private fun drawTabs(c: Canvas, t: ListScreen, w: Float, top: Float, bottom: Float) {
        val pad = 8f
        val ws = t.tabs.map { small.measureText(it) + 2 * pad }
        val starts = ws.runningFold(6f) { x, cw -> x + cw + 4f }
        val sx = maxOf(0f, starts[t.tab] + ws[t.tab] + 30f - w).coerceAtMost(maxOf(0f, starts.last() - w + 6f))
        t.tabs.forEachIndexed { i, label ->
            val x = starts[i] - sx
            if (x > w || x + ws[i] < 0) return@forEachIndexed
            dst.set(x, top + 1f, x + ws[i], bottom - 3f)
            val on = i == t.tab
            val lk = look
            if (lk != null) fill.color = if (on) lk.fg else (lk.fg and 0x00FFFFFF or 0x22000000)
            else if (on) fill.shader = grad(dst.top, dst.bottom, 0xFF3CB8FF, 0xFF347AB5) else fill.color = Pal.c(0xFFE4E7EB)
            c.drawRoundRect(dst, 7f, 7f, fill); fill.shader = null
            small.color = if (on) (lk?.bg ?: Color.WHITE) else ink(0xFF4A4F57)
            c.drawText(label, x + pad, bottom - 7f, small)
        }
    }

    private fun switchTab(t: ListScreen, d: Int) {
        val n = t.tabs.size
        t.tab = (t.tab + d + n) % n; t.onTab?.invoke(t.tab); app.tick()
        when {
            t !is SearchScreen -> { t.sel = 0; t.top = 0; load(t) }
            t.query.isBlank() -> { t.items = t.idle(); t.sel = t.items.indexOfFirst { !it.header }.coerceAtLeast(0) }
            else -> { t.ran = ""; runSearch(t, 0) }
        }
    }

    private fun art(): Bitmap? {
        val st = now ?: return null
        st.track?.let { return Art.get(app, it.coverUri, it.uri) { invalidate() } }
        return st.station?.favicon?.let { Art.get(app, it, null) { invalidate() } }
    }

    private fun drawArt(c: Canvas, b: Bitmap?, l: Float, t: Float, r: Float, btm: Float) = k.art(c, b, l, t, r, btm)

    /** Right half of the main menu: a preview of the highlighted item (after ipod-classic-js). */
    private fun drawPane(c: Canvas, x: Float) {
        val root = stack.first() as ListScreen
        val preview = root.items.getOrNull(root.sel)?.preview ?: Preview.ART
        if (preview != paneKind) { panePrev = paneKind; paneKind = preview; paneAt = uptime() }
        c.save(); c.clipRect(x, tb, lw, lh)
        val p = progress(paneAt, 350)
        val old = panePrev
        if (p < 1f && old != null) {
            // the new preview slides in from the right over the old one
            drawPreview(c, x, old)
            c.translate((lw - x) * (1f - p), 0f)
        }
        drawPreview(c, x, preview)
        c.restore()
        fill.shader = LinearGradient(x, 0f, x + 8f, 0f, 0x66000000, 0, Shader.TileMode.CLAMP)
        c.drawRect(x, tb, x + 8f, lh, fill); fill.shader = null
    }

    private fun drawPreview(c: Canvas, x: Float, preview: Preview) {
        when (preview) {
            Preview.ART -> kenBurns(c, x)
            Preview.NOW -> if (now?.track == null && now?.station == null) kenBurns(c, x) else {
                val w = lw - x
                val a = minOf(w * 0.62f, (lh - tb) * 0.5f)
                fill.shader = LinearGradient(0f, tb, 0f, lh, Pal.c(0xFFFFFFFF), Pal.c(0xFFE4E6EA), Shader.TileMode.CLAMP); c.drawRect(x, tb, lw, lh, fill); fill.shader = null
                k.reflected(c, art(), x + (w - a) / 2, tb + 14f, a, Pal.c(0xFFF3F4F6))
                val st = now!!
                val l1 = st.track?.title ?: st.station?.name.orEmpty()
                val l2 = st.track?.artist ?: "Live radio"
                text.color = Pal.c(0xFF000000); val e1 = k.ellipsize(l1, text, w - 12f)
                c.drawText(e1, x + (w - text.measureText(e1)) / 2, tb + 14f + a * 1.25f + 14f, text)
                k.thin.color = Pal.c(0xFF636567); val e2 = k.ellipsize(l2, k.thin, w - 12f)
                c.drawText(e2, x + (w - k.thin.measureText(e2)) / 2, tb + 14f + a * 1.25f + 28f, k.thin)
            }
            else -> {
                fill.shader = grad(tb, lh, 0xFFB1B5C0, 0xFF686E7A); c.drawRect(x, tb, lw, lh, fill); fill.shader = null
                val (glyph, label) = when (preview) {
                    Preview.SETTINGS -> "\u2699" to uiText("Settings")
                    Preview.RADIO -> "\u25C9" to uiText("Live Radio")
                    Preview.PODCASTS -> "\uD83C\uDF99" to uiText("Podcasts")
                    else -> "\u2315" to uiText("Search")
                }
                val cx = x + (lw - x) / 2; val cy = tb + (lh - tb) / 2
                val old = text.textSize
                text.color = 0xFFFFFFFF.toInt(); text.textSize = 42f
                c.drawText(glyph, cx - text.measureText(glyph) / 2, cy + 6f, text)
                text.textSize = 15f
                c.drawText(label, cx - text.measureText(label) / 2, cy + 30f, text)
                text.textSize = old
            }
        }
    }

    /** Album covers cross-fading every 5 s while drifting sideways, like the iPod's main menu. */
    private fun kenBurns(c: Canvas, x: Float) {
        val covers = app.app.repository.tracks.value.distinctBy { it.album }.take(40)
        if (covers.isEmpty()) { k.art(c, art(), x, tb, lw, lh); return }
        val t = uptime()
        val slot = (t / 5000).toInt()
        val f = (t % 5000) / 5000f
        val w = lw - x; val h = lh - tb
        val size = maxOf(w, h) * 1.12f
        fun draw(i: Int, age: Float, alpha: Int) {
            val tr = covers[((i % covers.size) + covers.size) % covers.size]
            val b = Art.get(app, tr.coverUri, tr.uri) { invalidate() }
            val dx = -size * 0.1f * (age / 1.4f)
            k.art(c, b, x + dx, tb + (h - size) / 2, x + dx + size, tb + (h - size) / 2 + size, alpha)
        }
        draw(slot, f, 255)
        if (f > 0.6f) draw(slot + 1, f - 0.6f, ((f - 0.6f) / 0.4f * 255).toInt())
    }

    private fun drawNow(c: Canvas, t: NowPlaying) {
        val st = now
        if (st == null || st.track == null && st.station == null) { center(c, uiText("Nothing playing"), lw, lh / 2); return }
        val radio = st.station
        val lines = if (radio != null) listOf(radio.name, st.track?.title ?: st.radioStatus.orEmpty(), st.track?.artist.orEmpty())
        else listOf(st.track!!.title, st.track.artist, chapterNow(st) ?: st.track.album)
        val ui = PlayerHub.ui.value
        val count = if (radio != null) uiText("Live radio") else if (ui.queueIds.isNotEmpty()) uiFormat("{0} of {1}", ui.currentIndex + 1, ui.queueIds.size) else ""
        say(c, count, 8f, tb + 14f, small, ink(0xFF333333))
        if (t.mode == NowMode.LYRICS) return drawLyrics(c, t, st)
        val art = art()
        if (t.shownAt == 0L) t.shownAt = uptime()
        // the cover swings into its tilt and the text slides in, as the iPod opens Now Playing
        val e = progress(t.shownAt, 550)
        val ui2 = PlayerHub.ui.value
        val status = (if (ui2.shuffle) "\u21C4 " else "") + when (ui2.repeatMode) { 1 -> "\u21BA1"; 2 -> "\u21BA"; else -> "" }
        if (status.isNotBlank()) { small.color = ink(0xFF555555); c.drawText(status, lw - 8f - small.measureText(status), tb + 14f, small) }
        val floor = look?.bg ?: Pal.c(0xFFFFFFFF)
        if (isSplit(lw, lh)) {
            // art turned 35° towards the text with its reflection, as on the iPod classic
            val a = minOf(lh * 0.48f, lw * 0.4f)
            val ay = tb + 24f
            artAt.set(12f, ay, 12f + a, ay + a); artTurn = 25f * e - 60f * (1f - e)
            k.rotateY(c, 25f * e - 60f * (1f - e), 12f + a / 2, ay + a / 2) { k.reflected(c, art, 12f, ay, a, floor, (255 * (0.3f + 0.7f * e)).toInt()) }
            val tx = 22f + a + 24f * (1f - e); val tw = lw - 22f - a - 8f
            val lh2 = maxOf(17f, (look?.font?.height ?: 0) + 3f)
            lines.forEachIndexed { i, s ->
                say(c, s, tx, ay + a * 0.35f + i * lh2, if (i == 0) text else k.thin, if (i == 0) ink(0xFF000000) else ink(0xFF636567, dim = true), tw)
            }
        } else {
            val L0 = look
            val by0 = lh - 30f - maxOf(0f, (L0?.font?.height ?: 0) - 10f)
            val lh2 = maxOf(16f, (look?.font?.height ?: 0) + 3f)
            // tall screens: the live lyric line and the next songs fill the room under the title, the cover takes the rest
            val extraH = 0f
            val a = minOf(lw - 40f, (by0 - 8f - tb - 22f - 14f - 3 * lh2 - extraH) / 1.2f).coerceAtLeast(minOf(lw - 60f, (lh - tb) * 0.3f))
            val ay = tb + 22f
            artAt.set((lw - a) / 2, ay, (lw + a) / 2, ay + a); artTurn = -70f * (1f - e)
            k.rotateY(c, -70f * (1f - e), lw / 2, ay + a / 2) { k.reflected(c, art, (lw - a) / 2, ay, a, floor) }
            lines.forEachIndexed { i, s ->
                say(c, s, lw / 2, ay + a * 1.2f + 14f + i * lh2, if (i == 0) text else k.thin, if (i == 0) ink(0xFF000000) else ink(0xFF636567, dim = true), lw - 16f, center = true)
            }

        }
        val L = look
        val by = lh - 30f - maxOf(0f, (L?.font?.height ?: 0) - 10f)
        if (uptime() < volumeUntil) {
            val v = audio.getStreamVolume(AudioManager.STREAM_MUSIC) / maxOf(1, audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC)).toFloat()
            if (L != null) L.bar(c, L.volume, 24f, by, lw - 24f, 10f, v) else k.gloss(c, 24f, by, lw - 24f, 10f, v, false)
            k.speaker(c, 6f, by + 5f, ink(0xFF797979, dim = true))
        } else if (radio != null) {
            val live = "\u25CF LIVE" + (st.radioStatus?.let { "  $it" } ?: "")
            say(c, live, 10f, by + 8f, small, 0xFFC8281A.toInt(), lw - 20f)
        } else {
            val dur = st.durationMs.coerceAtLeast(0L)
            val pos = st.progressMs.toLong()
            val f = if (dur > 0) pos / dur.toFloat() else 0f
            if (L != null) L.bar(c, L.progress, 10f, by, lw - 10f, 10f, f) else k.gloss(c, 10f, by, lw - 10f, 10f, f, t.mode == NowMode.SCRUB)
            if (L != null && t.mode == NowMode.SCRUB) { fill.color = L.fg; val x = 10f + (lw - 20f) * f; c.drawRect(x - 1.5f, by - 3f, x + 1.5f, by + 13f, fill) }
            val tb2 = by + 22f + maxOf(0f, (L?.font?.height ?: 0) - 10f) / 2
            say(c, time(pos), 10f, tb2, small, ink(0xFF333333))
            val rem = "-" + time(dur - pos)
            val rw = L?.font?.width(rem) ?: small.measureText(rem)
            say(c, rem, lw - 10f - rw, tb2, small, ink(0xFF333333))
        }
    }

    /** Lyrics wrapped to the column: each lyric line's rows, where it starts and how tall it is. */
    private class LyricLayout(val key: Any, val blocks: List<List<String>>, val tops: FloatArray, val heights: FloatArray)
    private var lyricLayout: LyricLayout? = null
    /** the lyrics' scroll position glides from [lyricFrom] to [lyricTo], starting at [lyricAt] */
    private var lyricFrom = 0f
    private var lyricTo = 0f
    private var lyricAt = 0L
    private var lyricCur = -1
    private var lyricPrev = -1

    /** Lyrics for songs, the transcript for podcast episodes. */
    private fun cachedWords(t: com.ctify.player.data.Track) = if (Podcasts.isEpisode(t.id)) Podcasts.cachedTranscript(t.id) else LyricsRepository.cached(t)
    private suspend fun words(t: com.ctify.player.data.Track) = if (Podcasts.isEpisode(t.id)) Podcasts.transcript(t.id) else LyricsRepository.get(t)

    /** The chapter playing now (podcast or YouTube chapters), shown in place of the album. */
    private fun chapterNow(st: NowState): String? {
        val list = com.ctify.player.youtube.Chapters.current.value
        if (list.isEmpty() || st.station != null) return null
        return list.getOrNull(com.ctify.player.youtube.Chapters.indexAt(list, st.progressMs.toLong()))?.title
    }

    private fun drawLyrics(c: Canvas, t: NowPlaying, st: NowState) {
        val track = st.track ?: run { t.mode = NowMode.SCRUB; toast(uiText("No lyrics for radio")); return }
        if (lyricsFor != track.id) {
            lyricsFor = track.id
            lyrics = cachedWords(track)
            if (lyrics == null) scope.launch {
                val l = runCatching { words(track) }.getOrDefault(Lyrics.NONE)
                if (lyricsFor == track.id) { lyrics = l; invalidate() }
            }
        }
        val L = look
        // a style's lyrics keep its look and stay still; the iPod look glides
        val anim = L == null
        val top = tb + 22f; val bottom = lh - 6f
        var x0 = 8f; val x1 = lw - 8f
        if (lh >= lw * 0.9f) {
            // taller screens: the cover on the left, the lyrics beside it
            val size = minOf(lw * 0.36f, (bottom - top) * 0.6f)
            k.reflected(c, art(), 8f, top + (bottom - top - size * 1.3f) / 2, size, L?.bg ?: Pal.c(0xFFFFFFFF))
            x0 = 8f + size + 10f
        }
        val cx = (x0 + x1) / 2
        val aw = x1 - x0
        val l = lyrics ?: return center(c, uiText("Loading lyrics\u2026"), lw, lh / 2)
        val synced = l.synced
        val rows = synced?.map { it.text } ?: l.plain.orEmpty().lines()
        if (!l.found || rows.isEmpty()) { t.mode = NowMode.SCRUB; toast(uiText("No lyrics found")); return }
        val cur = synced?.let { Lrc.indexAt(it, st.progressMs.toLong()) } ?: -1
        val lineH = maxOf(15f, (L?.font?.height ?: 0) + 3f)
        val measure: (String) -> Float = { s -> L?.font?.width(s) ?: text.measureText(s) }
        val key = Triple(l, aw, L)
        val fresh = lyricLayout?.key != key
        val lay = lyricLayout?.takeIf { !fresh } ?: run {
            // room for the current line growing a little, so it still fits once it's bigger
            val blocks = rows.map { r -> if (r.isBlank()) listOf("") else wrapText(r, aw / 1.1f, measure) }
            val tops = FloatArray(blocks.size); val hs = FloatArray(blocks.size)
            var y = 0f
            blocks.forEachIndexed { i, b -> tops[i] = y; hs[i] = b.size * lineH; y += hs[i] + 5f }
            LyricLayout(key, blocks, tops, hs).also { lyricLayout = it }
        }
        val areaH = bottom - top
        val target = if (synced != null) { if (cur < 0) -areaH / 2 + lineH else lay.tops[cur] + lay.heights[cur] / 2 - areaH / 2 }
            else lay.tops[t.lyricTop.coerceIn(0, rows.size - 1)]
        val clock = uptime()
        if (fresh) { lyricFrom = target; lyricTo = target; lyricCur = cur; lyricPrev = -1; lyricAt = 0L }
        else if (target != lyricTo || cur != lyricCur) {
            // start the glide from wherever the text is now
            val p0 = if (anim) ease(((clock - lyricAt) / 400f).coerceIn(0f, 1f)) else 1f
            lyricFrom += (lyricTo - lyricFrom) * p0
            lyricTo = target; lyricAt = clock
            if (cur != lyricCur) { lyricPrev = lyricCur; lyricCur = cur }
        }
        val p = if (anim) progress(lyricAt, 400) else 1f
        val off = lyricFrom + (lyricTo - lyricFrom) * p
        val blue = L?.let { lk -> lk.theme.selStart.takeIf { Look.gap(it, lk.bg) > 0.25f } ?: lk.fg } ?: 0xFF2A69D3.toInt()
        c.save(); c.clipRect(x0 - 4f, top, x1 + 4f, bottom)
        lay.blocks.forEachIndexed { i, block ->
            val y = top + lay.tops[i] - off
            if (y + lay.heights[i] < top || y > bottom) return@forEachIndexed
            val col = when {
                synced == null -> ink(0xFF202020)
                i == cur -> blue
                i < cur -> ink(0xFFA3A7AD, dim = true)
                else -> L?.fg ?: Pal.c(0xFF4A4D52)
            }
            // the current line grows a little as it arrives, the one before shrinks back
            val sc = when { !anim -> 1f; i == cur -> 1f + 0.1f * p; i == lyricPrev -> 1f + 0.1f * (1f - p); else -> 1f }
            c.save(); c.scale(sc, sc, cx, y + lay.heights[i] / 2)
            block.forEachIndexed { r, s -> say(c, s, cx, y + r * lineH + lineH * 0.72f, text, col, aw * 2f, center = true) }
            c.restore()
        }
        c.restore()
        if (anim) {
            // soft edges where lines come and go
            fill.shader = LinearGradient(0f, top, 0f, top + 14f, Pal.c(0xFFFFFFFF), Pal.c(0xFFFFFFFF) and 0x00FFFFFF, Shader.TileMode.CLAMP); c.drawRect(x0 - 4f, top, x1 + 4f, top + 14f, fill)
            fill.shader = LinearGradient(0f, bottom - 14f, 0f, bottom, Pal.c(0xFFFFFFFF) and 0x00FFFFFF, Pal.c(0xFFFFFFFF), Shader.TileMode.CLAMP); c.drawRect(x0 - 4f, bottom - 14f, x1 + 4f, bottom, fill)
            fill.shader = null
        }
    }

    private fun drawKeys(c: Canvas, t: KeyTest) {
        small.color = Pal.c(0xFF333333)
        c.drawText(uiText("Press keys, swipe, scroll. Back exits."), 6f, tb + 13f, small)
        c.drawText(uiFormat("Profile: {0}", uiText(app.controls.profile.label)), 6f, tb + 25f, small)
        t.log.forEachIndexed { i, s ->
            val y = tb + 40f + i * 13f
            if (y > lh - 2) return
            small.color = if (i == 0) Pal.c(0xFF000000) else Pal.c(0xFF707070)
            c.drawText(TextUtils.ellipsize(s, small, lw - 12f, TextUtils.TruncateAt.END).toString(), 6f, y, small)
        }
    }

    private fun drawLearn(c: Canvas, t: LearnKeys) {
        val step = t.steps.getOrNull(t.step) ?: return
        small.color = Pal.c(0xFF333333)
        c.drawText(uiFormat("Step {0} of {1}", t.step + 1, t.steps.size), 8f, tb + 16f, small)
        text.color = Pal.c(0xFF000000)
        val p = uiText("Press the key for")
        c.drawText(p, (lw - text.measureText(p)) / 2, lh / 2 - 14f, text)
        val old = text.textSize; text.textSize = 18f; text.color = 0xFF2A69D3.toInt()
        c.drawText(uiText(step.second), (lw - text.measureText(uiText(step.second))) / 2, lh / 2 + 10f, text)
        text.textSize = old
        small.color = Pal.c(0xFF8A8A8A)
        val h = uiText("Hold any key to skip this one")
        c.drawText(h, (lw - small.measureText(h)) / 2, lh - 14f, small)
    }

    /** The iPod's letter strip: dark glass panel, highlighted key in the middle (after ipod-classic-js). */
    private fun drawKeyboard(c: Canvas, t: SearchScreen, w: Float) {
        val h = 34f; val l = 6f; val r = w - 6f
        val y = lh - h - 6f + (h + 12f) * (1f - progress(t.shownAt, 300))
        dst.set(l, y, r, y + h)
        fill.shader = LinearGradient(0f, y, 0f, y + h, intArrayOf(0xFFFFFFFF.toInt(), 0xFFA9A9A9.toInt(), 0xFF232323.toInt(), 0xFF181D1B.toInt()),
            floatArrayOf(0f, 0.1f, 0.5f, 0.9f), Shader.TileMode.CLAMP)
        c.drawRoundRect(dst, 7f, 7f, fill); fill.shader = null
        dst.set(l + 5f, y + 7f, r - 5f, y + h - 6f)
        fill.color = 0xFF0C0C0C.toInt(); c.drawRoundRect(dst, 4f, 4f, fill)
        val keys = SearchScreen.KEYS
        val cell = 20f
        val n = ((r - l - 10f) / cell).toInt() or 1
        val cx = (l + r) / 2
        for (j in -(n / 2)..(n / 2)) {
            val idx = t.key + j
            if (idx !in keys.indices) continue
            val kx = cx + j * cell
            if (j == 0) {
                dst.set(kx - cell / 2 + 1f, y + 8f, kx + cell / 2 - 1f, y + h - 7f)
                fill.shader = grad(dst.top, dst.bottom, 0xFF8AEBF7, 0xFF258AF9); c.drawRoundRect(dst, 4f, 4f, fill); fill.shader = null
            }
            text.color = 0xFFFFFFFF.toInt()
            c.drawText(keys[idx], kx - text.measureText(keys[idx]) / 2, y + h / 2 + 4.5f, text)
        }
    }

    // ---------- Rockbox themes ----------

    private val sysPaint = Paint().apply { isFilterBitmap = false }

    /** Rockbox's current_activity for %cs: 1 main menu, 2 Now Playing, 6 settings, 8 browsing music. */
    private fun activity(): Int = when {
        top is NowPlaying -> 2
        stack.size == 1 -> 1
        stack.any { it.title == uiText("Settings") } -> 6
        else -> 8
    }

    private fun fillSkinState() {
        val st = now
        val k = skinState
        val tr = st?.track
        k.title = tr?.title ?: st?.station?.name.orEmpty()
        k.artist = tr?.artist ?: if (st?.station != null) "Live radio" else ""
        k.album = st?.let { chapterNow(it) } ?: tr?.album ?: st?.radioStatus.orEmpty()
        k.fileName = k.title
        k.path = tr?.uri.orEmpty()
        k.codec = when {
            tr == null -> ""
            tr.uri.endsWith(".flac", true) -> "FLAC"
            tr.uri.endsWith(".mp3", true) -> "MP3"
            tr.uri.endsWith(".ogg", true) || tr.uri.endsWith(".opus", true) -> "Opus"
            else -> "AAC"
        }
        k.elapsedMs = st?.progressMs?.toLong() ?: 0L
        k.lengthMs = st?.durationMs?.coerceAtLeast(0L) ?: 0L
        k.status = when { st == null || (tr == null && st.station == null) -> 0; st.isPlaying -> 1; else -> 2 }
        val ui = PlayerHub.ui.value
        k.shuffle = ui.shuffle
        k.repeat = when (ui.repeatMode) { androidx.media3.common.Player.REPEAT_MODE_ALL -> 1; androidx.media3.common.Player.REPEAT_MODE_ONE -> 2; else -> 0 }
        k.volume = audio.getStreamVolume(AudioManager.STREAM_MUSIC)
        k.volumeMax = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
        k.volumeChangedAt = volumeUntil - 1500
        k.battery = battery; k.charging = charging; k.plugged = charging
        k.playlistPos = ui.currentIndex + 1; k.playlistSize = ui.queueIds.size
        if (nextQueueFor != ui.currentIndex) {
            nextQueueFor = ui.currentIndex
            val next = ui.queueIds.getOrNull(ui.currentIndex + 1)?.let { id -> app.app.repository.tracks.value.firstOrNull { it.id == id } }
            k.nextTitle = next?.title.orEmpty(); k.nextArtist = next?.artist.orEmpty(); k.nextAlbum = next?.album.orEmpty()
        }
        k.art = if (st?.track != null || st?.station != null) art() else null
        k.listTitle = top.title
        k.activity = activity()
        k.busy = stack.any { it is ListScreen && it.loading }
        k.is24h = android.text.format.DateFormat.is24HourFormat(app)
        k.radio = st?.station != null
    }

    private fun drawThemed(c: Canvas, t: Theme) {
        fitNow().let { f -> adaptive = f.mode == Styles.ADAPTIVE; fillScreen = f.mode == Styles.FILL; fillModes = f.fill; mirrorBack = f.mirror }
        busy = false
        val clock = uptime()
        // fit the theme's screen into ours below any camera cutout, keeping its shape
        var top0 = 0f
        if (android.os.Build.VERSION.SDK_INT >= 28) rootWindowInsets?.displayCutout?.boundingRects?.forEach { if (it.top <= 4) top0 = maxOf(top0, it.bottom.toFloat()) }
        ts = minOf(width / t.lcdW.toFloat(), (height - top0) / t.lcdH.toFloat())
        adapt = null
        // Fill Screen: as wide as the screen, the leftover height added inside the theme's frames
        // shortcut: only taller screens gain room; a screen wider than the theme still gets side bands
        gap = if (fillScreen) maxOf(0, (height / (width / t.lcdW.toFloat()) - t.lcdH).toInt()) else 0
        topPad = 0
        if (gap > 0) {
            ts = width / t.lcdW.toFloat()
            // fill from the very top: the bar stretches around the camera instead of leaving a band
            topPad = minOf(gap, kotlin.math.ceil(top0 / ts).toInt())
            top0 = 0f
        }
        cw = t.lcdW.toFloat(); ch = (t.lcdH + gap).toFloat(); fw = t.lcdW; fh = t.lcdH
        if (adaptive) {
            // the theme's pixel size as Original shows it, on a canvas the shape of the whole screen
            ts = minOf(width / t.lcdW.toFloat(), height / t.lcdH.toFloat())
            cw = width / ts; ch = height / ts; fw = cw.toInt(); fh = ch.toInt()
            adapt = com.keypod.rockbox.Adapt(t.lcdW, t.lcdH, fw, fh, kotlin.math.ceil(top0 / ts).toInt())
            top0 = 0f
        }
        listOfNotNull(sbsR, wpsR).forEach { it.adapt = adapt; it.mirror = mirrorBack }
        tx = (width - cw * ts) / 2
        ty = top0 + (height - top0 - ch * ts) / 2
        fill.shader = null; fill.color = t.bg
        c.drawRect(0f, 0f, width.toFloat(), height.toFloat(), fill)
        fillSkinState()
        c.save()
        c.translate(tx, ty); c.scale(ts, ts)
        c.clipRect(0f, 0f, cw, ch)
        val sl = slide
        val wps = wpsR
        val nowTop = top as? NowPlaying
        val p = if (sl != null) progress(sl.start, 300) else 1f
        if (sl != null && p >= 1f) slide = null
        val wpsMode = wps != null && nowTop != null && nowTop.mode != NowMode.LYRICS
        if (sl != null && p < 1f && wps != null && (sl.from is NowPlaying) != (top is NowPlaying)) {
            // Now Playing slides over the menus like a new screen
            val menu = if (top is NowPlaying) sl.from else top
            drawMenus(c, t, menu, null, 1f, clock)
            val x = cw * if (top is NowPlaying) 1f - p else p
            c.save(); c.translate(x, 0f)
            drawWps(c, t, wps, clock)
            c.restore()
        } else if (wpsMode) {
            drawWps(c, t, wps!!, clock)
            drawOverlay(c, t, nowTop!!, w = cw, h = ch)
        } else drawMenus(c, t, top, sl?.takeIf { p < 1f }, p, clock)
        flashMsg?.let { if (uptime() < flashUntil) drawThemedFlash(c, t, it) else flashMsg = null }
        c.restore()
        val next = minOf(sbsR?.nextFrame ?: Long.MAX_VALUE, if (wpsMode || (sl != null && wps != null)) wps!!.nextFrame else Long.MAX_VALUE, clock + 1000)
        if (busy || top is Custom && (top as Custom).animating) postInvalidateOnAnimation()
        else postInvalidateDelayed((next - clock).coerceIn(16, 1000))
    }

    private fun drawWps(c: Canvas, t: Theme, wps: SkinRenderer, clock: Long) =
        split(c, t, "wps", t.wps) { fc -> wps.render(fc, skinState, clock); t.lcdH / 6 until t.lcdH - 1 } // not in the status bar, so it lines up with the menus' bar

    /** The status-bar skin with the menu (or any other screen) in its UI viewport. */
    private fun drawMenus(c: Canvas, t: Theme, scr: Screen, sl: Slide?, p: Float, clock: Long) {
        val sbs = sbsR
        var font: SkinFont = t.uiFont
        var fg = t.fg; var bg = t.bg
        split(c, t, "sbs", t.sbs) { c ->
        var vp = sbs?.render(c, skinState, clock)
        if (vp != null && (vp.w < 60 || vp.h < 30)) {
            // a theme that hides Rockbox's list and draws its own menu pictures: those only fit
            // Rockbox's menus, so KeyPod's list takes the whole screen in the theme's colours
            vp = null
            fill.color = t.bg; c.drawRect(0f, 0f, fw.toFloat(), fh.toFloat(), fill)
            uiRect.set(0, 0, fw, fh)
            if (lumaGap(fg, bg) < 0.3f) fg = if (lumaGap(t.selText, bg) >= 0.3f) t.selText else if (luma(bg) < 0.5f) Color.WHITE else Color.BLACK
        } else if (vp != null) {
            sbs!!.placed(vp).round(uiRect)
            font = sbs!!.fontOf(vp); fg = vp.fg; bg = vp.bg
        } else {
            if (sbs == null) {
                fill.color = t.bg; c.drawRect(0f, 0f, fw.toFloat(), fh.toFloat(), fill)
                t.backdrop?.let { c.drawBitmap(it, 0f, 0f, sysPaint) }
            }
            val ui = t.uiViewport
            when {
                ui != null -> adapt?.place(ui[0], ui[1], ui[2], ui[3], true, true, android.graphics.RectF())?.round(uiRect) ?: uiRect.set(ui[0], ui[1], ui[0] + ui[2], ui[1] + ui[3])
                sbs == null && t.statusbar == "top" -> { drawStatusBar(c, t, 0f); uiRect.set(0, 8, fw, fh) }
                sbs == null && t.statusbar == "bottom" -> { drawStatusBar(c, t, fh - 8f); uiRect.set(0, 0, fw, fh - 8) }
                else -> uiRect.set(0, 0, fw, fh)
            }
        }
        // the list clears its area like any Rockbox viewport
        if (vp != null) sbs!!.clear(c, uiRect.left, uiRect.top, uiRect.width(), uiRect.height(), bg)
        (uiRect.top + 4)..(uiRect.bottom - 4) // Fill Screen's extra room goes to the menu
        }
        if (lastSplit.isNotEmpty()) uiRect.set(uiRect.left, stretched(uiRect.top), uiRect.right, stretched(uiRect.bottom))
        uiFont = font
        val w = uiRect.width().toFloat(); val h = uiRect.height().toFloat()
        c.save()
        c.clipRect(uiRect)
        c.translate(uiRect.left.toFloat(), uiRect.top.toFloat())
        if (sl != null && sl.flip) {
            // a style's hold-select menu just fades in over the list (and out again), no flip
            val q = if (sl.push) p else 1f - p
            drawThemedScreen(c, t, if (sl.push) sl.from else scr, w, h, font, fg, bg)
            c.saveLayerAlpha(0f, 0f, w, h, (255 * q).toInt()); drawThemedScreen(c, t, if (sl.push) scr else sl.from, w, h, font, fg, bg); c.restore()
        } else if (sl != null) {
            val dir = if (sl.push) -1f else 1f
            c.save(); c.translate(dir * w * p, 0f); drawThemedScreen(c, t, sl.from, w, h, font, fg, bg); c.restore()
            c.save(); c.translate(-dir * w * (1f - p), 0f); drawThemedScreen(c, t, scr, w, h, font, fg, bg); c.restore()
        } else drawThemedScreen(c, t, scr, w, h, font, fg, bg)
        c.restore()
    }

    /** Rockbox's built-in 8 px status bar, for themes without a status-bar skin. */
    private fun drawStatusBar(c: Canvas, t: Theme, y: Float) {
        fill.color = t.fg
        val bx = fw - 20f
        fill.style = Paint.Style.STROKE; fill.strokeWidth = 1f
        c.drawRect(bx + 0.5f, y + 1.5f, bx + 16.5f, y + 6.5f, fill)
        fill.style = Paint.Style.FILL
        c.drawRect(bx + 17f, y + 3f, bx + 18f, y + 5f, fill)
        c.drawRect(bx + 2f, y + 3f, bx + 2f + 13f * battery / 100f, y + 5f, fill)
        if (now?.isPlaying == true) {
            path.reset(); path.moveTo(2f, y + 1f); path.lineTo(7f, y + 4f); path.lineTo(2f, y + 7f); path.close(); c.drawPath(path, fill)
        }
    }

    private fun drawThemedScreen(c: Canvas, t: Theme, scr: Screen, w: Float, h: Float, font: SkinFont, fg: Int, bg: Int) {
        when (scr) {
            is ListScreen -> drawThemedList(c, t, scr, w, h, font, fg, bg)
            is NowPlaying -> drawThemedNow(c, t, scr, w, h, font, fg, bg)
            else -> {
                // Cover Flow, games, key screens: the iPod look, inside the theme's menu area
                val ow = lw; val oh = lh; val otb = tb
                lw = w; lh = h; tb = 0f
                drawScreen(c, scr)
                lw = ow; lh = oh; tb = otb
            }
        }
    }

    private fun themedRowH(t: Theme, font: SkinFont) = font.height + maxOf(0, t.separator)

    private fun drawThemedList(c: Canvas, t: Theme, l: ListScreen, w: Float, h: Float, font: SkinFont, fg: Int, bg: Int) {
        val rh = themedRowH(t, font).toFloat()
        var y0 = 0f
        if (t.sbs?.showsTitle != true) {
            // the list draws its own title unless the status-bar skin shows it (%Lt)
            font.draw(c, ellipsize(font, l.title, w), 0f, 0f, fg)
            y0 += rh
        }
        if (l is SearchScreen) {
            font.draw(c, ellipsize(font, uiText("Search: ") + l.query + "_", w, true), 0f, y0, fg)
            y0 += rh
        }
        val items = l.items
        val vis = maxOf(1, ((h - y0) / rh).toInt())
        if (l.sel < l.top) l.top = l.sel
        if (l.sel >= l.top + vis) l.top = l.sel - vis + 1
        l.top = l.top.coerceIn(0, maxOf(0, items.size - vis))
        val bar = items.size > vis && t.scrollbar != "off"
        val sbw = if (bar) t.scrollbarWidth.toFloat() else 0f
        val x0 = if (bar && t.scrollbar == "left") sbw + 1f else 0f
        val rw = w - sbw - (if (bar) 1f else 0f)
        val msg = when {
            l.error != null -> l.error!!
            l.loading && items.isEmpty() -> uiText("Loading\u2026")
            items.isEmpty() -> l.empty
            else -> null
        }
        if (msg != null) {
            val m = ellipsize(font, msg, w)
            font.draw(c, m, (w - font.width(m)) / 2, y0 + (h - y0 - font.height) / 2, fg)
        }
        val clock = uptime()
        var cursor = y0
        c.save(); c.clipRect(0f, y0, w, h)
        for (i in 0 until vis + 6) {
            val idx = l.top + i
            if (idx >= items.size || cursor >= h) break
            val it = items[idx]
            val grow = when {
                it.hideAt > 0 -> 1f - ease((clock - it.hideAt) / GROW_MS.toFloat())
                it.shownAt > 0 -> ease((clock - it.shownAt) / GROW_MS.toFloat())
                else -> 1f
            }
            if (grow < 1f) busy = true
            if (grow <= 0f) continue
            val y = cursor.also { cursor += rh * grow }
            if (grow < 1f) { c.save(); c.clipRect(0f, y, w, y + rh * grow); c.translate(0f, -rh * (1f - grow)) }
            val on = idx == l.sel
            var color = fg
            var x = x0 + if (it.child) 8f else 0f
            if (on) when (t.selector) {
                "pointer" -> {
                    fill.color = fg
                    path.reset(); path.moveTo(x + 1f, y + font.height * 0.25f); path.lineTo(x + 5f, y + font.height / 2f); path.lineTo(x + 1f, y + font.height * 0.75f); path.close()
                    c.drawPath(path, fill)
                }
                "bar (color)" -> { fill.color = t.selStart; c.drawRect(x0, y, x0 + rw, y + font.height, fill); color = t.selText }
                "bar (gradient)" -> {
                    fill.shader = LinearGradient(x0, 0f, x0 + rw, 0f, t.selStart, t.selEnd, Shader.TileMode.CLAMP)
                    c.drawRect(x0, y, x0 + rw, y + font.height, fill); fill.shader = null; color = t.selText
                }
                else -> { fill.color = fg; c.drawRect(x0, y, x0 + rw, y + font.height, fill); color = bg }
            }
            if (t.selector == "pointer") x += 8f
            var right = x0 + rw - (if (it.open != null) 8f else 2f)
            it.marks?.let { m -> val mw = font.width(m); font.draw(c, m, right - mw, y, color); right -= mw + 3f }
            val tw = font.width(it.label)
            c.save(); c.clipRect(x, y, right, y + font.height)
            if (on && tw > right - x) {
                // the highlighted row scrolls when it doesn't fit, as in Rockbox
                val gap = 30f
                val off = ((clock / 1000f) * 30f) % (tw + gap)
                font.draw(c, it.label, x - off, y, color); font.draw(c, it.label, x - off + tw + gap, y, color)
                busy = true
            } else font.draw(c, it.label, x, y, color)
            c.restore()
            it.open?.let { open ->
                val p = ease((clock - it.toggledAt) / GROW_MS.toFloat()); if (p < 1f) busy = true
                c.save(); c.rotate(90f * if (open) p else 1f - p, right + 4f, y + font.height / 2f)
                fill.color = color
                path.reset(); path.moveTo(right + 2f, y + font.height / 2f - 3f); path.lineTo(right + 6f, y + font.height / 2f); path.lineTo(right + 2f, y + font.height / 2f + 3f); path.close()
                c.drawPath(path, fill); c.restore()
            }
            if (t.separator > 0) { fill.color = t.separatorColor; c.drawRect(x0, y + font.height, x0 + rw, y + rh, fill) }
            if (grow < 1f) c.restore()
        }
        c.restore()
        if (bar) {
            val bx = if (t.scrollbar == "left") 0f else w - sbw
            val bh = h - y0
            fill.color = fg
            fill.style = Paint.Style.STROKE; fill.strokeWidth = 1f
            c.drawRect(bx + 0.5f, y0 + 0.5f, bx + sbw - 0.5f, h - 0.5f, fill)
            fill.style = Paint.Style.FILL
            val th = maxOf(4f, (bh - 2f) * vis / items.size)
            val tyy = y0 + 1f + (bh - 2f - th) * l.top / maxOf(1, items.size - vis)
            c.drawRect(bx + 1f, tyy, bx + sbw - 1f, tyy + th, fill)
        }
        if (l is SearchScreen && l.keyboard) drawThemedKeyboard(c, l, w, h, font, fg, bg)
    }

    private fun luma(c: Int) = (0.299f * Color.red(c) + 0.587f * Color.green(c) + 0.114f * Color.blue(c)) / 255f
    private fun lumaGap(a: Int, b: Int) = kotlin.math.abs(luma(a) - luma(b))

    private fun ellipsize(f: SkinFont, s: String, w: Float, keepEnd: Boolean = false): String {
        if (f.width(s) <= w) return s
        var t = s
        while (t.isNotEmpty() && f.width(if (keepEnd) "\u2026$t" else "$t\u2026") > w) t = if (keepEnd) t.drop(1) else t.dropLast(1)
        return if (keepEnd) "\u2026$t" else "$t\u2026"
    }

    /** The letter wheel in the theme's colours: one row of letters, the chosen one highlighted. */
    private fun drawThemedKeyboard(c: Canvas, l: SearchScreen, w: Float, h: Float, font: SkinFont, fg: Int, bg: Int) {
        val rh = font.height + 4f
        val y = h - rh + rh * (1f - progress(l.shownAt, 300))
        fill.color = bg; c.drawRect(0f, y, w, h, fill)
        fill.color = fg; c.drawRect(0f, y, w, y + 1f, fill)
        val keys = SearchScreen.KEYS
        val cell = font.width("W") + 6f
        val n = (w / cell).toInt() or 1
        for (j in -(n / 2)..(n / 2)) {
            val idx = l.key + j
            if (idx !in keys.indices) continue
            val kx = w / 2 + j * cell
            var col = fg
            if (j == 0) { fill.color = fg; c.drawRect(kx - cell / 2, y + 2f, kx + cell / 2, y + rh, fill); col = bg }
            font.draw(c, keys[idx], kx - font.width(keys[idx]) / 2, y + 3f, col)
        }
    }

    /** Now Playing for themes without a Now Playing skin (and lyrics for all themes). */
    private fun drawThemedNow(c: Canvas, t: Theme, n: NowPlaying, w: Float, h: Float, font: SkinFont, fg: Int, bg: Int) {
        val st = now
        if (st == null || st.track == null && st.station == null) {
            val m = uiText("Nothing playing"); font.draw(c, m, (w - font.width(m)) / 2, (h - font.height) / 2, fg); return
        }
        val rh = font.height.toFloat()
        if (n.mode == NowMode.LYRICS) {
            val track = st.track
            val l = track?.let { tr -> if (lyricsFor == tr.id) lyrics else { lyricsFor = tr.id; lyrics = cachedWords(tr); if (lyrics == null) scope.launch { val x = runCatching { words(tr) }.getOrDefault(Lyrics.NONE); if (lyricsFor == tr.id) { lyrics = x; invalidate() } }; lyrics } }
            val rows = when {
                track == null -> { n.mode = NowMode.SCRUB; flash(uiText("No lyrics for radio")); return }
                l == null -> listOf(uiText("Loading lyrics\u2026"))
                !l.found -> { n.mode = NowMode.SCRUB; flash(uiText("No lyrics found")); return }
                else -> l.synced?.map { it.text } ?: l.plain.orEmpty().lines()
            }
            val cur = l?.synced?.let { Lrc.indexAt(it, st.progressMs.toLong()) } ?: -1
            // the theme's font and colours, long lines wrapped, nothing animated
            val blocks = rows.map { r -> wrapText(r, w - 4f) { font.width(it) } }
            val flat = blocks.flatMapIndexed { i, b -> b.map { i to it } }
            val visible = maxOf(1, (h / rh).toInt())
            val curRow = flat.indexOfFirst { it.first == cur }
            val first = if (cur >= 0 && curRow >= 0) (curRow + blocks[cur].size / 2 - visible / 2).coerceAtLeast(0)
                else flat.indexOfFirst { it.first >= n.lyricTop }.coerceAtLeast(0).coerceAtMost(maxOf(0, flat.size - visible))
            for (i in 0 until visible) {
                val (idx, e) = flat.getOrNull(first + i) ?: break
                val y = i * rh
                if (idx == cur) { fill.color = fg; c.drawRect(0f, y, w, y + rh, fill) }
                font.draw(c, e, (w - font.width(e)) / 2, y, if (idx == cur) bg else fg)
            }
            return
        }
        val lines = listOfNotNull(skinState.title, skinState.artist, skinState.album.ifEmpty { null })
        lines.forEachIndexed { i, s -> font.draw(c, ellipsize(font, s, w), 0f, i * rh, fg) }
        val by = h - rh * 2
        val frac = if (skinState.lengthMs > 0) skinState.elapsedMs / skinState.lengthMs.toFloat() else 0f
        fill.color = fg; fill.style = Paint.Style.STROKE; fill.strokeWidth = 1f
        c.drawRect(0.5f, by + 0.5f, w - 0.5f, by + 6.5f, fill); fill.style = Paint.Style.FILL
        c.drawRect(1f, by + 1f, 1f + (w - 2f) * frac.coerceIn(0f, 1f), by + 6f, fill)
        font.draw(c, time(skinState.elapsedMs), 0f, by + 8f, fg)
        val rem = "-" + time(skinState.lengthMs - skinState.elapsedMs)
        font.draw(c, rem, w - font.width(rem), by + 8f, fg)
        drawOverlay(c, t, n, w, h)
    }

    /** Volume and seek feedback over a Now Playing skin, in the theme's colours. */
    private fun drawOverlay(c: Canvas, t: Theme, n: NowPlaying, w: Float = t.lcdW.toFloat(), h: Float = t.lcdH.toFloat()) {
        val vol = uptime() < volumeUntil
        if (!vol && n.mode != NowMode.SCRUB) return
        val font = t.uiFont
        val label = if (vol) uiText("Volume") else uiText("Seek")
        val frac = if (vol) skinState.volume / maxOf(1, skinState.volumeMax).toFloat() else if (skinState.lengthMs > 0) skinState.elapsedMs / skinState.lengthMs.toFloat() else 0f
        val bh = font.height + 12f
        val y = h - bh - 4f
        fill.color = t.bg; c.drawRect(4f, y, w - 4f, y + bh, fill)
        fill.color = t.fg; fill.style = Paint.Style.STROKE; fill.strokeWidth = 1f
        c.drawRect(4.5f, y + 0.5f, w - 4.5f, y + bh - 0.5f, fill)
        val lx = 8f + font.width(label) + 6f
        c.drawRect(lx + 0.5f, y + bh / 2 - 3.5f, w - 8.5f, y + bh / 2 + 3.5f, fill)
        fill.style = Paint.Style.FILL
        c.drawRect(lx + 1f, y + bh / 2 - 3f, lx + 1f + (w - 9f - lx - 1f) * frac.coerceIn(0f, 1f), y + bh / 2 + 3f, fill)
        font.draw(c, label, 8f, y + 6f, t.fg)
        if (vol) postInvalidateDelayed(1600)
    }

    private fun drawThemedFlash(c: Canvas, t: Theme, msg: String) {
        val font = t.uiFont
        val e = progress(flashAt, 220)
        val m = ellipsize(font, msg, cw - 24f)
        val w = font.width(m) + 16f; val h = font.height + 10f
        val l = (cw - w) / 2; val y = (ch - h) / 2 + 10f * (1f - e)
        fill.color = t.bg; c.drawRect(l, y, l + w, y + h, fill)
        fill.color = t.fg; fill.style = Paint.Style.STROKE; fill.strokeWidth = 1f
        c.drawRect(l + 0.5f, y + 0.5f, l + w - 0.5f, y + h - 0.5f, fill); fill.style = Paint.Style.FILL
        font.draw(c, m, l + 8f, y + 5f, t.fg)
    }

    private fun tapThemed(sx: Float, sy: Float) {
        val t = theme ?: return
        val x = (sx - tx) / ts; val y = (sy - ty) / ts
        val scr = top
        if (scr is NowPlaying) return act(Act.PLAY)
        if (y < uiRect.top) return act(Act.BACK)
        if (scr is ListScreen && uiRect.contains(x.toInt(), y.toInt())) {
            val font = uiFont ?: t.uiFont
            val rh = themedRowH(t, font)
            var y0 = if (theme?.sbs?.showsTitle == true) 0 else rh
            if (scr is SearchScreen) y0 += rh
            val ly = y - uiRect.top - y0
            if (ly < 0) return
            val i = scr.top + (ly / rh).toInt()
            if (i < scr.items.size) { scr.sel = i; act(Act.SELECT) }
        } else if (scr is Custom) act(Act.SELECT)
    }


    /** Player Options: a compact panel of the player's settings at the bottom, over the live player. */
    private fun drawOptions(c: Canvas) {
        val o = top as? PlayerOptions ?: return
        val rows = o.rows()
        o.sel = o.sel.coerceIn(0, maxOf(0, rows.size - 1))
        c.save(); c.scale(s, s)
        val rh = 15f
        val h = rows.size * rh + 8f
        val y0 = lh - h
        fill.shader = null; fill.color = 0xD0101418.toInt()
        c.drawRect(0f, y0, lw, lh, fill)
        rows.forEachIndexed { i, it ->
            val y = y0 + 4f + i * rh
            if (i == o.sel) { fill.color = 0xFF2A7BD8.toInt(); c.drawRect(0f, y, lw, y + rh, fill) }
            small.color = 0xFFFFFFFF.toInt()
            c.drawText(k.ellipsize((if (it.child) "    " else "") + it.label, small, lw - 12f), 6f, y + rh - 4f, small)
        }
        c.restore()
    }

    private fun drawFlash(c: Canvas, msg: String) {
        val w = minOf(lw - 20f, text.measureText(msg) + 24f)
        val e = progress(flashAt, 220) * (1f - ((uptime() - (flashUntil - 300)) / 300f).coerceIn(0f, 1f))
        if (e < 1f) postInvalidateOnAnimation()
        val l = (lw - w) / 2; val y = lh / 2 - 16f + 14f * (1f - e)
        dst.set(l, y, l + w, y + 32f)
        fill.color = 0xE0303438.toInt(); fill.alpha = (0xE0 * e).toInt(); c.drawRoundRect(dst, 6f, 6f, fill); fill.alpha = 255
        text.color = 0xFFFFFFFF.toInt(); text.alpha = (255 * e).toInt()
        val m = TextUtils.ellipsize(msg, text, w - 16f, TextUtils.TruncateAt.END).toString()
        c.drawText(m, (lw - text.measureText(m)) / 2, y + 20.5f, text)
    }
}
