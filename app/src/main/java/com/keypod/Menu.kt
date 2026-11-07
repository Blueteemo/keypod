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
    val onSelect: () -> Unit,
)

/** Main-menu preview panes, as on the iPod classic (after ipod-classic-js). */
enum class Preview { ART, NOW, SETTINGS, RADIO, GAMES, SEARCH }

sealed class Screen(val title: String)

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
    var empty = "Empty"
}

/** Search: typed text on top, live results under it. */
class SearchScreen(title: String = "Search", val run: suspend (String) -> List<Item>) : ListScreen(title, { emptyList() }) {
    val query = StringBuilder()
    var ran = ""
    /** the iPod's on-screen letter wheel, for phones without letter keys */
    var keyboard = false
        set(v) { if (v && !field) shownAt = android.os.SystemClock.uptimeMillis(); field = v }
    /** when the letter wheel last appeared, for its slide-up */
    var shownAt = 0L
    var key = 3
    init { loading = false; empty = "Type to search" }

    companion object {
        /** ✓ done, ⌫ delete, ␣ space, then letters and digits (order from ipod-classic-js) */
        val KEYS = listOf("\u2713", "\u232B", "\u2423") + ('A'..'Z').map { "$it" } + ('1'..'9').map { "$it" } + "0"
    }
}

/** iPod-style ease-out (fast start, soft landing) for 0..1 progress. */
fun ease(p: Float): Float { val q = 1f - p.coerceIn(0f, 1f); return 1f - q * q * q }

/** What the wheel does on Now Playing; select cycles them like the iPod. */
enum class NowMode { VOLUME, SCRUB, LYRICS }

open class NowPlaying : Screen("Now Playing") {
    var mode = NowMode.VOLUME
    var lyricTop = 0
    /** first drawn, for the cover swinging into place */
    var shownAt = 0L
}

/** Settings → Styles → Player Options: Now Playing as the style draws it, its settings over it, changed live. */
class PlayerOptions(val rows: () -> List<Item>) : NowPlaying() {
    var sel = 0
}

class KeyTest : Screen("Key Test") { val log = ArrayList<String>() }

/** Press each key in turn so KeyPod learns this phone's layout. */
class LearnKeys : Screen("Learn Keys") {
    val steps = listOf(
        Act.UP to "Scroll up", Act.DOWN to "Scroll down", Act.SELECT to "Select",
        Act.BACK to "Menu / back", Act.PLAY to "Play / pause", Act.PREV to "Previous", Act.NEXT to "Next",
    )
    var step = 0
    val learned = LinkedHashMap<Int, Act>()
}
