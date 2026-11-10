package com.keypod

import org.junit.Assert.assertEquals
import org.junit.Test

class PaletteTest {
    private fun grey(argb: Int) = argb and 0xFF

    @Test fun lightKeepsEverything() {
        assertEquals(0xFFFFFFFF.toInt(), Pal.map(0xFFFFFFFF.toInt(), Pal.LIGHT))
        assertEquals(0xFF3CB8FF.toInt(), Pal.map(0xFF3CB8FF.toInt(), Pal.LIGHT))
    }

    @Test fun darkTurnsPaperDarkAndInkLight() {
        val paper = Pal.map(0xFFFFFFFF.toInt(), Pal.DARK)
        val ink = Pal.map(0xFF000000.toInt(), Pal.DARK)
        assert(grey(paper) in 20..40) { "paper $paper" }
        assert(grey(ink) > 200) { "ink $ink" }
    }

    @Test fun oledPaperIsTrueBlack() {
        assertEquals(0xFF000000.toInt(), Pal.map(0xFFFFFFFF.toInt(), Pal.OLED))
    }

    @Test fun coloursAndAlphaSurvive() {
        // the selection blue and the heart red are not greys: left alone
        assertEquals(0xFF3CB8FF.toInt(), Pal.map(0xFF3CB8FF.toInt(), Pal.DARK))
        assertEquals(0xFFE5484D.toInt(), Pal.map(0xFFE5484D.toInt(), Pal.OLED))
        assertEquals(0x80, Pal.map(0x80FFFFFF.toInt(), Pal.DARK) ushr 24)
    }

    @Test fun greysKeepTheirOrder() {
        // a lighter grey in the light look stays darker than a darker one once turned over
        val band = grey(Pal.map(0xFFF2F4F7.toInt(), Pal.DARK))
        val sub = grey(Pal.map(0xFF646464.toInt(), Pal.DARK))
        assert(band < sub)
    }
}
