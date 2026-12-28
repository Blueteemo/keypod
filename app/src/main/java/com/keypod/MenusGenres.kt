package com.keypod

import com.ctify.player.lastfm.LastFm
import com.ctify.player.youtube.YtPage
import com.ctify.player.youtube.YtSong
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch

/**
 * Genres, moods and decades the way ctify does them: Last.fm's tags, so every list is real artists
 * and their songs and albums, ranked by listeners. The well known come first; scrolling further
 * loads the next page, which gets more niche. Songs play from their YouTube Music match.
 */

/** the big families first (ctify's genre map), each a Last.fm tag */
val MAIN_GENRES = listOf(
    "Pop" to "pop", "Rock" to "rock", "Hip-Hop" to "hip-hop", "R&B" to "rnb", "Soul" to "soul", "Electronic" to "electronic",
    "Dance" to "dance", "House" to "house", "Techno" to "techno", "Drum and Bass" to "drum and bass", "Indie" to "indie",
    "Alternative" to "alternative", "Metal" to "metal", "Punk" to "punk", "Jazz" to "jazz", "Blues" to "blues",
    "Classical" to "classical", "Folk" to "folk", "Country" to "country", "Reggae" to "reggae", "Latin" to "latin",
    "Funk" to "funk", "Disco" to "disco", "Ambient" to "ambient", "Lo-Fi" to "lo-fi", "K-Pop" to "k-pop",
    "J-Pop" to "j-pop", "Soundtrack" to "soundtrack", "Singer-Songwriter" to "singer-songwriter", "Experimental" to "experimental",
)
/** the Last.fm tag for a genre name: the main families' own tags, else the name itself */
fun tagFor(genre: String) = MAIN_GENRES.firstOrNull { it.first.equals(genre, true) }?.second ?: genre.lowercase()

val MOODS = listOf(
    "Chill" to "chill", "Happy" to "happy", "Sad" to "sad", "Romantic" to "romantic", "Energetic" to "energetic",
    "Party" to "party", "Workout" to "workout", "Relaxing" to "relaxing", "Melancholic" to "melancholic", "Dreamy" to "dreamy",
    "Dark" to "dark", "Uplifting" to "uplifting", "Sleep" to "sleep", "Focus" to "instrumental", "Summer" to "summer", "Rainy Day" to "rainy day",
)
val TAG_DECADES = listOf("2020s", "2010s", "2000s", "90s", "80s", "70s", "60s", "50s")

internal fun Song(s: LastFm.Song) = Catalog.Hit(s.title, s.artist, "", null, 0L, 0L)

/**
 * A list that never ends while there's more: page 1 first, the next page added as you near the bottom,
 * rows already shown not repeated. Stops when a page brings nothing new.
 */
internal fun <T> Menus.endless(title: String, key: (T) -> Any, load: suspend (Int) -> List<T>, rows: (List<T>) -> List<Item>): ListScreen {
    val seen = HashSet<Any>()
    return paged<T>(title, uiText("Nothing found"), { n ->
        val page = n?.toInt() ?: 1
        val fresh = load(page).filter { seen.add(key(it)) }
        YtPage(fresh, (page + 1).takeIf { fresh.isNotEmpty() }?.toString())
    }, rows)
}

/** one long list served a page at a time (for sources without pages, like similar artists) */
internal fun <T> chunk(all: List<T>, page: Int, size: Int = 25) = all.drop((page - 1) * size).take(size)

/** Last.fm songs, matched to YouTube Music 25 at a time as you scroll */
internal fun Menus.songPages(title: String, load: suspend (Int) -> List<LastFm.Song>) =
    paged<YtSong>(title, uiText("Nothing found"), { n -> val page = n?.toInt() ?: 1; val l = load(page); YtPage(Catalog.playable(l.map(::Song)), (page + 1).takeIf { l.size >= 25 }?.toString()) }) {
        listHead(it.map { s -> s.toTrack() }) + ytRows(it)
    }

