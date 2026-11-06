package com.keypod

enum class Act { UP, DOWN, SELECT, BACK, PLAY, NEXT, PREV, LEFT, RIGHT }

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

/** Classic split main menu on landscape and near-square screens (Titan 2 Elite is 1080x1200), full-width list on tall ones. */
fun isSplit(lw: Float, lh: Float) = lw >= lh * 0.85f

fun time(ms: Long): String { val s = maxOf(0L, ms) / 1000; return "%d:%02d".format(s / 60, s % 60) }

/** iPod ordering: case-insensitive, leading "The " ignored. */
fun sortKey(s: String) = s.trim().lowercase().removePrefix("the ").trimStart()
