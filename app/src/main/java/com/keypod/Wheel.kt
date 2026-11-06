package com.keypod

import android.view.KeyEvent

enum class Act { UP, DOWN, SELECT, BACK, PLAY, NEXT, PREV, LEFT, RIGHT }

/** Every input source (D-pad, keypad, Scroll Assist, touch) ends up as one of these. */
fun keyAct(code: Int): Act? = when (code) {
    KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_2 -> Act.UP
    KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_8 -> Act.DOWN
    KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER, KeyEvent.KEYCODE_5 -> Act.SELECT
    KeyEvent.KEYCODE_BACK, KeyEvent.KEYCODE_ESCAPE, KeyEvent.KEYCODE_STAR -> Act.BACK
    KeyEvent.KEYCODE_DPAD_LEFT -> Act.LEFT
    KeyEvent.KEYCODE_DPAD_RIGHT -> Act.RIGHT
    KeyEvent.KEYCODE_4, KeyEvent.KEYCODE_MEDIA_PREVIOUS -> Act.PREV
    KeyEvent.KEYCODE_6, KeyEvent.KEYCODE_MEDIA_NEXT -> Act.NEXT
    KeyEvent.KEYCODE_POUND, KeyEvent.KEYCODE_SPACE, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE -> Act.PLAY
    else -> null
}

/** Turns a continuous drag distance into whole wheel ticks, keeping the remainder. */
class Ticker(var step: Float) {
    private var acc = 0f
    fun reset() { acc = 0f }
    fun feed(d: Float): Int {
        acc += d
        val n = (acc / step).toInt()
        acc -= n * step
        return n
    }
}

/** Logical canvas: the short side is always 240 iPod pixels, the long side grows with the screen. */
fun podScale(w: Int, h: Int) = minOf(w, h) / 240f

/** Classic split main menu on landscape and square screens, full-width list on tall ones. */
fun isSplit(lw: Float, lh: Float) = lw >= lh * 0.95f
