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

/**
 * Click-wheel turning from any drag path: sums the change of direction between path segments,
 * so a circle of any size or position counts and a straight swipe counts nothing.
 * Positive = clockwise on screen (y grows downwards) = scroll down, as on the iPod.
 */
class CircleWheel(var step: Float, var minSeg: Float) {
    private var ax = 0f
    private var ay = 0f
    private var heading = Float.NaN
    private var acc = 0f

    fun reset(x: Float, y: Float) { ax = x; ay = y; heading = Float.NaN; acc = 0f }

    fun feed(x: Float, y: Float): Int {
        val dx = x - ax; val dy = y - ay
        if (dx * dx + dy * dy < minSeg * minSeg) return 0
        val h = kotlin.math.atan2(dy, dx)
        ax = x; ay = y
        if (!heading.isNaN()) {
            var d = h - heading
            if (d > Math.PI) d -= (2 * Math.PI).toFloat()
            if (d < -Math.PI) d += (2 * Math.PI).toFloat()
            // a turn of more than 90° between two segments is a wobble or a reversal, not wheel motion
            if (kotlin.math.abs(d) < Math.PI / 2) acc += d else acc = 0f
        }
        heading = h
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
