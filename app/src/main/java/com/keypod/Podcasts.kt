package com.keypod

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import com.ctify.player.data.Track
import com.ctify.player.lyrics.LyricLine
import com.ctify.player.lyrics.Lyrics
import com.ctify.player.net.Feature
import com.ctify.player.net.NetworkGate
import com.ctify.player.net.Traffic
import com.ctify.player.youtube.Chapter
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.async
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import org.xmlpull.v1.XmlPullParser
import org.xmlpull.v1.XmlPullParserFactory
import java.io.File
import java.net.URLEncoder
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

/**
 * Podcasts: Apple's directory (or Podcast Index when a key is set) to find shows, each show's RSS
 * feed for its episodes, Podcasting 2.0 chapters and transcripts, and downloads kept in
 * Podcasts/KeyPod on the phone. Episodes play through ctify's player as plain web or file tracks.
 */
object Podcasts {
    const val PREFIX = "pod:"
    /** feeds and Podcast Index turn away vague user agents */
    const val AGENT = "KeyPod/${BuildConfig.VERSION_NAME} (Android podcast player; +https://github.com/twixxiye/keypod)"

    class Lang(val label: String, val country: String, val code: String)

    val LANGS = listOf(
        Lang("English (US)", "us", "en"), Lang("English (UK)", "gb", "en"), Lang("English (Australia)", "au", "en"),
        Lang("Espa\u00F1ol (Espa\u00F1a)", "es", "es"), Lang("Espa\u00F1ol (M\u00E9xico)", "mx", "es"), Lang("Portugu\u00EAs (Brasil)", "br", "pt"),
        Lang("Portugu\u00EAs (Portugal)", "pt", "pt"), Lang("Fran\u00E7ais", "fr", "fr"), Lang("Deutsch", "de", "de"), Lang("Italiano", "it", "it"),
        Lang("Nederlands", "nl", "nl"), Lang("Rom\u00E2n\u0103", "ro", "ro"), Lang("Polski", "pl", "pl"), Lang("\u010Ce\u0161tina", "cz", "cs"),
        Lang("Magyar", "hu", "hu"), Lang("\u0395\u03BB\u03BB\u03B7\u03BD\u03B9\u03BA\u03AC", "gr", "el"), Lang("T\u00FCrk\u00E7e", "tr", "tr"),
        Lang("\u0420\u0443\u0441\u0441\u043A\u0438\u0439", "ru", "ru"), Lang("\u0423\u043A\u0440\u0430\u0457\u043D\u0441\u044C\u043A\u0430", "ua", "uk"),
        Lang("Svenska", "se", "sv"), Lang("Norsk", "no", "no"), Lang("Dansk", "dk", "da"), Lang("Suomi", "fi", "fi"),
        Lang("\u0627\u0644\u0639\u0631\u0628\u064A\u0629", "sa", "ar"), Lang("\u05E2\u05D1\u05E8\u05D9\u05EA", "il", "he"),
        Lang("\u0939\u093F\u0928\u094D\u0926\u0940", "in", "hi"), Lang("Bahasa Indonesia", "id", "id"),
        Lang("\u65E5\u672C\u8A9E", "jp", "ja"), Lang("\uD55C\uAD6D\uC5B4", "kr", "ko"), Lang("\u4E2D\u6587 (\u53F0\u7063)", "tw", "zh"),
    )

    /** Apple's podcast categories (the same names Podcast Index uses) */
    val GENRES = listOf(
        "Arts" to 1301, "Business" to 1321, "Comedy" to 1303, "Education" to 1304, "Fiction" to 1483,
        "Government" to 1511, "Health & Fitness" to 1512, "History" to 1487, "Kids & Family" to 1305,
        "Leisure" to 1502, "Music" to 1310, "News" to 1489, "Religion & Spirituality" to 1314, "Science" to 1533,
        "Society & Culture" to 1324, "Sports" to 1545, "TV & Film" to 1309, "Technology" to 1318, "True Crime" to 1488,
    )

