package com.ctify.player.youtube

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.zip.GZIPInputStream

class YtSearchTest {
    private fun json(name: String) = JSONObject(GZIPInputStream(javaClass.getResourceAsStream("/yt_$name.json.gz")!!).bufferedReader().readText())

    @Test fun songs() {
        val r = json("s_songs")
        val s = YtSearch.songRows(r)
        assertEquals(20, s.size)
        assertEquals(YtSong("9RfVp-GhKfs", "Creep", "Radiohead", album = "Creep", durationMs = s[0].durationMs, thumbnail = s[0].thumbnail), s[0])
        assertTrue(s[0].durationMs in 230_000L..245_000L)
        assertNotNull(YtSearch.continuation(r))
    }

    @Test fun albums() {
        val a = YtSearch.albumRows(json("s_alb"))
        assertEquals("OK Computer", a[0].title)
        assertTrue(a[0].id.startsWith("OLAK5uy_"))
        assertTrue(a[0].subtitle.contains("1997"))
    }

    @Test fun playlists() {
        val p = YtSearch.playlistRows(json("s_pl"))
        assertTrue(p.size >= 10)
        assertTrue(p.all { it.id.startsWith("PL") || it.id.startsWith("RD") || it.id.startsWith("OLAK") })
    }

    @Test fun genrePage() {
        val sh = YtSearch.shelves(json("rock"))
        val featured = sh.first { it.title == "Featured playlists" }
        assertTrue(featured.playlists.size > 40)
        assertTrue(sh.any { it.title == "Albums" && it.albums.isNotEmpty() })
    }

    @Test fun podcasts() {
        val p = YtSearch.podcastRows(json("podcasts"))
        assertTrue(p.size >= 10)
        assertTrue(p.all { it.id.startsWith("PL") })
    }
}
