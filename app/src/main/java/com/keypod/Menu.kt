package com.keypod

class Item(
    val label: String,
    val arrow: Boolean = true,
    val onLong: (() -> Unit)? = null,
    /** grey second line (artist, playlist owner); makes the list use tall rows */
    val sub: String? = null,
    /** thumbnail: cover uri/url, and the audio uri for embedded art */
    val cover: String? = null,
    val audio: String? = null,
    /** the track this row plays, for the speaker icon on the playing song */
    val trackId: String? = null,
    /** what the main menu's right pane shows while this row is highlighted */
    val preview: Preview = Preview.ART,
    /** a row of an expandable group: drawn indented, and grows in from [shownAt] / shrinks away from [hideAt] (uptime ms) */
    val child: Boolean = false,
    val shownAt: Long = 0L,
    val hideAt: Long = 0L,
    /** a group header: draws ▸ / ▾ instead of the arrow, turning since [toggledAt] */
    val open: Boolean? = null,
    val toggledAt: Long = 0L,
    /** small marks at the row's right end: ♥ liked, ↓ downloaded */
    val marks: String? = null,
    /** false: shown but can't be used right now; its highlight turns grey instead of blue */
    val enabled: Boolean = true,
    /** said in a popup when a disabled row is selected (also greys its text) */
    val why: String? = null,
    /** a section title: drawn small and grey, the wheel skips it */
    val header: Boolean = false,
    /** values chosen in place: select starts choosing, the wheel cycles them inside the row, select keeps one, back cancels */
    val choices: List<String>? = null,
    val choice: Int = 0,
    val onChoose: ((Int) -> Unit)? = null,
    /** a drawn icon before the label (a name from [Icons]) */
    val icon: String? = null,
    /** a colour dot before the label (playlist or genre colour); with it the highlight takes that colour */
    val dot: Int? = null,
    /** the current value, grey at the right end (Settings) */
    val value: String? = null,
    /** an on/off switch at the right end instead of a value */
    val switch: Boolean? = null,
    /** a red count bubble at the right end (new episodes) */
    val badge: Int = 0,
    /** 0..1: a thin bar along the bottom of the row (how far an episode got); negative = none */
    val progress: Float = -1f,
    /** a small blue dot before the cover: not played yet */
    val unplayed: Boolean = false,
    /** choosing in place was cancelled with menu */
    val onCancel: (() -> Unit)? = null,
    val onSelect: () -> Unit,
)

/** Main-menu preview panes, as on the iPod classic (after ipod-classic-js). */
enum class Preview { ART, NOW, SETTINGS, RADIO, SEARCH, PODCASTS }

sealed class Screen(val title: String) {
    /** part of the Welcome steps: fades instead of sliding, rows fade in one after another */
    var welcome = false
    /** when it was opened (uptime ms), for those fades */
    var openedAt = 0L
    /** opened by holding select: it came in on the back of this cover, and flips back when closed */
    var flips = false
    var card: android.graphics.Bitmap? = null
    var cardFrom: android.graphics.RectF? = null
}

/** A screen that draws and handles the wheel itself: Cover Flow, games. */
abstract class Custom(title: String) : Screen(title) {
    abstract fun draw(c: android.graphics.Canvas, v: PodView, k: Skin, w: Float, top: Float, h: Float)
    abstract fun act(a: Act, v: PodView)
    open val animating: Boolean get() = false
}

/** A menu whose rows may come from the network: [build] runs off the main thread. */
open class ListScreen(title: String, val build: suspend () -> List<Item>) : Screen(title) {
    var items: List<Item> = emptyList()
    var loading = true
    var error: String? = null
    var sel = 0
    var top = 0
    var empty = uiText("Empty")
    /** called when the cursor nears the last row: the list loads more */
    var onEnd: (() -> Unit)? = null
    /** the row whose value is being chosen in place (-1: none), and the value showing in it */
    var cycling = -1
    var cycleAt = 0
    /** tabs over the list (search engines, Help's phones); left / right switch them */
    var tabs: List<String> = emptyList()
    var tab = 0
    var onTab: ((Int) -> Unit)? = null
    /** a Cover Flow strip above the list (Music); [inStrip]: the wheel is in the covers */
    var strip: CoverFlow? = null
    var inStrip = false
    /** when the wheel last moved this list, for the fading scrollbar */
    var turnedAt = 0L
    /** after the next load, start choosing in place on this row (the Mix's next step) */
    var autoCycle = -1
}

