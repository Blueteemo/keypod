package com.keypod

import android.content.Context
import android.os.Build
import android.os.Environment
import com.ctify.player.data.Track
import com.ctify.player.net.Feature
import com.ctify.player.net.NetworkGate
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.URLEncoder

/**
 * Music that plays straight from a file on the web, no YouTube: Audius (artists' own uploads, full
 * length, sometimes their original lossless file) and the Internet Archive's music (live concerts with
 * the band's permission, netlabels, 78s; often FLAC). Downloads take the best file each one offers.
 */
object Direct {
    const val AUDIUS = "au_"
    const val ARCHIVE = "ia_"
    private lateinit var ctx: Context
    fun init(c: Context) { ctx = c.applicationContext }

    /** track id to the best file to save (the original upload, FLAC) when it's better than the streamed one */
    private val best = java.util.concurrent.ConcurrentHashMap<String, String>()

    fun isDirect(t: Track) = t.id.startsWith(AUDIUS) || t.id.startsWith(ARCHIVE)

    private suspend fun get(url: String): String = withContext(Dispatchers.IO) {
        NetworkGate.client.newCall(NetworkGate.request(url, Feature.YOUTUBE).build()).execute().use { r ->
            if (!r.isSuccessful) error("Answered ${r.code}"); r.body.string()
        }
    }
    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8")

    // ---------- Audius ----------

    private var host: String? = null
    private suspend fun audius(): String = host ?: JSONObject(get("https://api.audius.co")).getJSONArray("data").getString(0).also { host = it }

    suspend fun audiusSearch(q: String, page: Int = 1): List<Track> {
        val h = audius()
        return parseAudius(get("$h/v1/tracks/search?query=${enc(q)}&limit=25&offset=${(page - 1) * 25}&app_name=KeyPod"), h)
    }
    suspend fun audiusTrending(genre: String? = null, page: Int = 1): List<Track> {
        val h = audius()
        return parseAudius(get("$h/v1/tracks/trending?limit=25&offset=${(page - 1) * 25}&app_name=KeyPod" + (genre?.let { "&genre=" + enc(it) } ?: "")), h)
    }

    internal fun parseAudius(json: String, h: String): List<Track> {
        val a = JSONObject(json).optJSONArray("data") ?: return emptyList()
        return (0 until a.length()).map { a.getJSONObject(it) }.filter { it.optBoolean("is_streamable", true) }.map { o ->
            val id = o.getString("id")
            val art = o.optJSONObject("artwork")?.let { it.optString("1000x1000").ifBlank { it.optString("480x480") } }?.ifBlank { null }
            if (o.optBoolean("is_downloadable")) best[AUDIUS + id] = "$h/v1/tracks/$id/download?app_name=KeyPod"
            Track(AUDIUS + id, o.optString("title"), o.optJSONObject("user")?.optString("name").orEmpty(), "Audius",
                "$h/v1/tracks/$id/stream?app_name=KeyPod", art, o.optLong("duration") * 1000L, isDemo = false)
        }
    }

    // ---------- Internet Archive music ----------

    /** where the Archive keeps music: live concerts, netlabels, 78 rpm records, everything else */
    val ARCHIVE_SHELVES = listOf(
        "Live Concerts" to "etree", "Netlabels" to "netlabels", "78 RPM Records" to "georgeblood",
        "Old Time Radio" to "oldtimeradio", "Community Audio" to "opensource_audio",
    )

    suspend fun archiveAlbums(text: String?, collection: String? = null, rows: Int = 60, page: Int = 1): List<Books.AudioBook> = withContext(Dispatchers.IO) {
        val q = buildString {
            append("mediatype:audio AND ")
            append(collection?.let { "collection:$it" } ?: "collection:(etree OR netlabels OR georgeblood OR opensource_audio OR audio_music)")
            text?.let { val t = it.replace(Regex("[():\"]"), " "); append(" AND (title:($t) OR creator:($t))") }
        }
        val url = "https://archive.org/advancedsearch.php?q=${enc(q)}&fl[]=identifier&fl[]=title&fl[]=creator&fl[]=downloads&sort[]=downloads+desc&rows=$rows&page=$page&output=json"
        Books.parseAudiobooks(get(url), nobody = "Unknown Artist")
    }

    /** an Archive item's songs: streamed as MP3, saved as FLAC when the item has it */
    suspend fun archiveTracks(b: Books.AudioBook): List<Track> = withContext(Dispatchers.IO) {
        val json = get("https://archive.org/metadata/${b.id}")
        val tracks = Books.parseChapters(b, json, prefix = ARCHIVE, prefer = listOf("VBR MP3", "128Kbps MP3", "64Kbps MP3"))
        // the same songs' FLAC files, matched by name
        Books.parseChapters(b, json, prefix = ARCHIVE, prefer = listOf("24bit Flac", "Flac")).forEach { f ->
            tracks.firstOrNull { it.title == f.title }?.let { best[it.id] = f.uri }
        }
        tracks
    }

    fun hasLossless(t: Track) = best[t.id]?.let { it.contains(".flac", true) || it.contains("/download?") } == true

    // ---------- saving ----------

    /** saves into Music/KeyPod/<artist>/<album>/ through Android's download manager (Wi-Fi only honoured) */
    fun download(tracks: List<Track>): Int {
        NetworkGate.blockReason(Feature.YOUTUBE)?.let { error(it) }
        val dm = ctx.getSystemService(android.app.DownloadManager::class.java)
        tracks.forEach { t ->
            val url = best[t.id] ?: t.uri
            val ext = url.substringBefore('?').substringAfterLast('.', "").lowercase().takeIf { it.length in 2..4 } ?: "mp3"
            val path = "KeyPod-test/${safe(t.artist)}/${safe(t.album)}/${safe(t.title)}.$ext"
            val req = Downloading.request(url, t.title, t.artist).addRequestHeader("User-Agent", Podcasts.AGENT)
            // shortcut: Android 8-9 keep these in KeyPod's own folder, which the media index doesn't read
            if (Build.VERSION.SDK_INT >= 29) req.setDestinationInExternalPublicDir(Environment.DIRECTORY_MUSIC, path)
            else req.setDestinationInExternalFilesDir(ctx, Environment.DIRECTORY_MUSIC, path)
            dm.enqueue(req)
        }
        return tracks.size
    }

    private fun safe(s: String) = s.replace(Regex("[\\\\/:*?\"<>|]"), "_").trim().take(60).ifBlank { "Unknown" }
}
