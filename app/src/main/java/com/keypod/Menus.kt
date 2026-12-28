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

internal const val OTG = "On-The-Go"

/** Every menu of the iPod tree, built on ctify's library, YouTube, radio and download code. */
class Menus(internal val a: MainActivity) {
    internal val repo get() = a.app.repository
    internal val radio get() = a.app.radio
    internal val pod get() = a.pod

    /** marks "download the streamed songs of this list" (the usual case) */
    internal val DEFAULT_DOWNLOAD: suspend () -> Unit = {}

    internal fun menu(title: String, empty: String = uiText("Empty"), build: suspend () -> List<Item>) =
        ListScreen(title, build).also { it.empty = empty }

    // ---------- main ----------

    // ---------- likes, downloads, offline ----------

    /** downloaded songs, by library id and by YouTube id, for the ↓ mark */
    @Volatile internal var savedIds = emptySet<String>()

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
        // the title bar's download arrow: songs, episodes & films, music videos
        pod.scope.launch {
            while (true) {
                val songs = Downloads.all().first().filter { it.state == DownloadState.QUEUED || it.state == DownloadState.RUNNING }
                val others = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { runCatching { Downloading.all(a) }.getOrDefault(emptyList()) }
                    .filter { it.second != "Saved" && it.second != "Failed" && it.second != "Removed" }
                val n = songs.size + others.size + Videos.active.size
                val one = songs.singleOrNull()?.takeIf { it.bytesTotal > 0 }?.let { "${it.bytesDone * 100 / it.bytesTotal}%" }
                    ?: others.singleOrNull()?.second?.substringAfter("Downloading ", "")?.takeIf { it.endsWith("%") }
                pod.downloading = when {
                    n == 0 -> null
                    n == 1 && one != null -> "\u2193$one"
                    else -> "\u2193 $n"
                }
                kotlinx.coroutines.delay(2000)
            }
        }
    }

    internal fun isSaved(t: Track) = t.id in savedIds || t.ytVideoId()?.let { it in savedIds } == true
    internal fun marks(t: Track): String? =
        ((if (repo.isFavorite(t.id)) "\u2665" else "") + (if (isSaved(t)) "\u2193" else "")).ifEmpty { null }

    internal val prefs get() = a.getSharedPreferences("keypod", android.content.Context.MODE_PRIVATE)
    internal var autoLiked: Boolean
        get() = prefs.getBoolean("auto_liked", false)
        set(v) { prefs.edit().putBoolean("auto_liked", v).apply() }

    /** Download Liked Songs: streamed liked songs are saved, on Wi-Fi only. */
    internal fun autoSave(tracks: List<Track>) {
        // shortcut: checked when a song is liked, at start and when switched on; liking on mobile data waits for the next of those
        // the download queue itself waits for Wi-Fi
        if (!autoLiked || NetworkGate.offline.value) return
        val songs = tracks.filter { it.isStreamed() && !isSaved(it) && it.ytVideoId() != null }.map { it.toYtSong() }
        if (songs.isNotEmpty()) pod.scope.launch { Downloads.enqueue(songs) }
    }

    internal fun toggleLike(t: Track): Boolean {
        repo.remember(listOf(t)); repo.toggleFavorite(t.id)
        val on = repo.isFavorite(t.id)
        if (on) autoSave(listOf(t))
        return on
    }

    /** Now Playing's L key: like or unlike the playing song. */
    fun likeNow() {
        val t = PlayerHub.playback.value?.track ?: return pod.flash(uiText("Nothing to like"))
        pod.heart(toggleLike(t))
    }

    /** Now Playing's K key: download the playing song. */
    fun downloadNow() {
        val t = PlayerHub.playback.value?.track ?: return pod.flash(uiText("Nothing playing"))
        Podcasts.episodeOf(t.id)?.let { e -> return if (Podcasts.isDownloaded(e)) pod.flash(uiText("Already on your phone")) else downloadEpisode(e) }
        when {
            Direct.isDirect(t) -> runCatching { Direct.download(listOf(t)) }.fold({ pod.flash(uiText("\u2193 Downloading")) }, { pod.flash(it.message ?: uiText("Can't download")) })
            isSaved(t) || !t.isStreamed() -> pod.flash(uiText("Already on your phone"))
            t.ytVideoId() == null -> pod.flash(uiText("This one can't be downloaded"))
            else -> pod.scope.launch { val n = Downloads.enqueue(listOf(t.toYtSong())); pod.flash(if (n > 0) uiText("\u2193 Downloading") else uiText("Already downloading")) }
        }
    }

    /** Hold back (or your Options key): everything you can do here, each with its key, for when you forget them. */
    fun options() {
        if (pod.top.title == uiText("Options")) return
        val holdBack = uiFormat("Hold {0}", keysFor(Act.BACK))
        val under = pod.top
        pod.push(menu(uiText("Options")) {
            val st = PlayerHub.playback.value
            val t = st?.track?.takeIf { st.station == null }
            fun key(act: Act) = keysFor(act, "")
            listOfNotNull(
                if (t != null) Item(if (repo.isFavorite(t.id)) uiText("Unlike") else uiText("Like"), sub = key(Act.LIKE) + " \u00b7 " + t.title, arrow = false) { pod.back(); likeNow() } else null,
                if (t != null) Item(uiText("Download"), sub = key(Act.DOWNLOAD) + " \u00b7 " + t.title, arrow = false) { pod.back(); downloadNow() } else null,
                if (t != null) Item(uiText("Song Menu"), sub = uiText("Hold ") + keysFor(Act.SELECT) + " on Now Playing") { pod.back(); nowActions() } else null,
                if (st?.track != null || st?.station != null) Item(if (st.isPlaying) uiText("Pause") else uiText("Play"), sub = keysFor(Act.PLAY), arrow = false) { PlayerHub.togglePlay(); pod.back() } else null,
                if (st != null) Item(uiText("Next"), sub = keysFor(Act.NEXT, "Right"), arrow = false) { PlayerHub.next(); pod.back() } else null,
                if (st != null) Item(uiText("Previous"), sub = keysFor(Act.PREV, "Left"), arrow = false) { PlayerHub.previous(); pod.back() } else null,
                if (com.ctify.player.youtube.Chapters.current.value.isNotEmpty()) Item(uiText("Chapters")) { pod.push(chaptersMenu()) } else null,
                if (st?.track != null && st.station == null) Item(uiText("Up Next")) { pod.push(upNext()) } else null,
                if (st?.track != null || st?.station != null) Item(uiText("Now Playing")) { pod.back(); if (pod.top !is NowPlaying) pod.push(NowPlaying()) } else null,
                Item(uiText("Main Menu"), arrow = false) { pod.home() },
                lastUndo?.let { (label, undo) -> Item(label, arrow = false) { undo(); lastUndo = null; done(uiText("Restored")) } },
                Item(uiText("Keys"), sub = uiText("See and change every key")) { pod.push(keybinds(null)) },
                // the article about the screen under this popup
                helpFor(under.title)?.let { h -> Item(uiText("Help for This Screen"), sub = under.title) { pod.back(); pod.push(h) } },
                Item(uiText("Options"), sub = holdBack + (keysFor(Act.OPTIONS, "").takeIf { it.isNotEmpty() }?.let { " or $it" } ?: ""), arrow = false) { pod.back() },
            )
        })
    }

    /** The library, without streamed songs while offline. */
    internal fun lib(tracks: List<Track> = repo.tracks.value) = if (NetworkGate.offline.value) tracks.filter { !it.isStreamed() || isSaved(it) } else tracks

    fun main(): ListScreen = menu(uiText("KeyPod")) {
        val st = PlayerHub.playback.value
        val online = !NetworkGate.offline.value
        listOfNotNull(
            Item(uiText("Music")) { pod.push(music()) },
            // offline these stay in place, greyed, and say why
            Item(uiText("Search / Discover"), preview = Preview.SEARCH, enabled = online, why = if (online) null else uiText("Offline Mode is on (Settings)")) { pod.push(searchMenu()) },
            Item(uiText("Radio"), preview = Preview.RADIO, enabled = online, why = if (online) null else uiText("Offline Mode is on (Settings)")) { pod.push(radioMenu()) },
            Item(uiText("Podcasts"), preview = Preview.PODCASTS) { pod.push(podcastsMenu()) },
            Item(uiText("Movies & TV")) { pod.push(moviesMenu()) },
            Item(uiText("Settings"), preview = Preview.SETTINGS) { pod.push(settings()) },
            Item(uiText("Shuffle Songs"), arrow = false) { shuffleAll() },
            if (st?.track != null || st?.station != null) Item(uiText("Now Playing"), preview = Preview.NOW) { pod.push(NowPlaying()) } else null,
        )
    }

    internal fun shuffleAll() {
        val all = lib()
        if (all.isEmpty()) return pod.flash(uiText("No music found"))
        play(all.shuffled(), 0)
    }

    // ---------- library ----------


    /** Albums for Cover Flow, in the same order as the Albums menu. */
    internal fun coverFlow() = CoverFlow(lib().groupBy { it.album }.toSortedMap(compareBy(::sortKey)).values.map { a -> a.sortedBy { it.title } }) { album, i ->
        play(album, i)
    }

    /** Music: a Cover Flow strip of your albums on top, the four lists, the rest under More (opens in place). */
    internal fun music(): ListScreen = menu(uiText("Music")) {
        val all = lib()
        val now = android.os.SystemClock.uptimeMillis()
        fun more(label: String, icon: String, go: () -> Unit) = Item(label, icon = icon, child = true, shownAt = musicMoreAt, onSelect = go)
        listOf(
            Item(uiText("Playlists"), icon = "Playlists", value = repo.playlists.value.size.toString()) { pod.push(playlists()) },
            Item(uiText("Artists"), icon = "Artists", value = all.map { it.artist }.distinct().size.toString()) { pod.push(artists()) },
            Item(uiText("Albums"), icon = "Albums", value = all.map { it.album }.distinct().size.toString()) { pod.push(albums(uiText("Albums"), lib())) },
            Item(uiText("Songs"), icon = "Songs", value = all.size.toString()) { pod.push(songs(uiText("Songs"), lib().sortedBy { sortKey(it.title) }, search = true)) },
            Item(if (musicMore) uiText("Less") else uiText("More"), icon = if (musicMore) "Less" else "More", arrow = false) {
                musicMore = !musicMore; musicMoreAt = if (musicMore) now else 0L; refresh()
            },
        ) + if (!musicMore) emptyList() else listOf(
            more(uiText("Cover Flow"), "Cover Flow") { pod.push(coverFlow()) },
            more(uiText("Genres"), "Genres") { pod.push(genres()) },
            more(uiText("Composers"), "Composers") { pod.push(composers()) },
            more(uiText("Compilations"), "Compilations") { pod.push(compilations()) },
            more(uiText("Audiobooks"), "Audiobooks") { pod.push(audiobooksMenu()) },
            more(uiText("Recently Added"), "Recently Added") { pod.push(recentlyAdded()) },
            more(uiText("Smart Playlists"), "Smart Playlists") { pod.push(smartPlaylists()) },
            more(uiText("Downloads"), "Downloads") { pod.push(downloads()) },
            more(uiText("Music Videos"), "Music Videos") { pod.push(savedVideos()) },
        )
    }.also { it.strip = coverFlow() }

    internal fun playlists(): ListScreen = menu(uiText("Playlists")) {
        val lists = com.ctify.player.data.PlaylistRecency.order(repo.playlists.value)
        listOfNotNull(
            Item(uiText("Search Playlists\u2026"), preview = Preview.SEARCH) { pod.push(playlistSearch()) },
            Item(uiText("New Playlist\u2026")) { pod.push(namePrompt(uiText("New Playlist"), "") { n -> repo.createPlaylist(n); com.ctify.player.data.PlaylistRecency.touch(n); pod.back(); refresh(); pod.flash(uiFormat("Made {0} – hold select on songs to add them", n)) }) },
            lastUndo?.let { (label, undo) -> Item(label, arrow = false) { undo(); lastUndo = null; refresh(); pod.flash(uiText("Restored")) } },
            Item(uiText(OTG), onLong = { pod.push(actions(OTG, { lib(repo.playlistTracks(OTG)) })) }) { pod.push(songs(uiText(OTG), emptyList(), clear = true, playlist = OTG)) },
            Item(uiText("Liked Songs"), onLong = { pod.push(actions(uiText("Liked Songs"), { lib(repo.favoriteTracks()) })) }) { pod.push(songs(uiText("Liked Songs"), lib(repo.favoriteTracks()))) },
            Item(uiText("Recently Played")) { pod.launchList(uiText("Recently Played")) { repo.recentlyPlayed(50).first() } },
            Item(uiText("Top 25 Most Played")) { pod.launchList(uiText("Top 25 Most Played")) { repo.mostPlayed(25).first() } },
        ) + lists.filter { it.name != OTG }.map { p ->
            Item(p.name, sub = uiFormat("{0} songs", p.trackIds.size), dot = Tints.of(p.name), onLong = { pod.push(playlistActions(p.name)) }) { pod.push(songs(p.name, emptyList(), playlist = p.name)) }
        }
    }

    internal fun playlistActions(name: String): ListScreen = actions(name, { lib(repo.playlistTracks(name)) }) {
        listOf(
            // the colour rolls in place: select, turn, select
            Item(uiText("Colour: ") + uiText(Tints.NAMES[Tints.index(name)]), arrow = false, choices = Tints.NAMES.map(::uiText), choice = Tints.index(name),
                onChoose = { i -> Tints.set(name, i); refresh(); pod.refreshAll() }) {},
            Item(uiText("Rename")) {
                pod.push(namePrompt(uiText("Rename Playlist"), name) { n ->
                    if (n != name) { repo.renamePlaylist(name, n); com.ctify.player.data.PlaylistRecency.rename(name, n); Tints.rename(name, n) }
                    pod.back(); pod.back(); refresh(); pod.flash(uiFormat("Renamed to {0}", n))
                })
            },
            Item(uiText("Delete"), arrow = false) {
                lastUndo = "Undo Delete \u201C$name\u201D" to repo.deletePlaylist(name)
                pod.back(); refresh(); pod.flash(uiText("Deleted \u2013 Undo is at the top"))
            },
        )
    }

    internal fun PodView.launchList(title: String, get: suspend () -> List<Track>): Unit =
        push(menu(title, uiText("No songs")) { trackRows(get(), artist = true) })

    internal fun artists(): ListScreen = menu(uiText("Artists"), uiText("No music found")) {
        lib().map { it.artist }.distinct().sortedBy(::sortKey).map { name ->
            Item(name, onLong = { pod.push(actions(name, { lib().filter { it.artist == name } })) }) { pod.push(albums(name, lib().filter { it.artist == name })) }
        }
    }

    internal fun albums(title: String, tracks: List<Track>): ListScreen = menu(title, uiText("No music found")) {
        val groups = tracks.groupBy { it.album }.toSortedMap(compareBy(::sortKey))
        val all = if (title != uiText("Albums") && groups.size > 1) listOf(Item(uiText("All Songs")) { pod.push(songs(title, tracks.sortedBy { sortKey(it.title) })) })
            else if (title == uiText("Albums")) listOf(Item(uiText("Search Albums\u2026"), preview = Preview.SEARCH) { pod.push(albumSearch(tracks)) }) else emptyList()
        all + groups.map { (album, t) ->
            Item(album, sub = t[0].artist, cover = t[0].coverUri, audio = t[0].uri, onLong = { pod.push(actions(album, { t }, artist = t[0].artist)) }) { pod.push(songs(album, t)) }
        }
    }

    internal fun songs(title: String, tracks: List<Track>, artist: Boolean = false, clear: Boolean = false, search: Boolean = false, playlist: String? = null): ListScreen = menu(title, uiText("No songs")) {
        // a playlist is read again each time, so removed and moved songs show at once
        @Suppress("NAME_SHADOWING") val tracks = playlist?.let { lib(repo.playlistTracks(it)) } ?: tracks
        listHead(tracks) + (if (search && tracks.isNotEmpty()) listOf(Item(uiText("Search Songs\u2026"), preview = Preview.SEARCH) {
            pod.push(SearchScreen(uiText("Search Songs")) { q ->
                trackRows(tracks.filter { it.title.contains(q, true) || it.artist.contains(q, true) || it.album.contains(q, true) }, artist = true)
                    .ifEmpty { listOf(Item(uiText("No songs match"), arrow = false, enabled = false) {}) }
            }.also { it.keyboard = a.controls.profile == Profile.KEYPAD })
        }) else emptyList()) + trackRows(tracks, artist, playlist) + if (clear && tracks.isNotEmpty()) listOf(Item(uiText("Clear Playlist"), arrow = false) {
            repo.removeFromPlaylist(OTG, tracks.map { it.id }); pod.flash(uiText("Playlist cleared")); pod.back()
        }) else emptyList()
    }

    internal fun trackRows(tracks: List<Track>, artist: Boolean, playlist: String? = null): List<Item> = tracks.mapIndexed { i, t ->
        if (artist) Item(t.title, arrow = false, onLong = { pod.push(songActions(t, playlist)) }, sub = t.artist, cover = t.coverUri, audio = t.uri, trackId = t.id, marks = marks(t)) { play(tracks, i) }
        else Item(t.title, arrow = false, onLong = { pod.push(songActions(t, playlist)) }, trackId = t.id, marks = marks(t)) { play(tracks, i) }
    }

    /** Settings → Downloads: how downloads behave, and everything waiting, downloading or saved. */
    internal fun downloadSettings(): ListScreen = menu(uiText("Downloads")) {
        val wifi = NetworkGate.wifiOnlyDownloads.value
        val songs = Downloads.all().first()
        val waiting = songs.count { it.state == DownloadState.QUEUED || it.state == DownloadState.RUNNING }
        val others = Downloading.all(a)
        listOf(
            Item(uiText("Wi-Fi Only: ") + if (wifi) uiText("On") else uiText("Off"), sub = if (wifi) uiText("Mobile data is never used for downloads") else uiText("Downloads also use mobile data"), arrow = false) {
                NetworkGate.setWifiOnlyDownloads(!wifi)
                // the song queue picks up the new rule at once (episodes and films keep the rule they started with)
                Downloads.kick(replace = true)
                refresh()
            },
            Item(uiText("Video Downloads: ") + uiText(Videos.VIDEO_QUALITIES.first { it.first == Videos.videoMax(a) }.second), sub = uiText("Above 1080p saves as WebM (VP9)"), arrow = false) {
                val q = Videos.VIDEO_QUALITIES; Videos.setVideoMax(a, q[(q.indexOfFirst { it.first == Videos.videoMax(a) } + 1) % q.size].first); refresh()
            },
            Item(uiText("Download Liked Songs: ") + if (autoLiked) uiText("On (Wi-Fi)") else uiText("Off"), arrow = false) {
                autoLiked = !autoLiked
                if (autoLiked) { autoSave(repo.favoriteTracks()); if (NetworkGate.isMetered()) pod.flash(uiText("Starts on Wi-Fi")) }
                refresh()
            },
            Item(uiText("Download Only When Charging: ") + if (Downloads.chargingOnly.value) uiText("On") else uiText("Off"), arrow = false) {
                Downloads.setChargingOnly(!Downloads.chargingOnly.value); refresh()
            },
            Item(uiText("Songs"), sub = if (waiting > 0) "$waiting " + (if (wifiWait()) "waiting for Wi-Fi" else "in progress") else "${songs.count { it.state == DownloadState.DONE }} saved") { pod.push(downloads()) },
            Item(uiText("Episodes & Films"), sub = others.count { it.second != "Saved" }.let { n -> if (n > 0) "$n in progress" else "${others.size} saved" }) {
                pod.push(menu(uiText("Episodes & Films"), uiText("Nothing yet")) {
                    Downloading.all(a).map { (title, state, id) ->
                        Item(title, sub = state, arrow = false, onLong = { Downloading.remove(a, id); refresh(); pod.flash(uiText("Removed")) }) { pod.flash(uiText("Hold select to remove")) }
                    }
                })
            },
        ) + Videos.active.map { (title, state) -> Item(title, sub = uiFormat("Music video: {0}", uiText(state)), arrow = false, enabled = false) {} }
    }

    internal fun downloads(): ListScreen = menu(uiText("Downloads"), uiText("Nothing downloaded yet")) {
        val all = Downloads.all().first()
        val rows = all.map { d ->
            val state = when (d.state) {
                DownloadState.QUEUED -> if (wifiWait()) uiText("waiting for Wi-Fi") else uiText("waiting")
                DownloadState.RUNNING -> if (d.bytesTotal > 0) "${d.bytesDone * 100 / d.bytesTotal}%" else uiText("saving")
                DownloadState.DONE -> null
                DownloadState.FAILED -> uiText("failed")
                DownloadState.SKIPPED -> uiText("skipped")
            }
            Item(d.title + (state?.let { " ($it)" } ?: ""), arrow = false) {
                val t = d.trackId?.let(repo::trackById)
                when {
                    t != null -> play(listOf(t), 0)
                    d.state == DownloadState.FAILED -> { Downloads.retryFailed(); pod.flash(uiText("Retrying")) }
                    else -> pod.flash(uiText("Not saved yet"))
                }
            }
        }
        rows + listOfNotNull(
            if (all.any { it.state == DownloadState.FAILED }) Item(uiText("Retry Failed"), arrow = false) { Downloads.retryFailed(); pod.flash(uiText("Retrying")) } else null,
            if (all.any { it.state == DownloadState.DONE }) Item(uiText("Clear Finished"), arrow = false) { Downloads.clearFinished(); pod.load(pod.top as ListScreen) } else null,
        )
    }

    // ---------- playback ----------

    fun play(tracks: List<Track>, index: Int) {
        if (PlayerHub.remote == null) return pod.flash(uiText("Player is starting\u2026"))
        repo.remember(tracks)
        PlayerHub.playQueue(tracks.map { it.id }, index)
        pod.origin = pod.stack.filter { it !is NowPlaying && it.title != uiText("Options") }
        pod.push(NowPlaying())
    }

    fun nowActions() {
        val t = PlayerHub.playback.value?.track ?: return
        if (PlayerHub.playback.value?.station != null) return
        pod.push(songActions(t))
    }

    // ---------- radio ----------


    /** the last thing you deleted or removed, offered as Undo in Options and Playlists */
    internal var lastUndo: Pair<String, () -> Unit>? = null
    /** Kept for the whole session so a search can be refined step by step. */
    internal var filters = Filters()
    /** Music's More group: open, and since when (rows grow in) */
    internal var musicMore = false
    internal var musicMoreAt = 0L
    /** the Mix row's step while choosing (0 genre, 1 from, 2 to, 3 artist), -1 none */
    internal var mixStep = -1
    /** Radio's Tune row: genre, country (code and name) and the step while choosing */
    internal var tuneGenre: String? = null
    internal var tuneCountry: String? = null
    internal var tuneCountryName: String? = null
    internal var tuneStep = -1
    /** an Order chosen on a genre (mood, decade) page, by tag, for this session */
    internal val pageOrder = HashMap<String, Order>()
    /** Browse Add-ons: the kind shown (All, Streams, Catalogues, Subtitles) */
    internal var addonKind = 0
    internal val videoScope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.IO)
    /** chosen subtitle language for this session ("" = off) */
    internal var subLang: String? = null
    internal val speeds = listOf(1f, 1.25f, 1.5f, 1.75f, 2f, 0.8f)
    var setupDone: Boolean
        get() = prefs.getBoolean("setup_done", false)
        set(v) { prefs.edit().putBoolean("setup_done", v).apply() }
}

/** how long an expanding menu group takes to grow or shrink */
const val GROW_MS = 220L
