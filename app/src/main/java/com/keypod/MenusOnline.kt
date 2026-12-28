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
    head(uiText("Browse")),
    Item(uiText("Genres"), sub = uiText("Famous first, more niche as you scroll")) { pod.push(tagGenres()) },
    Item(uiText("Moods")) { pod.push(moods()) },
    Item(uiText("Decades")) { pod.push(decades()) },
    Item(uiText("Live & Rare Recordings"), sub = uiText("Concerts, netlabels, 78s (Internet Archive)")) { pod.push(liveAndRare()) },
    Item(uiText("Independent Artists"), sub = uiText("Their own uploads (Audius)")) { pod.push(independent()) },
)

internal fun Menus.decadeHits() = DECADES.reversed().map { d ->
    Item(uiFormat("Hits of the {0}", shortDecade(d))) { pod.push(hitsMenu(uiFormat("Hits of the {0}", shortDecade(d))) { hitsFor("${shortDecade(d)} hits") }) }
}

internal fun Menus.shelf(title: String, get: suspend () -> List<YtPlaylistRef>) = menu(title, uiText("Nothing here")) {
    get().map { p -> playlistItem(p) }
}

internal fun Menus.playlistItem(p: YtPlaylistRef) = Item(p.title, sub = p.subtitle.ifBlank { null }, cover = p.thumbnail,
    onLong = { pod.push(actions(p.title, { YouTubeSource.playlistSongs(p.id).map { it.toTrack() } })) }) { pod.push(ytPlaylist(p)) }

internal fun Menus.ytPlaylist(p: YtPlaylistRef): ListScreen = menu(p.title, uiText("No songs")) {
    val songs = YouTubeSource.playlistSongs(p.id)
    listHead(songs.map { it.toTrack() }) + ytRows(songs)
}

internal fun Menus.artistOnline(name: String): ListScreen = menu(name, uiText("Nothing found")) {
    val local = repo.tracks.value.filter { it.artist.equals(name, true) }
    // the artist's own page when YouTube Music knows them by this name
    val ref = runCatching { com.ctify.player.youtube.YtBrowse.searchArtists(name) }.getOrDefault(emptyList())
        .firstOrNull { it.name.equals(name, true) }
    if (ref != null) return@menu artistRows(ref, local)
    coroutineScope {
        val songs = async { runCatching { YtSearch.songs(name).items }.getOrDefault(emptyList()).filter { it.artist.contains(name, true) } }
        val albums = async { runCatching { YtSearch.albums(name).items }.getOrDefault(emptyList()).filter { it.subtitle.contains(name, true) } }
        (if (local.isNotEmpty()) listOf(Item(uiText("On This Phone")) { pod.push(albums(name, local)) }) else emptyList()) +
            albums.await().map { r -> albumItem(r, "Album \u00b7 ${r.subtitle}") } +
            ytRows(songs.await())
    }
}

internal fun Menus.albumItem(r: YtPlaylistRef, sub: String?) = Item(r.title, sub = sub, cover = r.thumbnail, onLong = {
    pod.push(actions(r.title, { YouTubeSource.album(r.id).songs.map { it.toTrack() } },
        download = { YouTubeSource.album(r.id).let { al -> pod.flash(queued(Downloads.enqueue(al.songs, al))) } }))
}) { openAlbum(r) }

internal fun Menus.openAlbum(r: YtPlaylistRef): Unit = pod.push(menu(r.title, uiText("No songs")) {
    val al = YouTubeSource.album(r.id)
    listHead(al.songs.map { it.toTrack() }) { pod.flash(queued(Downloads.enqueue(al.songs, al))) } + trackRows(al.songs.map { it.toTrack() }, artist = false)
})

internal fun Menus.artistPage(ref: com.ctify.player.youtube.YtArtistRef): ListScreen =
    menu(ref.name, uiText("Nothing found")) { artistRows(ref, repo.tracks.value.filter { it.artist.equals(ref.name, true) }) }

