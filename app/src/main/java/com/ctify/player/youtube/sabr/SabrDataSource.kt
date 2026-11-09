// Ported from Levyra (GPL-3.0, github.com/LUC4N3X/Levyra-deepsound), app/src/main/java/com/luc4n3x/levyra/player/sabr/SabrDataSource.kt
package com.ctify.player.youtube.sabr

import android.net.Uri
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.BaseDataSource
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.HttpDataSource
import androidx.media3.datasource.HttpDataSource.InvalidResponseCodeException
import okhttp3.HttpUrl.Companion.toHttpUrl
import android.util.Log
import java.io.IOException
import java.io.InputStream

@UnstableApi
internal class SabrDataSource(
    private val httpDataSourceFactory: HttpDataSource.Factory,
    private val maxRedirects: Int = MAX_REDIRECTS,
) : BaseDataSource(true) {

    class Factory(
        private val httpDataSourceFactory: HttpDataSource.Factory
    ) : DataSource.Factory {
        override fun createDataSource(): DataSource = SabrDataSource(httpDataSourceFactory)
    }

    private var assembler: SabrSegmentAssembler? = null

    private var uri: Uri? = null
    private var spec: SabrStreamSpec? = null
    private var endpointUrl: String = ""
    private var redirectsUsed = 0
    private var endpointFailoversUsed = 0
    private var requestNumber = 0L
    private var position = 0L
    private var bytesRemaining = 0L
    private var opened = false

    private var httpDataSource: HttpDataSource? = null
    private var umpReader: UmpReader? = null
    private var unproductiveRequests = 0
    private var producedReadableBytes = false
    private var pendingOffset = 0
    private var pendingRemaining = 0
    private var backoffMs = 0L
    /** KeyPod: [startByte, endByte, startMs, endMs] of recent segments of this format, kept across reopens of the same stream */
    private val segmentTimes = ArrayList<LongArray>()
    private var segmentTimesUri: Uri? = null
    private var sessionStartMs = 0L
    private var playbackCookie: ByteArray? = null
    private val sabrContexts = HashMap<Int, ByteArray>()

    override fun open(dataSpec: DataSpec): Long {
        val parsed = SabrStreamSpec.parse(dataSpec.uri.toString())
            ?: throw SabrProtocolException("unsupported SABR stream descriptor")
        transferInitializing(dataSpec)
        spec = parsed
        if (segmentTimesUri != dataSpec.uri) {
            segmentTimes.clear(); segmentTimesUri = dataSpec.uri
            sessionStartMs = android.os.SystemClock.elapsedRealtime(); playbackCookie = null; sabrContexts.clear()
        }
        assembler = SabrSegmentAssembler(parsed.format.itag)
        uri = dataSpec.uri
        endpointUrl = parsed.endpointUrl
        redirectsUsed = 0
        endpointFailoversUsed = 0
        requestNumber = 0L
        unproductiveRequests = 0
        producedReadableBytes = false
        position = dataSpec.position
        val available = (parsed.contentLength - position).coerceAtLeast(0L)
        bytesRemaining = if (dataSpec.length == C.LENGTH_UNSET.toLong()) {
            available
        } else {
            minOf(dataSpec.length, available)
        }
        opened = true
        transferStarted(dataSpec)
        return bytesRemaining
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (length == 0) return 0
        if (bytesRemaining <= 0L) return C.RESULT_END_OF_INPUT
        while (pendingRemaining <= 0) {
            if (!advance()) return C.RESULT_END_OF_INPUT
        }
        val payload = umpReader?.partPayload ?: return C.RESULT_END_OF_INPUT
        val count = minOf(length.toLong(), pendingRemaining.toLong(), bytesRemaining).toInt()
        System.arraycopy(payload, pendingOffset, buffer, offset, count)
        pendingOffset += count
        pendingRemaining -= count
        position += count
        bytesRemaining -= count
        bytesTransferred(count)
        return count
    }

    override fun getUri(): Uri? = uri

    override fun close() {
        val wasOpen = opened
        opened = false
        closeResponse()
        assembler = null
        spec = null
        uri = null
        endpointUrl = ""
        requestNumber = 0L
        position = 0L
        bytesRemaining = 0L
        if (wasOpen) transferEnded()
    }

    private fun advance(): Boolean {
        val current = spec ?: return false
        while (true) {
            if (bytesRemaining <= 0L || position >= current.contentLength) return false
            val reader = umpReader ?: run {
                val known = knownSegment()
                val playerTimeMs = if (known != null) {
                    // KeyPod: from the segment's own time, so the next request starts right where the bytes left off
                    (if (position == known[1]) known[3] else known[2]) - unproductiveRequests * SABR_UNPRODUCTIVE_BACKOFF_MS
                } else sabrPlayerTimeMsFor(
                    contentLength = current.contentLength,
                    durationMs = current.durationMs,
                    position = position,
                    unproductiveAttempts = unproductiveRequests
                )
                openResponse(current, playerTimeMs.coerceAtLeast(0L))
                umpReader
            } ?: return false

            val hasPart = try {
                reader.next()
            } catch (error: IOException) {
                closeResponse()
                throw error
            }
            if (!hasPart) {
                closeResponse()
                if (position >= current.contentLength) return false
                if (!producedReadableBytes && backoffMs > 0L) {
                    // the server wants us to wait before asking again
                    try { Thread.sleep(backoffMs.coerceAtMost(MAX_BACKOFF_MS)) } catch (e: InterruptedException) { throw java.io.InterruptedIOException("SABR backoff interrupted") }
                    backoffMs = 0L
                    continue
                }
                if (!producedReadableBytes) {
                    unproductiveRequests++
                    if (unproductiveRequests > MAX_UNPRODUCTIVE_REQUESTS) {
                        throw SabrProtocolException("SABR stopped delivering data before end of stream")
                    }
                } else {
                    unproductiveRequests = 0
                }
                continue
            }

            when (reader.partType) {
                SabrPart.MEDIA_HEADER -> onMediaHeader(reader)
                SabrPart.MEDIA -> if (onMedia(reader)) return true
                SabrPart.SABR_REDIRECT -> onRedirect(reader)
                SabrPart.NEXT_REQUEST_POLICY -> SabrMessages.nextRequestPolicy(reader.partPayload, reader.partLength).let { (b, c) ->
                    backoffMs = b
                    if (c != null) playbackCookie = c
                }
                SabrPart.SABR_ERROR ->
                    throw SabrProtocolException("SABR server reported a stream error")
                SabrPart.RELOAD_PLAYER_RESPONSE ->
                    throw SabrProtocolException("SABR requires a fresh player response")
                SabrPart.SABR_CONTEXT_UPDATE -> SabrMessages.contextUpdate(reader.partPayload, reader.partLength)?.let { (t, v) -> sabrContexts[t] = v }
                else -> {}
            }
        }
    }

    private fun onMediaHeader(reader: UmpReader) {
        val h = SabrMessages.parseMediaHeader(reader.partPayload, reader.partLength)
        if (h.itag == spec?.format?.itag && h.startMs >= 0L && h.contentLength > 0L) {
            segmentTimes.removeAll { it[0] == h.startDataRange }
            segmentTimes += longArrayOf(h.startDataRange, h.startDataRange + h.contentLength, h.startMs, h.endMs, h.sequenceNumber)
            if (segmentTimes.size > MAX_SEGMENT_TIMES) segmentTimes.removeAt(0)
        }
        assembler?.onMediaHeader(h)
    }

    private fun onMedia(reader: UmpReader): Boolean {
        val window = assembler?.onMedia(
            headerId = SabrMessages.mediaHeaderId(reader.partPayload, reader.partLength),
            payloadLength = reader.partLength - SabrSegmentAssembler.MEDIA_PAYLOAD_OFFSET,
            position = position
        ) ?: return false
        pendingOffset = window.offset
        pendingRemaining = window.length
        producedReadableBytes = true
        return true
    }

    private fun onRedirect(reader: UmpReader) {
        val target = SabrMessages.parseRedirectUrl(reader.partPayload, reader.partLength)
        if (target == null || !SabrEndpoint.isAllowed(target)) {
            throw SabrProtocolException("SABR redirect rejected")
        }
        if (redirectsUsed >= maxRedirects) {
            throw SabrProtocolException("SABR redirect budget exhausted")
        }
        redirectsUsed++
        endpointUrl = target
        closeResponse()
    }

    private fun openResponse(current: SabrStreamSpec, playerTimeMs: Long) {
        var failure: IOException? = null
        for (candidate in endpointCandidates()) {
            try {
                startRequest(current, candidate, playerTimeMs)
                if (candidate != endpointUrl) {
                    endpointFailoversUsed++
                    endpointUrl = candidate
                    Log.i("KeyPodSabr", "SABR endpoint failover applied")
                }
                return
            } catch (error: IOException) {
                closeResponse()
                if (!isEndpointFailure(error)) throw error
                failure = error
            }
        }
        throw failure ?: SabrProtocolException("SABR endpoint unavailable")
    }

    // shortcut: no failover to Levyra's alternate googlevideo hosts (GooglevideoMediaNetwork); port it if one host keeps failing
    private fun endpointCandidates(): List<String> = listOf(endpointUrl)

    private fun startRequest(current: SabrStreamSpec, endpoint: String, playerTimeMs: Long) {
        val body = SabrMessages.playbackRequest(
            ustreamerConfig = current.ustreamerConfig,
            playerTimeMs = playerTimeMs,
            enabledTrackTypes = if (current.videoTrack) {
                SabrMessages.TRACK_TYPES_AUDIO_AND_VIDEO
            } else {
                SabrMessages.TRACK_TYPES_AUDIO_ONLY
            },
            preferredAudio = if (current.videoTrack) current.companionAudioFormat else current.format,
            preferredVideo = current.format.takeIf { current.videoTrack },
            initializedFormats = initializedFormats(current),
            alreadyBuffered = suppressedCompanionRanges(current) + readRange(current),
            clientName = current.clientName,
            clientVersion = current.clientVersion,
            playbackCookie = playbackCookie,
            sabrContexts = sabrContexts,
            poToken = current.poToken.takeIf { it.isNotEmpty() }?.let { decodeSabrUstreamerConfig(it) }
        )
        val request = DataSpec.Builder()
            .setUri(sabrRequestEndpoint(endpoint, requestNumber))
            .setHttpMethod(DataSpec.HTTP_METHOD_POST)
            .setHttpBody(body)
            .setHttpRequestHeaders(
                buildMap {
                    put("Content-Type", "application/x-protobuf")
                    put("Accept", "*/*")
                    put("Accept-Encoding", "identity")
                    current.userAgent.takeIf { it.isNotBlank() }?.let { put("User-Agent", it) }
                }
            )
            .build()
        val source = httpDataSourceFactory.createDataSource()
        httpDataSource = source
        requestNumber++
        source.open(request)
        umpReader = UmpReader(HttpDataSourceInputStream(source))
        assembler?.reset()
        producedReadableBytes = false
        backoffMs = 0L
        pendingOffset = 0
        pendingRemaining = 0
    }

    /** KeyPod: the segment holding (or ending at) the read position, as [startByte, endByte, startMs, endMs, sequence] */
    private fun knownSegment(): LongArray? =
        segmentTimes.lastOrNull { position >= it[0] && position < it[1] } ?: segmentTimes.lastOrNull { position == it[1] }

    /** KeyPod: tell the server what we already hold (up to the segment ending where we read next), so it sends what follows. */
    private fun readRange(current: SabrStreamSpec): List<SabrBufferedRange> {
        val known = knownSegment() ?: return emptyList()
        val endAt = if (position == known[1]) known[1] else known[0]
        val last = segmentTimes.lastOrNull { it[1] == endAt && it[4] > 0L } ?: return emptyList()
        return listOf(SabrBufferedRange(current.format, 0L, last[3], 1L, last[4]))
    }

    private fun suppressedCompanionRanges(current: SabrStreamSpec): List<SabrBufferedRange> {
        val companionAudio = current.companionAudioFormat?.takeIf { current.videoTrack } ?: return emptyList()
        // KeyPod: like yt-dlp's discarded track, "buffered into oblivion" so the server sends none of it
        return listOf(SabrBufferedRange(companionAudio, 0L, MAX_SUPPRESSED_SEGMENT_INDEX, 0L, MAX_SUPPRESSED_SEGMENT_INDEX))
    }

    private fun initializedFormats(current: SabrStreamSpec): List<SabrFormatId> {
        val companionAudio = current.companionAudioFormat?.takeIf { current.videoTrack }
        val skipInitSegment = position > 0L
        return when {
            companionAudio != null && skipInitSegment -> listOf(current.format, companionAudio)
            companionAudio != null -> listOf(companionAudio)
            skipInitSegment -> listOf(current.format)
            else -> emptyList()
        }
    }

    private fun isEndpointFailure(error: IOException): Boolean {
        val responseCode = generateSequence(error as Throwable) { it.cause }
            .filterIsInstance<InvalidResponseCodeException>()
            .firstOrNull()
            ?.responseCode
        return responseCode == null || responseCode in setOf(404, 500, 502, 503, 504)
    }

    private fun closeResponse() {
        umpReader = null
        pendingOffset = 0
        pendingRemaining = 0
        val source = httpDataSource
        httpDataSource = null
        if (source != null) {
            try {
                source.close()
            } catch (error: IOException) {
                Log.d("KeyPodSabr", "SABR response close failed", error)
            }
        }
    }

    private class HttpDataSourceInputStream(private val source: HttpDataSource) : InputStream() {
        private val single = ByteArray(1)

        override fun read(): Int {
            val count = read(single, 0, 1)
            return if (count == -1) -1 else single[0].toInt() and 0xFF
        }

        override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
            if (length == 0) return 0
            val count = source.read(buffer, offset, length)
            return if (count == C.RESULT_END_OF_INPUT) -1 else count
        }
    }

    private companion object {
        const val MAX_REDIRECTS = 3
        const val MAX_UNPRODUCTIVE_REQUESTS = 2
        const val MAX_SUPPRESSED_SEGMENT_INDEX = 9_007_199_254_740_991L
        const val MAX_BACKOFF_MS = 30_000L
        const val MAX_SEGMENT_TIMES = 64
    }
}

internal fun sabrRequestEndpoint(endpoint: String, requestNumber: Long): String = endpoint.toHttpUrl()
    .newBuilder()
    .setQueryParameter("rn", requestNumber.toString())
    .build()
    .toString()
