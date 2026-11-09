package com.ctify.player.youtube

import org.json.JSONArray
import org.json.JSONObject

/** One page of results and the token for the next one (null at the end). */
data class YtPage<T>(val items: List<T>, val next: String?)

/** A YouTube Music genre or mood page: its own shelves (songs, featured playlists, albums...). */
data class YtShelf(val title: String, val songs: List<YtSong>, val playlists: List<YtPlaylistRef>, val albums: List<YtPlaylistRef>)

/**
 * YouTube Music's own search, the way Levyra does it: InnerTube `search` with a filter per section
 * (songs, albums, playlists, videos), each paged with its continuation token so "More…" keeps going.
 */
internal object YtSearch {
    // section filters, from Levyra's YoutubeMusicRepository
    const val SONGS = "EgWKAQIIAWoMEA4QChADEAQQCRAF"
    const val VIDEOS = "EgWKAQIQAWoMEA4QChADEAQQCRAF"
    const val ALBUMS = "EgWKAQIYAWoMEA4QChADEAQQCRAF"
    const val PLAYLISTS = "EgWKAQIoAWoMEA4QChADEAQQCRAF"
    const val PODCASTS = "EgWKAQJQAWoMEA4QChADEAQQCRAF"

    private suspend fun page(query: String, params: String, next: String?): JSONObject =
        YtBrowse.post("search", query) { if (next != null) put("continuation", next) else { put("query", query); put("params", params) } }

    suspend fun songs(query: String, next: String? = null) = page(query, SONGS, next).let { YtPage(songRows(it), continuation(it)) }
    suspend fun videos(query: String, next: String? = null) = page(query, VIDEOS, next).let { YtPage(songRows(it), continuation(it)) }
    suspend fun albums(query: String, next: String? = null) = page(query, ALBUMS, next).let { YtPage(albumRows(it), continuation(it)) }
    suspend fun playlists(query: String, next: String? = null) = page(query, PLAYLISTS, next).let { YtPage(playlistRows(it), continuation(it)) }
    suspend fun podcasts(query: String, next: String? = null) = page(query, PODCASTS, next).let { YtPage(podcastRows(it), continuation(it)) }

    /** Podcast shows (Levyra's parsePodcastSearch): a show's page id MPSP<playlist> is its episode playlist. */
    fun podcastRows(root: JSONObject): List<YtPlaylistRef> = YtBrowse.collect(root, "musicResponsiveListItemRenderer").mapNotNull { r ->
        val id = r.optJSONObject("navigationEndpoint")?.optJSONObject("browseEndpoint")?.optString("browseId").orEmpty()
        if (!id.startsWith("MPSP")) return@mapNotNull null
        val c = cols(r)
        YtPlaylistRef(id.removePrefix("MPSP"), c.getOrNull(0)?.let(YtBrowse::text) ?: return@mapNotNull null, c.getOrNull(1)?.let(YtBrowse::text).orEmpty(), YtBrowse.thumb(r))
    }.distinctBy { it.id }

    /** A Moods & Genres category's shelves, in YouTube Music's order. */
    suspend fun category(c: YtCategory): List<YtShelf> = shelves(YtBrowse.browse(c.browseId, c.params))

    fun continuation(root: JSONObject): String? =
        YtBrowse.collect(root, "nextContinuationData").firstOrNull()?.optString("continuation")?.takeIf { it.isNotBlank() }

    private fun cols(r: JSONObject): List<JSONObject> {
        val a = r.optJSONArray("flexColumns") ?: return emptyList()
        return (0 until a.length()).mapNotNull { a.optJSONObject(it)?.optJSONObject("musicResponsiveListItemFlexColumnRenderer")?.optJSONObject("text") }
    }

    private fun runs(t: JSONObject?): List<JSONObject> = t?.optJSONArray("runs")?.let { a -> (0 until a.length()).mapNotNull { a.optJSONObject(it) } }.orEmpty()

    private fun pageType(run: JSONObject) = run.optJSONObject("navigationEndpoint")?.optJSONObject("browseEndpoint")
        ?.optJSONObject("browseEndpointContextSupportedConfigs")?.optJSONObject("browseEndpointContextMusicConfig")?.optString("pageType").orEmpty()

    private val DURATION = Regex("^\\d{1,2}(:\\d{2}){1,2}$")

    fun durationMs(s: String) = s.split(':').fold(0L) { acc, p -> acc * 60 + (p.toLongOrNull() ?: 0) } * 1000

