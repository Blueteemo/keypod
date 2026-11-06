package com.keypod

class Item(
    val label: String,
    val arrow: Boolean = true,
    val onLong: (() -> Unit)? = null,
    val onSelect: () -> Unit,
)

sealed class Screen(val title: String)

class ListScreen(title: String, private val build: () -> List<Item>) : Screen(title) {
    var items = build(); private set
    var sel = 0
    var top = 0
    fun refresh() {
        items = build()
        sel = sel.coerceIn(0, maxOf(0, items.size - 1))
    }
}

class NowPlaying : Screen("Now Playing") { var scrub = false }

class KeyTest : Screen("Key Test") { val log = ArrayList<String>() }
