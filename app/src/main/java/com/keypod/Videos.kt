package com.keypod

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import com.ctify.player.net.Feature
import com.ctify.player.net.NetworkGate
import com.ctify.player.net.Traffic
import com.ctify.player.youtube.YtPlaylistRef
import com.ctify.player.youtube.YtRuntime
import com.ctify.player.youtube.YtSong
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.playlist.PlaylistInfoItem
import org.schabi.newpipe.extractor.search.SearchInfo
import org.schabi.newpipe.extractor.services.youtube.linkHandler.YoutubeSearchQueryHandlerFactory
import org.schabi.newpipe.extractor.stream.StreamInfoItem
import java.io.File
import java.nio.ByteBuffer
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaMuxer
import com.ctify.player.youtube.PoTokenUse
import com.ctify.player.youtube.YtClients
import com.ctify.player.youtube.YtStream
import com.ctify.player.youtube.StreamResolver
import com.ctify.player.youtube.sabr.SabrDataSource
import com.ctify.player.youtube.sabr.SabrStreamSpec

/** The YouTube searches ctify doesn't have (music videos, playlists) and music-video playback and saving. */
object Videos {
    private fun search(query: String, filter: String) = run {
        YtRuntime.ensure()
        val yt = ServiceList.YouTube
        val f = yt.searchQHFactory.availableContentFilter.filterGroups.flatMap { it.filterItems.asList() }.first { it.name == filter }
        SearchInfo.getInfo(yt, yt.searchQHFactory.fromQuery(query, listOf(f), null)).relatedItems
    }

    private fun videoId(url: String?) = url?.let { Regex("(?:v=|youtu\\.be/)([A-Za-z0-9_-]{11})").find(it)?.groupValues?.get(1) }

    suspend fun musicVideos(query: String): List<YtSong> = withContext(Dispatchers.IO) {
        search(query, YoutubeSearchQueryHandlerFactory.MUSIC_VIDEOS).filterIsInstance<StreamInfoItem>().mapNotNull { s ->
            YtSong(videoId(s.url) ?: return@mapNotNull null, s.name, s.uploaderName?.removeSuffix(" - Topic").orEmpty().ifBlank { "YouTube" },
                durationMs = s.duration.coerceAtLeast(0L) * 1000L, thumbnail = s.thumbnailUrl)
        }
    }

    suspend fun playlists(query: String): List<YtPlaylistRef> = withContext(Dispatchers.IO) {
        search(query, YoutubeSearchQueryHandlerFactory.MUSIC_PLAYLISTS).filterIsInstance<PlaylistInfoItem>().mapNotNull { p ->
            val id = Regex("[?&]list=([A-Za-z0-9_-]+)").find(p.url)?.groupValues?.get(1) ?: return@mapNotNull null
            YtPlaylistRef(id.removePrefix("VL"), p.name, p.uploaderName.orEmpty(), p.thumbnailUrl)
        }
    }

    /**
     * Picture and sound for a video, best first: plain H.264 URLs (when a client still gets them),
     * then the progressive 360p MP4 (one file with both: returned as the same stream twice), then
     * NewPipe, then SABR.
     */
    suspend fun streams(videoId: String, maxHeight: Int = 720, download: Boolean = false): Pair<YtStream, YtStream> = withContext(Dispatchers.IO) {
        YtRuntime.ensure()
        var last: Throwable? = null
        // H.264 up to 1080p from the player clients' plain URLs; else YouTube's SABR stream (picture and sound), which is all it serves now
        var sabr: Pair<YtStream, YtStream>? = null
        for (p in YtClients.ORDER.filter { it.poToken != PoTokenUse.REQUIRED }) {
            try {
                val (v, s) = YtClients.video(videoId, p, maxHeight)
                if (v != null && servesWholeFile(v)) return@withContext (v to StreamResolver.resolve(videoId))
                if (sabr == null) sabr = s
                last = IllegalStateException("${p.clientName} video refused")
            } catch (e: Throwable) { last = e }
        }
        runCatching { com.ctify.player.youtube.YtReel.progressive(videoId) }.onFailure { last = it }.getOrNull()
            ?.takeIf(::servesWholeFile)?.let { return@withContext it to it }
        try {
            val pair = viaExtractor(videoId, maxHeight, vp9 = download)
            if (servesWholeFile(pair.first) && servesWholeFile(pair.second)) return@withContext pair
            last = IllegalStateException("extractor video refused")
        } catch (e: Throwable) { last = e }
        // shortcut: without a PO token YouTube stops a SABR stream after about a minute; it's only the last resort until KeyPod mints one
        sabr?.let { return@withContext it }
        throw IllegalStateException("No playable video for this song", last)
    }