    class Show(val title: String, val author: String, val feedUrl: String, val image: String?)
    class Feed(val title: String, val author: String, val image: String?, val language: String?, val episodes: List<Episode>)
    class Episode(
        val title: String, val url: String, val show: String, val date: Long, val durationMs: Long, val image: String?,
        val chaptersUrl: String?, val transcriptUrl: String?, val transcriptType: String?,
    ) {
        val id get() = PREFIX + sha1(url).take(20)
    }

    private lateinit var ctx: Context
    private val prefs get() = ctx.getSharedPreferences("keypod", Context.MODE_PRIVATE)
    /** episodes seen this run, by track id, for chapters and transcripts */
    private val known = ConcurrentHashMap<String, Episode>()
    private val chapterCache = ConcurrentHashMap<String, List<Chapter>>()
    private val transcriptCache = ConcurrentHashMap<String, Lyrics>()
    /** downloads keep going when menus close */
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    /** podcast playback speed (pitch stays), separate from the music effects */
    val speed = kotlinx.coroutines.flow.MutableStateFlow(1f)

    fun init(c: Context) {
        ctx = c.applicationContext
        speed.value = prefs.getFloat("pod_speed", 1f)
        // remember where each episode was, every few seconds while it plays
        scope.launch {
            var last = 0L
            com.ctify.player.player.PlayerHub.ui.collect { u ->
                val id = u.currentTrackId
                if (!spoken(id) || Math.abs(u.positionMs - last) < 5000) return@collect
                last = u.positionMs
                // the last minute counts as finished, so it starts over next time
                val pos = if (u.durationMs > 0 && u.positionMs > u.durationMs - 60_000) 0L else u.positionMs
                val e = prefs.edit().putLong("pod_pos:$id", pos)
                if (pos == 0L && u.positionMs > 0) e.putBoolean("pod_done:$id", true)
                e.apply()
                // a book remembers its chapter too, so Continue opens the right one
                if (!isEpisode(id)) com.ctify.player.player.PlayerHub.playback.value?.track?.let { prefs.edit().putString("book_last:" + it.album, id).apply() }
            }
        }
    }

    fun setSpeed(v: Float) { speed.value = v; prefs.edit().putFloat("pod_speed", v).apply() }

    fun resumeAt(id: String?): Long = if (spoken(id)) prefs.getLong("pod_pos:$id", 0L) else 0L

    /** episodes and audiobook chapters: resume where you stopped, play at the spoken-word speed */
    fun spoken(id: String?) = isEpisode(id) || id?.startsWith(Library.BOOK) == true || id?.startsWith(Books.LV) == true

    fun lastChapter(book: String): String? = prefs.getString("book_last:$book", null)

    /** how far into an episode you got, for the list (0..1), or null when not started */
    fun played(id: String, durationMs: Long): Float? = resumeAt(id).takeIf { it > 0 && durationMs > 0 }?.let { (it.toFloat() / durationMs).coerceIn(0f, 1f) }

    fun isEpisode(id: String?) = id?.startsWith(PREFIX) == true

    var lang: Lang
        get() = LANGS.firstOrNull { it.label == prefs.getString("pod_lang", null) }
            ?: LANGS.firstOrNull { it.country.equals(Locale.getDefault().country, true) } ?: LANGS[0]
        set(v) { prefs.edit().putString("pod_lang", v.label).apply() }

    var piKey: String
        get() = prefs.getString("pi_key", "").orEmpty()
        set(v) { prefs.edit().putString("pi_key", v.trim()).apply() }
    var piSecret: String
        get() = prefs.getString("pi_secret", "").orEmpty()
        set(v) { prefs.edit().putString("pi_secret", v.trim()).apply() }
    val usesIndex get() = piKey.isNotBlank() && piSecret.isNotBlank()

    // ---------- network ----------

    private fun get(url: String, headers: Map<String, String> = emptyMap()): String {
        val b = NetworkGate.request(url, Feature.PODCASTS).header("User-Agent", AGENT)
        headers.forEach { (k, v) -> b.header(k, v) }
        return NetworkGate.client.newCall(b.build()).execute().use { r ->
            if (!r.isSuccessful) error("${r.request.url.host} answered ${r.code}")
            r.body.string()
        }
    }

    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8")

