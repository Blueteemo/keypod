package com.keypod

import com.ctify.player.data.Track
import com.ctify.player.youtube.YtSearch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext

// ---------- the iPod's other library lists: Genres, Composers, Compilations, Audiobooks, smart playlists ----------

private suspend fun Menus.infos() = withContext(Dispatchers.IO) { Library.info(a) }

/** songs without the audiobooks */
internal suspend fun Menus.musicOnly(): List<Track> {
    val books = withContext(Dispatchers.IO) { Library.bookIds(a) }
    return lib().filter { it.id !in books }
}

internal fun Menus.genres(): ListScreen = menu(uiText("Genres"), uiText("No genres \u2013 your songs have no genre tags")) {
    val info = infos()
    musicOnly().groupBy { info[it.id]?.genre }.filterKeys { it != null }.toSortedMap(compareBy { sortKey(it!!) }).map { (g, t) ->
        Item(g!!, sub = uiFormat(if (t.size == 1) "{0} song" else "{0} songs", t.size), dot = Tints.genre(g), onLong = { pod.push(actions(g, { t.shuffled() })) }) { pod.push(albums(g, t)) }
    }
}

internal fun Menus.composers(): ListScreen = menu(uiText("Composers"), uiText("No composers \u2013 your songs have no composer tags")) {
    val info = infos()
    musicOnly().groupBy { info[it.id]?.composer }.filterKeys { it != null }.toSortedMap(compareBy { sortKey(it!!) }).map { (c, t) ->
        Item(c!!, onLong = { pod.push(actions(c, { t })) }) { pod.push(albums(c, t)) }
    }
}

/** albums marked as compilations, or with many different artists under one album artist ("Various Artists") */
internal fun Menus.compilations(): ListScreen = menu(uiText("Compilations"), uiText("No compilations")) {
    val info = infos()
    val all = musicOnly()
    val comp = all.groupBy { it.album }.filter { (_, t) ->
        t.any { info[it.id]?.compilation == true } ||
            t.firstNotNullOfOrNull { info[it.id]?.albumArtist }?.contains("various", true) == true ||
            (t.size >= 4 && t.map { it.artist }.distinct().size > t.size / 2)
    }.values.flatten()
    albumRows(comp)
}

internal fun Menus.albumRows(tracks: List<Track>) = tracks.groupBy { it.album }.toSortedMap(compareBy(::sortKey)).map { (album, t) ->
    Item(album, sub = t[0].artist, cover = t[0].coverUri, audio = t[0].uri, onLong = { pod.push(actions(album, { t }, artist = t[0].artist)) }) { pod.push(songs(album, t)) }
}

/** newest first: songs added in the last 30 days (downloads count when they arrive) */
internal fun Menus.recentlyAdded(): ListScreen = menu(uiText("Recently Added"), uiText("Nothing added in the last 30 days")) {
    val info = infos()
    val since = System.currentTimeMillis() / 1000 - 30 * 86_400
    val t = musicOnly().filter { (info[it.id]?.addedSec ?: 0) >= since }.sortedByDescending { info[it.id]?.addedSec ?: 0 }
    listHead(t) + trackRows(t, artist = true)
}

/** lists that fill themselves */
internal fun Menus.smartPlaylists(): ListScreen = menu(uiText("Smart Playlists")) {
    val info = infos()
    val all = musicOnly()
    val decades = all.groupBy { info[it.id]?.year?.let { y -> y / 10 * 10 } }.filterKeys { it != null }.toSortedMap(compareByDescending { it })
    listOfNotNull(
        Item(uiText("Recently Added"), sub = uiText("Last 30 days")) { pod.push(recentlyAdded()) },
        Item(uiText("Never Played")) {
            pod.launchList(uiText("Never Played")) {
                val played = repo.mostPlayed(100_000).first().map { it.id }.toSet()
                musicOnly().filter { it.id !in played }.shuffled()
            }
        },
        Item(uiText("Liked, Not Played Lately"), sub = uiText("Liked songs you haven't heard in a while")) {
            pod.launchList(uiText("Liked, Not Played Lately")) {
                val recent = repo.recentlyPlayed(200).first().map { it.id }.toSet()
                lib(repo.favoriteTracks()).filter { it.id !in recent }
            }
        },
        Item(uiText("Top 25 Most Played")) { pod.launchList(uiText("Top 25 Most Played")) { repo.mostPlayed(25).first() } },
        Item(uiText("Recently Played")) { pod.launchList(uiText("Recently Played")) { repo.recentlyPlayed(50).first() } },
    ) + decades.map { (d, t) ->
        val name = if (d!! >= 2000) "${d}s" else "${d % 100}s"
        Item(uiFormat("{0} Music", name), sub = uiFormat("{0} songs", t.size), onLong = { pod.push(actions(uiFormat("{0} Music", name), { t.shuffled() })) }) { pod.push(songs(uiFormat("{0} Music", name), t.sortedBy { sortKey(it.title) })) }
    }
}