/** Search: typed text on top, live results under it. */
class SearchScreen(title: String = uiText("Search"), val run: suspend (String) -> List<Item>) : ListScreen(title, { emptyList() }) {
    val query = StringBuilder()
    var ran = ""
    /** the iPod's on-screen letter wheel, for phones without letter keys */
    var keyboard = false
        set(v) { if (v && !field) shownAt = android.os.SystemClock.uptimeMillis(); field = v }
    /** when the letter wheel last appeared, for its slide-up */
    var shownAt = 0L
    var key = 3
    /** rows shown before anything is typed */
    var idle: () -> List<Item> = { emptyList() }
    init { loading = false; empty = uiText("Type to search") }

    companion object {
        /** ✓ done, ⌫ delete, ␣ space, then letters and digits (order from ipod-classic-js) */
        val KEYS = listOf("\u2713", "\u232B", "\u2423") + ('A'..'Z').map { "$it" } + ('1'..'9').map { "$it" } + "0"
    }
}

/** iPod-style ease-out (fast start, soft landing) for 0..1 progress. */
fun ease(p: Float): Float { val q = 1f - p.coerceIn(0f, 1f); return 1f - q * q * q }

/** What the wheel does on Now Playing; select cycles them like the iPod. */
/** The phone's volume buttons do volume, so the wheel moves through the song (or the lyrics). */
enum class NowMode { SCRUB, LYRICS }

open class NowPlaying : Screen(uiText("Now Playing")) {
    var mode = NowMode.SCRUB
    var lyricTop = 0
    /** first drawn, for the cover swinging into place */
    var shownAt = 0L
}

/** Settings → Styles → Player Options: Now Playing as the style draws it, its settings over it, changed live. */
class PlayerOptions(val rows: () -> List<Item>) : NowPlaying() {
    var sel = 0
}

class KeyTest : Screen(uiText("Key Test")) { val log = ArrayList<String>() }

/** Press each key in turn so KeyPod learns this phone's layout. */
class LearnKeys(
    val steps: List<Pair<Act, String>> = ALL,
    /** true: add these keys to the ones already learned (rebinding one action), false: replace them all */
    val merge: Boolean = false,
) : Screen(uiText("Learn Keys")) {
    companion object {
        val ALL = listOf(
            Act.UP to "Scroll up", Act.DOWN to "Scroll down", Act.SELECT to "Select",
            Act.BACK to "Menu / back", Act.PLAY to "Play / pause", Act.PREV to "Previous", Act.NEXT to "Next",
            Act.LIKE to "Like song", Act.DOWNLOAD to "Download song", Act.OPTIONS to "Options",
        )
    }
    var step = 0
    val learned = LinkedHashMap<Int, Act>()
}

/** The first Welcome page: the KeyPod name fading in slowly, then a prompt. */
class Hello(private val next: () -> Unit) : Custom(uiText("Welcome")) {
    private val start = android.os.SystemClock.uptimeMillis()
    private val big = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
        typeface = android.graphics.Typeface.create("sans-serif-light", android.graphics.Typeface.NORMAL); textSize = 40f; letterSpacing = 0.04f
    }
    private val line = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply { textSize = 11f }
    private fun age() = android.os.SystemClock.uptimeMillis() - start
    override val animating get() = true // the prompt breathes until a key is pressed
    private fun fade(from: Long, ms: Long) = ease(((age() - from) / ms.toFloat()).coerceIn(0f, 1f))

    override fun draw(c: android.graphics.Canvas, v: PodView, k: Skin, w: Float, top: Float, h: Float) {
        val cy = top + (h - top) * 0.42f
        val a = fade(200, 1600)
        big.color = Pal.c(0xFF141418); big.alpha = (255 * a).toInt()
        val name = "KeyPod"
        c.drawText(name, (w - big.measureText(name)) / 2, cy + 6f * (1f - a), big)
        val b = fade(1300, 900)
        line.color = Pal.c(0xFF6E737A); line.alpha = (255 * b).toInt()
        val sub = uiText("Your music, the iPod way")
        c.drawText(sub, (w - line.measureText(sub)) / 2, cy + 26f, line)
        val p = fade(2300, 700)
        val breathe = 0.65f + 0.35f * kotlin.math.sin((age() / 600.0)).toFloat().let { (it + 1f) / 2f }
        line.color = android.graphics.Color.argb((255 * p * breathe).toInt(), 42, 105, 211)
        val go = uiText("Press any key or tap to begin")
        c.drawText(go, (w - line.measureText(go)) / 2, h - 22f, line)
    }

    override fun act(a: Act, v: PodView) = next() // any key, a tap or the wheel
}

