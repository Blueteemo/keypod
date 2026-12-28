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

// ---------- one menu for everything (hold select) ----------

/**
 * Whatever a row is (song, album, artist, playlist, episode, show), its hold-select menu has the
 * same rows in the same order: Play, Shuffle, Play Next, Add to Queue, Add to Playlist, Download,
 * Like, Go to Artist/Album, then its own extras (rename, delete, remove...). Rows that don't apply are left out.
 */
internal fun Menus.actions(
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
        if (list.isEmpty()) pod.flash(uiText("Nothing to play")) else go(list)
    }
    listOfNotNull(
        Item(uiText("Play"), arrow = false) { withTracks { pod.back(); play(it, 0) } },
        if (!single) Item(uiText("Shuffle"), arrow = false) { withTracks { pod.back(); play(it.shuffled(), 0) } } else null,
        if (queue) Item(uiText("Play Next"), arrow = false) { withTracks { l -> repo.remember(l); l.asReversed().forEach { PlayerHub.playNext(it.id) }; done(uiText("Plays next")) } } else null,
        if (queue) Item(uiText("Add to Queue"), arrow = false) { withTracks { l -> repo.remember(l); l.forEach { PlayerHub.addToQueue(it.id) }; done(uiText("Added to queue")) } } else null,
        Item(uiText("Add to Playlist")) { pod.push(pickPlaylist(title, tracks)) },
        download?.let { d ->
            Item(uiText("Download"), arrow = false) {
                pod.scope.launch {
                    if (d === DEFAULT_DOWNLOAD) {
                        val all = tracks()
                        // Audius and Archive songs are plain files: saved by Android's download manager
                        val direct = all.filter(Direct::isDirect)
                        val songs = all.filter { it.isStreamed() && it.ytVideoId() != null && !isSaved(it) }.map { it.toYtSong() }
                        if (songs.isEmpty() && direct.isEmpty()) return@launch done(uiText("Already on your phone"))
                        val n = runCatching { Direct.download(direct) }.getOrElse { return@launch done(it.message ?: uiText("Can't download")) }
                        done(queued(Downloads.enqueue(songs) + n))
                    } else { pod.back(); d() }
                }
            }
        },
        like?.let { t -> Item(if (repo.isFavorite(t.id)) uiText("Unlike") else uiText("Like"), arrow = false) { pod.back(); pod.heart(toggleLike(t)) } },
        artist?.let { n -> Item(uiText("Go to Artist")) { pod.push(artistOnline(n)) } },
        album?.let { (n, l) -> Item(uiText("Go to Album")) { pod.push(songs(n, l)) } },
    ) + extra()
}

/** "Downloading 12 songs", or that they wait for Wi-Fi. */
internal fun Menus.queued(n: Int) = when {
    n == 0 -> "Already downloading"
    NetworkGate.wifiOnlyDownloads.value && NetworkGate.isMetered() -> "$n " + (if (n == 1) "song waits" else "songs wait") + " for Wi-Fi"
    else -> "Downloading $n " + if (n == 1) "song" else "songs"
}

/** Play, Shuffle and Download at the top of every song list. */
internal fun Menus.listHead(tracks: List<Track>, download: (suspend () -> Unit)? = DEFAULT_DOWNLOAD): List<Item> {
    if (tracks.isEmpty()) return emptyList()
    val direct = tracks.filter(Direct::isDirect)
    val missing = tracks.filter { it.isStreamed() && it.ytVideoId() != null && !isSaved(it) } + direct
    return listOfNotNull(
        Item(uiText("Play"), arrow = false) { play(tracks, 0) },
        Item(uiText("Shuffle"), arrow = false) { play(tracks.shuffled(), 0) },
        if (download != null && (download !== DEFAULT_DOWNLOAD || missing.isNotEmpty())) Item(uiText("Download"), sub = if (download === DEFAULT_DOWNLOAD) "${missing.size} songs not on your phone" else null, arrow = false) {
            pod.scope.launch {
                if (download !== DEFAULT_DOWNLOAD) return@launch download()
                val n = runCatching { Direct.download(direct) }.getOrElse { return@launch pod.flash(it.message ?: uiText("Can't download")) }
                pod.flash(queued(Downloads.enqueue((missing - direct.toSet()).map { it.toYtSong() }) + n))
            }
        } else null,
    )
}

