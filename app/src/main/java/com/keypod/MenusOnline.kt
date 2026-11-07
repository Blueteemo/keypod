package com.keypod

import com.ctify.player.data.Track
import com.ctify.player.player.PlayerHub
import com.ctify.player.radio.Station
import com.ctify.player.radio.StationQuery
import com.ctify.player.radio.StationSort
import com.ctify.player.recommend.SongRadio
import com.ctify.player.ui.youtube.isStreamed
import com.ctify.player.ui.youtube.toYtSong
import com.ctify.player.ui.youtube.ytVideoId
import com.ctify.player.youtube.YouTubeSource
import com.ctify.player.youtube.YtBrowse
import com.ctify.player.youtube.YtPlaylistRef
import com.ctify.player.youtube.YtSong
import com.ctify.player.net.NetworkGate
import com.ctify.player.youtube.download.DownloadState
import com.ctify.player.youtube.download.Downloads
import androidx.media3.common.Player
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

// ---------- online ----------

internal fun Menus.ytRows(songs: List<YtSong>): List<Item> = trackRows(songs.map { it.toTrack() }, artist = true)

/** Discover's shelves, under the search rows in Search / Discover. */
internal fun Menus.discoverRows(): List<Item> = run {
    listOf(
        Item("Home") { pod.push(shelf("Home") { YtBrowse.playlists(YtBrowse.browse("FEmusic_home")) }) },
        Item("Charts") { pod.push(shelf("Charts") { YouTubeSource.charts() }) },
        Item("Genres") {
            pod.push(menu("Genres") {
                GENRES.map { g ->
                    Item(g) {
                        pod.push(menu(g) {
                            Kind.entries.map { k -> Item("Top ${k.label}") { pod.push(results(Filters(genre = g, kind = k))) } } +
                                DECADES.reversed().map { d -> Item("${shortDecade(d)} $g") { pod.push(results(Filters(genre = g, decade = d))) } }
                        })
                    }
                }
            })
        },
        Item("Decades") {
            pod.push(menu("Decades") {
                DECADES.reversed().map { d -> Item("Hits of the ${shortDecade(d)}") { pod.push(results(Filters(decade = d))) } }
            })
        },
        Item("Moods") {
            pod.push(menu("Moods & Genres") {
                YouTubeSource.moodsAndGenres().map { c -> Item(c.title) { pod.push(shelf(c.title) { YouTubeSource.categoryPlaylists(c) }) } }
            })
        },
    )
}

internal fun Menus.shelf(title: String, get: suspend () -> List<YtPlaylistRef>) = menu(title, "Nothing here") {
    get().map { p -> playlistItem(p) }
}

internal fun Menus.playlistItem(p: YtPlaylistRef) = Item(p.title, sub = p.subtitle.ifBlank { null }, cover = p.thumbnail,
    onLong = { pod.push(actions(p.title, { YouTubeSource.playlistSongs(p.id).map { it.toTrack() } })) }) { pod.push(ytPlaylist(p)) }

internal fun Menus.ytPlaylist(p: YtPlaylistRef): ListScreen = menu(p.title, "No songs") {
    val songs = YouTubeSource.playlistSongs(p.id)
    listHead(songs.map { it.toTrack() }) + ytRows(songs)
}

internal fun Menus.artistOnline(name: String): ListScreen = menu(name, "Nothing found") {
    val local = repo.tracks.value.filter { it.artist.equals(name, true) }
    // the artist's own page when YouTube Music knows them by this name
    val ref = runCatching { com.ctify.player.youtube.YtBrowse.searchArtists(name) }.getOrDefault(emptyList())
        .firstOrNull { it.name.equals(name, true) }
    if (ref != null) return@menu artistRows(ref, local)
    coroutineScope {
        val songs = async { runCatching { YouTubeSource.search(name) }.getOrDefault(emptyList()).filter { it.artist.contains(name, true) } }
        val albums = async { runCatching { YouTubeSource.searchAlbums(name) }.getOrDefault(emptyList()).filter { it.subtitle.contains(name, true) } }
        (if (local.isNotEmpty()) listOf(Item("On This Phone") { pod.push(albums(name, local)) }) else emptyList()) +
            albums.await().map { r -> albumItem(r, "Album \u00b7 ${r.subtitle}") } +
            ytRows(songs.await())
    }
}

