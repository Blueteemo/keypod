package com.keypod

import android.graphics.Canvas
import android.graphics.Paint
import com.ctify.player.player.PlayerHub
import com.ctify.player.player.fx.RainPreset
import com.ctify.player.player.sound.EqMode
import com.ctify.player.player.sound.RgMode
import com.ctify.player.player.sound.SoundSettings
import kotlin.math.roundToInt

/** One value on a bar, turned with the wheel, like Rockbox's setting screens; select or menu leaves. */
class Adjust(
    title: String,
    private val min: Float, private val max: Float, private val step: Float,
    private val label: (Float) -> String,
    private val get: () -> Float, private val set: (Float) -> Unit,
) : Custom(title) {
    private val big = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 22f; isFakeBoldText = true; color = 0xFF1A1A1A.toInt() }
    private val bar = Paint(Paint.ANTI_ALIAS_FLAG)

    override fun draw(c: Canvas, v: PodView, k: Skin, w: Float, top: Float, h: Float) {
        val value = get()
        val s = label(value)
        val cy = top + (h - top) / 2
        c.drawText(s, (w - big.measureText(s)) / 2, cy - 14f, big)
        bar.color = 0xFFD6D9DE.toInt(); c.drawRoundRect(20f, cy, w - 20f, cy + 10f, 5f, 5f, bar)
        val f = ((value - min) / (max - min)).coerceIn(0f, 1f)
        bar.color = 0xFF2A69D3.toInt(); c.drawRoundRect(20f, cy, 20f + (w - 40f) * f, cy + 10f, 5f, 5f, bar)
        // a mark where "off" / centre sits, when it isn't an end
        if (min < 0f && max > 0f) { bar.color = 0xFF8A8F96.toInt(); val x = 20f + (w - 40f) * (-min / (max - min)); c.drawRect(x - 1f, cy - 3f, x + 1f, cy + 13f, bar) }
    }

    override fun act(a: Act, v: PodView) {
        when (a) {
            Act.DOWN, Act.NEXT, Act.RIGHT -> set(((get() + step) / step).roundToInt() * step).let { set(get().coerceIn(min, max)) }
            Act.UP, Act.PREV, Act.LEFT -> set(((get() - step) / step).roundToInt() * step).let { set(get().coerceIn(min, max)) }
            Act.SELECT, Act.BACK -> v.back()
            else -> {}
        }
        v.invalidate()
    }
}

/** The 10-band equalizer as a bar graph: the wheel raises or lowers a band, select or next moves on. */
class EqScreen : Custom(uiText("Equalizer")) {
    private val freqs = listOf("31", "62", "125", "250", "500", "1k", "2k", "4k", "8k", "16k")
    private var band = 0
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val t = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 9f; color = 0xFF6A6E75.toInt() }

    override fun draw(c: Canvas, v: PodView, k: Skin, w: Float, top: Float, h: Float) {
        val g = SoundSettings.eq.value.graphic
        val y0 = top + 26f; val y1 = h - 22f; val mid = (y0 + y1) / 2
        val bw = (w - 20f) / 10f
        val head = "${freqs[band]} Hz  " + "%+.1f dB".format(g[band])
        t.textSize = 12f; t.color = 0xFF1A1A1A.toInt(); c.drawText(head, (w - t.measureText(head)) / 2, top + 16f, t)
        t.textSize = 9f; t.color = 0xFF6A6E75.toInt()
        p.color = 0xFFC9CDD3.toInt(); c.drawRect(10f, mid - 0.5f, w - 10f, mid + 0.5f, p)
        g.forEachIndexed { i, db ->
            val x = 10f + i * bw + bw * 0.2f
            val y = mid - (db / 12f) * (mid - y0)
            p.color = if (i == band) 0xFF2A69D3.toInt() else 0xFF9AA3AE.toInt()
            c.drawRect(x, minOf(y, mid), x + bw * 0.6f, maxOf(y, mid), p)
            c.drawText(freqs[i], x + bw * 0.3f - t.measureText(freqs[i]) / 2, h - 8f, t)
        }
    }

    private fun change(d: Float) = SoundSettings.setEq { e ->
        e.copy(on = true, mode = EqMode.GRAPHIC, graphic = e.graphic.toMutableList().also { it[band] = (it[band] + d).coerceIn(-12f, 12f) })
    }

    override fun act(a: Act, v: PodView) {
        when (a) {
            Act.UP -> change(0.5f)
            Act.DOWN -> change(-0.5f)
            Act.SELECT, Act.NEXT, Act.RIGHT -> band = (band + 1) % 10
            Act.PREV, Act.LEFT -> band = (band + 9) % 10
            Act.BACK -> v.back()
            else -> {}
        }
        v.invalidate()
    }
}

// ---------- Settings → Sound, laid out like Rockbox's Sound Settings ----------

private fun db(v: Float) = if (v == 0f) "0 dB" else "%+.1f dB".format(v)

