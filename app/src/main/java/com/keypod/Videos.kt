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
     * YouTube serves picture and sound as separate files; both come from the same client so one
     * set of headers works for both. Up to 720p H.264, which every phone decodes.
     */
    suspend fun streams(videoId: String): Pair<YtStream, YtStream> = withContext(Dispatchers.IO) {
        YtRuntime.ensure()
        var last: Throwable? = null
        for (p in YtClients.ORDER.filter { it.poToken != PoTokenUse.REQUIRED }) {
            try {
                val v = YtClients.resolve(videoId, p, video = true)
                if (servesWholeFile(v)) return@withContext v to StreamResolver.resolve(videoId)
                last = IllegalStateException("${p.clientName} video refused")
            } catch (e: Throwable) { last = e }
        }
        throw IllegalStateException("No playable video for this song", last)
    }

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
        val (v, a) = streams(song.videoId)
        val name = "${song.artist} - ${song.title}".replace(Regex("[\\\\/:*?\"<>|]"), "_").take(120) + ".mp4"
        val tmp = File(ctx.cacheDir, "video-${song.videoId}").apply { mkdirs() }
        val vf = File(tmp, "v.mp4"); val af = File(tmp, "a.m4a"); val out = File(tmp, "out.mp4")
        try {
            fetch(v, vf); fetch(a, af)
            mux(vf, af, out)
            save(ctx, out, name)
        } finally {
            tmp.deleteRecursively()
        }
    }

    /** Range requests in chunks: googlevideo cuts off a single long read. */
    private fun fetch(s: YtStream, f: File) = f.outputStream().use { o ->
        var pos = 0L
        var total = s.contentLength
        while (total < 0 || pos < total) {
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

    /** Puts the picture and sound tracks into one plain MP4. */
    private fun mux(video: File, audio: File, out: File) {
        val m = MediaMuxer(out.path, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
        val sources = listOf(video, audio).map { f ->
            MediaExtractor().apply { setDataSource(f.path); selectTrack(0) }.let { ex -> ex to m.addTrack(ex.getTrackFormat(0)) }
        }
        m.start()
        val buf = ByteBuffer.allocate(4 * 1024 * 1024)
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

    private fun save(ctx: Context, file: File, name: String): Uri {
        if (Build.VERSION.SDK_INT < 29) return Uri.fromFile(File(folder(ctx), name).also { file.copyTo(it, overwrite = true) })
        val cr = ctx.contentResolver
        val v = ContentValues().apply {
            put(MediaStore.Video.Media.DISPLAY_NAME, name)
            put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
            put(MediaStore.Video.Media.RELATIVE_PATH, "${Environment.DIRECTORY_MOVIES}/KeyPod")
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
            "${MediaStore.Video.Media.RELATIVE_PATH} LIKE ?", arrayOf("${Environment.DIRECTORY_MOVIES}/KeyPod%"),
            "${MediaStore.Video.Media.DATE_ADDED} DESC",
        )?.use { c ->
            while (c.moveToNext()) out += c.getString(1).removeSuffix(".mp4") to
                android.content.ContentUris.withAppendedId(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, c.getLong(0))
        }
        return out
    }
}
