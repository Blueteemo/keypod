package com.keypod

import java.util.zip.GZIPInputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Both add-on directories, from saved samples of the real lists. */
class AddonDirectoryTest {
    private fun text(name: String) = GZIPInputStream(javaClass.getResourceAsStream("/$name.json.gz")!!).bufferedReader().readText()

    @Test fun readsTheOfficialArray() {
        val l = Movies.parseDirectory(text("addons_official"), official = true)
        assertEquals(8, l.size)
        assertEquals("Anime Kitsu", l[0].name)
        assertTrue(l.all { it.official && it.url.endsWith("manifest.json") })
        assertTrue("Catalogues" in l[0].gives)
    }

    @Test fun readsTheCommunityObject() {
        val l = Movies.parseDirectory(text("addons_community"), official = false)
        assertEquals(8, l.size)
        assertTrue(l.none { it.official })
        assertTrue(l.any { "Streams" in it.gives })
    }

    @Test fun marksAddonsThatNeedSettingUp() {
        val l = Movies.parseDirectory(text("addons_official"), official = true)
        val setup = l.filter { it.needsSetup }
        assertEquals(2, setup.size)
        assertTrue(setup.all { it.configureUrl.endsWith("/configure") && !it.configureUrl.contains("manifest.json") })
    }
}
