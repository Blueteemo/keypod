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

    /** marks "download the streamed songs of this list" (the usual case) */
    private val DEFAULT_DOWNLOAD: suspend () -> Unit = {}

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
        // the download queue itself waits for Wi-Fi
        if (!autoLiked || NetworkGate.offline.value) return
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
                lastUndo?.let { (label, undo) -> Item(label, arrow = false) { undo(); lastUndo = null; done("Restored") } },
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
        val lists = com.ctify.player.data.PlaylistRecency.order(repo.playlists.value)
        listOfNotNull(
            Item("New Playlist\u2026") { pod.push(namePrompt("New Playlist", "") { n -> repo.createPlaylist(n); com.ctify.player.data.PlaylistRecency.touch(n); pod.back(); refresh(); pod.flash("Made $n \u2013 hold select on songs to add them") }) },
            lastUndo?.let { (label, undo) -> Item(label, arrow = false) { undo(); lastUndo = null; refresh(); pod.flash("Restored") } },
            Item(OTG, onLong = { pod.push(actions(OTG, { lib(repo.playlistTracks(OTG)) })) }) { pod.push(songs(OTG, emptyList(), clear = true, playlist = OTG)) },
            Item("Liked Songs", onLong = { pod.push(actions("Liked Songs", { lib(repo.favoriteTracks()) })) }) { pod.push(songs("Liked Songs", lib(repo.favoriteTracks()))) },
            Item("Recently Played") { pod.launchList("Recently Played") { repo.recentlyPlayed(50).first() } },
            Item("Top 25 Most Played") { pod.launchList("Top 25 Most Played") { repo.mostPlayed(25).first() } },
        ) + lists.filter { it.name != OTG }.map { p ->
            Item(p.name, sub = "${p.trackIds.size} songs", onLong = { pod.push(playlistActions(p.name)) }) { pod.push(songs(p.name, emptyList(), playlist = p.name)) }
        }
    }

    private fun playlistActions(name: String): ListScreen = actions(name, { lib(repo.playlistTracks(name)) }) {
        listOf(
            Item("Rename") {
                pod.push(namePrompt("Rename Playlist", name) { n ->
                    if (n != name) { repo.renamePlaylist(name, n); com.ctify.player.data.PlaylistRecency.rename(name, n) }
                    pod.back(); pod.back(); refresh(); pod.flash("Renamed to $n")
                })
            },
            Item("Delete", arrow = false) {
                lastUndo = "Undo Delete \u201C$name\u201D" to repo.deletePlaylist(name)
                pod.back(); refresh(); pod.flash("Deleted \u2013 Undo is at the top")
            },
        )
    }

    private fun PodView.launchList(title: String, get: suspend () -> List<Track>): Unit =
        push(menu(title, "No songs") { trackRows(get(), artist = true) })

    private fun artists(): ListScreen = menu("Artists", "No music found") {
        lib().map { it.artist }.distinct().sortedBy(::sortKey).map { name ->
            Item(name, onLong = { pod.push(actions(name, { lib().filter { it.artist == name } })) }) { pod.push(albums(name, lib().filter { it.artist == name })) }
        }
    }

    private fun albums(title: String, tracks: List<Track>): ListScreen = menu(title, "No music found") {
        val groups = tracks.groupBy { it.album }.toSortedMap(compareBy(::sortKey))
        val all = if (title != "Albums" && groups.size > 1) listOf(Item("All Songs") { pod.push(songs(title, tracks.sortedBy { sortKey(it.title) })) }) else emptyList()
        all + groups.map { (album, t) ->
            Item(album, sub = t[0].artist, cover = t[0].coverUri, audio = t[0].uri, onLong = { pod.push(actions(album, { t }, artist = t[0].artist)) }) { pod.push(songs(album, t)) }
        }
    }

    private fun songs(title: String, tracks: List<Track>, artist: Boolean = false, clear: Boolean = false, search: Boolean = false, playlist: String? = null): ListScreen = menu(title, "No songs") {
        // a playlist is read again each time, so removed and moved songs show at once
        @Suppress("NAME_SHADOWING") val tracks = playlist?.let { lib(repo.playlistTracks(it)) } ?: tracks
        listHead(tracks) + (if (search && tracks.isNotEmpty()) listOf(Item("Search Songs\u2026", preview = Preview.SEARCH) {
            pod.push(SearchScreen("Search Songs") { q ->
                trackRows(tracks.filter { it.title.contains(q, true) || it.artist.contains(q, true) || it.album.contains(q, true) }, artist = true)
                    .ifEmpty { listOf(Item("No songs match", arrow = false) {}) }
            }.also { it.keyboard = a.controls.profile == Profile.KEYPAD })
        }) else emptyList()) + trackRows(tracks, artist, playlist) + if (clear && tracks.isNotEmpty()) listOf(Item("Clear Playlist", arrow = false) {
            repo.removeFromPlaylist(OTG, tracks.map { it.id }); pod.flash("Playlist cleared"); pod.back()
        }) else emptyList()
    }

    private fun trackRows(tracks: List<Track>, artist: Boolean, playlist: String? = null): List<Item> = tracks.mapIndexed { i, t ->
        if (artist) Item(t.title, arrow = false, onLong = { pod.push(songActions(t, playlist)) }, sub = t.artist, cover = t.coverUri, audio = t.uri, trackId = t.id, marks = marks(t)) { play(tracks, i) }
        else Item(t.title, arrow = false, onLong = { pod.push(songActions(t, playlist)) }, trackId = t.id, marks = marks(t)) { play(tracks, i) }
    }

    /** Settings → Downloads: how downloads behave, and everything waiting, downloading or saved. */
    private fun downloadSettings(): ListScreen = menu("Downloads") {
        val wifi = NetworkGate.wifiOnlyDownloads.value
        val songs = Downloads.all().first()
        val waiting = songs.count { it.state == DownloadState.QUEUED || it.state == DownloadState.RUNNING }
        val others = Downloading.all(a)
        listOf(
            Item("Wi-Fi Only: " + if (wifi) "On" else "Off", sub = if (wifi) "Mobile data is never used for downloads" else "Downloads also use mobile data", arrow = false) {
                NetworkGate.setWifiOnlyDownloads(!wifi)
                // the song queue picks up the new rule at once (episodes and films keep the rule they started with)
                Downloads.kick(replace = true)
                refresh()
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
            Item("Songs", sub = if (waiting > 0) "$waiting " + (if (wifiWait()) "waiting for Wi-Fi" else "in progress") else "${songs.count { it.state == DownloadState.DONE }} saved") { pod.push(downloads()) },
            Item("Episodes & Films", sub = others.count { it.second != "Saved" }.let { n -> if (n > 0) "$n in progress" else "${others.size} saved" }) {
                pod.push(menu("Episodes & Films", "Nothing yet") {
                    Downloading.all(a).map { (title, state, id) ->
                        Item(title, sub = state, arrow = false, onLong = { Downloading.remove(a, id); refresh(); pod.flash("Removed") }) { pod.flash("Hold select to remove") }
                    }
                })
            },
        ) + Videos.active.map { (title, state) -> Item(title, sub = "Music video \u00b7 $state", arrow = false) {} }
    }

    private fun downloads(): ListScreen = menu("Downloads", "Nothing downloaded yet") {
        val all = Downloads.all().first()
        val rows = all.map { d ->
            val state = when (d.state) {
                DownloadState.QUEUED -> if (wifiWait()) "waiting for Wi-Fi" else "waiting"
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

    // ---------- one menu for everything (hold select) ----------

    /**
     * Whatever a row is (song, album, artist, playlist, episode, show), its hold-select menu has the
     * same rows in the same order: Play, Shuffle, Play Next, Add to Queue, Add to Playlist, Download,
     * Like, Go to Artist/Album, then its own extras (rename, delete, remove...). Rows that don't apply are left out.
     */
    private fun actions(
        title: String,
        tracks: suspend () -> List<Track>,
        download: (suspend () -> Unit)? = DEFAULT_DOWNLOAD,
        like: Track? = null,
        artist: String? = null,
        album: Pair<String, List<Track>>? = null,
        queue: Boolean = true,
        /** one song or episode: no Shuffle */
        single: Boolean = false,
        extra: suspend () -> List<Item> = { emptyList() },
    ): ListScreen = menu(title) {
        fun withTracks(go: (List<Track>) -> Unit) = pod.scope.launch {
            val list = runCatching { tracks() }.getOrDefault(emptyList())
            if (list.isEmpty()) pod.flash("Nothing to play") else go(list)
        }
        listOfNotNull(
            Item("Play", arrow = false) { withTracks { pod.back(); play(it, 0) } },
            if (!single) Item("Shuffle", arrow = false) { withTracks { pod.back(); play(it.shuffled(), 0) } } else null,
            if (queue) Item("Play Next", arrow = false) { withTracks { l -> repo.remember(l); l.asReversed().forEach { PlayerHub.playNext(it.id) }; done("Plays next") } } else null,
            if (queue) Item("Add to Queue", arrow = false) { withTracks { l -> repo.remember(l); l.forEach { PlayerHub.addToQueue(it.id) }; done("Added to queue") } } else null,
            Item("Add to Playlist") { pod.push(pickPlaylist(title, tracks)) },
            download?.let { d ->
                Item("Download", arrow = false) {
                    pod.scope.launch {
                        if (d === DEFAULT_DOWNLOAD) {
                            val songs = tracks().filter { it.isStreamed() && it.ytVideoId() != null && !isSaved(it) }.map { it.toYtSong() }
                            if (songs.isEmpty()) return@launch done("Already on your phone")
                            done(queued(Downloads.enqueue(songs)))
                        } else { pod.back(); d() }
                    }
                }
            },
            like?.let { t -> Item(if (repo.isFavorite(t.id)) "Unlike" else "Like", arrow = false) { done(if (toggleLike(t)) "\u2665 Liked" else "Unliked") } },
            artist?.let { n -> Item("Go to Artist") { pod.push(artistOnline(n)) } },
            album?.let { (n, l) -> Item("Go to Album") { pod.push(songs(n, l)) } },
        ) + extra()
    }

    /** "Downloading 12 songs", or that they wait for Wi-Fi. */
    private fun queued(n: Int) = when {
        n == 0 -> "Already downloading"
        NetworkGate.wifiOnlyDownloads.value && NetworkGate.isMetered() -> "$n " + (if (n == 1) "song waits" else "songs wait") + " for Wi-Fi"
        else -> "Downloading $n " + if (n == 1) "song" else "songs"
    }

    /** Play, Shuffle and Download at the top of every song list. */
    private fun listHead(tracks: List<Track>, download: (suspend () -> Unit)? = DEFAULT_DOWNLOAD): List<Item> {
        if (tracks.isEmpty()) return emptyList()
        val missing = tracks.filter { it.isStreamed() && it.ytVideoId() != null && !isSaved(it) }
        return listOfNotNull(
            Item("Play", arrow = false) { play(tracks, 0) },
            Item("Shuffle", arrow = false) { play(tracks.shuffled(), 0) },
            if (download != null && (download !== DEFAULT_DOWNLOAD || missing.isNotEmpty())) Item("Download", sub = if (download === DEFAULT_DOWNLOAD) "${missing.size} songs not on your phone" else null, arrow = false) {
                pod.scope.launch { if (download === DEFAULT_DOWNLOAD) pod.flash(queued(Downloads.enqueue(missing.map { it.toYtSong() }))) else download() }
            } else null,
        )
    }

    private fun songActions(t: Track, playlist: String? = null): ListScreen = if (Podcasts.isEpisode(t.id)) episodeNowActions(t) else {
        val yt = t.ytVideoId()
        val local = lib().filter { it.album == t.album && it.artist == t.artist && t.album.isNotBlank() }
        actions(t.title, { listOf(t) }, single = true, download = if (t.isStreamed() && yt != null && !isSaved(t)) DEFAULT_DOWNLOAD else null, like = t, artist = t.artist, album = if (local.size > 1) t.album to local else null) {
            listOfNotNull(
                Item("Add to $OTG", arrow = false) { addAll(OTG, listOf(t)); done("Added to $OTG") },
                Item("Start Radio", arrow = false) { startRadio(t) },
                if (yt != null) Item("Watch Music Video", arrow = false) { pod.back(); playVideo(t.toYtSong()) } else null,
                if (yt != null) Item("Download Music Video", arrow = false) { pod.back(); downloadVideo(t.toYtSong()) } else null,
                if (com.ctify.player.youtube.Chapters.current.value.isNotEmpty() && PlayerHub.playback.value?.track?.id == t.id) Item("Chapters") { pod.push(chaptersMenu()) } else null,
            ) + (playlist?.let { name ->
                val ids = repo.playlists.value.firstOrNull { it.name == name }?.trackIds.orEmpty()
                val at = ids.indexOf(t.id)
                listOfNotNull(
                    Item("Remove from Playlist", arrow = false) {
                        val undo = repo.removeFromPlaylist(name, t.id); lastUndo = "Undo Remove \u201C${t.title}\u201D" to undo
                        pod.back(); refresh(); pod.flash("Removed \u2013 Undo is in Options")
                    },
                    if (at > 0) Item("Move Up", arrow = false) { repo.moveInPlaylist(name, at, at - 1); pod.back(); (pod.top as? ListScreen)?.let { it.sel = (it.sel - 1).coerceAtLeast(0) }; refresh() } else null,
                    if (at in 0 until ids.size - 1) Item("Move Down", arrow = false) { repo.moveInPlaylist(name, at, at + 1); pod.back(); (pod.top as? ListScreen)?.let { it.sel++ }; refresh() } else null,
                )
            } ?: emptyList())
        }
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

    /** the last thing you deleted or removed, offered as Undo in Options and Playlists */
    private var lastUndo: Pair<String, () -> Unit>? = null

    private fun addAll(name: String, tracks: List<Track>) {
        repo.remember(tracks)
        if (repo.playlists.value.none { it.name == name }) repo.createPlaylistWithTracks(name, tracks.map { it.id })
        else { val have = repo.playlists.value.first { it.name == name }.trackIds.toSet(); tracks.filter { it.id !in have }.forEach { repo.addToPlaylist(name, it.id) } }
        com.ctify.player.data.PlaylistRecency.touch(name)
    }

    /** New Playlist… first, then your playlists, the ones you used last first. */
    private fun pickPlaylist(title: String, tracks: suspend () -> List<Track>): ListScreen = menu("Add to Playlist") {
        fun add(name: String) = pod.scope.launch {
            val l = runCatching { tracks() }.getOrDefault(emptyList())
            if (l.isEmpty()) return@launch pod.flash("Nothing to add")
            addAll(name, l)
            while (pod.top.title == "Add to Playlist" || pod.top.title == "New Playlist" || pod.top.title == title) pod.back()
            pod.flash("Added to $name")
        }
        listOf(Item("New Playlist\u2026") { pod.push(namePrompt("New Playlist", "") { add(it) }) }) +
            com.ctify.player.data.PlaylistRecency.order(repo.playlists.value).filter { it.name != OTG }.map { p -> Item(p.name, sub = "${p.trackIds.size} songs", arrow = false) { add(p.name) } } +
            Item(OTG, arrow = false) { add(OTG) }
    }

    /** Type a name; [ok] gets it. Starts with [start] typed in. */
    private fun namePrompt(title: String, start: String, ok: (String) -> Unit) = SearchScreen(title) { q ->
        val n = q.trim()
        if (n.isEmpty()) emptyList()
        else if (repo.playlists.value.any { it.name.equals(n, true) } && !n.equals(start, true)) listOf(Item("\u201C$n\u201D already exists", arrow = false) {})
        else listOf(Item("Use \u201C$n\u201D", arrow = false) { ok(n) })
    }.also { s -> s.query.append(start); s.keyboard = a.controls.profile == Profile.KEYPAD }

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
        get().map { p -> playlistItem(p) }
    }

    private fun playlistItem(p: YtPlaylistRef) = Item(p.title, sub = p.subtitle.ifBlank { null }, cover = p.thumbnail,
        onLong = { pod.push(actions(p.title, { YouTubeSource.playlistSongs(p.id).map { it.toTrack() } })) }) { pod.push(ytPlaylist(p)) }

    private fun ytPlaylist(p: YtPlaylistRef): ListScreen = menu(p.title, "No songs") {
        val songs = YouTubeSource.playlistSongs(p.id)
        listHead(songs.map { it.toTrack() }) + ytRows(songs)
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
                albums.await().map { r -> albumItem(r, "Album \u00b7 ${r.subtitle}") } +
                ytRows(songs.await())
        }
    }

    private fun albumItem(r: YtPlaylistRef, sub: String?) = Item(r.title, sub = sub, cover = r.thumbnail, onLong = {
        pod.push(actions(r.title, { YouTubeSource.album(r.id).songs.map { it.toTrack() } },
            download = { YouTubeSource.album(r.id).let { al -> pod.flash(queued(Downloads.enqueue(al.songs, al))) } }))
    }) { openAlbum(r) }

    private fun openAlbum(r: YtPlaylistRef): Unit = pod.push(menu(r.title, "No songs") {
        val al = YouTubeSource.album(r.id)
        listHead(al.songs.map { it.toTrack() }) { pod.flash(queued(Downloads.enqueue(al.songs, al))) } + trackRows(al.songs.map { it.toTrack() }, artist = false)
    })

    private fun artistPage(ref: com.ctify.player.youtube.YtArtistRef): ListScreen =
        menu(ref.name, "Nothing found") { artistRows(ref, repo.tracks.value.filter { it.artist.equals(ref.name, true) }) }

    /** Albums, Singles & EPs, Top Songs and Download Discography, from the artist's YouTube Music page. */
    private suspend fun artistRows(ref: com.ctify.player.youtube.YtArtistRef, local: List<Track>): List<Item> {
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
    private fun discography(name: String, albums: List<com.ctify.player.youtube.YtRelease>): ListScreen = menu("Download Discography") {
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
            Kind.ALBUMS -> YouTubeSource.searchAlbums(q).map { r -> albumItem(r, r.subtitle) }
            Kind.PLAYLISTS -> Videos.playlists(q).map { p -> playlistItem(p) }
            Kind.VIDEOS -> videoRows(Videos.musicVideos(q))
        }
    }

    // ---------- music videos ----------

    private fun videoRows(list: List<YtSong>): List<Item> = list.map { v ->
        Item(v.title, arrow = false, sub = v.artist, cover = v.thumbnail, onLong = { pod.push(videoActions(v)) }) { playVideo(v) }
    }

    private fun playVideo(v: YtSong) = a.startActivity(android.content.Intent(a, VideoActivity::class.java)
        .putExtra(VideoActivity.EXTRA_ID, v.videoId).putExtra(VideoActivity.EXTRA_TITLE, "${v.artist} \u2013 ${v.title}"))

    private fun videoActions(v: YtSong): ListScreen = actions(v.title, { listOf(v.toTrack()) }, single = true, like = v.toTrack(), artist = v.artist) {
        listOf(
            Item("Watch Video", arrow = false) { pod.back(); playVideo(v) },
            Item("Download Video", arrow = false) { pod.back(); downloadVideo(v) },
        )
    }

    private fun downloadVideo(v: YtSong) {
        pod.flash(if (wifiWait()) "Video waits for Wi-Fi" else "Downloading video\u2026")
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
                artists.await().take(3).map { r -> Item(r.name, sub = "Artist \u00b7 ${r.subtitle}", cover = r.thumbnail, onLong = {
                    pod.push(actions(r.name, { com.ctify.player.youtube.YtBrowse.artist(r).topSongs?.let { id -> YouTubeSource.playlistSongs(id).map { it.toTrack() } }.orEmpty() }))
                }) { pod.push(artistPage(r)) } } +
                al.getOrDefault(emptyList()).take(8).map { r -> albumItem(r, "Album \u00b7 ${r.subtitle}") } +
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
        Item(t.name, sub = (if (free) "Free \u00b7 " else "") + listOf(when (t.type) { "movie" -> "Movie"; "series" -> "Series"; else -> Movies.typeLabel(t.type) }, t.sub).filter { it.isNotBlank() }.joinToString(" \u00b7 "), cover = t.poster, onLong = {
            // films have no songs: their menu is just Play and Download, which pick a stream
            pod.push(menu(t.name) {
                listOf(
                    Item("Play") { pod.back(); pod.push(if (t.type == "series") seriesMenu(t) else streamsMenu(t, t.id, t.name)) },
                    Item("Download") { pod.back(); pod.push(if (t.type == "series") seriesMenu(t) else streamsMenu(t, t.id, t.name)); pod.flash("Hold select on a stream to download it") },
                )
            })
        }) {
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
                pod.flash(r.exceptionOrNull()?.message ?: if (wifiWait()) "Waits for Wi-Fi" else "Downloading to Movies/KeyPod")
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
        Item(s.title, sub = s.author, cover = s.image, onLong = {
            // a show's Play/Shuffle are its newest 20 episodes
            pod.push(actions(s.title, { Podcasts.feed(s.feedUrl).let { f -> f.episodes.take(20).map { Podcasts.track(it, f.image ?: s.image) } } }, download = null) {
                listOf(Item(if (Podcasts.isSubscribed(s.feedUrl)) "Unsubscribe" else "Subscribe", arrow = false) { done(if (Podcasts.toggleSubscription(s)) "Subscribed" else "Unsubscribed") })
            })
        }) { opened(); pod.push(showMenu(s)) }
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

    private fun episodeActions(e: Podcasts.Episode, cover: String?): ListScreen =
        actions(e.title, { listOf(Podcasts.track(e, cover)) }, single = true, download = if (Podcasts.isDownloaded(e)) null else ({ downloadEpisode(e) })) {
            listOfNotNull(
                if (Podcasts.resumeAt(e.id) > 0) Item("Mark as Unplayed", arrow = false) { Podcasts.markUnplayed(e.id); done("Starts from the beginning") } else null,
                if (Podcasts.isDownloaded(e)) Item("Delete Download", arrow = false) { Podcasts.delete(e.id); done("Download deleted") } else null,
            )
        }

    private fun downloadEpisode(e: Podcasts.Episode) {
        val r = runCatching { Podcasts.download(e) }
        pod.flash(r.exceptionOrNull()?.message ?: if (wifiWait()) "Waits for Wi-Fi" else "Downloading episode")
    }

    /** true when a download asked for now has to wait for Wi-Fi */
    private fun wifiWait() = NetworkGate.wifiOnlyDownloads.value && NetworkGate.isMetered()

    private fun downloadedEpisodes(): ListScreen = menu("Downloaded Episodes", "No downloads \u2013 hold select on an episode to download it") {
        val all = Podcasts.downloaded()
        all.mapIndexed { i, t ->
            Item(t.title, arrow = false, sub = listOf(t.artist, t.album).filter { it.isNotBlank() }.joinToString(" \u00b7 "), cover = t.coverUri, trackId = t.id,
                onLong = { pod.push(actions(t.title, { listOf(t) }, single = true, download = null) { listOf(Item("Delete Download", arrow = false) { Podcasts.delete(t.id); pod.back(); refresh() }) }) }) { play(all, i) }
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
                pod.push(menu(st.name) {
                    listOf(
                        Item("Play", arrow = false) { pod.back(); PlayerHub.playStations(list, i); pod.push(NowPlaying()) },
                        Item(if (fav) "Unlike" else "Like", sub = "Radio \u2192 Favorites", arrow = false) { radio.toggleFavorite(st, !fav); done(if (fav) "Removed from Favorites" else "\u2665 Added to Favorites") },
                    )
                })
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
            Item("Downloads", sub = if (NetworkGate.wifiOnlyDownloads.value) "Wi-Fi only" else "Wi-Fi and mobile data") { pod.push(downloadSettings()) },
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
