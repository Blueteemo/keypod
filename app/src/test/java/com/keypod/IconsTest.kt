package com.keypod

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class IconsTest {
    @Test fun allMockIconsPresent() {
        val want = listOf(
            "Cover Flow", "Playlists", "Artists", "Albums", "Songs", "More", "Less", "Genres", "Composers",
            "Compilations", "Audiobooks", "Recently Added", "Smart Playlists", "Downloads", "Music Videos",
            "Search", "Recent", "Mix", "Moods", "Decades", "Live", "Independent", "Artist",
            "Dice", "Heart", "Tower", "Flame", "Globe", "Heard", "Bell", "Stack", "Star", "Link", "Gauge",
            "Film", "Ticket", "Tv", "Puzzle", "Help", "Key", "Moon", "Battery", "Palette", "Cloud", "Podcast",
        )
        assertTrue((want - Icons.NAMES).toString(), Icons.NAMES.containsAll(want))
    }

    @Test fun everyIconParsesAndPathsNormalize() {
        for (n in Icons.NAMES) {
            val ops = Icons.parse(iconSvg(n))
            assertTrue(n, ops.isNotEmpty())
            ops.mapNotNull { it.a["d"] }.forEach { Icons.normalizePath(it) }
        }
    }

    @Test fun packedArcFlagsAreSplit() {
        assertEquals("M 4.6 2.2 a 5 5 0 0 1 0 6", Icons.normalizePath("M4.6 2.2a5 5 0 010 6"))
        assertEquals("a 1.8 1.8 0 1 0 -3.6 0", Icons.normalizePath("a1.8 1.8 0 10-3.6 0"))
        assertEquals("a 6 6 0 1 1 12 0", Icons.normalizePath("a6 6 0 1112 0"))
        assertEquals("c -1.3 -.4 -2.4 .2 -2.6 1.4", Icons.normalizePath("c-1.3-.4-2.4.2-2.6 1.4"))
    }

    @Test fun decadesTextParsed() {
        val t = Icons.parse(iconSvg("Decades")).single { it.tag == "text" }
        assertEquals("90", t.text)
    }

    private fun iconSvg(n: String) = Icons.SVG.getValue(n)
}
