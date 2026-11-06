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
