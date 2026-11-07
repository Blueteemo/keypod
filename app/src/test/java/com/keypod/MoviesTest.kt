package com.keypod

import org.junit.Assert.assertEquals
import org.junit.Test

class MoviesTest {
    @Test fun addonAddressesBecomeManifests() {
        assertEquals("https://x.io/manifest.json", Movies.normalize("stremio://x.io/manifest.json"))
        assertEquals("https://x.io/a/manifest.json", Movies.normalize(" x.io/a/ "))
        assertEquals("http://y.lan:7000/manifest.json", Movies.normalize("http://y.lan:7000"))
    }

    @Test fun shortSrtTimesArePadded() {
        assertEquals("00:00:03,010 --> 00:00:17,710\nHi", Movies.fixSrt("00:00:03,01 --> 00:00:17,71\nHi"))
        assertEquals("01:02:03,456 --> 01:02:04,500", Movies.fixSrt("01:02:03,456 --> 01:02:04,5"))
    }

    @Test fun archiveDecadeQuery() {
        assertEquals(Movies.CURATED + " AND year:[1940 TO 1949]", Movies.archiveDecade("1940s"))
    }
}