private suspend fun songsOf(load: suspend () -> List<LastFm.Song>) = Catalog.playable(load().take(50).map(::Song)).map { it.toTrack() }

/** How genre, mood, decade and Mix lists are ordered: a default in Settings, an Order row on each page. */
enum class Order(val label: String, val sub: String) {
    BEST("Best Known", "Best known first"),
    MIXED("Mixed", "Famous and lesser known in turns"),
    DEEP("Deep Cuts", "Lesser known first"),
    SHUFFLED("Shuffled", "In random order");

    /** turns a famous-first page loader (pages 1, 2, 3…) into this order */
    fun <T> pages(load: suspend (Int) -> List<T>): suspend (Int) -> List<T> = when (this) {
        BEST -> load
        DEEP -> { p -> load(p + 3) }
        // each page pairs a famous page with one five pages further down; once the famous pages reach the ones
        // already shown, their rows are dropped here so nothing repeats
        MIXED -> { val seen = HashSet<T>(); { p -> interleave(listOf(load(p), load(p + 5))).filter { seen.add(it) } } }
        SHUFFLED -> { val perm = (1..20).shuffled(); { p -> perm.getOrNull(p - 1)?.let { load(it).shuffled() }.orEmpty() } }
    }

    companion object {
        val default get() = entries.getOrElse(SearchPrefs.order) { BEST }
    }
}

/** One genre (or mood, or decade): its songs, artists and albums, in the chosen order. */
internal fun Menus.tagPage(name: String, tag: String): ListScreen = menu(name) {
    val o = pageOrder[tag] ?: Order.default
    // Jump Back In offers the last genre (or mood, decade) you opened
    SearchPrefs.lastOpened = (if (MOODS.any { it.first == name }) "Mood" else if (tag in TAG_DECADES) "Decade" else "Genre") + "|" + name + "|" + tag
    listOf(
        Item(uiText("Play"), arrow = false) { pod.toast(uiText("Finding songs\u2026")); pod.scope.launch { runCatching { songsOf { LastFm.tagTracks(tag) } }.onSuccess { if (it.isEmpty()) pod.toast(uiText("Nothing found")) else play(it, 0) } } },
        Item(uiText("Shuffle"), arrow = false) { pod.toast(uiText("Finding songs\u2026")); pod.scope.launch { runCatching { songsOf { LastFm.tagTracks(tag, page = (1..3).random()) } }.onSuccess { if (it.isEmpty()) pod.toast(uiText("Nothing found")) else play(it.shuffled(), 0) } } },
        // rolls in place; this page keeps it for the session, Settings → Genre Order sets the default
        Item(uiText("Order"), arrow = false, value = uiText(o.label), choices = Order.entries.map { uiText(it.label) }, choice = o.ordinal,
            onChoose = { i -> pageOrder[tag] = Order.entries[i]; refresh() }) {},
        Item(uiText("Songs"), sub = uiText(o.sub), onLong = { pod.push(actions(uiFormat("{0} Songs", name), { songsOf { LastFm.tagTracks(tag) } })) }) { pod.push(songPages(uiFormat("{0} Songs", name), o.pages { p -> LastFm.tagTracks(tag, p, 25) })) },
        Item(uiText("Artists"), sub = uiText(o.sub)) { pod.push(artistPages(uiFormat("{0} Artists", name), o.pages { p -> LastFm.tagArtists(tag, p, 30) })) },
        Item(uiText("Albums"), sub = uiText(o.sub)) { pod.push(albumPages(uiFormat("{0} Albums", name), o.pages { p -> LastFm.tagAlbums(tag, p, 30) })) },
    )
}

internal fun Menus.artistPages(title: String, load: suspend (Int) -> List<LastFm.Artist>) =
    paged<LastFm.Artist>(title, uiText("Nothing found"), { n -> val page = n?.toInt() ?: 1; val l = load(page); YtPage(l, (page + 1).takeIf { l.size >= 20 }?.toString()) }) { it.map { a -> fmArtistItem(a.name, a.image) } }

