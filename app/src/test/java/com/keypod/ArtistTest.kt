package com.keypod

import com.ctify.player.youtube.YtBrowse
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Test

class ArtistTest {
    private fun card(title: String, sub: String, list: String) = """{"musicTwoRowItemRenderer":{
        "title":{"runs":[{"text":"$title"}]},"subtitle":{"runs":[{"text":"$sub"}]},
        "menu":{"x":{"playlistId":"RDAMPL$list"}},"overlay":{"y":{"playlistId":"$list"}}}}"""

    @Test fun releasesKeepPlaylistAndYearNewestFirst() {
        val root = JSONObject("""{"items":[${card("OK Computer", "Album \u2022 1997", "OLAK5uy_a")},${card("Kid A Mnesia", "Album \u2022 2021", "OLAK5uy_b")},${card("Pablo Honey", "Album \u2022 1993", "OLAK5uy_a")},${card("No list", "Album \u2022 2000", "PLx")}]}""")
        val r = YtBrowse.releases(root)
        assertEquals(listOf("Kid A Mnesia" to "2021", "OK Computer" to "1997"), r.map { it.title to it.year })
        assertEquals("OLAK5uy_b", r[0].playlistId)
    }
}
