package com.keypod

import android.content.Context
import com.ctify.player.net.NetworkGate
import com.ctify.player.player.PlayerHub
import com.ctify.player.radio.StationQuery
import com.ctify.player.radio.StationSort
import com.ctify.player.youtube.YouTubeSource
import com.ctify.player.youtube.YtBrowse
import com.ctify.player.youtube.YtSearch
import com.ctify.player.youtube.YtSong
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

// ---------- search tabs (as ctify's search pills, plus KeyPod's other libraries) ----------

enum class Engine(val label: String, val short: String) {
    ALL("Everything", "All"),
    YT_MUSIC("YouTube Music", "YT Music"),
    CATALOG("Music Catalogue (Deezer)", "Catalogue"),
    YOUTUBE("YouTube", "YouTube"),
    AUDIUS("Audius (independent artists)", "Audius"),
    ARCHIVE("Internet Archive (live, FLAC)", "Archive"),
    PHONE("This Phone", "Phone"),
    RADIO("Radio", "Radio"),
    PODCASTS("Podcasts", "Podcasts"),
    BOOKS("Audiobooks", "Books"),
    MOVIES("Movies & TV", "Movies"),
}

/** The chosen engine and ctify's YouTube filters, kept between searches. */
object SearchPrefs {
    private lateinit var ctx: Context
    fun init(c: Context) { ctx = c.applicationContext }
    private val p get() = ctx.getSharedPreferences("keypod", Context.MODE_PRIVATE)
    var engine: Int
        get() = p.getInt("search_engine", 0).coerceIn(0, Engine.entries.size - 1)
        set(v) = p.edit().putInt("search_engine", v).apply()
    var hideLive: Boolean
        get() = p.getBoolean("hide_live", false)
        set(v) = p.edit().putBoolean("hide_live", v).apply()
    var hideRemixes: Boolean
        get() = p.getBoolean("hide_remixes", false)
        set(v) = p.edit().putBoolean("hide_remixes", v).apply()
    var hideCovers: Boolean
        get() = p.getBoolean("hide_covers", false)
        set(v) = p.edit().putBoolean("hide_covers", v).apply()

    private val LIVE = Regex("""\blive\b|\(live|\[live|unplugged|in concert""", RegexOption.IGNORE_CASE)
    private val REMIX = Regex("""remix|\brmx\b|\bmix\)|sped up|slowed|nightcore|8d audio""", RegexOption.IGNORE_CASE)
    private val COVER = Regex("""\bcover\b|\(cover|tribute|karaoke|instrumental version""", RegexOption.IGNORE_CASE)
    /** ctify's Hide live versions / remixes / covers */
    fun keep(s: YtSong) = !(hideLive && LIVE.containsMatchIn(s.title) || hideRemixes && REMIX.containsMatchIn(s.title) || hideCovers && COVER.containsMatchIn(s.title))
}

/** Search with a row of tabs under the box: pick one before typing, or switch with left / right. */
fun Menus.search(): SearchScreen {
    lateinit var sc: SearchScreen
    sc = SearchScreen("Search") { q -> engineRows(q, Engine.entries[sc.tab]).ifEmpty { listOf(Item("Nothing found", arrow = false, enabled = false) {}) } }
    sc.tabs = Engine.entries.map { it.short }
    sc.tab = SearchPrefs.engine
    sc.onTab = { SearchPrefs.engine = it }
    sc.idle = {
        listOf(Item("Search in:", arrow = false, enabled = false) {}) + Engine.entries.mapIndexed { i, e ->
            Item((if (i == sc.tab) "\u2713 " else "") + e.label, arrow = false, child = true) {
                sc.tab = i; SearchPrefs.engine = i; sc.items = sc.idle(); sc.sel = i + 1; pod.flash("Searching ${e.label}")
            }
        }
    }
    sc.items = sc.idle(); sc.sel = sc.tab + 1
    sc.keyboard = a.controls.profile == Profile.KEYPAD
    return sc
}

