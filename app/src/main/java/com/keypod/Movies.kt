package com.keypod

import android.app.DownloadManager
import android.content.Context
import android.net.Uri
import android.os.Environment
import com.ctify.player.net.Feature
import com.ctify.player.net.NetworkGate
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder
import java.util.Locale

/**
 * Movies & TV: the Internet Archive's free films and shows, and Stremio add-ons (catalogs from
 * Cinemeta, streams and subtitles from the add-ons you install). Only direct web streams play;
 * torrent streams are skipped.
 */
object Movies {
    /** A film, show or episode you can open; [source] says where its streams come from. */
    class Title(val id: String, val name: String, val sub: String, val poster: String?, val type: String, val source: String)
    class Stream(val label: String, val url: String, val subtitles: List<Sub> = emptyList())
    class Sub(val lang: String, val url: String)
    class Episode(val id: String, val season: Int, val number: Int, val name: String)

    const val ARCHIVE = "archive"
    const val ADDONS = "addons"
    const val CINEMETA = "https://v3-cinemeta.strem.io/manifest.json"
    const val OPENSUBTITLES = "https://opensubtitles-v3.strem.io/manifest.json"

    /** Internet Archive shelves: collection or subject queries */
    val SHELVES = listOf(
        "Feature Films" to "collection:(feature_films)",
        "Classic TV" to "collection:(classic_tv)",
        "Cartoons" to "collection:(animationandcartoons)",
        "Silent Films" to "collection:(silent_films)",
        "Short Films" to "collection:(short_films)",
    )
    val GENRES = listOf("Comedy", "Drama", "Horror", "Science Fiction", "Western", "Film Noir", "Mystery", "Crime", "War", "Romance", "Musical", "Documentary", "Adventure", "Animation")
    val DECADES = (1900..2020 step 10).map { "${it}s" }

    private lateinit var ctx: Context
    private val prefs get() = ctx.getSharedPreferences("keypod", Context.MODE_PRIVATE)
    fun init(c: Context) { ctx = c.applicationContext }

    private fun get(url: String): String =
        NetworkGate.client.newCall(NetworkGate.request(url, Feature.MOVIES).header("User-Agent", Podcasts.AGENT).build()).execute().use { r ->
            if (!r.isSuccessful) error("${r.request.url.host} answered ${r.code}")
            r.body.string()
        }

    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8")

    // ---------- Internet Archive ----------

    /** [query] is an Archive search; results are sorted by downloads, most watched first. */
    suspend fun archive(query: String, rows: Int = 80): List<Title> = withContext(Dispatchers.IO) {
        val q = "mediatype:(movies) AND ($query) AND NOT collection:(tvnews)"
        val url = "https://archive.org/advancedsearch.php?q=${enc(q)}&fl[]=identifier&fl[]=title&fl[]=year&fl[]=runtime&fl[]=downloads&sort[]=downloads+desc&rows=$rows&output=json"
        val docs = JSONObject(get(url)).getJSONObject("response").getJSONArray("docs")
        (0 until docs.length()).map { docs.getJSONObject(it) }.map { d ->
            val id = d.getString("identifier")
            val sub = listOf(d.optString("year"), d.optString("runtime")).filter { it.isNotBlank() }.joinToString(" \u00b7 ")
            Title(id, d.optString("title", id), sub, "https://archive.org/services/img/$id", "movie", ARCHIVE)
        }
    }

