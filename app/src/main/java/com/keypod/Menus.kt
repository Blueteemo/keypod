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

private const val OTG = "On-The-Go"

/** Every menu of the iPod tree, built on ctify's library, YouTube, radio and download code. */
class Menus(private val a: MainActivity) {
    private val repo get() = a.app.repository
    private val radio get() = a.app.radio
    private val pod get() = a.pod

    private fun menu(title: String, empty: String = "Empty", build: suspend () -> List<Item>) =
        ListScreen(title, build).also { it.empty = empty }

    // ---------- main ----------

    // ---------- likes, downloads, offline ----------

    /** downloaded songs, by library id and by YouTube id, for the ↓ mark */
    @Volatile private var savedIds = emptySet<String>()

    /** Keeps [savedIds] current and, when on Wi-Fi, fetches liked songs that aren't saved yet. */
    fun start() {
        pod.scope.launch {
            Downloads.all().collect { l ->
                val done = l.filter { it.state == DownloadState.DONE }
                savedIds = done.mapNotNull { it.trackId }.toSet() + done.map { it.videoId }
                pod.invalidate()
            }
        }
        pod.scope.launch { kotlinx.coroutines.delay(3000); autoSave(repo.favoriteTracks()) }
    }

    private fun isSaved(t: Track) = t.id in savedIds || t.ytVideoId()?.let { it in savedIds } == true
    private fun marks(t: Track): String? =
        ((if (repo.isFavorite(t.id)) "\u2665" else "") + (if (isSaved(t)) "\u2193" else "")).ifEmpty { null }

    private val prefs get() = a.getSharedPreferences("keypod", android.content.Context.MODE_PRIVATE)
    private var autoLiked: Boolean
        get() = prefs.getBoolean("auto_liked", false)
        set(v) { prefs.edit().putBoolean("auto_liked", v).apply() }

    /** Download Liked Songs: streamed liked songs are saved, on Wi-Fi only. */
    private fun autoSave(tracks: List<Track>) {
        // shortcut: checked when a song is liked, at start and when switched on; liking on mobile data waits for the next of those
        if (!autoLiked || NetworkGate.offline.value || NetworkGate.isMetered()) return
        val songs = tracks.filter { it.isStreamed() && !isSaved(it) && it.ytVideoId() != null }.map { it.toYtSong() }
        if (songs.isNotEmpty()) pod.scope.launch { Downloads.enqueue(songs) }
    }

    private fun toggleLike(t: Track): Boolean {
        repo.remember(listOf(t)); repo.toggleFavorite(t.id)
        val on = repo.isFavorite(t.id)
        if (on) autoSave(listOf(t))
        return on
    }

    /** Now Playing's L key: like or unlike the playing song. */
    fun likeNow() {
        val t = PlayerHub.playback.value?.track ?: return pod.flash("Nothing to like")
        pod.flash(if (toggleLike(t)) "\u2665 Liked" else "Unliked")
    }

    /** Now Playing's K key: download the playing song. */
    fun downloadNow() {
        val t = PlayerHub.playback.value?.track ?: return pod.flash("Nothing playing")
        Podcasts.episodeOf(t.id)?.let { e -> return if (Podcasts.isDownloaded(e)) pod.flash("Already on your phone") else downloadEpisode(e) }
        when {
            isSaved(t) || !t.isStreamed() -> pod.flash("Already on your phone")
            t.ytVideoId() == null -> pod.flash("This one can't be downloaded")
            else -> pod.scope.launch { val n = Downloads.enqueue(listOf(t.toYtSong())); pod.flash(if (n > 0) "\u2193 Downloading" else "Already downloading") }
        }
    }

    /** Hold back (or your Options key): everything you can do here, each with its key, for when you forget them. */
    fun options() {
        if (pod.top.title == "Options") return
        val holdBack = "Hold " + keysFor(Act.BACK)
        pod.push(menu("Options") {
            val st = PlayerHub.playback.value
            val t = st?.track?.takeIf { st.station == null }
            fun key(act: Act) = keysFor(act, "")
            listOfNotNull(
                if (t != null) Item(if (repo.isFavorite(t.id)) "Unlike" else "Like", sub = key(Act.LIKE) + " \u00b7 " + t.title, arrow = false) { pod.back(); likeNow() } else null,
                if (t != null) Item("Download", sub = key(Act.DOWNLOAD) + " \u00b7 " + t.title, arrow = false) { pod.back(); downloadNow() } else null,
                if (t != null) Item("Song Menu", sub = "Hold " + keysFor(Act.SELECT) + " on Now Playing") { pod.back(); nowActions() } else null,
                if (st?.track != null || st?.station != null) Item(if (st.isPlaying) "Pause" else "Play", sub = keysFor(Act.PLAY), arrow = false) { PlayerHub.togglePlay(); pod.back() } else null,
                if (st != null) Item("Next", sub = keysFor(Act.NEXT, "Right"), arrow = false) { PlayerHub.next(); pod.back() } else null,
                if (st != null) Item("Previous", sub = keysFor(Act.PREV, "Left"), arrow = false) { PlayerHub.previous(); pod.back() } else null,
                if (com.ctify.player.youtube.Chapters.current.value.isNotEmpty()) Item("Chapters") { pod.push(chaptersMenu()) } else null,
                if (st?.track != null || st?.station != null) Item("Now Playing") { pod.back(); if (pod.top !is NowPlaying) pod.push(NowPlaying()) } else null,
                Item("Main Menu", arrow = false) { pod.home() },
                Item("Keys", sub = "See and change every key") { pod.push(keybinds(null)) },
                Item("Options", sub = holdBack + (keysFor(Act.OPTIONS, "").takeIf { it.isNotEmpty() }?.let { " or $it" } ?: ""), arrow = false) { pod.back() },
            )
        })
    }

    /** The library, without streamed songs while offline. */
    private fun lib(tracks: List<Track> = repo.tracks.value) = if (NetworkGate.offline.value) tracks.filter { !it.isStreamed() || isSaved(it) } else tracks

    fun main(): ListScreen = menu("KeyPod") {
        val st = PlayerHub.playback.value
        val online = !NetworkGate.offline.value
        listOfNotNull(
            Item("Music") { pod.push(music()) },
            if (online) Item("Search / Discover", preview = Preview.SEARCH) { pod.push(searchMenu()) } else null,
            if (online) Item("Radio", preview = Preview.RADIO) { pod.push(radioMenu()) } else null,
            Item("Podcasts", preview = Preview.PODCASTS) { pod.push(podcastsMenu()) },
            Item("Movies & TV") { pod.push(moviesMenu()) },
            Item("Settings", preview = Preview.SETTINGS) { pod.push(settings()) },
            Item("Shuffle Songs", arrow = false) { shuffleAll() },
            if (st?.track != null || st?.station != null) Item("Now Playing", preview = Preview.NOW) { pod.push(NowPlaying()) } else null,
        )
    }

    private fun shuffleAll() {
        val all = lib()
        if (all.isEmpty()) return pod.flash("No music found")
        play(all.shuffled(), 0)
    }

    // ---------- library ----------

    private fun extras(): ListScreen = menu("Extras") {
        listOf(Item("Games") { pod.push(menu("Games") { listOf(Item("Brick") { pod.push(Brick()) }) }) })
    }

    /** Albums for Cover Flow, in the same order as the Albums menu. */
    private fun coverFlow() = CoverFlow(lib().groupBy { it.album }.toSortedMap(compareBy(::sortKey)).values.map { a -> a.sortedBy { it.title } }) { album, i ->
        play(album, i)
    }

    private fun music(): ListScreen = menu("Music") {
        listOf(
            Item("Cover Flow") { pod.push(coverFlow()) },
            Item("Playlists") { pod.push(playlists()) },
            Item("Artists") { pod.push(artists()) },
            Item("Albums") { pod.push(albums("Albums", lib())) },
            Item("Songs") { pod.push(songs("Songs", lib().sortedBy { sortKey(it.title) }, search = true)) },
            Item("Downloads") { pod.push(downloads()) },
            Item("Music Videos") { pod.push(savedVideos()) },
        )
    }

    private fun playlists(): ListScreen = menu("Playlists") {
        val lists = repo.playlists.value
        listOf(
            Item(OTG) { pod.push(songs(OTG, lib(repo.playlistTracks(OTG)), clear = true)) },
            Item("Liked Songs") { pod.push(songs("Liked Songs", lib(repo.favoriteTracks()))) },
            Item("Recently Played") { pod.launchList("Recently Played") { repo.recentlyPlayed(50).first() } },
            Item("Top 25 Most Played") { pod.launchList("Top 25 Most Played") { repo.mostPlayed(25).first() } },
        ) + lists.filter { it.name != OTG }.map { p -> Item(p.name) { pod.push(songs(p.name, lib(repo.playlistTracks(p.name)))) } }
    }

    private fun PodView.launchList(title: String, get: suspend () -> List<Track>): Unit =
        push(menu(title, "No songs") { trackRows(get(), artist = true) })