    /** NewPipe's own client: picture-only and sound-only streams. VP9 (WebM) only for downloads above 1080p. */
    private fun viaExtractor(videoId: String, maxHeight: Int, vp9: Boolean): Pair<YtStream, YtStream> {
        val info = org.schabi.newpipe.extractor.stream.StreamInfo.getInfo(ServiceList.YouTube, "https://www.youtube.com/watch?v=$videoId")
        val webm = org.schabi.newpipe.extractor.MediaFormat.WEBM
        val mp4 = org.schabi.newpipe.extractor.MediaFormat.MPEG_4
        // SABR-only formats (no plain URL) are skipped here; streams() already tried YouTube's SABR answer
        val video = info.videoOnlyStreams.filter { it.isUrl && it.content.isNotBlank() && it.height <= maxHeight }
            .filter { s -> (s.format == mp4 && s.codec.orEmpty().startsWith("avc")) || (vp9 && s.format == webm && s.codec.orEmpty().startsWith("vp9")) }
            .sortedWith(compareByDescending<org.schabi.newpipe.extractor.stream.VideoStream> { it.height }.thenBy { it.format != mp4 }.thenByDescending { it.fps })
            .firstOrNull() ?: error("no video stream")
        val wantWebm = video.format == webm
        val audio = info.audioStreams.filter { it.isUrl && it.content.isNotBlank() && (it.format == webm || it.format == org.schabi.newpipe.extractor.MediaFormat.WEBMA) == wantWebm }
            .maxByOrNull { it.averageBitrate } ?: error("no matching audio stream")
        fun s(url: String, mime: String, itag: Int, kbps: Int) = YtStream(videoId = videoId, url = url, mimeType = mime, itag = itag, bitrate = kbps * 1000,
            contentLength = -1L, durationMs = info.duration * 1000L, expiresAt = YtClients.expiresAt(url), via = "extractor", identity = null, title = info.name, author = info.uploaderName)
        return s(video.content, if (wantWebm) "video/webm" else "video/mp4", video.itag, video.bitrate / 1000) to
            s(audio.content, if (wantWebm) "audio/webm" else "audio/mp4", audio.itag, audio.averageBitrate)
    }

    // ---------- quality settings ----------

    val AUDIO_QUALITIES = listOf<Pair<Int?, String>>(null to "Best (up to 256k AAC)", 140 to "High (128k AAC)", 139 to "Data Saver (48k)")

    fun audioItag(ctx: Context) = ctx.getSharedPreferences("keypod", Context.MODE_PRIVATE).getInt("audio_itag", 0).takeIf { it != 0 }
    fun setAudioItag(ctx: Context, itag: Int?) {
        ctx.getSharedPreferences("keypod", Context.MODE_PRIVATE).edit().putInt("audio_itag", itag ?: 0).apply()
        YtClients.audioItag = itag
        // streams found before keep their old quality otherwise
        StreamResolver.clear()
    }

    val VIDEO_QUALITIES = listOf(2160 to "Best (up to 4K)", 1440 to "1440p", 1080 to "1080p", 720 to "720p", 480 to "480p", 360 to "360p")

    /** the highest video download quality to fetch (YouTube gives the best it has up to this) */
    fun videoMax(ctx: Context) = ctx.getSharedPreferences("keypod", Context.MODE_PRIVATE).getInt("video_max", 2160)
    fun setVideoMax(ctx: Context, h: Int) = ctx.getSharedPreferences("keypod", Context.MODE_PRIVATE).edit().putInt("video_max", h).apply()

    /** Some clients get only the first part of a file and 403 further in (no PO token): read a bit from the middle. */
    private fun servesWholeFile(s: YtStream): Boolean {
        val from = if (s.contentLength > 2_000_000L) s.contentLength / 2 else 0L
        val req = NetworkGate.request(s.url, Feature.YOUTUBE, Traffic.STREAM)
            .header("Range", "bytes=$from-${from + 4095}")
            .apply { s.headers().forEach { (k, v) -> header(k, v) } }.build()
        return runCatching { NetworkGate.client.newCall(req).execute().use { it.code == 206 || it.code == 200 } }.getOrDefault(false)
    }

