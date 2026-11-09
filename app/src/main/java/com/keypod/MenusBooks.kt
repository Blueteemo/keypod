package com.keypod

import kotlinx.coroutines.launch

// ---------- free books: LibriVox audiobooks, ebooks from OPDS catalogs ----------

internal fun Menus.libriVoxMenu(): ListScreen = menu("LibriVox") {
    listOf(
        Item("Search\u2026", preview = Preview.SEARCH) {
            pod.push(SearchScreen("Search LibriVox") { q -> audioBookRows(Books.audiobooks(text = q)).ifEmpty { listOf(Item("No books found", arrow = false, enabled = false) {}) } }
                .also { it.keyboard = a.controls.profile == Profile.KEYPAD })
        },
        Item("Most Listened") { pod.push(menu("Most Listened", "No books") { audioBookRows(Books.audiobooks()) }) },
        Item("Genres") { pod.push(menu("Genres") { Books.GENRES.map { g -> Item(g) { pod.push(menu(g, "No books") { audioBookRows(Books.audiobooks(genre = g)) }) } } }) },
        Item("Language: " + Books.lang, arrow = false) {
            pod.push(menu("Language") { Books.LANGS.map { l -> Item((if (l == Books.lang) "\u2713 " else "") + l, arrow = false) { Books.lang = l; pod.back(); refresh() } } })
        },
    )
}

internal fun Menus.audioBookRows(list: List<Books.AudioBook>) = list.map { b ->
    val chapters = suspend { Books.chapters(b) }
    Item(b.title, sub = b.author, cover = b.cover, onLong = {
        pod.push(actions(b.title, chapters, artist = null) {
            listOf(Item("Download Book", sub = "To Audiobooks/LibriVox", arrow = false) {
                pod.scope.launch {
                    val r = runCatching { Books.download(b, chapters()) }
                    pod.back(); pod.flash(r.exceptionOrNull()?.message ?: if (wifiWait()) "Waits for Wi-Fi" else "Downloading book")
                }
            })
        })
    }) { pod.scope.launch { runCatching { chapters() }.onSuccess { pod.push(bookMenu(b.title, it)) }.onFailure { pod.flash(it.message ?: "Could not open the book") } } }
}

// ---------- ebooks ----------

internal fun Menus.ebooksMenu(): ListScreen = menu("Free Ebooks") {
    Books.libraries().map { l ->
        val own = l !in Books.BUILT_IN
        Item(l.name, onLong = if (own) ({ pod.push(menu(l.name) { listOf(Item("Remove Library", arrow = false) { Books.removeLibrary(l.url); done("Removed") }) }) }) else null) { pod.push(feedMenu(l.url, l.name)) }
    } + Item("Add Library\u2026", sub = "Any OPDS catalog address") {
        pod.push(namePrompt("Library Address", "https://") { url ->
            pod.scope.launch {
                runCatching { Books.feed(url) }
                    .onSuccess { f -> Books.addLibrary(url, f.title.ifBlank { url.substringAfter("//").substringBefore('/') }); pod.back(); refresh(); pod.flash("Added ${f.title}") }
                    .onFailure { pod.flash("Not a catalog: " + (it.message ?: "no answer")) }
            }
        })
    }
}

/** one page of a catalog: folders open the next page, books are kept and opened */
internal fun Menus.feedMenu(url: String, title: String): ListScreen = menu(title, "Empty") {
    val f = Books.feed(url)
    listOfNotNull(
        // a book's own page lists the book, not a search
        if (f.search != null && f.entries.none { it.best != null }) Item("Search\u2026", preview = Preview.SEARCH) {
            pod.push(SearchScreen("Search " + title) { q ->
                Books.searchUrl(f, q)?.let { feedRows(Books.feed(it)) }.orEmpty().ifEmpty { listOf(Item("No books found", arrow = false, enabled = false) {}) }
            }.also { it.keyboard = a.controls.profile == Profile.KEYPAD })
        } else null,
    ) + feedRows(f) + listOfNotNull(f.next?.let { n -> Item("More\u2026") { pod.push(feedMenu(n, title)) } })
}

internal fun Menus.feedRows(f: Books.Feed): List<Item> = f.entries.distinctBy { it.title to (it.best == null) }.mapNotNull { e ->
    // Gutenberg refuses its author/subject search pages to apps (403), so they're left out
    if (e.feed?.contains(Regex("/(authors|subjects)/search")) == true) return@mapNotNull null
    val get = e.best
    when {
        get != null -> Item(e.title, sub = e.author, cover = e.cover, arrow = false) { openEbook(e, get) }
        e.feed != null -> Item(e.title, sub = e.summary?.take(60)) { pod.push(feedMenu(e.feed, e.title)) }
        else -> null
    }
}

internal fun Menus.openEbook(e: Books.Entry, g: Books.Get) {
    Books.saved().firstOrNull { it.title == e.title && it.author == e.author }?.let { return pod.push(Reader(it)) }
    pod.flash("Getting the book\u2026")
    pod.scope.launch {
        runCatching { Books.keep(e, g) }.onSuccess { pod.push(Reader(it)) }.onFailure { pod.flash(it.message ?: "Could not get the book") }
    }
}

internal fun Menus.savedEbooks(): ListScreen = menu("Saved Ebooks", "No ebooks \u2013 open one from Free Ebooks") {
    Books.saved().reversed().map { s ->
        Item(s.title, sub = s.author, cover = s.cover, arrow = false, onLong = {
            pod.push(menu(s.title) { listOf(Item("Delete", arrow = false) { Books.delete(s); done("Deleted") }) })
        }) { pod.push(Reader(s)) }
    }
}