    private fun artists(): ListScreen = menu("Artists", "No music found") {
        lib().map { it.artist }.distinct().sortedBy(::sortKey).map { name ->
            Item(name) { pod.push(albums(name, lib().filter { it.artist == name })) }
        }
    }

    private fun albums(title: String, tracks: List<Track>): ListScreen = menu(title, "No music found") {
        val groups = tracks.groupBy { it.album }.toSortedMap(compareBy(::sortKey))
        val all = if (title != "Albums" && groups.size > 1) listOf(Item("All Songs") { pod.push(songs(title, tracks.sortedBy { sortKey(it.title) })) }) else emptyList()
        all + groups.map { (album, t) -> Item(album, sub = t[0].artist, cover = t[0].coverUri, audio = t[0].uri) { pod.push(songs(album, t)) } }
    }

    private fun songs(title: String, tracks: List<Track>, artist: Boolean = false, clear: Boolean = false, search: Boolean = false): ListScreen = menu(title, "No songs") {
        (if (search && tracks.isNotEmpty()) listOf(Item("Search Songs\u2026", preview = Preview.SEARCH) {
            pod.push(SearchScreen("Search Songs") { q ->
                trackRows(tracks.filter { it.title.contains(q, true) || it.artist.contains(q, true) || it.album.contains(q, true) }, artist = true)
                    .ifEmpty { listOf(Item("No songs match", arrow = false) {}) }
            }.also { it.keyboard = a.controls.profile == Profile.KEYPAD })
        }) else emptyList()) + trackRows(tracks, artist) + if (clear && tracks.isNotEmpty()) listOf(Item("Clear Playlist", arrow = false) {
            repo.removeFromPlaylist(OTG, tracks.map { it.id }); pod.flash("Playlist cleared"); pod.back()
        }) else emptyList()
    }

    private fun trackRows(tracks: List<Track>, artist: Boolean): List<Item> = tracks.mapIndexed { i, t ->
        if (artist) Item(t.title, arrow = false, onLong = { pod.push(songActions(t)) }, sub = t.artist, cover = t.coverUri, audio = t.uri, trackId = t.id, marks = marks(t)) { play(tracks, i) }
        else Item(t.title, arrow = false, onLong = { pod.push(songActions(t)) }, trackId = t.id, marks = marks(t)) { play(tracks, i) }
    }

    private fun downloads(): ListScreen = menu("Downloads", "Nothing downloaded yet") {
        val all = Downloads.all().first()
        val rows = all.map { d ->
            val state = when (d.state) {
                DownloadState.QUEUED -> "waiting"
                DownloadState.RUNNING -> if (d.bytesTotal > 0) "${d.bytesDone * 100 / d.bytesTotal}%" else "saving"
                DownloadState.DONE -> null
                DownloadState.FAILED -> "failed"
                DownloadState.SKIPPED -> "skipped"
            }
            Item(d.title + (state?.let { " ($it)" } ?: ""), arrow = false) {
                val t = d.trackId?.let(repo::trackById)
                when {
                    t != null -> play(listOf(t), 0)
                    d.state == DownloadState.FAILED -> { Downloads.retryFailed(); pod.flash("Retrying") }
                    else -> pod.flash("Not saved yet")
                }
            }
        }
        rows + listOfNotNull(
            if (all.any { it.state == DownloadState.FAILED }) Item("Retry Failed", arrow = false) { Downloads.retryFailed(); pod.flash("Retrying") } else null,
            if (all.any { it.state == DownloadState.DONE }) Item("Clear Finished", arrow = false) { Downloads.clearFinished(); pod.load(pod.top as ListScreen) } else null,
        )
    }

    // ---------- playback ----------

    fun play(tracks: List<Track>, index: Int) {
        if (PlayerHub.remote == null) return pod.flash("Player is starting\u2026")
        repo.remember(tracks)
        PlayerHub.playQueue(tracks.map { it.id }, index)
        pod.origin = pod.stack.filter { it !is NowPlaying && it.title != "Options" }
        pod.push(NowPlaying())
    }

    fun nowActions() {
        val t = PlayerHub.playback.value?.track ?: return
        if (PlayerHub.playback.value?.station != null) return
        pod.push(songActions(t))
    }

    private fun songActions(t: Track): ListScreen = if (Podcasts.isEpisode(t.id)) episodeNowActions(t) else menu(t.title) {
        val streamed = t.isStreamed()
        val yt = t.ytVideoId()
        listOfNotNull(
            Item("Play Next", arrow = false) { repo.remember(listOf(t)); PlayerHub.playNext(t.id); done("Plays next") },
            Item("Add to Queue", arrow = false) { repo.remember(listOf(t)); PlayerHub.addToQueue(t.id); done("Added to queue") },
            Item("Add to $OTG", arrow = false) { addTo(OTG, t); done("Added to $OTG") },
            Item("Add to Playlist") { pod.push(pickPlaylist(t)) },
            Item(if (repo.isFavorite(t.id)) "Unlike" else "Like", arrow = false) {
                done(if (toggleLike(t)) "\u2665 Liked" else "Unliked")
            },
            if (streamed && yt != null && !isSaved(t)) Item("Download", arrow = false) {
                pod.scope.launch { Downloads.enqueue(listOf(t.toYtSong())); done("Downloading") }
            } else null,
            Item("Start Radio", arrow = false) { startRadio(t) },
            if (yt != null) Item("Watch Music Video", arrow = false) { pod.back(); playVideo(t.toYtSong()) } else null,
            if (yt != null) Item("Download Music Video", arrow = false) { pod.back(); downloadVideo(t.toYtSong()) } else null,
            if (com.ctify.player.youtube.Chapters.current.value.isNotEmpty()) Item("Chapters") { pod.push(chaptersMenu()) } else null,
            Item("Go to Artist") { pod.push(artistOnline(t.artist)) },
        )
    }

    /** Hold select on Now Playing during an episode. */
    private fun episodeNowActions(t: Track): ListScreen = menu(t.title) {
        val pos = PlayerHub.ui.value.positionMs
        listOfNotNull(
            if (com.ctify.player.youtube.Chapters.current.value.isNotEmpty()) Item("Chapters") { pod.push(chaptersMenu()) } else null,
            Item("Back 15 Seconds", arrow = false) { PlayerHub.seek((pos - 15_000).coerceAtLeast(0).toInt()); done("\u2212 15 s") },
            Item("Ahead 30 Seconds", arrow = false) { PlayerHub.seek((pos + 30_000).toInt()); done("+ 30 s") },
            Item("Speed: " + speedLabel(Podcasts.speed.value), arrow = false) {
                Podcasts.setSpeed(speeds[(speeds.indexOf(Podcasts.speed.value) + 1) % speeds.size]); refresh()
            },
            Podcasts.episodeOf(t.id)?.let { e ->
                if (Podcasts.isDownloaded(e)) null else Item("Download", arrow = false) { pod.back(); downloadEpisode(e) }
            },
            Item("Transcript", sub = "Also: select twice on Now Playing", arrow = false) { pod.back(); (pod.top as? NowPlaying)?.let { it.mode = NowMode.LYRICS; pod.invalidate() } },
        )
    }

    private fun done(msg: String) { pod.back(); pod.flash(msg) }

    private fun addTo(name: String, t: Track) {
        repo.remember(listOf(t))
        if (repo.playlists.value.none { it.name == name }) repo.createPlaylistWithTracks(name, listOf(t.id)) else repo.addToPlaylist(name, t.id)
    }

    private fun pickPlaylist(t: Track): ListScreen = menu("Add to Playlist", "No playlists yet") {
        repo.playlists.value.filter { it.name != OTG }.map { p -> Item(p.name, arrow = false) { addTo(p.name, t); pod.back(); done("Added to ${p.name}") } } +
            Item("New Playlist \u2013 ${t.artist}", arrow = false) { addTo(t.artist, t); pod.back(); done("Made playlist ${t.artist}") }
    }

    private fun startRadio(t: Track) {
        pod.flash("Starting radio\u2026")
        pod.scope.launch {
            val song = t.ytVideoId()?.let { t.toYtSong() } ?: SongRadio.find(t.artist, t.title, t.durationMs)
            if (song == null) return@launch pod.flash("Not found online")
            SongRadio.play(repo, song)
            if (pod.top.title == t.title) pod.back()
            pod.push(NowPlaying())
        }
    }

    // ---------- online ----------

    private fun ytRows(songs: List<YtSong>): List<Item> = trackRows(songs.map { it.toTrack() }, artist = true)

