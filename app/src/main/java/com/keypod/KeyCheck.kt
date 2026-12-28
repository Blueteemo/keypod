package com.keypod

import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.view.KeyEvent

/** Key Check's choice: [code] now does [act]. A key that already does it changes nothing; other learned keys stay. */
fun checkKey(p: Profile, learned: Map<Int, Act>, code: Int, act: Act): Map<Int, Act> =
    if (keyAct(code, p, learned) == act) learned else learned + (code to act)

/** Welcome 3/7: press the key you want for Down, Up, Select and Back; holding a key keeps the phone's default. */
class KeyCheck(private val c: Controls, private val name: (Int) -> String, private val next: () -> Unit) : Custom(uiText("Keys \u00B7 3/7")) {
    private val steps = listOf(Act.DOWN to uiText("Down"), Act.UP to uiText("Up"), Act.SELECT to uiText("Select"), Act.BACK to uiText("Back"))
    private val ticks = ArrayList<String>()
    private val used = HashSet<Int>()
    private var holding = false
    private val finished get() = ticks.size >= steps.size

    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 11f }
    private val capText = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = Typeface.DEFAULT_BOLD; textSize = 16f; color = 0xFF14141A.toInt() }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val r = RectF()

    /** Raw keys from MainActivity while this screen is on top: the key itself counts, not what it does yet. */
    fun key(code: Int, e: KeyEvent, v: PodView): Boolean {
        if (e.action == KeyEvent.ACTION_DOWN) {
            if (e.repeatCount == 1 && !finished) { holding = true; mark(null, v) }
            return true
        }
        if (holding) { holding = false; return true }
        if (finished) when (c.act(code)) { Act.SELECT -> next(); Act.BACK -> v.back(); else -> {} }
        else if (code !in used) mark(code, v) // one key can't be two of the essentials
        return true
    }

    private fun mark(code: Int?, v: PodView) {
        val (act, label) = steps[ticks.size]
        if (code != null) { c.learned = checkKey(c.profile, c.learned, code, act); used += code }
        ticks += "\u2713 $label" + (code?.let { " (${name(it)})" } ?: "")
        v.app.tick(); v.invalidate()
    }

    /** Touch: a tap keeps the default for this key, then continues; the title bar goes back. */
    override fun act(a: Act, v: PodView) {
        when (a) {
            Act.BACK -> v.back()
            Act.SELECT -> if (finished) next() else mark(null, v)
            else -> {}
        }
    }

    override fun draw(c: Canvas, v: PodView, k: Skin, w: Float, top: Float, h: Float) {
        val ah = h - top
        fun say(s: String, y: Float, color: Int, size: Float = 11f) {
            line.color = color; line.textSize = size; c.drawText(s, (w - line.measureText(s)) / 2, y, line)
        }
        var y: Float
        if (!finished) {
            say(uiText("Press the key you want for"), top + ah * 0.22f, 0xFF333333.toInt())
            val label = steps[ticks.size].second
            val cw = maxOf(64f, capText.measureText(label) + 30f); val cy = top + ah * 0.38f
            // a key cap: grey edge, thicker at the bottom, white-to-grey top
            r.set((w - cw) / 2, cy - 18f, (w + cw) / 2, cy + 20f)
            fill.shader = null; fill.color = 0xFFB9C0C8.toInt(); c.drawRoundRect(r, 8f, 8f, fill)
            r.inset(1f, 1f); r.bottom -= 2f
            fill.shader = LinearGradient(0f, r.top, 0f, r.bottom, 0xFFFFFFFF.toInt(), 0xFFE8EBEF.toInt(), Shader.TileMode.CLAMP)
            c.drawRoundRect(r, 7f, 7f, fill); fill.shader = null
            c.drawText(label, (w - capText.measureText(label)) / 2, r.centerY() + 6f, capText)
            say(uiText("Hold it to keep the phone's default"), top + ah * 0.56f, 0xFF8A8A8A.toInt(), 10f)
            y = top + ah * 0.70f
        } else {
            say(uiText("\u2713 Your keys work"), top + ah * 0.32f, 0xFF2A69D3.toInt(), 18f)
            say(uiText("Select to continue"), h - 16f, 0xFF8A8A8A.toInt(), 10f)
            y = top + ah * 0.46f
        }
        for (t in ticks) { say(t, y, 0xFF3F8F2F.toInt(), 10.5f); y += 14f }
    }
}
