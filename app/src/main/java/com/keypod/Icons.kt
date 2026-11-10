package com.keypod

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Typeface
import androidx.core.graphics.PathParser

/**
 * Drawn menu icons, ported from the 16x16 SVG designs in the docs/previews mocks.
 * The snippets are kept verbatim (so they can be diffed against the mocks) and parsed once into draw ops.
 * "currentColor" draws in the icon colour, "var(--icbg)" / "#fff" in the cut-out colour.
 */
object Icons {
    internal val SVG = linkedMapOf(
        "Cover Flow" to """<path d="M5.5 3h5v9h-5z" fill="currentColor"/><path d="M1 4.5l3-1v8l-3-1zM15 4.5l-3-1v8l3-1z" fill="currentColor" opacity=".55"/><path d="M5.5 13h5" stroke="currentColor" opacity=".35"/>""",
        "Playlists" to """<path d="M1 3.5h8M1 7.5h8M1 11.5h5" stroke="currentColor" stroke-width="1.6" stroke-linecap="round"/><path d="M13.5 3v8.5" stroke="currentColor" stroke-width="1.4"/><path d="M13.5 3c.8 1 2 1.3 2 2.8" stroke="currentColor" stroke-width="1.2" fill="none"/><ellipse cx="11.8" cy="11.8" rx="2" ry="1.6" fill="currentColor"/>""",
        "Artists" to """<circle cx="10.5" cy="5.5" r="3.6" fill="currentColor"/><path d="M8.2 8.2L2.5 14" stroke="currentColor" stroke-width="2.4" stroke-linecap="round"/><path d="M8.6 3.6l3.8 3.8" stroke="var(--icbg)" stroke-width=".8" opacity=".6"/>""",
        "Albums" to """<circle cx="8" cy="8" r="7" fill="currentColor"/><circle cx="8" cy="8" r="4.8" fill="none" stroke="var(--icbg)" stroke-width=".4" opacity=".35"/><circle cx="8" cy="8" r="2.4" fill="var(--icbg)" opacity=".9"/><circle cx="8" cy="8" r=".7" fill="currentColor"/>""",
        "Songs" to """<path d="M9.5 2v9.5" stroke="currentColor" stroke-width="1.6"/><path d="M9.5 2c0 2.2 3.8 2.6 3.8 6" stroke="currentColor" stroke-width="1.5" fill="none" stroke-linecap="round"/><ellipse cx="7" cy="11.8" rx="2.9" ry="2.2" transform="rotate(-20 7 11.8)" fill="currentColor"/>""",
        "More" to """<circle cx="3" cy="8" r="1.6" fill="currentColor"/><circle cx="8" cy="8" r="1.6" fill="currentColor"/><circle cx="13" cy="8" r="1.6" fill="currentColor"/>""",
        "Less" to """<path d="M3 10l5-5 5 5" stroke="currentColor" stroke-width="1.8" fill="none" stroke-linecap="round" stroke-linejoin="round"/>""",
        "Genres" to """<path d="M9 7l5-5.5" stroke="currentColor" stroke-width="1.6" stroke-linecap="round"/><path d="M13 1l2 2" stroke="currentColor" stroke-width="2"/><path d="M8.4 5.6c-1.3-.4-2.4.2-2.6 1.4-1.8-.5-4 .7-4.6 3-.6 2.4 1 4.4 3.3 4.6 2.2.2 3.9-1.4 3.6-3.2 1.2-.2 2-1.3 1.6-2.6z" fill="currentColor"/><circle cx="5.8" cy="9.8" r="1.1" fill="var(--icbg)" opacity=".85"/><path d="M4 12.2l2.2-2.2" stroke="var(--icbg)" stroke-width=".6" opacity=".7"/>""",
        "Composers" to """<path d="M14.5 1.5C9 2.5 5.5 6.5 4 12l1 1c5-2 8.5-5.5 9.5-11.5z" fill="currentColor"/><path d="M4 12L2 14.5" stroke="currentColor" stroke-width="1.4" stroke-linecap="round"/><path d="M12.5 3.5L5.5 11" stroke="var(--icbg)" stroke-width=".7" opacity=".7"/>""",
        "Compilations" to """<rect x="5" y="1.5" width="9.5" height="9.5" rx="1" fill="currentColor" opacity=".45"/><rect x="3.2" y="3.2" width="9.5" height="9.5" rx="1" fill="currentColor" opacity=".7"/><rect x="1.5" y="5" width="9.5" height="9.5" rx="1" fill="currentColor"/><circle cx="6.25" cy="9.75" r="2.2" fill="var(--icbg)" opacity=".85"/>""",
        "Audiobooks" to """<path d="M8 4.2C6 2.8 3.5 2.6 1 3.2v9.6c2.5-.6 5-.4 7 1 2-1.4 4.5-1.6 7-1V3.2c-2.5-.6-5-.4-7 1z" fill="currentColor"/><path d="M8 4.2v9.6" stroke="var(--icbg)" stroke-width=".9"/><path d="M2.8 5.6c1.4-.2 2.8 0 3.9.6M2.8 8c1.4-.2 2.8 0 3.9.6M9.3 6.2c1.1-.6 2.5-.8 3.9-.6M9.3 8.6c1.1-.6 2.5-.8 3.9-.6" stroke="var(--icbg)" stroke-width=".6" opacity=".7" fill="none"/>""",
        "Recently Added" to """<circle cx="7" cy="9" r="5.6" fill="none" stroke="currentColor" stroke-width="1.6"/><path d="M7 5.8V9l2.2 1.4" stroke="currentColor" stroke-width="1.4" fill="none" stroke-linecap="round"/><path d="M13 .8v5M10.5 3.3h5" stroke="currentColor" stroke-width="1.6" stroke-linecap="round"/>""",
        "Smart Playlists" to """<path d="M1 4h7M1 8h6M1 12h5" stroke="currentColor" stroke-width="1.6" stroke-linecap="round"/><path d="M12.2 5.5l.9 2.4 2.4.9-2.4.9-.9 2.4-.9-2.4-2.4-.9 2.4-.9z" fill="currentColor"/><path d="M13.8 1.2l.4 1 1 .4-1 .4-.4 1-.4-1-1-.4 1-.4z" fill="currentColor"/>""",
        "Downloads" to """<path d="M8 1.5v8" stroke="currentColor" stroke-width="1.8" stroke-linecap="round"/><path d="M4.5 6.5L8 10l3.5-3.5" stroke="currentColor" stroke-width="1.8" fill="none" stroke-linecap="round" stroke-linejoin="round"/><path d="M1.5 10.5v3h13v-3" stroke="currentColor" stroke-width="1.6" fill="none" stroke-linecap="round" stroke-linejoin="round"/>""",
        "Music Videos" to """<rect x="1" y="2.5" width="14" height="9.5" rx="1.4" fill="currentColor"/><path d="M6.5 4.8v5l4-2.5z" fill="var(--icbg)"/><path d="M4.5 14h7" stroke="currentColor" stroke-width="1.5" stroke-linecap="round"/>""",
        "Search" to """<circle cx="6.5" cy="6.5" r="4.6" fill="none" stroke="currentColor" stroke-width="1.8"/><path d="M10 10l4.5 4.5" stroke="currentColor" stroke-width="2" stroke-linecap="round"/>""",
        "Recent" to """<circle cx="8" cy="8" r="6.2" fill="none" stroke="currentColor" stroke-width="1.6"/><path d="M8 4.6V8l2.4 1.6" stroke="currentColor" stroke-width="1.5" fill="none" stroke-linecap="round"/>""",
        "Mix" to """<path d="M1 4.5h3.5l6 7H15M1 11.5h3.5l2.2-2.6M9.3 6.1l1.2-1.6H15" stroke="currentColor" stroke-width="1.6" fill="none" stroke-linecap="round" stroke-linejoin="round"/><path d="M13 2.5l2 2-2 2M13 9.5l2 2-2 2" stroke="currentColor" stroke-width="1.5" fill="none" stroke-linecap="round" stroke-linejoin="round"/>""",
        "Moods" to """<circle cx="8" cy="8" r="6.5" fill="currentColor"/><circle cx="5.8" cy="6.5" r="1" fill="var(--icbg)"/><circle cx="10.2" cy="6.5" r="1" fill="var(--icbg)"/><path d="M4.8 9.6c1.6 2.2 4.8 2.2 6.4 0" stroke="var(--icbg)" stroke-width="1.3" fill="none" stroke-linecap="round"/>""",
        "Decades" to """<rect x="1.5" y="2.5" width="13" height="12" rx="1.5" fill="none" stroke="currentColor" stroke-width="1.5"/><path d="M1.5 6h13" stroke="currentColor" stroke-width="1.5"/><path d="M5 1v3M11 1v3" stroke="currentColor" stroke-width="1.6" stroke-linecap="round"/><text x="8" y="12.6" font-size="5.5" font-weight="bold" text-anchor="middle" fill="currentColor">90</text>""",
        "Live" to """<path d="M2.5 13.5h11" stroke="currentColor" stroke-width="1.6" stroke-linecap="round"/><path d="M4 13.5V9.5h8v4" fill="currentColor"/><circle cx="8" cy="5" r="2.2" fill="currentColor"/><path d="M3 4.5C3 2.5 5 1 8 1s5 1.5 5 3.5" stroke="currentColor" stroke-width="1.2" fill="none" opacity=".6"/>""",
        "Independent" to """<path d="M1.5 9.5c0-4 2.9-7 6.5-7s6.5 3 6.5 7" stroke="currentColor" stroke-width="1.7" fill="none"/><rect x="1" y="9" width="3.5" height="5.5" rx="1" fill="currentColor"/><rect x="11.5" y="9" width="3.5" height="5.5" rx="1" fill="currentColor"/>""",
        "Artist" to """<circle cx="8" cy="5" r="3.2" fill="currentColor"/><path d="M2 15c.6-3.4 3-5.2 6-5.2s5.4 1.8 6 5.2z" fill="currentColor"/>""",
        "Dice" to """<rect x="1.5" y="1.5" width="13" height="13" rx="3" fill="currentColor"/><circle cx="5" cy="5" r="1.3" fill="var(--icbg)"/><circle cx="11" cy="11" r="1.3" fill="var(--icbg)"/><circle cx="8" cy="8" r="1.3" fill="var(--icbg)"/><circle cx="11" cy="5" r="1.3" fill="var(--icbg)"/><circle cx="5" cy="11" r="1.3" fill="var(--icbg)"/>""",
        "Heart" to """<path d="M8 14.2S1.2 10 1.2 5.6C1.2 3.3 3 1.8 4.9 1.8c1.3 0 2.4.7 3.1 1.8.7-1.1 1.8-1.8 3.1-1.8 1.9 0 3.7 1.5 3.7 3.8C14.8 10 8 14.2 8 14.2z" fill="currentColor"/>""",
        "Tower" to """<path d="M8 6.5L4.5 15M8 6.5L11.5 15M5.6 12.4h4.8" stroke="currentColor" stroke-width="1.5" fill="none" stroke-linecap="round"/><circle cx="8" cy="5.2" r="1.6" fill="currentColor"/><path d="M4.6 2.2a5 5 0 000 6M11.4 2.2a5 5 0 010 6M2.4.8a8 8 0 000 8.8M13.6.8a8 8 0 010 8.8" stroke="currentColor" stroke-width="1.2" fill="none" stroke-linecap="round"/>""",
        "Flame" to """<path d="M8 15c3 0 5.2-2.1 5.2-5.1 0-3.2-2.6-4.6-3.2-8.4-2 1.2-3 3.3-2.8 5.4-.9-.5-1.6-1.6-1.7-2.7-1.6 1.4-2.7 3.4-2.7 5.7C2.8 12.9 5 15 8 15z" fill="currentColor"/><path d="M8 13.6c1.3 0 2.2-.9 2.2-2.2 0-1.4-1.1-2-1.4-3.6-1 .8-2.9 2-2.9 3.6 0 1.3.9 2.2 2.1 2.2z" fill="var(--icbg)" opacity=".75"/>""",
        "Globe" to """<circle cx="8" cy="8" r="6.6" fill="none" stroke="currentColor" stroke-width="1.5"/><ellipse cx="8" cy="8" rx="2.8" ry="6.6" fill="none" stroke="currentColor" stroke-width="1.2"/><path d="M1.6 6h12.8M1.6 10h12.8" stroke="currentColor" stroke-width="1.2"/>""",
        "Heard" to """<path d="M7 2.5v8" stroke="currentColor" stroke-width="1.6"/><ellipse cx="5" cy="11" rx="2.6" ry="2" transform="rotate(-20 5 11)" fill="currentColor"/><path d="M7 2.5l4 1.2v2L7 4.5" fill="currentColor"/><path d="M11.5 8.5a3 3 0 010 4M13.6 7a5.6 5.6 0 010 7" stroke="currentColor" stroke-width="1.3" fill="none" stroke-linecap="round"/>""",
        "Bell" to """<path d="M3 11.5h10l-1.4-2V6.4a3.6 3.6 0 00-7.2 0v3.1z" fill="currentColor"/><path d="M6.5 13a1.5 1.5 0 003 0" stroke="currentColor" stroke-width="1.4" fill="none"/>""",
        "Stack" to """<rect x="1.5" y="5.5" width="13" height="9" rx="1.5" fill="currentColor"/><path d="M3 3.5h10M4.5 1.5h7" stroke="currentColor" stroke-width="1.4" stroke-linecap="round"/>""",
        "Star" to """<path d="M8 1.2l2 4.3 4.7.5-3.5 3.2 1 4.6L8 11.5l-4.2 2.3 1-4.6L1.3 6l4.7-.5z" fill="currentColor"/>""",
        "Link" to """<path d="M2 4a10 10 0 0110 10M2 8a6 6 0 016 6" stroke="currentColor" stroke-width="1.7" fill="none" stroke-linecap="round"/><circle cx="3" cy="13" r="1.6" fill="currentColor"/><path d="M12.5 1v5M10 3.5h5" stroke="currentColor" stroke-width="1.5" stroke-linecap="round"/>""",
        "Gauge" to """<path d="M2 12a6 6 0 1112 0" stroke="currentColor" stroke-width="1.7" fill="none" stroke-linecap="round"/><path d="M8 12l3.2-4" stroke="currentColor" stroke-width="1.8" stroke-linecap="round"/><circle cx="8" cy="12" r="1.4" fill="currentColor"/>""",
        "Ticket" to """<path d="M1.5 4h13v2.4a1.6 1.6 0 000 3.2V12h-13V9.6a1.6 1.6 0 000-3.2z" fill="currentColor"/><path d="M10.5 4.5v7" stroke="var(--icbg)" stroke-width=".9" stroke-dasharray="1.2 1"/>""",
        "Tv" to """<rect x="1" y="3.5" width="14" height="9.5" rx="1.6" fill="currentColor"/><path d="M5.5.8L8 3.3 10.5.8" stroke="currentColor" stroke-width="1.3" fill="none" stroke-linecap="round"/><path d="M5.5 15h5" stroke="currentColor" stroke-width="1.4" stroke-linecap="round"/>""",
        "Puzzle" to """<path d="M2 5h3.2a1.8 1.8 0 113.6 0H12v3.2a1.8 1.8 0 110 3.6V15H8.8a1.8 1.8 0 10-3.6 0H2z" fill="currentColor"/>""",
        "Help" to """<circle cx="8" cy="8" r="6.8" fill="currentColor"/><path d="M6 6.2a2 2 0 113 1.7c-.7.4-1 .8-1 1.6" stroke="var(--icbg)" stroke-width="1.5" fill="none" stroke-linecap="round"/><circle cx="8" cy="11.8" r=".9" fill="var(--icbg)"/>""",
        "Film" to """<rect x="1.5" y="2" width="13" height="12" rx="1.2" fill="currentColor"/><path d="M4 2v12M12 2v12" stroke="var(--icbg)" stroke-width=".8"/><path d="M2.3 4.5h1M2.3 7h1M2.3 9.5h1M2.3 12h1M12.7 4.5h1M12.7 7h1M12.7 9.5h1M12.7 12h1" stroke="var(--icbg)" stroke-width="1.1"/>""",
        "Key" to """<rect x="1" y="4" width="14" height="9" rx="1.6" fill="currentColor"/><path d="M3.5 7h1M6 7h1M8.5 7h1M11 7h1.5M4.5 10h7" stroke="var(--icbg)" stroke-width="1.2" stroke-linecap="round"/>""",
        "Moon" to """<path d="M10.5 1.5a6.5 6.5 0 104 11.2A5.5 5.5 0 0110.5 1.5z" fill="currentColor"/>""",
        "Battery" to """<rect x="1" y="4.5" width="12.5" height="7" rx="1.4" fill="none" stroke="currentColor" stroke-width="1.4"/><rect x="2.8" y="6.2" width="5.5" height="3.6" fill="currentColor"/><path d="M14.5 6.8v2.4" stroke="currentColor" stroke-width="1.6" stroke-linecap="round"/>""",
        "Palette" to """<path d="M8 1.2C4.2 1.2 1.2 4 1.2 7.6c0 3.4 2.8 6.6 6.2 6.6 1.3 0 1.6-.9 1.1-1.7-.5-.9 0-1.9 1.1-1.9h1.6c2.2 0 3.6-1.6 3.6-3.6C14.8 3.8 11.8 1.2 8 1.2z" fill="currentColor"/><circle cx="4.6" cy="7.4" r="1.1" fill="var(--icbg)"/><circle cx="6.8" cy="4.4" r="1.1" fill="var(--icbg)"/><circle cx="10.2" cy="4.6" r="1.1" fill="var(--icbg)"/>""",
        "Cloud" to """<path d="M4.5 13h7.5a3.2 3.2 0 00.4-6.4A4.5 4.5 0 003.8 7.4 2.8 2.8 0 004.5 13z" fill="currentColor"/><path d="M2 2l12 12" stroke="currentColor" stroke-width="1.6" stroke-linecap="round"/>""",
        "Podcast" to """<circle cx="8" cy="6.5" r="2.2" fill="currentColor"/><path d="M8 9.5v5" stroke="currentColor" stroke-width="2" stroke-linecap="round"/><path d="M4.2 10.4a5 5 0 117.6 0M2.4 12.2a7.6 7.6 0 1111.2 0" stroke="currentColor" stroke-width="1.3" fill="none" stroke-linecap="round"/>""",
    )

