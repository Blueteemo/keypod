package com.keypod

import com.ctify.player.youtube.YouTubeSource
import com.ctify.player.youtube.YtCategory
import com.ctify.player.youtube.YtPage
import com.ctify.player.youtube.YtPlaylistRef
import com.ctify.player.youtube.YtSearch
import com.ctify.player.youtube.YtShelf
import com.ctify.player.youtube.YtSong
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch

// ---------- search and discovery, after Levyra: YouTube Music's own sections, paged, and its genre pages ----------

/** A list that keeps going: scrolling near the end fetches the next page into the same list. */
internal fun <T> Menus.paged(title: String, empty: String, load: suspend (String?) -> YtPage<T>, rows: (List<T>) -> List<Item>): ListScreen {
    val got = ArrayList<T>()
    var next: String? = null
    var started = false
    var busy = false
    lateinit var screen: ListScreen
    fun more() {
        val token = next ?: return
        if (busy) return
        busy = true
        pod.scope.launch {
            runCatching { load(token) }.onSuccess { p -> got += p.items; next = p.next }.onFailure { pod.flash("Couldn't load more") }
            busy = false; pod.load(screen)
        }
    }
    screen = menu(title, empty) {
        if (!started) { val p = load(null); got += p.items; next = p.next; started = true }
        rows(got) + listOfNotNull(next?.let { Item("Loading more\u2026", arrow = false) { more() } })
    }
    screen.onEnd = ::more
    return screen
}

internal fun Menus.songsFor(title: String, q: String, videos: Boolean = false) =
    paged<YtSong>(title, "No songs found", { n -> if (videos) YtSearch.videos(q, n) else YtSearch.songs(q, n) }) { all ->
        if (videos) videoRows(all) else listHead(all.map { it.toTrack() }) + ytRows(all)
    }

internal fun Menus.albumsFor(title: String, q: String) =
    paged<YtPlaylistRef>(title, "No albums found", { n -> YtSearch.albums(q, n) }) { all -> all.map { albumItem(it, it.subtitle) } }

internal fun Menus.playlistsFor(title: String, q: String) =
    paged<YtPlaylistRef>(title, "No playlists found", { n -> YtSearch.playlists(q, n) }) { all -> all.map { playlistItem(it) } }

/**
 * The hits for a genre, decade or mix: the songs of the best playlists people and YouTube Music
 * made for it, taken in turns so no single playlist dominates. Hundreds of songs, not a handful.
 */
internal suspend fun hits(lists: List<YtPlaylistRef>, take: Int = 6): List<YtSong> = coroutineScope {
    val songs = lists.take(take).map { p -> async { runCatching { YouTubeSource.playlistSongs(p.id) }.getOrDefault(emptyList()) } }.map { it.await() }
    interleave(songs)
        .map { s -> cleanSong(s.title, s.artist).let { (t, a) -> s.copy(title = t, artist = a) } }
        // hour-long mixes and full albums uploaded as one video aren't songs
        .filter { it.durationMs == 0L || it.durationMs in 60_000L..12 * 60_000L }
        .distinctBy { it.videoId }
        .distinctBy { (it.artist.substringBefore(',') + "|" + it.title.substringBefore(" (").substringBefore(" [")).lowercase().trim() }
}

internal suspend fun hitsFor(query: String) = hits(YtSearch.playlists(query).items)

internal fun Menus.hitsMenu(title: String, get: suspend () -> List<YtSong>): ListScreen = menu(title, "Nothing found") {
    val s = get()
    listHead(s.map { it.toTrack() }) + ytRows(s)
}

// ---------- Genres & Moods: YouTube Music's own pages ----------

internal fun Menus.genresAndMoods(): ListScreen = menu("Genres & Moods") {
    YouTubeSource.moodsAndGenres().map { c -> Item(c.title) { pod.push(genrePage(c)) } } +
        Item("More Genres", sub = "${GENRES.size} styles, from Acid Jazz to Zydeco") { pod.push(moreGenres()) }
}

/** A genre or mood: its top songs (from its featured playlists), then each of its shelves. */
internal fun Menus.genrePage(c: YtCategory): ListScreen = menu(c.title, "Nothing here") {
    val shelves = YtSearch.category(c)
    val lists = shelves.flatMap { it.playlists }
    listOfNotNull(
        if (lists.isNotEmpty()) Item("Top Songs", sub = "From ${minOf(6, lists.size)} of its best playlists", onLong = {
            pod.push(actions("${c.title} Top Songs", { hits(lists).map { it.toTrack() } }))
        }) { pod.push(hitsMenu("${c.title} Top Songs") { hits(lists) }) } else null,
    ) + shelves.map { s -> shelfItem(s) } +
        Item("By Decade") { pod.push(menu("${c.title} by Decade") { decadeRows(c.title) }) }
}

private fun Menus.shelfItem(s: YtShelf): Item {
    val n = s.songs.size + s.playlists.size + s.albums.size
    return Item(s.title, sub = "$n") {
        pod.push(menu(s.title, "Empty") {
            listHead(s.songs.map { it.toTrack() }) + ytRows(s.songs) + s.playlists.map { playlistItem(it) } + s.albums.map { albumItem(it, it.subtitle) }
        })
    }
}

