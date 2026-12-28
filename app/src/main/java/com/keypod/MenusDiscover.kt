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
            runCatching { load(token) }.onSuccess { p -> got += p.items; next = p.next }.onFailure { pod.flash(uiText("Couldn't load more")) }
            busy = false; pod.load(screen)
        }
    }
    screen = menu(title, empty) {
        if (!started) { val p = load(null); got += p.items; next = p.next; started = true }
        rows(got) + listOfNotNull(next?.let { Item(uiText("Loading more\u2026"), arrow = false) { more() } })
    }
    screen.onEnd = ::more
    return screen
}

internal fun Menus.songsFor(title: String, q: String, videos: Boolean = false) =
    paged<YtSong>(title, uiText("No songs found"), { n -> if (videos) YtSearch.videos(q, n) else YtSearch.songs(q, n) }) { all ->
        if (videos) videoRows(all) else listHead(all.map { it.toTrack() }) + ytRows(all)
    }

internal fun Menus.albumsFor(title: String, q: String) =
    paged<YtPlaylistRef>(title, uiText("No albums found"), { n -> YtSearch.albums(q, n) }) { all -> all.map { albumItem(it, it.subtitle) } }

internal fun Menus.playlistsFor(title: String, q: String) =
    paged<YtPlaylistRef>(title, uiText("No playlists found"), { n -> YtSearch.playlists(q, n) }) { all -> all.map { playlistItem(it) } }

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

internal fun Menus.hitsMenu(title: String, get: suspend () -> List<YtSong>): ListScreen = menu(title, uiText("Nothing found")) {
    val s = get()
    listHead(s.map { it.toTrack() }) + ytRows(s)
}

// ---------- Genres & Moods: YouTube Music's own pages ----------

internal fun Menus.genresAndMoods(): ListScreen = menu(uiText("Genres & Moods")) {
    YouTubeSource.moodsAndGenres().map { c -> Item(c.title) { pod.push(genrePage(c)) } } +
        Item(uiText("More Genres"), sub = uiFormat("{0} styles, from Acid Jazz to Zydeco", GENRES.size)) { pod.push(moreGenres()) }
}

/** A genre or mood: its top songs (from its featured playlists), then each of its shelves. */
internal fun Menus.genrePage(c: YtCategory): ListScreen = menu(c.title, uiText("Nothing here")) {
    val shelves = YtSearch.category(c)
    val lists = shelves.flatMap { it.playlists }
    listOfNotNull(
        if (lists.isNotEmpty()) Item(uiText("Top Songs"), sub = uiFormat("From {0} of its best playlists", minOf(6, lists.size)), onLong = {
            pod.push(actions(uiFormat("{0} Top Songs", c.title), { hits(lists).map { it.toTrack() } }))
        }) { pod.push(hitsMenu(uiFormat("{0} Top Songs", c.title)) { hits(lists) }) } else null,
    ) + shelves.map { s -> shelfItem(s) } +
        Item(uiText("By Decade")) { pod.push(menu(uiFormat("{0} by Decade", c.title)) { decadeRows(c.title) }) }
}

private fun Menus.shelfItem(s: YtShelf): Item {
    val n = s.songs.size + s.playlists.size + s.albums.size
    return Item(s.title, sub = "$n") {
        pod.push(menu(s.title, uiText("Empty")) {
            listHead(s.songs.map { it.toTrack() }) + ytRows(s.songs) + s.playlists.map { playlistItem(it) } + s.albums.map { albumItem(it, it.subtitle) }
        })
    }
}

private fun Menus.decadeRows(genre: String?) = DECADES.reversed().map { d ->
    val name = listOfNotNull(shortDecade(d), genre).joinToString(" ")
    Item(name, onLong = { pod.push(actions(name, { hitsFor("$name hits").map { it.toTrack() } })) }) { pod.push(hitsMenu(name) { hitsFor("$name hits") }) }
}