internal fun Menus.albumItem(r: YtPlaylistRef, sub: String?) = Item(r.title, sub = sub, cover = r.thumbnail, onLong = {
    pod.push(actions(r.title, { YouTubeSource.album(r.id).songs.map { it.toTrack() } },
        download = { YouTubeSource.album(r.id).let { al -> pod.flash(queued(Downloads.enqueue(al.songs, al))) } }))
}) { openAlbum(r) }

internal fun Menus.openAlbum(r: YtPlaylistRef): Unit = pod.push(menu(r.title, "No songs") {
    val al = YouTubeSource.album(r.id)
    listHead(al.songs.map { it.toTrack() }) { pod.flash(queued(Downloads.enqueue(al.songs, al))) } + trackRows(al.songs.map { it.toTrack() }, artist = false)
})

internal fun Menus.artistPage(ref: com.ctify.player.youtube.YtArtistRef): ListScreen =
    menu(ref.name, "Nothing found") { artistRows(ref, repo.tracks.value.filter { it.artist.equals(ref.name, true) }) }

/** Albums, Singles & EPs, Top Songs and Download Discography, from the artist's YouTube Music page. */
internal suspend fun Menus.artistRows(ref: com.ctify.player.youtube.YtArtistRef, local: List<Track>): List<Item> {
    val ar = com.ctify.player.youtube.YtBrowse.artist(ref)
    fun releases(title: String, list: List<com.ctify.player.youtube.YtRelease>) = menu(title, "None") {
        list.map { r -> albumItem(YtPlaylistRef(r.playlistId, r.title, r.subtitle, r.thumbnail), r.subtitle) }
    }
    return listOfNotNull(
        if (local.isNotEmpty()) Item("On This Phone", sub = "${local.size} songs") { pod.push(albums(ref.name, local)) } else null,
        if (ar.albums.isNotEmpty()) Item("Albums", sub = "${ar.albums.size} \u00b7 " + listOfNotNull(ar.albums.lastOrNull()?.year, ar.albums.firstOrNull()?.year).distinct().joinToString("\u2013")) { pod.push(releases("Albums", ar.albums)) } else null,
        if (ar.singles.isNotEmpty()) Item("Singles & EPs", sub = "${ar.singles.size}") { pod.push(releases("Singles & EPs", ar.singles)) } else null,
        ar.topSongs?.let { id -> Item("Top Songs") { pod.push(menu("Top Songs", "No songs") { YouTubeSource.playlistSongs(id).let { l -> listHead(l.map { it.toTrack() }) + ytRows(l) } }) } },
        if (ar.albums.isNotEmpty()) Item("Download Discography", sub = "All ${ar.albums.size} albums") { pod.push(discography(ref.name, ar.albums)) } else null,
    )
}

/** Counts the songs first, then asks before downloading every album. */
internal fun Menus.discography(name: String, albums: List<com.ctify.player.youtube.YtRelease>): ListScreen = menu("Download Discography") {
    val all = coroutineScope { albums.map { r -> async { runCatching { YouTubeSource.album(r.playlistId) }.getOrNull() } }.mapNotNull { it.await() } }
    val songs = all.sumOf { it.songs.size }
    listOf(
        Item("Download $songs Songs", sub = "${all.size} albums by $name", arrow = false) {
            pod.back()
            pod.scope.launch { pod.flash(queued(all.sumOf { Downloads.enqueue(it.songs, it) })) }
        },
        Item("Cancel", arrow = false) { pod.back() },
    ) + all.map { al -> Item(al.title, sub = "${al.songs.size} songs", arrow = false) {} }
}

fun Menus.search(): SearchScreen = SearchScreen(run = ::searchRows).also { it.keyboard = a.controls.profile == Profile.KEYPAD }

// ---------- search by filters ----------


/** Search: type, or combine genre + decade + artist + popularity into one list (e.g. top 90s rock hits). */
internal fun Menus.searchMenu(): ListScreen = menu("Search / Discover") {
    val f = filters
    val closing = filtersClosedAt != 0L
    fun row(label: String, arrow: Boolean = true, sub: String? = null, go: () -> Unit) =
        Item(label, arrow, sub = sub, child = true, shownAt = filtersOpenedAt, hideAt = filtersClosedAt, onSelect = go)
    val group = if (!filtersOpen) emptyList() else listOf(
        row("Genre: " + (f.genre ?: "Any")) { pod.push(pick("Genre", GENRES) { filters = filters.copy(genre = it) }) },
        row("Years: " + (f.scope ?: "Any")) { pod.push(decadePick()) },
        row("Artist: " + (f.artist ?: "Any")) { pod.push(artistPrompt()) },
        row("Most Popular: " + if (f.popular) "On" else "Off", arrow = false) { filters = filters.copy(popular = !f.popular); refresh() },
        row("Show: " + f.kind.label, arrow = false) { filters = filters.copy(kind = Kind.entries[(f.kind.ordinal + 1) % Kind.entries.size]); refresh() },
    ) + if (!f.empty) listOf(row("Clear Filters", arrow = false) { filters = Filters(); refresh() }) else emptyList()
    listOf(
        Item("Search\u2026", sub = f.scope?.let { "Songs from the $it" }, preview = Preview.SEARCH) { pod.push(search()) },
        Item("Filters", arrow = false, sub = f.label, open = filtersOpen && !closing, toggledAt = filtersToggledAt) { toggleFilters() },
    ) + group + Item("Show Results") { pod.push(results(filters)) } + discoverRows()
}


