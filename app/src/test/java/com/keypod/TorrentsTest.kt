package com.keypod

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TorrentsTest {
    @Test fun magnetKeepsTheAddonsTrackersFirstAndTheFile() {
        val m = Torrents.magnet("DD8255ECDC7CA55FB0BBF81323D87062DB1F6D1C", 2, "Big Buck Bunny",
            listOf("tracker:udp://tracker.example.org:1337/announce", "dht:dd8255ecdc7ca55fb0bbf81323d87062db1f6d1c"))
        assertTrue(m.startsWith("magnet:?xt=urn:btih:dd8255ecdc7ca55fb0bbf81323d87062db1f6d1c&dn=Big+Buck+Bunny&tr=udp%3A%2F%2Ftracker.example.org"))
        assertTrue(m.endsWith("&kp_file=2"))
        assertTrue(m.contains("opentrackr"))
        // a dht: source is not a tracker
        assertTrue(!m.contains("dht%3A"))
    }

    @Test fun picksTheFilmNotTheSampleOrPoster() {
        val files = listOf("poster.jpg" to 9_000_000L, "Sample/sample.mkv" to 30_000_000L, "Film.mkv" to 1_400_000_000L, "Film.srt" to 90_000L)
        assertEquals(2, Torrents.pickVideo(files))
        // no video at all: the biggest file
        assertEquals(0, Torrents.pickVideo(listOf("a.bin" to 5L, "b.bin" to 1L)))
    }
}