internal suspend fun Menus.engineRows(q: String, e: Engine): List<Item> = when (e) {
    Engine.ALL -> everything(q)
    Engine.CATALOG -> coroutineScope {
        val artists = async { runCatching { Catalog.artists(q) }.getOrDefault(emptyList()) }
        val songs = async { runCatching { Catalog.playable(Catalog.songs(q).items) }.getOrDefault(emptyList()) }
        val albums = async { runCatching { Catalog.albums(q) }.getOrDefault(emptyList()) }
        val lists = async { runCatching { Catalog.playlists(q) }.getOrDefault(emptyList()) }
        artists.await().take(3).map { catalogArtistItem(it) } + ytRows(songs.await()) +
            Item("All Songs for \u201C$q\u201D") { pod.push(hitPaged("Songs") { n -> Catalog.songs(q, n) }) } +
            albums.await().take(8).map { catalogAlbumItem(it) } + lists.await().take(8).map { catalogPlaylistItem(it) }
    }
    Engine.AUDIUS -> audiusRows(Direct.audiusSearch(q))
    Engine.ARCHIVE -> archiveRows(Direct.archiveAlbums(q))
    Engine.YT_MUSIC -> coroutineScope {
        val songs = async { runCatching { YtSearch.songs(q).items.filter(SearchPrefs::keep) }.getOrDefault(emptyList()) }
        val albums = async { runCatching { YtSearch.albums(q).items }.getOrDefault(emptyList()) }
        val artists = async { runCatching { YtBrowse.searchArtists(q) }.getOrDefault(emptyList()) }
        val quoted = "\u201C$q\u201D"
        artists.await().take(3).map { r -> Item(r.name, sub = "Artist \u00b7 ${r.subtitle}", cover = r.thumbnail) { pod.push(artistPage(r)) } } +
            ytRows(songs.await().take(15)) + albums.await().take(6).map { albumItem(it, it.subtitle) } + listOf(
            Item("All Songs for $quoted") { pod.push(paged<YtSong>("Songs", "Nothing found", { n -> YtSearch.songs(q, n).let { it.copy(items = it.items.filter(SearchPrefs::keep)) } }) { ytRows(it) }) },
            Item("All Albums for $quoted") { pod.push(albumsFor("Albums", q)) },
            Item("Playlists for $quoted") { pod.push(playlistsFor("Playlists", q)) },
            Item("Music Videos for $quoted") { pod.push(songsFor("Music Videos", q, videos = true)) },
        )
    }
    // every YouTube upload (live sets, rare songs, talks), played as sound
    Engine.YOUTUBE -> ytRows(YouTubeSource.searchVideos(q).filter(SearchPrefs::keep)) +
        Item("Watch as Music Videos") { pod.push(songsFor("Music Videos", q, videos = true)) }
    Engine.PHONE -> {
        val mine = lib().filter { it.title.contains(q, true) || it.artist.contains(q, true) || it.album.contains(q, true) }
        val albums = mine.filter { it.album.contains(q, true) }.groupBy { it.album }
        albums.map { (al, t) -> Item(al, sub = "Album \u00b7 ${t[0].artist}", cover = t[0].coverUri, audio = t[0].uri) { pod.push(songs(al, t)) } } +
            trackRows(mine.take(60), artist = true)
    }
    Engine.RADIO -> stationRows(radio.search(StationQuery(name = q, limit = 80)).getOrThrow())
    Engine.PODCASTS -> coroutineScope {
        val shows = async { runCatching { Podcasts.search(q) }.getOrDefault(emptyList()) }
        val yt = async { runCatching { YtSearch.podcasts(q).items }.getOrDefault(emptyList()) }
        showRows(shows.await()) { Podcasts.rememberSearch(q) } + yt.await().map { p -> playlistItem(p).let { Item(it.label, sub = "YouTube \u00b7 " + (it.sub ?: "podcast"), cover = it.cover, onLong = it.onLong, onSelect = it.onSelect) } }
    }
    Engine.BOOKS -> coroutineScope {
        val lv = async { runCatching { Books.audiobooks(text = q) }.getOrDefault(emptyList()) }
        val ia = async { runCatching { Books.audiobooks(text = q, rows = 40, collection = "audio_bookspoetry") }.getOrDefault(emptyList()) }
        audioBookRows((lv.await() + ia.await()).distinctBy { it.id }) +
            Item("YouTube Audiobooks for \u201C$q\u201D") { pod.push(paged<YtSong>("Audiobooks", "Nothing found", { n -> YtSearch.videos("$q full audiobook", n) }) { ytRows(it) }) }
    }
    Engine.MOVIES -> movieRows(q)
}