    /** Saves the music video to Movies/KeyPod (app folder before Android 10) and returns where. */
    suspend fun download(ctx: Context, song: YtSong): Uri = withContext(Dispatchers.IO) {
        val title = "${song.artist} - ${song.title}"
        // shortcut: a video waiting for Wi-Fi is forgotten if Android closes KeyPod; songs, episodes and films survive that
        awaitWifi(title)
        val (v, a) = streams(song.videoId, videoMax(ctx), download = true)
        // VP9 (above 1080p) goes in a WebM file with Opus sound, H.264 in MP4
        val webm = v.mimeType.contains("webm")
        val ext = if (webm) "webm" else "mp4"
        val name = "${song.artist} - ${song.title}".replace(Regex("[\\\\/:*?\"<>|]"), "_").take(120) + ".$ext"
        val tmp = File(ctx.cacheDir, "video-${song.videoId}").apply { mkdirs() }
        val vf = File(tmp, "v.$ext"); val af = File(tmp, "a.$ext"); val out = File(tmp, "out.$ext")
        try {
            // the progressive file already holds picture and sound
            if (v === a) { fetch(v, out, title, 0); return@withContext save(ctx, out, name, "video/mp4") }
            fetch(v, vf, title, 0); fetch(a, af, title, 1)
            mux(vf, af, out, webm)
            save(ctx, out, name, if (webm) "video/webm" else "video/mp4")
        } finally {
            tmp.deleteRecursively()
            active.remove(title)
        }
    }

    /** music video downloads in progress: title to "Waiting for Wi-Fi" / "Downloading 40%" */
    val active = java.util.concurrent.ConcurrentHashMap<String, String>()

    /**
     * Blocks while downloads may not use this network (Wi-Fi only on mobile data), checked before
     * every 4 MB piece, so a phone that drops to mobile data stops after at most one piece.
     */
    private fun awaitWifi(title: String) {
        while (NetworkGate.wifiOnlyDownloads.value && NetworkGate.isMetered()) {
            NetworkGate.blockReason(Feature.YOUTUBE)?.let { error(it) }
            active[title] = "Waiting for Wi-Fi"
            Thread.sleep(10_000)
        }
    }

    /** Range requests in chunks: googlevideo cuts off a single long read. */
    private fun fetch(s: YtStream, f: File, title: String = "", part: Int = 0) = f.outputStream().use { o ->
        if (SabrStreamSpec.isSabrUri(s.url)) return@use fetchSabr(s, o, title, part)
        var pos = 0L
        var total = s.contentLength
        while (total < 0 || pos < total) {
            awaitWifi(title)
            if (total > 0) active[title] = "Downloading " + ((part * 100 + pos * 100 / total) / 2) + "%"
            val req = NetworkGate.request(s.url, Feature.YOUTUBE, Traffic.DOWNLOAD)
                .header("Range", "bytes=$pos-${pos + CHUNK - 1}")
                .apply { s.headers().forEach { (k, v) -> header(k, v) } }.build()
            val n = NetworkGate.client.newCall(req).execute().use { r ->
                if (r.code != 200 && r.code != 206) error("Download failed (HTTP ${r.code})")
                r.header("Content-Range")?.substringAfter('/')?.toLongOrNull()?.let { total = it }
                r.body.byteStream().copyTo(o, 64 * 1024).also { if (r.code == 200) total = pos + it }
            }
            if (n == 0L) break
            pos += n
        }
        if (total > 0 && pos < total) error("Download ended early")
    }

    /** A SABR stream read start to end through the SABR data source, with the same Wi-Fi checks per 4 MB. */
    @androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
    private fun fetchSabr(s: YtStream, o: java.io.OutputStream, title: String, part: Int) {
        val src = SabrDataSource.Factory(mediaHttp(s)).createDataSource()
        val total = src.open(androidx.media3.datasource.DataSpec(Uri.parse(s.url)))
        try {
            val buf = ByteArray(64 * 1024)
            var pos = 0L; var next = 0L
            while (true) {
                if (pos >= next) { awaitWifi(title); active[title] = "Downloading " + ((part * 100 + pos * 100 / total) / 2) + "%"; next = pos + CHUNK }
                val n = src.read(buf, 0, buf.size)
                if (n == androidx.media3.common.C.RESULT_END_OF_INPUT) break
                o.write(buf, 0, n); pos += n
            }
            if (pos < total) error("Download ended early")
        } finally { src.close() }
    }

