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
import com.ctify.player.youtube.YtSearch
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

/** Browsing, under the search rows: real artists by genre, mood and decade, nothing chosen for you. */
internal fun Menus.discoverRows(): List<Item> = listOf(
    head("Browse"),
    Item("Genres", sub = "Famous first, more niche as you scroll") { pod.push(tagGenres()) },
    Item("Moods") { pod.push(moods()) },
    Item("Decades") { pod.push(decades()) },
    Item("Live & Rare Recordings", sub = "Concerts, netlabels, 78s (Internet Archive)") { pod.push(liveAndRare()) },
    Item("Independent Artists", sub = "Their own uploads (Audius)") { pod.push(independent()) },
)

internal fun Menus.decadeHits() = DECADES.reversed().map { d ->
    Item("Hits of the ${shortDecade(d)}") { pod.push(hitsMenu("Hits of the ${shortDecade(d)}") { hitsFor("${shortDecade(d)} hits") }) }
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
        val songs = async { runCatching { YtSearch.songs(name).items }.getOrDefault(emptyList()).filter { it.artist.contains(name, true) } }
        val albums = async { runCatching { YtSearch.albums(name).items }.getOrDefault(emptyList()).filter { it.subtitle.contains(name, true) } }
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
    ) + all.map { al -> Item(al.title, sub = "${al.songs.size} songs", arrow = false, enabled = false) {} }
}


// ---------- search by filters ----------


