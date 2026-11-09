package com.keypod

import com.ctify.player.net.Feature
import com.ctify.player.net.NetworkGate
import com.ctify.player.recommend.SongRadio
import com.ctify.player.youtube.YtPage
import com.ctify.player.youtube.YtSong
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder

/**
 * Deezer's open catalogue (no key): ranked search, related artists, artist radios, genre charts and
 * curated playlists. It only knows the songs; each is played and saved from its YouTube Music match.
 */
object Catalog {
    data class Hit(val title: String, val artist: String, val album: String, val cover: String?, val durationMs: Long, val rank: Long)
    data class Ref(val id: Long, val title: String, val sub: String, val cover: String?)

    /** Deezer's genre ids, with English names (the API answers in the phone's language) */
    val GENRES = listOf(
        "Pop" to 132, "Rap / Hip Hop" to 116, "Rock" to 152, "Dance" to 113, "R&B" to 165, "Alternative" to 85,
        "Electro" to 106, "Folk" to 466, "Reggae" to 144, "Jazz" to 129, "Classical" to 98, "Films & Games" to 173,
        "Metal" to 464, "Soul & Funk" to 169, "Blues" to 153, "Kids" to 95, "Latin" to 197, "African" to 2,
        "Asian" to 16, "Brazilian" to 75, "Indian" to 81,
    )

    private const val API = "https://api.deezer.com/"

    private suspend fun get(path: String): JSONObject = withContext(Dispatchers.IO) {
        val req = NetworkGate.request(API + path, Feature.YOUTUBE).header("Accept-Language", "en").build()
        val o = NetworkGate.client.newCall(req).execute().use { r -> if (!r.isSuccessful) error("Deezer answered ${r.code}"); JSONObject(r.body.string()) }
        o.optJSONObject("error")?.let { error(it.optString("message", "Deezer error")) }
        o
    }

    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8")
    private fun JSONObject.items(): List<JSONObject> = optJSONArray("data").let { a -> (0 until (a?.length() ?: 0)).map { a!!.getJSONObject(it) } }

    internal fun hits(a: List<JSONObject>) = a.mapNotNull { t ->
        val title = t.optString("title").ifBlank { return@mapNotNull null }
        val al = t.optJSONObject("album")
        Hit(title, t.optJSONObject("artist")?.optString("name").orEmpty(), al?.optString("title").orEmpty(),
            al?.optString("cover_xl")?.ifBlank { null } ?: al?.optString("cover_big")?.ifBlank { null }, t.optLong("duration") * 1000L, t.optLong("rank"))
    }

    private fun refs(a: List<JSONObject>, sub: (JSONObject) -> String) = a.map { o ->
        Ref(o.getLong("id"), o.optString("title").ifBlank { o.optString("name") }, sub(o),
            (o.optString("cover_xl").ifBlank { o.optString("picture_xl") }).ifBlank { null })
    }

    /** 25 songs a page; the page token is the next index */
    suspend fun songs(q: String, next: String? = null): YtPage<Hit> {
        val i = next?.toInt() ?: 0
        val o = get("search?q=${enc(q)}&limit=25&index=$i")
        return YtPage(hits(o.items()), (i + 25).takeIf { o.has("next") }?.toString())
    }
    /** albums by real artists: compilations and "Various Artists" left out */
    suspend fun albums(q: String, index: Int = 0) = refs(get("search/album?q=${enc(q)}&limit=25&index=$index").items()
        .filter { it.optString("record_type") != "compile" && it.optJSONObject("artist")?.optString("name")?.equals("Various Artists", true) != true }) { it.optJSONObject("artist")?.optString("name").orEmpty() }
    suspend fun artists(q: String, index: Int = 0) = refs(get("search/artist?q=${enc(q)}&limit=25&index=$index").items()) { "${it.optLong("nb_fan")} fans" }
    suspend fun playlists(q: String) = refs(get("search/playlist?q=${enc(q)}&limit=25").items()) { "${it.optInt("nb_tracks")} songs" }

    suspend fun related(artist: Long) = refs(get("artist/$artist/related?limit=25").items()) { "${it.optLong("nb_fan")} fans" }
    suspend fun artistTop(artist: Long, index: Int = 0) = hits(get("artist/$artist/top?limit=${if (index == 0) 50 else 25}&index=$index").items())
    /** a mix of the artist and others like them */
    suspend fun artistRadio(artist: Long) = hits(get("artist/$artist/radio?limit=60").items())
    suspend fun album(id: Long): List<Hit> {
        val o = get("album/$id")
        val cover = o.optString("cover_xl").ifBlank { null }
        return hits(o.optJSONObject("tracks")?.items().orEmpty()).map { it.copy(album = o.optString("title"), cover = it.cover ?: cover) }
    }
    suspend fun playlist(id: Long, next: String? = null): YtPage<Hit> {
        val i = next?.toInt() ?: 0
        val o = get("playlist/$id/tracks?limit=25&index=$i")
        return YtPage(hits(o.items()), (i + 25).takeIf { o.has("next") }?.toString())
    }
    suspend fun chart(genre: Int = 0) = hits(get("chart/$genre/tracks?limit=100").items())
    suspend fun chartAlbums(genre: Int = 0) = refs(get("chart/$genre/albums?limit=50").items()) { it.optJSONObject("artist")?.optString("name").orEmpty() }
    suspend fun chartPlaylists() = refs(get("chart/0/playlists?limit=50").items()) { it.optJSONObject("user")?.optString("name").orEmpty() }
    /** the artist's own releases, albums first then EPs and singles, newest first; compilations left out */
    suspend fun artistAlbums(artist: Long): List<Ref> {
        val all = get("artist/$artist/albums?limit=100").items().filter { it.optString("record_type") != "compile" }
        val order = listOf("album", "ep", "single")
        return all.sortedWith(compareBy<JSONObject> { order.indexOf(it.optString("record_type")).let { i -> if (i < 0) 9 else i } }.thenByDescending { it.optString("release_date") })
            .let { l -> refs(l) { o -> listOf(o.optString("release_date").take(4), o.optString("record_type").replaceFirstChar { it.uppercase() }.replace("Ep", "EP")).filter { it.isNotBlank() }.joinToString(" \u00b7 ") } }
    }
    suspend fun findArtist(name: String) = get("search/artist?q=${enc(name)}&limit=1").items().firstOrNull()?.getLong("id")

    private val lookups = Semaphore(8)

    /** Each song's YouTube Music match, in order; ones without a match are left out. */
    suspend fun playable(hits: List<Hit>): List<YtSong> = coroutineScope {
        hits.map { h ->
            // SongRadio remembers its matches, so a list opened twice asks YouTube once
            async { lookups.withPermit { SongRadio.find(h.artist, h.title, h.durationMs) }?.let { s -> s.copy(album = h.album.ifBlank { null } ?: s.album, thumbnail = h.cover ?: s.thumbnail) } }
        }.awaitAll().filterNotNull().filter(SearchPrefs::keep).distinctBy { it.videoId }
    }

    internal fun parse(json: String) = hits(JSONObject(json).items())
}
