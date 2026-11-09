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
import kotlinx.coroutines.launch
import org.json.JSONArray

/** What to look for, as tabs under the search box (left / right). All shows a little of each. */
enum class Tab(val label: String) {
    ALL("All"), SONGS("Songs"), ARTISTS("Artists"), ALBUMS("Albums"), PLAYLISTS("Playlists"), VIDEOS("Videos"),
    PODCASTS("Podcasts"), RADIO("Radio"), BOOKS("Audiobooks"), MOVIES("Movies & TV"), PHONE("On Phone"),
}

/** Search settings kept between visits: the YouTube filters and recent searches. */
object SearchPrefs {
    private lateinit var ctx: Context
    fun init(c: Context) { ctx = c.applicationContext }
    private val p get() = ctx.getSharedPreferences("keypod", Context.MODE_PRIVATE)
    var hideLive: Boolean
        get() = p.getBoolean("hide_live", false)
        set(v) = p.edit().putBoolean("hide_live", v).apply()
    var hideRemixes: Boolean
        get() = p.getBoolean("hide_remixes", false)
        set(v) = p.edit().putBoolean("hide_remixes", v).apply()
    var hideCovers: Boolean
        get() = p.getBoolean("hide_covers", false)
        set(v) = p.edit().putBoolean("hide_covers", v).apply()

    fun recent(): List<String> = runCatching { JSONArray(p.getString("recent_searches", "[]")).let { a -> (0 until a.length()).map { a.getString(it) } } }.getOrDefault(emptyList())
    fun remember(q: String) {
        val l = (listOf(q.trim()) + recent().filterNot { it.equals(q.trim(), true) }).take(10)
        p.edit().putString("recent_searches", JSONArray(l).toString()).apply()
    }
    fun clearRecent() = p.edit().remove("recent_searches").apply()

    private val LIVE = Regex("""\blive\b|\(live|\[live|unplugged|in concert""", RegexOption.IGNORE_CASE)
    private val REMIX = Regex("""remix|\brmx\b|\bmix\)|sped up|slowed|nightcore|8d audio""", RegexOption.IGNORE_CASE)
    private val COVER = Regex("""\bcover\b|\(cover|tribute|karaoke|instrumental version""", RegexOption.IGNORE_CASE)
    /** ctify's Hide live versions / remixes / covers */
    fun keep(s: YtSong) = !(hideLive && LIVE.containsMatchIn(s.title) || hideRemixes && REMIX.containsMatchIn(s.title) || hideCovers && COVER.containsMatchIn(s.title))
}

/** a grey section title in a list; the wheel passes over it */
internal fun head(label: String) = Item(label, arrow = false, header = true) {}

/** the same row, also remembering the search it came from */
private fun Item.remembering(q: String) = Item(label, arrow, onLong?.let { f -> { SearchPrefs.remember(q); f() } }, sub, cover, audio, trackId, preview,
    marks = marks, enabled = enabled, why = why, header = header) { if (!header) SearchPrefs.remember(q); onSelect() }

/** Search: type, results come in sections; the tabs narrow it to one kind. Before typing: recent searches. */
fun Menus.search(start: Tab = Tab.ALL): SearchScreen {
    lateinit var sc: SearchScreen
    sc = SearchScreen("Search") { q ->
        tabRows(q, Tab.entries[sc.tab]) { t -> sc.tab = t.ordinal; pod.searchFor(sc, sc.query.toString()) }
            .map { it.remembering(q) }.ifEmpty { listOf(Item("Nothing found \u2013 try other words or another tab", arrow = false, enabled = false) {}) }
    }
    sc.tabs = Tab.entries.map { it.label }
    sc.tab = start.ordinal
    sc.idle = {
        val recent = SearchPrefs.recent()
        if (recent.isEmpty()) listOf(Item("Type to search; left / right picks songs, artists, albums\u2026", arrow = false, enabled = false) {})
        else listOf(head("Recent Searches")) + recent.map { q -> Item(q, arrow = false) { pod.searchFor(sc, q) } } +
            Item("Clear Recent Searches", arrow = false) { SearchPrefs.clearRecent(); sc.items = sc.idle(); pod.invalidate() }
    }
    sc.items = sc.idle(); sc.sel = sc.items.indexOfFirst { !it.header }.coerceAtLeast(0)
    sc.keyboard = a.controls.profile == Profile.KEYPAD
    return sc
}

private fun quoted(q: String) = "\u201C$q\u201D"