internal fun Menus.songActions(t: Track, playlist: String? = null): ListScreen = if (Podcasts.isEpisode(t.id)) episodeNowActions(t) else {
    val yt = t.ytVideoId()
    val local = lib().filter { it.album == t.album && it.artist == t.artist && t.album.isNotBlank() }
    actions(t.title, { listOf(t) }, single = true, download = if (t.isStreamed() && yt != null && !isSaved(t)) DEFAULT_DOWNLOAD else null, like = t, artist = t.artist, album = if (local.size > 1) t.album to local else null) {
        listOfNotNull(
            if (PlayerHub.playback.value?.track?.id == t.id) Item(uiText("Up Next"), sub = uiFormat("{0} songs after this", (PlayerHub.ui.value.queueIds.size - PlayerHub.ui.value.currentIndex - 1).coerceAtLeast(0))) { pod.push(upNext()) } else null,
            Item(uiFormat("Add to {0}", uiText(OTG)), arrow = false) { addAll(OTG, listOf(t)); done(uiFormat("Added to {0}", uiText(OTG))) },
            Item(uiText("Start Radio"), arrow = false) { startRadio(t) },
            if (yt != null) Item(uiText("Watch Music Video"), arrow = false) { pod.back(); playVideo(t.toYtSong()) } else null,
            if (yt != null) Item(uiText("Download Music Video"), arrow = false) { pod.back(); downloadVideo(t.toYtSong()) } else null,
            if (com.ctify.player.youtube.Chapters.current.value.isNotEmpty() && PlayerHub.playback.value?.track?.id == t.id) Item(uiText("Chapters")) { pod.push(chaptersMenu()) } else null,
        ) + (playlist?.let { name ->
            val ids = repo.playlists.value.firstOrNull { it.name == name }?.trackIds.orEmpty()
            val at = ids.indexOf(t.id)
            listOfNotNull(
                Item(uiText("Remove from Playlist"), arrow = false) {
                    val undo = repo.removeFromPlaylist(name, t.id); lastUndo = "Undo Remove \u201C${t.title}\u201D" to undo
                    pod.back(); refresh(); pod.flash(uiText("Removed \u2013 Undo is in Options"))
                },
                if (at > 0) Item(uiText("Move Up"), arrow = false) { repo.moveInPlaylist(name, at, at - 1); pod.back(); (pod.top as? ListScreen)?.let { it.sel = (it.sel - 1).coerceAtLeast(0) }; refresh() } else null,
                if (at in 0 until ids.size - 1) Item(uiText("Move Down"), arrow = false) { repo.moveInPlaylist(name, at, at + 1); pod.back(); (pod.top as? ListScreen)?.let { it.sel++ }; refresh() } else null,
            )
        } ?: emptyList())
    }
}

/** Hold select on Now Playing during an episode. */
internal fun Menus.episodeNowActions(t: Track): ListScreen = menu(t.title) {
    val pos = PlayerHub.ui.value.positionMs
    listOfNotNull(
        if (com.ctify.player.youtube.Chapters.current.value.isNotEmpty()) Item(uiText("Chapters")) { pod.push(chaptersMenu()) } else null,
        Item(uiText("Back 15 Seconds"), arrow = false) { PlayerHub.seek((pos - 15_000).coerceAtLeast(0).toInt()); done("\u2212 15 s") },
        Item(uiText("Ahead 30 Seconds"), arrow = false) { PlayerHub.seek((pos + 30_000).toInt()); done("+ 30 s") },
        Item(uiText("Speed: ") + speedLabel(Podcasts.speed.value), arrow = false) {
            Podcasts.setSpeed(speeds[(speeds.indexOf(Podcasts.speed.value) + 1) % speeds.size]); refresh()
        },
        Podcasts.episodeOf(t.id)?.let { e ->
            if (Podcasts.isDownloaded(e)) null else Item(uiText("Download"), arrow = false) { pod.back(); downloadEpisode(e) }
        },
        Item(uiText("Transcript"), sub = uiText("Also: select twice on Now Playing"), arrow = false) { pod.back(); (pod.top as? NowPlaying)?.let { it.mode = NowMode.LYRICS; pod.invalidate() } },
    )
}

internal fun Menus.done(msg: String) { pod.back(); pod.flash(msg) }


internal fun Menus.addAll(name: String, tracks: List<Track>) {
    repo.remember(tracks)
    if (repo.playlists.value.none { it.name == name }) repo.createPlaylistWithTracks(name, tracks.map { it.id })
    else { val have = repo.playlists.value.first { it.name == name }.trackIds.toSet(); tracks.filter { it.id !in have }.forEach { repo.addToPlaylist(name, it.id) } }
    com.ctify.player.data.PlaylistRecency.touch(name)
}