    /** Discover's shelves, under the search rows in Search / Discover. */
    private fun discoverRows(): List<Item> = run {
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

    private fun shelf(title: String, get: suspend () -> List<YtPlaylistRef>) = menu(title, "Nothing here") {
        get().map { p -> Item(p.title, sub = p.subtitle.takeIf { it.isNotBlank() }, cover = p.thumbnail) { pod.push(ytPlaylist(p)) } }
    }

    private fun ytPlaylist(p: YtPlaylistRef): ListScreen = menu(p.title, "No songs") {
        val songs = YouTubeSource.playlistSongs(p.id)
        ytRows(songs) + if (songs.isNotEmpty()) listOf(Item("Download All", arrow = false) {
            pod.scope.launch { val n = Downloads.enqueue(songs); pod.flash("Downloading $n songs") }
        }) else emptyList()
    }

    private fun artistOnline(name: String): ListScreen = menu(name, "Nothing found") {
        val local = repo.tracks.value.filter { it.artist.equals(name, true) }
        // the artist's own page when YouTube Music knows them by this name
        val ref = runCatching { com.ctify.player.youtube.YtBrowse.searchArtists(name) }.getOrDefault(emptyList())
            .firstOrNull { it.name.equals(name, true) }
        if (ref != null) return@menu artistRows(ref, local)
        coroutineScope {
            val songs = async { runCatching { YouTubeSource.search(name) }.getOrDefault(emptyList()).filter { it.artist.contains(name, true) } }
            val albums = async { runCatching { YouTubeSource.searchAlbums(name) }.getOrDefault(emptyList()).filter { it.subtitle.contains(name, true) } }
            (if (local.isNotEmpty()) listOf(Item("On This Phone") { pod.push(albums(name, local)) }) else emptyList()) +
                albums.await().map { r -> Item(r.title, sub = "Album \u00b7 ${r.subtitle}", cover = r.thumbnail) { openAlbum(r) } } +
                ytRows(songs.await())
        }
    }

    private fun openAlbum(r: YtPlaylistRef): Unit = pod.push(menu(r.title, "No songs") {
        val al = YouTubeSource.album(r.id)
        listOf(Item("Download Album", sub = "${al.songs.size} songs", arrow = false) {
            pod.scope.launch { val n = Downloads.enqueue(al.songs, al); pod.flash(if (n > 0) "Downloading $n songs" else "Already downloaded") }
        }) + trackRows(al.songs.map { it.toTrack() }, artist = false)
    })

    private fun artistPage(ref: com.ctify.player.youtube.YtArtistRef): ListScreen =
        menu(ref.name, "Nothing found") { artistRows(ref, repo.tracks.value.filter { it.artist.equals(ref.name, true) }) }

    /** Albums, Singles & EPs, Top Songs and Download Discography, from the artist's YouTube Music page. */
    private suspend fun artistRows(ref: com.ctify.player.youtube.YtArtistRef, local: List<Track>): List<Item> {
        val ar = com.ctify.player.youtube.YtBrowse.artist(ref)
        fun releases(title: String, list: List<com.ctify.player.youtube.YtRelease>) = menu(title, "None") {
            list.map { r -> Item(r.title, sub = r.subtitle, cover = r.thumbnail) { openAlbum(YtPlaylistRef(r.playlistId, r.title, r.subtitle, r.thumbnail)) } }
        }
        return listOfNotNull(
            if (local.isNotEmpty()) Item("On This Phone", sub = "${local.size} songs") { pod.push(albums(ref.name, local)) } else null,
            if (ar.albums.isNotEmpty()) Item("Albums", sub = "${ar.albums.size} \u00b7 " + listOfNotNull(ar.albums.lastOrNull()?.year, ar.albums.firstOrNull()?.year).distinct().joinToString("\u2013")) { pod.push(releases("Albums", ar.albums)) } else null,
            if (ar.singles.isNotEmpty()) Item("Singles & EPs", sub = "${ar.singles.size}") { pod.push(releases("Singles & EPs", ar.singles)) } else null,
            ar.topSongs?.let { id -> Item("Top Songs") { pod.push(menu("Top Songs", "No songs") { ytRows(YouTubeSource.playlistSongs(id)) }) } },
            if (ar.albums.isNotEmpty()) Item("Download Discography", sub = "All ${ar.albums.size} albums, on Wi-Fi") { pod.push(discography(ref.name, ar.albums)) } else null,
        )
    }

    /** Counts the songs first, then asks before downloading every album. */
    private fun discography(name: String, albums: List<com.ctify.player.youtube.YtRelease>): ListScreen = menu("Download Discography") {
        val all = coroutineScope { albums.map { r -> async { runCatching { YouTubeSource.album(r.playlistId) }.getOrNull() } }.mapNotNull { it.await() } }
        val songs = all.sumOf { it.songs.size }
        listOf(
            Item("Download $songs Songs", sub = "${all.size} albums by $name", arrow = false) {
                // shortcut: checks Wi-Fi once when you confirm; the downloads themselves follow Settings' Wi-Fi only switch
                if (NetworkGate.isMetered()) return@Item pod.flash("Connect to Wi-Fi first")
                pod.back()
                pod.scope.launch { val n = all.sumOf { Downloads.enqueue(it.songs, it) }; pod.flash(if (n > 0) "Downloading $n songs" else "Already downloaded") }
            },
            Item("Cancel", arrow = false) { pod.back() },
        ) + all.map { al -> Item(al.title, sub = "${al.songs.size} songs", arrow = false) {} }
    }

    fun search(): SearchScreen = SearchScreen(run = ::searchRows).also { it.keyboard = a.controls.profile == Profile.KEYPAD }

    // ---------- search by filters ----------

    /** Kept for the whole session so a search can be refined step by step. */
    private var filters = Filters()

    /** Search: type, or combine genre + decade + artist + popularity into one list (e.g. top 90s rock hits). */
    private fun searchMenu(): ListScreen = menu("Search / Discover") {
        val f = filters
        val closing = filtersClosedAt != 0L
        fun row(label: String, arrow: Boolean = true, sub: String? = null, go: () -> Unit) =
            Item(label, arrow, sub = sub, child = true, shownAt = filtersOpenedAt, hideAt = filtersClosedAt, onSelect = go)
        val group = if (!filtersOpen) emptyList() else listOf(
            row("Genre: " + (f.genre ?: "Any")) { pod.push(pick("Genre", GENRES) { filters = filters.copy(genre = it) }) },
            row("Decade: " + (f.decade ?: "Any")) { pod.push(pick("Decade", DECADES.reversed()) { filters = filters.copy(decade = it) }) },
            row("Artist: " + (f.artist ?: "Any")) { pod.push(artistPrompt()) },
            row("Most Popular: " + if (f.popular) "On" else "Off", arrow = false) { filters = filters.copy(popular = !f.popular); refresh() },
            row("Show: " + f.kind.label, arrow = false) { filters = filters.copy(kind = Kind.entries[(f.kind.ordinal + 1) % Kind.entries.size]); refresh() },
        ) + if (!f.empty) listOf(row("Clear Filters", arrow = false) { filters = Filters(); refresh() }) else emptyList()
        listOf(
            Item("Search\u2026", preview = Preview.SEARCH) { pod.push(search()) },
            Item("Filters", arrow = false, sub = f.label, open = filtersOpen && !closing, toggledAt = filtersToggledAt) { toggleFilters() },
        ) + group + Item("Show Results") { pod.push(results(filters)) } + discoverRows()
    }

    /** the Filters group of Search: open or closed, and when, for the grow/shrink animation */
    private var filtersOpen = false
    private var filtersOpenedAt = 0L
    private var filtersClosedAt = 0L
    private var filtersToggledAt = 0L

    private fun toggleFilters() {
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
    private fun pick(title: String, options: List<String>, set: (String?) -> Unit): ListScreen = menu(title) {
        (listOf<String?>(null) + options).map { o -> Item(o ?: "Any", arrow = false) { set(o); pod.back() } }
    }

    /** Type an artist; your own artists that match are offered first. */
    private fun artistPrompt() = SearchScreen("Artist") { q ->
        val mine = repo.tracks.value.map { it.artist }.distinct().filter { it.contains(q, true) }.sortedBy(::sortKey).take(20)
        listOf(Item("Use \u201C$q\u201D", arrow = false) { filters = filters.copy(artist = q); pod.back() }) +
            mine.map { name -> Item(name, arrow = false) { filters = filters.copy(artist = name); pod.back() } }
    }.also { it.keyboard = a.controls.profile == Profile.KEYPAD }

    private fun results(f: Filters): ListScreen = menu(f.label.replaceFirstChar { it.uppercase() }, "Nothing found") {
        val q = mixQuery(f)
        when (f.kind) {
            Kind.SONGS -> ytRows(YouTubeSource.search(q))
            Kind.ALBUMS -> YouTubeSource.searchAlbums(q).map { r -> Item(r.title, sub = r.subtitle, cover = r.thumbnail) { openAlbum(r) } }
            Kind.PLAYLISTS -> Videos.playlists(q).map { p -> Item(p.title, sub = p.subtitle.ifBlank { null }, cover = p.thumbnail) { pod.push(ytPlaylist(p)) } }
            Kind.VIDEOS -> videoRows(Videos.musicVideos(q))
        }
    }

    // ---------- music videos ----------

    private fun videoRows(list: List<YtSong>): List<Item> = list.map { v ->
        Item(v.title, arrow = false, sub = v.artist, cover = v.thumbnail, onLong = { pod.push(videoActions(v)) }) { playVideo(v) }
    }

    private fun playVideo(v: YtSong) = a.startActivity(android.content.Intent(a, VideoActivity::class.java)
        .putExtra(VideoActivity.EXTRA_ID, v.videoId).putExtra(VideoActivity.EXTRA_TITLE, "${v.artist} \u2013 ${v.title}"))

    private fun videoActions(v: YtSong): ListScreen = menu(v.title) {
        listOf(
            Item("Play Video", arrow = false) { pod.back(); playVideo(v) },
            Item("Download Video", arrow = false) { pod.back(); downloadVideo(v) },
            Item("Play Song", arrow = false) { pod.back(); play(listOf(v.toTrack()), 0) },
            Item("Download Song", arrow = false) { pod.scope.launch { Downloads.enqueue(listOf(v)); done("Downloading song") } },
        )
    }

    private fun downloadVideo(v: YtSong) {
        pod.flash("Downloading video\u2026")
        // app-wide scope: leaving the menu must not cancel the download
        videoScope.launch {
            val r = runCatching { Videos.download(a.applicationContext, v) }
            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) {
                pod.flash(if (r.isSuccess) "Saved to Music Videos" else r.exceptionOrNull()?.message ?: "Download failed")
            }
        }
    }

    private val videoScope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.IO)

