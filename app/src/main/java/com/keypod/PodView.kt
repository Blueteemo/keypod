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
            invalidate()
        }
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


    private val now: NowState? get() = PlayerHub.playback.value

    /** A menu change in progress: the old screen slides out while the new one slides in. */
    private class Slide(val from: Screen, val push: Boolean, val start: Long)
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
        if (stack.isNotEmpty()) slide = Slide(top, true, uptime())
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
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                scr.error = e.message?.take(80) ?: "Couldn't load"
            }
            scr.loading = false
            invalidate()
        }
    }

    fun refreshAll() = stack.forEach { if (it is ListScreen && it !is SearchScreen) load(it) }

    fun back() {
        if (stack.size > 1) {
            slide = Slide(stack.removeAt(stack.size - 1), false, uptime())
            (top as? ListScreen)?.let { if (it !is SearchScreen) load(it) }
            invalidate()
        } else app.moveTaskToBack(true)
    }

    fun flash(msg: String) { flashMsg = msg; flashAt = uptime(); flashUntil = flashAt + 1600; invalidate(); postInvalidateDelayed(1700) }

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
        when (val t = top) {
            is SearchScreen if t.keyboard -> keyboard(t, a)
            is ListScreen -> when (a) {
                Act.UP -> move(t, -1)
                Act.DOWN -> move(t, 1)
                Act.SELECT, Act.RIGHT -> select(t)
                Act.BACK, Act.LEFT -> back()
                Act.PLAY -> PlayerHub.togglePlay()
                Act.NEXT -> PlayerHub.next()
                Act.PREV -> PlayerHub.previous()
            }
            is NowPlaying -> when (a) {
                Act.UP, Act.DOWN -> wheelNow(t, if (a == Act.DOWN) 1 else -1)
                Act.SELECT -> { t.mode = NowMode.entries[(t.mode.ordinal + 1) % NowMode.entries.size]; t.lyricTop = 0; app.tick() }
                Act.BACK -> if (t.mode != NowMode.VOLUME) t.mode = NowMode.VOLUME else back()
                Act.PLAY -> PlayerHub.togglePlay()
                Act.NEXT, Act.RIGHT -> PlayerHub.next()
                Act.PREV, Act.LEFT -> PlayerHub.previous()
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
        }
    }

    private fun select(t: ListScreen) {
        if (t is SearchScreen && t.query.toString() != t.ran) return runSearch(t, 0)
        if (t.error != null) return load(t)
        t.items.getOrNull(t.sel)?.onSelect?.invoke()
    }

    fun longSelect() {
        when (val t = top) {
            is ListScreen -> t.items.getOrNull(t.sel)?.onLong?.invoke()
            is NowPlaying -> app.menus.nowActions()
            else -> {}
        }
    }

    /** Letters: type into search, else jump to the first row with that letter. */
    fun letter(c: Char): Boolean {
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

    private fun runSearch(t: SearchScreen, wait: Long) {
        searchJob?.cancel()
        val q = t.query.toString().trim()
        if (q.isEmpty()) { t.items = emptyList(); t.ran = ""; t.loading = false; t.error = null; return }
        searchJob = scope.launch {
            delay(wait)
            t.loading = true; t.error = null; invalidate()
            try {
                val rows = withContext(Dispatchers.IO) { t.run(q) }
                t.items = if (app.controls.profile == Profile.KEYPAD) listOf(Item("Edit Search\u2026", arrow = false, preview = Preview.SEARCH) { t.keyboard = true }) + rows else rows
                t.ran = t.query.toString(); t.sel = 0; t.top = 0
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
            app.controls.learned = t.learned.toMap()
            back()
            flash("Keys saved")
        }
        invalidate()
    }

    private fun move(t: ListScreen, d: Int) {
        val n = (t.sel + d).coerceIn(0, maxOf(0, t.items.size - 1))
        if (n != t.sel) { t.sel = n; app.tick() }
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
            NowMode.VOLUME -> {
                audio.adjustStreamVolume(AudioManager.STREAM_MUSIC, if (d > 0) AudioManager.ADJUST_RAISE else AudioManager.ADJUST_LOWER, 0)
                volumeUntil = uptime() + 1500
                postInvalidateDelayed(1600)
            }
        }
    }

    private fun wheel(n: Int) {
        val m = if (app.controls.invert) -n else n
        repeat(abs(m)) { act(if (m > 0) Act.DOWN else Act.UP) }
    }

    private var scrollAcc = 0f

    override fun onGenericMotionEvent(e: MotionEvent): Boolean {
        if (e.action == MotionEvent.ACTION_SCROLL) {
            val v = e.getAxisValue(MotionEvent.AXIS_VSCROLL)
            if (top is KeyTest) { log("scroll v=%.2f src=0x%x dev=%s".format(v, e.source, e.device?.name)); return true }
            // scroll notches count toward clicks at the chosen sensitivity
            scrollAcc -= v / app.controls.speed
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
                    else if (app.controls.circular) wheel(circle.feed(e.x, e.y))
                    else wheel(ticker.feed(lastY - e.y))
                    lastY = e.y
                }
            }
            MotionEvent.ACTION_UP -> if (!moved) tap(e.x / s, e.y / s)
        }
        return true
    }

    private fun tap(x: Float, y: Float) {
        if (theme != null) return tapThemed(x * s, y * s)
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

    private fun listTop(t: ListScreen) = if (t is SearchScreen) tb + rowH(null) else tb
    /** two-line rows with a thumbnail when any row has a second line or art (as ipod-classic-js) */
    private fun tall(t: ListScreen?) = t != null && t.items.any { it.sub != null || it.cover != null }
    private fun rowH(t: ListScreen?): Float {
        val base = if (tall(t)) 34f else 22f
        val area = lh - (t?.let { listTop(it) } ?: tb)
        return area / maxOf(3, (area / base).toInt())
    }
    private fun listW() = if (lw >= lh * 1.2f) lw / 2 else lw * 0.55f

    override fun onDraw(c: Canvas) {
        theme?.let { return drawThemed(c, it) }
        c.save()
        c.scale(s, s)
        busy = false
        val sl = slide
        if (sl != null) {
            // both screens move together, 0.3 s like ipod-classic-js; the split main menu goes as one piece
            val p = progress(sl.start, 300)
            if (p >= 1f) { slide = null; drawScreen(c, top) } else {
                val dir = if (sl.push) -1f else 1f
                c.save(); c.clipRect(0f, tb, lw, lh)
                c.save(); c.translate(dir * lw * p, 0f); drawScreen(c, sl.from); c.restore()
                c.save(); c.translate(-dir * lw * (1f - p), 0f); drawScreen(c, top); c.restore()
                c.restore()
            }
        } else drawScreen(c, top)
        drawTitle(c)
        flashMsg?.let { if (uptime() < flashUntil) drawFlash(c, it) else flashMsg = null }
        c.restore()
        val t = top
        when {
            busy || t is Custom && t.animating -> postInvalidateOnAnimation()
            t is NowPlaying && now?.isPlaying == true -> postInvalidateDelayed(400)
            // the main menu's Ken Burns slideshow pans slowly
            t is ListScreen && stack.size == 1 && isSplit(lw, lh) -> postInvalidateDelayed(66)
        }
    }

    private fun drawScreen(c: Canvas, scr: Screen) {
        fill.shader = null; fill.color = 0xFFFFFFFF.toInt()
        c.drawRect(0f, tb, lw, lh, fill)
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
        k.header(c, lw, tb, top.title, playing, battery, charging, barL, barR)
    }

    private fun center(c: Canvas, msg: String, w: Float, y: Float) {
        text.color = 0xFF8A8A8A.toInt()
        val e = TextUtils.ellipsize(msg, text, w - 16f, TextUtils.TruncateAt.END).toString()
        c.drawText(e, (w - text.measureText(e)) / 2, y, text)
    }

    /** ▸ that turns into ▾ as its group opens (and back), like a Finder disclosure triangle */
    private fun drawDisclosure(c: Canvas, cx: Float, cy: Float, open: Boolean, at: Long, clock: Long, on: Boolean) {
        val p = ease((clock - at) / GROW_MS.toFloat())
        if (p < 1f) busy = true
        val deg = 90f * if (open) p else 1f - p
        c.save(); c.rotate(deg, cx, cy)
        fill.color = if (on) 0xFFFFFFFF.toInt() else 0xFF6E7681.toInt()
        val tri = android.graphics.Path().apply { moveTo(cx - 3f, cy - 5f); lineTo(cx + 4f, cy); lineTo(cx - 3f, cy + 5f); close() }
        c.drawPath(tri, fill)
        c.restore()
    }

    private fun drawList(c: Canvas, t: ListScreen, w: Float) {
        val y0 = listTop(t)
        if (t is SearchScreen) {
            fill.color = 0xFFF2F4F7.toInt(); c.drawRect(0f, tb, w, y0, fill)
            line.color = 0xFFB8BEC6.toInt(); c.drawLine(0f, y0 - 0.5f, w, y0 - 0.5f, line)
            text.color = 0xFF000000.toInt()
            val q = TextUtils.ellipsize(t.query.toString() + "\u258F", text, w - 30f, TextUtils.TruncateAt.START).toString()
            small.color = 0xFF2A69D3.toInt(); c.drawText("\u2315", 6f, y0 - rowH(null) / 2 + 4f, small)
            c.drawText(q, 20f, y0 - rowH(null) / 2 + 4.5f, text)
        }
        val items = t.items
        val rh = rowH(t); val vis = ((lh - y0) / rh + 0.01f).toInt()
        val tallRows = tall(t)
        if (t.sel < t.top) t.top = t.sel
        if (t.sel >= t.top + vis) t.top = t.sel - vis + 1
        t.top = t.top.coerceIn(0, maxOf(0, items.size - vis))
        val bar = items.size > vis
        val rw = if (bar) w - 8f else w
        val mid = y0 + (lh - y0) / 2
        when {
            t.error != null -> { center(c, t.error!!, w, mid - 6f); small.color = 0xFF8A8A8A.toInt(); c.drawText("Select to try again", (w - small.measureText("Select to try again")) / 2, mid + 12f, small) }
            t.loading && items.isEmpty() -> center(c, "Loading\u2026", w, mid)
            items.isEmpty() -> center(c, t.empty, w, mid)
        }
        val playingId = now?.track?.id
        val clock = uptime()
        var cursor = y0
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
            if (grow < 1f) { c.save(); c.clipRect(0f, y, w, y + rh * grow); c.translate(0f, -rh * (1f - grow)) }
            val on = idx == t.sel
            if (on) {
                fill.shader = grad(y, y + rh, 0xFF3CB8FF, 0xFF347AB5)
                c.drawRect(0f, y, rw, y + rh, fill)
                fill.shader = null
            }
            var x = if (it.child) 16f else 6f
            if (tallRows) {
                val th = rh - 4f
                if (it.cover != null || it.audio != null) {
                    k.art(c, Art.get(app, it.cover, it.audio, 96) { invalidate() }, 2f, y + 2f, 2f + th, y + 2f + th)
                    x += th + 1f
                }
            }
            val right = rw - (if (on && it.arrow) 18f else if (it.trackId != null && it.trackId == playingId) 20f else 8f)
            text.color = if (on) 0xFFFFFFFF.toInt() else 0xFF000000.toInt()
            if (tallRows && it.sub != null) {
                c.drawText(k.ellipsize(it.label, text, right - x), x, y + rh / 2 - 1.5f, text)
                k.thin.color = if (on) 0xFFE6F2FF.toInt() else 0xFF646464.toInt()
                c.drawText(k.ellipsize(it.sub, k.thin, right - x), x, y + rh / 2 + 10.5f, k.thin)
            } else c.drawText(k.ellipsize(it.label, text, right - x), x, y + rh / 2 + 4.5f, text)
            if (on && it.arrow) {
                // the iPod classic shows the arrow only on the highlighted row
                line.color = 0xFFFFFFFF.toInt(); line.strokeWidth = 2f
                val cx = rw - 9f; val cy = y + rh / 2
                c.drawLine(cx - 3f, cy - 4f, cx + 1f, cy, line); c.drawLine(cx + 1f, cy, cx - 3f, cy + 4f, line)
                line.strokeWidth = 1f
            } else if (it.trackId != null && it.trackId == playingId) {
                k.speaker(c, rw - 17f, y + rh / 2, if (on) 0xFFFFFFFF.toInt() else 0xFF797979.toInt())
            }
            it.open?.let { open -> drawDisclosure(c, rw - 10f, y + rh / 2, open, it.toggledAt, clock, on) }
            if (it.child && !on) { line.color = 0xFFE2E5E9.toInt(); c.drawLine(16f, y + rh - 0.5f, rw, y + rh - 0.5f, line) }
            if (grow < 1f) c.restore()
        }
        c.restore()
        if (t is SearchScreen && t.keyboard) drawKeyboard(c, t, w)
        if (t.loading && items.isNotEmpty()) { small.color = 0xFF8A8A8A.toInt(); c.drawText("\u2026", w - 18f, y0 - 6f, small) }
        if (bar) {
            val x = w - 8f; val h = lh - y0
            fill.color = 0xFFEDEDED.toInt(); c.drawRect(x, y0, w, lh, fill)
            line.color = 0xFF9A9A9A.toInt(); c.drawLine(x + 0.5f, y0, x + 0.5f, lh, line)
            val th = maxOf(12f, h * vis / items.size)
            val ty = y0 + (h - th) * t.top / maxOf(1, items.size - vis)
            fill.shader = LinearGradient(x, 0f, w, 0f, 0xFF3CB8FF.toInt(), 0xFF347AB5.toInt(), Shader.TileMode.CLAMP)
            c.drawRect(x + 1.5f, ty + 1f, w - 1f, ty + th - 1f, fill)
            fill.shader = null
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
                fill.shader = grad(tb, lh, 0xFFFFFFFF, 0xFFE4E6EA); c.drawRect(x, tb, lw, lh, fill); fill.shader = null
                k.reflected(c, art(), x + (w - a) / 2, tb + 14f, a, 0xFFF3F4F6.toInt())
                val st = now!!
                val l1 = st.track?.title ?: st.station?.name.orEmpty()
                val l2 = st.track?.artist ?: "Live radio"
                text.color = 0xFF000000.toInt(); val e1 = k.ellipsize(l1, text, w - 12f)
                c.drawText(e1, x + (w - text.measureText(e1)) / 2, tb + 14f + a * 1.25f + 14f, text)
                k.thin.color = 0xFF636567.toInt(); val e2 = k.ellipsize(l2, k.thin, w - 12f)
                c.drawText(e2, x + (w - k.thin.measureText(e2)) / 2, tb + 14f + a * 1.25f + 28f, k.thin)
            }
            else -> {
                fill.shader = grad(tb, lh, 0xFFB1B5C0, 0xFF686E7A); c.drawRect(x, tb, lw, lh, fill); fill.shader = null
                val (glyph, label) = when (preview) {
                    Preview.SETTINGS -> "\u2699" to "Settings"
                    Preview.RADIO -> "\u25C9" to "Live Radio"
                    Preview.GAMES -> "\u25A6" to "Games"
                    else -> "\u2315" to "Search"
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
        if (st == null || st.track == null && st.station == null) { center(c, "Nothing playing", lw, lh / 2); return }
        val radio = st.station
        val lines = if (radio != null) listOf(radio.name, st.track?.title ?: st.radioStatus.orEmpty(), st.track?.artist.orEmpty())
        else listOf(st.track!!.title, st.track.artist, st.track.album)
        small.color = 0xFF333333.toInt()
        val ui = PlayerHub.ui.value
        val count = if (radio != null) "Live radio" else if (ui.queueIds.isNotEmpty()) "${ui.currentIndex + 1} of ${ui.queueIds.size}" else ""
        c.drawText(count, 8f, tb + 14f, small)
        if (t.mode == NowMode.LYRICS) return drawLyrics(c, t, st)
        val art = art()
        if (t.shownAt == 0L) t.shownAt = uptime()
        // the cover swings into its tilt and the text slides in, as the iPod opens Now Playing
        val e = progress(t.shownAt, 550)
        val ui2 = PlayerHub.ui.value
        val status = (if (ui2.shuffle) "\u21C4 " else "") + when (ui2.repeatMode) { 1 -> "\u21BA1"; 2 -> "\u21BA"; else -> "" }
        if (status.isNotBlank()) { small.color = 0xFF555555.toInt(); c.drawText(status, lw - 8f - small.measureText(status), tb + 14f, small) }
        if (isSplit(lw, lh)) {
            // art turned 35° towards the text with its reflection, as on the iPod classic
            val a = minOf(lh * 0.48f, lw * 0.4f)
            val ay = tb + 24f
            k.rotateY(c, 25f * e - 60f * (1f - e), 12f + a / 2, ay + a / 2) { k.reflected(c, art, 12f, ay, a, 0xFFFFFFFF.toInt(), (255 * (0.3f + 0.7f * e)).toInt()) }
            val tx = 22f + a + 24f * (1f - e); val tw = lw - 22f - a - 8f
            lines.forEachIndexed { i, s ->
                val p = if (i == 0) text else k.thin
                p.color = if (i == 0) 0xFF000000.toInt() else 0xFF636567.toInt()
                c.drawText(k.ellipsize(s, p, tw), tx, ay + a * 0.35f + i * 17f, p)
            }
        } else {
            val a = minOf(lw - 60f, (lh - tb) * 0.46f)
            val ay = tb + 22f
            k.rotateY(c, -70f * (1f - e), lw / 2, ay + a / 2) { k.reflected(c, art, (lw - a) / 2, ay, a, 0xFFFFFFFF.toInt()) }
            lines.forEachIndexed { i, s ->
                val p = if (i == 0) text else k.thin
                p.color = if (i == 0) 0xFF000000.toInt() else 0xFF636567.toInt()
                val e = k.ellipsize(s, p, lw - 16f)
                c.drawText(e, (lw - p.measureText(e)) / 2, ay + a * 1.2f + 14f + i * 16f, p)
            }
        }
        val by = lh - 30f
        small.color = 0xFF333333.toInt()
        if (uptime() < volumeUntil) {
            val v = audio.getStreamVolume(AudioManager.STREAM_MUSIC) / maxOf(1, audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC)).toFloat()
            k.gloss(c, 24f, by, lw - 24f, 10f, v, false)
            k.speaker(c, 6f, by + 5f, 0xFF797979.toInt())
        } else if (radio != null) {
            val live = "\u25CF LIVE" + (st.radioStatus?.let { "  $it" } ?: "")
            small.color = 0xFFC8281A.toInt(); c.drawText(live, 10f, by + 8f, small)
        } else {
            val dur = st.durationMs.coerceAtLeast(0L)
            val pos = st.progressMs.toLong()
            k.gloss(c, 10f, by, lw - 10f, 10f, if (dur > 0) pos / dur.toFloat() else 0f, t.mode == NowMode.SCRUB)
            c.drawText(time(pos), 10f, by + 22f, small)
            val rem = "-" + time(dur - pos)
            c.drawText(rem, lw - 10f - small.measureText(rem), by + 22f, small)
        }
    }

    private fun drawLyrics(c: Canvas, t: NowPlaying, st: NowState) {
        val track = st.track ?: return center(c, "No lyrics for radio", lw, lh / 2)
        if (lyricsFor != track.id) {
            lyricsFor = track.id
            lyrics = LyricsRepository.cached(track)
            if (lyrics == null) scope.launch {
                val l = runCatching { LyricsRepository.get(track) }.getOrDefault(Lyrics.NONE)
                if (lyricsFor == track.id) { lyrics = l; invalidate() }
            }
        }
        val l = lyrics ?: return center(c, "Loading lyrics\u2026", lw, lh / 2)
        if (!l.found) return center(c, "No lyrics found", lw, lh / 2)
        val synced = l.synced
        val rows = synced?.map { it.text } ?: l.plain.orEmpty().lines()
        val cur = synced?.let { Lrc.indexAt(it, st.progressMs.toLong()) } ?: -1
        val lineH = 17f
        val visible = ((lh - tb - 26f) / lineH).toInt()
        val first = if (synced != null) (cur - visible / 2).coerceAtLeast(0) else t.lyricTop.coerceAtMost(maxOf(0, rows.size - visible))
        for (i in 0 until visible) {
            val idx = first + i
            if (idx >= rows.size) break
            text.color = if (idx == cur) 0xFF2A69D3.toInt() else if (synced != null) 0xFF707070.toInt() else 0xFF202020.toInt()
            val e = TextUtils.ellipsize(rows[idx], text, lw - 16f, TextUtils.TruncateAt.END).toString()
            c.drawText(e, (lw - text.measureText(e)) / 2, tb + 34f + i * lineH, text)
        }
    }

    private fun drawKeys(c: Canvas, t: KeyTest) {
        small.color = 0xFF333333.toInt()
        c.drawText("Press keys, swipe, scroll. Back exits.", 6f, tb + 13f, small)
        c.drawText("Profile: ${app.controls.profile.label}", 6f, tb + 25f, small)
        t.log.forEachIndexed { i, s ->
            val y = tb + 40f + i * 13f
            if (y > lh - 2) return
            small.color = if (i == 0) 0xFF000000.toInt() else 0xFF707070.toInt()
            c.drawText(TextUtils.ellipsize(s, small, lw - 12f, TextUtils.TruncateAt.END).toString(), 6f, y, small)
        }
    }

    private fun drawLearn(c: Canvas, t: LearnKeys) {
        val step = t.steps.getOrNull(t.step) ?: return
        small.color = 0xFF333333.toInt()
        c.drawText("Step ${t.step + 1} of ${t.steps.size}", 8f, tb + 16f, small)
        text.color = 0xFF000000.toInt()
        val p = "Press the key for"
        c.drawText(p, (lw - text.measureText(p)) / 2, lh / 2 - 14f, text)
        val old = text.textSize; text.textSize = 18f; text.color = 0xFF2A69D3.toInt()
        c.drawText(step.second, (lw - text.measureText(step.second)) / 2, lh / 2 + 10f, text)
        text.textSize = old
        small.color = 0xFF8A8A8A.toInt()
        val h = "Hold any key to skip this one"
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
        stack.any { it.title == "Settings" } -> 6
        else -> 8
    }

    private fun fillSkinState() {
        val st = now
        val k = skinState
        val tr = st?.track
        k.title = tr?.title ?: st?.station?.name.orEmpty()
        k.artist = tr?.artist ?: if (st?.station != null) "Live radio" else ""
        k.album = tr?.album ?: st?.radioStatus.orEmpty()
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
        busy = false
        val clock = uptime()
        // fit the theme's screen into ours below any camera cutout, keeping its shape
        var top0 = 0f
        if (android.os.Build.VERSION.SDK_INT >= 28) rootWindowInsets?.displayCutout?.boundingRects?.forEach { if (it.top <= 4) top0 = maxOf(top0, it.bottom.toFloat()) }
        ts = minOf(width / t.lcdW.toFloat(), (height - top0) / t.lcdH.toFloat())
        tx = (width - t.lcdW * ts) / 2
        ty = top0 + (height - top0 - t.lcdH * ts) / 2
        fill.shader = null; fill.color = t.bg
        c.drawRect(0f, 0f, width.toFloat(), height.toFloat(), fill)
        fillSkinState()
        c.save()
        c.translate(tx, ty); c.scale(ts, ts)
        c.clipRect(0f, 0f, t.lcdW.toFloat(), t.lcdH.toFloat())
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
            val x = t.lcdW * if (top is NowPlaying) 1f - p else p
            c.save(); c.translate(x, 0f)
            wps.render(c, skinState, clock)
            c.restore()
        } else if (wpsMode) {
            wps!!.render(c, skinState, clock)
            drawOverlay(c, t, nowTop!!)
        } else drawMenus(c, t, top, sl?.takeIf { p < 1f }, p, clock)
        flashMsg?.let { if (uptime() < flashUntil) drawThemedFlash(c, t, it) else flashMsg = null }
        c.restore()
        val next = minOf(sbsR?.nextFrame ?: Long.MAX_VALUE, if (wpsMode || (sl != null && wps != null)) wps!!.nextFrame else Long.MAX_VALUE, clock + 1000)
        if (busy || top is Custom && (top as Custom).animating) postInvalidateOnAnimation()
        else postInvalidateDelayed((next - clock).coerceIn(16, 1000))
    }

    /** The status-bar skin with the menu (or any other screen) in its UI viewport. */
    private fun drawMenus(c: Canvas, t: Theme, scr: Screen, sl: Slide?, p: Float, clock: Long) {
        val sbs = sbsR
        var vp = sbs?.render(c, skinState, clock)
        var font: SkinFont = t.uiFont
        var fg = t.fg; var bg = t.bg
        if (vp != null && (vp.w < 60 || vp.h < 30)) {
            // a theme that hides Rockbox's list and draws its own menu pictures: those only fit
            // Rockbox's menus, so KeyPod's list takes the whole screen in the theme's colours
            vp = null
            fill.color = t.bg; c.drawRect(0f, 0f, t.lcdW.toFloat(), t.lcdH.toFloat(), fill)
            uiRect.set(0, 0, t.lcdW, t.lcdH)
            if (lumaGap(fg, bg) < 0.3f) fg = if (lumaGap(t.selText, bg) >= 0.3f) t.selText else if (luma(bg) < 0.5f) Color.WHITE else Color.BLACK
        } else if (vp != null) {
            uiRect.set(vp.x, vp.y, vp.x + vp.w, vp.y + vp.h)
            font = sbs!!.fontOf(vp); fg = vp.fg; bg = vp.bg
        } else {
            if (sbs == null) {
                fill.color = t.bg; c.drawRect(0f, 0f, t.lcdW.toFloat(), t.lcdH.toFloat(), fill)
                t.backdrop?.let { c.drawBitmap(it, 0f, 0f, sysPaint) }
            }
            val ui = t.uiViewport
            when {
                ui != null -> uiRect.set(ui[0], ui[1], ui[0] + ui[2], ui[1] + ui[3])
                sbs == null && t.statusbar == "top" -> { drawStatusBar(c, t, 0f); uiRect.set(0, 8, t.lcdW, t.lcdH) }
                sbs == null && t.statusbar == "bottom" -> { drawStatusBar(c, t, t.lcdH - 8f); uiRect.set(0, 0, t.lcdW, t.lcdH - 8) }
                else -> uiRect.set(0, 0, t.lcdW, t.lcdH)
            }
        }
        uiFont = font
        val w = uiRect.width().toFloat(); val h = uiRect.height().toFloat()
        // the list clears its area like any Rockbox viewport
        if (vp != null) sbs!!.clear(c, uiRect.left, uiRect.top, uiRect.width(), uiRect.height(), bg)
        c.save()
        c.clipRect(uiRect)
        c.translate(uiRect.left.toFloat(), uiRect.top.toFloat())
        if (sl != null) {
            val dir = if (sl.push) -1f else 1f
            c.save(); c.translate(dir * w * p, 0f); drawThemedScreen(c, t, sl.from, w, h, font, fg, bg); c.restore()
            c.save(); c.translate(-dir * w * (1f - p), 0f); drawThemedScreen(c, t, scr, w, h, font, fg, bg); c.restore()
        } else drawThemedScreen(c, t, scr, w, h, font, fg, bg)
        c.restore()
    }

    /** Rockbox's built-in 8 px status bar, for themes without a status-bar skin. */
    private fun drawStatusBar(c: Canvas, t: Theme, y: Float) {
        fill.color = t.fg
        val bx = t.lcdW - 20f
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
            font.draw(c, ellipsize(font, "Search: " + l.query + "_", w, true), 0f, y0, fg)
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
            l.loading && items.isEmpty() -> "Loading\u2026"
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
            val right = x0 + rw - (if (it.open != null) 8f else 2f)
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
            val m = "Nothing playing"; font.draw(c, m, (w - font.width(m)) / 2, (h - font.height) / 2, fg); return
        }
        val rh = font.height.toFloat()
        if (n.mode == NowMode.LYRICS) {
            val track = st.track
            val l = track?.let { tr -> if (lyricsFor == tr.id) lyrics else { lyricsFor = tr.id; lyrics = LyricsRepository.cached(tr); if (lyrics == null) scope.launch { val x = runCatching { LyricsRepository.get(tr) }.getOrDefault(Lyrics.NONE); if (lyricsFor == tr.id) { lyrics = x; invalidate() } }; lyrics } }
            val rows = when {
                track == null -> listOf("No lyrics for radio")
                l == null -> listOf("Loading lyrics\u2026")
                !l.found -> listOf("No lyrics found")
                else -> l.synced?.map { it.text } ?: l.plain.orEmpty().lines()
            }
            val cur = l?.synced?.let { Lrc.indexAt(it, st.progressMs.toLong()) } ?: -1
            val visible = maxOf(1, (h / rh).toInt())
            val first = if (cur >= 0) (cur - visible / 2).coerceAtLeast(0) else n.lyricTop.coerceAtMost(maxOf(0, rows.size - visible))
            for (i in 0 until visible) {
                val idx = first + i
                if (idx >= rows.size) break
                val e = ellipsize(font, rows[idx], w)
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
        val label = if (vol) "Volume" else "Seek"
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
        val m = ellipsize(font, msg, t.lcdW - 24f)
        val w = font.width(m) + 16f; val h = font.height + 10f
        val l = (t.lcdW - w) / 2; val y = (t.lcdH - h) / 2 + 10f * (1f - e)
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


    private fun drawFlash(c: Canvas, msg: String) {
        val w = minOf(lw - 20f, text.measureText(msg) + 24f)
        val e = progress(flashAt, 220)
        val l = (lw - w) / 2; val y = lh / 2 - 16f + 14f * (1f - e)
        dst.set(l, y, l + w, y + 32f)
        fill.color = 0xE0303438.toInt(); fill.alpha = (0xE0 * e).toInt(); c.drawRoundRect(dst, 6f, 6f, fill); fill.alpha = 255
        text.color = 0xFFFFFFFF.toInt(); text.alpha = (255 * e).toInt()
        val m = TextUtils.ellipsize(msg, text, w - 16f, TextUtils.TruncateAt.END).toString()
        c.drawText(m, (lw - text.measureText(m)) / 2, y + 20.5f, text)
    }
}