    private fun index(path: String): JSONObject {
        val now = (System.currentTimeMillis() / 1000).toString()
        return JSONObject(get("https://api.podcastindex.org/api/1.0/$path", mapOf(
            "X-Auth-Key" to piKey, "X-Auth-Date" to now, "Authorization" to sha1(piKey + piSecret + now),
        )))
    }

    private fun indexShows(a: JSONArray?): List<Show> = (0 until (a?.length() ?: 0)).mapNotNull { i ->
        val o = a!!.getJSONObject(i)
        val feed = o.optString("url").ifBlank { return@mapNotNull null }
        // Podcast Index knows each feed's language, so the language filter is exact
        val language = o.optString("language")
        if (language.isNotBlank() && !language.startsWith(lang.code, true)) return@mapNotNull null
        Show(o.optString("title"), o.optString("author").ifBlank { o.optString("ownerName") }, feed, o.optString("artwork").ifBlank { o.optString("image") }.ifBlank { null })
    }

    private fun appleShows(a: JSONArray?): List<Show> = (0 until (a?.length() ?: 0)).mapNotNull { i ->
        val o = a!!.getJSONObject(i)
        val feed = o.optString("feedUrl").ifBlank { return@mapNotNull null }
        Show(o.optString("collectionName"), o.optString("artistName"), feed, o.optString("artworkUrl600").ifBlank { null })
    }

    suspend fun search(q: String): List<Show> = withContext(Dispatchers.IO) {
        if (usesIndex) indexShows(index("search/byterm?q=${enc(q)}&max=60").optJSONArray("feeds"))
        else kotlinx.coroutines.coroutineScope {
            // Apple's directory plus fyyd's open one (over a million feeds, many Apple doesn't list)
            val apple = async { runCatching { appleShows(JSONObject(get("https://itunes.apple.com/search?media=podcast&limit=50&country=${lang.country}&term=${enc(q)}")).optJSONArray("results")) }.getOrDefault(emptyList()) }
            val open = async { runCatching { fyydShows(JSONObject(get("https://api.fyyd.de/0.2/search/podcast?term=${enc(q)}&count=40")).optJSONArray("data")) }.getOrDefault(emptyList()) }
            (apple.await() + open.await()).distinctBy { it.feedUrl.trimEnd('/').substringAfter("://").lowercase() }
        }
    }

    fun fyydShows(a: JSONArray?): List<Show> = (0 until (a?.length() ?: 0)).mapNotNull { i ->
        val o = a!!.getJSONObject(i)
        val feed = o.optString("xmlURL").ifBlank { return@mapNotNull null }
        Show(o.optString("title"), o.optString("author"), feed, o.optString("imgURL").ifBlank { null })
    }

    /** The most popular shows for the chosen language, optionally in one category. */
    suspend fun top(genre: Pair<String, Int>?): List<Show> = withContext(Dispatchers.IO) {
        if (usesIndex) {
            val cat = genre?.let { "&cat=${enc(it.first)}" }.orEmpty()
            return@withContext indexShows(index("podcasts/trending?max=60&lang=${lang.code}$cat").optJSONArray("feeds"))
        }
        val g = genre?.let { "/genre=${it.second}" }.orEmpty()
        val entries = JSONObject(get("https://itunes.apple.com/${lang.country}/rss/toppodcasts/limit=50$g/json"))
            .optJSONObject("feed")?.optJSONArray("entry") ?: return@withContext emptyList()
        val ids = (0 until entries.length()).mapNotNull { entries.getJSONObject(it).optJSONObject("id")?.optJSONObject("attributes")?.optString("im:id") }
        // the chart has no feed addresses; one lookup fetches them all, kept in chart order
        val res = JSONObject(get("https://itunes.apple.com/lookup?country=${lang.country}&id=${ids.joinToString(",")}")).optJSONArray("results")
        val byId = HashMap<String, Show>()
        for (i in 0 until (res?.length() ?: 0)) {
            val o = res!!.getJSONObject(i)
            appleShows(JSONArray().put(o)).firstOrNull()?.let { byId[o.optString("collectionId")] = it }
        }
        ids.mapNotNull { byId[it] }
    }