/** Every style KeyPod knows, each with its hits and a decade list. */
internal fun Menus.moreGenres(): ListScreen = menu(uiText("More Genres")) {
    GENRES.map { g ->
        Item(g) {
            pod.push(menu(g) {
                listOf(
                    Item(uiText("Top Songs")) { pod.push(hitsMenu(uiFormat("{0} Top Songs", g)) { hitsFor("best $g songs") }) },
                    Item(uiText("Albums")) { pod.push(albumsFor(uiFormat("{0} Albums", g), "$g")) },
                    Item(uiText("Playlists")) { pod.push(playlistsFor(uiFormat("{0} Playlists", g), "$g")) },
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
        listOfNotNull(if (mine.size > 4) Item(uiText("On This Phone"), sub = uiFormat("{0} songs", mine.size)) { pod.push(songs(uiText("On This Phone"), mine)) } else null) +
        artists.await().take(3).map { r -> Item(r.name, sub = uiFormat("Artist: {0}", r.subtitle), cover = r.thumbnail, onLong = {
            pod.push(actions(r.name, { com.ctify.player.youtube.YtBrowse.artist(r).topSongs?.let { id -> YouTubeSource.playlistSongs(id).map { it.toTrack() } }.orEmpty() }))
        }) { pod.push(artistPage(r)) } } +
        ytRows(s?.items.orEmpty().take(10)) +
        listOfNotNull(if (s != null && s.items.size > 10) Item(uiFormat("All Songs for {0}", quoted)) { pod.push(songsFor(uiText("Songs"), q)) } else null) +
        al?.items.orEmpty().take(4).map { r -> albumItem(r, r.subtitle) } +
        listOf(
            Item(uiFormat("All Albums for {0}", quoted)) { pod.push(albumsFor(uiText("Albums"), q)) },
            Item(uiFormat("Playlists for {0}", quoted)) { pod.push(playlistsFor(uiText("Playlists"), q)) },
            Item(uiFormat("Music Videos for {0}", quoted)) { pod.push(songsFor(uiText("Music Videos"), q, videos = true)) },
            Item(uiFormat("Podcasts for {0}", quoted)) { pod.push(menu(uiText("Podcasts"), uiText("No shows found")) { showRows(Podcasts.search(q)) }) },
            Item(uiFormat("Radio Stations for {0}", quoted)) { pod.push(stations(uiText("Radio Stations")) { radio.search(com.ctify.player.radio.StationQuery(name = q, limit = 60)).getOrThrow() }) },
            Item(uiFormat("Audiobooks for {0}", quoted)) { pod.push(menu(uiText("Audiobooks"), uiText("No books found")) { audioBookRows(Books.audiobooks(text = q)) }) },
            Item(uiFormat("Movies & TV for {0}", quoted)) { pod.push(menu(uiText("Movies & TV"), uiText("Nothing found")) { movieRows(q) }) },
        ) + if (s == null && al == null) listOf(Item(uiText("Online search failed"), arrow = false, enabled = false) {}) else emptyList()
}

/** A search box for one kind (albums, playlists, videos): what's on the phone first, then online. */
internal fun Menus.kindSearch(title: String, run: suspend (String) -> List<Item>) =
    SearchScreen(title) { q -> run(q).ifEmpty { listOf(Item(uiText("Nothing found"), arrow = false, enabled = false) {}) } }.also { it.keyboard = a.controls.profile == Profile.KEYPAD }

internal fun Menus.albumSearch(mine: List<com.ctify.player.data.Track>) = kindSearch(uiText("Search Albums")) { q ->
    mine.filter { it.album.contains(q, true) || it.artist.contains(q, true) }.groupBy { it.album }.map { (album, t) ->
        Item(album, sub = t[0].artist, cover = t[0].coverUri, audio = t[0].uri, onLong = { pod.push(actions(album, { t }, artist = t[0].artist)) }) { pod.push(songs(album, t)) }
    } + YtSearch.albums(q).items.take(15).map { albumItem(it, it.subtitle) } + Item(uiFormat("All Albums for {0}", "\u201C$q\u201D")) { pod.push(albumsFor(uiText("Albums"), q)) }
}

internal fun Menus.playlistSearch() = kindSearch(uiText("Search Playlists")) { q ->
    repo.playlists.value.filter { it.name.contains(q, true) }.map { p -> Item(p.name, sub = uiFormat("{0} songs", p.trackIds.size), onLong = { pod.push(playlistActions(p.name)) }) { pod.push(songs(p.name, emptyList(), playlist = p.name)) } } +
        YtSearch.playlists(q).items.take(15).map { playlistItem(it) } + Item(uiFormat("All Playlists for {0}", "\u201C$q\u201D")) { pod.push(playlistsFor(uiText("Playlists"), q)) }
}