    /** Song and video rows: title, artists, album and length from the second column's runs. */
    fun songRows(root: JSONObject): List<YtSong> = YtBrowse.collect(root, "musicResponsiveListItemRenderer").mapNotNull { r ->
        val c = cols(r)
        val first = runs(c.getOrNull(0)).firstOrNull() ?: return@mapNotNull null
        val id = r.optJSONObject("playlistItemData")?.optString("videoId")?.takeIf { it.isNotBlank() }
            ?: first.optJSONObject("navigationEndpoint")?.optJSONObject("watchEndpoint")?.optString("videoId")?.takeIf { it.isNotBlank() }
            ?: return@mapNotNull null
        val second = runs(c.getOrNull(1)).filter { it.optString("text") != " \u2022 " && it.optString("text") != " & " && it.optString("text") != ", " }
        val artists = second.filter { pageType(it) == "MUSIC_PAGE_TYPE_ARTIST" || pageType(it) == "MUSIC_PAGE_TYPE_USER_CHANNEL" }.map { it.optString("text") }
        val album = second.firstOrNull { pageType(it) == "MUSIC_PAGE_TYPE_ALBUM" }?.optString("text")
        val length = second.map { it.optString("text") }.lastOrNull { DURATION.matches(it) }
        // rows without links (some videos) name the artist first
        val artist = artists.joinToString(", ").ifBlank { second.firstOrNull()?.optString("text")?.takeIf { !DURATION.matches(it) && it != "Song" && it != "Video" } ?: "Unknown artist" }
        YtSong(id, YtBrowse.text(c[0]) ?: return@mapNotNull null, artist, album = album, durationMs = length?.let(::durationMs) ?: 0L, thumbnail = YtBrowse.thumb(r))
    }.distinctBy { it.videoId }

    /** Album rows; the id is the album's OLAK playlist, which plays and lists like a playlist. */
    fun albumRows(root: JSONObject): List<YtPlaylistRef> =
        (YtBrowse.collect(root, "musicResponsiveListItemRenderer") + YtBrowse.collect(root, "musicTwoRowItemRenderer")).mapNotNull { r ->
            val browse = (r.optJSONObject("navigationEndpoint") ?: r.optJSONObject("title")?.let { runs(it).firstOrNull()?.optJSONObject("navigationEndpoint") })
                ?.optJSONObject("browseEndpoint")?.optString("browseId").orEmpty()
            if (!browse.startsWith("MPRE")) return@mapNotNull null
            val list = YtBrowse.collect(r, "watchPlaylistEndpoint").firstOrNull()?.optString("playlistId")?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            val title = (cols(r).getOrNull(0) ?: r.optJSONObject("title"))?.let(YtBrowse::text) ?: return@mapNotNull null
            val sub = (cols(r).getOrNull(1) ?: r.optJSONObject("subtitle"))?.let(YtBrowse::text).orEmpty()
            YtPlaylistRef(list, title, sub, YtBrowse.thumb(r))
        }.distinctBy { it.id }

    fun playlistRows(root: JSONObject): List<YtPlaylistRef> =
        (YtBrowse.collect(root, "musicResponsiveListItemRenderer") + YtBrowse.collect(root, "musicTwoRowItemRenderer")).mapNotNull { r ->
            val browse = (r.optJSONObject("navigationEndpoint") ?: r.optJSONObject("title")?.let { runs(it).firstOrNull()?.optJSONObject("navigationEndpoint") })
                ?.optJSONObject("browseEndpoint")?.optString("browseId").orEmpty()
            if (!browse.startsWith("VL")) return@mapNotNull null
            val title = (cols(r).getOrNull(0) ?: r.optJSONObject("title"))?.let(YtBrowse::text) ?: return@mapNotNull null
            val sub = (cols(r).getOrNull(1) ?: r.optJSONObject("subtitle"))?.let(YtBrowse::text).orEmpty()
            YtPlaylistRef(browse.removePrefix("VL"), title, sub, YtBrowse.thumb(r))
        }.distinctBy { it.id }

    fun shelves(root: JSONObject): List<YtShelf> =
        (YtBrowse.collect(root, "musicCarouselShelfRenderer") + YtBrowse.collect(root, "gridRenderer")).mapNotNull { s ->
            val title = YtBrowse.collect(s.optJSONObject("header"), "title").firstOrNull()?.let(YtBrowse::text)
                ?: s.optJSONObject("header")?.let { h -> YtBrowse.collect(h, "musicCarouselShelfBasicHeaderRenderer").firstOrNull()?.optJSONObject("title")?.let(YtBrowse::text) }
                ?: s.optJSONObject("header")?.optJSONObject("gridHeaderRenderer")?.optJSONObject("title")?.let(YtBrowse::text)
                ?: return@mapNotNull null
            val body = JSONObject().put("x", s.optJSONArray("contents") ?: s.optJSONArray("items") ?: JSONArray())
            YtShelf(title, songRows(body), playlistRows(body), albumRows(body)).takeIf { it.songs.isNotEmpty() || it.playlists.isNotEmpty() || it.albums.isNotEmpty() }
        }
}
