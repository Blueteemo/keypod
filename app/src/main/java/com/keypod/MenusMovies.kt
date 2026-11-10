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

// ---------- movies & tv ----------

internal fun Menus.moviesMenu(): ListScreen = menu("Movies & TV") {
    val online = !NetworkGate.offline.value
    val cats = if (online) runCatching { Movies.catalogs() }.getOrDefault(emptyList()) else emptyList()
    // catalogues sorted under Movies and TV (channels count as TV)
    fun group(title: String, icon: String, of: List<Movies.Catalog>) = if (of.isEmpty()) emptyList() else listOf(head(title)) + of.map { c -> Item(c.name, icon = icon) { pod.push(catalogMenu(c)) } }
    listOfNotNull(
        if (online) Item("Search\u2026", icon = "Search", preview = Preview.SEARCH) { pod.push(movieSearch()) } else null,
        if (online) Item("Free Movies & TV", icon = "Ticket", sub = "Public domain films, old TV, cartoons") { pod.push(archiveMenu()) } else null,
        Item("Downloaded", icon = "Downloads") { pod.push(savedVideos()) },
    ) + group("Movies", "Film", cats.filter { it.type == "movie" }) + group("TV", "Tv", cats.filter { it.type != "movie" }) + listOfNotNull(
        if (online) head("More") else null,
        if (online) Item("Add-ons", icon = "Puzzle", value = "${Movies.addons.size} installed") { pod.push(addonsMenu()) } else null,
    )
}

internal fun Menus.movieSearch() = SearchScreen("Search Movies & TV") { q -> movieRows(q) }.also { it.keyboard = a.controls.profile == Profile.KEYPAD }

