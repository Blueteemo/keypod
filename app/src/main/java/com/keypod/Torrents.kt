package com.keypod

import android.content.Context
import android.net.Uri
import androidx.media3.common.C
import androidx.media3.datasource.BaseDataSource
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import java.io.File
import java.io.IOException
import java.io.InterruptedIOException
import java.io.RandomAccessFile
import org.libtorrent4j.AddTorrentParams
import org.libtorrent4j.ErrorCode
import org.libtorrent4j.Priority
import org.libtorrent4j.SessionHandle
import org.libtorrent4j.SessionManager
import org.libtorrent4j.SettingsPack
import org.libtorrent4j.TorrentHandle
import org.libtorrent4j.swig.error_code

/**
 * Torrent streams from Stremio add-ons (infoHash + file index): the video file is fetched in the order
 * it's watched. The player asks for bytes; only the piece under the play head is waited for, and the next
 * ~8 MB are asked for with deadlines. Everything is deleted when the player closes.
 * Uploading (which torrents need) is capped, so the phone shares a little while it watches.
 */
object Torrents {
    /** public trackers added to every magnet, so a stream with no sources of its own still finds people */
    private val TRACKERS = listOf(
        "udp://tracker.opentrackr.org:1337/announce", "udp://open.stealth.si:80/announce",
        "udp://tracker.torrent.eu.org:451/announce", "udp://explodie.org:6969/announce", "udp://exodus.desync.com:6969/announce",
    )
    private const val UPLOAD_KBPS = 100
    private const val WINDOW_BYTES = 8L * 1024 * 1024
    private const val METADATA_MS = 60_000L
    private const val PIECE_MS = 120_000L

    private lateinit var dir: File
    private var session: SessionManager? = null
    private val open = HashMap<String, Stream>()

    fun init(c: Context) { dir = File(c.cacheDir, "torrents") }

    /** a magnet for a Stremio stream; [file] (its fileIdx) rides along as kp_file so the player knows which file */
    fun magnet(infoHash: String, file: Int?, name: String, sources: List<String>): String {
        val tr = sources.filter { it.startsWith("tracker:") }.map { it.removePrefix("tracker:") } + TRACKERS
        fun enc(s: String) = java.net.URLEncoder.encode(s, "UTF-8")
        return "magnet:?xt=urn:btih:" + infoHash.lowercase() + "&dn=" + enc(name) +
            tr.distinct().joinToString("") { "&tr=" + enc(it) } + (file?.let { "&kp_file=$it" } ?: "")
    }

    @Synchronized private fun session(): SessionManager = session ?: SessionManager(false).also { s ->
        s.start()
        s.applySettings(SettingsPack().uploadRateLimit(UPLOAD_KBPS * 1024).connectionsLimit(80))
        session = s
    }

    /** adds (or reuses) the torrent and waits for its file list; blocks, call off the main thread */
    fun open(magnet: String): Stream {
        synchronized(open) { open[magnet]?.let { return it } }
        dir.mkdirs()
        val s = session()
        val p = AddTorrentParams.parseMagnetUri(magnet.substringBefore("&kp_file="))
        p.setSavePath(dir.absolutePath)
        val ec = ErrorCode(error_code())
        val h = SessionHandle(s.swig()).addTorrent(p, ec)
        if (ec.isError) throw IOException("Couldn't open the torrent: " + ec.message)
        val t0 = System.currentTimeMillis()
        while (h.torrentFile() == null) {
            if (System.currentTimeMillis() - t0 > METADATA_MS) { s.remove(h); throw IOException("No one is sharing this torrent right now") }
            if (Thread.interrupted()) throw InterruptedIOException()
            Thread.sleep(200)
        }
        val ti = h.torrentFile()
        val fs = ti.files()
        val asked = Uri.parse(magnet).getQueryParameter("kp_file")?.toIntOrNull()
        val fi = asked?.takeIf { it in 0 until fs.numFiles() } ?: pickVideo((0 until fs.numFiles()).map { fs.fileName(it) to fs.fileSize(it) })
        for (i in 0 until fs.numFiles()) h.filePriority(i, if (i == fi) Priority.DEFAULT else Priority.IGNORE)
        val st = Stream(h, File(dir, fs.filePath(fi)), fs.fileOffset(fi), fs.fileSize(fi), ti.pieceLength())
        synchronized(open) { open[magnet] = st }
        return st
    }