internal fun Menus.albumPages(title: String, load: suspend (Int) -> List<LastFm.Album>) =
    paged<LastFm.Album>(title, uiText("Nothing found"), { n -> val page = n?.toInt() ?: 1; val l = load(page); YtPage(l, (page + 1).takeIf { l.size >= 20 }?.toString()) }) { it.map { al -> fmAlbumItem(al) } }

internal fun Menus.fmArtistItem(name: String, image: String?, sub: String = "Artist") = Item(name, sub = sub, cover = image,
    onLong = { pod.push(actions(name, { songsOf { LastFm.artistTracks(name) } })) }) { pod.push(fmArtist(name)) }

/** An album from Last.fm, opened as its real track list (Deezer's copy of the album). */
internal fun Menus.fmAlbumItem(al: LastFm.Album) = Item(al.name, sub = al.artist, cover = al.image,
    onLong = { pod.push(actions(al.name, { albumHits(al).let { Catalog.playable(it).map { s -> s.toTrack() } } })) }) {
    pod.push(hitList(al.name) { albumHits(al) })
}

private suspend fun albumHits(al: LastFm.Album): List<Catalog.Hit> {
    val ref = Catalog.albums("${al.artist} ${al.name}").firstOrNull { it.sub.equals(al.artist, true) } ?: Catalog.albums("${al.artist} ${al.name}").firstOrNull()
    return ref?.let { Catalog.album(it.id) }.orEmpty()
}

/** An artist: popular songs, their albums (studio first, no compilations), similar artists, their genre. */
internal fun Menus.fmArtist(name: String): ListScreen = menu(name) {
    SearchPrefs.lastOpened = "Artist|$name|"
    val tag = runCatching { LastFm.artistTopTag(name) }.getOrNull()
    listOfNotNull(
        Item(uiText("Play"), arrow = false) { pod.toast(uiText("Finding songs\u2026")); pod.scope.launch { runCatching { songsOf { LastFm.artistTracks(name) } }.onSuccess { if (it.isEmpty()) pod.toast(uiText("Nothing found")) else play(it, 0) } } },
        Item(uiText("Popular Songs")) { pod.push(songPages("$name Popular Songs") { p -> LastFm.artistTracks(name, p, 25) }) },
        Item(uiText("Albums")) { pod.push(menu(uiFormat("{0} Albums", name), uiText("None found")) { artistAlbums(name) }) },
        Item(uiText("Similar Artists"), sub = uiText("Closest first")) { pod.push(artistPages("Like $name") { p -> chunk(LastFm.similar(name, 250), p, 30) }) },
        tag?.let { t -> Item(uiFormat("More {0}", t.replaceFirstChar { it.uppercase() }), sub = uiText("Their genre")) { pod.push(tagPage(t.replaceFirstChar { it.uppercase() }, t)) } },
    )
}

/** the artist's own releases from Deezer: albums, then EPs and singles; compilations left out */
private suspend fun Menus.artistAlbums(name: String): List<Item> {
    val id = Catalog.findArtist(name) ?: return LastFm.artistAlbums(name).map { fmAlbumItem(it) }
    return Catalog.artistAlbums(id).map { catalogAlbumItem(it) }
}

/** Genres: the main families, then every style Last.fm knows, A to Z. */
internal fun Menus.tagGenres(): ListScreen = menu(uiText("Genres")) {
    listOf(Item(uiText("Genre Roulette"), sub = uiText("Any genre, picked at random"), arrow = false) {
        val (n, t) = (MAIN_GENRES + GENRES.map { it to it.lowercase() }).random()
        pod.toast(n); pod.push(tagPage(n, t))
    }) + MAIN_GENRES.map { (n, t) -> Item(n, dot = Tints.genre(n)) { pod.push(tagPage(n, t)) } } +
        Item(uiText("More Genres"), sub = uiFormat("{0} styles, A to Z", GENRES.size)) { pod.push(menu(uiText("More Genres")) { GENRES.sorted().map { g -> Item(uiText(g), dot = Tints.genre(g)) { pod.push(tagPage(g, g.lowercase())) } } }) }
}