/** Albums, Singles & EPs, Top Songs and Download Discography, from the artist's YouTube Music page. */
internal suspend fun Menus.artistRows(ref: com.ctify.player.youtube.YtArtistRef, local: List<Track>): List<Item> {
    val ar = com.ctify.player.youtube.YtBrowse.artist(ref)
    fun releases(title: String, list: List<com.ctify.player.youtube.YtRelease>) = menu(title, uiText("None")) {
        list.map { r -> albumItem(YtPlaylistRef(r.playlistId, r.title, r.subtitle, r.thumbnail), r.subtitle) }
    }
    return listOfNotNull(
        if (local.isNotEmpty()) Item(uiText("On This Phone"), sub = uiFormat("{0} songs", local.size)) { pod.push(albums(ref.name, local)) } else null,
        if (ar.albums.isNotEmpty()) Item(uiText("Albums"), sub = "${ar.albums.size} \u00b7 " + listOfNotNull(ar.albums.lastOrNull()?.year, ar.albums.firstOrNull()?.year).distinct().joinToString("\u2013")) { pod.push(releases(uiText("Albums"), ar.albums)) } else null,
        if (ar.singles.isNotEmpty()) Item(uiText("Singles & EPs"), sub = "${ar.singles.size}") { pod.push(releases(uiText("Singles & EPs"), ar.singles)) } else null,
        ar.topSongs?.let { id -> Item(uiText("Top Songs")) { pod.push(menu(uiText("Top Songs"), uiText("No songs")) { YouTubeSource.playlistSongs(id).let { l -> listHead(l.map { it.toTrack() }) + ytRows(l) } }) } },
        if (ar.albums.isNotEmpty()) Item(uiText("Download Discography"), sub = uiFormat("All {0} albums", ar.albums.size)) { pod.push(discography(ref.name, ar.albums)) } else null,
    )
}

/** Counts the songs first, then asks before downloading every album. */
internal fun Menus.discography(name: String, albums: List<com.ctify.player.youtube.YtRelease>): ListScreen = menu(uiText("Download Discography")) {
    val all = coroutineScope { albums.map { r -> async { runCatching { YouTubeSource.album(r.playlistId) }.getOrNull() } }.mapNotNull { it.await() } }
    val songs = all.sumOf { it.songs.size }
    listOf(
        Item(uiFormat("Download {0} Songs", songs), sub = uiFormat("{0} albums by {1}", all.size, name), arrow = false) {
            pod.back()
            pod.scope.launch { pod.flash(queued(all.sumOf { Downloads.enqueue(it.songs, it) })) }
        },
        Item(uiText("Cancel"), arrow = false) { pod.back() },
    ) + all.map { al -> Item(al.title, sub = uiFormat("{0} songs", al.songs.size), arrow = false, enabled = false) {} }
}


// ---------- search by filters ----------


/** Search / Discover: Search…, Jump Back In, the one-row Mix, then Browse. Nothing is picked for you. */
internal fun Menus.searchMenu(): ListScreen = menu(uiText("Search / Discover")) {
    val recent = SearchPrefs.recent().take(3)
    val last = SearchPrefs.lastOpened?.split("|")?.takeIf { it.size >= 2 }
    val back = recent.map { q ->
        Item(q, arrow = false, icon = "Recent") { val sc = search(); pod.push(sc); pod.searchFor(sc, q) }
    } + listOfNotNull(last?.let { (kind, name) ->
        val tag = last.getOrNull(2).orEmpty()
        if (kind == "Artist") Item(name, icon = "Artist", value = uiText(kind)) { pod.push(fmArtist(name)) }
        else Item(name, dot = if (kind == "Genre") Tints.genre(name) else null, icon = if (kind == "Genre") null else if (kind == "Mood") "Moods" else "Decades", value = uiText(kind)) { pod.push(tagPage(name, tag.ifBlank { name.lowercase() })) }
    })
    listOf(Item(uiText("Search\u2026"), icon = "Search", preview = Preview.SEARCH) { pod.push(search()) }) +
        (if (back.isEmpty()) emptyList() else listOf(head(uiText("Jump Back In"))) + back) +
        listOf(head(uiText("Discover")), mixRow()) +
        listOf(
            Item(uiText("Genres"), icon = "Genres") { pod.push(tagGenres()) },
            Item(uiText("Moods"), icon = "Moods") { pod.push(moods()) },
            Item(uiText("Decades"), icon = "Decades") { pod.push(decades()) },
            Item(uiText("Live & Rare Recordings"), icon = "Live") { pod.push(liveAndRare()) },
            Item(uiText("Independent Artists"), icon = "Independent") { pod.push(independent()) },
        )
}

