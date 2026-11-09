package com.ctify.player.youtube.sabr

import com.ctify.player.youtube.StreamIdentity
import org.json.JSONObject
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.io.ByteArrayInputStream
import java.util.Base64

class SabrTest {
    private fun fmt(itag: Int, mime: String, h: Int = 0) =
        """{"itag":$itag,"mimeType":"$mime","height":$h,"bitrate":${itag * 1000},"lastModified":"17000$itag","contentLength":"${itag * 10000}"}"""

    private val root = JSONObject(
        """{"videoDetails":{"videoId":"abc","lengthSeconds":"200","title":"T"},
        "playerConfig":{"mediaCommonConfig":{"mediaUstreamerRequestConfig":{"videoPlaybackUstreamerConfig":"${Base64.getUrlEncoder().encodeToString(byteArrayOf(1, 2, 3, -1))}"}}},
        "streamingData":{"serverAbrStreamingUrl":"https://rr1---sn-x.googlevideo.com/videoplayback?a=1","adaptiveFormats":[
        ${fmt(137, "video/mp4; codecs=\\\"avc1.640028\\\"", 1080)},${fmt(136, "video/mp4; codecs=\\\"avc1.4d401f\\\"", 720)},
        ${fmt(247, "video/webm; codecs=\\\"vp9\\\"", 720)},${fmt(140, "audio/mp4; codecs=\\\"mp4a.40.2\\\"")},${fmt(251, "audio/webm; codecs=\\\"opus\\\"")}]}}"""
    )

    @Test fun picksH264UnderMaxHeightWithAacAndRoundTripsUri() {
        val (v, a) = sabrStreams(root, "abc", "android_vr", StreamIdentity("ANDROID_VR", "28", "ua", "abc"), "1.65.10", 720)!!
        assertEquals(136 to 140, v.itag to a.itag)
        val spec = SabrStreamSpec.parse(v.url)!!
        assertEquals(SabrFormatId(136, 17000136L), spec.format)
        assertEquals(SabrFormatId(140, 17000140L), spec.companionAudioFormat)
        assertEquals(Triple(1360000L, 200_000L, 28), Triple(spec.contentLength, spec.durationMs, spec.clientName))
        assertArrayEquals(byteArrayOf(1, 2, 3, -1), spec.ustreamerConfig)
        assertNull(SabrStreamSpec.parse(a.url)!!.companionAudioFormat)
    }

    @Test fun noSabrUrlGivesNull() {
        root.getJSONObject("streamingData").remove("serverAbrStreamingUrl")
        assertNull(sabrStreams(root, "abc", "x", StreamIdentity("ANDROID_VR", "28", "ua", "abc"), "1", 720))
    }

    @Test fun umpPartsAssembleTargetItagBytes() {
        val header = ProtoWriter().varint(1, 7).varint(3, 140).varint(6, 0).toByteArray()
        val other = ProtoWriter().varint(1, 8).varint(3, 136).toByteArray()
        // 300-byte payload needs a 2-byte UMP length varint
        val body = ByteArray(300) { it.toByte() }
        val stream = umpPart(SabrPart.MEDIA_HEADER, header) + umpPart(SabrPart.MEDIA_HEADER, other) +
            umpPart(SabrPart.MEDIA, byteArrayOf(8, 9, 9)) + umpPart(SabrPart.MEDIA, byteArrayOf(7) + body)
        val reader = UmpReader(ByteArrayInputStream(stream))
        val asm = SabrSegmentAssembler(140)
        val out = ArrayList<Byte>()
        while (reader.next()) when (reader.partType) {
            SabrPart.MEDIA_HEADER -> asm.onMediaHeader(SabrMessages.parseMediaHeader(reader.partPayload, reader.partLength))
            SabrPart.MEDIA -> asm.onMedia(SabrMessages.mediaHeaderId(reader.partPayload, reader.partLength), reader.partLength - 1, 10L)
                ?.let { w -> out += reader.partPayload.copyOfRange(w.offset, w.offset + w.length).toList() }
        }
        assertArrayEquals(body.copyOfRange(10, 300), out.toByteArray())
    }
}