    // ---------- feeds ----------

    suspend fun feed(url: String): Feed = withContext(Dispatchers.IO) { parseFeed(get(url)).also { f -> f.episodes.forEach { known[it.id] = it } } }

    private val dateFormats = listOf("EEE, dd MMM yyyy HH:mm:ss Z", "EEE, dd MMM yyyy HH:mm Z", "dd MMM yyyy HH:mm:ss Z", "EEE, dd MMM yyyy HH:mm:ss zzz")
    private fun date(s: String): Long {
        for (f in dateFormats) runCatching { return SimpleDateFormat(f, Locale.US).parse(s.trim())!!.time }
        return 0L
    }

    /** RSS with iTunes and Podcasting 2.0 tags; namespaces off, so tags keep their prefixes. */
    fun parseFeed(xml: String): Feed {
        val p = XmlPullParserFactory.newInstance().apply { isNamespaceAware = false }.newPullParser()
        p.setInput(xml.reader())
        var title = ""; var author = ""; var image: String? = null; var language: String? = null
        val eps = ArrayList<Episode>()
        var inItem = false
        var it = HashMap<String, String>()
        var inImage = false
        while (true) {
            val ev = p.next()
            if (ev == XmlPullParser.END_DOCUMENT) break
            if (ev == XmlPullParser.START_TAG) {
                when (val n = p.name) {
                    "item" -> { inItem = true; it = HashMap() }
                    "image" -> inImage = true
                    "enclosure" -> if (inItem) { it["url"] = p.getAttributeValue(null, "url").orEmpty() }
                    "itunes:image" -> p.getAttributeValue(null, "href")?.let { h -> if (inItem) it["image"] = h else if (image == null) image = h }
                    "podcast:chapters" -> if (inItem) it["chapters"] = p.getAttributeValue(null, "url").orEmpty()
                    "podcast:transcript" -> if (inItem) {
                        // the first timed transcript wins (captions), else any
                        val type = p.getAttributeValue(null, "type").orEmpty()
                        val timed = type.contains("srt") || type.contains("vtt") || type.contains("json")
                        if (it["transcript"] == null || timed && it["ttype"]?.let { t -> t.contains("srt") || t.contains("vtt") || t.contains("json") } != true) {
                            it["transcript"] = p.getAttributeValue(null, "url").orEmpty(); it["ttype"] = type
                        }
                    }
                    "title", "itunes:author", "pubDate", "itunes:duration", "language", "url" -> {
                        val text = runCatching { p.nextText() }.getOrDefault("").trim()
                        when {
                            n == "title" && inItem -> it["title"] = text
                            n == "title" && !inImage && title.isEmpty() -> title = text
                            n == "itunes:author" && !inItem -> author = text
                            n == "pubDate" && inItem -> it["date"] = text
                            n == "itunes:duration" && inItem -> it["duration"] = text
                            n == "language" -> language = text
                            n == "url" && inImage && image == null -> image = text
                        }
                    }
                }
            } else if (ev == XmlPullParser.END_TAG) {
                when (p.name) {
                    "image" -> inImage = false
                    "item" -> {
                        inItem = false
                        val url = it["url"].orEmpty()
                        if (url.isNotBlank()) eps += Episode(
                            it["title"].orEmpty(), url, title, date(it["date"].orEmpty()), durationMs(it["duration"].orEmpty()),
                            it["image"], it["chapters"]?.ifBlank { null }, it["transcript"]?.ifBlank { null }, it["ttype"],
                        )
                    }
                }
            }
        }
        return Feed(title, author, image, language, eps)
    }

    // ---------- playing ----------

