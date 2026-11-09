package com.keypod

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.zip.GZIPInputStream

class SourcesTest {
    private fun text(name: String) = GZIPInputStream(javaClass.getResourceAsStream("/$name.json.gz")!!).bufferedReader().readText()

    @Test fun deezerSearch() {
        val hits = Catalog.parse(text("dz_search"))
        assertTrue(hits.size >= 5)
        val creep = hits.first()
        assertEquals("Creep", creep.title)
        assertEquals("Radiohead", creep.artist)
        assertTrue(creep.durationMs > 200_000 && creep.rank > 0 && creep.cover != null)
    }

    @Test fun audiusSearch() {
        val t = Direct.parseAudius(text("audius_search"), "https://host")
        assertTrue(t.size >= 5)
        assertTrue(t.all { it.id.startsWith(Direct.AUDIUS) && it.uri.startsWith("https://host/v1/tracks/") && it.uri.contains("/stream") })
        assertTrue(t.all { it.title.isNotBlank() && it.artist.isNotBlank() })
    }

    @Test fun archiveConcertStreamsMp3() {
        val b = Books.AudioBook("gd1977-05-08.shure57.stevenson.29303.flac16", "Cornell 1977", "Grateful Dead", 0)
        val json = text("ia_gd77")
        val mp3 = Books.parseChapters(b, json, prefix = Direct.ARCHIVE, prefer = listOf("VBR MP3"))
        val flac = Books.parseChapters(b, json, prefix = Direct.ARCHIVE, prefer = listOf("24bit Flac", "Flac"))
        assertTrue(mp3.size >= 10)
        assertTrue(mp3.all { it.uri.endsWith(".mp3") && it.id.startsWith(Direct.ARCHIVE) })
        assertEquals(mp3.size, flac.size)
        assertTrue(flac.all { it.uri.endsWith(".flac") })
        // the FLAC files line up with the streamed songs by title
        assertEquals(mp3.map { it.title }.toSet(), flac.map { it.title }.toSet())
    }
}