internal fun Menus.moods(): ListScreen = menu(uiText("Moods")) { MOODS.map { (n, t) -> Item(uiText(n)) { pod.push(tagPage(n, t)) } } }
internal fun Menus.decades(): ListScreen = menu(uiText("Decades")) { TAG_DECADES.map { d -> Item(d) { pod.push(tagPage(d, d)) } } }

// ---------- search ----------

/** Search, one list: artists, songs and albums of real artists (no videos, uploads or compilations), then your phone. */
internal suspend fun Menus.musicSearch(q: String): List<Item> = coroutineScope {
    val artists = async { runCatching { Catalog.artists(q).filter { !it.title.equals("Various Artists", true) } }.getOrDefault(emptyList()) }
    val songs = async { runCatching { Catalog.playable(LastFm.searchTracks(q).take(10).map(::Song)) }.getOrDefault(emptyList()) }
    val albums = async { runCatching { Catalog.albums(q) }.getOrDefault(emptyList()) }
    val mine = lib().filter { it.title.contains(q, true) || it.artist.contains(q, true) || it.album.contains(q, true) }.distinctBy { (it.artist + "|" + it.title).lowercase() }
    val ar = artists.await(); val s = songs.await(); val al = albums.await()
    fun section(title: String, rows: List<Item>) = if (rows.isEmpty()) emptyList() else listOf(head(title)) + rows
    val quoted = "\u201C$q\u201D"
    // each section ends with More…: an endless list of that kind
    section(uiText("Artists"), ar.take(4).map { a -> fmArtistItem(a.title, a.cover) } + Item(uiText("More Artists\u2026")) {
        pod.push(endless<Catalog.Ref>("Artists: $q", { it.id }, { p -> Catalog.artists(q, (p - 1) * 25).filter { !it.title.equals("Various Artists", true) } }) { l -> l.map { a -> fmArtistItem(a.title, a.cover) } })
    }) +
        section(uiText("Songs"), ytRows(s) + Item(uiText("More Songs\u2026")) { pod.push(songPages("Songs: $q") { p -> LastFm.searchTracks(q, p) }) }) +
        section(uiText("Albums"), al.take(6).map { catalogAlbumItem(it) } + Item(uiText("More Albums\u2026")) {
            pod.push(endless<Catalog.Ref>("Albums: $q", { it.id }, { p -> Catalog.albums(q, (p - 1) * 25) }) { l -> l.map { catalogAlbumItem(it) } })
        }) +
        section(uiText("On Your Phone"), trackRows(mine.take(5), artist = true) + listOfNotNull(if (mine.size > 5) Item(uiFormat("All {0} on Your Phone", mine.size)) { pod.push(songs(uiText("On Your Phone"), mine)) } else null)) +
        listOf(head(uiText("Also Search")),
            Item(uiFormat("Podcasts for {0}", quoted)) { pod.push(menu(uiText("Podcasts"), uiText("No shows found")) { showRows(Podcasts.search(q)) }) },
            Item(uiFormat("Radio Stations for {0}", quoted)) { pod.push(stations(uiText("Radio Stations")) { radio.search(com.ctify.player.radio.StationQuery(name = q, limit = 60)).getOrThrow() }) },
            Item(uiFormat("Audiobooks for {0}", quoted)) { pod.push(menu(uiText("Audiobooks"), uiText("No books found")) { audioBookRows(Books.audiobooks(text = q)) }) },
            Item(uiFormat("Movies & TV for {0}", quoted)) { pod.push(menu(uiText("Movies & TV"), uiText("Nothing found")) { movieRows(q) }) },
            Item(uiFormat("Live & Rare Recordings for {0}", quoted)) { pod.push(archivePages("Recordings: $q", q, null)) },
        )
}