internal fun Menus.soundMenu(): ListScreen = menu(uiText("Sound")) {
    val e = SoundSettings.eq.value
    val h = SoundSettings.hifi.value
    val treble = (e.graphic[8] + e.graphic[9]) / 2
    listOf(
        Item(uiText("Bass: ") + db(PlayerHub.bassGain.value)) { pod.push(Adjust(uiText("Bass"), -12f, 12f, 1f, ::db, { PlayerHub.bassGain.value }) { PlayerHub.setBass(it, PlayerHub.bassFreq.value) }) },
        // shortcut: treble moves the equalizer's 8k and 16k bands together; a real shelf filter would keep the EQ untouched
        Item(uiText("Treble: ") + db(treble)) {
            pod.push(Adjust(uiText("Treble"), -12f, 12f, 1f, ::db, { (SoundSettings.eq.value.graphic[8] + SoundSettings.eq.value.graphic[9]) / 2 }) { v ->
                SoundSettings.setEq { it.copy(on = true, mode = EqMode.GRAPHIC, graphic = it.graphic.toMutableList().also { g -> g[8] = v; g[9] = v }) }
            })
        },
        Item(uiText("Balance: ") + when { h.balance < -0.01f -> "L ${(-h.balance * 100).roundToInt()}%"; h.balance > 0.01f -> "R ${(h.balance * 100).roundToInt()}%"; else -> "Centre" }) {
            pod.push(Adjust(uiText("Balance"), -1f, 1f, 0.1f, { b -> when { b < -0.01f -> "Left ${(-b * 100).roundToInt()}%"; b > 0.01f -> "Right ${(b * 100).roundToInt()}%"; else -> "Centre" } },
                { SoundSettings.hifi.value.balance }) { v -> SoundSettings.setHifi { it.copy(balance = v) } })
        },
        Item(uiText("Channels: ") + when { h.mono -> "Mono"; h.swap -> "Swap Left/Right"; else -> "Stereo" }, arrow = false) {
            SoundSettings.setHifi { when { !it.mono && !it.swap -> it.copy(mono = true); it.mono -> it.copy(mono = false, swap = true); else -> it.copy(swap = false) } }; refresh()
        },
        Item(uiText("Equalizer: ") + if (e.on) uiText("On") else uiText("Off"), arrow = false) { SoundSettings.setEq { it.copy(on = !it.on) }; refresh() },
        Item(uiText("Equalizer Presets"), sub = SoundSettings.genreKey.value.let { com.ctify.player.player.sound.GenrePreset.labelOf(it) }) {
            pod.push(menu(uiText("Equalizer Presets")) {
                SoundSettings.presets.value.map { p ->
                    Item((if (p.key == SoundSettings.genreKey.value) "\u2713 " else "") + p.label, arrow = false) {
                        SoundSettings.setGenreAuto(false); SoundSettings.applyGenre(p.key); refresh()
                    }
                } + Item(uiText("Follow the Song's Genre: ") + if (SoundSettings.genreAuto.value) uiText("On") else uiText("Off"), arrow = false) { SoundSettings.setGenreAuto(!SoundSettings.genreAuto.value); refresh() }
            })
        },
        Item(uiText("Graphic Equalizer"), sub = uiText("10 bands, turn to set")) { pod.push(EqScreen()) },
        Item(uiText("ReplayGain: ") + h.rgMode.label, sub = uiText("Evens out loud and quiet songs"), arrow = false) {
            SoundSettings.setHifi { it.copy(rgMode = RgMode.entries[(it.rgMode.ordinal + 1) % RgMode.entries.size]) }; refresh()
        },
        Item(uiText("Effects")) { pod.push(effectsMenu()) },
        Item(uiText("Reset Sound"), arrow = false) {
            PlayerHub.resetFx(); SoundSettings.setEq { it.copy(on = false, graphic = List(10) { 0f }) }
            SoundSettings.setHifi { it.copy(balance = 0f, mono = false, swap = false, rgMode = RgMode.OFF) }; SoundSettings.applyGenre(com.ctify.player.player.sound.GenrePreset.BALANCED)
            refresh(); pod.flash(uiText("Sound reset"))
        },
    )
}

internal fun Menus.effectsMenu(): ListScreen = menu(uiText("Effects")) {
    fun pct(v: Float) = "${(v * 100).roundToInt()}%"
    listOf(
        Item(uiText("Speed: ") + "%.2f\u00d7".format(PlayerHub.speed.value)) { pod.push(Adjust(uiText("Speed"), 0.5f, 1.5f, 0.05f, { "%.2f\u00d7".format(it) }, { PlayerHub.speed.value }) { PlayerHub.setSpeed(it) }) },
        Item(uiText("Reverb: ") + pct(PlayerHub.reverb.value)) { pod.push(Adjust(uiText("Reverb"), 0f, 1f, 0.05f, ::pct, { PlayerHub.reverb.value }) { PlayerHub.setReverb(it) }) },
        Item(uiText("8D Audio: ") + pct(PlayerHub.pan8d.value)) { pod.push(Adjust(uiText("8D Audio"), 0f, 1f, 0.1f, ::pct, { PlayerHub.pan8d.value }) { PlayerHub.setSpace(pan8d = it) }) },
        Item(uiText("Stereo Width: ") + pct(PlayerHub.width.value)) { pod.push(Adjust(uiText("Stereo Width"), 0f, 2f, 0.1f, ::pct, { PlayerHub.width.value }) { PlayerHub.setSpace(width = it) }) },
        Item(uiText("Rain: ") + PlayerHub.rain.value.label, arrow = false) { PlayerHub.setRain(RainPreset.entries[(PlayerHub.rain.value.ordinal + 1) % RainPreset.entries.size]); refresh() },
        Item(uiText("Vinyl: ") + if (PlayerHub.vinyl.value.on) uiText("On") else uiText("Off"), arrow = false) { PlayerHub.setVinyl(PlayerHub.vinyl.value.copy(on = !PlayerHub.vinyl.value.on)); refresh() },
        Item(uiText("Turn Effects Off"), arrow = false) { PlayerHub.resetFx(); refresh(); pod.flash(uiText("Effects off")) },
    )
}
