package com.keypod

import android.content.Context
import android.os.Build
import android.view.InputDevice
import android.view.KeyEvent

/** The three ways KeyPod is driven; each has its own default keys, any key can be relearned. */
enum class Profile(val label: String) {
    SCROLL_ASSIST("Keyboard + Scroll Assist"),
    QWERTY("Keyboard"),
    KEYPAD("Number keypad"),
}

private val COMMON = mapOf(
    KeyEvent.KEYCODE_DPAD_UP to Act.UP,
    KeyEvent.KEYCODE_DPAD_DOWN to Act.DOWN,
    KeyEvent.KEYCODE_DPAD_LEFT to Act.LEFT,
    KeyEvent.KEYCODE_DPAD_RIGHT to Act.RIGHT,
    KeyEvent.KEYCODE_ENTER to Act.SELECT,
    KeyEvent.KEYCODE_DPAD_CENTER to Act.SELECT,
    KeyEvent.KEYCODE_NUMPAD_ENTER to Act.SELECT,
    KeyEvent.KEYCODE_BACK to Act.BACK,
    KeyEvent.KEYCODE_ESCAPE to Act.BACK,
    KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE to Act.PLAY,
    KeyEvent.KEYCODE_MEDIA_NEXT to Act.NEXT,
    KeyEvent.KEYCODE_MEDIA_PREVIOUS to Act.PREV,
    // number-pad navigation works everywhere, so a phone that reports the wrong keyboard type still works
    KeyEvent.KEYCODE_2 to Act.UP,
    KeyEvent.KEYCODE_8 to Act.DOWN,
    KeyEvent.KEYCODE_4 to Act.PREV,
    KeyEvent.KEYCODE_6 to Act.NEXT,
    KeyEvent.KEYCODE_5 to Act.SELECT,
    KeyEvent.KEYCODE_STAR to Act.BACK,
    KeyEvent.KEYCODE_POUND to Act.PLAY,
)

/** Default keys per profile. Letters stay free on keyboards so they can type and jump in lists; digits type only in search. */
fun defaultKeys(p: Profile): Map<Int, Act> = COMMON + when (p) {
    Profile.SCROLL_ASSIST -> mapOf(
        KeyEvent.KEYCODE_DEL to Act.BACK,
        KeyEvent.KEYCODE_SPACE to Act.PLAY,
        KeyEvent.KEYCODE_L to Act.LIKE,
        KeyEvent.KEYCODE_K to Act.DOWNLOAD,
    )
    // no wheel at all: Alt+W/S style is too fiddly, so the arrows live on W A S D like a game
    Profile.QWERTY -> mapOf(
        KeyEvent.KEYCODE_W to Act.UP,
        KeyEvent.KEYCODE_S to Act.DOWN,
        KeyEvent.KEYCODE_A to Act.PREV,
        KeyEvent.KEYCODE_D to Act.NEXT,
        KeyEvent.KEYCODE_DEL to Act.BACK,
        KeyEvent.KEYCODE_SPACE to Act.PLAY,
        KeyEvent.KEYCODE_L to Act.LIKE,
        KeyEvent.KEYCODE_K to Act.DOWNLOAD,
    )
    Profile.KEYPAD -> mapOf(
        KeyEvent.KEYCODE_2 to Act.UP,
        KeyEvent.KEYCODE_8 to Act.DOWN,
        KeyEvent.KEYCODE_4 to Act.PREV,
        KeyEvent.KEYCODE_6 to Act.NEXT,
        KeyEvent.KEYCODE_5 to Act.SELECT,
        KeyEvent.KEYCODE_STAR to Act.BACK,
        KeyEvent.KEYCODE_POUND to Act.PLAY,
        KeyEvent.KEYCODE_CALL to Act.SELECT,
        KeyEvent.KEYCODE_SOFT_LEFT to Act.BACK,
        KeyEvent.KEYCODE_MENU to Act.BACK,
        KeyEvent.KEYCODE_SOFT_RIGHT to Act.PLAY,
        KeyEvent.KEYCODE_1 to Act.LIKE,
        KeyEvent.KEYCODE_3 to Act.DOWNLOAD,
    )
}

/** Learned keys win over the profile's defaults. */
fun keyAct(code: Int, p: Profile, learned: Map<Int, Act>): Act? = learned[code] ?: defaultKeys(p)[code]

fun encodeKeys(m: Map<Int, Act>) = m.entries.joinToString(";") { "${it.key}=${it.value.name}" }

fun decodeKeys(s: String?): Map<Int, Act> = s.orEmpty().split(';').mapNotNull { e ->
    val (c, a) = e.split('=').takeIf { it.size == 2 } ?: return@mapNotNull null
    val act = Act.entries.firstOrNull { it.name == a } ?: return@mapNotNull null
    c.toIntOrNull()?.let { it to act }
}.toMap()