/** New Playlist… first, then your playlists, the ones you used last first. */
internal fun Menus.pickPlaylist(title: String, tracks: suspend () -> List<Track>): ListScreen = menu(uiText("Add to Playlist")) {
    fun add(name: String) = pod.scope.launch {
        val l = runCatching { tracks() }.getOrDefault(emptyList())
        if (l.isEmpty()) return@launch pod.flash(uiText("Nothing to add"))
        addAll(name, l)
        while (pod.top.title == uiText("Add to Playlist") || pod.top.title == uiText("New Playlist") || pod.top.title == title) pod.back()
        pod.flash(uiFormat("Added to {0}", name))
    }
    listOf(Item(uiText("New Playlist\u2026")) { pod.push(namePrompt(uiText("New Playlist"), "") { add(it) }) }) +
        com.ctify.player.data.PlaylistRecency.order(repo.playlists.value).filter { it.name != OTG }.map { p -> Item(p.name, sub = uiFormat("{0} songs", p.trackIds.size), arrow = false) { add(p.name) } } +
        Item(OTG, arrow = false) { add(OTG) }
}

/** Type a name; [ok] gets it. Starts with [start] typed in. */
internal fun Menus.namePrompt(title: String, start: String, ok: (String) -> Unit) = SearchScreen(title) { q ->
    val n = q.trim()
    if (n.isEmpty()) emptyList()
    else if (repo.playlists.value.any { it.name.equals(n, true) } && !n.equals(start, true)) listOf(Item(uiFormat("“{0}” already exists", n), arrow = false, enabled = false) {})
    else listOf(Item(uiFormat("Use “{0}”", n), arrow = false) { ok(n) })
}.also { s -> s.query.append(start); s.keyboard = a.controls.profile == Profile.KEYPAD }

internal fun Menus.startRadio(t: Track) {
    pod.flash(uiText("Starting radio\u2026"))
    pod.scope.launch {
        val song = t.ytVideoId()?.let { t.toYtSong() } ?: SongRadio.find(t.artist, t.title, t.durationMs)
        if (song == null) return@launch pod.flash(uiText("Not found online"))
        SongRadio.play(repo, song)
        if (pod.top.title == t.title) pod.back()
        pod.push(NowPlaying())
    }
}

/** The queue: what played, what plays now (▶) and what comes next; hold select to move or remove a song. */
internal fun Menus.upNext(): ListScreen = menu(uiText("Up Next"), uiText("Nothing in the queue")) {
    val ui = PlayerHub.ui.value
    val rows = ui.queueIds.mapIndexedNotNull { i, id -> repo.trackById(id)?.let { i to it } }
    val later = ui.queueIds.size - ui.currentIndex - 1
    // the menu's own rows come first; the cursor starts on the playing song
    (pod.top as? ListScreen)?.takeIf { it.title == uiText("Up Next") && it.items.isEmpty() }?.sel = ui.currentIndex.coerceAtLeast(0) + if (later > 0) 1 else 0
    fun again() = pod.postDelayed({ (pod.top as? ListScreen)?.let { if (it.title == uiText("Up Next")) pod.load(it) } }, 250)
    listOfNotNull(
        if (later > 0) Item(uiText("Clear Up Next"), sub = uiFormat(if (later == 1) "{0} song after this" else "{0} songs after this", later), arrow = false) {
            for (i in ui.queueIds.size - 1 downTo ui.currentIndex + 1) PlayerHub.removeFromQueue(i)
            pod.flash(uiText("Cleared")); again()
        } else null,
    ) + rows.map { (i, t) ->
        val playingNow = i == ui.currentIndex
        Item((if (playingNow) "\u25B6 " else "") + t.title, sub = t.artist, cover = t.coverUri, audio = t.uri, arrow = false, trackId = t.id, onLong = {
            pod.push(menu(t.title) {
                listOfNotNull(
                    if (!playingNow) Item(uiText("Play Now"), arrow = false) { PlayerHub.playQueueIndex(i); pod.back(); again() } else null,
                    if (i > 0) Item(uiText("Move Up"), arrow = false) { PlayerHub.moveInQueue(i, i - 1); pod.back(); (pod.top as? ListScreen)?.let { it.sel-- }; again() } else null,
                    if (i < ui.queueIds.size - 1) Item(uiText("Move Down"), arrow = false) { PlayerHub.moveInQueue(i, i + 1); pod.back(); (pod.top as? ListScreen)?.let { it.sel++ }; again() } else null,
                    if (!playingNow) Item(uiText("Remove from Up Next"), arrow = false) { PlayerHub.removeFromQueue(i); pod.back(); again() } else null,
                )
            })
        }) { if (!playingNow) { PlayerHub.playQueueIndex(i); again() } }
    }
}
