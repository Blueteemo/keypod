package com.keypod

import android.view.KeyEvent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test

class KeyCheckTest {
    private val j = KeyEvent.KEYCODE_J

    @Test fun defaultKeyJustTicks() {
        val learned = mapOf(j to Act.LIKE)
        assertSame(learned, checkKey(Profile.QWERTY, learned, KeyEvent.KEYCODE_DPAD_DOWN, Act.DOWN))
    }

    @Test fun learnedKeyJustTicks() {
        val learned = mapOf(j to Act.DOWN)
        assertSame(learned, checkKey(Profile.QWERTY, learned, j, Act.DOWN))
    }

    @Test fun newKeyIsMergedNotWiped() {
        val got = checkKey(Profile.SCROLL_ASSIST, mapOf(KeyEvent.KEYCODE_X to Act.LIKE), j, Act.DOWN)
        assertEquals(mapOf(KeyEvent.KEYCODE_X to Act.LIKE, j to Act.DOWN), got)
    }

    @Test fun keyDoingSomethingElseIsRebound() {
        // Backspace is Back by default on the Titan; chosen for Select it becomes Select
        val got = checkKey(Profile.SCROLL_ASSIST, emptyMap(), KeyEvent.KEYCODE_DEL, Act.SELECT)
        assertEquals(mapOf(KeyEvent.KEYCODE_DEL to Act.SELECT), got)
        assertEquals(Act.SELECT, keyAct(KeyEvent.KEYCODE_DEL, Profile.SCROLL_ASSIST, got))
    }
}