// ---------- audiobooks ----------

internal fun Menus.audiobooksMenu(): ListScreen = menu(uiText("Audiobooks")) {
    val online = !com.ctify.player.net.NetworkGate.offline.value
    val mine = withContext(Dispatchers.IO) { Library.audiobooks(a) }
    val books = mine.groupBy { it.album }
    listOfNotNull(
        if (online) Item("LibriVox", sub = uiText("20,000 free audiobooks")) { pod.push(libriVoxMenu()) } else null,
        if (online) Item(uiText("Internet Archive"), sub = uiText("Every audiobook the Archive holds, not only LibriVox")) {
            pod.push(kindSearch(uiText("Search the Archive")) { q -> audioBookRows(Books.audiobooks(text = q, rows = 100, collection = "audio_bookspoetry")) })
        } else null,
        if (online) Item(uiText("YouTube Audiobooks"), sub = uiText("Full books read on YouTube")) {
            pod.push(kindSearch(uiText("YouTube Audiobooks")) { q -> listOf(Item(uiFormat("All results for {0}", "\u201C$q\u201D")) { pod.push(paged<com.ctify.player.youtube.YtSong>(uiText("Audiobooks"), uiText("Nothing found"), { n -> YtSearch.videos("$q full audiobook", n) }) { ytRows(it) }) }) + ytRows(YtSearch.videos("$q full audiobook").items) })
        } else null,
        if (online) Item(uiText("Free Ebooks"), sub = uiText("Read on the iPod screen")) { pod.push(ebooksMenu()) } else null,
        Item(uiText("Saved Ebooks")) { pod.push(savedEbooks()) },
        if (books.isEmpty()) Item(uiText("No audiobooks on this phone"), sub = uiText("Put them in an Audiobooks folder"), arrow = false, enabled = false) {} else null,
    ) + books.map { (title, ch) -> bookItem(title, ch) }
}

/** one book: picks up at the chapter and second you stopped */
internal fun Menus.bookItem(title: String, chapters: List<Track>): Item {
    val at = Podcasts.lastChapter(title)?.let { id -> chapters.indexOfFirst { it.id == id } } ?: -1
    return Item(title, sub = chapters[0].artist + if (at >= 0 && chapters.size > 1) uiFormat(" - chapter {0} of {1}", at + 1, chapters.size) else "", cover = chapters[0].coverUri,
        onLong = { pod.push(actions(title, { chapters })) }) { pod.push(bookMenu(title, chapters)) }
}

/** Continue (or Start) on top, then every chapter with how much of it was heard */
internal fun Menus.bookMenu(title: String, chapters: List<Track>): ListScreen = menu(title) {
    val at = Podcasts.lastChapter(title)?.let { id -> chapters.indexOfFirst { it.id == id } } ?: -1
    listOf(Item(if (at >= 0) uiText("Continue") else uiText("Start"), sub = if (chapters.size > 1) "Chapter ${at.coerceAtLeast(0) + 1}" else null, arrow = false) { play(chapters, at.coerceAtLeast(0)) }) +
        chapters.mapIndexed { i, c ->
            val p = Podcasts.played(c.id, c.durationMs)
            Item(c.title, sub = p?.let { "${(it * 100).toInt()}% heard" }, arrow = false, trackId = c.id) { play(chapters, i) }
        }
}
