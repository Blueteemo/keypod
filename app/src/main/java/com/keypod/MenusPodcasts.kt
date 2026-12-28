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

/** Podcasts: your shows first (New Episodes with a count), then ways to find more, then Language and Speed rolled in place. */
internal fun Menus.podcastsMenu(): ListScreen = menu(uiText("Podcasts")) {
    val online = !NetworkGate.offline.value
    val lang = Podcasts.lang
    val subs = Podcasts.subscriptions()
    // the count is worth a short wait, not a slow feed
    val fresh = if (online && subs.isNotEmpty()) kotlinx.coroutines.withTimeoutOrNull(3000) { runCatching { Podcasts.newEpisodes() }.getOrNull() }?.count { !Podcasts.heard(it.first.id) } ?: 0 else 0
    val off = "Offline Mode is on (Settings)"
    listOfNotNull(
        Item(uiText("Search\u2026"), icon = "Search", preview = Preview.SEARCH, enabled = online, why = off) { pod.push(podSearch()) },
        Item(uiText("New Episodes"), icon = "Bell", badge = fresh, enabled = online, why = off) {
            pod.push(menu(uiText("New Episodes"), uiText("Subscribe to shows to see their new episodes here")) { episodeRows(Podcasts.newEpisodes()) })
        },
        Item(uiText("Subscriptions"), icon = "Stack", value = subs.size.toString(), enabled = online, why = off) {
            pod.push(menu(uiText("Subscriptions"), uiText("No subscriptions \u2013 open a show and select Subscribe")) { showRows(Podcasts.subscriptions()) })
        },
        Item(uiText("Downloaded"), icon = "Downloads") { pod.push(downloadedEpisodes()) },
        head(uiText("Find")),
        Item(uiText("Top Shows"), icon = "Star", value = lang.label, enabled = online, why = off) { pod.push(topShows()) },
        Item(uiText("YouTube Podcasts"), icon = "Music Videos", enabled = online, why = off) {
            pod.push(kindSearch(uiText("YouTube Podcasts")) { q -> com.ctify.player.youtube.YtSearch.podcasts(q).items.map { playlistItem(it) } })
        },
        Item(uiText("Add Show by Address\u2026"), icon = "Link", sub = uiText("Any podcast feed (RSS), private ones too"), enabled = online, why = off) {
            pod.push(namePrompt(uiText("Feed Address"), "https://") { url ->
                pod.scope.launch {
                    runCatching { Podcasts.feed(url.trim()) }
                        .onSuccess { f -> pod.back(); pod.push(showMenu(Podcasts.Show(f.title.ifBlank { url }, f.author.orEmpty(), url.trim(), f.image))) }
                        .onFailure { pod.flash(uiText("Not a podcast feed: ") + (it.message ?: "no answer")) }
                }
            })
        },
        if (online && Podcasts.recentSearches().isNotEmpty()) Item(uiText("Recent Searches"), icon = "Recent") { pod.push(recentSearches()) } else null,
        head(uiText("Options")),
        Item(uiText("Language"), icon = "Globe", value = lang.label, arrow = false, choices = Podcasts.LANGS.map { it.label },
            choice = Podcasts.LANGS.indexOf(lang).coerceAtLeast(0), onChoose = { i -> Podcasts.lang = Podcasts.LANGS[i]; refresh() }) {},
        Item(uiText("Speed"), icon = "Gauge", value = speedLabel(Podcasts.speed.value), sub = uiText("Episodes only, the voice keeps its pitch"), arrow = false,
            choices = speeds.map(::speedLabel), choice = speeds.indexOf(Podcasts.speed.value).coerceAtLeast(0), onChoose = { i -> Podcasts.setSpeed(speeds[i]); refresh() }) {},
    )
}

internal fun Menus.podSearch() = SearchScreen(uiText("Search Podcasts")) { q ->
    // a search counts once you open one of its shows (not every half-typed word)
    showRows(Podcasts.search(q)) { Podcasts.rememberSearch(q) }.ifEmpty { listOf(Item(uiText("No shows found"), arrow = false, enabled = false) {}) }
}.also { it.keyboard = a.controls.profile == Profile.KEYPAD }

internal fun Menus.recentSearches(): ListScreen = menu(uiText("Recent Searches"), uiText("No searches yet")) {
    Podcasts.recentSearches().map { q -> Item(q) { pod.push(menu(q, uiText("No shows found")) { showRows(Podcasts.search(q)) { Podcasts.rememberSearch(q) } }) } } +
        if (Podcasts.recentSearches().isNotEmpty()) listOf(Item(uiText("Clear Recent Searches"), arrow = false) { Podcasts.clearSearches(); refresh() }) else emptyList()
}