internal fun Menus.toggleFilters() {
    val now = android.os.SystemClock.uptimeMillis()
    if (filtersClosedAt != 0L) return // still shrinking
    filtersToggledAt = now
    if (!filtersOpen) {
        filtersOpen = true; filtersOpenedAt = now; refresh()
    } else {
        // shrink the rows first, then drop them
        filtersClosedAt = now; refresh()
        pod.postDelayed({ filtersOpen = false; filtersClosedAt = 0L; refresh() }, GROW_MS)
    }
}
/** A choice list with "Any" on top; picking returns to the filter menu. */
internal fun Menus.pick(title: String, options: List<String>, set: (String?) -> Unit): ListScreen = menu(title) {
    (listOf<String?>(null) + options).map { o -> Item(o ?: "Any", arrow = false) { set(o); pod.back() } }
}

/** Type an artist; your own artists that match are offered first. */
internal fun Menus.artistPrompt() = SearchScreen("Artist") { q ->
    val mine = repo.tracks.value.map { it.artist }.distinct().filter { it.contains(q, true) }.sortedBy(::sortKey).take(20)
    listOf(Item("Use \u201C$q\u201D", arrow = false) { filters = filters.copy(artist = q); pod.back() }) +
        mine.map { name -> Item(name, arrow = false) { filters = filters.copy(artist = name); pod.back() } }
}.also { it.keyboard = a.controls.profile == Profile.KEYPAD }

internal fun Menus.results(f: Filters): ListScreen = menu(f.label.replaceFirstChar { it.uppercase() }, "Nothing found") {
    when (f.kind) {
        Kind.SONGS -> ytRows(perDecade(f, { it.videoId }) { d -> YouTubeSource.search(mixQuery(f, d)) })
        Kind.ALBUMS -> perDecade(f, { it.id }) { d -> YouTubeSource.searchAlbums(mixQuery(f, d)) }.map { r -> albumItem(r, r.subtitle) }
        Kind.PLAYLISTS -> perDecade(f, { it.id }) { d -> Videos.playlists(mixQuery(f, d)) }.map { p -> playlistItem(p) }
        Kind.VIDEOS -> videoRows(perDecade(f, { it.videoId }) { d -> Videos.musicVideos(mixQuery(f, d)) })
    }
}

/** Decade: pick where it starts, then where it ends (the same one for just that decade). */
internal fun Menus.decadePick(): ListScreen = menu("From") {
    listOf(Item("Any Time", arrow = false) { filters = filters.copy(decade = null, decadeTo = null); pod.back() }) +
        DECADES.map { from ->
            Item(shortDecade(from)) {
                pod.push(menu("${shortDecade(from)} to") {
                    DECADES.filter { it >= from }.map { to ->
                        Item(if (to == from) "Just the ${shortDecade(from)}" else "${shortDecade(from)}\u2013${shortDecade(to)}", arrow = false) {
                            filters = filters.copy(decade = from, decadeTo = to.takeIf { it != from }); pod.back(); pod.back()
                        }
                    }
                })
            }
        }
}

// ---------- music videos ----------

internal fun Menus.videoRows(list: List<YtSong>): List<Item> = list.map { v ->
    Item(v.title, arrow = false, sub = v.artist, cover = v.thumbnail, onLong = { pod.push(videoActions(v)) }) { playVideo(v) }
}

internal fun Menus.playVideo(v: YtSong) = a.startActivity(android.content.Intent(a, VideoActivity::class.java)
    .putExtra(VideoActivity.EXTRA_ID, v.videoId).putExtra(VideoActivity.EXTRA_TITLE, "${v.artist} \u2013 ${v.title}"))