    fun track(e: Episode, cover: String? = null): Track {
        known[e.id] = e
        val local = downloads().optJSONObject(e.id)?.let { fileOf(e.id, it) }
        return Track(e.id, e.title, e.show, dateLabel(e.date), local ?: e.url, e.image ?: cover, e.durationMs, isDemo = false)
    }

    fun dateLabel(t: Long) = if (t <= 0) "" else SimpleDateFormat("d MMM yyyy", Locale.getDefault()).format(t)

    fun episodeOf(id: String): Episode? = known[id] ?: downloads().optJSONObject(id)?.let { o ->
        Episode(o.optString("title"), o.optString("url"), o.optString("show"), o.optLong("date"), o.optLong("durationMs"),
            o.optString("image").ifBlank { null }, o.optString("chapters").ifBlank { null }, o.optString("transcript").ifBlank { null }, o.optString("ttype").ifBlank { null })
    }

    fun cachedChapters(id: String): List<Chapter>? = chapterCache[id]

    suspend fun chapters(id: String): List<Chapter> = chapterCache[id] ?: withContext(Dispatchers.IO) {
        val url = episodeOf(id)?.chaptersUrl
        val list = if (url == null) emptyList() else runCatching { parseChapters(get(url)) }.getOrDefault(emptyList())
        list.also { chapterCache[id] = it }
    }

    fun cachedTranscript(id: String): Lyrics? = transcriptCache[id]

    suspend fun transcript(id: String): Lyrics = transcriptCache[id] ?: withContext(Dispatchers.IO) {
        val e = episodeOf(id)
        val l = if (e?.transcriptUrl == null) Lyrics.NONE else runCatching { parseTranscript(get(e.transcriptUrl), e.transcriptType.orEmpty()) }.getOrDefault(Lyrics.NONE)
        l.also { transcriptCache[id] = it }
    }

    // ---------- subscriptions ----------

    private fun subsJson(): JSONArray = runCatching { JSONArray(prefs.getString("pod_subs", "[]")) }.getOrDefault(JSONArray())

    fun subscriptions(): List<Show> = (0 until subsJson().length()).map { i ->
        subsJson().getJSONObject(i).let { Show(it.optString("title"), it.optString("author"), it.optString("feed"), it.optString("image").ifBlank { null }) }
    }

    fun isSubscribed(feed: String) = subscriptions().any { it.feedUrl == feed }

    /** Subscribes or unsubscribes; true when now subscribed. */
    fun toggleSubscription(s: Show): Boolean {
        val list = subscriptions().toMutableList()
        val on = list.none { it.feedUrl == s.feedUrl }
        if (on) list.add(0, s) else list.removeAll { it.feedUrl == s.feedUrl }
        val a = JSONArray()
        list.forEach { a.put(JSONObject().put("title", it.title).put("author", it.author).put("feed", it.feedUrl).put("image", it.image.orEmpty())) }
        prefs.edit().putString("pod_subs", a.toString()).apply()
        return on
    }

    /** The newest episodes of every subscription, newest first. */
    suspend fun newEpisodes(): List<Pair<Episode, String?>> = kotlinx.coroutines.coroutineScope {
        subscriptions().map { s -> async { runCatching { feed(s.feedUrl).let { f -> f.episodes.take(5).map { it to (f.image ?: s.image) } } }.getOrDefault(emptyList()) } }
            .flatMap { it.await() }.sortedByDescending { it.first.date }.take(60)
    }

    fun recentSearches(): List<String> = prefs.getString("pod_searches", "").orEmpty().split('\n').filter { it.isNotBlank() }

    fun rememberSearch(q: String) {
        val list = (listOf(q.trim()) + recentSearches().filter { !it.equals(q.trim(), true) }).take(15)
        prefs.edit().putString("pod_searches", list.joinToString("\n")).apply()
    }

    fun clearSearches() = prefs.edit().remove("pod_searches").apply()

    fun markUnplayed(id: String) = prefs.edit().remove("pod_pos:$id").remove("pod_done:$id").apply()
    /** started or finished at some point: no blue "new" dot */
    fun heard(id: String) = prefs.contains("pod_pos:$id") || prefs.getBoolean("pod_done:$id", false)

