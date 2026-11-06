package com.keypod

class Item(
    val label: String,
    val arrow: Boolean = true,
    val onLong: (() -> Unit)? = null,
    val onSelect: () -> Unit,
)

sealed class Screen(val title: String)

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
class SearchScreen(val run: suspend (String) -> List<Item>) : ListScreen("Search", { emptyList() }) {
    val query = StringBuilder()
    var ran = ""
    init { loading = false; empty = "Type to search" }
}

/** What the wheel does on Now Playing; select cycles them like the iPod. */
enum class NowMode { VOLUME, SCRUB, LYRICS }

class NowPlaying : Screen("Now Playing") { var mode = NowMode.VOLUME; var lyricTop = 0 }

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