/** The feature tour: one page per feature, a big drawn icon and two lines fading in. */
class Tour(private val pages: List<Page>, private val done: () -> Unit) : Custom(uiText("Features")) {
    class Page(val glyph: String, val c0: Int, val c1: Int, val title: String, val line1: String, val line2: String)
    var page = 0
    private var pageAt = android.os.SystemClock.uptimeMillis()
    private val fill = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)
    private val icon = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply { color = android.graphics.Color.WHITE; textSize = 40f }
    private val head = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply { typeface = android.graphics.Typeface.DEFAULT_BOLD; textSize = 15f }
    private val body = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply { textSize = 10.5f }
    private fun age() = android.os.SystemClock.uptimeMillis() - pageAt
    override val animating get() = age() < 1400
    private fun fade(from: Long, ms: Long) = ease(((age() - from) / ms.toFloat()).coerceIn(0f, 1f))

    override fun draw(c: android.graphics.Canvas, v: PodView, k: Skin, w: Float, top: Float, h: Float) {
        val pg = pages[page]
        fill.shader = android.graphics.LinearGradient(0f, top, 0f, h, Pal.c(0xFFFFFFFF), Pal.c(0xFFE9ECF0), android.graphics.Shader.TileMode.CLAMP)
        c.drawRect(0f, top, w, h, fill); fill.shader = null
        val r = minOf(w, h - top) * 0.17f
        val cx = w / 2; val cy = top + (h - top) * 0.36f
        // the icon fades in and settles from slightly smaller
        val a = fade(0, 700)
        val sc = 0.86f + 0.14f * a
        c.save(); c.scale(sc, sc, cx, cy)
        fill.shader = android.graphics.LinearGradient(0f, cy - r, 0f, cy + r, pg.c0, pg.c1, android.graphics.Shader.TileMode.CLAMP)
        fill.alpha = (255 * a).toInt(); c.drawCircle(cx, cy, r, fill); fill.shader = null; fill.alpha = 255
        icon.textSize = r * 1.05f; icon.alpha = (255 * a).toInt()
        val gb = android.graphics.Rect(); icon.getTextBounds(pg.glyph, 0, pg.glyph.length, gb)
        c.drawText(pg.glyph, cx - icon.measureText(pg.glyph) / 2, cy - gb.exactCenterY(), icon)
        c.restore()
        val t = fade(300, 600)
        head.color = Pal.c(0xFF141418); head.alpha = (255 * t).toInt()
        c.drawText(uiText(pg.title), cx - head.measureText(uiText(pg.title)) / 2, cy + r + 26f + 6f * (1f - t), head)
        val b = fade(550, 700)
        body.color = Pal.c(0xFF5A5F66); body.alpha = (255 * b).toInt()
        listOf(uiText(pg.line1), uiText(pg.line2)).forEachIndexed { i, l -> c.drawText(l, cx - body.measureText(l) / 2, cy + r + 44f + i * 14f, body) }
        // page dots and how to move on
        val n = pages.size; val gap = 9f; val x0 = cx - (n - 1) * gap / 2
        for (i in 0 until n) { fill.color = if (i == page) 0xFF2A69D3.toInt() else Pal.c(0xFFC4C9D0); c.drawCircle(x0 + i * gap, h - 26f, 2.6f, fill) }
        body.color = 0xFF9AA0A8.toInt(); body.textSize = 9f
        val hint = if (page == n - 1) uiText("Select to finish") else uiText("Select: next   Menu: skip")
        c.drawText(hint, cx - body.measureText(hint) / 2, h - 10f, body); body.textSize = 10.5f
    }

    override fun act(a: Act, v: PodView) {
        when (a) {
            Act.DOWN, Act.SELECT, Act.RIGHT, Act.NEXT -> if (page < pages.size - 1) { page++; pageAt = android.os.SystemClock.uptimeMillis() } else done()
            Act.UP, Act.LEFT, Act.PREV -> if (page > 0) { page--; pageAt = android.os.SystemClock.uptimeMillis() }
            Act.BACK -> done()
            else -> {}
        }
    }
}
