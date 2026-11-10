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

    @Test fun fasterSpinsGoFurtherSlowOnesStayOneToOne() {
        // touch events arrive every 16 ms; speed is how far the finger gets between them
        fun clicks(perEvent: Float, events: Int): Int {
            val t = Ticker(10f); var time = 0L
            return (1..events).sumOf { time += 16; t.feed(perEvent, time) }
        }
        val before = Speed.maxGain
        try {
            Speed.maxGain = Speed.GAINS[2]                       // Strong
            assertEquals(39, clicks(1f, 400))                   // 6 clicks a second: one item per click
            val fast = clicks(10f, 40)                           // the same 40 clicks at 60 a second
            assertTrue("fast spin should move more, got $fast", fast > 100)
            Speed.maxGain = Speed.GAINS[1]                       // Gentle: at most twice as far
            assertTrue(clicks(10f, 40) in 60..80)
            Speed.maxGain = Speed.GAINS[0]                       // Off: one item per click however fast
            assertEquals(39, clicks(10f, 40))  // same as slow turning (the first event only sets the start)
        } finally { Speed.maxGain = before }
    }

    @Test fun lostInputIsNotMadeUp() {
        val w = CircleWheel((2 * Math.PI / 12).toFloat(), 5f)
        w.reset(100f, 20f)
        var t = 0L
        val pts = (0..90 step 5).map { d -> val r = Math.toRadians(d.toDouble()); (100 + 80 * Math.cos(r)).toFloat() to (100 + 80 * Math.sin(r)).toFloat() }
        pts.forEach { t += 16; w.feed(it.first, it.second, t) }
        // a 400 ms gap, then the finger is a quarter turn further on: no burst of clicks for the jump
        t += 400
        assertEquals(0, w.feed(100f + 80f * Math.cos(Math.PI).toFloat(), 100f, t))
    }

    @Test fun likeAndDownloadAreBindable() {
        val L = android.view.KeyEvent.KEYCODE_L; val Q = android.view.KeyEvent.KEYCODE_Q
        assertEquals(Act.LIKE, keyAct(L, Profile.SCROLL_ASSIST, emptyMap()))
        assertEquals(Act.DOWNLOAD, keyAct(android.view.KeyEvent.KEYCODE_3, Profile.KEYPAD, emptyMap()))
        val learned = mapOf(Q to Act.LIKE, L to Act.OPTIONS)
        assertEquals(Act.LIKE, keyAct(Q, Profile.QWERTY, learned))
        assertEquals(Act.OPTIONS, keyAct(L, Profile.QWERTY, learned))
        assertEquals(learned, decodeKeys(encodeKeys(learned)))
    }

    @Test fun lyricsWrapWithoutLosingText() {
        val m = { x: String -> x.length.toFloat() } // one unit per character
        assertEquals(listOf("I want to", "hold your", "hand"), wrapText("I want to hold your hand", 10f, m))
        assertEquals(listOf("abcdefghij", "klm"), wrapText("abcdefghijklm", 10f, m))
        assertEquals(listOf(""), wrapText("", 10f, m))
        val long = "And when I touch you I feel happy inside, it's such a feeling"
        assertEquals(long.split(" ").joinToString(""), wrapText(long, 12f, m).joinToString(" ").split(" ").joinToString(""))
    }

    @Test fun filtersBecomeOneSearch() {
        assertEquals("best 90s rock hits", mixQuery(Filters(genre = "Rock", decade = "1990s")))
        assertEquals("best 2000s hits", mixQuery(Filters(decade = "2000s")))
        assertEquals("daft punk", mixQuery(Filters(artist = "daft punk", popular = false)))
        assertEquals("top hits", mixQuery(Filters()))
        assertEquals("90s Rock, most popular songs", Filters(genre = "Rock", decade = "1990s").label)
    }

    @Test fun pickedDecadesMix() {
        val f = Filters(genre = "Rock", decade = "1960s", picked = listOf("1990s", "1960s"))
        assertEquals(listOf("1960s", "1990s"), f.decades)
        assertEquals("60s, 90s", f.scope)
        assertEquals("rnb", tagFor("R&B"))
        assertEquals("shoegaze", tagFor("Shoegaze"))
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