    private fun savedVideos(): ListScreen = menu("Music Videos", "No saved videos \u2013 hold select on a video to download it") {
        Videos.saved(a).map { (name, uri) ->
            Item(name, arrow = false) {
                a.startActivity(android.content.Intent(a, VideoActivity::class.java).setData(uri).putExtra(VideoActivity.EXTRA_TITLE, name))
            }
        }
    }

    private suspend fun searchRows(q: String): List<Item> {
        val local = repo.tracks.value.filter { it.title.contains(q, true) || it.artist.contains(q, true) || it.album.contains(q, true) }.take(25)
        return coroutineScope {
            val songs = async { runCatching { YouTubeSource.search(q) } }
            val albums = async { runCatching { YouTubeSource.searchAlbums(q) } }
            val artists = async { runCatching { com.ctify.player.youtube.YtBrowse.searchArtists(q) }.getOrDefault(emptyList()) }
            val s = songs.await(); val al = albums.await()
            trackRows(local, artist = true) +
                artists.await().take(3).map { r -> Item(r.name, sub = "Artist \u00b7 ${r.subtitle}", cover = r.thumbnail) { pod.push(artistPage(r)) } } +
                al.getOrDefault(emptyList()).take(8).map { r -> Item(r.title, sub = "Album \u00b7 ${r.subtitle}", cover = r.thumbnail) { openAlbum(r) } } +
                ytRows(s.getOrDefault(emptyList())) +
                listOf(Item("Music Videos for \u201C$q\u201D") { pod.push(menu("Music Videos", "No videos found") { videoRows(Videos.musicVideos(q)) }) }) +
                if (s.isFailure && al.isFailure) listOf(Item("Online search failed", arrow = false) {}) else emptyList()
        }
    }

    // ---------- radio ----------

    // ---------- movies & tv ----------

    private fun moviesMenu(): ListScreen = menu("Movies & TV") {
        val online = !NetworkGate.offline.value
        val cats = if (online) runCatching { Movies.catalogs() }.getOrDefault(emptyList()) else emptyList()
        listOfNotNull(
            if (online) Item("Search\u2026", preview = Preview.SEARCH) { pod.push(movieSearch()) } else null,
            if (online) Item("Free Movies & TV", sub = "Internet Archive: public domain films, old TV, cartoons") { pod.push(archiveMenu()) } else null,
        ) + cats.map { c -> Item(c.name) { pod.push(catalogMenu(c)) } } + listOf(
            Item("Downloaded") { pod.push(savedVideos()) },
            Item("Add-ons", sub = "${Movies.addons.size} installed") { pod.push(addonsMenu()) },
        )
    }

    private fun movieSearch() = SearchScreen("Search Movies & TV") { q ->
        coroutineScope {
            val adds = async { runCatching { Movies.searchAddons(q) }.getOrDefault(emptyList()) }
            val free = async { runCatching { Movies.archive(Movies.archiveSearch(q), 40) }.getOrDefault(emptyList()) }
            // until a stream add-on is installed only the free films play, so they come first
            if (Movies.hasStreams()) titleRows(adds.await()) + titleRows(free.await(), free = true)
            else titleRows(free.await(), free = true) + titleRows(adds.await())
        }.ifEmpty { listOf(Item("Nothing found", arrow = false) {}) }
    }.also { it.keyboard = a.controls.profile == Profile.KEYPAD }

    private fun archiveMenu(): ListScreen = menu("Free Movies & TV") {
        listOf(Item("Most Watched") { pod.push(titles("Most Watched") { Movies.archive(Movies.CURATED) }) }) +
            Movies.SHELVES.map { (name, q) -> Item(name) { pod.push(titles(name) { Movies.archive(q) }) } } + listOf(
            Item("Genres") { pod.push(menu("Genres") { Movies.GENRES.map { g -> Item(g) { pod.push(titles(g) { Movies.archive(Movies.archiveGenre(g)) }) } } }) },
            Item("Decades") { pod.push(menu("Decades") { Movies.DECADES.reversed().map { d -> Item(d) { pod.push(titles(d) { Movies.archive(Movies.archiveDecade(d)) }) } } }) },
        )
    }

    private fun catalogMenu(c: Movies.Catalog): ListScreen = menu(c.name, "Nothing here") {
        (if (c.genres.isNotEmpty()) listOf(Item("By Genre") {
            pod.push(menu("Genres") { c.genres.map { g -> Item(g) { pod.push(titles(g) { Movies.catalog(c, genre = g) }) } } })
        }) else emptyList()) + titleRows(Movies.catalog(c))
    }

    private fun titles(name: String, load: suspend () -> List<Movies.Title>) = menu(name, "Nothing found") { titleRows(load()) }

    private fun titleRows(list: List<Movies.Title>, free: Boolean = false) = list.map { t ->
        Item(t.name, sub = (if (free) "Free \u00b7 " else "") + listOf(when (t.type) { "movie" -> "Movie"; "series" -> "Series"; else -> Movies.typeLabel(t.type) }, t.sub).filter { it.isNotBlank() }.joinToString(" \u00b7 "), cover = t.poster) {
            pod.push(if (t.type == "series") seriesMenu(t) else streamsMenu(t, t.id, t.name))
        }
    }

    private fun seriesMenu(t: Movies.Title): ListScreen = menu(t.name, "No episodes") {
        Movies.episodes(t).groupBy { it.season }.map { (season, eps) ->
            Item(if (season == 0) "Specials" else "Season $season", sub = "${eps.size} episodes") {
                pod.push(menu(if (season == 0) "Specials" else "Season $season") {
                    eps.map { e -> Item("${e.number}. ${e.name}".trim()) { pod.push(streamsMenu(t, e.id, "${t.name} S${season}E${e.number}")) } }
                })
            }
        }
    }

    /** chosen subtitle language for this session ("" = off) */
    private var subLang: String? = null

    /** The ways to watch a title: select plays, hold select downloads to Movies/KeyPod. */
    private fun streamsMenu(t: Movies.Title, videoId: String, name: String): ListScreen = menu(name, "No streams") {
        val (streams, torrents) = Movies.streams(t, videoId)
        val subs = Movies.pickSubs(streams.flatMap { it.subtitles })
        val lang = subLang?.takeIf { l -> l.isEmpty() || subs.any { it.lang == l } } ?: subs.firstOrNull()?.lang.orEmpty()
        val chosen = subs.sortedBy { if (it.lang == lang) 0 else 1 }.takeIf { lang.isNotEmpty() }.orEmpty()
        listOfNotNull(
            if (subs.isNotEmpty()) Item("Subtitles: " + Movies.langName(lang), sub = "${subs.size} " + if (subs.size == 1) "language" else "languages", arrow = false) {
                val order = listOf("") + subs.map { it.lang }
                subLang = order[(order.indexOf(lang) + 1) % order.size]; refresh()
            } else null,
            if (streams.isEmpty() && torrents == 0) Item("No streams found", sub = if (t.source == Movies.ADDONS) "Stream add-ons go in Movies & TV \u2192 Add-ons" else null, arrow = false) {} else null,
            if (torrents > 0) Item("$torrents torrent streams skipped", sub = "KeyPod only plays direct web streams", arrow = false) {} else null,
        ) + streams.map { s ->
            Item(s.label, arrow = false, onLong = {
                val r = runCatching { Movies.download(name, Movies.Stream(s.label, s.url, chosen)) }
                pod.flash(if (r.isSuccess) "Downloading to Movies/KeyPod" else "Download failed")
            }) {
                pod.scope.launch {
                    val local = Movies.localSubs(chosen)
                    a.startActivity(android.content.Intent(a, VideoActivity::class.java).setData(android.net.Uri.parse(s.url))
                        .putExtra(VideoActivity.EXTRA_TITLE, name)
                        .putExtra(VideoActivity.EXTRA_SUBS, local.map { it.url }.toTypedArray())
                        .putExtra(VideoActivity.EXTRA_SUB_LANGS, local.map { it.lang }.toTypedArray()))
                }
            }
        }
    }