/** the decades the Mix offers, oldest first */
private val MIX_DECADES = DECADES

/**
 * Mix in one row: "Mix: Rock · 90s–2000s · Any artist". Select steps through Genre, From, To and
 * Artist, each rolled in place; after Artist the mix opens. Menu cancels and keeps what was there.
 */
private suspend fun Menus.mixRow(): Item {
    val f = filters
    val years = f.decade?.let { shortDecade(it) + (f.decadeTo?.takeIf { t -> t != it }?.let { t -> "\u2013" + shortDecade(t) } ?: "") } ?: "Any years"
    val summary = listOf(f.genre ?: "Any genre", years, f.artist ?: "Any artist").joinToString(" \u00b7 ")
    fun step(n: Int) { mixStep = n; (pod.top as? ListScreen)?.let { it.autoCycle = it.sel }; refresh() }
    val cancel = { mixStep = -1; refresh() }
    return when (mixStep) {
        0 -> Item(uiText("Mix \u00b7 Genre: ") + uiText(f.genre ?: "Any"), arrow = false, icon = "Mix", choices = genreChoices.map(::uiText),
            choice = f.genre?.let { genreChoices.indexOf(it) }?.coerceAtLeast(0) ?: 0, onCancel = cancel,
            onChoose = { i -> filters = filters.copy(genre = genreChoices[i].takeIf { i > 0 }, artist = null, picked = null); step(1) }) {}
        1 -> {
            val c = listOf("Any years") + MIX_DECADES.map(::shortDecade)
            Item(uiText("Mix \u00b7 From: ") + (f.decade?.let(::shortDecade) ?: "Any"), arrow = false, icon = "Mix", choices = c.map(::uiText),
                choice = f.decade?.let { MIX_DECADES.indexOf(it) + 1 }?.coerceAtLeast(0) ?: 0, onCancel = cancel,
                onChoose = { i ->
                    if (i == 0) { filters = filters.copy(decade = null, decadeTo = null, picked = null); step(3) }
                    else {
                        val from = MIX_DECADES[i - 1]
                        // keep the old "To" when it still comes after the new "From"
                        val to = filters.decadeTo?.takeIf { it >= from } ?: from
                        filters = filters.copy(decade = from, decadeTo = to, picked = null); step(2)
                    }
                }) {}
        }
        2 -> {
            val from = f.decade ?: MIX_DECADES.first()
            val c = MIX_DECADES.filter { it >= from }
            Item(uiText("Mix \u00b7 To: ") + shortDecade(f.decadeTo ?: from), arrow = false, icon = "Mix", choices = c.map(::shortDecade),
                choice = c.indexOf(f.decadeTo ?: from).coerceAtLeast(0), onCancel = cancel,
                onChoose = { i -> filters = filters.copy(decadeTo = c[i]); step(3) }) {}
        }
        3 -> {
            val names = runCatching {
                (if (f.genre != null) com.ctify.player.lastfm.LastFm.tagArtists(tagFor(f.genre), 1, 60) else com.ctify.player.lastfm.LastFm.globalArtists()).map { it.name }
            }.getOrDefault(emptyList())
            val c = listOf("Any artist") + listOfNotNull(f.artist?.takeIf { it !in names }) + names + "Type a Name\u2026"
            Item(uiText("Mix \u00b7 Artist: ") + (f.artist ?: uiText("Any")), arrow = false, icon = "Mix", choices = c.mapIndexed { i, name -> if (i == 0 || i == c.lastIndex) uiText(name) else name },
                choice = f.artist?.let { c.indexOf(it) }?.coerceAtLeast(0) ?: 0, onCancel = cancel,
                onChoose = { i ->
                    mixStep = -1
                    when (i) {
                        c.size - 1 -> { refresh(); pod.push(artistPrompt { pod.push(results(filters)) }) }
                        else -> { filters = filters.copy(artist = c[i].takeIf { i > 0 }, kind = Kind.SONGS); refresh(); pod.push(results(filters)) }
                    }
                }) {}
        }
        else -> Item(uiText("Mix"), sub = summary, icon = "Mix", arrow = false) { step(0) }
    }
}

