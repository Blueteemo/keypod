package com.keypod

import com.ctify.player.youtube.YtPage
import com.ctify.player.youtube.YtSong
import kotlinx.coroutines.launch

// ---------- Deezer's catalogue, played from YouTube Music ----------

/** A list of catalogue songs, matched to YouTube Music, with Play / Shuffle / Download on top. */
internal fun Menus.hitList(title: String, load: suspend () -> List<Catalog.Hit>) = menu(title, uiText("Nothing found")) {
    val songs = Catalog.playable(load())
    listHead(songs.map { it.toTrack() }) + ytRows(songs)
}

/** The same, 25 songs at a time as you scroll. */
internal fun Menus.hitPaged(title: String, load: suspend (String?) -> YtPage<Catalog.Hit>) =
    paged<YtSong>(title, uiText("Nothing found"), { n -> load(n).let { p -> YtPage(Catalog.playable(p.items), p.next) } }) { ytRows(it) }

internal fun Menus.catalogArtistItem(r: Catalog.Ref) = Item(r.title, sub = uiFormat("Artist: {0}", r.sub), cover = r.cover,
    onLong = { pod.push(actions(r.title, { Catalog.playable(Catalog.artistTop(r.id).take(25)).map { it.toTrack() } })) }) { pod.push(catalogArtist(r.id, r.title)) }

/** An artist: their hits, a radio of them and similar artists, the artists fans also like. */
internal fun Menus.catalogArtist(id: Long, name: String): ListScreen = menu(name) {
    listOf(
        Item(uiText("Top Songs"), onLong = { pod.push(actions(uiFormat("{0} Top Songs", name), { Catalog.playable(Catalog.artistTop(id)).map { it.toTrack() } })) }) { pod.push(hitPaged(uiFormat("{0} Top Songs", name)) { n -> val i = n?.toInt() ?: 0; Catalog.artistTop(id, i).let { YtPage(it, (i + 25).takeIf { _ -> it.isNotEmpty() }?.toString()) } }) },
        Item(uiFormat("{0} Radio", name), sub = uiText("Them and artists like them")) { pod.push(hitList(uiFormat("{0} Radio", name)) { Catalog.artistRadio(id) }) },
        Item(uiText("Similar Artists")) { pod.push(endless<Catalog.Ref>("Like $name", { it.id }, { p -> chunk(Catalog.related(id), p) }) { l -> l.map { catalogArtistItem(it) } }) },
        Item(uiText("Albums & Singles"), sub = uiText("On YouTube Music")) { pod.push(artistOnline(name)) },
    )
}

internal fun Menus.catalogAlbumItem(r: Catalog.Ref) = Item(r.title, sub = r.sub, cover = r.cover,
    onLong = { pod.push(actions(r.title, { Catalog.playable(Catalog.album(r.id)).map { it.toTrack() } })) }) { pod.push(hitList(r.title) { Catalog.album(r.id) }) }

internal fun Menus.catalogPlaylistItem(r: Catalog.Ref) = Item(r.title, sub = r.sub, cover = r.cover,
    onLong = { pod.push(actions(r.title, { Catalog.playable(Catalog.playlist(r.id).items).map { it.toTrack() } })) }) { pod.push(hitPaged(r.title) { n -> Catalog.playlist(r.id, n) }) }

/** Charts by genre: each genre's top songs and albums. */
internal fun Menus.catalogGenres(): ListScreen = menu(uiText("Charts by Genre")) {
    (listOf("All Genres" to 0) + Catalog.GENRES).map { (g, id) ->
        Item(g) {
            pod.push(menu(g) {
                listOf(
                    Item(uiText("Top Songs"), onLong = { pod.push(actions(uiFormat("{0} Top Songs", g), { Catalog.playable(Catalog.chart(id).take(50)).map { it.toTrack() } })) }) { pod.push(hitList(uiFormat("{0} Top Songs", g)) { Catalog.chart(id) }) },
                    Item(uiText("Top Albums")) { pod.push(menu(uiFormat("{0} Top Albums", g), uiText("None")) { Catalog.chartAlbums(id).map { catalogAlbumItem(it) } }) },
                    Item(uiFormat("{0} Playlists", g)) { pod.push(menu(uiFormat("{0} Playlists", g), uiText("None")) { Catalog.playlists(g).map { catalogPlaylistItem(it) } }) },
                )
            })
        }
    }
}

// ---------- files straight from the web: Archive and Audius ----------

internal fun Menus.archiveRows(list: List<Books.AudioBook>) = list.map { b ->
    Item(b.title, sub = b.author, cover = b.cover, onLong = { pod.push(actions(b.title, { Direct.archiveTracks(b) }, artist = null)) }) {
        pod.scope.launch {
            runCatching { Direct.archiveTracks(b) }
                .onSuccess { t -> if (t.isEmpty()) pod.toast(uiText("No songs in this one")) else pod.push(songs(b.title, t, artist = true)) }
                .onFailure { pod.flash(it.message ?: uiText("Could not open it")) }
        }
    }
}

/** Archive recordings, most downloaded first, the next 40 as you scroll */
internal fun Menus.archivePages(title: String, q: String?, collection: String?): ListScreen =
    endless<Books.AudioBook>(title, { it.id }, { p -> Direct.archiveAlbums(q, collection, rows = 40, page = p) }) { l ->
        (if (q == null) listOf(Item(uiText("Search\u2026"), preview = Preview.SEARCH) { pod.push(kindSearch("Search $title") { s -> archiveRows(Direct.archiveAlbums(s, collection)) + Item(uiText("More\u2026")) { pod.push(archivePages("$title: $s", s, collection)) } }) }) else emptyList()) + archiveRows(l)
    }

internal fun Menus.musicArchive(title: String, collection: String?) = archivePages(title, null, collection)

internal fun Menus.audiusRows(list: List<com.ctify.player.data.Track>) =
    listHead(list) + trackRows(list, artist = true).map { r -> if (Direct.hasLossless(list.first { it.id == r.trackId })) Item(r.label, arrow = false, sub = r.sub + " \u00b7 Original file", cover = r.cover, audio = r.audio, trackId = r.trackId, onLong = r.onLong, onSelect = r.onSelect) else r }