    val NAMES: Set<String> = SVG.keys

    /** One SVG element: [tag] plus its attributes; the path is parsed on first draw. */
    internal class Op(val tag: String, val a: Map<String, String>, val text: String) {
        val path: Path? by lazy { a["d"]?.let { PathParser.createPathFromPathData(normalizePath(it)) } }
        fun f(k: String) = a[k]?.toFloat() ?: 0f
    }

    private val ops = HashMap<String, List<Op>>()
    private val paint by lazy { Paint(Paint.ANTI_ALIAS_FLAG) }
    private val textPaint by lazy {
        Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = Typeface.DEFAULT_BOLD; textAlign = Paint.Align.CENTER }
    }
    private val dashes = HashMap<String, DashPathEffect>()

    internal fun parse(svg: String): List<Op> =
        Regex("""<(\w+)([^>]*?)/?>(?:([^<]*)</\1>)?""").findAll(svg).map { m ->
            Op(m.groupValues[1], Regex("""([\w-]+)="([^"]*)"""").findAll(m.groupValues[2])
                .associate { it.groupValues[1] to it.groupValues[2] }, m.groupValues[3])
        }.toList()

    /** Re-emits path data space-separated: PathParser misreads packed arc flags such as "a5 5 0 010 6". */
    internal fun normalizePath(d: String): String {
        val num = Regex("""[-+]?(?:\d+\.?\d*|\.\d+)(?:[eE][-+]?\d+)?""")
        val out = StringBuilder()
        var cmd = ' '
        var arg = 0
        var i = 0
        while (i < d.length) {
            val ch = d[i]
            when {
                ch.isLetter() -> { cmd = ch; arg = 0; out.append(ch).append(' '); i++ }
                ch == ' ' || ch == ',' -> i++
                (cmd == 'a' || cmd == 'A') && arg % 7 in 3..4 -> { out.append(ch).append(' '); arg++; i++ }
                else -> {
                    val m = num.matchAt(d, i) ?: error("bad path data at $i: $d")
                    out.append(m.value).append(' '); arg++; i = m.range.last + 1
                }
            }
        }
        return out.toString().trim()
    }

    /** Draws [name] in a [size]-square at [l],[t] in [color]; [cut] fills the holes inside an icon (the row's background). */
    fun draw(c: Canvas, name: String, l: Float, t: Float, size: Float, color: Int, cut: Int) {
        val list = ops.getOrPut(name) { parse(SVG[name] ?: return) }
        val k = size / 16f
        c.save()
        c.translate(l, t)
        c.scale(k, k)
        for (op in list) {
            val opacity = op.a["opacity"]?.toFloat() ?: 1f
            fun ink(v: String?) = when (v) {
                null, "none" -> null
                "currentColor" -> color
                else -> cut
            }?.let { Color.argb((Color.alpha(it) * opacity).toInt(), Color.red(it), Color.green(it), Color.blue(it)) }
            val stroke = ink(op.a["stroke"])
            // SVG fills by default, but every stroked snippet without a fill is a bare line or meant unfilled
            val fill = ink(op.a["fill"] ?: if (stroke == null) "currentColor" else "none")
            if (op.tag == "text") {
                // drawn unscaled: tiny text sizes under a scaled canvas render badly
                c.save()
                c.scale(1 / k, 1 / k)
                textPaint.color = fill ?: color
                textPaint.textSize = op.f("font-size") * k
                c.drawText(op.text, op.f("x") * k, op.f("y") * k, textPaint)
                c.restore()
                continue
            }
            val rot = op.a["transform"]?.let { Regex("""rotate\(([-\d.]+)""").find(it)?.groupValues?.get(1)?.toFloat() }
            if (rot != null) { c.save(); c.rotate(rot, op.f("cx"), op.f("cy")) }
            if (fill != null) shape(c, op, paint.style(Paint.Style.FILL, fill))
            if (stroke != null) shape(c, op, paint.style(Paint.Style.STROKE, stroke).apply {
                strokeWidth = op.a["stroke-width"]?.toFloat() ?: 1f
                strokeCap = if (op.a["stroke-linecap"] == "round") Paint.Cap.ROUND else Paint.Cap.BUTT
                strokeJoin = if (op.a["stroke-linejoin"] == "round") Paint.Join.ROUND else Paint.Join.MITER
                pathEffect = op.a["stroke-dasharray"]?.let { d ->
                    dashes.getOrPut(d) { DashPathEffect(d.split(' ', ',').map { it.toFloat() }.toFloatArray(), 0f) }
                }
            })
            if (rot != null) c.restore()
        }
        c.restore()
    }

    private fun Paint.style(s: Paint.Style, argb: Int) = apply { style = s; color = argb; pathEffect = null }

    private fun shape(c: Canvas, op: Op, p: Paint) {
        when (op.tag) {
            "path" -> c.drawPath(op.path!!, p)
            "circle" -> c.drawCircle(op.f("cx"), op.f("cy"), op.f("r"), p)
            "ellipse" -> c.drawOval(op.f("cx") - op.f("rx"), op.f("cy") - op.f("ry"),
                op.f("cx") + op.f("rx"), op.f("cy") + op.f("ry"), p)
            "rect" -> {
                val x = op.f("x"); val y = op.f("y"); val r = op.f("rx")
                c.drawRoundRect(x, y, x + op.f("width"), y + op.f("height"), r, r, p)
            }
        }
    }
}