/** Search: type, or combine genre + decade + artist + popularity into one list (e.g. top 90s rock hits). */
internal fun Menus.searchMenu(): ListScreen = menu("Search / Discover") {
    val f = filters
    val closing = filtersClosedAt != 0L
    fun row(label: String, arrow: Boolean = true, sub: String? = null, go: () -> Unit) =
        Item(label, arrow, sub = sub, child = true, shownAt = filtersOpenedAt, hideAt = filtersClosedAt, onSelect = go)
    val group = if (!filtersOpen) emptyList() else listOfNotNull(
        // Genre, Artist and Show are chosen in place: select, turn the wheel, select
        Item("Genre: " + (f.genre ?: "Any"), arrow = false, child = true, shownAt = filtersOpenedAt, hideAt = filtersClosedAt,
            choices = genreChoices, choice = f.genre?.let { genreChoices.indexOf(it) }?.coerceAtLeast(0) ?: 0,
            onChoose = { i -> filters = filters.copy(genre = genreChoices[i].takeIf { i > 0 }, artist = null); refresh() }) {},
        row("Years: " + (f.scope ?: "Any"), sub = "Pick one or more decades") { pod.push(decadePicker()) },
        artistRow(f),
        Item("Show: " + f.kind.label, arrow = false, child = true, shownAt = filtersOpenedAt, hideAt = filtersClosedAt,
            choices = Kind.entries.map { it.label }, choice = f.kind.ordinal, onChoose = { i -> filters = filters.copy(kind = Kind.entries[i]); refresh() }) {},
        // ctify's YouTube filters, for typed searches too
        row("Hide Live Versions: " + if (SearchPrefs.hideLive) "On" else "Off", arrow = false) { SearchPrefs.hideLive = !SearchPrefs.hideLive; refresh() },
        row("Hide Remixes: " + if (SearchPrefs.hideRemixes) "On" else "Off", arrow = false) { SearchPrefs.hideRemixes = !SearchPrefs.hideRemixes; refresh() },
        row("Hide Covers: " + if (SearchPrefs.hideCovers) "On" else "Off", arrow = false) { SearchPrefs.hideCovers = !SearchPrefs.hideCovers; refresh() },
    ) + if (!f.empty) listOf(row("Clear Filters", arrow = false) { filters = Filters(); refresh() }) else emptyList()
    listOf(
        Item("Search\u2026", sub = f.scope?.let { "Songs from the $it" } ?: "Songs, artists, albums, videos and more", preview = Preview.SEARCH) { pod.push(search()) },
        Item("Mix by Genre & Years", arrow = false, sub = if (f.empty) "e.g. 90s rock, 70s to 90s soul" else f.label, open = filtersOpen && !closing, toggledAt = filtersToggledAt) { toggleFilters() },
    ) + group + (if (filtersOpen || !f.empty) listOf(Item("Show the Mix", sub = f.label) { pod.push(results(filters)) }) else emptyList()) + discoverRows()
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
private val genreChoices = listOf("Any") + MAIN_GENRES.map { it.first } + GENRES.filter { g -> MAIN_GENRES.none { it.first.equals(g, true) } }.sorted()

/** Artist in place: the best known artists of the chosen genre (or of all music), then typing a name */
private suspend fun Menus.artistRow(f: Filters): Item {
    val names = runCatching {
        (if (f.genre != null) com.ctify.player.lastfm.LastFm.tagArtists(tagFor(f.genre), 1, 60) else com.ctify.player.lastfm.LastFm.globalArtists()).map { it.name }
    }.getOrDefault(emptyList())
    val choices = listOf("Any") + listOfNotNull(f.artist?.takeIf { it !in names }) + names + "Type a Name\u2026"
    return Item("Artist: " + (f.artist ?: "Any"), arrow = false, child = true, shownAt = filtersOpenedAt, hideAt = filtersClosedAt,
        choices = choices, choice = f.artist?.let { choices.indexOf(it) }?.coerceAtLeast(0) ?: 0,
        onChoose = { i ->
            when (i) {
                0 -> { filters = filters.copy(artist = null); refresh() }
                choices.size - 1 -> pod.push(artistPrompt())
                else -> { filters = filters.copy(artist = choices[i]); refresh() }
            }
        }) {}
}

/** Years: tick any decades (select toggles), Any Time clears them. */
internal fun Menus.decadePicker(): ListScreen = menu("Years") {
    val on = filters.decades.toSet()
    listOf(Item((if (on.isEmpty()) "\u2713 " else "") + "Any Time", arrow = false) { filters = filters.copy(decade = null, decadeTo = null, picked = null); refresh() }) +
        DECADES.reversed().map { d ->
            Item((if (d in on) "\u2713 " else "") + shortDecade(d), arrow = false) {
                val next = (if (d in on) on - d else on + d).sorted()
                filters = filters.copy(decade = next.firstOrNull(), decadeTo = null, picked = next.ifEmpty { null }); refresh()
            }
        } + Item("Done") { pod.back() }
}

internal fun Menus.artistPrompt() = SearchScreen("Artist") { q ->
    val mine = repo.tracks.value.map { it.artist }.distinct().filter { it.contains(q, true) }.sortedBy(::sortKey).take(20)
    listOf(Item("Use \u201C$q\u201D", arrow = false) { filters = filters.copy(artist = q); pod.back() }) +
        mine.map { name -> Item(name, arrow = false) { filters = filters.copy(artist = name); pod.back() } }
}.also { it.keyboard = a.controls.profile == Profile.KEYPAD }

/** The mix: real songs or albums for the genre and years (Last.fm tags like "90s rock"), each decade in turns, endless. */
internal fun Menus.results(f: Filters): ListScreen {
    val title = f.label.replaceFirstChar { it.uppercase() }
    return when (f.kind) {
        Kind.SONGS -> endless<YtSong>(title, { it.videoId }, { p -> perDecade(f, { it.videoId }) { d -> Catalog.playable(mixSongs(f, d, p).map(::Song)) } }) { l ->
            listHead(l.map { t -> t.toTrack() }) + ytRows(l)
        }
        Kind.ALBUMS -> endless<com.ctify.player.lastfm.LastFm.Album>(title, { (it.artist + "|" + it.name).lowercase() }, { p ->
            perDecade(f, { (it.artist + "|" + it.name).lowercase() }) { d -> mixAlbums(f, d, p) }
        }) { l -> l.map { fmAlbumItem(it) } }
    }
}

/** the tags to ask for: "90s rock", else the decade or the genre alone; an artist means their own songs */
private fun mixTags(f: Filters, d: String?): List<String> {
    val dec = d?.let(::shortDecade)?.lowercase(); val g = f.genre?.let(::tagFor)
    return listOfNotNull(if (dec != null && g != null) "$dec $g" else null, dec, g).ifEmpty { listOf("pop") }
}

/** the first tag with enough songs decides; later pages keep using it so the list doesn't jump between tags */
private val mixTagUsed = HashMap<String, String>()

private suspend fun mixSongs(f: Filters, d: String?, page: Int): List<com.ctify.player.lastfm.LastFm.Song> {
    f.artist?.let { return com.ctify.player.lastfm.LastFm.artistTracks(it, page, 25) }
    val key = "s|" + mixTags(f, d).joinToString()
    mixTagUsed[key]?.let { return runCatching { com.ctify.player.lastfm.LastFm.tagTracks(it, page, 25) }.getOrDefault(emptyList()) }
    for (t in mixTags(f, d)) runCatching { com.ctify.player.lastfm.LastFm.tagTracks(t, page, 25) }.getOrNull()?.takeIf { it.size >= 10 }?.let { mixTagUsed[key] = t; return it }
    return emptyList()
}

private suspend fun mixAlbums(f: Filters, d: String?, page: Int): List<com.ctify.player.lastfm.LastFm.Album> {
    f.artist?.let { return if (page == 1) com.ctify.player.lastfm.LastFm.artistAlbums(it) else emptyList() }
    val key = "a|" + mixTags(f, d).joinToString()
    mixTagUsed[key]?.let { return runCatching { com.ctify.player.lastfm.LastFm.tagAlbums(it, page, 30) }.getOrDefault(emptyList()) }
    for (t in mixTags(f, d)) runCatching { com.ctify.player.lastfm.LastFm.tagAlbums(t, page, 30) }.getOrNull()?.takeIf { it.size >= 5 }?.let { mixTagUsed[key] = t; return it }
    return emptyList()
}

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
    val saved = Videos.saved(a)
    listOf(Item("Search Music Videos\u2026", preview = Preview.SEARCH) {
        pod.push(kindSearch("Search Music Videos") { q ->
            saved.filter { it.first.contains(q, true) }.map { (name, uri) -> savedVideoItem(name, uri) } +
                videoRows(YtSearch.videos(q).items.take(15)) + Item("All Music Videos for \u201C$q\u201D") { pod.push(songsFor("Music Videos", q, videos = true)) }
        })
    }) + saved.map { (name, uri) -> savedVideoItem(name, uri) }
}

