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

internal fun Menus.moviesMenu(): ListScreen = menu(uiText("Movies & TV")) {
    val online = !NetworkGate.offline.value
    val cats = if (online) runCatching { Movies.catalogs() }.getOrDefault(emptyList()) else emptyList()
    // catalogues sorted under Movies and TV (channels count as TV)
    fun group(title: String, icon: String, of: List<Movies.Catalog>) = if (of.isEmpty()) emptyList() else listOf(head(title)) + of.map { c -> Item(c.name, icon = icon) { pod.push(catalogMenu(c)) } }
    listOfNotNull(
        if (online) Item(uiText("Search\u2026"), icon = "Search", preview = Preview.SEARCH) { pod.push(movieSearch()) } else null,
        if (online) Item(uiText("Free Movies & TV"), icon = "Ticket", sub = uiText("Public domain films, old TV, cartoons")) { pod.push(archiveMenu()) } else null,
        Item(uiText("Downloaded"), icon = "Downloads") { pod.push(savedVideos()) },
    ) + group("Movies", "Film", cats.filter { it.type == "movie" }) + group("TV", "Tv", cats.filter { it.type != "movie" }) + listOfNotNull(
        if (online) head(uiText("More")) else null,
        if (online) Item(uiText("Add-ons"), icon = "Puzzle", value = "${Movies.addons.size} installed") { pod.push(addonsMenu()) } else null,
    )
}

internal fun Menus.movieSearch() = SearchScreen(uiText("Search Movies & TV")) { q -> movieRows(q) }.also { it.keyboard = a.controls.profile == Profile.KEYPAD }