    // ---------- downloads (Podcasts/KeyPod) ----------

    private fun downloads(): JSONObject = runCatching { JSONObject(prefs.getString("pod_downloads", "{}")!!) }.getOrDefault(JSONObject())

    fun isDownloaded(e: Episode) = downloads().has(e.id)

    private val dm get() = ctx.getSystemService(android.app.DownloadManager::class.java)

    /** The file once Android's downloader has finished it, else null (still waiting or downloading). */
    private fun fileOf(id: String, o: JSONObject): String? {
        o.optString("uri").takeIf { it.isNotBlank() }?.let { return it }
        val dmId = o.optLong("dm", -1L).takeIf { it >= 0 } ?: return null
        if (Downloading.status(ctx, dmId)?.first != android.app.DownloadManager.STATUS_SUCCESSFUL) return null
        val uri = dm.getUriForDownloadedFile(dmId)?.toString() ?: return null
        val d = downloads(); d.optJSONObject(id)?.put("uri", uri); prefs.edit().putString("pod_downloads", d.toString()).apply()
        return uri
    }

    /** "Waiting for Wi-Fi", "40%", or null when it's saved. */
    fun downloadState(id: String): String? {
        val o = downloads().optJSONObject(id) ?: return null
        if (fileOf(id, o) != null) return null
        return Downloading.label(ctx, o.optLong("dm", -1L))
    }

    /** Downloaded episodes (and ones on their way), newest first. */
    fun downloaded(): List<Track> {
        val d = downloads()
        return d.keys().asSequence().map { k -> k to d.getJSONObject(k) }.sortedByDescending { it.second.optLong("at") }.map { (id, o) ->
            Track(id, o.optString("title"), o.optString("show"), dateLabel(o.optLong("date")), fileOf(id, o) ?: o.optString("url"), o.optString("image").ifBlank { null }, o.optLong("durationMs"), isDemo = false)
                .also { t -> episodeOf(t.id)?.let { known[t.id] = it } }
        }.toList()
    }

    /**
     * Hands the episode to Android's downloader, into Podcasts/KeyPod: it waits for Wi-Fi when
     * downloads are Wi-Fi only, pauses if the phone drops to mobile data, and carries on after KeyPod closes.
     */
    fun download(e: Episode) {
        NetworkGate.blockReason(Feature.PODCASTS)?.let { error(it) }
        val ext = e.url.substringBefore('?').substringAfterLast('.', "mp3").take(4).lowercase().let { if (it.all(Char::isLetterOrDigit) && it.isNotBlank()) it else "mp3" }
        val name = (e.show.take(40) + " - " + e.title.take(80)).replace(Regex("[\\\\/:*?\"<>|]"), "_") + ".$ext"
        val req = Downloading.request(e.url, e.title, e.show).addRequestHeader("User-Agent", AGENT)
        // shortcut: Android 8-9 keep episodes in KeyPod's own folder (Podcasts/ needs the storage permission there)
        if (Build.VERSION.SDK_INT >= 29) req.setDestinationInExternalPublicDir(android.os.Environment.DIRECTORY_PODCASTS, "KeyPod/$name")
        else req.setDestinationInExternalFilesDir(ctx, android.os.Environment.DIRECTORY_PODCASTS, name)
        val id = dm.enqueue(req)
        val d = downloads()
        d.put(e.id, JSONObject().put("dm", id).put("title", e.title).put("show", e.show).put("url", e.url)
            .put("date", e.date).put("durationMs", e.durationMs).put("image", e.image.orEmpty()).put("chapters", e.chaptersUrl.orEmpty())
            .put("transcript", e.transcriptUrl.orEmpty()).put("ttype", e.transcriptType.orEmpty()).put("at", System.currentTimeMillis()))
        prefs.edit().putString("pod_downloads", d.toString()).apply()
    }