internal fun Menus.topShows(): ListScreen = menu(uiText("Top Shows")) {
    listOf(Item(uiText("All Categories")) { pod.push(menu(uiText("Top Shows"), uiText("No shows")) { showRows(Podcasts.top(null)) }) }) +
        Podcasts.GENRES.map { g -> Item(g.first) { pod.push(menu(g.first, uiText("No shows")) { showRows(Podcasts.top(g)) }) } }
}

internal fun Menus.showRows(shows: List<Podcasts.Show>, opened: () -> Unit = {}) = shows.map { s ->
    Item(s.title, sub = s.author, cover = s.image, onLong = {
        // a show's Play/Shuffle are its newest 20 episodes
        pod.push(actions(s.title, { Podcasts.feed(s.feedUrl).let { f -> f.episodes.take(20).map { Podcasts.track(it, f.image ?: s.image) } } }, download = null) {
            listOf(Item(if (Podcasts.isSubscribed(s.feedUrl)) uiText("Unsubscribe") else uiText("Subscribe"), arrow = false) { done(if (Podcasts.toggleSubscription(s)) uiText("Subscribed") else uiText("Unsubscribed")) })
        })
    }) { opened(); pod.push(showMenu(s)) }
}

internal fun Menus.showMenu(s: Podcasts.Show): ListScreen = menu(s.title, uiText("No episodes")) {
    val f = Podcasts.feed(s.feedUrl)
    listOf(Item(if (Podcasts.isSubscribed(s.feedUrl)) "\u2713 Subscribed" else uiText("Subscribe"), sub = f.language?.let { uiFormat("Language: {0}", it) }, arrow = false) {
        pod.flash(if (Podcasts.toggleSubscription(s)) uiText("Subscribed") else uiText("Unsubscribed")); refresh()
    }) + episodeRows(f.episodes.map { it to (f.image ?: s.image) })
}

internal fun Menus.minutes(ms: Long) = if (ms <= 0) "" else if (ms >= 3_600_000) "${ms / 3_600_000} h ${ms / 60_000 % 60} min" else "${ms / 60_000} min"

internal fun Menus.episodeRows(eps: List<Pair<Podcasts.Episode, String?>>) = eps.map { (e, cover) ->
    val bits = listOfNotNull(
        Podcasts.dateLabel(e.date).ifEmpty { null }, minutes(e.durationMs).ifEmpty { null },
        if (Podcasts.isDownloaded(e)) "\u2193" else null, if (e.chaptersUrl != null) "Chapters" else null, if (e.transcriptUrl != null) "Transcript" else null,
    )
    Item(e.title, arrow = false, sub = bits.joinToString(" \u00b7 "), cover = e.image ?: cover, trackId = e.id,
        unplayed = !Podcasts.heard(e.id), progress = Podcasts.played(e.id, e.durationMs) ?: -1f,
        onLong = { pod.push(episodeActions(e, cover)) }) { playEpisode(e, cover) }
}

internal fun Menus.playEpisode(e: Podcasts.Episode, cover: String?) = play(listOf(Podcasts.track(e, cover)), 0)

internal fun Menus.episodeActions(e: Podcasts.Episode, cover: String?): ListScreen =
    actions(e.title, { listOf(Podcasts.track(e, cover)) }, single = true, download = if (Podcasts.isDownloaded(e)) null else ({ downloadEpisode(e) })) {
        listOfNotNull(
            if (Podcasts.resumeAt(e.id) > 0) Item(uiText("Mark as Unplayed"), arrow = false) { Podcasts.markUnplayed(e.id); done(uiText("Starts from the beginning")) } else null,
            if (Podcasts.isDownloaded(e)) Item(uiText("Delete Download"), arrow = false) { Podcasts.delete(e.id); done(uiText("Download deleted")) } else null,
        )
    }

internal fun Menus.downloadEpisode(e: Podcasts.Episode) {
    val r = runCatching { Podcasts.download(e) }
    pod.flash(r.exceptionOrNull()?.message ?: if (wifiWait()) uiText("Waits for Wi-Fi") else uiText("Downloading episode"))
}

/** true when a download asked for now has to wait for Wi-Fi */
internal fun Menus.wifiWait() = NetworkGate.wifiOnlyDownloads.value && NetworkGate.isMetered()

