package com.keypod

import android.view.KeyEvent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WheelTest {
    @Test fun tickerKeepsRemainder() {
        val t = Ticker(10f)
        assertEquals(0, t.feed(6f))
        assertEquals(1, t.feed(6f))   // 12 -> 1 tick, 2 left
        assertEquals(-1, t.feed(-12f)) // -10 -> -1 tick
        assertEquals(3, t.feed(30f))
    }

    @Test fun keypadAndDpadMapToSameActions() {
        assertEquals(Act.UP, keyAct(KeyEvent.KEYCODE_2))
        assertEquals(Act.UP, keyAct(KeyEvent.KEYCODE_DPAD_UP))
        assertEquals(Act.SELECT, keyAct(KeyEvent.KEYCODE_5))
        assertEquals(Act.BACK, keyAct(KeyEvent.KEYCODE_STAR))
        assertEquals(Act.PLAY, keyAct(KeyEvent.KEYCODE_POUND))
        assertEquals(null, keyAct(KeyEvent.KEYCODE_VOLUME_UP)) // volume stays with the system
    }

    @Test fun layoutPicksSplitByRatio() {
        val (w, h) = 1440 to 1440
        val s = podScale(w, h)
        assertEquals(6f, s)
        assertTrue(isSplit(w / s, h / s))          // square Titan
        assertTrue(isSplit(320f, 240f))            // iPod classic
        assertFalse(isSplit(240f, 320f))           // keypad portrait
    }

    @Test fun iPodSortIgnoresThe() {
        assertEquals(listOf("Beatles", "The Cure", "abba").sortedBy(::sortKey), listOf("abba", "Beatles", "The Cure"))
    }
}