    /** the biggest video file; a sample or extra is always smaller than the film */
    fun pickVideo(files: List<Pair<String, Long>>): Int {
        val video = Regex("""\.(mp4|mkv|webm|avi|m4v|mov)$""", RegexOption.IGNORE_CASE)
        return files.indices.filter { video.containsMatchIn(files[it].first) }.maxByOrNull { files[it].second }
            ?: files.indices.maxByOrNull { files[it].second } ?: 0
    }

    /** removes the torrents the player had open and deletes what they fetched */
    fun release() {
        val s = session ?: return
        synchronized(open) { open.values.forEach { runCatching { s.remove(it.h, SessionHandle.DELETE_FILES) } }; open.clear() }
        Thread { runCatching { s.stop() }; dir.deleteRecursively() }.start()
        session = null
    }

    class Stream(val h: TorrentHandle, val path: File, private val offset: Long, val size: Long, private val pieceLen: Int) {
        private var window = -1

        /** waits until the byte at [pos] (in the file) is on disk; returns how many can be read from there, up to [max] */
        fun available(pos: Long, max: Int): Int {
            val at = offset + pos
            val piece = (at / pieceLen).toInt()
            ask(piece)
            val t0 = System.currentTimeMillis()
            while (!h.havePiece(piece)) {
                if (Thread.interrupted()) throw InterruptedIOException()
                if (System.currentTimeMillis() - t0 > PIECE_MS) throw IOException("The torrent stopped sending \u2013 too few people sharing it")
                Thread.sleep(40)
            }
            return minOf(max.toLong(), (piece + 1L) * pieceLen - at, size - pos).toInt()
        }

        /** deadlines on [piece] and the ~8 MB after it, nearest first; only when the play head moved to a new spot */
        private fun ask(piece: Int) {
            if (piece in window until window + 2) return
            window = piece
            val last = ((offset + size - 1) / pieceLen).toInt()
            val n = maxOf(4, (WINDOW_BYTES / pieceLen).toInt())
            for (i in 0 until n) { val q = piece + i; if (q > last) break; if (!h.havePiece(q)) h.setPieceDeadline(q, 300 + i * 150) }
        }
    }
}

/** The player's data source: magnet links come from [Torrents], everything else from [fallback]. */
class TorrentDataSource(private val fallback: DataSource) : BaseDataSource(true) {
    private var other: DataSource? = null
    private var stream: Torrents.Stream? = null
    private var file: RandomAccessFile? = null
    private var uri: Uri? = null
    private var pos = 0L
    private var left = 0L
    private var started = false

    override fun open(spec: DataSpec): Long {
        uri = spec.uri
        if (spec.uri.scheme != "magnet") { other = fallback; return fallback.open(spec) }
        transferInitializing(spec)
        val st = Torrents.open(spec.uri.toString())
        stream = st
        pos = spec.position
        left = if (spec.length != C.LENGTH_UNSET.toLong()) spec.length else st.size - pos
        if (left > 0) st.available(pos, 1)
        file = RandomAccessFile(st.path, "r")
        started = true
        transferStarted(spec)
        return left
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        other?.let { return it.read(buffer, offset, length) }
        if (length == 0) return 0
        if (left <= 0) return C.RESULT_END_OF_INPUT
        val st = stream ?: throw IOException("not open")
        val n = st.available(pos, minOf(length.toLong(), left).toInt())
        val f = file ?: throw IOException("not open")
        f.seek(pos)
        val r = f.read(buffer, offset, n)
        if (r < 0) return C.RESULT_END_OF_INPUT
        pos += r; left -= r
        bytesTransferred(r)
        return r
    }

    override fun getUri(): Uri? = other?.uri ?: uri

    override fun close() {
        other?.let { other = null; it.close(); return }
        runCatching { file?.close() }
        file = null; stream = null
        if (started) { started = false; transferEnded() }
    }

    class Factory(private val fallback: DataSource.Factory) : DataSource.Factory {
        override fun createDataSource(): DataSource = TorrentDataSource(fallback.createDataSource())
    }
}