    fun delete(id: String) {
        val d = downloads()
        val o = d.optJSONObject(id) ?: return
        val dmId = o.optLong("dm", -1L)
        // the downloader removes its own file; older downloads were saved by KeyPod itself
        if (dmId >= 0) runCatching { dm.remove(dmId) }
        else runCatching { Uri.parse(o.optString("uri")).let { u -> if (u.scheme == "file") File(u.path!!).delete() else ctx.contentResolver.delete(u, null, null) } }
        d.remove(id)
        prefs.edit().putString("pod_downloads", d.toString()).apply()
    }

    // ---------- pure parsers (unit-tested) ----------

    fun sha1(s: String): String = MessageDigest.getInstance("SHA-1").digest(s.toByteArray()).joinToString("") { "%02x".format(it) }

    /** itunes:duration: "1:02:03", "62:03" or plain seconds. */
    fun durationMs(s: String): Long {
        val parts = s.trim().split(':').mapNotNull { it.trim().toDoubleOrNull() }
        if (parts.isEmpty()) return 0L
        return (parts.fold(0.0) { acc, v -> acc * 60 + v } * 1000).toLong()
    }

    /** Podcasting 2.0 chapters JSON; chapters marked toc=false are only pictures, not jump points. */
    fun parseChapters(json: String): List<Chapter> {
        val a = JSONObject(json).optJSONArray("chapters") ?: return emptyList()
        return (0 until a.length()).map { a.getJSONObject(it) }.filter { it.optBoolean("toc", true) && it.optString("title").isNotBlank() }
            .map { Chapter(it.getString("title"), (it.optDouble("startTime", 0.0) * 1000).toLong()) }.sortedBy { it.startMs }
    }

    private fun stamp(s: String): Long? {
        val m = Regex("""(?:(\d+):)?(\d{1,2}):(\d{2})[.,](\d{1,3})""").find(s.trim()) ?: return null
        val (h, mi, se, ms) = m.destructured
        return ((h.ifEmpty { "0" }.toLong() * 60 + mi.toLong()) * 60 + se.toLong()) * 1000 + ms.padEnd(3, '0').toLong()
    }

    /** SRT, WebVTT or Podcast Index JSON into timed lines; anything else becomes plain text. */
    fun parseTranscript(body: String, type: String): Lyrics {
        if (type.contains("json") || body.trimStart().startsWith("{")) {
            val segs = JSONObject(body).optJSONArray("segments") ?: return Lyrics.NONE
            val lines = ArrayList<LyricLine>()
            // segments are often single words: join them into lines of a sentence or so
            var start = -1L; val sb = StringBuilder()
            for (i in 0 until segs.length()) {
                val o = segs.getJSONObject(i)
                val t = (o.optDouble("startTime", 0.0) * 1000).toLong()
                if (start < 0) start = t
                if (sb.isNotEmpty()) sb.append(' ')
                sb.append(o.optString("body").trim())
                if (sb.length > 60 || sb.endsWith(".") || sb.endsWith("?") || sb.endsWith("!")) { lines += LyricLine(start, sb.toString()); sb.setLength(0); start = -1 }
            }
            if (sb.isNotEmpty()) lines += LyricLine(maxOf(0, start), sb.toString())
            return Lyrics(lines.ifEmpty { null }, null)
        }
        if (type.contains("srt") || type.contains("vtt") || body.contains("-->")) {
            val lines = ArrayList<LyricLine>()
            for (block in body.replace("\r", "").split(Regex("\n\\s*\n"))) {
                val rows = block.lines().filter { it.isNotBlank() }
                val ti = rows.indexOfFirst { it.contains("-->") }
                if (ti < 0) continue
                val t = stamp(rows[ti].substringBefore("-->")) ?: continue
                // speaker tags and cue styling aren't shown
                val text = rows.drop(ti + 1).joinToString(" ").replace(Regex("<[^>]+>"), "").trim()
                if (text.isNotEmpty()) lines += LyricLine(t, text)
            }
            return Lyrics(lines.ifEmpty { null }, null)
        }
        val plain = body.replace(Regex("<[^>]+>"), " ").replace(Regex("[ \t]+"), " ").trim()
        return Lyrics(null, plain.ifBlank { null })
    }
}
