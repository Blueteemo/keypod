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

    fun main(): ListScreen = menu("KeyPod") {
        val st = PlayerHub.playback.value
        listOfNotNull(
            Item("Music") { pod.push(music()) },
            Item("Discover") { pod.push(discover()) },
            Item("Search", preview = Preview.SEARCH) { pod.push(search()) },
            Item("Radio", preview = Preview.RADIO) { pod.push(radioMenu()) },
            Item("Extras", preview = Preview.GAMES) { pod.push(extras()) },
            Item("Settings", preview = Preview.SETTINGS) { pod.push(settings()) },
            Item("Shuffle Songs", arrow = false) { shuffleAll() },
            if (st?.track != null || st?.station != null) Item("Now Playing", preview = Preview.NOW) { pod.push(NowPlaying()) } else null,
        )
    }

    private fun shuffleAll() {
        val all = repo.tracks.value
        if (all.isEmpty()) return pod.flash("No music found")
        play(all.shuffled(), 0)
    }

    // ---------- library ----------

    private fun extras(): ListScreen = menu("Extras") {
        listOf(Item("Games") { pod.push(menu("Games") { listOf(Item("Brick") { pod.push(Brick()) }) }) })
    }

    /** Albums for Cover Flow, in the same order as the Albums menu. */
    private fun coverFlow() = CoverFlow(repo.tracks.value.groupBy { it.album }.toSortedMap(compareBy(::sortKey)).values.map { a -> a.sortedBy { it.title } }) { album ->
        pod.push(songs(album[0].album, album))
    }

    private fun music(): ListScreen = menu("Music") {
        listOf(
            Item("Cover Flow") { pod.push(coverFlow()) },
            Item("Playlists") { pod.push(playlists()) },
            Item("Artists") { pod.push(artists()) },
            Item("Albums") { pod.push(albums("Albums", repo.tracks.value)) },
            Item("Songs") { pod.push(songs("Songs", repo.tracks.value.sortedBy { sortKey(it.title) })) },
            Item("Downloads") { pod.push(downloads()) },
        )
    }

    private fun playlists(): ListScreen = menu("Playlists") {
        val lists = repo.playlists.value
        listOf(
            Item(OTG) { pod.push(songs(OTG, repo.playlistTracks(OTG), clear = true)) },
            Item("Liked Songs") { pod.push(songs("Liked Songs", repo.favoriteTracks())) },
            Item("Recently Played") { pod.launchList("Recently Played") { repo.recentlyPlayed(50).first() } },
            Item("Top 25 Most Played") { pod.launchList("Top 25 Most Played") { repo.mostPlayed(25).first() } },
        ) + lists.filter { it.name != OTG }.map { p -> Item(p.name) { pod.push(songs(p.name, repo.playlistTracks(p.name))) } }
    }

    private fun PodView.launchList(title: String, get: suspend () -> List<Track>): Unit =
        push(menu(title, "No songs") { trackRows(get(), artist = true) })

    private fun artists(): ListScreen = menu("Artists", "No music found") {
        repo.tracks.value.map { it.artist }.distinct().sortedBy(::sortKey).map { name ->
            Item(name) { pod.push(albums(name, repo.tracks.value.filter { it.artist == name })) }
        }
    }

    private fun albums(title: String, tracks: List<Track>): ListScreen = menu(title, "No music found") {
        val groups = tracks.groupBy { it.album }.toSortedMap(compareBy(::sortKey))
        val all = if (title != "Albums" && groups.size > 1) listOf(Item("All Songs") { pod.push(songs(title, tracks.sortedBy { sortKey(it.title) })) }) else emptyList()
        all + groups.map { (album, t) -> Item(album, sub = t[0].artist, cover = t[0].coverUri, audio = t[0].uri) { pod.push(songs(album, t)) } }
    }

    private fun songs(title: String, tracks: List<Track>, artist: Boolean = false, clear: Boolean = false): ListScreen = menu(title, "No songs") {
        trackRows(tracks, artist) + if (clear && tracks.isNotEmpty()) listOf(Item("Clear Playlist", arrow = false) {
            repo.removeFromPlaylist(OTG, tracks.map { it.id }); pod.flash("Playlist cleared"); pod.back()
        }) else emptyList()
    }

    private fun trackRows(tracks: List<Track>, artist: Boolean): List<Item> = tracks.mapIndexed { i, t ->
        if (artist) Item(t.title, arrow = false, onLong = { pod.push(songActions(t)) }, sub = t.artist, cover = t.coverUri, audio = t.uri, trackId = t.id) { play(tracks, i) }
        else Item(t.title, arrow = false, onLong = { pod.push(songActions(t)) }, trackId = t.id) { play(tracks, i) }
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
        pod.push(NowPlaying())
    }

    fun nowActions() {
        val t = PlayerHub.playback.value?.track ?: return
        if (PlayerHub.playback.value?.station != null) return
        pod.push(songActions(t))
    }

    private fun songActions(t: Track): ListScreen = menu(t.title) {
        val streamed = t.isStreamed()
        val yt = t.ytVideoId()
        listOfNotNull(
            Item("Play Next", arrow = false) { repo.remember(listOf(t)); PlayerHub.playNext(t.id); done("Plays next") },
            Item("Add to Queue", arrow = false) { repo.remember(listOf(t)); PlayerHub.addToQueue(t.id); done("Added to queue") },
            Item("Add to $OTG", arrow = false) { addTo(OTG, t); done("Added to $OTG") },
            Item("Add to Playlist") { pod.push(pickPlaylist(t)) },
            Item(if (repo.isFavorite(t.id)) "Unlike" else "Like", arrow = false) {
                repo.remember(listOf(t)); repo.toggleFavorite(t.id); done(if (repo.isFavorite(t.id)) "Liked" else "Unliked")
            },
            if (streamed && yt != null) Item("Download", arrow = false) {
                pod.scope.launch { Downloads.enqueue(listOf(t.toYtSong())); done("Downloading") }
            } else null,
            Item("Start Radio", arrow = false) { startRadio(t) },
            Item("Go to Artist") { pod.push(artistOnline(t.artist)) },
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

    private fun discover(): ListScreen = menu("Discover") {
        listOf(
            Item("Home") { pod.push(shelf("Home") { YtBrowse.playlists(YtBrowse.browse("FEmusic_home")) }) },
            Item("Charts") { pod.push(shelf("Charts") { YouTubeSource.charts() }) },
            Item("Moods & Genres") {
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
        trackRows(al.songs.map { it.toTrack() }, artist = false) + listOf(Item("Download Album", arrow = false) {
            pod.scope.launch { val n = Downloads.enqueue(al.songs, al); pod.flash("Downloading $n songs") }
        })
    })

    fun search(): SearchScreen = SearchScreen(::searchRows).also { it.keyboard = a.controls.profile == Profile.KEYPAD }

    private suspend fun searchRows(q: String): List<Item> {
        val local = repo.tracks.value.filter { it.title.contains(q, true) || it.artist.contains(q, true) || it.album.contains(q, true) }.take(25)
        return coroutineScope {
            val songs = async { runCatching { YouTubeSource.search(q) } }
            val albums = async { runCatching { YouTubeSource.searchAlbums(q) } }
            val s = songs.await(); val al = albums.await()
            trackRows(local, artist = true) +
                al.getOrDefault(emptyList()).take(8).map { r -> Item(r.title, sub = "Album \u00b7 ${r.subtitle}", cover = r.thumbnail) { openAlbum(r) } } +
                ytRows(s.getOrDefault(emptyList())) +
                if (s.isFailure && al.isFailure) listOf(Item("Online search failed", arrow = false) {}) else emptyList()
        }
    }

    // ---------- radio ----------

    private fun radioMenu(): ListScreen = menu("Radio") {
        listOf(
            Item("Favorites") { pod.push(stations("Favorites") { radio.favorites.first() }) },
            Item("Recently Played") { pod.push(stations("Recently Played") { radio.recents.first() }) },
            Item("Popular") { pod.push(stations("Popular") { radio.search(StationQuery(sort = StationSort.VOTES, limit = 80)).getOrThrow() }) },
            Item("Genres") {
                pod.push(menu("Genres") {
                    radio.tagIndex().getOrThrow().take(60).map { t ->
                        Item(t.name.replaceFirstChar { it.uppercase() }) { pod.push(stations(t.name) { radio.search(StationQuery(tags = listOf(t.name), limit = 80)).getOrThrow() }) }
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
            Item("Controls") { pod.push(controlsMenu()) },
            Item("Clicker: " + if (a.controls.clicker) "On" else "Off", arrow = false) { a.controls.clicker = !a.controls.clicker; refresh() },
            Item("Download Only When Charging: " + if (Downloads.chargingOnly.value) "On" else "Off", arrow = false) {
                Downloads.setChargingOnly(!Downloads.chargingOnly.value); refresh()
            },
            Item("About") { pod.push(about()) },
        )
    }

    private fun controlsMenu(): ListScreen = menu("Controls") {
        val c = a.controls
        listOf(
            Item("Layout: ${c.profile.label}", arrow = false) { c.profile = Profile.entries[(c.profile.ordinal + 1) % Profile.entries.size]; refresh() },
            Item("Detect Layout (found ${c.detected.label})", arrow = false) { c.auto(); refresh(); pod.flash(c.profile.label) },
            Item("Learn Keys") { pod.push(LearnKeys()) },
            Item("Reset Keys" + if (c.learned.isEmpty()) "" else " (${c.learned.size} learned)", arrow = false) { c.learned = emptyMap(); refresh(); pod.flash("Default keys") },
            Item("Scroll Speed: " + when { c.speed > 1.2f -> "Slow"; c.speed < 0.8f -> "Fast"; else -> "Normal" }, arrow = false) {
                c.speed = when { c.speed > 1.2f -> 1f; c.speed < 0.8f -> 1.5f; else -> 0.6f }; refresh()
            },
            Item("Wheel: " + if (c.circular) "Circular" else "Straight", arrow = false) { c.circular = !c.circular; refresh() },
            Item("Invert Scroll: " + if (c.invert) "On" else "Off", arrow = false) { c.invert = !c.invert; refresh() },
            Item("Button Hints: " + if (c.hints) "On" else "Off", arrow = false) { c.hints = !c.hints; pod.relayout(); refresh() },
            Item("Key Test") { pod.push(KeyTest()) },
        )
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
