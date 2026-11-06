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
fun defaultKeys(p: Profile): Map<Int, Act> = COMMON + profileKeys(p)

private fun profileKeys(p: Profile): Map<Int, Act> = when (p) {
    Profile.SCROLL_ASSIST -> mapOf(
        KeyEvent.KEYCODE_DEL to Act.BACK,
        KeyEvent.KEYCODE_SPACE to Act.PLAY,
    )
    // no wheel at all: Alt+W/S style is too fiddly, so the arrows live on W A S D like a game
    Profile.QWERTY -> mapOf(
        KeyEvent.KEYCODE_W to Act.UP,
        KeyEvent.KEYCODE_S to Act.DOWN,
        KeyEvent.KEYCODE_A to Act.PREV,
        KeyEvent.KEYCODE_D to Act.NEXT,
        KeyEvent.KEYCODE_DEL to Act.BACK,
        KeyEvent.KEYCODE_SPACE to Act.PLAY,
    )
    // the digit pad is also in COMMON; listed first here so the hint strip shows it on keypads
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
    )
}

/** The key to print under an iPod button: a learned one, else the layout's own, else a common one. */
fun keyFor(a: Act, p: Profile, learned: Map<Int, Act>): Int? =
    learned.entries.firstOrNull { it.value == a }?.key
        ?: profileKeys(p).entries.firstOrNull { it.value == a }?.key
        ?: COMMON.entries.filter { it.value == a }.minByOrNull { if (it.key in MEDIA) 1 else 0 }?.key

private val MEDIA = setOf(KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, KeyEvent.KEYCODE_MEDIA_NEXT, KeyEvent.KEYCODE_MEDIA_PREVIOUS, KeyEvent.KEYCODE_BACK)

/** Short keycap text for a key code. */
fun keyCap(code: Int): String = when (code) {
    KeyEvent.KEYCODE_DEL -> "\u232B"
    KeyEvent.KEYCODE_SPACE -> "Space"
    KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER -> "\u21B5"
    KeyEvent.KEYCODE_DPAD_UP -> "\u25B2"
    KeyEvent.KEYCODE_DPAD_DOWN -> "\u25BC"
    KeyEvent.KEYCODE_DPAD_LEFT -> "\u25C0"
    KeyEvent.KEYCODE_DPAD_RIGHT -> "\u25B6"
    KeyEvent.KEYCODE_DPAD_CENTER -> "OK"
    KeyEvent.KEYCODE_BACK -> "Back"
    KeyEvent.KEYCODE_ESCAPE -> "Esc"
    KeyEvent.KEYCODE_STAR -> "*"
    KeyEvent.KEYCODE_POUND -> "#"
    KeyEvent.KEYCODE_CALL -> "Call"
    KeyEvent.KEYCODE_SOFT_LEFT -> "L soft"
    KeyEvent.KEYCODE_SOFT_RIGHT -> "R soft"
    KeyEvent.KEYCODE_MENU -> "Menu"
    in KeyEvent.KEYCODE_0..KeyEvent.KEYCODE_9 -> "${code - KeyEvent.KEYCODE_0}"
    in KeyEvent.KEYCODE_A..KeyEvent.KEYCODE_Z -> "${'A' + (code - KeyEvent.KEYCODE_A)}"
    else -> KeyEvent.keyCodeToString(code).removePrefix("KEYCODE_").lowercase().replace('_', ' ').take(6)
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
    var profile: Profile = Profile.entries.firstOrNull { it.name == prefs.getString("profile", null) } ?: detected
        set(v) { field = v; prefs.edit().putString("profile", v.name).apply() }
    var learned: Map<Int, Act> = decodeKeys(prefs.getString("keys", null))
        set(v) { field = v; prefs.edit().putString("keys", encodeKeys(v)).apply() }
    /** Scroll Assist and swipes: screen-pixel distance per wheel tick, as a multiple of a row */
    var speed: Float = prefs.getFloat("speed", 1f)
        set(v) { field = v; prefs.edit().putFloat("speed", v).apply() }
    var invert: Boolean = prefs.getBoolean("invert", false)
        set(v) { field = v; prefs.edit().putBoolean("invert", v).apply() }
    /** turn the wheel by drawing circles (iPod) instead of straight swipes */
    var circular: Boolean = prefs.getBoolean("circular", true)
        set(v) { field = v; prefs.edit().putBoolean("circular", v).apply() }
    /** the strip of iPod buttons with this phone's keys under them */
    var hints: Boolean = prefs.getBoolean("hints", true)
        set(v) { field = v; prefs.edit().putBoolean("hints", v).apply() }
    var clicker: Boolean = prefs.getBoolean("clicker", true)
        set(v) { field = v; prefs.edit().putBoolean("clicker", v).apply() }

    fun act(code: Int) = keyAct(code, profile, learned)
    fun auto() { prefs.edit().remove("profile").apply(); profile = detected }
}