private fun Menus.decadeRows(genre: String?) = DECADES.reversed().map { d ->
    val name = listOfNotNull(shortDecade(d), genre).joinToString(" ")
    Item(name, onLong = { pod.push(actions(name, { hitsFor("$name hits").map { it.toTrack() } })) }) { pod.push(hitsMenu(name) { hitsFor("$name hits") }) }
}

/** Every style KeyPod knows, each with its hits and a decade list. */
internal fun Menus.moreGenres(): ListScreen = menu("More Genres") {
    GENRES.map { g ->
        Item(g) {
            pod.push(menu(g) {
                listOf(
                    Item("Top Songs") { pod.push(hitsMenu("$g Top Songs") { hitsFor("best $g songs") }) },
                    Item("Albums") { pod.push(albumsFor("$g Albums", "$g")) },
                    Item("Playlists") { pod.push(playlistsFor("$g Playlists", "$g")) },
                ) + decadeRows(g)
            })
        }
    }
}

// ---------- typed search ----------

/** Songs on the phone, artists, the top songs, albums, then every section in full (paged), then the rest of KeyPod. */
internal suspend fun Menus.onlineRows(q: String, local: List<com.ctify.player.data.Track>): List<Item> = coroutineScope {
    val songs = async { runCatching { YtSearch.songs(q) } }
    val albums = async { runCatching { YtSearch.albums(q) } }
    val artists = async { runCatching { com.ctify.player.youtube.YtBrowse.searchArtists(q) }.getOrDefault(emptyList()) }
    val s = songs.await().getOrNull(); val al = albums.await().getOrNull()
    val quoted = "\u201C$q\u201D"
    // a few of your own first; the rest one row away, so online results aren't pushed down
    val mine = local.distinctBy { (it.artist + "|" + it.title).lowercase() }
    trackRows(mine.take(4), artist = true) +
        listOfNotNull(if (mine.size > 4) Item("On This Phone", sub = "${mine.size} songs") { pod.push(songs("On This Phone", mine)) } else null) +
        artists.await().take(3).map { r -> Item(r.name, sub = "Artist \u00b7 ${r.subtitle}", cover = r.thumbnail, onLong = {
            pod.push(actions(r.name, { com.ctify.player.youtube.YtBrowse.artist(r).topSongs?.let { id -> YouTubeSource.playlistSongs(id).map { it.toTrack() } }.orEmpty() }))
        }) { pod.push(artistPage(r)) } } +
        ytRows(s?.items.orEmpty().take(10)) +
        listOfNotNull(if (s != null && s.items.size > 10) Item("All Songs for $quoted") { pod.push(songsFor("Songs", q)) } else null) +
        al?.items.orEmpty().take(4).map { r -> albumItem(r, r.subtitle) } +
        listOf(
            Item("All Albums for $quoted") { pod.push(albumsFor("Albums", q)) },
            Item("Playlists for $quoted") { pod.push(playlistsFor("Playlists", q)) },
            Item("Music Videos for $quoted") { pod.push(songsFor("Music Videos", q, videos = true)) },
            Item("Podcasts for $quoted") { pod.push(menu("Podcasts", "No shows found") { showRows(Podcasts.search(q)) }) },
            Item("Radio Stations for $quoted") { pod.push(stations("Radio Stations") { radio.search(com.ctify.player.radio.StationQuery(name = q, limit = 60)).getOrThrow() }) },
            Item("Audiobooks for $quoted") { pod.push(menu("Audiobooks", "No books found") { audioBookRows(Books.audiobooks(text = q)) }) },
            Item("Movies & TV for $quoted") { pod.push(menu("Movies & TV", "Nothing found") { movieRows(q) }) },
        ) + if (s == null && al == null) listOf(Item("Online search failed", arrow = false, enabled = false) {}) else emptyList()
}

/** A search box for one kind (albums, playlists, videos): what's on the phone first, then online. */
internal fun Menus.kindSearch(title: String, run: suspend (String) -> List<Item>) =
    SearchScreen(title) { q -> run(q).ifEmpty { listOf(Item("Nothing found", arrow = false, enabled = false) {}) } }.also { it.keyboard = a.controls.profile == Profile.KEYPAD }

internal fun Menus.albumSearch(mine: List<com.ctify.player.data.Track>) = kindSearch("Search Albums") { q ->
    mine.filter { it.album.contains(q, true) || it.artist.contains(q, true) }.groupBy { it.album }.map { (album, t) ->
        Item(album, sub = t[0].artist, cover = t[0].coverUri, audio = t[0].uri, onLong = { pod.push(actions(album, { t }, artist = t[0].artist)) }) { pod.push(songs(album, t)) }
    } + YtSearch.albums(q).items.take(15).map { albumItem(it, it.subtitle) } + Item("All Albums for \u201C$q\u201D") { pod.push(albumsFor("Albums", q)) }
}

internal fun Menus.playlistSearch() = kindSearch("Search Playlists") { q ->
    repo.playlists.value.filter { it.name.contains(q, true) }.map { p -> Item(p.name, sub = "${p.trackIds.size} songs", onLong = { pod.push(playlistActions(p.name)) }) { pod.push(songs(p.name, emptyList(), playlist = p.name)) } } +
        YtSearch.playlists(q).items.take(15).map { playlistItem(it) } + Item("All Playlists for \u201C$q\u201D") { pod.push(playlistsFor("Playlists", q)) }
}
