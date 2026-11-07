package com.keypod

import org.junit.Assert.assertEquals
import org.junit.Test

class FiltersTest {
    @Test fun decadeRange() {
        val f = Filters(decade = "1950s", decadeTo = "1970s")
        assertEquals(listOf("1950s", "1960s", "1970s"), f.decades)
        assertEquals("50s\u201370s", f.scope)
        assertEquals(1950..1979, f.years())
        assertEquals("best 60s rock hits", mixQuery(f.copy(genre = "Rock"), "1960s"))
        assertEquals(listOf("2000s"), Filters(decade = "2000s").decades)
        assertEquals("2000s", Filters(decade = "2000s").scope)
        assertEquals(emptyList<String>(), Filters().decades)
    }

    @Test fun takesTurns() {
        assertEquals(listOf(1, 10, 2, 20, 3), interleave(listOf(listOf(1, 2, 3), listOf(10, 20))))
    }

    @Test fun appleDates() {
        val j = """{"results":[{"trackName":"Somebody To Love","artistName":"Queen","releaseDate":"1976-11-12T08:00:00Z","trackTimeMillis":296000},
            {"trackName":"Somebody To Love (Remastered 2011)","artistName":"Queen","releaseDate":"1976-11-12T08:00:00Z"},
            {"trackName":"No date","artistName":"X"}]}"""
        assertEquals(listOf(Dated("Somebody To Love", "Queen", 1976, 296000)), parseDated(j))
    }
}