internal suspend fun Menus.tabRows(q: String, t: Tab, see: (Tab) -> Unit): List<Item> = when (t) {
    Tab.ALL -> if (filters.decade != null) searchRows(q) else allRows(q, see)
    Tab.SONGS -> coroutineScope {
        val songs = async { runCatching { YtSearch.songs(q) }.getOrNull() }
        val audius = async { runCatching { Direct.audiusSearch(q).take(5) }.getOrDefault(emptyList()) }
        val s = songs.await()
        ytRows(s?.items.orEmpty().filter(SearchPrefs::keep)) +
            listOfNotNull(if (s?.next != null) Item("More Songs\u2026") { pod.push(paged<YtSong>("Songs: $q", "Nothing found", { n -> YtSearch.songs(q, n).let { it.copy(items = it.items.filter(SearchPrefs::keep)) } }) { ytRows(it) }) } else null) +
            audius.await().let { a -> if (a.isEmpty()) emptyList() else listOf(head("Independent Artists")) + trackRows(a, artist = true) } +
            listOf(head("Not Finding It?"), Item("Every YouTube Upload", sub = "Live sets, rare songs, fan uploads") {
                pod.push(menu("YouTube: $q", "Nothing found") { ytRows(YouTubeSource.searchVideos(q).filter(SearchPrefs::keep)) })
            })
    }
    Tab.ARTISTS -> coroutineScope {
        val yt = async { runCatching { YtBrowse.searchArtists(q) }.getOrDefault(emptyList()) }
        val dz = async { runCatching { Catalog.artists(q) }.getOrDefault(emptyList()) }
        val mine = yt.await()
        val names = mine.map { it.name.lowercase() }.toSet()
        mine.map { r -> artistItem(r) } + dz.await().filter { it.title.lowercase() !in names }.map { catalogArtistItem(it) }
    }
    Tab.ALBUMS -> coroutineScope {
        val yt = async { runCatching { YtSearch.albums(q).items }.getOrDefault(emptyList()) }
        val live = async { runCatching { Direct.archiveAlbums(q, rows = 8) }.getOrDefault(emptyList()) }
        val phone = lib().filter { it.album.contains(q, true) || it.artist.contains(q, true) }.groupBy { it.album }.filterKeys { it.isNotBlank() }
        phone.map { (al, l) -> Item(al, sub = "On your phone \u00b7 ${l[0].artist}", cover = l[0].coverUri, audio = l[0].uri) { pod.push(songs(al, l)) } } +
            yt.await().map { albumItem(it, it.subtitle) } + Item("More Albums\u2026") { pod.push(albumsFor("Albums: $q", q)) } +
            live.await().let { l -> if (l.isEmpty()) emptyList() else listOf(head("Live & Rare Recordings")) + archiveRows(l) }
    }
    Tab.PLAYLISTS -> coroutineScope {
        val yt = async { runCatching { YtSearch.playlists(q).items }.getOrDefault(emptyList()) }
        val dz = async { runCatching { Catalog.playlists(q) }.getOrDefault(emptyList()) }
        repo.playlists.value.filter { it.name.contains(q, true) }.map { p -> Item(p.name, sub = "Your playlist \u00b7 ${p.trackIds.size} songs") { pod.push(songs(p.name, emptyList(), playlist = p.name)) } } +
            yt.await().map { playlistItem(it) } + Item("More Playlists\u2026") { pod.push(playlistsFor("Playlists: $q", q)) } +
            dz.await().let { l -> if (l.isEmpty()) emptyList() else listOf(head("More Playlists")) + l.map { catalogPlaylistItem(it) } }
    }
    Tab.VIDEOS -> YtSearch.videos(q).items.filter(SearchPrefs::keep).let { v -> videoRows(v) + Item("More Videos\u2026") { pod.push(songsFor("Videos: $q", q, videos = true)) } }
    Tab.PHONE -> {
        val mine = lib().filter { it.title.contains(q, true) || it.artist.contains(q, true) || it.album.contains(q, true) }
        trackRows(mine.take(100), artist = true)
    }
    Tab.RADIO -> stationRows(radio.search(StationQuery(name = q, limit = 80)).getOrThrow())
    Tab.PODCASTS -> coroutineScope {
        val shows = async { runCatching { Podcasts.search(q) }.getOrDefault(emptyList()) }
        val yt = async { runCatching { YtSearch.podcasts(q).items }.getOrDefault(emptyList()) }
        showRows(shows.await()) { Podcasts.rememberSearch(q) } + yt.await().let { l -> if (l.isEmpty()) emptyList() else listOf(head("On YouTube")) + l.map { playlistItem(it) } }
    }
    Tab.BOOKS -> coroutineScope {
        val lv = async { runCatching { Books.audiobooks(text = q) }.getOrDefault(emptyList()) }
        val ia = async { runCatching { Books.audiobooks(text = q, rows = 40, collection = "audio_bookspoetry") }.getOrDefault(emptyList()) }
        audioBookRows((lv.await() + ia.await()).distinctBy { it.id }) +
            Item("On YouTube\u2026") { pod.push(paged<YtSong>("Audiobooks", "Nothing found", { n -> YtSearch.videos("$q full audiobook", n) }) { ytRows(it) }) }
    }
    Tab.MOVIES -> movieRows(q)
}

private fun Menus.artistItem(r: com.ctify.player.youtube.YtArtistRef) = Item(r.name, sub = "Artist \u00b7 ${r.subtitle}", cover = r.thumbnail, onLong = {
    pod.push(actions(r.name, { YtBrowse.artist(r).topSongs?.let { id -> YouTubeSource.playlistSongs(id).map { it.toTrack() } }.orEmpty() }))
}) { pod.push(artistPage(r)) }