/**
 * All: YouTube Music and the phone (with the year filter), then the catalogue's best-matching
 * artists, independent artists on Audius and the Archive's recordings, then one row per other kind.
 */
private suspend fun Menus.everything(q: String): List<Item> = coroutineScope {
    val base = async { searchRows(q) }
    val artists = async { runCatching { Catalog.artists(q).filter { it.title.contains(q, true) || q.contains(it.title, true) }.take(2) }.getOrDefault(emptyList()) }
    val audius = async { runCatching { Direct.audiusSearch(q).take(4) }.getOrDefault(emptyList()) }
    val archive = async { runCatching { Direct.archiveAlbums(q, rows = 4) }.getOrDefault(emptyList()) }
    fun head(t: String) = Item(t, arrow = false, enabled = false) {}
    val extra = artists.await().map { catalogArtistItem(it) } +
        (audius.await().takeIf { it.isNotEmpty() }?.let { listOf(head("Independent artists (Audius)")) + trackRows(it, artist = true) + Item("More on Audius") { pod.push(menu("Audius", "Nothing found") { audiusRows(Direct.audiusSearch(q)) }) } } ?: emptyList()) +
        (archive.await().takeIf { it.isNotEmpty() }?.let { listOf(head("Recordings (Internet Archive)")) + archiveRows(it) } ?: emptyList())
    val rows = base.await()
    // the extra sources go after the songs, before the "for …" links
    val at = rows.indexOfFirst { it.label.startsWith("All Albums for") || it.label.startsWith("Everything for") }.takeIf { it >= 0 } ?: rows.size
    rows.take(at) + extra + rows.drop(at)
}

// ---------- shelf homes ----------

private fun Menus.chip(title: String, go: () -> Unit) = Card(title, go = go)
private fun ytCard(p: com.ctify.player.youtube.YtPlaylistRef, m: Menus) = m.playlistItem(p).card()

/** A shelf home, or the plain list when a Rockbox style is on (styles keep their own simple look). */
private fun Menus.home(title: String, list: () -> ListScreen, shelves: List<Shelf>, later: (suspend () -> List<Shelf>)? = null): Screen =
    if (pod.theme != null) list() else ShelfScreen(title, shelves, later)

private val TINTS = intArrayOf(0xFF3C8CE7.toInt(), 0xFFE0573C.toInt(), 0xFF8E5BD8.toInt(), 0xFF2FA36B.toInt(), 0xFFE39B21.toInt(), 0xFFD6407A.toInt(), 0xFF2B9FB0.toInt(), 0xFF6A7A8C.toInt())
private fun tint(i: Int) = TINTS[i % TINTS.size]

