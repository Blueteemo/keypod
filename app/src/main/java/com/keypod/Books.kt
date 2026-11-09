package com.keypod

import android.content.Context
import android.os.Build
import com.ctify.player.data.Track
import com.ctify.player.net.Feature
import com.ctify.player.net.NetworkGate
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import org.xmlpull.v1.XmlPullParser
import org.xmlpull.v1.XmlPullParserFactory
import java.io.File
import java.io.InputStream
import java.net.URI
import java.net.URLEncoder
import java.util.zip.ZipInputStream

/**
 * Books: LibriVox audiobooks (through the Internet Archive, where LibriVox keeps them), and ebooks
 * from OPDS catalogs (Project Gutenberg built in, more can be added by address) read on the iPod screen.
 */
object Books {
    const val LV = "lv_"
    private lateinit var ctx: Context
    private val prefs get() = ctx.getSharedPreferences("keypod", Context.MODE_PRIVATE)

    fun init(c: Context) { ctx = c.applicationContext }

    private fun get(url: String): String =
        NetworkGate.client.newCall(NetworkGate.request(url, Feature.BOOKS).header("User-Agent", Podcasts.AGENT).build()).execute().use { r ->
            if (!r.isSuccessful) error("The library answered ${r.code}")
            r.body!!.string()
        }

    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8")

    // ---------- LibriVox ----------

    data class AudioBook(val id: String, val title: String, val author: String, val downloads: Long) {
        val cover get() = "https://archive.org/services/img/$id"
    }

    val GENRES = listOf("Fiction", "Mystery", "Science Fiction", "Fantasy", "Adventure", "Horror", "Romance", "Poetry",
        "Children", "History", "Biography", "Philosophy", "Religion", "Humor", "Short Stories", "Plays")

    /** the Archive tags LibriVox books with ISO 639-2 codes (both spellings occur) */
    private val CODES = mapOf("English" to "eng", "German" to "ger OR deu", "French" to "fre OR fra", "Spanish" to "spa", "Italian" to "ita",
        "Dutch" to "dut OR nld", "Portuguese" to "por", "Russian" to "rus", "Chinese" to "chi OR zho", "Japanese" to "jpn", "Polish" to "pol", "Finnish" to "fin")
    val LANGS = CODES.keys.toList()

    var lang: String
        get() = prefs.getString("lv_lang", "English")!!
        set(v) { prefs.edit().putString("lv_lang", v).apply() }

    /** most listened first; [text] searches titles and authors, [genre] the subject */
    suspend fun audiobooks(text: String? = null, genre: String? = null, rows: Int = 60, collection: String = "librivoxaudio"): List<AudioBook> = withContext(Dispatchers.IO) {
        val q = buildString {
            append("collection:$collection AND mediatype:audio")
            if (collection == "librivoxaudio") append(" AND language:(${CODES[lang] ?: "eng"} OR ${lang.lowercase()})")
            text?.let { val t = it.replace(Regex("[():\"]"), " "); append(" AND (title:($t) OR creator:($t))") }
            genre?.let { append(" AND subject:(\"${it.lowercase()}\")") }
        }
        val url = "https://archive.org/advancedsearch.php?q=${enc(q)}&fl[]=identifier&fl[]=title&fl[]=creator&fl[]=downloads&sort[]=downloads+desc&rows=$rows&output=json"
        parseAudiobooks(get(url))
    }

    fun parseAudiobooks(json: String, nobody: String = "LibriVox"): List<AudioBook> {
        val docs = JSONObject(json).getJSONObject("response").getJSONArray("docs")
        return (0 until docs.length()).map { docs.getJSONObject(it) }.map { d ->
            val creator = d.opt("creator").let { if (it is JSONArray) it.optString(0) else it?.toString() }.orEmpty()
            AudioBook(d.getString("identifier"), d.optString("title"), creator.ifBlank { nobody }, d.optLong("downloads"))
        }
    }