internal fun Menus.downloadedEpisodes(): ListScreen = menu(uiText("Downloaded Episodes"), uiText("No downloads \u2013 hold select on an episode to download it")) {
    val all = Podcasts.downloaded()
    all.mapIndexed { i, t ->
        Item(t.title, arrow = false, sub = listOf(t.artist, t.album).filter { it.isNotBlank() }.joinToString(" \u00b7 "), cover = t.coverUri, trackId = t.id,
            onLong = { pod.push(actions(t.title, { listOf(t) }, single = true, download = null) { listOf(Item(uiText("Delete Download"), arrow = false) { Podcasts.delete(t.id); pod.back(); refresh() }) }) }) { play(all, i) }
    }
}

/** Chapters of what's playing (podcast or YouTube); select one to jump there. */
internal fun Menus.chaptersMenu(): ListScreen = menu(uiText("Chapters"), uiText("No chapters")) {
    val list = com.ctify.player.youtube.Chapters.current.value
    val now = com.ctify.player.youtube.Chapters.indexAt(list, PlayerHub.ui.value.positionMs)
    list.mapIndexed { i, ch ->
        val at = ch.startMs / 1000
        Item((if (i == now) "\u25B6 " else "") + ch.title, sub = if (at >= 3600) "%d:%02d:%02d".format(at / 3600, at / 60 % 60, at % 60) else "%d:%02d".format(at / 60, at % 60), arrow = false) {
            PlayerHub.seek(ch.startMs.toInt()); pod.back(); pod.back()
        }
    }
}

/** Radio: Random Station, the Tune row (genre · country in place), Popular, then your favorites as a list. */
internal fun Menus.radioMenu(): ListScreen = menu(uiText("Radio")) {
    val favs = radio.favorites.first()
    listOf(
        head(uiText("Listen")),
        Item(uiText("Random Station"), arrow = false, icon = "Dice") { randomStation() },
        Item(uiText("Recently Played"), icon = "Recent") { pod.push(stations(uiText("Recently Played")) { radio.recents.first() }) },
        head(uiText("Find")),
        tuneRow(),
        Item(uiText("Popular"), icon = "Flame") { pod.push(stations(uiText("Popular")) { radio.search(StationQuery(sort = StationSort.VOTES, limit = 80)).getOrThrow() }) },
        Item(uiText("Heard on Radio"), sub = uiText("Songs you caught on air"), icon = "Heard") { pod.push(heard()) },
        Item(uiText("More"), sub = uiText("All genres, all countries, station tags"), icon = "More") { pod.push(radioMore()) },
    ) + if (favs.isEmpty()) emptyList() else listOf(head(uiText("Favorites"))) + stationRows(favs)
}

private fun Menus.radioMore(): ListScreen = menu(uiText("More")) {
    listOf(
        Item(uiText("Genres")) {
            pod.push(menu(uiText("Genres")) {
                GENRES.map { g -> Item(g, dot = Tints.genre(g)) { pod.push(stations(g) { radio.search(StationQuery(tags = listOf(g.lowercase()), limit = 100)).getOrThrow() }) } } +
                    Item(uiText("All Station Tags")) {
                        pod.push(menu(uiText("All Station Tags")) {
                            radio.tagIndex().getOrThrow().filter { it.count >= 10 }.sortedBy { it.name.lowercase() }.map { t ->
                                Item(t.name.replaceFirstChar { it.uppercase() }, sub = uiFormat("{0} stations", t.count)) {
                                    pod.push(stations(t.name) { radio.search(StationQuery(tags = listOf(t.name), limit = 100)).getOrThrow() })
                                }
                            }
                        })
                    }
            })
        },
        Item(uiText("Countries")) {
            pod.push(menu(uiText("Countries")) {
                radio.countries().getOrThrow().map { c ->
                    Item(c.name) { pod.push(stations(c.name) { radio.search(StationQuery(countryCode = c.code, limit = 100)).getOrThrow() }) }
                }
            })
        },
    )
}

private val TUNE_GENRES = listOf("Any genre", "Jazz", "Rock", "Pop", "Classical", "Electronic", "Chill", "Ambient", "Dance", "Hip-Hop", "Soul", "Blues", "Country", "Reggae", "Latin", "Metal", "Folk", "News", "Talk", "80s", "90s")

/** countries for Tune: the phone's own first, then by number of stations */
private suspend fun Menus.tuneCountries(): List<Pair<String, String>> {
    val own = java.util.Locale.getDefault().country
    val all = radio.countries().getOrNull().orEmpty().filter { it.code.isNotBlank() }.map { it.code.uppercase() to it.name }
    return all.sortedBy { if (it.first == own) 0 else 1 }
}

private fun Menus.tuneQuery() = StationQuery(tags = tuneGenre?.let { listOf(it.lowercase()) }.orEmpty(), countryCode = tuneCountry, limit = 100)