    private fun addonsMenu(): ListScreen = menu("Add-ons") {
        Movies.addons.map { url ->
            val m = runCatching { Movies.manifest(url) }.getOrNull()
            Item(m?.optString("name") ?: url, sub = m?.optString("description")?.take(80) ?: "Not reachable", arrow = false,
                onLong = { Movies.addons = Movies.addons - url; refresh(); pod.flash("Removed") }) { pod.flash("Hold select to remove") }
        } + listOf(
            Item("Add Add-on\u2026", sub = "Type its address (manifest.json)") {
                pod.push(SearchScreen("Add-on Address") { q ->
                    val url = Movies.normalize(q)
                    listOf(Item("Install $url", arrow = false) {
                        pod.scope.launch {
                            val m = runCatching { Movies.manifest(url) }
                            if (m.isFailure) return@launch pod.flash("Not an add-on")
                            Movies.addons = Movies.addons + url
                            pod.flash("Installed " + m.getOrNull()?.optString("name").orEmpty()); pod.back(); refresh()
                        }
                    })
                })
            },
            Item("Reset to Defaults", arrow = false) { Movies.addons = listOf(Movies.CINEMETA, Movies.OPENSUBTITLES); refresh() },
        )
    }

    // ---------- podcasts ----------

    private val speeds = listOf(1f, 1.25f, 1.5f, 1.75f, 2f, 0.8f)
    private fun speedLabel(s: Float) = (if (s % 1f == 0f) "${s.toInt()}" else "$s".trimEnd('0')) + "\u00D7"

    private fun podcastsMenu(): ListScreen = menu("Podcasts") {
        val online = !NetworkGate.offline.value
        val lang = Podcasts.lang
        listOfNotNull(
            if (online) Item("Search\u2026", preview = Preview.SEARCH) { pod.push(podSearch()) } else null,
            if (online && Podcasts.recentSearches().isNotEmpty()) Item("Recent Searches") { pod.push(recentSearches()) } else null,
            if (online) Item("Top Shows", sub = lang.label) { pod.push(topShows()) } else null,
            if (online) Item("New Episodes", sub = "From your subscriptions") {
                pod.push(menu("New Episodes", "Subscribe to shows to see their new episodes here") { episodeRows(Podcasts.newEpisodes()) })
            } else null,
            Item("Subscriptions") { pod.push(menu("Subscriptions", "No subscriptions \u2013 open a show and select Subscribe") { showRows(Podcasts.subscriptions()) }) },
            Item("Downloaded Episodes") { pod.push(downloadedEpisodes()) },
            Item("Language: " + lang.label, sub = "For search and Top Shows") {
                pod.push(menu("Language") {
                    Podcasts.LANGS.map { l -> Item((if (l == Podcasts.lang) "\u2713 " else "") + l.label, arrow = false) { Podcasts.lang = l; pod.back(); refresh() } }
                })
            },
            Item("Speed: " + speedLabel(Podcasts.speed.value), sub = "Episodes only, the voice keeps its pitch", arrow = false) {
                Podcasts.setSpeed(speeds[(speeds.indexOf(Podcasts.speed.value) + 1) % speeds.size]); refresh()
            },
        )
    }

    private fun podSearch() = SearchScreen("Search Podcasts") { q ->
        // a search counts once you open one of its shows (not every half-typed word)
        showRows(Podcasts.search(q)) { Podcasts.rememberSearch(q) }.ifEmpty { listOf(Item("No shows found", arrow = false) {}) }
    }.also { it.keyboard = a.controls.profile == Profile.KEYPAD }

    private fun recentSearches(): ListScreen = menu("Recent Searches", "No searches yet") {
        Podcasts.recentSearches().map { q -> Item(q) { pod.push(menu(q, "No shows found") { showRows(Podcasts.search(q)) { Podcasts.rememberSearch(q) } }) } } +
            if (Podcasts.recentSearches().isNotEmpty()) listOf(Item("Clear Recent Searches", arrow = false) { Podcasts.clearSearches(); refresh() }) else emptyList()
    }

    private fun topShows(): ListScreen = menu("Top Shows") {
        listOf(Item("All Categories") { pod.push(menu("Top Shows", "No shows") { showRows(Podcasts.top(null)) }) }) +
            Podcasts.GENRES.map { g -> Item(g.first) { pod.push(menu(g.first, "No shows") { showRows(Podcasts.top(g)) }) } }
    }

    private fun showRows(shows: List<Podcasts.Show>, opened: () -> Unit = {}) = shows.map { s ->
        Item(s.title, sub = s.author, cover = s.image) { opened(); pod.push(showMenu(s)) }
    }

    private fun showMenu(s: Podcasts.Show): ListScreen = menu(s.title, "No episodes") {
        val f = Podcasts.feed(s.feedUrl)
        listOf(Item(if (Podcasts.isSubscribed(s.feedUrl)) "\u2713 Subscribed" else "Subscribe", sub = f.language?.let { "Language: $it" }, arrow = false) {
            pod.flash(if (Podcasts.toggleSubscription(s)) "Subscribed" else "Unsubscribed"); refresh()
        }) + episodeRows(f.episodes.map { it to (f.image ?: s.image) })
    }

    private fun minutes(ms: Long) = if (ms <= 0) "" else if (ms >= 3_600_000) "${ms / 3_600_000} h ${ms / 60_000 % 60} min" else "${ms / 60_000} min"

    private fun episodeRows(eps: List<Pair<Podcasts.Episode, String?>>) = eps.map { (e, cover) ->
        val bits = listOfNotNull(
            Podcasts.dateLabel(e.date).ifEmpty { null }, minutes(e.durationMs).ifEmpty { null },
            Podcasts.played(e.id, e.durationMs)?.let { "${(it * 100).toInt()}% played" },
            if (Podcasts.isDownloaded(e)) "\u2193" else null, if (e.chaptersUrl != null) "Chapters" else null, if (e.transcriptUrl != null) "Transcript" else null,
        )
        Item(e.title, arrow = false, sub = bits.joinToString(" \u00b7 "), cover = e.image ?: cover, trackId = e.id,
            onLong = { pod.push(episodeActions(e, cover)) }) { playEpisode(e, cover) }
    }

    private fun playEpisode(e: Podcasts.Episode, cover: String?) = play(listOf(Podcasts.track(e, cover)), 0)

    private fun episodeActions(e: Podcasts.Episode, cover: String?): ListScreen = menu(e.title) {
        listOfNotNull(
            Item("Play", arrow = false) { pod.back(); playEpisode(e, cover) },
            Item("Play Next", arrow = false) { val t = Podcasts.track(e, cover); repo.remember(listOf(t)); PlayerHub.playNext(t.id); done("Plays next") },
            if (Podcasts.isDownloaded(e)) Item("Delete Download", arrow = false) { Podcasts.delete(e.id); done("Download deleted") }
            else Item("Download", arrow = false) { pod.back(); downloadEpisode(e) },
            if (Podcasts.resumeAt(e.id) > 0) Item("Mark as Unplayed", arrow = false) { Podcasts.markUnplayed(e.id); done("Starts from the beginning") } else null,
        )
    }

    private fun downloadEpisode(e: Podcasts.Episode) {
        pod.flash("Downloading episode\u2026")
        // app-wide scope: leaving the menu must not stop it
        Podcasts.scope.launch {
            val r = runCatching { Podcasts.download(e) }
            pod.flash(if (r.isSuccess) "Saved to Podcasts/KeyPod" else r.exceptionOrNull()?.message ?: "Download failed")
        }
    }

    private fun downloadedEpisodes(): ListScreen = menu("Downloaded Episodes", "No downloads \u2013 hold select on an episode to download it") {
        val all = Podcasts.downloaded()
        all.mapIndexed { i, t ->
            Item(t.title, arrow = false, sub = listOf(t.artist, t.album).filter { it.isNotBlank() }.joinToString(" \u00b7 "), cover = t.coverUri, trackId = t.id,
                onLong = { pod.push(menu(t.title) { listOf(Item("Delete Download", arrow = false) { Podcasts.delete(t.id); pod.back(); refresh() }) }) }) { play(all, i) }
        }
    }

    /** Chapters of what's playing (podcast or YouTube); select one to jump there. */
    private fun chaptersMenu(): ListScreen = menu("Chapters", "No chapters") {
        val list = com.ctify.player.youtube.Chapters.current.value
        val now = com.ctify.player.youtube.Chapters.indexAt(list, PlayerHub.ui.value.positionMs)
        list.mapIndexed { i, ch ->
            val at = ch.startMs / 1000
            Item((if (i == now) "\u25B6 " else "") + ch.title, sub = if (at >= 3600) "%d:%02d:%02d".format(at / 3600, at / 60 % 60, at % 60) else "%d:%02d".format(at / 60, at % 60), arrow = false) {
                PlayerHub.seek(ch.startMs.toInt()); pod.back(); pod.back()
            }
        }
    }

