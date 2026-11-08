package com.ctify.player.youtube

import com.ctify.player.net.Feature
import com.ctify.player.net.NetworkGate
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

/** A mood or genre button on YouTube Music's browse page. */
data class YtCategory(val title: String, val browseId: String, val params: String?)

/** A playlist or album card; [id] is a playlist id (no VL prefix). */
data class YtPlaylistRef(val id: String, val title: String, val subtitle: String, val thumbnail: String?)

data class YtArtistRef(val id: String, val name: String, val subtitle: String, val thumbnail: String?)
/** An album or single: its playlist id (OLAK...), title, year and the card's subtitle ("Album • 2016"). */
data class YtRelease(val playlistId: String, val title: String, val year: String?, val subtitle: String, val thumbnail: String?)
data class YtArtist(val ref: YtArtistRef, val albums: List<YtRelease>, val singles: List<YtRelease>, val topSongs: String?)

/** YouTube Music browse pages (moods, genres, charts) read straight from InnerTube as WEB_REMIX. */
internal object YtBrowse {
    private const val CLIENT_VERSION = "1.20260804.16.00"

    suspend fun browse(browseId: String, params: String? = null): JSONObject =
        post("browse", browseId) { put("browseId", browseId); params?.let { put("params", it) } }

    internal suspend fun post(endpoint: String, what: String, fill: JSONObject.() -> Unit): JSONObject = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
        val browseId = what
        val session = runCatching { YtSession.current() }.getOrNull()
        val client = JSONObject()
            .put("clientName", "WEB_REMIX").put("clientVersion", CLIENT_VERSION)
            .put("hl", YtRuntime.hl).put("gl", YtRuntime.gl)
        session?.visitorData?.takeIf { it.isNotBlank() }?.let { client.put("visitorData", it) }
        val body = JSONObject().put("context", JSONObject().put("client", client)).apply(fill)
        val req = NetworkGate.request("https://music.youtube.com/youtubei/v1/$endpoint?prettyPrint=false", Feature.YOUTUBE)
            .post(body.toString().toRequestBody("application/json".toMediaType()))
            .header("Origin", "https://music.youtube.com")
            .header("Referer", "https://music.youtube.com/")
            .header("User-Agent", GateDownloader.WEB_USER_AGENT)
            .header("X-Youtube-Client-Name", "67")
            .header("X-Youtube-Client-Version", CLIENT_VERSION)
            .apply { session?.visitorData?.takeIf { it.isNotBlank() }?.let { header("X-Goog-Visitor-Id", it) } }
            .build()
        val text = NetworkGate.client.newCall(req).execute().use { r ->
            if (!r.isSuccessful) throw YtHttpException(r.code, "browse $browseId HTTP ${r.code}")
            r.body.string()
        }
        try { JSONObject(text) } catch (e: JSONException) { throw YtParseException("browse $browseId is not JSON", e) }
    }

    // ---------- artists ----------

    /** Artists matching [query] (YouTube Music's Artists filter). */
    suspend fun searchArtists(query: String): List<YtArtistRef> =
        collect(post("search", query) { put("query", query); put("params", ARTISTS_FILTER) }, "musicResponsiveListItemRenderer").mapNotNull { r ->
            val id = r.optJSONObject("navigationEndpoint")?.optJSONObject("browseEndpoint")?.optString("browseId").orEmpty()
            if (!id.startsWith("UC")) return@mapNotNull null
            val cols = r.optJSONArray("flexColumns") ?: return@mapNotNull null
            fun col(i: Int) = text(cols.optJSONObject(i)?.optJSONObject("musicResponsiveListItemFlexColumnRenderer")?.optJSONObject("text"))
            YtArtistRef(id, col(0) ?: return@mapNotNull null, col(1).orEmpty().removePrefix("Artist \u2022 "), thumb(r))
        }

    /** An artist's page: every album and single (from the full discography lists), and the Top Songs playlist. */
    suspend fun artist(ref: YtArtistRef): YtArtist {
        val page = browse(ref.id)
        var albums = emptyList<YtRelease>(); var singles = emptyList<YtRelease>()
        for (shelf in collect(page, "musicCarouselShelfRenderer")) {
            val header = shelf.optJSONObject("header")?.optJSONObject("musicCarouselShelfBasicHeaderRenderer")
            val title = text(header?.optJSONObject("title")).orEmpty()
            val kind = when { title.startsWith("Albums") -> 0; title.startsWith("Singles") -> 1; else -> continue }
            // the carousel shows ten; its "more" page has them all
            val more = header?.optJSONObject("moreContentButton")?.optJSONObject("buttonRenderer")?.optJSONObject("navigationEndpoint")?.optJSONObject("browseEndpoint")
            val src = more?.optString("browseId")?.takeIf { it.startsWith("MPAD") }
                ?.let { runCatching { browse(it, more.optString("params").ifBlank { null }) }.getOrNull() } ?: shelf
            val list = releases(src)
            if (kind == 0) albums = list else singles = list
        }
        val top = collect(page, "musicShelfRenderer").firstNotNullOfOrNull { s ->
            s.optJSONObject("bottomEndpoint")?.optJSONObject("browseEndpoint")?.optString("browseId")?.takeIf { it.startsWith("VL") }?.removePrefix("VL")
        }
        return YtArtist(ref, albums, singles, top)
    }

    /** Album cards, newest first; each carries its playlist id and year. */
    fun releases(root: JSONObject): List<YtRelease> = collect(root, "musicTwoRowItemRenderer").mapNotNull { r ->
        val list = collectStrings(r, "playlistId").firstOrNull { it.startsWith("OLAK") } ?: return@mapNotNull null
        val sub = text(r.optJSONObject("subtitle")).orEmpty()
        YtRelease(list, text(r.optJSONObject("title")) ?: return@mapNotNull null, Regex("\\b(19|20)\\d\\d\\b").findAll(sub).lastOrNull()?.value, sub, thumb(r))
    }.distinctBy { it.playlistId }.sortedByDescending { it.year ?: "" }

    private fun collectStrings(node: Any?, key: String, out: MutableList<String> = ArrayList()): List<String> {
        when (node) {
            is JSONObject -> node.keys().forEach { k -> val v = node.opt(k); if (k == key && v is String) out += v else collectStrings(v, key, out) }
            is JSONArray -> for (i in 0 until node.length()) collectStrings(node.opt(i), key, out)
        }
        return out
    }

    private const val ARTISTS_FILTER = "EgWKAQIgAWoKEAMQBBAJEAoQBQ%3D%3D"

    fun categories(root: JSONObject): List<YtCategory> = collect(root, "musicNavigationButtonRenderer").mapNotNull { b ->
        val ep = b.optJSONObject("clickCommand")?.optJSONObject("browseEndpoint") ?: return@mapNotNull null
        val title = text(b.optJSONObject("buttonText")) ?: return@mapNotNull null
        YtCategory(title, ep.optString("browseId"), ep.optString("params").takeIf { it.isNotBlank() })
    }.distinctBy { it.title }

    fun playlists(root: JSONObject): List<YtPlaylistRef> = collect(root, "musicTwoRowItemRenderer").mapNotNull { r ->
        val browseId = r.optJSONObject("navigationEndpoint")?.optJSONObject("browseEndpoint")?.optString("browseId").orEmpty()
        if (!browseId.startsWith("VL")) return@mapNotNull null
        YtPlaylistRef(
            id = browseId.removePrefix("VL"),
            title = text(r.optJSONObject("title")) ?: return@mapNotNull null,
            subtitle = text(r.optJSONObject("subtitle")).orEmpty(),
            thumbnail = thumb(r),
        )
    }.distinctBy { it.id }

    /** Every object under a key named [key], depth first. */
    internal fun collect(node: Any?, key: String, out: MutableList<JSONObject> = ArrayList()): List<JSONObject> {
        when (node) {
            is JSONObject -> node.keys().forEach { k ->
                val v = node.opt(k)
                if (k == key && v is JSONObject) out += v else collect(v, key, out)
            }
            is JSONArray -> for (i in 0 until node.length()) collect(node.opt(i), key, out)
        }
        return out
    }

    internal fun text(o: JSONObject?): String? {
        if (o == null) return null
        o.optString("simpleText").takeIf { it.isNotBlank() }?.let { return it }
        val runs = o.optJSONArray("runs") ?: return null
        return (0 until runs.length()).joinToString("") { runs.optJSONObject(it)?.optString("text").orEmpty() }.takeIf { it.isNotBlank() }
    }

    internal fun thumb(o: JSONObject): String? {
        val arr = findArray(o, "thumbnails") ?: return null
        return arr.optJSONObject(arr.length() - 1)?.optString("url")?.takeIf { it.isNotBlank() }
    }

    private fun findArray(node: Any?, key: String): JSONArray? {
        when (node) {
            is JSONObject -> node.keys().forEach { k ->
                val v = node.opt(k)
                if (k == key && v is JSONArray) return v
                findArray(v, key)?.let { return it }
            }
            is JSONArray -> for (i in 0 until node.length()) findArray(node.opt(i), key)?.let { return it }
        }
        return null
    }
}