/** "Tune: Jazz · Romania": select rolls the genre, then the country, then plays a random match; hold lists every match */
private suspend fun Menus.tuneRow(): Item {
    val countries = if (tuneStep == 1) tuneCountries() else emptyList()
    val countryName = tuneCountryName ?: uiText("Any country")
    fun step(n: Int) { tuneStep = n; (pod.top as? ListScreen)?.let { it.autoCycle = it.sel }; refresh() }
    val cancel = { tuneStep = -1; refresh() }
    return when (tuneStep) {
        0 -> Item(uiText("Tune \u00b7 Genre: ") + uiText(tuneGenre ?: "Any"), arrow = false, icon = "Tower", choices = TUNE_GENRES.map(::uiText),
            choice = tuneGenre?.let { TUNE_GENRES.indexOf(it) }?.coerceAtLeast(0) ?: 0, onCancel = cancel,
            onChoose = { i -> tuneGenre = TUNE_GENRES[i].takeIf { i > 0 }; step(1) }) {}
        1 -> {
            val names = listOf("Any country") + countries.map { it.second }
            Item(uiFormat("Tune · Country: {0}", countryName), arrow = false, icon = "Tower", choices = names.mapIndexed { i, name -> if (i == 0) uiText(name) else name },
                choice = tuneCountry?.let { c -> countries.indexOfFirst { it.first == c } + 1 }?.coerceAtLeast(0) ?: 0, onCancel = cancel,
                onChoose = { i ->
                    tuneCountry = if (i == 0) null else countries[i - 1].first
                    tuneCountryName = if (i == 0) null else countries[i - 1].second
                    tuneStep = -1; refresh(); tuneIn()
                }) {}
        }
        else -> Item(uiText("Tune"), sub = uiText(tuneGenre ?: "Any genre") + " \u00b7 " + countryName, icon = "Tower", arrow = false,
            onLong = { pod.push(stations(listOfNotNull(tuneGenre, tuneCountryName).joinToString(" \u00b7 ").ifBlank { "All Stations" }) { radio.search(tuneQuery()).getOrThrow() }) }) { step(0) }
    }
}

/** plays a random station matching the Tune row */
private fun Menus.tuneIn() {
    pod.toast(uiText("Tuning in\u2026"))
    pod.scope.launch {
        val list = radio.search(tuneQuery()).getOrNull().orEmpty().filter { it.streamUrl.isNotBlank() }.shuffled()
        if (list.isEmpty()) return@launch pod.toast(uiText("No station matches \u2013 try another country"))
        if (PlayerHub.remote == null) return@launch pod.flash(uiText("Player is starting\u2026"))
        PlayerHub.playStations(list, 0)
        pod.push(NowPlaying())
    }
}

internal fun Menus.stations(title: String, get: suspend () -> List<Station>) = menu(title, uiText("No stations")) { stationRows(get()) }

/** Stations as rows: select plays (the rest of the list follows), hold to like. */
internal suspend fun Menus.stationRows(list: List<Station>): List<Item> {
    val favs = radio.favoriteIds.first()
    val playing = PlayerHub.playback.value?.station?.uuid
    return list.mapIndexed { i, st ->
        Item(st.name, arrow = false, sub = st.tagList.take(3).joinToString(", ").ifBlank { null }, cover = st.favicon,
            marks = if (st.uuid in favs) "\u2665" else null, value = if (st.uuid == playing) "LIVE" else null, onLong = {
            val fav = st.uuid in favs
            pod.push(menu(st.name) {
                listOf(
                    Item(uiText("Play"), arrow = false) { pod.back(); PlayerHub.playStations(list, i); pod.push(NowPlaying()) },
                    Item(if (fav) uiText("Unlike") else uiText("Like"), sub = uiText("Favorites are listed under Radio"), arrow = false) { radio.toggleFavorite(st, !fav); pod.back(); pod.heart(!fav) },
                )
            })
        }) {
            if (PlayerHub.remote == null) pod.flash(uiText("Player is starting\u2026"))
            else { PlayerHub.playStations(list, i); pod.push(NowPlaying()) }
        }
    }
}

internal fun Menus.heard(): ListScreen = menu(uiText("Heard on Radio"), uiText("No songs heard yet")) {
    radio.heard.first().map { h ->
        Item(listOfNotNull(h.title, h.artist).joinToString(" \u2013 "), arrow = false) {
            pod.flash(uiText("Finding song\u2026"))
            pod.scope.launch {
                val song = SongRadio.find(h.artist, h.title) ?: return@launch pod.flash(uiText("Not found online"))
                play(listOf(song.toTrack()), 0)
            }
        }
    }
}