    /** the book's sections as tracks (64 kbps mp3, small enough for mobile data) */
    suspend fun chapters(b: AudioBook): List<Track> = withContext(Dispatchers.IO) { parseChapters(b, get("https://archive.org/metadata/${b.id}")) }

    /** an item's audio files as tracks, in the first of the [prefer]red formats it has (else any mp3) */
    fun parseChapters(b: AudioBook, json: String, prefix: String = LV, prefer: List<String> = listOf("64Kbps MP3")): List<Track> {
        val files = JSONObject(json).getJSONArray("files")
        val all = (0 until files.length()).map { files.getJSONObject(it) }
        val mp3 = prefer.firstNotNullOfOrNull { p -> all.filter { it.optString("format") == p }.takeIf { it.isNotEmpty() } }
            ?: all.filter { it.optString("name").endsWith(".mp3") }
        return mp3.sortedBy { it.optString("name") }.map { f ->
            val name = f.getString("name")
            Track(
                id = prefix + b.id + "/" + name,
                title = f.optString("title").ifBlank { name.substringBeforeLast('.') },
                artist = b.author,
                album = b.title,
                uri = "https://archive.org/download/${b.id}/" + name.split('/').joinToString("/") { enc(it).replace("+", "%20") },
                coverUri = b.cover,
                durationMs = lengthMs(f.optString("length")),
                isDemo = false,
            )
        }
    }

    /** "65:06", "1:02:03" or seconds "3906.7" */
    fun lengthMs(s: String): Long {
        if (s.isBlank()) return 0
        if (':' !in s) return ((s.toDoubleOrNull() ?: 0.0) * 1000).toLong()
        return s.split(':').fold(0L) { acc, p -> acc * 60 + (p.toDoubleOrNull()?.toLong() ?: 0) } * 1000
    }

    /** Saves every chapter to Audiobooks/LibriVox/<book>/, where Audiobooks finds them, waiting for Wi-Fi if asked. */
    fun download(b: AudioBook, chapters: List<Track>) {
        NetworkGate.blockReason(Feature.BOOKS)?.let { error(it) }
        val dm = ctx.getSystemService(android.app.DownloadManager::class.java)
        val dir = safe(b.title).take(60)
        chapters.forEachIndexed { i, t ->
            val name = "%02d - %s.mp3".format(i + 1, safe(t.title).take(60))
            val req = Downloading.request(t.uri, t.title, b.title).addRequestHeader("User-Agent", Podcasts.AGENT)
            // shortcut: Android 8-9 keep books in KeyPod's own folder, which the media index doesn't read
            if (Build.VERSION.SDK_INT >= 29) req.setDestinationInExternalPublicDir(android.os.Environment.DIRECTORY_AUDIOBOOKS, "LibriVox/$dir/$name")
            else req.setDestinationInExternalFilesDir(ctx, "Audiobooks", "LibriVox/$dir/$name")
            dm.enqueue(req)
        }
    }

    private fun safe(s: String) = s.replace(Regex("[\\\\/:*?\"<>|]"), "_").trim()

    // ---------- OPDS catalogs ----------

    data class Library(val name: String, val url: String)

    val BUILT_IN = listOf(Library("Project Gutenberg", "https://www.gutenberg.org/ebooks.opds/"))

    fun libraries(): List<Library> = BUILT_IN + runCatching {
        val a = JSONArray(prefs.getString("opds_libs", "[]"))
        (0 until a.length()).map { a.getJSONObject(it).let { o -> Library(o.getString("name"), o.getString("url")) } }
    }.getOrDefault(emptyList())

    fun addLibrary(url: String, name: String) {
        val a = JSONArray(prefs.getString("opds_libs", "[]"))
        a.put(JSONObject().put("name", name).put("url", url))
        prefs.edit().putString("opds_libs", a.toString()).apply()
    }