/** A choice list with "Any" on top; picking returns to the filter menu. */
internal fun Menus.pick(title: String, options: List<String>, set: (String?) -> Unit): ListScreen = menu(title) {
    (listOf<String?>(null) + options).map { o -> Item(o ?: "Any", arrow = false) { set(o); pod.back() } }
}

/** Type an artist; your own artists that match are offered first. */
private val genreChoices = listOf("Any") + MAIN_GENRES.map { it.first } + GENRES.filter { g -> MAIN_GENRES.none { it.first.equals(g, true) } }.sorted()


/** Years: tick any decades (select toggles), Any Time clears them. */

internal fun Menus.artistPrompt(then: () -> Unit = {}) = SearchScreen(uiText("Artist")) { q ->
    val mine = repo.tracks.value.map { it.artist }.distinct().filter { it.contains(q, true) }.sortedBy(::sortKey).take(20)
    listOf(Item(uiFormat("Use “{0}”", q), arrow = false) { filters = filters.copy(artist = q); pod.back(); then() }) +
        mine.map { name -> Item(name, arrow = false) { filters = filters.copy(artist = name); pod.back(); then() } }
}.also { it.keyboard = a.controls.profile == Profile.KEYPAD }

/** The mix: real songs or albums for the genre and years (Last.fm tags like "90s rock"), each decade in turns, endless. */
internal fun Menus.results(f: Filters): ListScreen {
    val title = f.label.replaceFirstChar { it.uppercase() }
    return when (f.kind) {
        Kind.SONGS -> endless<YtSong>(title, { it.videoId }, Order.default.pages { p -> perDecade(f, { it.videoId }) { d -> Catalog.playable(mixSongs(f, d, p).map(::Song)) } }) { l ->
            listHead(l.map { t -> t.toTrack() }) + ytRows(l)
        }
        Kind.ALBUMS -> endless<com.ctify.player.lastfm.LastFm.Album>(title, { (it.artist + "|" + it.name).lowercase() }, Order.default.pages { p ->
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
        Item(uiText("Watch Video"), arrow = false) { pod.back(); playVideo(v) },
        Item(uiText("Download Video"), arrow = false) { pod.back(); downloadVideo(v) },
    )
}

internal fun Menus.downloadVideo(v: YtSong) {
    pod.flash(if (wifiWait()) uiText("Video waits for Wi-Fi") else uiText("Downloading video\u2026"))
    // app-wide scope: leaving the menu must not cancel the download
    videoScope.launch {
        val r = runCatching { Videos.download(a.applicationContext, v) }
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) {
            pod.flash(if (r.isSuccess) uiText("Saved to Music Videos") else r.exceptionOrNull()?.message ?: uiText("Download failed"))
        }
    }
}


internal fun Menus.savedVideos(): ListScreen = menu(uiText("Music Videos"), uiText("No saved videos \u2013 hold select on a video to download it")) {
    val saved = Videos.saved(a)
    listOf(Item(uiText("Search Music Videos\u2026"), preview = Preview.SEARCH) {
        pod.push(kindSearch(uiText("Search Music Videos")) { q ->
            saved.filter { it.first.contains(q, true) }.map { (name, uri) -> savedVideoItem(name, uri) } +
                videoRows(YtSearch.videos(q).items.take(15)) + Item(uiFormat("All Music Videos for {0}", "\u201C$q\u201D")) { pod.push(songsFor(uiText("Music Videos"), q, videos = true)) }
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
    return listOf(Item(uiFormat("Songs from the {0}", uiText(f.scope.orEmpty())), sub = if (s.getOrNull().isNullOrEmpty() && local.isEmpty()) uiText("None found – try other words") else null, arrow = false, enabled = false) {}) +
        trackRows(local, artist = true) + ytRows(s.getOrDefault(emptyList())) +
        listOf(Item(uiFormat("Everything for {0}", "\u201C$q\u201D"), sub = uiText("Without the years")) { pod.push(menu(uiText("Search"), uiText("Nothing found")) { onlineRows(q, emptyList()) }) })
}