    private fun radioMenu(): ListScreen = menu("Radio") {
        listOf(
            Item("Favorites") { pod.push(stations("Favorites") { radio.favorites.first() }) },
            Item("Recently Played") { pod.push(stations("Recently Played") { radio.recents.first() }) },
            Item("Popular") { pod.push(stations("Popular") { radio.search(StationQuery(sort = StationSort.VOTES, limit = 80)).getOrThrow() }) },
            Item("Genres") {
                pod.push(menu("Genres") {
                    GENRES.map { g -> Item(g) { pod.push(stations(g) { radio.search(StationQuery(tags = listOf(g.lowercase()), limit = 100)).getOrThrow() }) } } +
                        Item("All Station Tags") {
                            pod.push(menu("All Station Tags") {
                                radio.tagIndex().getOrThrow().filter { it.count >= 10 }.sortedBy { it.name.lowercase() }.map { t ->
                                    Item(t.name.replaceFirstChar { it.uppercase() }, sub = "${t.count} stations") {
                                        pod.push(stations(t.name) { radio.search(StationQuery(tags = listOf(t.name), limit = 100)).getOrThrow() })
                                    }
                                }
                            })
                        }
                })
            },
            Item("Countries") {
                pod.push(menu("Countries") {
                    radio.countries().getOrThrow().map { c ->
                        Item(c.name) { pod.push(stations(c.name) { radio.search(StationQuery(countryCode = c.code, limit = 100)).getOrThrow() }) }
                    }
                })
            },
            Item("Heard on Radio") { pod.push(heard()) },
        )
    }

    private fun stations(title: String, get: suspend () -> List<Station>) = menu(title, "No stations") {
        val list = get()
        val favs = radio.favoriteIds.first()
        list.mapIndexed { i, st ->
            Item(st.name, arrow = false, sub = st.tagList.take(3).joinToString(", ").ifBlank { null }, cover = st.favicon, onLong = {
                val fav = st.uuid in favs
                radio.toggleFavorite(st, !fav)
                pod.flash(if (fav) "Removed from Favorites" else "Added to Favorites")
            }) {
                if (PlayerHub.remote == null) pod.flash("Player is starting\u2026")
                else { PlayerHub.playStations(list, i); pod.push(NowPlaying()) }
            }
        }
    }

    private fun heard(): ListScreen = menu("Heard on Radio", "No songs heard yet") {
        radio.heard.first().map { h ->
            Item(listOfNotNull(h.title, h.artist).joinToString(" \u2013 "), arrow = false) {
                pod.flash("Finding song\u2026")
                pod.scope.launch {
                    val song = SongRadio.find(h.artist, h.title) ?: return@launch pod.flash("Not found online")
                    play(listOf(song.toTrack()), 0)
                }
            }
        }
    }

    // ---------- settings ----------

    private fun refresh() = pod.load(pod.top as ListScreen)

    private fun settings(): ListScreen = menu("Settings") {
        val ui = PlayerHub.ui.value
        listOf(
            Item("Shuffle: " + if (ui.shuffle) "Songs" else "Off", arrow = false) { PlayerHub.toggleShuffle(); pod.postDelayed({ refresh() }, 150) },
            Item("Repeat: " + when (ui.repeatMode) { Player.REPEAT_MODE_ALL -> "All"; Player.REPEAT_MODE_ONE -> "One"; else -> "Off" }, arrow = false) {
                PlayerHub.cycleRepeat(); pod.postDelayed({ refresh() }, 150)
            },
            Item("Styles: " + (a.styles.find(a.styles.current)?.name ?: "iPod Classic")) { pod.push(stylesMenu()) },
            Item("Wheel Sensitivity: ${a.controls.sensitivity}") { pod.push(sensitivity()) },
            Item("Artwork: " + when (a.controls.artPx) { 300 -> "Standard"; 1200 -> "Maximum"; else -> "High" }) { pod.push(artwork()) },
            Item("Controls") { pod.push(controlsMenu()) },
            Item("Setup", sub = "Run the welcome steps again") { startSetup() },
            Item("Clicker: " + if (a.controls.clicker) "On" else "Off", arrow = false) { a.controls.clicker = !a.controls.clicker; refresh() },
            Item("Offline Mode: " + if (NetworkGate.offline.value) "On" else "Off", arrow = false) {
                NetworkGate.setOffline(!NetworkGate.offline.value)
                pod.flash(if (NetworkGate.offline.value) "Offline: only music on your phone" else "Online")
                refresh()
            },
            Item("Audio Quality: " + Videos.AUDIO_QUALITIES.first { it.first == Videos.audioItag(a) }.second, sub = "Streaming and song downloads, when YouTube has it", arrow = false) {
                val q = Videos.AUDIO_QUALITIES; Videos.setAudioItag(a, q[(q.indexOfFirst { it.first == Videos.audioItag(a) } + 1) % q.size].first); refresh()
            },
            Item("Video Downloads: " + Videos.VIDEO_QUALITIES.first { it.first == Videos.videoMax(a) }.second, sub = "Above 1080p saves as WebM (VP9)", arrow = false) {
                val q = Videos.VIDEO_QUALITIES; Videos.setVideoMax(a, q[(q.indexOfFirst { it.first == Videos.videoMax(a) } + 1) % q.size].first); refresh()
            },
            Item("Download Liked Songs: " + if (autoLiked) "On (Wi-Fi)" else "Off", arrow = false) {
                autoLiked = !autoLiked
                if (autoLiked) { autoSave(repo.favoriteTracks()); if (NetworkGate.isMetered()) pod.flash("Starts on Wi-Fi") }
                refresh()
            },
            Item("Download Only When Charging: " + if (Downloads.chargingOnly.value) "On" else "Off", arrow = false) {
                Downloads.setChargingOnly(!Downloads.chargingOnly.value); refresh()
            },
            Item("Extras", sub = "Games") { pod.push(extras()) },
            Item("About") { pod.push(about()) },
        )
    }

    private fun controlsMenu(): ListScreen = menu("Controls") {
        val c = a.controls
        listOf(
            Item("Layout: ${c.profile.label}", arrow = false) { c.profile = Profile.entries[(c.profile.ordinal + 1) % Profile.entries.size]; refresh() },
            Item("Detect Layout (found ${c.detected.label})", arrow = false) { c.auto(); refresh(); pod.flash(c.profile.label) },
            Item("Keys", sub = "See and change every key") { pod.push(keybinds(null)) },
            Item("Learn Keys") { pod.push(LearnKeys()) },
            Item("Reset Keys" + if (c.learned.isEmpty()) "" else " (${c.learned.size} learned)", arrow = false) { c.learned = emptyMap(); refresh(); pod.flash("Default keys") },
            Item("Wheel Sensitivity: ${c.sensitivity}") { pod.push(sensitivity()) },
            Item("Wheel: " + if (c.circular) "Circular" else "Straight", arrow = false) { c.circular = !c.circular; refresh() },
            Item("Invert Scroll: " + if (c.invert) "On" else "Off", arrow = false) { c.invert = !c.invert; refresh() },
            Item("Key Test") { pod.push(KeyTest()) },
        )
    }

    // ---------- styles (Rockbox themes) ----------

    private fun stylesMenu(): ListScreen = menu("Styles") {
        val st = a.styles
        val cur = st.current
        listOf(Item((if (cur == null) "\u2713 " else "") + "iPod Classic", arrow = false) { a.applyStyle(null); refresh() }) +
            st.installed().map { s ->
                Item((if (s.id == cur) "\u2713 " else "") + s.name, arrow = false, onLong = { pod.push(styleActions(s)) }) {
                    a.applyStyle(s.id); refresh()
                }
            } +
            // zips kept in Download/KeyPod/Styles whose style isn't installed (deleted, or KeyPod reinstalled)
            st.notInstalled().map { (name, uri) ->
                Item(name.removeSuffix(".zip"), sub = "In your Styles folder \u2013 select to install", arrow = false) {
                    pod.scope.launch {
                        val r = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { runCatching { st.installSaved(uri, name) } }
                        r.onFailure { pod.flash(it.message ?: "Install failed") }
                        r.getOrNull()?.firstOrNull()?.let { a.styleInstalled(it) }
                    }
                }
            } +
            listOf(
                Item("Import .zip\u2026", sub = "Opens Download/KeyPod/Styles", arrow = false) { a.importStyle() },
                Item("Get Styles") { pod.push(getStyles()) },
            )
    }