internal fun Menus.videoActions(v: YtSong): ListScreen = actions(v.title, { listOf(v.toTrack()) }, single = true, like = v.toTrack(), artist = v.artist) {
    listOf(
        Item("Watch Video", arrow = false) { pod.back(); playVideo(v) },
        Item("Download Video", arrow = false) { pod.back(); downloadVideo(v) },
    )
}

internal fun Menus.downloadVideo(v: YtSong) {
    pod.flash(if (wifiWait()) "Video waits for Wi-Fi" else "Downloading video\u2026")
    // app-wide scope: leaving the menu must not cancel the download
    videoScope.launch {
        val r = runCatching { Videos.download(a.applicationContext, v) }
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) {
            pod.flash(if (r.isSuccess) "Saved to Music Videos" else r.exceptionOrNull()?.message ?: "Download failed")
        }
    }
}


internal fun Menus.savedVideos(): ListScreen = menu("Music Videos", "No saved videos \u2013 hold select on a video to download it") {
    Videos.saved(a).map { (name, uri) ->
        Item(name, arrow = false) {
            a.startActivity(android.content.Intent(a, VideoActivity::class.java).setData(uri).putExtra(VideoActivity.EXTRA_TITLE, name))
        }
    }
}

internal suspend fun Menus.searchRows(q: String): List<Item> {
    // the Years filter also limits typed searches: songs on the phone by their year tag, online songs one search per decade
    val f = filters.takeIf { it.decade != null }
    val years = f?.years()
    val info = if (years != null) kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { Library.info(a) } else emptyMap()
    val local = repo.tracks.value.filter { it.title.contains(q, true) || it.artist.contains(q, true) || it.album.contains(q, true) }
        .filter { years == null || info[it.id]?.year?.let { y -> y in years } == true }.take(25)
    return coroutineScope {
        val songs = async {
            runCatching {
                if (years == null) YouTubeSource.search(q)
                // dated songs, each found on YouTube (in parallel, keeping Apple's popularity order)
                else datedSongs(q, years).take(25).map { d -> async { com.ctify.player.recommend.SongRadio.find(d.artist, d.title, d.durationMs) } }.mapNotNull { it.await() }.distinctBy { it.videoId }
            }
        }
        val albums = async { runCatching { YouTubeSource.searchAlbums(q) } }
        val artists = async { runCatching { com.ctify.player.youtube.YtBrowse.searchArtists(q) }.getOrDefault(emptyList()) }
        val s = songs.await(); val al = albums.await()
        // with a Years scope the songs are what was asked for, so they come first
        (if (f != null) listOf(Item("Songs from the ${f.scope}", sub = if (s.getOrNull().isNullOrEmpty() && local.isEmpty()) "None found \u2013 try other words" else null, arrow = false) {}) + trackRows(local, artist = true) + ytRows(s.getOrDefault(emptyList())) else trackRows(local, artist = true)) +
            artists.await().take(3).map { r -> Item(r.name, sub = "Artist \u00b7 ${r.subtitle}", cover = r.thumbnail, onLong = {
                pod.push(actions(r.name, { com.ctify.player.youtube.YtBrowse.artist(r).topSongs?.let { id -> YouTubeSource.playlistSongs(id).map { it.toTrack() } }.orEmpty() }))
            }) { pod.push(artistPage(r)) } } +
            al.getOrDefault(emptyList()).take(8).map { r -> albumItem(r, "Album \u00b7 ${r.subtitle}") } +
            (if (f == null) ytRows(s.getOrDefault(emptyList())) else emptyList()) +
            listOf(Item("Music Videos for \u201C$q\u201D") { pod.push(menu("Music Videos", "No videos found") { videoRows(Videos.musicVideos(q)) }) }) +
            // the rest of KeyPod, one row each so a song search stays quick
            listOf(
                Item("Podcasts for \u201C$q\u201D") { pod.push(menu("Podcasts", "No shows found") { showRows(Podcasts.search(q)) }) },
                Item("Radio Stations for \u201C$q\u201D") { pod.push(stations("Radio Stations") { radio.search(com.ctify.player.radio.StationQuery(name = q, limit = 60)).getOrThrow() }) },
                Item("Audiobooks for \u201C$q\u201D") { pod.push(menu("Audiobooks", "No books found") { audioBookRows(Books.audiobooks(text = q)) }) },
                Item("Movies & TV for \u201C$q\u201D") { pod.push(menu("Movies & TV", "Nothing found") { movieRows(q) }) },
            ) +
            if (s.isFailure && al.isFailure) listOf(Item("Online search failed", arrow = false) {}) else emptyList()
    }
}