internal fun Menus.discoverHome(): Screen = home("Search / Discover", ::searchMenu, listOf(
    Shelf("", chips = true) {
        listOf(
            chip("Search") { pod.push(search()) },
            chip("Filters & Years") { pod.push(searchMenu()) },
            chip("Genres & Moods") { pod.push(genresAndMoods()) },
            chip("More Genres") { pod.push(moreGenres()) },
        )
    },
    Shelf("Because You Listen To\u2026") {
        // an artist radio for each artist you play or like most
        favouriteArtists().mapNotNull { n -> Catalog.findArtist(n)?.let { id -> Card(n + " Radio", sub = "and artists like them", glyph = n.take(1), tint = tint(n.length)) { pod.push(hitList("$n Radio") { Catalog.artistRadio(id) }) } } }
    },
    Shelf("Artists You Might Like") {
        favouriteArtists(3).mapNotNull { Catalog.findArtist(it) }.flatMap { Catalog.related(it).take(6) }.distinctBy { it.id }.take(16).map { catalogArtistItem(it).card() }
    },
    Shelf("Quick Picks", seeAll = { pod.push(shelf("Quick Picks") { YtBrowse.playlists(YtBrowse.browse("FEmusic_home")) }) }) {
        YtBrowse.playlists(YtBrowse.browse("FEmusic_home")).take(12).map { ytCard(it, this) }
    },
    Shelf("Charts", seeAll = { pod.push(shelf("Charts") { YouTubeSource.charts() }) }) { YouTubeSource.charts().take(12).map { ytCard(it, this) } },
    Shelf("Top Songs Worldwide", seeAll = { pod.push(hitList("Top Songs") { Catalog.chart() }) }) {
        Catalog.chart().take(14).map { h -> Card(h.title, sub = h.artist, cover = h.cover) { pod.push(hitList("Top Songs") { Catalog.chart() }) } }
    },
    Shelf("Charts by Genre", seeAll = { pod.push(catalogGenres()) }) {
        Catalog.GENRES.mapIndexed { i, (g, id) -> Card(g, glyph = g.take(2), tint = tint(i)) { pod.push(hitList("$g Top Songs") { Catalog.chart(id) }) } }
    },
    Shelf("Popular Playlists") { Catalog.chartPlaylists().take(14).map { catalogPlaylistItem(it).card() } },
    Shelf("Top Albums") { Catalog.chartAlbums().take(14).map { catalogAlbumItem(it).card() } },
    Shelf("Independent Artists (Audius)", seeAll = { pod.push(menu("Trending on Audius", "Nothing") { audiusRows(Direct.audiusTrending()) }) }) {
        Direct.audiusTrending().let { all -> trackRows(all.take(14), artist = true).map { it.card() } }
    },
    Shelf("Recordings (Internet Archive)") {
        Direct.ARCHIVE_SHELVES.mapIndexed { i, (n, c) -> Card(n, glyph = n.take(1), tint = tint(i + 2)) { pod.push(musicArchive(n, c)) } }
    },
    Shelf("New Albums") { YtSearch.albumRows(YtBrowse.browse("FEmusic_new_releases_albums")).take(14).map { albumItem(it, it.subtitle).card() } },
    Shelf("Moods & Genres", seeAll = { pod.push(genresAndMoods()) }) {
        YouTubeSource.moodsAndGenres().take(16).mapIndexed { i, c -> Card(c.title, glyph = c.title.take(1), tint = tint(i)) { pod.push(genrePage(c)) } }
    },
    Shelf("Hits by Decade") {
        DECADES.reversed().mapIndexed { i, d -> val n = "Hits of the ${shortDecade(d)}"; Card(n, glyph = shortDecade(d), tint = tint(i + 3)) { pod.push(hitsMenu(n) { hitsFor("${shortDecade(d)} hits") }) } }
    },
))

internal fun Menus.moviesHome(): Screen = home("Movies & TV", ::moviesMenu, listOf(
    Shelf("", chips = true) {
        listOf(
            chip("Search") { pod.push(movieSearch()) },
            chip("Genres") { pod.push(menu("Genres") { Movies.GENRES.map { g -> Item(g) { pod.push(titles(g) { Movies.archive(Movies.archiveGenre(g)) }) } } }) },
            chip("Decades") { pod.push(menu("Decades") { Movies.DECADES.reversed().map { d -> Item(d) { pod.push(titles(d) { Movies.archive(Movies.archiveDecade(d)) }) } } }) },
            chip("Downloaded") { pod.push(savedVideos()) },
            chip("Add-ons") { pod.push(addonsMenu()) },
        )
    },
    Shelf("Most Watched", seeAll = { pod.push(titles("Most Watched") { Movies.archive(Movies.CURATED) }) }) { titleRows(Movies.archive(Movies.CURATED, 14), free = true).map { it.card() } },
) + Movies.SHELVES.map { (name, q) ->
    Shelf(name, seeAll = { pod.push(titles(name) { Movies.archive(q) }) }) { titleRows(Movies.archive(q, 14), free = true).map { it.card() } }
}, later = {
    // each catalogue from the installed add-ons gets its own shelf
    Movies.catalogs().map { c -> Shelf(c.name, seeAll = { pod.push(catalogMenu(c)) }) { titleRows(Movies.catalog(c)).take(14).map { it.card() } } }
})