    /** curated collections; the catch-all moviesandfilms is mostly home uploads */
    const val CURATED = "collection:(feature_films OR classic_tv OR animationandcartoons OR silent_films OR short_films)"
    fun archiveSearch(text: String) = "title:(${text.replace(Regex("[():\"]"), " ")}) AND $CURATED"
    fun archiveGenre(g: String) = "$CURATED AND subject:(\"$g\")"
    fun archiveDecade(d: String) = d.take(4).toInt().let { "$CURATED AND year:[$it TO ${it + 9}]" }

    /** An Archive item's playable files, best first, and its .srt/.vtt subtitles. */
    fun archiveStreams(json: String, id: String): List<Stream> {
        val files = JSONObject(json).optJSONArray("files") ?: return emptyList()
        val all = (0 until files.length()).map { files.getJSONObject(it) }
        fun url(name: String) = "https://archive.org/download/$id/" + name.split('/').joinToString("/") { Uri.encode(it) }
        val subs = all.filter { it.getString("name").let { n -> n.endsWith(".srt", true) || n.endsWith(".vtt", true) } }
            .map { Sub(it.getString("name").substringBeforeLast('.').substringAfterLast('.').takeIf { l -> l.length in 2..3 } ?: "Subtitles", url(it.getString("name"))) }
        // phones play MP4 everywhere; bigger files first (better picture), the 512 kb ones last as the data saver
        return all.filter { it.getString("name").endsWith(".mp4", true) || it.optString("format") == "h.264" }
            .sortedWith(compareBy<JSONObject> { it.getString("name").contains("512kb") }.thenByDescending { it.optString("height").toIntOrNull() ?: 0 }.thenByDescending { it.optString("size").toLongOrNull() ?: 0 })
            .distinctBy { it.getString("name") }
            .map { f ->
                val h = f.optString("height").toIntOrNull()
                val mb = (f.optString("size").toLongOrNull() ?: 0) / 1_000_000
                Stream(listOfNotNull(h?.let { "${it}p" }, if (mb > 0) "$mb MB" else null, f.getString("name")).joinToString(" \u00b7 "), url(f.getString("name")), subs)
            }
    }

    // ---------- Stremio add-ons ----------

    /** installed add-on manifest addresses; Cinemeta (catalogs) and OpenSubtitles come preinstalled */
    var addons: List<String>
        get() = prefs.getString("addons", null)?.split('\n')?.filter { it.isNotBlank() } ?: listOf(CINEMETA, OPENSUBTITLES)
        set(v) { prefs.edit().putString("addons", v.distinct().joinToString("\n")).apply() }

    private fun base(manifest: String) = manifest.removeSuffix("/manifest.json").removeSuffix("/")

    // ---------- add-on directory ----------

    /** An add-on listed in Stremio's official collection or the community directory (stremio-addons.net). */
    class Listing(val url: String, val name: String, val description: String, val logo: String?, val gives: List<String>,
                  val types: List<String>, val needsSetup: Boolean, val official: Boolean) {
        /** where an add-on that must be set up first is configured */
        val configureUrl get() = url.removeSuffix("manifest.json").removeSuffix("/") + "/configure"
    }

    const val OFFICIAL_LIST = "https://api.strem.io/addonscollection.json"
    const val COMMUNITY_LIST = "https://stremio-addons.net/api/addon_catalog/all/stremio-addons.net.json"

    /** both directories, official first, each add-on once; kept on the phone for a day (the community list is ~1.5 MB) */
    suspend fun directory(): List<Listing> = withContext(Dispatchers.IO) {
        fun cached(name: String, url: String): String? {
            val f = java.io.File(ctx.cacheDir, name)
            if (f.exists() && System.currentTimeMillis() - f.lastModified() < 24 * 3600_000L) return f.readText()
            return runCatching { get(url) }.onSuccess { f.writeText(it) }.getOrNull() ?: f.takeIf { it.exists() }?.readText()
        }
        val official = cached("addons_official.json", OFFICIAL_LIST)?.let { parseDirectory(it, true) }.orEmpty()
        val community = cached("addons_community.json", COMMUNITY_LIST)?.let { parseDirectory(it, false) }.orEmpty()
        (official + community).distinctBy { it.url.lowercase() }
    }

    /** reads either list: the official one is a bare array, the community one {"addons": [...]} */
    fun parseDirectory(json: String, official: Boolean): List<Listing> {
        val t = json.trimStart()
        val arr = if (t.startsWith("[")) JSONArray(t) else JSONObject(t).optJSONArray("addons") ?: JSONArray()
        return (0 until arr.length()).mapNotNull { i ->
            val o = arr.optJSONObject(i) ?: return@mapNotNull null
            val m = o.optJSONObject("manifest") ?: return@mapNotNull null
            val url = o.optString("transportUrl").takeIf { it.startsWith("http") } ?: return@mapNotNull null
            val res = m.optJSONArray("resources") ?: JSONArray()
            val gives = (0 until res.length()).map { r -> res.optJSONObject(r)?.optString("name") ?: res.optString(r) }
                .mapNotNull { when (it) { "stream" -> "Streams"; "catalog" -> "Catalogues"; "subtitles" -> "Subtitles"; "meta" -> "Info"; else -> null } }
                .let { g -> if (m.optJSONArray("catalogs")?.length() ?: 0 > 0 && "Catalogues" !in g) g + "Catalogues" else g }.distinct()
            val types = m.optJSONArray("types")?.let { ty -> (0 until ty.length()).map { ty.optString(it) } }.orEmpty()
            Listing(url, m.optString("name").ifBlank { url }, m.optString("description").replace(Regex("\\s+"), " ").trim(), m.optString("logo").takeIf { it.startsWith("http") },
                gives, types, m.optJSONObject("behaviorHints")?.optBoolean("configurationRequired") == true, official)
        }
    }

    /** stremio:// links and pasted addresses become https manifest URLs */
    fun normalize(input: String): String {
        var u = input.trim().replace(Regex("^stremio://"), "https://")
        if (!u.startsWith("http")) u = "https://$u"
        return if (u.endsWith("manifest.json")) u else u.trimEnd('/') + "/manifest.json"
    }

    private val manifests = HashMap<String, JSONObject>()
    suspend fun manifest(url: String): JSONObject = manifests[url] ?: withContext(Dispatchers.IO) { JSONObject(get(url)).also { manifests[url] = it } }

    private fun JSONObject.has(resource: String): Boolean {
        val r = optJSONArray("resources") ?: return false
        return (0 until r.length()).any { r.opt(it).let { x -> x == resource || (x as? JSONObject)?.optString("name") == resource } }
    }

    suspend fun hasStreams() = addons.any { runCatching { manifest(it) }.getOrNull()?.has("stream") == true }

    class Catalog(val addon: String, val type: String, val id: String, val name: String, val search: Boolean, val genres: List<String>)

    suspend fun catalogs(): List<Catalog> = coroutineScope {
        addons.map { a -> async { runCatching { manifest(a) }.getOrNull()?.let { a to it } } }.mapNotNull { it.await() }.flatMap { (a, m) ->
            val cs = m.optJSONArray("catalogs") ?: JSONArray()
            (0 until cs.length()).map { cs.getJSONObject(it) }.filter { c ->
                // catalogs that need an extra value (like a list of ids) can't be browsed
                val extra = c.optJSONArray("extra") ?: JSONArray()
                (0 until extra.length()).none { extra.getJSONObject(it).optBoolean("isRequired") && extra.getJSONObject(it).optString("name") != "search" } &&
                    c.optString("type") in setOf("movie", "series", "tv", "channel")
            }.map { c ->
                val extra = c.optJSONArray("extra") ?: JSONArray()
                val names = (0 until extra.length()).map { extra.getJSONObject(it) }
                val genres = names.firstOrNull { it.optString("name") == "genre" }?.optJSONArray("options")?.let { o -> (0 until o.length()).map { o.getString(it) } }.orEmpty()
                Catalog(a, c.getString("type"), c.getString("id"), c.optString("name", c.getString("id")) + " " + typeLabel(c.getString("type")), names.any { it.optString("name") == "search" }, genres)
            }
        }
    }

    fun typeLabel(t: String) = when (t) { "movie" -> "Movies"; "series" -> "Series"; "tv" -> "TV"; else -> t.replaceFirstChar { it.uppercase() } }

    suspend fun catalog(c: Catalog, search: String? = null, genre: String? = null): List<Title> = withContext(Dispatchers.IO) {
        val extra = when { search != null -> "/search=${enc(search)}"; genre != null -> "/genre=${enc(genre)}"; else -> "" }
        metas(JSONObject(get("${base(c.addon)}/catalog/${c.type}/${c.id}$extra.json")).optJSONArray("metas"))
    }

    private fun metas(a: JSONArray?): List<Title> = (0 until (a?.length() ?: 0)).map { a!!.getJSONObject(it) }.map { m ->
        val sub = listOf(m.optString("releaseInfo"), m.optString("imdbRating").takeIf { it.isNotBlank() }?.let { "\u2605 $it" }.orEmpty()).filter { it.isNotBlank() }.joinToString(" \u00b7 ")
        Title(m.getString("id"), m.optString("name"), sub, m.optString("poster").ifBlank { null }, m.optString("type"), ADDONS)
    }

    /** Searches every add-on catalog that can search, movies and series together. */
    suspend fun searchAddons(q: String): List<Title> = coroutineScope {
        catalogs().filter { it.search }.map { c -> async { runCatching { catalog(c, search = q) }.getOrDefault(emptyList()) } }
            .flatMap { it.await() }.distinctBy { it.id }
    }

    /** A series' episodes, by season (season 0 = specials, last). */
    suspend fun episodes(t: Title): List<Episode> = withContext(Dispatchers.IO) {
        val a = addons.firstOrNull { runCatching { manifest(it) }.getOrNull()?.has("meta") == true } ?: return@withContext emptyList()
        val v = JSONObject(get("${base(a)}/meta/${t.type}/${t.id}.json")).optJSONObject("meta")?.optJSONArray("videos") ?: return@withContext emptyList()
        (0 until v.length()).map { v.getJSONObject(it) }.map { e ->
            Episode(e.getString("id"), e.optInt("season"), e.optInt("episode", e.optInt("number")), e.optString("name").ifBlank { e.optString("title") })
        }.sortedWith(compareBy<Episode> { if (it.season == 0) Int.MAX_VALUE else it.season }.thenBy { it.number })
    }

    /** Streams for a title or episode id from every add-on: web streams first, then torrents (with their count). */
    suspend fun streams(t: Title, videoId: String = t.id): Pair<List<Stream>, Int> = coroutineScope {
        if (t.source == ARCHIVE) return@coroutineScope withContext(Dispatchers.IO) { archiveStreams(get("https://archive.org/metadata/${t.id}"), t.id) } to 0
        val subs = async { subtitles(t.type, videoId) }
        val torrents = java.util.concurrent.atomic.AtomicInteger()
        val found = addons.map { a ->
            async {
                runCatching {
                    val m = manifest(a)
                    if (!m.has("stream")) return@runCatching emptyList()
                    val s = JSONObject(withContext(Dispatchers.IO) { get("${base(a)}/stream/${t.type}/${Uri.encode(videoId)}.json") }).optJSONArray("streams") ?: JSONArray()
                    (0 until s.length()).map { s.getJSONObject(it) }.mapNotNull { st ->
                        val label = listOf(st.optString("name"), st.optString("title").ifBlank { st.optString("description") }).filter { it.isNotBlank() }
                            .joinToString(" \u00b7 ").replace('\n', ' ').ifBlank { m.optString("name") }
                        val url = st.optString("url")
                        when {
                            url.startsWith("http") -> Stream(label, url)
                            // a torrent: played through the torrent engine, the add-on's own trackers first
                            st.optString("infoHash").length >= 32 -> {
                                torrents.incrementAndGet()
                                val src = st.optJSONArray("sources")?.let { a -> (0 until a.length()).map { a.optString(it) } }.orEmpty()
                                Stream("\u21C4 Torrent \u00b7 $label", Torrents.magnet(st.getString("infoHash"), st.optInt("fileIdx", -1).takeIf { it >= 0 }, t.name, src))
                            }
                            else -> null
                        }
                    }
                }.getOrDefault(emptyList())
            }
        }.flatMap { it.await() }
        val sl = subs.await()
        found.sortedBy { it.url.startsWith("magnet:") }.map { Stream(it.label, it.url, sl) } to torrents.get()
    }

    private suspend fun subtitles(type: String, id: String): List<Sub> = coroutineScope {
        addons.map { a ->
            async {
                runCatching {
                    if (!manifest(a).has("subtitles")) return@runCatching emptyList()
                    val s = JSONObject(withContext(Dispatchers.IO) { get("${base(a)}/subtitles/$type/${Uri.encode(id)}.json") }).optJSONArray("subtitles") ?: JSONArray()
                    (0 until s.length()).map { s.getJSONObject(it) }.map { Sub(it.optString("lang"), it.getString("url")) }
                }.getOrDefault(emptyList())
            }
        }.flatMap { it.await() }
    }

    /** Media3 only reads SRT times with 3-digit milliseconds; the Archive's speech-to-text files use 2. */
    fun fixSrt(s: String): String = s.replace(Regex("""(\d{2}:\d{2}:\d{2}[,.])(\d{1,2})(?!\d)""")) { it.groupValues[1] + it.groupValues[2].padEnd(3, '0') }

    /** Fetches subtitles into the cache, fixed up, so the player gets files it can read. */
    suspend fun localSubs(subs: List<Sub>): List<Sub> = withContext(Dispatchers.IO) {
        subs.take(6).mapIndexedNotNull { i, s ->
            runCatching {
                val body = get(s.url)
                val vtt = body.trimStart().startsWith("WEBVTT")
                val f = java.io.File(ctx.cacheDir, "sub$i." + if (vtt) "vtt" else "srt")
                f.writeText(if (vtt) body else fixSrt(body))
                Sub(s.lang, Uri.fromFile(f).toString())
            }.getOrNull()
        }
    }

    fun langName(l: String) = when (l.lowercase()) { "asr" -> "Auto (speech)"; "" -> "Off"; else -> runCatching { Locale(l).displayLanguage }.getOrNull()?.takeIf { it.isNotBlank() && it != l } ?: l }

    /** Your subtitle language first (ISO 639-2 like "eng", as add-ons use), then English. */
    fun pickSubs(all: List<Sub>): List<Sub> {
        val mine = runCatching { Locale.getDefault().isO3Language }.getOrDefault("eng")
        return all.sortedBy { when (it.lang.lowercase()) { mine, Locale.getDefault().language -> 0; "eng", "en" -> 1; else -> 2 } }.distinctBy { it.lang }
    }

    // ---------- downloads ----------

    // shortcut: Android 8-9 need the storage permission for Movies/, which KeyPod doesn't ask for; add it if someone runs 8-9
    /** Hands the file to Android's download manager (survives leaving KeyPod), into Movies/KeyPod. */
    fun download(name: String, s: Stream): Long {
        val ext = s.url.substringBefore('?').substringAfterLast('.', "mp4").take(4).lowercase().let { if (it in setOf("mp4", "mkv", "webm", "avi", "m4v")) it else "mp4" }
        val file = name.replace(Regex("[\\\\/:*?\"<>|]"), "_").take(100) + ".$ext"
        val dm = ctx.getSystemService(DownloadManager::class.java)
        NetworkGate.blockReason(Feature.MOVIES)?.let { error(it) }
        val req = Downloading.request(s.url, name, "KeyPod")
            .setDestinationInExternalPublicDir(Environment.DIRECTORY_MOVIES, "KeyPod/$file")
            .addRequestHeader("User-Agent", Podcasts.AGENT)
        // the first subtitle goes along as a .srt next to the film, so players pick it up
        s.subtitles.firstOrNull()?.let { sub ->
            runCatching {
                dm.enqueue(Downloading.request(sub.url, file.substringBeforeLast('.') + ".srt", "KeyPod").setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE).setDestinationInExternalPublicDir(Environment.DIRECTORY_MOVIES, "KeyPod/" + file.substringBeforeLast('.') + ".srt"))
            }
        }
        return dm.enqueue(req)
    }
}