internal fun Menus.savedVideoItem(name: String, uri: android.net.Uri) = Item(name, arrow = false) {
    a.startActivity(android.content.Intent(a, VideoActivity::class.java).setData(uri).putExtra(VideoActivity.EXTRA_TITLE, name))
}

internal suspend fun Menus.searchRows(q: String): List<Item> {
    // the Years filter also limits typed searches: songs on the phone by their year tag, online songs one search per decade
    val f = filters.takeIf { it.decade != null }
    val years = f?.years()
    val info = if (years != null) kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { Library.info(a) } else emptyMap()
    val local = repo.tracks.value.filter { it.title.contains(q, true) || it.artist.contains(q, true) || it.album.contains(q, true) }
        .filter { years == null || info[it.id]?.year?.let { y -> y in years } == true }.take(25)
    if (years == null) return onlineRows(q, local)
    // dated songs, each found on YouTube (in parallel, keeping Apple's popularity order)
    val s = runCatching { coroutineScope { datedSongs(q, years).take(25).map { d -> async { com.ctify.player.recommend.SongRadio.find(d.artist, d.title, d.durationMs) } }.mapNotNull { it.await() }.distinctBy { it.videoId } } }
    return listOf(Item("Songs from the ${f.scope}", sub = if (s.getOrNull().isNullOrEmpty() && local.isEmpty()) "None found \u2013 try other words" else null, arrow = false, enabled = false) {}) +
        trackRows(local, artist = true) + ytRows(s.getOrDefault(emptyList())) +
        listOf(Item("Everything for \u201C$q\u201D", sub = "Without the years") { pod.push(menu("Search", "Nothing found") { onlineRows(q, emptyList()) }) })
}
