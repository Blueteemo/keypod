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
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.abs
import kotlin.math.ceil

private const val TB = 20f // title bar height in iPod pixels

private fun grad(y0: Float, y1: Float, c0: Long, c1: Long) =
    LinearGradient(0f, y0, 0f, y1, c0.toInt(), c1.toInt(), Shader.TileMode.CLAMP)

/** The whole UI: one view drawn in iPod pixels (short side = 240) scaled to the real screen. */
@SuppressLint("ViewConstructor")
class PodView(private val app: MainActivity) : View(app) {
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
    private var hintH = 0f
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

    init { isFocusable = true; isFocusableInTouchMode = true }

    private val now: NowState? get() = PlayerHub.playback.value

    fun push(scr: Screen) {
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
            stack.removeAt(stack.size - 1)
            (top as? ListScreen)?.let { if (it !is SearchScreen) load(it) }
            invalidate()
        } else app.moveTaskToBack(true)
    }

    fun flash(msg: String) { flashMsg = msg; flashUntil = uptime() + 1600; invalidate(); postInvalidateDelayed(1700) }

    private fun uptime() = android.os.SystemClock.uptimeMillis()

    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) = relayout()

    /** The hint strip takes the bottom of the screen; everything else draws above it. */
    fun relayout() {
        if (width == 0) return
        s = podScale(width, height); lw = width / s
        hintH = if (app.controls.hints) 30f else 0f
        lh = height / s - hintH
        invalidate()
    }

    // ---------- input ----------

    fun act(a: Act) {
        when (val t = top) {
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
        }
        invalidate()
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
                t.items = withContext(Dispatchers.IO) { t.run(q) }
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

    override fun onGenericMotionEvent(e: MotionEvent): Boolean {
        if (e.action == MotionEvent.ACTION_SCROLL) {
            val v = e.getAxisValue(MotionEvent.AXIS_VSCROLL)
            if (top is KeyTest) { log("scroll v=%.2f src=0x%x dev=%s".format(v, e.source, e.device?.name)); return true }
            if (v != 0f) wheel(if (v > 0) -ceil(abs(v)).toInt() else ceil(abs(v)).toInt())
            return true
        }
        return super.onGenericMotionEvent(e)
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = e.x; downY = e.y; lastY = e.y; moved = false
                ticker.reset(); ticker.step = rowH() * s * app.controls.speed
                // 24 clicks per turn like the iPod wheel; segments of ~a third of a row filter finger jitter
                circle.step = (2 * Math.PI / 24).toFloat() * app.controls.speed
                circle.minSeg = rowH() * s / 3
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
        if (y < TB) return act(Act.BACK)
        // the hint strip doubles as touch buttons: wheel cell, MENU, prev, select, next, play
        if (hintH > 0 && y >= lh) {
            val a = listOf(null, Act.BACK, Act.PREV, Act.SELECT, Act.NEXT, Act.PLAY)[(x / (lw / 6)).toInt().coerceIn(0, 5)]
            return a?.let { act(it) } ?: Unit
        }
        when (val t = top) {
            is ListScreen -> {
                if (stack.size == 1 && isSplit(lw, lh) && x > listW()) return
                val i = t.top + ((y - listTop(t)) / rowH()).toInt()
                if (y >= listTop(t) && i < t.items.size) { t.sel = i; act(Act.SELECT) }
            }
            is NowPlaying -> act(Act.PLAY)
            is KeyTest -> log("tap %.0f,%.0f".format(x, y))
            is LearnKeys -> {}
        }
    }

    // ---------- drawing ----------

    private fun listTop(t: ListScreen) = if (t is SearchScreen) TB + rowH() else TB
    private fun rows() = maxOf(3, ((lh - TB) / 22f).toInt())
    private fun rowH() = (lh - TB) / rows()
    private fun listW() = if (lw >= lh * 1.2f) lw / 2 else lw * 0.55f

    override fun onDraw(c: Canvas) {
        c.save()
        c.scale(s, s)
        fill.shader = null; fill.color = 0xFFFFFFFF.toInt()
        c.drawRect(0f, 0f, lw, lh, fill)
        when (val t = top) {
            is ListScreen -> {
                val split = stack.size == 1 && isSplit(lw, lh)
                drawList(c, t, if (split) listW() else lw)
                if (split) drawPane(c, listW())
            }
            is NowPlaying -> drawNow(c, t)
            is KeyTest -> drawKeys(c, t)
            is LearnKeys -> drawLearn(c, t)
        }
        drawTitle(c)
        if (hintH > 0) drawHints(c)
        flashMsg?.let { if (uptime() < flashUntil) drawFlash(c, it) else flashMsg = null }
        c.restore()
        if (top is NowPlaying && now?.isPlaying == true) postInvalidateDelayed(400)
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
        val st = now
        fill.color = 0xFF2F6FD0.toInt()
        if (st?.track != null || st?.station != null) {
            if (st.isPlaying) {
                path.reset(); path.moveTo(7f, 5.5f); path.lineTo(15f, 10f); path.lineTo(7f, 14.5f); path.close()
                c.drawPath(path, fill)
            } else { c.drawRect(7f, 5.5f, 9.8f, 14.5f, fill); c.drawRect(12f, 5.5f, 14.8f, 14.5f, fill) }
        }
        val bx = lw - 26f
        line.color = 0xFF4A525C.toInt()
        c.drawRect(bx, 5.5f, bx + 18f, 14.5f, line)
        fill.color = 0xFF4A525C.toInt()
        c.drawRect(bx + 18f, 8f, bx + 20f, 12f, fill)
        val lvl = battery.coerceIn(0, 100) / 100f
        fill.shader = if (battery <= 20 && !charging) grad(6f, 14f, 0xFFF08A7A, 0xFFC8281A) else grad(6f, 14f, 0xFFA8E890, 0xFF3CA82A)
        c.drawRect(bx + 1.5f, 7f, bx + 1.5f + 15f * lvl, 13f, fill)
        fill.shader = null
        if (charging) {
            fill.color = 0xFFFFFFFF.toInt()
            path.reset(); path.moveTo(bx + 10f, 6f); path.lineTo(bx + 6.5f, 10.5f); path.lineTo(bx + 9f, 10.5f)
            path.lineTo(bx + 8f, 14f); path.lineTo(bx + 11.5f, 9.5f); path.lineTo(bx + 9f, 9.5f); path.close()
            c.drawPath(path, fill)
        }
    }

    private fun center(c: Canvas, msg: String, w: Float, y: Float) {
        text.color = 0xFF8A8A8A.toInt()
        val e = TextUtils.ellipsize(msg, text, w - 16f, TextUtils.TruncateAt.END).toString()
        c.drawText(e, (w - text.measureText(e)) / 2, y, text)
    }

    private fun drawList(c: Canvas, t: ListScreen, w: Float) {
        val y0 = listTop(t)
        if (t is SearchScreen) {
            fill.color = 0xFFF2F4F7.toInt(); c.drawRect(0f, TB, w, y0, fill)
            line.color = 0xFFB8BEC6.toInt(); c.drawLine(0f, y0 - 0.5f, w, y0 - 0.5f, line)
            text.color = 0xFF000000.toInt()
            val q = TextUtils.ellipsize(t.query.toString() + "\u258F", text, w - 30f, TextUtils.TruncateAt.START).toString()
            small.color = 0xFF2A69D3.toInt(); c.drawText("\u2315", 6f, y0 - rowH() / 2 + 4f, small)
            c.drawText(q, 20f, y0 - rowH() / 2 + 4.5f, text)
        }
        val items = t.items
        val vis = ((lh - y0) / rowH()).toInt(); val rh = rowH()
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
        for (i in 0 until vis) {
            val idx = t.top + i
            if (idx >= items.size) break
            val it = items[idx]
            val y = y0 + i * rh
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
        if (t.loading && items.isNotEmpty()) { small.color = 0xFF8A8A8A.toInt(); c.drawText("\u2026", w - 18f, y0 - 6f, small) }
        if (bar) {
            val x = w - 8f; val h = lh - y0
            fill.color = 0xFFEDEDED.toInt(); c.drawRect(x, y0, w, lh, fill)
            line.color = 0xFF9A9A9A.toInt(); c.drawLine(x + 0.5f, y0, x + 0.5f, lh, line)
            val th = maxOf(12f, h * vis / items.size)
            val ty = y0 + (h - th) * t.top / maxOf(1, items.size - vis)
            fill.shader = LinearGradient(x, 0f, w, 0f, 0xFF6CABF5.toInt(), 0xFF2A69D3.toInt(), Shader.TileMode.CLAMP)
            c.drawRect(x + 1.5f, ty + 1f, w - 1f, ty + th - 1f, fill)
            fill.shader = null
        }
    }

    private fun art(): Bitmap? {
        val st = now ?: return null
        st.track?.let { return Art.get(app, it.coverUri, it.uri) { invalidate() } }
        return st.station?.favicon?.let { Art.get(app, it, null) { invalidate() } }
    }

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
        val ar = (r - l) / (btm - t); val br = b.width / b.height.toFloat()
        if (br > ar) { val w = (b.height * ar).toInt(); src.set((b.width - w) / 2, 0, (b.width + w) / 2, b.height) }
        else { val h = (b.width / ar).toInt(); src.set(0, (b.height - h) / 2, b.width, (b.height + h) / 2) }
        c.drawBitmap(b, src, dst, bmp)
    }

    private fun drawPane(c: Canvas, x: Float) {
        drawArt(c, art(), x, TB, lw, lh)
        fill.shader = LinearGradient(x, 0f, x + 6f, 0f, 0x55000000, 0, Shader.TileMode.CLAMP)
        c.drawRect(x, TB, x + 6f, lh, fill); fill.shader = null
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
        c.drawText(count, 8f, TB + 14f, small)
        if (t.mode == NowMode.LYRICS) return drawLyrics(c, t, st)
        val art = art()
        if (isSplit(lw, lh)) {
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
        small.color = 0xFF333333.toInt()
        if (uptime() < volumeUntil) {
            val v = audio.getStreamVolume(AudioManager.STREAM_MUSIC) / maxOf(1, audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC)).toFloat()
            bar(c, 24f, by, lw - 24f, v, false)
            c.drawText("\u2212", 10f, by + 8f, small); c.drawText("+", lw - 16f, by + 8f, small)
        } else if (radio != null) {
            val live = "\u25CF LIVE" + (st.radioStatus?.let { "  $it" } ?: "")
            small.color = 0xFFC8281A.toInt(); c.drawText(live, 10f, by + 8f, small)
        } else {
            val dur = st.durationMs.coerceAtLeast(0L)
            val pos = st.progressMs.toLong()
            bar(c, 10f, by, lw - 10f, if (dur > 0) pos / dur.toFloat() else 0f, t.mode == NowMode.SCRUB)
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
        val visible = ((lh - TB - 26f) / lineH).toInt()
        val first = if (synced != null) (cur - visible / 2).coerceAtLeast(0) else t.lyricTop.coerceAtMost(maxOf(0, rows.size - visible))
        for (i in 0 until visible) {
            val idx = first + i
            if (idx >= rows.size) break
            text.color = if (idx == cur) 0xFF2A69D3.toInt() else if (synced != null) 0xFF707070.toInt() else 0xFF202020.toInt()
            val e = TextUtils.ellipsize(rows[idx], text, lw - 16f, TextUtils.TruncateAt.END).toString()
            c.drawText(e, (lw - text.measureText(e)) / 2, TB + 34f + i * lineH, text)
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
        c.drawText("Press keys, swipe, scroll. Back exits.", 6f, TB + 13f, small)
        c.drawText("Profile: ${app.controls.profile.label}", 6f, TB + 25f, small)
        t.log.forEachIndexed { i, s ->
            val y = TB + 40f + i * 13f
            if (y > lh - 2) return
            small.color = if (i == 0) 0xFF000000.toInt() else 0xFF707070.toInt()
            c.drawText(TextUtils.ellipsize(s, small, lw - 12f, TextUtils.TruncateAt.END).toString(), 6f, y, small)
        }
    }

    private fun drawLearn(c: Canvas, t: LearnKeys) {
        val step = t.steps.getOrNull(t.step) ?: return
        small.color = 0xFF333333.toInt()
        c.drawText("Step ${t.step + 1} of ${t.steps.size}", 8f, TB + 16f, small)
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

    /** The click wheel's buttons in a row, each with the key on this phone that presses it. */
    private fun drawHints(c: Canvas) {
        val y0 = lh
        fill.shader = grad(y0, y0 + hintH, 0xFFE9ECF0, 0xFFC9CFD7); c.drawRect(0f, y0, lw, y0 + hintH, fill); fill.shader = null
        line.color = 0xFF9AA2AD.toInt(); c.drawLine(0f, y0 + 0.5f, lw, y0 + 0.5f, line)
        val ctl = app.controls
        val wheelKey = when {
            ctl.profile == Profile.SCROLL_ASSIST -> if (ctl.circular) "\u21BB keys" else "\u2195 keys"
            else -> listOfNotNull(keyFor(Act.UP, ctl.profile, ctl.learned), keyFor(Act.DOWN, ctl.profile, ctl.learned)).joinToString("/") { keyCap(it) }
        }
        val cells = listOf(
            "wheel" to wheelKey,
            "menu" to keyFor(Act.BACK, ctl.profile, ctl.learned)?.let(::keyCap),
            "prev" to keyFor(Act.PREV, ctl.profile, ctl.learned)?.let(::keyCap),
            "select" to keyFor(Act.SELECT, ctl.profile, ctl.learned)?.let(::keyCap),
            "next" to keyFor(Act.NEXT, ctl.profile, ctl.learned)?.let(::keyCap),
            "play" to keyFor(Act.PLAY, ctl.profile, ctl.learned)?.let(::keyCap),
        )
        val cw = lw / cells.size
        cells.forEachIndexed { i, (icon, key) ->
            val cx = cw * i + cw / 2
            drawButton(c, icon, cx, y0 + 10f)
            val label = key ?: "\u2013"
            small.color = 0xFF30363D.toInt()
            val tw = small.measureText(label)
            dst.set(cx - tw / 2 - 3f, y0 + 17.5f, cx + tw / 2 + 3f, y0 + 28f)
            fill.color = 0xFFFFFFFF.toInt(); c.drawRoundRect(dst, 2.5f, 2.5f, fill)
            line.color = 0xFF9AA2AD.toInt(); c.drawRoundRect(dst, 2.5f, 2.5f, line)
            c.drawText(label, cx - tw / 2, y0 + 26f, small)
        }
    }

    /** iPod wheel glyphs, drawn so they look the same on every phone font. */
    private fun drawButton(c: Canvas, icon: String, cx: Float, cy: Float) {
        fill.color = 0xFF5A626C.toInt()
        fun tri(x: Float, dir: Float, h: Float = 3.5f) {
            path.reset(); path.moveTo(x, cy - h); path.lineTo(x + dir * h * 1.3f, cy); path.lineTo(x, cy + h); path.close(); c.drawPath(path, fill)
        }
        when (icon) {
            "menu" -> { val old = small.textSize; small.textSize = 8f; small.color = 0xFF5A626C.toInt(); c.drawText("MENU", cx - small.measureText("MENU") / 2, cy + 3f, small); small.textSize = old }
            "prev" -> { tri(cx, -1f); tri(cx + 4.5f, -1f); c.drawRect(cx - 6.5f, cy - 3.5f, cx - 5.2f, cy + 3.5f, fill) }
            "next" -> { tri(cx, 1f); tri(cx - 4.5f, 1f); c.drawRect(cx + 5.2f, cy - 3.5f, cx + 6.5f, cy + 3.5f, fill) }
            "play" -> { tri(cx - 5f, 1f); c.drawRect(cx + 1.5f, cy - 3.5f, cx + 2.8f, cy + 3.5f, fill); c.drawRect(cx + 4.2f, cy - 3.5f, cx + 5.5f, cy + 3.5f, fill) }
            "select" -> { line.color = 0xFF5A626C.toInt(); c.drawCircle(cx, cy, 4.5f, line); c.drawCircle(cx, cy, 2f, fill) }
            "wheel" -> {
                line.color = 0xFF5A626C.toInt(); line.strokeWidth = 1.6f
                c.drawCircle(cx, cy, 5.5f, line); c.drawCircle(cx, cy, 2f, line); line.strokeWidth = 1f
            }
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