    private fun styleActions(s: Style): ListScreen = menu(s.name) {
        listOf(Item("Use This Style", arrow = false) { pod.back(); a.applyStyle(s.id); refresh() }) +
            fitItems(s, player = false) +
            Item("Player Options") {
                // the preview needs the style on screen
                if (a.styles.current != s.id) a.applyStyle(s.id)
                pod.push(PlayerOptions { fitItems(s, player = true) { a.applyStyle(s.id) } })
            } +
            Item("Delete", arrow = false) {
                val wasCurrent = a.styles.current == s.id
                a.styles.delete(s)
                if (wasCurrent) a.applyStyle(null)
                pod.back(); refresh(); pod.flash("Deleted ${s.name}")
            }
    }

    /** Menus Fit / Player Fit and the settings of the chosen mode, each row cycling its choices. */
    private fun fitItems(s: Style, player: Boolean, onChange: (() -> Unit)? = null): List<Item> {
        val st = a.styles
        val k = if (player) "p" else ""
        val mode = if (player) st.playerFit(s.id) else st.fit(s.id)
        val modes = (if (player) listOf(Styles.SAME) else emptyList()) + listOf(Styles.ADAPTIVE, Styles.FILL, Styles.LAYOUT, Styles.ORIGINAL)
        fun changed() { if (onChange != null) onChange() else { if (st.current == s.id) a.applyStyle(s.id); refresh() } }
        val head = Item((if (player) "Player Fit: " else "Menus Fit: ") + mode, arrow = false) {
            val next = modes[(modes.indexOf(mode) + 1) % modes.size]
            if (player) st.setPlayerFit(s.id, next) else st.setFit(s.id, next)
            changed()
        }
        val more = when (mode) {
            Styles.ADAPTIVE -> listOf(Item("Background: " + st.background(s.id, k), arrow = false, child = true) {
                st.setBackground(s.id, k, if (st.background(s.id, k) == Styles.MIRROR) Styles.STRETCH else Styles.MIRROR)
                changed()
            })
            // where Fill Screen adds room, and how: each third of the theme cycles its own way
            Styles.FILL -> Styles.SECTIONS.mapIndexed { i, name ->
                Item("$name: " + st.fillModes(s.id, k)[i], arrow = false, child = true) {
                    val ways = listOf(Styles.STRETCH, Styles.REPEAT, Styles.COLOUR, Styles.OFF)
                    st.setFillMode(s.id, k, i, ways[(ways.indexOf(st.fillModes(s.id, k)[i]) + 1) % ways.size])
                    changed()
                }
            }
            else -> emptyList()
        }
        return listOf(head) + more
    }

    /** Most Popular, then one list per year with that year's 30 most downloaded themes. */
    private fun getStyles(): ListScreen = menu("Get Styles", "No themes found") {
        val all = a.styles.siteThemes()
        listOf(Item("Most Popular", sub = "${all.size} themes") { pod.push(themeList("Most Popular", all)) }) +
            all.filter { it.year > 0 }.groupBy { it.year }.toSortedMap(compareByDescending { it }).map { (y, ts) ->
                Item("$y", sub = "${minOf(30, ts.size)} themes") { pod.push(themeList("$y", ts.take(30))) }
            }
    }

    private fun themeList(title: String, themes: List<SiteTheme>): ListScreen = menu(title, "No themes found") {
        themes.map { t ->
            Item(t.name, sub = "${t.author.ifBlank { "unknown" }}" + (if (t.downloads > 0) " \u00B7 ${t.downloads} downloads" else ""),
                cover = t.image, onLong = { pod.push(themeInfo(t)) }) { installTheme(t) }
        }
    }

    private fun themeInfo(t: SiteTheme): ListScreen = menu(t.name) {
        val info = listOf(Item("Install", arrow = false) { pod.back(); installTheme(t) }) +
            listOfNotNull("by ${t.author}", if (t.downloads > 0) "${t.downloads} downloads" else null, t.size.ifBlank { null }?.let { "Size: $it" },
                if (t.current) "Works with current Rockbox" else "Made for an older Rockbox").map { Item(it, arrow = false) {} }
        info + wrap(t.description, 34).map { Item(it, arrow = false) {} }
    }

    private fun wrap(text: String, width: Int): List<String> {
        val out = ArrayList<String>(); val line = StringBuilder()
        for (w in text.split(' ')) {
            if (line.length + w.length + 1 > width && line.isNotEmpty()) { out += line.toString(); line.setLength(0) }
            if (line.isNotEmpty()) line.append(' ')
            line.append(w)
        }
        if (line.isNotEmpty()) out += line.toString()
        return out
    }

    private fun installTheme(t: SiteTheme) {
        pod.flash("Installing ${t.name}\u2026")
        pod.scope.launch {
            val r = runCatching { a.styles.downloadTheme(t) }
            r.onFailure { pod.flash(it.message ?: "Install failed") }
            r.getOrNull()?.firstOrNull()?.let { a.styleInstalled(it) }
        }
    }

    /** Offered after installing a style whose fonts come from Rockbox's font pack. */
    fun fontsPrompt(s: Style): ListScreen = menu("Fonts Needed") {
        listOf(
            Item("Download Rockbox Fonts (10 MB)", arrow = false) {
                pod.back(); pod.flash("Downloading fonts\u2026")
                pod.scope.launch {
                    runCatching { a.styles.downloadFontPack() }
                        .onSuccess { a.applyStyle(s.id); pod.flash("Fonts installed") }
                        .onFailure { pod.flash(it.message ?: "Font download failed") }
                }
            },
            Item("Use Without", arrow = false) { pod.back() },
            Item("${s.name} uses fonts from the", arrow = false) {},
            Item("Rockbox font pack; without it", arrow = false) {},
            Item("KeyPod uses similar fonts.", arrow = false) {},
        )
    }

    /** Select sets the level and stays here, so the new feel can be tried on this very list. */
    // ---------- first-launch setup ----------

    var setupDone: Boolean
        get() = prefs.getBoolean("setup_done", false)
        set(v) { prefs.edit().putBoolean("setup_done", v).apply() }

    /** The Welcome flow: KeyPod fading in, then phone, wheel, keys, sounds, style, permissions, tour, keys to know. */
    fun startSetup() = pod.push(Hello { pod.push(setupPhone()) }.also { it.welcome = true })

    private fun finishSetup() {
        setupDone = true
        pod.home()
        pod.flash("Enjoy KeyPod")
    }

    /** A Welcome step: a menu that fades in rather than sliding. */
    private fun step(title: String, build: suspend () -> List<Item>): ListScreen = menu(title, "", build).also { it.welcome = true }

    private fun setupPhone(): ListScreen {
        val c = a.controls
        // the real phone, not the build's fallback layout
        val titan = android.os.Build.MANUFACTURER.contains("unihertz", true) && android.os.Build.MODEL.contains("titan", true)
        return step("Your Phone \u00B7 1/9") {
            listOf(
                Item("Which phone is this?", arrow = false) {},
                Item("Unihertz Titan 2 Elite", sub = if (titan) "Detected \u2013 tuned for it" else "Keyboard and Scroll Assist") {
                    c.profile = Profile.SCROLL_ASSIST; c.circular = true; c.learned = emptyMap()
                    pod.push(setupWheel())
                },
                Item("Other Keyboard Phone", sub = "QWERTY keys") { c.profile = Profile.QWERTY; c.learned = emptyMap(); pod.push(setupWheel()) },
                Item("Other Keypad Phone", sub = "Number keys") { c.profile = Profile.KEYPAD; c.learned = emptyMap(); pod.push(setupWheel()) },
                Item("Skip, Use Defaults", arrow = false) { finishSetup() },
            )
        }.also { it.sel = if (titan) 1 else if (c.detected == Profile.KEYPAD) 3 else 2 }
    }

    /** Wheel type and sensitivity, tried out on this very list. */
    private fun setupWheel(): ListScreen = step("Wheel \u00B7 2/9") {
        val c = a.controls
        val sa = c.profile == Profile.SCROLL_ASSIST
        listOf(
            Item("Continue", sub = if (sa) "Turn the Scroll Assist circle to try the levels" else "Scroll here to try the levels") { pod.push(setupKeybinds()) },
            Item("Wheel: " + if (c.circular) "Circle" else "Straight Swipe", sub = if (c.circular) "Draw circles, like the iPod's wheel" else "Swipe up and down", arrow = false) { c.circular = !c.circular; refresh() },
        ) + (10 downTo 1).map { n ->
            val name = when (n) { 1 -> " (lowest)"; 5 -> " (default)"; 10 -> " (highest)"; else -> "" }
            Item((if (n == c.sensitivity) "\u2713 " else "") + "Sensitivity $n$name", arrow = false) { c.sensitivity = n; refresh(); pod.flash("Sensitivity $n") }
        }
    }

    private fun setupKeybinds(): ListScreen = keybinds { pod.push(setupSounds()) }.also { it.welcome = true }