/** What the phone looks like: a Unihertz Titan, a QWERTY keyboard, or only a number pad. */
/** [fallback] is the build's own layout, used when the phone reports no hardware keys at all. */
fun detectProfile(manufacturer: String, model: String, keyboards: List<Int>, hasDigitPad: Boolean, fallback: Profile): Profile = when {
    manufacturer.contains("unihertz", true) && model.contains("titan", true) -> Profile.SCROLL_ASSIST
    InputDevice.KEYBOARD_TYPE_ALPHABETIC in keyboards -> if (fallback == Profile.SCROLL_ASSIST) fallback else Profile.QWERTY
    hasDigitPad -> Profile.KEYPAD
    else -> fallback
}

fun detectProfile(ctx: Context): Profile {
    val types = ArrayList<Int>()
    var digits = false
    for (id in InputDevice.getDeviceIds()) {
        val d = InputDevice.getDevice(id) ?: continue
        if (d.isVirtual || d.sources and InputDevice.SOURCE_KEYBOARD == 0) continue
        types += d.keyboardType
        if (d.keyboardType == InputDevice.KEYBOARD_TYPE_NON_ALPHABETIC && d.hasKeys(KeyEvent.KEYCODE_5, KeyEvent.KEYCODE_STAR).all { it }) digits = true
    }
    val fallback = Profile.entries.firstOrNull { it.name == BuildConfig.DEFAULT_PROFILE } ?: Profile.QWERTY
    return detectProfile(Build.MANUFACTURER, Build.MODEL, types, digits, fallback)
}

/** The live input settings, kept in prefs. */
class Controls(ctx: Context) {
    private val prefs = ctx.getSharedPreferences("keypod", Context.MODE_PRIVATE)
    val detected = detectProfile(ctx)
    init { Art.px = ctx.getSharedPreferences("keypod", Context.MODE_PRIVATE).getInt("artPx", 600) }
    var profile: Profile = Profile.entries.firstOrNull { it.name == prefs.getString("profile", null) } ?: detected
        set(v) { field = v; prefs.edit().putString("profile", v.name).apply() }
    var learned: Map<Int, Act> = decodeKeys(prefs.getString("keys", null))
        set(v) { field = v; prefs.edit().putString("keys", encodeKeys(v)).apply() }
    /** Scroll Assist and swipes: screen-pixel distance per wheel tick, as a multiple of a row */
    /** wheel sensitivity 1 (needs big turns) .. 10 (tiny turns), 5 = default */
    /** Settings → Menu Size: 0 compact, 1 standard, 2 large */
    var menuSize: Int = prefs.getInt("menu_size", 1)
        set(v) { field = v.coerceIn(0, 2); prefs.edit().putInt("menu_size", field).apply() }
    var sensitivity: Int = prefs.getInt("wheel_level", -1).takeIf { it > 0 } ?: migrateLevel(prefs.getInt("sensitivity", 2))
        set(v) { field = v.coerceIn(1, 10); prefs.edit().putInt("wheel_level", field).apply() }
    /** how far the wheel must turn per click, as a multiple of a row */
    val speed: Float get() = wheelStep(sensitivity)
    /** Settings → Wheel Speed-up: 0 off, 1 gentle (default), 2 strong */
    var speedUp: Int = prefs.getInt("speed_up", 1)
        set(v) { field = v.coerceIn(0, 2); prefs.edit().putInt("speed_up", field).apply(); Speed.maxGain = Speed.GAINS[field] }
    init { Speed.maxGain = Speed.GAINS[speedUp.coerceIn(0, 2)] }

    companion object {
        /**
         * Turn per click for sensitivity 1..10. The old scale (1.3x a level, 5 = 1.0) felt too fast above 2, so
         * old level 2 is the new middle and each level is a gentler 1.15x.
         */
        fun wheelStep(level: Int): Float = (2.197 * Math.pow(1.15, (5 - level).toDouble())).toFloat()
        /** the new level that feels like an old one, so an update doesn't change the wheel under the user */
        fun migrateLevel(old: Int): Int {
            val oldStep = Math.pow(1.3, (5 - old).toDouble())
            return (5 - Math.log(oldStep / 2.197) / Math.log(1.15)).let { Math.round(it).toInt() }.coerceIn(1, 10)
        }
    }
    /** cover size in pixels for streamed and local art (Settings → Artwork) */
    var artPx: Int = prefs.getInt("artPx", 600)
        set(v) { field = v; prefs.edit().putInt("artPx", v).apply(); Art.px = v }
    var invert: Boolean = prefs.getBoolean("invert", false)
        set(v) { field = v; prefs.edit().putBoolean("invert", v).apply() }
    /** turn the wheel by drawing circles (iPod) instead of straight swipes */
    var circular: Boolean = prefs.getBoolean("circular", true)
        set(v) { field = v; prefs.edit().putBoolean("circular", v).apply() }
    var clicker: Boolean = prefs.getBoolean("clicker", true)
        set(v) { field = v; prefs.edit().putBoolean("clicker", v).apply() }

    fun act(code: Int) = keyAct(code, profile, learned)
    fun auto() { prefs.edit().remove("profile").apply(); profile = detected }
}
