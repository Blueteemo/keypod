package com.keypod

enum class Act { UP, DOWN, SELECT, BACK, PLAY, NEXT, PREV, LEFT, RIGHT, LIKE, DOWNLOAD, OPTIONS }

/**
 * How fast the wheel is turning, in clicks a second, updated on every movement so speeding up
 * and slowing down are felt at once. A pause longer than [PAUSE_MS] means input was lost or the
 * finger stopped: the speed is forgotten rather than guessed.
 */
class Speed {
    private var rate = 0f
    private var last = -1L
    /** feeds [clicks] of movement at time [t] (ms); returns the gain to apply, or 0 after a pause */
    fun feed(clicks: Float, t: Long): Float {
        if (t < 0) return 1f
        val dt = if (last < 0) -1L else t - last
        last = t
        if (dt < 0 || dt > PAUSE_MS) { rate = 0f; return 0f }
        if (dt == 0L) return gain()
        rate += (kotlin.math.abs(clicks) * 1000f / dt - rate) * 0.5f
        return gain()
    }
    /** one item per click up to [SLOW] clicks a second, then up to [MAX_GAIN] items per click when spun fast */
    fun gain() = (1f + (rate - SLOW) / SLOW).coerceIn(1f, maxGain)
    fun reset() { rate = 0f; last = -1L }

    companion object {
        const val PAUSE_MS = 150L
        const val SLOW = 8f
        /** Settings → Wheel Speed-up: 1 (off), 2 (gentle) or 4 (strong) rows a click at full speed */
        @Volatile var maxGain = 2f
        val GAINS = listOf(1f, 2f, 4f)
    }
}

/** Turns a continuous drag distance into whole wheel ticks, keeping the remainder. */
class Ticker(var step: Float) {
    private var acc = 0f
    private val speed = Speed()
    fun reset() { acc = 0f; speed.reset() }
    /** [t] = event time in ms, -1 = untimed (no acceleration) */
    fun feed(d: Float, t: Long = -1L): Int {
        val g = speed.feed(d / step, t)
        // after a pause the movement since the last event is unknown: start fresh instead of catching up
        if (g == 0f) { acc = 0f; return 0 }
        acc += d * g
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
    private var lastT = -1L
    private val speed = Speed()

    fun reset(x: Float, y: Float) { ax = x; ay = y; heading = Float.NaN; acc = 0f; lastT = -1L; speed.reset() }

    /** [t] = event time in ms, -1 = untimed (no acceleration) */
    fun feed(x: Float, y: Float, t: Long = -1L): Int {
        // input that went missing (a gap in events) is not made up for: pick the path up again from here
        if (t >= 0 && lastT >= 0 && t - lastT > Speed.PAUSE_MS) { ax = x; ay = y; heading = Float.NaN; acc = 0f; speed.reset() }
        if (t >= 0) lastT = t
        val dx = x - ax; val dy = y - ay
        if (dx * dx + dy * dy < minSeg * minSeg) return 0
        val h = kotlin.math.atan2(dy, dx)
        ax = x; ay = y
        var turn = 0f
        if (!heading.isNaN()) {
            var d = h - heading
            if (d > Math.PI) d -= (2 * Math.PI).toFloat()
            if (d < -Math.PI) d += (2 * Math.PI).toFloat()
            // a turn of more than 90° between two segments is a wobble or a reversal, not wheel motion
            if (kotlin.math.abs(d) < Math.PI / 2) turn = d else acc = 0f
        }
        heading = h
        val g = speed.feed(turn / step, t)
        if (g == 0f) return 0
        acc += turn * g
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

/** Word-wraps [s] into lines no wider than [w]; a word longer than a line is split. Never shortens the text. */
fun wrapText(s: String, w: Float, measure: (String) -> Float): List<String> {
    val out = ArrayList<String>()
    var line = ""
    for (word in s.trim().split(Regex("\\s+"))) {
        if (word.isEmpty()) continue
        val joined = if (line.isEmpty()) word else "$line $word"
        if (measure(joined) <= w) { line = joined; continue }
        if (line.isNotEmpty()) out += line
        line = word
        // a single word wider than the line: cut it where it fits
        while (measure(line) > w && line.length > 1) {
            var n = line.length - 1
            while (n > 1 && measure(line.substring(0, n)) > w) n--
            out += line.substring(0, n)
            line = line.substring(n)
        }
    }
    if (line.isNotEmpty() || out.isEmpty()) out += line
    return out
}
