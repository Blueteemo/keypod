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

// ---------- podcasts ----------

internal fun Menus.speedLabel(s: Float) = (if (s % 1f == 0f) "${s.toInt()}" else "$s".trimEnd('0')) + "\u00D7"

internal fun Menus.podcastsMenu(): ListScreen = menu("Podcasts") {
    val online = !NetworkGate.offline.value
    val lang = Podcasts.lang
    listOfNotNull(
        if (online) Item("Search\u2026", preview = Preview.SEARCH) { pod.push(podSearch()) } else null,
        if (online && Podcasts.recentSearches().isNotEmpty()) Item("Recent Searches") { pod.push(recentSearches()) } else null,
        if (online) Item("Top Shows", sub = lang.label) { pod.push(topShows()) } else null,
        if (online) Item("YouTube Podcasts", sub = "Shows and video podcasts on YouTube") {
            pod.push(kindSearch("YouTube Podcasts") { q -> com.ctify.player.youtube.YtSearch.podcasts(q).items.map { playlistItem(it) } })
        } else null,
        if (online) Item("Add Show by Address\u2026", sub = "Any podcast feed (RSS), private ones too") {
            pod.push(namePrompt("Feed Address", "https://") { url ->
                pod.scope.launch {
                    runCatching { Podcasts.feed(url.trim()) }
                        .onSuccess { f -> pod.back(); pod.push(showMenu(Podcasts.Show(f.title.ifBlank { url }, f.author.orEmpty(), url.trim(), f.image))) }
                        .onFailure { pod.flash("Not a podcast feed: " + (it.message ?: "no answer")) }
                }
            })
        } else null,
        if (online) Item("New Episodes", sub = "From your subscriptions") {
            pod.push(menu("New Episodes", "Subscribe to shows to see their new episodes here") { episodeRows(Podcasts.newEpisodes()) })
        } else null,
        // offline a show's feed can't be read, so only downloaded episodes are offered
        if (online) Item("Subscriptions") { pod.push(menu("Subscriptions", "No subscriptions \u2013 open a show and select Subscribe") { showRows(Podcasts.subscriptions()) }) } else null,
        Item("Downloaded Episodes") { pod.push(downloadedEpisodes()) },
        if (online) Item("Language: " + lang.label, sub = "For search and Top Shows") {
            pod.push(menu("Language") {
                Podcasts.LANGS.map { l -> Item((if (l == Podcasts.lang) "\u2713 " else "") + l.label, arrow = false) { Podcasts.lang = l; pod.back(); refresh() } }
            })
        } else null,
        Item("Speed: " + speedLabel(Podcasts.speed.value), sub = "Episodes only, the voice keeps its pitch", arrow = false) {
            Podcasts.setSpeed(speeds[(speeds.indexOf(Podcasts.speed.value) + 1) % speeds.size]); refresh()
        },
    )
}

internal fun Menus.podSearch() = SearchScreen("Search Podcasts") { q ->
    // a search counts once you open one of its shows (not every half-typed word)
    showRows(Podcasts.search(q)) { Podcasts.rememberSearch(q) }.ifEmpty { listOf(Item("No shows found", arrow = false, enabled = false) {}) }
}.also { it.keyboard = a.controls.profile == Profile.KEYPAD }

internal fun Menus.recentSearches(): ListScreen = menu("Recent Searches", "No searches yet") {
    Podcasts.recentSearches().map { q -> Item(q) { pod.push(menu(q, "No shows found") { showRows(Podcasts.search(q)) { Podcasts.rememberSearch(q) } }) } } +
        if (Podcasts.recentSearches().isNotEmpty()) listOf(Item("Clear Recent Searches", arrow = false) { Podcasts.clearSearches(); refresh() }) else emptyList()
}

internal fun Menus.topShows(): ListScreen = menu("Top Shows") {
    listOf(Item("All Categories") { pod.push(menu("Top Shows", "No shows") { showRows(Podcasts.top(null)) }) }) +
        Podcasts.GENRES.map { g -> Item(g.first) { pod.push(menu(g.first, "No shows") { showRows(Podcasts.top(g)) }) } }
}

internal fun Menus.showRows(shows: List<Podcasts.Show>, opened: () -> Unit = {}) = shows.map { s ->
    Item(s.title, sub = s.author, cover = s.image, onLong = {
        // a show's Play/Shuffle are its newest 20 episodes
        pod.push(actions(s.title, { Podcasts.feed(s.feedUrl).let { f -> f.episodes.take(20).map { Podcasts.track(it, f.image ?: s.image) } } }, download = null) {
            listOf(Item(if (Podcasts.isSubscribed(s.feedUrl)) "Unsubscribe" else "Subscribe", arrow = false) { done(if (Podcasts.toggleSubscription(s)) "Subscribed" else "Unsubscribed") })
        })
    }) { opened(); pod.push(showMenu(s)) }
}

internal fun Menus.showMenu(s: Podcasts.Show): ListScreen = menu(s.title, "No episodes") {
    val f = Podcasts.feed(s.feedUrl)
    listOf(Item(if (Podcasts.isSubscribed(s.feedUrl)) "\u2713 Subscribed" else "Subscribe", sub = f.language?.let { "Language: $it" }, arrow = false) {
        pod.flash(if (Podcasts.toggleSubscription(s)) "Subscribed" else "Unsubscribed"); refresh()
    }) + episodeRows(f.episodes.map { it to (f.image ?: s.image) })
}

