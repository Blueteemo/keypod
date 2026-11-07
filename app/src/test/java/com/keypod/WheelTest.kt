package com.keypod

import android.view.InputDevice
import android.view.KeyEvent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WheelTest {
    @Test fun tickerKeepsRemainder() {
        val t = Ticker(10f)
        assertEquals(0, t.feed(6f))
        assertEquals(1, t.feed(6f))
        assertEquals(-1, t.feed(-12f))
        assertEquals(3, t.feed(30f))
    }

    @Test fun circleTurnsTheWheel() {
        fun ticks(points: List<Pair<Float, Float>>): Int {
            val w = CircleWheel((2 * Math.PI / 24).toFloat(), 5f)
            w.reset(points[0].first, points[0].second)
            return points.drop(1).sumOf { w.feed(it.first, it.second) }
        }
        val cw = (0..720 step 5).map { d -> val t = Math.toRadians(d.toDouble()); (100 + 80 * Math.cos(t)).toFloat() to (100 + 80 * Math.sin(t)).toFloat() }
        val n = ticks(cw)
        assertTrue("two clockwise turns ~ 48 clicks, got $n", n in 44..48)
        assertTrue(ticks(cw.reversed()) in -48..-44)                        // anticlockwise scrolls up
        assertEquals(0, ticks((0..60).map { 50f to it * 5f }))              // a straight swipe does nothing
        val small = (0..360 step 10).map { d -> val t = Math.toRadians(d.toDouble()); (10 + 12 * Math.cos(t)).toFloat() to (10 + 12 * Math.sin(t)).toFloat() }
        assertTrue(ticks(small) in 20..24)                                  // circle size doesn't matter
    }

    @Test fun jitterDoesNotTurnTheWheel() {
        val w = CircleWheel((2 * Math.PI / 12).toFloat(), 5f)
        w.reset(0f, 0f)
        // a shaky straight swipe: zig-zags left and right while moving down
        val n = (1..60).sumOf { i -> w.feed(if (i % 2 == 0) 6f else -6f, i * 8f) }
        assertEquals(0, n)
    }

    @Test fun filtersBecomeOneSearch() {
        assertEquals("best 90s rock hits", mixQuery(Filters(genre = "Rock", decade = "1990s")))
        assertEquals("best 2000s hits", mixQuery(Filters(decade = "2000s")))
        assertEquals("daft punk", mixQuery(Filters(artist = "daft punk", popular = false)))
        assertEquals("daft punk music video", mixQuery(Filters(artist = "daft punk", kind = Kind.VIDEOS)))
        assertEquals("top hits", mixQuery(Filters()))
        assertEquals("90s Rock, most popular songs", Filters(genre = "Rock", decade = "1990s").label)
    }

    @Test fun coversAskForTheChosenSize() {
        assertEquals("https://lh3.googleusercontent.com/abc=w600-h600-l90-rj", Art.sized("https://lh3.googleusercontent.com/abc=w120-h120-l90-rj", 600))
        assertEquals("https://lh3.googleusercontent.com/abc=w1200-h1200-l90-rj", Art.sized("https://lh3.googleusercontent.com/abc=s60", 1200))
        assertEquals("https://i.ytimg.com/vi/xyz/sddefault.jpg", Art.sized("https://i.ytimg.com/vi/xyz/hqdefault.jpg?sqp=abc", 600))
        assertEquals("content://media/1", Art.sized("content://media/1", 600))
    }

    @Test fun profilesMapTheirOwnKeys() {
        assertEquals(Act.UP, keyAct(KeyEvent.KEYCODE_2, Profile.KEYPAD, emptyMap()))
        assertEquals(Act.UP, keyAct(KeyEvent.KEYCODE_2, Profile.SCROLL_ASSIST, emptyMap())) // digit nav works on every layout
        assertEquals(Act.UP, keyAct(KeyEvent.KEYCODE_W, Profile.QWERTY, emptyMap()))
        assertEquals(null, keyAct(KeyEvent.KEYCODE_W, Profile.SCROLL_ASSIST, emptyMap())) // letters jump in lists
        assertEquals(Act.BACK, keyAct(KeyEvent.KEYCODE_DEL, Profile.SCROLL_ASSIST, emptyMap()))
        assertEquals(Act.SELECT, keyAct(KeyEvent.KEYCODE_DPAD_CENTER, Profile.KEYPAD, emptyMap()))
        assertEquals(null, keyAct(KeyEvent.KEYCODE_VOLUME_UP, Profile.KEYPAD, emptyMap())) // volume stays with the system
    }

    @Test fun learnedKeysWinAndSurviveEncoding() {
        val learned = mapOf(KeyEvent.KEYCODE_F to Act.PLAY, KeyEvent.KEYCODE_DEL to Act.SELECT)
        assertEquals(learned, decodeKeys(encodeKeys(learned)))
        assertEquals(Act.SELECT, keyAct(KeyEvent.KEYCODE_DEL, Profile.SCROLL_ASSIST, learned))
        assertEquals(emptyMap<Int, Act>(), decodeKeys("junk;5=NOPE"))
    }

    @Test fun detectsLayout() {
        val alpha = listOf(InputDevice.KEYBOARD_TYPE_ALPHABETIC)
        assertEquals(Profile.SCROLL_ASSIST, detectProfile("Unihertz", "Titan 2 Elite", emptyList(), false, Profile.QWERTY))
        assertEquals(Profile.QWERTY, detectProfile("Other", "X", alpha, false, Profile.KEYPAD))
        assertEquals(Profile.SCROLL_ASSIST, detectProfile("Other", "X", alpha, false, Profile.SCROLL_ASSIST)) // Titan build on a Titan-like phone
        assertEquals(Profile.KEYPAD, detectProfile("Sonim", "XP3", listOf(InputDevice.KEYBOARD_TYPE_NON_ALPHABETIC), true, Profile.QWERTY))
        assertEquals(Profile.KEYPAD, detectProfile("Pixel", "7", emptyList(), false, Profile.KEYPAD)) // no keys reported: the build decides
    }

    @Test fun layoutPicksSplitByRatio() {
        val s = podScale(1080, 1200)
        assertEquals(4.5f, s)
        assertTrue(isSplit(1080 / s, 1200 / s))   // Titan 2 Elite
        assertTrue(isSplit(320f, 240f))           // iPod classic
        assertFalse(isSplit(240f, 320f))          // keypad portrait
    }

    @Test fun iPodSortIgnoresThe() {
        assertEquals(listOf("abba", "Beatles", "The Cure"), listOf("Beatles", "The Cure", "abba").sortedBy(::sortKey))
    }
}
