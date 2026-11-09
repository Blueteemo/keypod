package com.ctify.player.youtube.download

import android.media.MediaCodec
import android.media.MediaCodecList
import android.media.MediaExtractor
import android.media.MediaFormat
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.IOException

/**
 * Writes a downloaded song (AAC or Opus) as a FLAC file with its tags and cover, using the phone's
 * own decoder and FLAC encoder. FLAC keeps every bit of what YouTube sent; it can't add detail that
 * the stream didn't have.
 */
internal object FlacFile {
    private const val TIMEOUT_US = 10_000L

    fun supported(): Boolean = runCatching {
        MediaCodecList(MediaCodecList.REGULAR_CODECS).findEncoderForFormat(MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_FLAC, 44100, 2)) != null
    }.getOrDefault(false)

    fun convert(input: File, out: File, tags: M4aTags): File {
        val ex = MediaExtractor()
        var dec: MediaCodec? = null
        var enc: MediaCodec? = null
        try {
            ex.setDataSource(input.absolutePath)
            val track = (0 until ex.trackCount).firstOrNull { ex.getTrackFormat(it).getString(MediaFormat.KEY_MIME).orEmpty().startsWith("audio/") }
                ?: throw IOException("no sound in the downloaded file")
            val inFormat = ex.getTrackFormat(track)
            ex.selectTrack(track)
            val rate = inFormat.getInteger(MediaFormat.KEY_SAMPLE_RATE)
            val channels = inFormat.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
            dec = MediaCodec.createDecoderByType(inFormat.getString(MediaFormat.KEY_MIME)!!).apply { configure(inFormat, null, null, 0); start() }
            val outFormat = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_FLAC, rate, channels).apply {
                setInteger(MediaFormat.KEY_FLAC_COMPRESSION_LEVEL, 5)
                setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 64 * 1024)
            }
            enc = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_FLAC).apply { configure(outFormat, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE); start() }

            var header: ByteArray? = null
            val tmp = File(out.path + ".frames")
            val frames = FileOutputStream(tmp)
            val info = MediaCodec.BufferInfo()
            var extractorDone = false
            var decoderDone = false
            var encoderDone = false
            // PCM waiting to go into the encoder
            var pcmBytes = 0L
            var pending: ByteArray? = null
            var pendingPos = 0
            var pendingTime = 0L
            var pendingEnd = false
            while (!encoderDone) {
                if (!extractorDone) {
                    val i = dec.dequeueInputBuffer(TIMEOUT_US)
                    if (i >= 0) {
                        val n = ex.readSampleData(dec.getInputBuffer(i)!!, 0)
                        if (n < 0) { dec.queueInputBuffer(i, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM); extractorDone = true }
                        else { dec.queueInputBuffer(i, 0, n, ex.sampleTime, 0); ex.advance() }
                    }
                }
                if (pending == null && !decoderDone) {
                    val o = dec.dequeueOutputBuffer(info, TIMEOUT_US)
                    if (o >= 0) {
                        val buf = dec.getOutputBuffer(o)!!
                        val pcm = ByteArray(info.size); buf.position(info.offset); buf.get(pcm)
                        pcmBytes += pcm.size
                        pending = pcm; pendingPos = 0; pendingTime = info.presentationTimeUs
                        pendingEnd = info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0
                        dec.releaseOutputBuffer(o, false)
                        if (pendingEnd) decoderDone = true
                    }
                }
                pending?.let { pcm ->
                    val i = enc.dequeueInputBuffer(TIMEOUT_US)
                    if (i >= 0) {
                        val b = enc.getInputBuffer(i)!!
                        val n = minOf(b.capacity(), pcm.size - pendingPos)
                        b.put(pcm, pendingPos, n); pendingPos += n
                        val last = pendingPos >= pcm.size
                        enc.queueInputBuffer(i, 0, n, pendingTime, if (last && pendingEnd) MediaCodec.BUFFER_FLAG_END_OF_STREAM else 0)
                        if (last) pending = null
                    }
                }
                val e = enc.dequeueOutputBuffer(info, if (pending == null && decoderDone) TIMEOUT_US else 0)
                if (e >= 0) {
                    val b = enc.getOutputBuffer(e)!!
                    val bytes = ByteArray(info.size); b.position(info.offset); b.get(bytes)
                    if (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0) header = bytes else frames.write(bytes)
                    if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) encoderDone = true
                    enc.releaseOutputBuffer(e, false)
                } else if (e == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED && header == null) {
                    enc.outputFormat.getByteBuffer("csd-0")?.let { bb -> header = ByteArray(bb.remaining()).also { bb.get(it) } }
                }
            }
            frames.close()
            // the encoder can't know the length up front; players need it for the time and seeking
            val streamInfo = withSamples(streamInfo(header ?: throw IOException("the FLAC encoder gave no header")), pcmBytes / (2L * channels))
            FileOutputStream(out).use { f ->
                f.write("fLaC".toByteArray())
                block(f, 0, false, streamInfo)
                tags.cover?.let { block(f, 6, false, picture(it)) }
                block(f, 4, true, vorbis(tags))
                tmp.inputStream().use { it.copyTo(f) }
            }
            tmp.delete()
            return out
        } finally {
            runCatching { dec?.stop() }; runCatching { dec?.release() }
            runCatching { enc?.stop() }; runCatching { enc?.release() }
            ex.release()
        }
    }

    /** The 34-byte STREAMINFO body from the encoder's header ("fLaC" + block header + body, or the body alone). */
    internal fun streamInfo(h: ByteArray): ByteArray = when {
        h.size >= 42 && String(h, 0, 4) == "fLaC" -> h.copyOfRange(8, 42)
        h.size >= 38 && h[0].toInt() and 0x7F == 0 -> h.copyOfRange(4, 38)
        h.size == 34 -> h
        else -> throw IOException("unexpected FLAC header (${h.size} bytes)")
    }

    /** puts the song's length in samples into STREAMINFO (36 bits after rate, channels and bit depth) */
    internal fun withSamples(si: ByteArray, samples: Long): ByteArray = si.copyOf().also {
        it[13] = ((it[13].toInt() and 0xF0) or (samples shr 32 and 0x0F).toInt()).toByte()
        it[14] = (samples shr 24).toByte(); it[15] = (samples shr 16).toByte(); it[16] = (samples shr 8).toByte(); it[17] = samples.toByte()
    }

    private fun block(f: FileOutputStream, type: Int, last: Boolean, body: ByteArray) {
        f.write((if (last) 0x80 else 0) or type)
        f.write(body.size shr 16 and 0xFF); f.write(body.size shr 8 and 0xFF); f.write(body.size and 0xFF)
        f.write(body)
    }

    private fun le(o: ByteArrayOutputStream, v: Int) { o.write(v and 0xFF); o.write(v shr 8 and 0xFF); o.write(v shr 16 and 0xFF); o.write(v shr 24 and 0xFF) }
    private fun be(o: ByteArrayOutputStream, v: Int) { o.write(v shr 24 and 0xFF); o.write(v shr 16 and 0xFF); o.write(v shr 8 and 0xFF); o.write(v and 0xFF) }

    /** Vorbis comments: the tags every FLAC player reads. */
    internal fun vorbis(t: M4aTags): ByteArray {
        val o = ByteArrayOutputStream()
        val vendor = "KeyPod".toByteArray()
        le(o, vendor.size); o.write(vendor)
        val fields = listOfNotNull(
            "TITLE" to t.title, "ARTIST" to t.artist, "ALBUM" to t.album, "ALBUMARTIST" to t.albumArtist,
            if (t.trackNumber > 0) "TRACKNUMBER" to "${t.trackNumber}" else null,
            if (t.trackTotal > 0) "TRACKTOTAL" to "${t.trackTotal}" else null,
            "DATE" to t.year, "GENRE" to t.genre, "COMMENT" to t.comment,
        ).filter { it.second.isNotBlank() }
        le(o, fields.size)
        fields.forEach { (k, v) -> val b = "$k=$v".toByteArray(); le(o, b.size); o.write(b) }
        return o.toByteArray()
    }

    /** The front cover as a PICTURE block. */
    private fun picture(jpg: ByteArray): ByteArray {
        val o = ByteArrayOutputStream()
        val mime = (if (jpg.size > 3 && jpg[0] == 0x89.toByte()) "image/png" else "image/jpeg").toByteArray()
        be(o, 3); be(o, mime.size); o.write(mime); be(o, 0)
        be(o, 0); be(o, 0); be(o, 0); be(o, 0)
        be(o, jpg.size); o.write(jpg)
        return o.toByteArray()
    }
}