    /** Every action with its key; select one and press a new key for it. [next] adds Continue (Welcome). */
    private fun keybinds(next: (() -> Unit)?): ListScreen = menu(if (next != null) "Keys \u00B7 3/9" else "Keys") {
        val c = a.controls
        val welcome = next != null
        listOfNotNull(next?.let { Item("Continue", sub = "Select an action below to give it another key") { it() } }) +
            LearnKeys.ALL.map { (act, label) ->
                val keys = keysFor(act, "").ifEmpty { "No key" } + when (act) { Act.BACK -> " (hold: Options)"; Act.SELECT -> " (hold: song menu)"; Act.OPTIONS -> " \u00b7 or hold " + keysFor(Act.BACK); else -> "" }
                Item(label, sub = keys, arrow = false) { pod.push(LearnKeys(listOf(act to label), merge = true).also { it.welcome = welcome }) }
            } + listOf(
                Item("Learn All Keys", sub = "Press each button once, hold one to skip") { pod.push(LearnKeys().also { it.welcome = welcome }) },
                Item("Reset to Default Keys", arrow = false) { c.learned = emptyMap(); refresh(); pod.flash("Default keys") },
            )
    }

    private fun setupSounds(): ListScreen = step("Sound \u00B7 4/9") {
        val c = a.controls
        listOf(
            Item("Continue") { pod.push(setupStyle()) },
            Item("Clicker: " + if (c.clicker) "On" else "Off", sub = "The wheel's tick sound", arrow = false) { c.clicker = !c.clicker; refresh() },
            Item("Artwork: " + when (c.artPx) { 300 -> "Standard"; 1200 -> "Maximum"; else -> "High" }, sub = "Sharper covers use more data", arrow = false) {
                c.artPx = when (c.artPx) { 300 -> 600; 600 -> 1200; else -> 300 }; refresh()
            },
        )
    }

    private fun setupStyle(): ListScreen = step("Style \u00B7 5/9") {
        val st = a.styles
        listOf(
            Item("Continue", sub = "Using " + (st.find(st.current)?.name ?: "iPod Classic")) { pod.push(setupMusic()) },
            Item("iPod Classic", sub = "The look you see now", arrow = false) { a.applyStyle(null); refresh() },
            Item("Get Styles", sub = "Rockbox themes, fitted to your screen") { pod.push(getStyles()) },
        )
    }

    private fun setupMusic(): ListScreen = step("Music \u00B7 6/9") {
        listOf(
            Item("Allow Music Access", sub = "To find the songs on your phone") { a.askMusic(); pod.push(setupNotify()) },
            Item("Not Now", arrow = false) { pod.push(setupNotify()) },
        )
    }

    private fun setupNotify(): Screen =
        if (android.os.Build.VERSION.SDK_INT < 33) tour()
        else step("Notifications \u00B7 7/9") {
            listOf(
                Item("Allow Notifications", sub = "Player controls on the lock screen") { a.askNotifications(); pod.push(tour()) },
                Item("Not Now", arrow = false) { pod.push(tour()) },
            )
        }

    /** 8/9: what KeyPod can do, one feature a page. */
    private fun tour(): Screen {
        val keypad = a.controls.profile == Profile.KEYPAD
        val blue = 0xFF58C7EF.toInt() to 0xFF2E6FB0.toInt()
        return Tour(listOf(
            Tour.Page("\u266B", blue.first, blue.second, "Your Music", "Artists, albums, playlists and Cover Flow,", "sorted the iPod way."),
            Tour.Page("\u2315", 0xFF8FD16A.toInt(), 0xFF3F8F2F.toInt(), "Stream and Search", "Search YouTube Music as you type, or mix", "filters: 90s + Rock + Most Popular."),
            Tour.Page("\u2665", 0xFFFF8A9E.toInt(), 0xFFD0204A.toInt(), "Liked and Downloads", "Press " + keysFor(Act.LIKE, "") + " to like, " + keysFor(Act.DOWNLOAD, "") + " to download.", "Forgot a key? Hold " + keysFor(Act.BACK) + " for Options."),
            Tour.Page("\u25C9", 0xFFFFC46B.toInt(), 0xFFE07B12.toInt(), "Radio", "Thousands of live stations by genre or country,", "and a list of the songs you heard."),
            Tour.Page("\u25D0", 0xFFC59BFF.toInt(), 0xFF6B3FC0.toInt(), "Styles", "Dress KeyPod in Rockbox themes,", "fitted to your screen."),
            Tour.Page("\u2601", 0xFFB7C2CF.toInt(), 0xFF5E6B7A.toInt(), "Offline Mode", "Only the music on your phone,", "nothing goes online."),
            Tour.Page("\u201C", 0xFF7FE0D6.toInt(), 0xFF1F9A8E.toInt(), "Lyrics", "On Now Playing press select twice", "for lyrics that follow the song."),
        )) { pod.push(setupDone()) }.also { it.welcome = true }
    }

    /** The keys to know on this phone, then Start. */
    private fun setupDone(): ListScreen = step("Ready \u00B7 9/9") {
        val c = a.controls
        val keypad = c.profile == Profile.KEYPAD
        val scroll = when { c.profile == Profile.SCROLL_ASSIST -> "Scroll Assist " + if (c.circular) "circle" else "swipe"; c.profile == Profile.QWERTY -> keysFor(Act.UP) + " / " + keysFor(Act.DOWN); else -> "2 / 8" }
        listOf(Item("Start", arrow = false) { finishSetup() }) + listOf(
            "Scroll" to scroll,
            "Select (hold: song menu)" to keysFor(Act.SELECT),
            "Back / menu" to keysFor(Act.BACK),
            "Play / pause" to keysFor(Act.PLAY),
            "Previous / next" to keysFor(Act.PREV, "Left").let { p -> "$p / " + keysFor(Act.NEXT, "Right") },
            "Like" to keysFor(Act.LIKE, ""),
            "Download" to keysFor(Act.DOWNLOAD, ""),
            "Options (forgot a key?)" to "Hold " + keysFor(Act.BACK),
        ).map { (what, keys) -> Item(what, sub = keys, arrow = false) {} }
    }

    /** The keys for [act] on this phone, learned first, without the D-pad and media keys every phone has. */
    private fun keysFor(act: Act, dpad: String = "D-pad"): String {
        val c = a.controls
        val codes = c.learned.filterValues { it == act }.keys + defaultKeys(c.profile).filterValues { it == act }.keys
        val names = codes.filter { k -> android.view.KeyEvent.keyCodeToString(k).let { !it.contains("DPAD") && !it.contains("MEDIA") && !it.contains("ESCAPE") && !it.contains("NUMPAD") } }
            .filter { k -> c.profile == Profile.KEYPAD || k !in android.view.KeyEvent.KEYCODE_0..android.view.KeyEvent.KEYCODE_9 && k != android.view.KeyEvent.KEYCODE_STAR && k != android.view.KeyEvent.KEYCODE_POUND }
            .map(::keyName).distinct()
        return names.take(2).joinToString(" or ").ifEmpty { if (dpad.isEmpty()) "" else if (dpad == "D-pad") dpad else "D-pad $dpad".lowercase().replaceFirstChar { it.uppercase() } }
    }

    private fun keyName(code: Int): String = when (code) {
        android.view.KeyEvent.KEYCODE_DEL -> "Backspace"
        android.view.KeyEvent.KEYCODE_STAR -> "*"
        android.view.KeyEvent.KEYCODE_POUND -> "#"
        android.view.KeyEvent.KEYCODE_SOFT_LEFT -> "Left soft key"
        android.view.KeyEvent.KEYCODE_SOFT_RIGHT -> "Right soft key"
        else -> android.view.KeyEvent.keyCodeToString(code).removePrefix("KEYCODE_").replace('_', ' ').lowercase().replaceFirstChar { it.uppercase() }
    }

    private fun sensitivity(): ListScreen = menu("Wheel Sensitivity") {
        val c = a.controls
        (1..10).map { n ->
            val name = when (n) { 1 -> " (lowest)"; 5 -> " (default)"; 10 -> " (highest)"; else -> "" }
            Item((if (n == c.sensitivity) "\u2713 " else "") + "$n$name", arrow = false) { c.sensitivity = n; refresh(); pod.flash("Sensitivity $n") }
        }.reversed()
    }.also { it.sel = 10 - a.controls.sensitivity }

    private fun artwork(): ListScreen = menu("Artwork") {
        val c = a.controls
        listOf(300 to "Standard", 600 to "High", 1200 to "Maximum").map { (px, name) ->
            Item((if (px == c.artPx) "\u2713 " else "") + "$name ($px px)", arrow = false) { c.artPx = px; refresh(); pod.invalidate() }
        }
    }

    private fun about(): ListScreen = menu("About") {
        listOf(
            "KeyPod ${com.keypod.BuildConfig.VERSION_NAME}",
            "Songs: ${repo.tracks.value.size}",
            "Layout: ${a.controls.profile.label}",
            "${android.os.Build.MANUFACTURER} ${android.os.Build.MODEL}",
            "Android ${android.os.Build.VERSION.RELEASE}",
            "GPL-3.0 \u00b7 engine from ctify",
        ).map { Item(it, arrow = false) {} }
    }
}

/** how long an expanding menu group takes to grow or shrink */
const val GROW_MS = 220L