    fun removeLibrary(url: String) {
        val a = JSONArray(prefs.getString("opds_libs", "[]"))
        val keep = JSONArray(); for (i in 0 until a.length()) if (a.getJSONObject(i).getString("url") != url) keep.put(a.getJSONObject(i))
        prefs.edit().putString("opds_libs", keep.toString()).apply()
    }

    /** One file a book can be had as. */
    data class Get(val url: String, val type: String, val title: String?)

    /** A catalog row: a folder (another feed) or a book with files to get. */
    data class Entry(val title: String, val author: String?, val summary: String?, val feed: String?, val gets: List<Get>, val cover: String?) {
        /** the file KeyPod reads best: epub without images, any epub, plain text, then anything */
        val best: Get? get() = gets.sortedBy { g ->
            when {
                g.type.startsWith("application/epub") && g.title?.contains("no images", true) == true -> 0
                g.type.startsWith("application/epub") -> 1
                g.type.startsWith("text/plain") -> 2
                g.type.startsWith("audio/") -> 3
                else -> 4
            }
        }.firstOrNull()
    }

    data class Feed(val title: String, val entries: List<Entry>, val next: String?, val search: String?, val searchIsDescription: Boolean)

    suspend fun feed(url: String): Feed = withContext(Dispatchers.IO) { parseFeed(get(url), url) }

    /** a search address for [f] with the text filled in, reading an OpenSearch description when needed */
    suspend fun searchUrl(f: Feed, text: String): String? = withContext(Dispatchers.IO) {
        val s = f.search ?: return@withContext null
        val template = if (!f.searchIsDescription) s else Regex("<Url[^>]*type=\"application/atom\\+xml[^\"]*\"[^>]*template=\"([^\"]+)\"", RegexOption.IGNORE_CASE)
            .find(get(s))?.groupValues?.get(1)?.replace("&amp;", "&") ?: return@withContext null
        resolve(s, template.replace("{searchTerms}", enc(text)).replace(Regex("\\{[^}]*\\?\\}"), ""))
    }

    fun resolve(base: String, href: String): String = runCatching { URI(base).resolve(href.trim()).toString() }.getOrDefault(href)

    /** OPDS 1.x (Atom) feed */
    fun parseFeed(xml: String, base: String): Feed {
        val p = XmlPullParserFactory.newInstance().apply { isNamespaceAware = true }.newPullParser()
        p.setInput(xml.reader())
        var feedTitle = ""; var next: String? = null; var search: String? = null; var searchDesc = false
        val entries = ArrayList<Entry>()
        var inEntry = false; var inAuthor = false
        var title = ""; var author: String? = null; var summary: String? = null; var feed: String? = null; var cover: String? = null
        val gets = ArrayList<Get>()
        var depth = 0
        while (p.next() != XmlPullParser.END_DOCUMENT) {
            when (p.eventType) {
                XmlPullParser.START_TAG -> {
                    depth++
                    when (p.name) {
                        "entry" -> { inEntry = true; title = ""; author = null; summary = null; feed = null; cover = null; gets.clear() }
                        "author" -> inAuthor = true
                        "title" -> { val t = textOf(p); depth--; if (inEntry) title = t else if (feedTitle.isEmpty()) feedTitle = t }
                        "name" -> { val t = textOf(p); depth--; if (inEntry && inAuthor && author == null) author = t }
                        "summary", "content" -> { val t = textOf(p); depth--; if (inEntry && summary == null && t.isNotEmpty()) summary = t.replace(Regex("<[^>]+>"), " ").trim() }
                        "link" -> {
                            val rel = p.getAttributeValue(null, "rel").orEmpty()
                            val type = p.getAttributeValue(null, "type").orEmpty()
                            val href = p.getAttributeValue(null, "href")?.let { resolve(base, it) } ?: continue
                            if (inEntry) when {
                                rel.startsWith("http://opds-spec.org/acquisition") -> gets += Get(href, type, p.getAttributeValue(null, "title"))
                                rel == "http://opds-spec.org/image/thumbnail" && !href.startsWith("data:") -> cover = href
                                rel == "http://opds-spec.org/image" && cover == null && !href.startsWith("data:") -> cover = href
                                type.contains("atom+xml") && (rel == "subsection" || rel.isEmpty() || rel == "alternate" && feed == null || rel == "http://opds-spec.org/sort/popular") -> if (feed == null || rel == "subsection") feed = href
                            } else when {
                                rel == "next" -> next = href
                                rel == "search" && type.contains("opensearchdescription") -> { search = href; searchDesc = true }
                                rel == "search" && type.contains("atom") && search == null -> { search = href; searchDesc = false }
                            }
                        }
                    }
                }
                XmlPullParser.END_TAG -> {
                    depth--
                    when (p.name) {
                        "author" -> inAuthor = false
                        "entry" -> { inEntry = false; entries += Entry(title, author, summary, feed, gets.toList(), cover) }
                    }
                }
            }
        }
        return Feed(feedTitle, entries, next, search, searchDesc)
    }