/** All: the best match first, then a few of each kind with a way to see the rest. */
private suspend fun Menus.allRows(q: String, see: (Tab) -> Unit): List<Item> = coroutineScope {
    val songs = async { runCatching { YtSearch.songs(q).items.filter(SearchPrefs::keep) }.getOrDefault(emptyList()) }
    val artists = async { runCatching { YtBrowse.searchArtists(q) }.getOrDefault(emptyList()) }
    val albums = async { runCatching { YtSearch.albums(q).items }.getOrDefault(emptyList()) }
    val videos = async { runCatching { YtSearch.videos(q).items.filter(SearchPrefs::keep) }.getOrDefault(emptyList()) }
    val lists = async { runCatching { YtSearch.playlists(q).items }.getOrDefault(emptyList()) }
    val mine = lib().filter { it.title.contains(q, true) || it.artist.contains(q, true) || it.album.contains(q, true) }.distinctBy { (it.artist + "|" + it.title).lowercase() }
    val s = songs.await(); val ar = artists.await(); val al = albums.await(); val v = videos.await(); val pl = lists.await()
    // the artist when the words are their name, else the first song
    val exact = ar.firstOrNull { it.name.equals(q.trim(), true) }
    fun more(n: Int, shown: Int, t: Tab) = if (n > shown) listOf(Item("See All ${t.label}", arrow = true) { see(t) }) else emptyList()
    fun section(title: String, rows: List<Item>, extra: List<Item>) = if (rows.isEmpty()) emptyList() else listOf(head(title)) + rows + extra
    val top = exact?.let { listOf(head("Top Result"), artistItem(it)) } ?: s.firstOrNull()?.let { listOf(head("Top Result")) + ytRows(listOf(it)) }.orEmpty()
    val songsShown = if (exact == null) s.drop(1) else s
    if (s.isEmpty() && ar.isEmpty() && al.isEmpty() && mine.isEmpty()) return@coroutineScope listOf(Item("Online search failed or found nothing", arrow = false, enabled = false) {})
    top +
        section("Songs", ytRows(songsShown.take(5)), more(songsShown.size, 5, Tab.SONGS)) +
        section("On Your Phone", trackRows(mine.take(3), artist = true), more(mine.size, 3, Tab.PHONE)) +
        section("Artists", ar.filter { it != exact }.take(3).map { artistItem(it) }, more(ar.size, 3, Tab.ARTISTS)) +
        section("Albums", al.take(4).map { albumItem(it, it.subtitle) }, more(al.size, 4, Tab.ALBUMS)) +
        section("Music Videos", videoRows(v.take(3)), more(v.size, 3, Tab.VIDEOS)) +
        section("Playlists", pl.take(3).map { playlistItem(it) }, more(pl.size, 3, Tab.PLAYLISTS)) +
        listOf(head("Also Search"),
            Item("Podcasts for ${quoted(q)}") { see(Tab.PODCASTS) },
            Item("Radio Stations for ${quoted(q)}") { see(Tab.RADIO) },
            Item("Audiobooks for ${quoted(q)}") { see(Tab.BOOKS) },
            Item("Movies & TV for ${quoted(q)}") { see(Tab.MOVIES) },
        )
}

// ---------- browsing ----------

/** Charts from YouTube Music and Deezer: what's popular now, overall and by genre. */
internal fun Menus.charts(): ListScreen = menu("Charts") {
    listOf(
        Item("Top Songs", sub = "Worldwide, this week", onLong = { pod.push(actions("Top Songs", { Catalog.playable(Catalog.chart().take(50)).map { it.toTrack() } })) }) { pod.push(hitList("Top Songs") { Catalog.chart() }) },
        Item("Top Songs by Genre") { pod.push(catalogGenres()) },
        Item("Top Albums") { pod.push(menu("Top Albums", "None") { Catalog.chartAlbums().map { catalogAlbumItem(it) } }) },
        Item("Popular Playlists") { pod.push(menu("Popular Playlists", "None") { Catalog.chartPlaylists().map { catalogPlaylistItem(it) } }) },
        Item("YouTube Music Charts", sub = "By country") { pod.push(shelf("YouTube Music Charts") { YouTubeSource.charts() }) },
    )
}

/** Live concerts, netlabels and old records from the Internet Archive. */
internal fun Menus.liveAndRare(): ListScreen = menu("Live & Rare Recordings") {
    listOf(Item("Search Recordings\u2026", preview = Preview.SEARCH) { pod.push(kindSearch("Search Recordings") { q -> archiveRows(Direct.archiveAlbums(q)) }) }) +
        Direct.ARCHIVE_SHELVES.map { (n, c) -> Item(n) { pod.push(musicArchive(n, c)) } }
}

internal fun Menus.independent(): ListScreen = menu("Independent Artists", "Nothing here") {
    listOf(Item("Search Audius\u2026", preview = Preview.SEARCH) { pod.push(kindSearch("Search Audius") { q -> audiusRows(Direct.audiusSearch(q)) }) }, head("Trending")) +
        audiusRows(Direct.audiusTrending())
}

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