    /** OkHttp media requests with the headers of the client that found [s] (playback and SABR downloads). */
    @androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
    fun mediaHttp(s: YtStream) = androidx.media3.datasource.okhttp.OkHttpDataSource.Factory(NetworkGate.mediaClient)
        .setDefaultRequestProperties(s.headers() + (NetworkGate.FEATURE_HEADER to Feature.YOUTUBE.key))

    /** Puts the picture and sound tracks into one plain MP4. */
    private fun mux(video: File, audio: File, out: File, webm: Boolean = false) {
        val m = MediaMuxer(out.path, if (webm) MediaMuxer.OutputFormat.MUXER_OUTPUT_WEBM else MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
        val sources = listOf(video, audio).map { f ->
            MediaExtractor().apply { setDataSource(f.path); selectTrack(0) }.let { ex -> ex to m.addTrack(ex.getTrackFormat(0)) }
        }
        m.start()
        val buf = ByteBuffer.allocate(16 * 1024 * 1024)
        val info = MediaCodec.BufferInfo()
        for ((ex, track) in sources) {
            while (true) {
                info.size = ex.readSampleData(buf, 0)
                if (info.size < 0) break
                info.offset = 0
                info.presentationTimeUs = ex.sampleTime
                info.flags = if (ex.sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC != 0) MediaCodec.BUFFER_FLAG_KEY_FRAME else 0
                m.writeSampleData(track, buf, info)
                ex.advance()
            }
            ex.release()
        }
        m.stop(); m.release()
    }

    private fun save(ctx: Context, file: File, name: String, mime: String = "video/mp4"): Uri {
        if (Build.VERSION.SDK_INT < 29) return Uri.fromFile(File(folder(ctx), name).also { file.copyTo(it, overwrite = true) })
        val cr = ctx.contentResolver
        val v = ContentValues().apply {
            put(MediaStore.Video.Media.DISPLAY_NAME, name)
            put(MediaStore.Video.Media.MIME_TYPE, mime)
            put(MediaStore.Video.Media.RELATIVE_PATH, "${Environment.DIRECTORY_MOVIES}/KeyPod-test")
            put(MediaStore.Video.Media.IS_PENDING, 1)
        }
        val u = cr.insert(MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY), v) ?: error("Can't save to Movies")
        try {
            (cr.openOutputStream(u) ?: error("Can't save to Movies")).use { o -> file.inputStream().use { it.copyTo(o) } }
            cr.update(u, ContentValues().apply { put(MediaStore.Video.Media.IS_PENDING, 0) }, null, null)
        } catch (e: Throwable) {
            cr.delete(u, null, null); throw e
        }
        return u
    }

    private const val CHUNK = 4L * 1024 * 1024

    private fun folder(ctx: Context) = File(ctx.getExternalFilesDir(Environment.DIRECTORY_MOVIES), "KeyPod").apply { mkdirs() }

    /** Saved music videos, newest first: title to playable uri. */
    fun saved(ctx: Context): List<Pair<String, Uri>> {
        if (Build.VERSION.SDK_INT < 29) return folder(ctx).listFiles().orEmpty().sortedByDescending { it.lastModified() }.map { it.nameWithoutExtension to Uri.fromFile(it) }
        val out = ArrayList<Pair<String, Uri>>()
        ctx.contentResolver.query(
            MediaStore.Video.Media.EXTERNAL_CONTENT_URI,
            arrayOf(MediaStore.Video.Media._ID, MediaStore.Video.Media.DISPLAY_NAME),
            "${MediaStore.Video.Media.RELATIVE_PATH} LIKE ?", arrayOf("${Environment.DIRECTORY_MOVIES}/KeyPod-test%"),
            "${MediaStore.Video.Media.DATE_ADDED} DESC",
        )?.use { c ->
            while (c.moveToNext()) out += c.getString(1).removeSuffix(".mp4") to
                android.content.ContentUris.withAppendedId(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, c.getLong(0))
        }
        return out
    }
}
