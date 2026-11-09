package com.keypod

import com.ctify.player.youtube.YtPage
import com.ctify.player.youtube.YtSong
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

// ---------- Deezer's catalogue, played from YouTube Music ----------

/** A list of catalogue songs, matched to YouTube Music, with Play / Shuffle / Download on top. */
internal fun Menus.hitList(title: String, load: suspend () -> List<Catalog.Hit>) = menu(title, "Nothing found") {
    val songs = Catalog.playable(load())
    listHead(songs.map { it.toTrack() }) + ytRows(songs)
}

/** The same, 25 songs at a time as you scroll. */
internal fun Menus.hitPaged(title: String, load: suspend (String?) -> YtPage<Catalog.Hit>) =
    paged<YtSong>(title, "Nothing found", { n -> load(n).let { p -> YtPage(Catalog.playable(p.items), p.next) } }) { ytRows(it) }

internal fun Menus.catalogArtistItem(r: Catalog.Ref) = Item(r.title, sub = "Artist \u00b7 " + r.sub, cover = r.cover,
    onLong = { pod.push(actions(r.title, { Catalog.playable(Catalog.artistTop(r.id).take(25)).map { it.toTrack() } })) }) { pod.push(catalogArtist(r.id, r.title)) }

/** An artist: their hits, a radio of them and similar artists, the artists fans also like. */
internal fun Menus.catalogArtist(id: Long, name: String): ListScreen = menu(name) {
    listOf(
        Item("Top Songs", onLong = { pod.push(actions("$name Top Songs", { Catalog.playable(Catalog.artistTop(id)).map { it.toTrack() } })) }) { pod.push(hitList("$name Top Songs") { Catalog.artistTop(id) }) },
        Item("$name Radio", sub = "Them and artists like them") { pod.push(hitList("$name Radio") { Catalog.artistRadio(id) }) },
        Item("Similar Artists") { pod.push(menu("Like $name", "None found") { Catalog.related(id).map { catalogArtistItem(it) } }) },
        Item("Albums & Singles", sub = "On YouTube Music") { pod.push(artistOnline(name)) },
    )
}

internal fun Menus.catalogAlbumItem(r: Catalog.Ref) = Item(r.title, sub = r.sub, cover = r.cover,
    onLong = { pod.push(actions(r.title, { Catalog.playable(Catalog.album(r.id)).map { it.toTrack() } })) }) { pod.push(hitList(r.title) { Catalog.album(r.id) }) }

internal fun Menus.catalogPlaylistItem(r: Catalog.Ref) = Item(r.title, sub = r.sub, cover = r.cover,
    onLong = { pod.push(actions(r.title, { Catalog.playable(Catalog.playlist(r.id).items).map { it.toTrack() } })) }) { pod.push(hitPaged(r.title) { n -> Catalog.playlist(r.id, n) }) }

/** Charts by genre: each genre's top songs and albums. */
internal fun Menus.catalogGenres(): ListScreen = menu("Charts by Genre") {
    (listOf("All Genres" to 0) + Catalog.GENRES).map { (g, id) ->
        Item(g) {
            pod.push(menu(g) {
                listOf(
                    Item("Top Songs", onLong = { pod.push(actions("$g Top Songs", { Catalog.playable(Catalog.chart(id).take(50)).map { it.toTrack() } })) }) { pod.push(hitList("$g Top Songs") { Catalog.chart(id) }) },
                    Item("Top Albums") { pod.push(menu("$g Top Albums", "None") { Catalog.chartAlbums(id).map { catalogAlbumItem(it) } }) },
                    Item("$g Playlists") { pod.push(menu("$g Playlists", "None") { Catalog.playlists(g).map { catalogPlaylistItem(it) } }) },
                )
            })
        }
    }
}

// ---------- recommendations from what you play ----------

/** the artists you play and like most, for "because you like" shelves */
internal suspend fun Menus.favouriteArtists(n: Int = 6): List<String> {
    val played = repo.mostPlayed(60).first().map { it.artist }
    val liked = repo.favoriteTracks().map { it.artist }
    return (played + liked).filter { it.isNotBlank() && !it.equals("Unknown", true) && it != "YouTube" }
        .groupingBy { it }.eachCount().entries.sortedByDescending { it.value }.map { it.key }.take(n)
}

// ---------- files straight from the web: Archive and Audius ----------

internal fun Menus.archiveRows(list: List<Books.AudioBook>) = list.map { b ->
    Item(b.title, sub = b.author, cover = b.cover, onLong = { pod.push(actions(b.title, { Direct.archiveTracks(b) }, artist = null)) }) {
        pod.scope.launch {
            runCatching { Direct.archiveTracks(b) }
                .onSuccess { t -> if (t.isEmpty()) pod.toast("No songs in this one") else pod.push(songs(b.title, t, artist = true)) }
                .onFailure { pod.flash(it.message ?: "Could not open it") }
        }
    }
}

internal fun Menus.musicArchive(title: String, collection: String?) = menu(title, "Nothing found") {
    listOf(Item("Search\u2026", preview = Preview.SEARCH) { pod.push(kindSearch("Search $title") { q -> archiveRows(Direct.archiveAlbums(q, collection)) }) }) +
        archiveRows(Direct.archiveAlbums(null, collection))
}

internal fun Menus.audiusRows(list: List<com.ctify.player.data.Track>) =
    listHead(list) + trackRows(list, artist = true).map { r -> if (Direct.hasLossless(list.first { it.id == r.trackId })) Item(r.label, arrow = false, sub = r.sub + " \u00b7 Original file", cover = r.cover, audio = r.audio, trackId = r.trackId, onLong = r.onLong, onSelect = r.onSelect) else r }