internal fun Menus.podcastsHome(): Screen = home("Podcasts", ::podcastsMenu, listOf(
    Shelf("", chips = true) {
        listOf(
            chip("Search") { pod.push(podSearch()) },
            chip("YouTube Podcasts") { pod.push(kindSearch("YouTube Podcasts") { q -> YtSearch.podcasts(q).items.map { playlistItem(it) } }) },
            chip("Downloaded") { pod.push(downloadedEpisodes()) },
            chip("Language: " + Podcasts.lang.label) { pod.push(podcastsMenu()) },
            chip("More\u2026") { pod.push(podcastsMenu()) },
        )
    },
    Shelf("New Episodes", seeAll = { pod.push(menu("New Episodes", "Subscribe to shows to see their new episodes here") { episodeRows(Podcasts.newEpisodes()) }) }) {
        episodeRows(Podcasts.newEpisodes().take(14)).map { it.card() }
    },
    Shelf("Subscriptions") { showRows(Podcasts.subscriptions()).map { it.card() } },
    Shelf("Top Shows \u00b7 " + Podcasts.lang.label, seeAll = { pod.push(topShows()) }) { showRows(Podcasts.top(null)).take(14).map { it.card() } },
) + Podcasts.GENRES.take(8).map { g ->
    Shelf("Top in " + g.first, seeAll = { pod.push(menu(g.first, "No shows") { showRows(Podcasts.top(g)) }) }) { showRows(Podcasts.top(g)).take(12).map { it.card() } }
})

private val RADIO_SHELVES = listOf("Pop", "Rock", "Jazz", "News", "Classical", "Dance", "Hip Hop", "Talk")

internal fun Menus.radioHome(): Screen = home("Radio", ::radioMenu, listOf(
    Shelf("", chips = true) {
        listOf(
            chip("Random Station") { randomStation() },
            chip("Search") { pod.push(search().also { it.tab = Engine.RADIO.ordinal; it.items = it.idle() }) },
            chip("Genres") { pod.push(radioMenu()) },
            chip("Countries") { pod.push(menu("Countries") { radio.countries().getOrThrow().map { c -> Item(c.name) { pod.push(stations(c.name) { radio.search(StationQuery(countryCode = c.code, limit = 100)).getOrThrow() }) } } }) },
            chip("Heard on Radio") { pod.push(heard()) },
        )
    },
    Shelf("Favorites") { stationRows(radio.favorites.first()).map { it.card() } },
    Shelf("Recently Played") { stationRows(radio.recents.first()).map { it.card() } },
    Shelf("Popular", seeAll = { pod.push(stations("Popular") { radio.search(StationQuery(sort = StationSort.VOTES, limit = 80)).getOrThrow() }) }) {
        stationRows(radio.search(StationQuery(sort = StationSort.VOTES, limit = 14)).getOrThrow()).map { it.card() }
    },
    Shelf("Trending") { stationRows(radio.search(StationQuery(sort = StationSort.TREND, limit = 14)).getOrThrow()).map { it.card() } },
) + RADIO_SHELVES.map { g ->
    Shelf(g, seeAll = { pod.push(stations(g) { radio.search(StationQuery(tags = listOf(g.lowercase()), limit = 100)).getOrThrow() }) }) {
        stationRows(radio.search(StationQuery(tags = listOf(g.lowercase()), limit = 14)).getOrThrow()).map { it.card() }
    }
})

/** Radio's dice: any working station from anywhere, then Now Playing. */
internal fun Menus.randomStation() {
    if (NetworkGate.offline.value) return pod.toast("Offline Mode is on")
    pod.toast("Tuning in\u2026")
    pod.scope.launch {
        val list = radio.search(StationQuery(sort = StationSort.RANDOM, limit = 20)).getOrNull().orEmpty().filter { it.streamUrl.isNotBlank() }
        if (list.isEmpty()) return@launch pod.toast("No station answered \u2013 try again")
        if (PlayerHub.remote == null) return@launch pod.flash("Player is starting\u2026")
        PlayerHub.playStations(list, 0)
        pod.push(NowPlaying())
    }
}