    /** the text inside the current tag, also when it holds XHTML (Gutenberg's book pages do) */
    private fun textOf(p: XmlPullParser): String {
        val sb = StringBuilder(); var d = 1
        while (d > 0) when (p.next()) {
            XmlPullParser.START_TAG -> { d++; if (p.name == "p" || p.name == "br") sb.append(' ') }
            XmlPullParser.END_TAG -> d--
            XmlPullParser.TEXT -> sb.append(p.text)
            XmlPullParser.END_DOCUMENT -> d = 0
        }
        return sb.toString().replace(Regex("\\s+"), " ").trim()
    }

    // ---------- ebooks on the phone ----------

    data class Saved(val id: String, val title: String, val author: String?, val cover: String?) {
        val file get() = File(File(ctx.filesDir, "books"), "$id.txt")
    }

    fun saved(): List<Saved> = runCatching {
        val a = JSONArray(prefs.getString("ebooks", "[]"))
        (0 until a.length()).map { a.getJSONObject(it) }.map { Saved(it.getString("id"), it.getString("title"), it.optString("author").ifBlank { null }, it.optString("cover").ifBlank { null }) }
    }.getOrDefault(emptyList()).filter { it.file.exists() }

    /** Gets the book, turns it into plain text and keeps it; returns it, ready to read. */
    suspend fun keep(e: Entry, g: Get): Saved = withContext(Dispatchers.IO) {
        NetworkGate.blockReason(Feature.BOOKS, com.ctify.player.net.Traffic.DOWNLOAD)?.let { error(it) }
        val id = Podcasts.sha1(g.url).take(16)
        val s = Saved(id, e.title, e.author, e.cover)
        val text = NetworkGate.client.newCall(NetworkGate.request(g.url, Feature.BOOKS, com.ctify.player.net.Traffic.DOWNLOAD).header("User-Agent", Podcasts.AGENT).build()).execute().use { r ->
            if (!r.isSuccessful) error("The library answered ${r.code}")
            val type = r.header("Content-Type").orEmpty()
            val stream = r.body!!.byteStream()
            when {
                g.type.startsWith("application/epub") || type.contains("epub") -> epubText(stream)
                g.type.startsWith("text/") || type.startsWith("text/") -> gutenbergBody(stream.bufferedReader().readText())
                else -> error("KeyPod reads EPUB and text books")
            }
        }
        s.file.parentFile?.mkdirs(); s.file.writeText(text)
        val a = JSONArray(prefs.getString("ebooks", "[]"))
        val keep = JSONArray(); for (i in 0 until a.length()) if (a.getJSONObject(i).getString("id") != id) keep.put(a.getJSONObject(i))
        keep.put(JSONObject().put("id", id).put("title", e.title).put("author", e.author.orEmpty()).put("cover", e.cover.orEmpty()))
        prefs.edit().putString("ebooks", keep.toString()).apply()
        s
    }