internal fun Menus.minutes(ms: Long) = if (ms <= 0) "" else if (ms >= 3_600_000) "${ms / 3_600_000} h ${ms / 60_000 % 60} min" else "${ms / 60_000} min"

internal fun Menus.episodeRows(eps: List<Pair<Podcasts.Episode, String?>>) = eps.map { (e, cover) ->
    val bits = listOfNotNull(
        Podcasts.dateLabel(e.date).ifEmpty { null }, minutes(e.durationMs).ifEmpty { null },
        Podcasts.played(e.id, e.durationMs)?.let { "${(it * 100).toInt()}% played" },
        if (Podcasts.isDownloaded(e)) "\u2193" else null, if (e.chaptersUrl != null) "Chapters" else null, if (e.transcriptUrl != null) "Transcript" else null,
    )
    Item(e.title, arrow = false, sub = bits.joinToString(" \u00b7 "), cover = e.image ?: cover, trackId = e.id,
        onLong = { pod.push(episodeActions(e, cover)) }) { playEpisode(e, cover) }
}

internal fun Menus.playEpisode(e: Podcasts.Episode, cover: String?) = play(listOf(Podcasts.track(e, cover)), 0)

internal fun Menus.episodeActions(e: Podcasts.Episode, cover: String?): ListScreen =
    actions(e.title, { listOf(Podcasts.track(e, cover)) }, single = true, download = if (Podcasts.isDownloaded(e)) null else ({ downloadEpisode(e) })) {
        listOfNotNull(
            if (Podcasts.resumeAt(e.id) > 0) Item("Mark as Unplayed", arrow = false) { Podcasts.markUnplayed(e.id); done("Starts from the beginning") } else null,
            if (Podcasts.isDownloaded(e)) Item("Delete Download", arrow = false) { Podcasts.delete(e.id); done("Download deleted") } else null,
        )
    }

internal fun Menus.downloadEpisode(e: Podcasts.Episode) {
    val r = runCatching { Podcasts.download(e) }
    pod.flash(r.exceptionOrNull()?.message ?: if (wifiWait()) "Waits for Wi-Fi" else "Downloading episode")
}

/** true when a download asked for now has to wait for Wi-Fi */
internal fun Menus.wifiWait() = NetworkGate.wifiOnlyDownloads.value && NetworkGate.isMetered()

internal fun Menus.downloadedEpisodes(): ListScreen = menu("Downloaded Episodes", "No downloads \u2013 hold select on an episode to download it") {
    val all = Podcasts.downloaded()
    all.mapIndexed { i, t ->
        Item(t.title, arrow = false, sub = listOf(t.artist, t.album).filter { it.isNotBlank() }.joinToString(" \u00b7 "), cover = t.coverUri, trackId = t.id,
            onLong = { pod.push(actions(t.title, { listOf(t) }, single = true, download = null) { listOf(Item("Delete Download", arrow = false) { Podcasts.delete(t.id); pod.back(); refresh() }) }) }) { play(all, i) }
    }
}

/** Chapters of what's playing (podcast or YouTube); select one to jump there. */
internal fun Menus.chaptersMenu(): ListScreen = menu("Chapters", "No chapters") {
    val list = com.ctify.player.youtube.Chapters.current.value
    val now = com.ctify.player.youtube.Chapters.indexAt(list, PlayerHub.ui.value.positionMs)
    list.mapIndexed { i, ch ->
        val at = ch.startMs / 1000
        Item((if (i == now) "\u25B6 " else "") + ch.title, sub = if (at >= 3600) "%d:%02d:%02d".format(at / 3600, at / 60 % 60, at % 60) else "%d:%02d".format(at / 60, at % 60), arrow = false) {
            PlayerHub.seek(ch.startMs.toInt()); pod.back(); pod.back()
        }
    }
}

internal fun Menus.radioMenu(): ListScreen = menu("Radio") {
    listOf(
        Item("Random Station", arrow = false) { randomStation() },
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

internal fun Menus.stations(title: String, get: suspend () -> List<Station>) = menu(title, "No stations") { stationRows(get()) }

/** Stations as rows: select plays (the rest of the list follows), hold to like. */
internal suspend fun Menus.stationRows(list: List<Station>): List<Item> {
    val favs = radio.favoriteIds.first()
    return list.mapIndexed { i, st ->
        Item(st.name, arrow = false, sub = st.tagList.take(3).joinToString(", ").ifBlank { null }, cover = st.favicon, onLong = {
            val fav = st.uuid in favs
            pod.push(menu(st.name) {
                listOf(
                    Item("Play", arrow = false) { pod.back(); PlayerHub.playStations(list, i); pod.push(NowPlaying()) },
                    Item(if (fav) "Unlike" else "Like", sub = "Radio \u2192 Favorites", arrow = false) { radio.toggleFavorite(st, !fav); pod.back(); pod.heart(!fav) },
                )
            })
        }) {
            if (PlayerHub.remote == null) pod.flash("Player is starting\u2026")
            else { PlayerHub.playStations(list, i); pod.push(NowPlaying()) }
        }
    }
}

internal fun Menus.heard(): ListScreen = menu("Heard on Radio", "No songs heard yet") {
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