internal suspend fun Menus.movieRows(q: String): List<Item> =
    coroutineScope {
        val adds = async { runCatching { Movies.searchAddons(q) }.getOrDefault(emptyList()) }
        val free = async { runCatching { Movies.archive(Movies.archiveSearch(q), 40) }.getOrDefault(emptyList()) }
        // until a stream add-on is installed only the free films play, so they come first
        (if (Movies.hasStreams()) titleRows(adds.await()) + titleRows(free.await(), free = true)
        else titleRows(free.await(), free = true) + titleRows(adds.await())) + listOf(
            // wider nets: all video on the Archive (not only the curated films), and full uploads on YouTube
            Item(uiFormat("Everything on the Archive for {0}", "\u201C$q\u201D")) { pod.push(titles(uiText("Internet Archive")) { Movies.archive("title:(${q.replace(Regex("[():\"]"), " ")}) AND mediatype:movies", 100) }) },
            Item(uiFormat("On YouTube: “{0}”", q)) { pod.push(songsFor(uiText("On YouTube"), "$q full", videos = true)) },
        )
    }

internal fun Menus.archiveMenu(): ListScreen = menu(uiText("Free Movies & TV")) {
    listOf(Item(uiText("Most Watched")) { pod.push(titles(uiText("Most Watched")) { Movies.archive(Movies.CURATED) }) }) +
        Movies.SHELVES.map { (name, q) -> Item(name) { pod.push(titles(name) { Movies.archive(q) }) } } + listOf(
        Item(uiText("Genres")) { pod.push(menu(uiText("Genres")) { Movies.GENRES.map { g -> Item(g) { pod.push(titles(g) { Movies.archive(Movies.archiveGenre(g)) }) } } }) },
        Item(uiText("Decades")) { pod.push(menu(uiText("Decades")) { Movies.DECADES.reversed().map { d -> Item(d) { pod.push(titles(d) { Movies.archive(Movies.archiveDecade(d)) }) } } }) },
    )
}

internal fun Menus.catalogMenu(c: Movies.Catalog): ListScreen = menu(c.name, uiText("Nothing here")) {
    (if (c.genres.isNotEmpty()) listOf(Item(uiText("By Genre")) {
        pod.push(menu(uiText("Genres")) { c.genres.map { g -> Item(g) { pod.push(titles(g) { Movies.catalog(c, genre = g) }) } } })
    }) else emptyList()) + titleRows(Movies.catalog(c))
}

internal fun Menus.titles(name: String, load: suspend () -> List<Movies.Title>) = menu(name, uiText("Nothing found")) { titleRows(load()) }

internal fun Menus.titleRows(list: List<Movies.Title>, free: Boolean = false) = list.map { t ->
    Item(t.name, sub = (if (free) "Free \u00b7 " else "") + listOf(when (t.type) { "movie" -> "Movie"; "series" -> "Series"; else -> Movies.typeLabel(t.type) }, t.sub).filter { it.isNotBlank() }.joinToString(" \u00b7 "), cover = t.poster, onLong = {
        // films have no songs: their menu is just Play and Download, which pick a stream
        pod.push(menu(t.name) {
            listOf(
                Item(uiText("Play")) { pod.back(); pod.push(if (t.type == "series") seriesMenu(t) else streamsMenu(t, t.id, t.name)) },
                if (t.type == "series") Item(uiText("Download Episodes"), sub = uiText("Hold select on an episode")) { pod.back(); pod.push(seriesMenu(t)) }
                else Item(uiText("Download"), arrow = false) { pod.back(); downloadBest(t, t.id, t.name) },
            )
        })
    }) {
        pod.push(if (t.type == "series") seriesMenu(t) else streamsMenu(t, t.id, t.name))
    }
}

internal fun Menus.seriesMenu(t: Movies.Title): ListScreen = menu(t.name, uiText("No episodes")) {
    Movies.episodes(t).groupBy { it.season }.map { (season, eps) ->
        Item(if (season == 0) uiText("Specials") else uiFormat("Season {0}", season), sub = uiFormat("{0} episodes", eps.size)) {
            pod.push(menu(if (season == 0) uiText("Specials") else uiFormat("Season {0}", season)) {
                eps.map { e ->
                    val name = "${t.name} S${season}E${e.number}"
                    Item("${e.number}. ${e.name}".trim(), onLong = { pod.push(menu(name) { listOf(Item(uiText("Download"), arrow = false) { pod.back(); downloadBest(t, e.id, name) }) }) }) { pod.push(streamsMenu(t, e.id, name)) }
                }
            })
        }
    }
}


/** Download without choosing: the first web stream (the add-on's or the Archive's best), subtitles in the language last picked. */
internal fun Menus.downloadBest(t: Movies.Title, videoId: String, name: String) {
    pod.flash(uiText("Finding a stream\u2026"))
    pod.scope.launch {
        val r = runCatching {
            val (streams, torrents) = Movies.streams(t, videoId)
            val s = streams.firstOrNull { !it.url.startsWith("magnet:") } ?: error(if (torrents > 0) "Only torrent streams \u2013 those play but can't be saved yet" else "No stream to download \u2013 add a source in Movies & TV \u2192 Add-ons")
            val subs = Movies.pickSubs(streams.flatMap { it.subtitles }).let { all -> all.filter { it.lang == subLang }.ifEmpty { all.take(1) } }
            Movies.download(name, Movies.Stream(s.label, s.url, subs))
        }
        pod.flash(r.exceptionOrNull()?.message ?: if (wifiWait()) "Waits for Wi-Fi" else "Downloading to Movies/KeyPod")
    }
}

/** The ways to watch a title: select plays, hold select downloads to Movies/KeyPod. */
internal fun Menus.streamsMenu(t: Movies.Title, videoId: String, name: String): ListScreen = menu(name, uiText("No streams")) {
    val (streams, torrents) = Movies.streams(t, videoId)
    val subs = Movies.pickSubs(streams.flatMap { it.subtitles })
    val lang = subLang?.takeIf { l -> l.isEmpty() || subs.any { it.lang == l } } ?: subs.firstOrNull()?.lang.orEmpty()
    val chosen = subs.sortedBy { if (it.lang == lang) 0 else 1 }.takeIf { lang.isNotEmpty() }.orEmpty()
    listOfNotNull(
        if (subs.isNotEmpty()) Item(uiText("Subtitles: ") + Movies.langName(lang), sub = uiFormat("{0} languages", subs.size), arrow = false) {
            val order = listOf("") + subs.map { it.lang }
            subLang = order[(order.indexOf(lang) + 1) % order.size]; refresh()
        } else null,
        if (streams.isEmpty() && torrents == 0) Item(uiText("No streams found"), sub = if (t.source == Movies.ADDONS) "Stream add-ons go in Movies & TV \u2192 Add-ons" else null, arrow = false, enabled = false) {} else null,
    ) + streams.map { s ->
        Item(s.label, arrow = false, onLong = {
            if (s.url.startsWith("magnet:")) return@Item pod.toast(uiText("Torrent streams play, but can't be saved yet"))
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

internal fun Menus.addonsMenu(): ListScreen = menu(uiText("Add-ons")) {
    val clip = clipboardAddress()
    listOfNotNull(
        Item(uiText("Browse Add-ons"), icon = "Puzzle", sub = uiText("Stremio's official and community lists")) { pod.push(addonDirectory()) },
        clip?.let { Item(uiText("Paste Address"), icon = "Link", sub = it) { installAddon(it) } },
        Item(uiText("Type an Address\u2026"), icon = "Link", sub = uiText("Its manifest.json link")) {
            pod.push(SearchScreen(uiText("Add-on Address")) { q -> listOf(Item(uiText("Install ") + Movies.normalize(q), arrow = false) { installAddon(q) }) })
        },
        head(uiText("Installed")),
    ) + Movies.addons.map { url ->
        val m = runCatching { Movies.manifest(url) }.getOrNull()
        Item(m?.optString("name") ?: url, sub = m?.optString("description")?.take(80) ?: "Not reachable", arrow = false,
            onLong = { Movies.addons = Movies.addons - url; refresh(); pod.flash(uiText("Removed")) }) { pod.flash(uiText("Hold select to remove")) }
    } + Item(uiText("Reset to Defaults"), arrow = false) { Movies.addons = listOf(Movies.CINEMETA, Movies.OPENSUBTITLES); refresh() }
}

/** checks the address really is an add-on, then adds it */
internal fun Menus.installAddon(address: String, listed: Boolean = false) {
    val url = Movies.normalize(address)
    if (url in Movies.addons) return pod.toast(uiText("Already installed"))
    pod.toast(uiText("Installing\u2026"))
    pod.scope.launch {
        val m = runCatching { Movies.manifest(url) }
        // the directories still list add-ons that have shut down
        if (m.isFailure) return@launch pod.flash(if (listed) uiText("This add-on isn't answering \u2013 it may have shut down") else uiText("Not an add-on"))
        Movies.addons = Movies.addons + url
        pod.flash(uiText("Installed ") + m.getOrNull()?.optString("name").orEmpty())
        pod.refreshAll()
    }
}

/** a copied add-on link (https…manifest.json or stremio://), if the clipboard holds one */
private fun Menus.clipboardAddress(): String? = runCatching {
    val cm = a.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
    cm.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(a)?.toString()?.trim()
}.getOrNull()?.takeIf { (it.startsWith("http") || it.startsWith("stremio://")) && "manifest.json" in it && ' ' !in it }

private val ADDON_KINDS = listOf("All", "Streams", "Catalogues", "Subtitles")

/** Stremio's official and community add-on lists: Show rolls the kind, select installs, Search… finds by name. */
internal fun Menus.addonDirectory(): ListScreen = menu(uiText("Browse Add-ons"), uiText("Couldn't load the add-on lists")) {
    val all = Movies.directory()
    val kind = ADDON_KINDS[addonKind]
    val shown = if (kind == "All") all else all.filter { kind in it.gives }
    listOf(
        Item(uiText("Search Add-ons\u2026"), icon = "Search") { pod.push(kindSearch(uiText("Search Add-ons")) { q -> addonRows(all.filter { it.name.contains(q, true) || it.description.contains(q, true) }) }) },
        Item(uiText("Show"), arrow = false, value = kind, choices = ADDON_KINDS, choice = addonKind, onChoose = { addonKind = it; refresh() }) {},
    ) + listOf(head(uiText("Official"))) + addonRows(shown.filter { it.official }) + listOf(head(uiText("Community"))) + addonRows(shown.filter { !it.official })
}

private fun Menus.addonRows(list: List<Movies.Listing>): List<Item> {
    val installed = Movies.addons.map { it.lowercase() }.toSet()
    return list.map { l ->
        val sub = (l.gives.filter { it != "Info" } + l.types.take(2).map { it.replaceFirstChar(Char::uppercase) }).joinToString(" \u00b7 ").ifBlank { l.description.take(60) }
        Item(l.name, sub = sub, cover = l.logo, arrow = false, marks = if (l.url.lowercase() in installed) "\u2713" else null,
            enabled = !l.needsSetup, why = if (l.needsSetup) "Set it up first at " + l.configureUrl + ", then paste the address it gives you" else null,
            onLong = { pod.push(menu(l.name) { (listOf(l.description.ifBlank { "No description" }) + l.url).flatMap { wrap(it, 34) }.map { Item(it, arrow = false, enabled = false) {} } }) }) {
            installAddon(l.url, listed = true)
        }
    }
}
