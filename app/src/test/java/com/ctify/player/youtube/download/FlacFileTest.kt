package com.ctify.player.youtube.download

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class FlacFileTest {
    private fun info(): ByteArray = ByteArray(34).also {
        // 44100 Hz, 2 channels, 16 bit: 0x0AC44 << 12 | (2-1) << 9 | (16-1) << 4
        it[10] = 0x0A; it[11] = 0xC4.toByte(); it[12] = 0x42; it[13] = 0xF0.toByte()
    }

    @Test fun headerForms() {
        val body = info()
        val full = "fLaC".toByteArray() + byteArrayOf(0, 0, 0, 34) + body
        assertArrayEquals(body, FlacFile.streamInfo(full))
        assertArrayEquals(body, FlacFile.streamInfo(byteArrayOf(0, 0, 0, 34) + body))
        assertArrayEquals(body, FlacFile.streamInfo(body))
    }

    @Test fun samplesKeepBitDepth() {
        val n = 44100L * 241 // a 4:01 song
        val s = FlacFile.withSamples(info(), n)
        assertEquals(0xF0, s[13].toInt() and 0xF0)
        val back = (s[13].toLong() and 0x0F shl 32) or (s[14].toLong() and 0xFF shl 24) or (s[15].toLong() and 0xFF shl 16) or (s[16].toLong() and 0xFF shl 8) or (s[17].toLong() and 0xFF)
        assertEquals(n, back)
    }

    @Test fun vorbisComments() {
        val v = FlacFile.vorbis(M4aTags(title = "Creep", artist = "Radiohead", album = "Pablo Honey", trackNumber = 2))
        val text = String(v)
        assertTrue(text.contains("TITLE=Creep") && text.contains("ARTIST=Radiohead") && text.contains("TRACKNUMBER=2"))
        assertTrue(!text.contains("TRACKTOTAL"))
        // vendor length, then "KeyPod"
        assertEquals(6, v[0].toInt())
    }
}
