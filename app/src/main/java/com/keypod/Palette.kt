package com.keypod

import android.content.Context
import kotlin.math.max
import kotlin.math.min

/**
 * The default look's light, dark and OLED (pure black) palettes. Drawing code passes the classic
 * (light) colour through [c]: whites, greys and black are turned over, colours (selection blue,
 * hearts, progress) stay as they are. Rockbox styles bring their own colours and skip this.
 */
object Pal {
    const val LIGHT = 0
    const val DARK = 1
    const val OLED = 2
    val NAMES = listOf("iPod Classic", "iPod Classic Dark", "iPod Classic OLED")

    var mode = LIGHT
        private set

    fun load(ctx: Context) { mode = ctx.getSharedPreferences("keypod", Context.MODE_PRIVATE).getInt("pal", LIGHT) }
    fun set(ctx: Context, m: Int) { mode = m; ctx.getSharedPreferences("keypod", Context.MODE_PRIVATE).edit().putInt("pal", m).apply() }

    fun c(classic: Long): Int = map(classic.toInt(), mode)
    fun c(classic: Int): Int = map(classic, mode)

    /** pure, for the unit test: a neutral colour's lightness is turned over, a coloured one is kept */
    fun map(argb: Int, mode: Int): Int {
        if (mode == LIGHT) return argb
        val a = argb ushr 24; val r = (argb shr 16) and 0xFF; val g = (argb shr 8) and 0xFF; val b = argb and 0xFF
        if (max(r, max(g, b)) - min(r, min(g, b)) > 40) return argb
        val l = (r * 0.299f + g * 0.587f + b * 0.114f) / 255f
        // dark: white paper becomes #1C1D20-ish grey, black ink near-white; OLED: white becomes true black
        val nl = if (mode == DARK) 0.11f + (1f - l) * 0.80f else (1f - l) * 0.92f
        val v = (nl * 255f).toInt().coerceIn(0, 255)
        // a hint of blue keeps the dark greys from looking muddy
        val bb = if (mode == DARK) (v + 4).coerceAtMost(255) else v
        return (a shl 24) or (v shl 16) or (v shl 8) or bb
    }

    val dark get() = mode != LIGHT
}

/** Playlist colours (chosen by the user) and genre colours (fixed, from the name). */
object Tints {
    val NAMES = listOf("None", "Red", "Orange", "Yellow", "Green", "Teal", "Blue", "Purple", "Pink", "Grey")
    private val COLORS = listOf(0, 0xFFE5484D, 0xFFF2994A, 0xFFE8C33A, 0xFF3FAE6A, 0xFF2AA7B6, 0xFF3C8CE7, 0xFF8A5BD6, 0xFFE05A9A, 0xFF8A929C).map { it.toInt() }
    private lateinit var ctx: Context
    fun init(c: Context) { ctx = c.applicationContext }
    private val p get() = ctx.getSharedPreferences("playlist_colours", Context.MODE_PRIVATE)

    fun index(playlist: String) = p.getInt(playlist, 0)
    /** the playlist's colour, null for None */
    fun of(playlist: String): Int? = COLORS[index(playlist).coerceIn(0, COLORS.size - 1)].takeIf { it != 0 }
    fun set(playlist: String, i: Int) = p.edit().putInt(playlist, i).apply()
    fun rename(from: String, to: String) { val i = index(from); p.edit().remove(from).putInt(to, i).apply() }
    fun remove(playlist: String) = p.edit().remove(playlist).apply()

    /** a genre keeps the same colour everywhere (well-known ones hand-picked, the rest from the name) */
    fun genre(name: String): Int = GENRE[name.lowercase()] ?: COLORS[1 + Math.floorMod(name.lowercase().hashCode(), COLORS.size - 1)]
    private val GENRE = mapOf(
        "pop" to 0xFFE05A9A, "rock" to 0xFFE5484D, "hip-hop" to 0xFF8A5BD6, "hip hop" to 0xFF8A5BD6, "r&b" to 0xFFC06BD6, "soul" to 0xFFF2994A,
        "electronic" to 0xFF2AA7B6, "dance" to 0xFF3C8CE7, "house" to 0xFF4B5BD6, "indie" to 0xFF3FAE6A, "metal" to 0xFF59626E, "punk" to 0xFFD9534F,
        "jazz" to 0xFFE8C33A, "blues" to 0xFF3A6FD8, "classical" to 0xFFB5935A, "folk" to 0xFF8AA64A, "country" to 0xFFC58A3A, "reggae" to 0xFF3FAA4A,
        "latin" to 0xFFF06A3A, "ambient" to 0xFF7FB8C9, "alternative" to 0xFF5FA36B, "funk" to 0xFFE0702E, "disco" to 0xFFD65AC8, "techno" to 0xFF3E7FA8,
    ).mapValues { it.value.toInt() }
}