    fun delete(s: Saved) {
        s.file.delete()
        val a = JSONArray(prefs.getString("ebooks", "[]"))
        val keep = JSONArray(); for (i in 0 until a.length()) if (a.getJSONObject(i).getString("id") != s.id) keep.put(a.getJSONObject(i))
        prefs.edit().putString("ebooks", keep.toString()).remove("read_at:${s.id}").apply()
    }

    fun readAt(id: String) = prefs.getInt("read_at:$id", 0)
    fun setReadAt(id: String, line: Int) = prefs.edit().putInt("read_at:$id", line).apply()

    /** Gutenberg's licence header and footer are cut off */
    fun gutenbergBody(t: String): String {
        val start = Regex("\\*\\*\\* ?START OF (THE|THIS) PROJECT GUTENBERG[^\\n]*\\n").find(t)?.range?.last?.plus(1) ?: 0
        val end = Regex("\\*\\*\\* ?END OF (THE|THIS) PROJECT GUTENBERG").find(t, start)?.range?.first ?: t.length
        return t.substring(start, end).replace("\r\n", "\n").trim()
    }

    /** An EPUB's chapters in reading order, as paragraphs of plain text. */
    fun epubText(input: InputStream): String {
        val files = HashMap<String, ByteArray>()
        ZipInputStream(input).use { z -> while (true) { val e = z.nextEntry ?: break; if (!e.isDirectory) files[e.name] = z.readBytes() } }
        val container = files["META-INF/container.xml"]?.toString(Charsets.UTF_8).orEmpty()
        val opfPath = Regex("full-path=\"([^\"]+)\"").find(container)?.groupValues?.get(1)
        val opf = opfPath?.let { files[it]?.toString(Charsets.UTF_8) }.orEmpty()
        val dir = opfPath?.substringBeforeLast('/', "")?.let { if (it.isEmpty()) "" else "$it/" }.orEmpty()
        val manifest = Regex("<item\\b[^>]*>").findAll(opf).associate { m ->
            val tag = m.value
            (Regex("id=\"([^\"]+)\"").find(tag)?.groupValues?.get(1) ?: "") to (Regex("href=\"([^\"]+)\"").find(tag)?.groupValues?.get(1) ?: "")
        }
        val order = Regex("<itemref\\b[^>]*idref=\"([^\"]+)\"").findAll(opf).mapNotNull { manifest[it.groupValues[1]] }.map { dir + java.net.URLDecoder.decode(it, "UTF-8") }.toList()
            .ifEmpty { files.keys.filter { it.endsWith("html") || it.endsWith("htm") }.sorted() }
        return order.mapNotNull { files[it]?.toString(Charsets.UTF_8) }.joinToString("\n\n") { htmlText(it) }
            .let(::gutenbergBody).replace(Regex("\\n{3,}"), "\n\n").trim()
    }

    fun htmlText(h: String): String = h
        .replace(Regex("(?s)<head.*?</head>"), "")
        .replace(Regex("(?i)<(br|/p|/div|/h\\d|/li|/tr)[^>]*>"), "\n")
        .replace(Regex("<[^>]+>"), "")
        .replace("&nbsp;", " ").replace("&amp;", "&").replace("&lt;", "<").replace("&gt;", ">").replace("&quot;", "\"").replace("&#39;", "'").replace("&rsquo;", "\u2019").replace("&lsquo;", "\u2018").replace("&ldquo;", "\u201C").replace("&rdquo;", "\u201D").replace("&mdash;", "\u2014")
        .replace(Regex("&#(\\d+);")) { it.groupValues[1].toIntOrNull()?.let { c -> String(Character.toChars(c)) } ?: "" }
        .lines().joinToString("\n") { it.trim() }
        .replace(Regex("\\n{3,}"), "\n\n").trim()
}