internal suspend fun Menus.movieRows(q: String): List<Item> =
    coroutineScope {
        val adds = async { runCatching { Movies.searchAddons(q) }.getOrDefault(emptyList()) }
        val free = async { runCatching { Movies.archive(Movies.archiveSearch(q), 40) }.getOrDefault(emptyList()) }
        // until a stream add-on is installed only the free films play, so they come first
        (if (Movies.hasStreams()) titleRows(adds.await()) + titleRows(free.await(), free = true)
        else titleRows(free.await(), free = true) + titleRows(adds.await())) + listOf(
            // wider nets: all video on the Archive (not only the curated films), and full uploads on YouTube
            Item("Everything on the Archive for \u201C$q\u201D") { pod.push(titles("Internet Archive") { Movies.archive("title:(${q.replace(Regex("[():\"]"), " ")}) AND mediatype:movies", 100) }) },
            Item("On YouTube: \u201C$q\u201D") { pod.push(songsFor("On YouTube", "$q full", videos = true)) },
        )
    }

internal fun Menus.archiveMenu(): ListScreen = menu("Free Movies & TV") {
    listOf(Item("Most Watched") { pod.push(titles("Most Watched") { Movies.archive(Movies.CURATED) }) }) +
        Movies.SHELVES.map { (name, q) -> Item(name) { pod.push(titles(name) { Movies.archive(q) }) } } + listOf(
        Item("Genres") { pod.push(menu("Genres") { Movies.GENRES.map { g -> Item(g) { pod.push(titles(g) { Movies.archive(Movies.archiveGenre(g)) }) } } }) },
        Item("Decades") { pod.push(menu("Decades") { Movies.DECADES.reversed().map { d -> Item(d) { pod.push(titles(d) { Movies.archive(Movies.archiveDecade(d)) }) } } }) },
    )
}

internal fun Menus.catalogMenu(c: Movies.Catalog): ListScreen = menu(c.name, "Nothing here") {
    (if (c.genres.isNotEmpty()) listOf(Item("By Genre") {
        pod.push(menu("Genres") { c.genres.map { g -> Item(g) { pod.push(titles(g) { Movies.catalog(c, genre = g) }) } } })
    }) else emptyList()) + titleRows(Movies.catalog(c))
}

internal fun Menus.titles(name: String, load: suspend () -> List<Movies.Title>) = menu(name, "Nothing found") { titleRows(load()) }

internal fun Menus.titleRows(list: List<Movies.Title>, free: Boolean = false) = list.map { t ->
    Item(t.name, sub = (if (free) "Free \u00b7 " else "") + listOf(when (t.type) { "movie" -> "Movie"; "series" -> "Series"; else -> Movies.typeLabel(t.type) }, t.sub).filter { it.isNotBlank() }.joinToString(" \u00b7 "), cover = t.poster, onLong = {
        // films have no songs: their menu is just Play and Download, which pick a stream
        pod.push(menu(t.name) {
            listOf(
                Item("Play") { pod.back(); pod.push(if (t.type == "series") seriesMenu(t) else streamsMenu(t, t.id, t.name)) },
                if (t.type == "series") Item("Download Episodes", sub = "Hold select on an episode") { pod.back(); pod.push(seriesMenu(t)) }
                else Item("Download", arrow = false) { pod.back(); downloadBest(t, t.id, t.name) },
            )
        })
    }) {
        pod.push(if (t.type == "series") seriesMenu(t) else streamsMenu(t, t.id, t.name))
    }
}

internal fun Menus.seriesMenu(t: Movies.Title): ListScreen = menu(t.name, "No episodes") {
    Movies.episodes(t).groupBy { it.season }.map { (season, eps) ->
        Item(if (season == 0) "Specials" else "Season $season", sub = "${eps.size} episodes") {
            pod.push(menu(if (season == 0) "Specials" else "Season $season") {
                eps.map { e ->
                    val name = "${t.name} S${season}E${e.number}"
                    Item("${e.number}. ${e.name}".trim(), onLong = { pod.push(menu(name) { listOf(Item("Download", arrow = false) { pod.back(); downloadBest(t, e.id, name) }) }) }) { pod.push(streamsMenu(t, e.id, name)) }
                }
            })
        }
    }
}


/** Download without choosing: the first web stream (the add-on's or the Archive's best), subtitles in the language last picked. */
internal fun Menus.downloadBest(t: Movies.Title, videoId: String, name: String) {
    pod.flash("Finding a stream\u2026")
    pod.scope.launch {
        val r = runCatching {
            val (streams, torrents) = Movies.streams(t, videoId)
            val s = streams.firstOrNull() ?: error(if (torrents > 0) "Only torrent streams \u2013 KeyPod skips those" else "No stream to download \u2013 add a source in Movies & TV \u2192 Add-ons")
            val subs = Movies.pickSubs(streams.flatMap { it.subtitles }).let { all -> all.filter { it.lang == subLang }.ifEmpty { all.take(1) } }
            Movies.download(name, Movies.Stream(s.label, s.url, subs))
        }
        pod.flash(r.exceptionOrNull()?.message ?: if (wifiWait()) "Waits for Wi-Fi" else "Downloading to Movies/KeyPod")
    }
}

/** The ways to watch a title: select plays, hold select downloads to Movies/KeyPod. */
internal fun Menus.streamsMenu(t: Movies.Title, videoId: String, name: String): ListScreen = menu(name, "No streams") {
    val (streams, torrents) = Movies.streams(t, videoId)
    val subs = Movies.pickSubs(streams.flatMap { it.subtitles })
    val lang = subLang?.takeIf { l -> l.isEmpty() || subs.any { it.lang == l } } ?: subs.firstOrNull()?.lang.orEmpty()
    val chosen = subs.sortedBy { if (it.lang == lang) 0 else 1 }.takeIf { lang.isNotEmpty() }.orEmpty()
    listOfNotNull(
        if (subs.isNotEmpty()) Item("Subtitles: " + Movies.langName(lang), sub = "${subs.size} " + if (subs.size == 1) "language" else "languages", arrow = false) {
            val order = listOf("") + subs.map { it.lang }
            subLang = order[(order.indexOf(lang) + 1) % order.size]; refresh()
        } else null,
        if (streams.isEmpty() && torrents == 0) Item("No streams found", sub = if (t.source == Movies.ADDONS) "Stream add-ons go in Movies & TV \u2192 Add-ons" else null, arrow = false, enabled = false) {} else null,
        if (torrents > 0) Item("$torrents torrent streams skipped", sub = "KeyPod only plays direct web streams", arrow = false, enabled = false) {} else null,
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

internal fun Menus.addonsMenu(): ListScreen = menu("Add-ons") {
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
