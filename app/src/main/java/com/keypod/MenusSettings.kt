package com.keypod

import com.ctify.player.data.Track
import com.ctify.player.player.PlayerHub
import com.ctify.player.radio.Station
import com.ctify.player.radio.StationQuery
import com.ctify.player.radio.StationSort
import com.ctify.player.recommend.SongRadio
import com.ctify.player.ui.youtube.isStreamed
import com.ctify.player.ui.youtube.toYtSong
import com.ctify.player.ui.youtube.ytVideoId
import com.ctify.player.youtube.YouTubeSource
import com.ctify.player.youtube.YtBrowse
import com.ctify.player.youtube.YtPlaylistRef
import com.ctify.player.youtube.YtSong
import com.ctify.player.net.NetworkGate
import com.ctify.player.youtube.download.DownloadState
import com.ctify.player.youtube.download.Downloads
import androidx.media3.common.Player
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

// ---------- settings ----------

internal fun Menus.refresh() = pod.load(pod.top as ListScreen)

/** Settings in sections: the value on the right, switches for on/off, values with few choices rolled in place. */
internal fun Menus.settings(): ListScreen = menu(uiText("Settings")) {
    val ui = PlayerHub.ui.value
    val c = a.controls
    fun sw(label: String, on: Boolean, flip: () -> Unit) = Item(label, arrow = false, switch = on) { flip(); refresh() }
    fun roll(label: String, choices: List<String>, at: Int, set: (Int) -> Unit) =
        Item(label, arrow = false, value = choices.getOrElse(at) { "" }, choices = choices, choice = at.coerceAtLeast(0), onChoose = { i -> set(i); refresh() }) {}
    val repeatModes = listOf(Player.REPEAT_MODE_OFF, Player.REPEAT_MODE_ONE, Player.REPEAT_MODE_ALL)
    val arts = listOf(300, 600, 1200)
    val q = Videos.AUDIO_QUALITIES
    val sleep = com.ctify.player.player.SleepTimer.endsAt.value?.let { if (it == com.ctify.player.player.SleepTimer.END_OF_TRACK) uiText("End of Song") else uiFormat("{0} min", ((it - System.currentTimeMillis()) / 60_000) + 1) } ?: uiText("Off")
    val lb = com.ctify.player.listenbrainz.ListenBrainz.state.value
    listOf(
        head(uiText("Playback")),
        sw(uiText("Shuffle"), ui.shuffle) { PlayerHub.toggleShuffle(); pod.postDelayed({ refresh() }, 150) },
        roll(uiText("Repeat"), listOf(uiText("Off"), uiText("One"), uiText("All")), repeatModes.indexOf(ui.repeatMode).coerceAtLeast(0)) { i ->
            PlayerHub.remote?.repeatMode = repeatModes[i]; pod.postDelayed({ refresh() }, 150)
        },
        Item(uiText("Sleep Timer"), value = sleep) { pod.push(sleepMenu()) },
        Item(uiText("Sound"), sub = uiText("Bass, treble, equalizer, effects")) { pod.push(soundMenu()) },
        head(uiText("Look")),
        Item(uiText("Language"), value = UiLocale.choice.label()) { pod.push(languageMenu()) },
        Item(uiText("Style"), value = a.styles.find(a.styles.current)?.name ?: uiText(Pal.NAMES[Pal.mode])) { pod.push(stylesMenu()) },
        roll(uiText("Menu Size"), listOf(uiText("Compact"), uiText("Standard"), uiText("Large")), c.menuSize) { c.menuSize = it; pod.invalidate() },
        roll(uiText("Artwork"), listOf(uiText("Standard"), uiText("High"), uiText("Maximum")), arts.indexOf(c.artPx).coerceAtLeast(1)) { c.artPx = arts[it] },
        head(uiText("Controls")),
        Item(uiText("Controls"), value = uiText(c.profile.label)) { pod.push(controlsMenu()) },
        roll(uiText("Wheel Sensitivity"), (1..10).map { "$it" }, c.sensitivity - 1) { c.sensitivity = it + 1 },
        roll(uiText("Wheel Speed-up"), listOf(uiText("Off"), uiText("Gentle"), uiText("Strong")), c.speedUp) { c.speedUp = it },
        sw(uiText("Clicker"), c.clicker) { c.clicker = !c.clicker },
        head(uiText("Quality & Data")),
        roll(uiText("Audio Quality"), q.map { uiText(it.second) }, q.indexOfFirst { it.first == Videos.audioItag(a) }) { Videos.setAudioItag(a, q[it].first) },
        Item(uiText("Download Quality"), value = uiText(Quality.label(a)).substringBefore(" (").substringBefore("（")) {
            pod.push(menu(uiText("Download Quality")) {
                Quality.DOWNLOAD.map { (v, label) ->
                    Item((if (v == Quality.download(a)) "\u2713 " else "") + uiText(label), arrow = false,
                        sub = if (v == -1) uiText("Same sound as the source, never squeezed again") else null) { Quality.setDownload(a, v); pod.back(); refresh() }
                }
            })
        },
        Item(uiText("Downloads"), value = if (NetworkGate.wifiOnlyDownloads.value) uiText("Wi-Fi only") else uiText("Any network")) { pod.push(downloadSettings()) },
        sw(uiText("Offline Mode"), NetworkGate.offline.value) {
            NetworkGate.setOffline(!NetworkGate.offline.value)
            pod.flash(if (NetworkGate.offline.value) uiText("Offline: only music on your phone") else uiText("Online"))
        },
        roll(uiText("Genre Order"), Order.entries.map { uiText(it.label) }, SearchPrefs.order) { SearchPrefs.order = it },
        sw(uiText("Hide Live Versions"), SearchPrefs.hideLive) { SearchPrefs.hideLive = !SearchPrefs.hideLive },
        sw(uiText("Hide Remixes"), SearchPrefs.hideRemixes) { SearchPrefs.hideRemixes = !SearchPrefs.hideRemixes },
        sw(uiText("Hide Covers"), SearchPrefs.hideCovers) { SearchPrefs.hideCovers = !SearchPrefs.hideCovers },
        head(uiText("Account")),
        Item("ListenBrainz", value = if (lb.user == null) uiText("Off") else if (lb.sending) lb.user!! else uiText("Paused")) { pod.push(listenBrainzMenu()) },
        Item(uiText("Backup & Restore")) { pod.push(backupMenu()) },
        head(uiText("Help")),
        Item(uiText("Help"), sub = uiText("Every feature explained, step by step")) { pod.push(helpMenu()) },
        Item(uiText("Setup"), sub = uiText("Run the welcome steps again")) { startSetup() },
        Item(uiText("About"), value = com.keypod.BuildConfig.VERSION_NAME) { pod.push(about()) },
    )
}

internal fun Menus.controlsMenu(): ListScreen = menu(uiText("Controls")) {
    val c = a.controls
    listOf(
        Item(uiFormat("Layout: {0}", uiText(c.profile.label)), arrow = false) { c.profile = Profile.entries[(c.profile.ordinal + 1) % Profile.entries.size]; refresh() },
        Item(uiFormat("Detect Layout (found {0})", uiText(c.detected.label)), arrow = false) { c.auto(); refresh(); pod.flash(uiText(c.profile.label)) },
        Item(uiText("Keys"), sub = uiText("See and change every key")) { pod.push(keybinds(null)) },
        Item(uiText("Learn Keys")) { pod.push(LearnKeys()) },
        Item(uiText("Reset Keys") + if (c.learned.isEmpty()) "" else " (${c.learned.size} learned)", arrow = false) { c.learned = emptyMap(); refresh(); pod.flash(uiText("Default keys")) },
        Item(uiFormat("Wheel Sensitivity: {0}", c.sensitivity)) { pod.push(sensitivity()) },
        Item(uiText("Wheel: ") + if (c.circular) uiText("Circular") else uiText("Straight"), arrow = false) { c.circular = !c.circular; refresh() },
        Item(uiText("Invert Scroll: ") + if (c.invert) uiText("On") else uiText("Off"), arrow = false) { c.invert = !c.invert; refresh() },
        Item(uiText("Key Test")) { pod.push(KeyTest()) },
    )
}

// ---------- styles (Rockbox themes) ----------

internal fun Menus.stylesMenu(): ListScreen = menu(uiText("Styles")) {
    val st = a.styles
    val cur = st.current
    // the built-in looks: light, dark and OLED black
    Pal.NAMES.mapIndexed { i, n -> Item((if (cur == null && Pal.mode == i) "\u2713 " else "") + uiText(n), arrow = false) { Pal.set(a, i); a.applyStyle(null); refresh(); pod.invalidate() } } +
        st.installed().map { s ->
            Item((if (s.id == cur) "\u2713 " else "") + s.name, arrow = false, onLong = { pod.push(styleActions(s)) }) {
                a.applyStyle(s.id); refresh()
            }
        } +
        // zips kept in Download/KeyPod/Styles whose style isn't installed (deleted, or KeyPod reinstalled)
        st.notInstalled().map { (name, uri) ->
            Item(name.removeSuffix(".zip"), sub = uiText("In your Styles folder \u2013 select to install"), arrow = false) {
                pod.scope.launch {
                    val r = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { runCatching { st.installSaved(uri, name) } }
                    r.onFailure { pod.flash(it.message ?: uiText("Install failed")) }
                    r.getOrNull()?.firstOrNull()?.let { a.styleInstalled(it) }
                }
            }
        } +
        listOf(
            Item(uiText("Import .zip\u2026"), sub = uiText("Opens Download/KeyPod/Styles"), arrow = false) { a.importStyle() },
            Item(uiText("Get Styles")) { pod.push(getStyles()) },
        )
}

internal fun Menus.styleActions(s: Style): ListScreen = menu(s.name) {
    listOf(Item(uiText("Use This Style"), arrow = false) { pod.back(); a.applyStyle(s.id); refresh() }) +
        fitItems(s, player = false) +
        Item(uiText("Player Options")) {
            // the preview needs the style on screen
            if (a.styles.current != s.id) a.applyStyle(s.id)
            pod.push(PlayerOptions { fitItems(s, player = true) { a.applyStyle(s.id) } })
        } +
        Item(uiText("Delete"), arrow = false) {
            val wasCurrent = a.styles.current == s.id
            a.styles.delete(s)
            if (wasCurrent) a.applyStyle(null)
            pod.back(); refresh(); pod.flash(uiFormat("Deleted {0}", s.name))
        }
}

/** Menus Fit / Player Fit and the settings of the chosen mode, each row cycling its choices. */
internal fun Menus.fitItems(s: Style, player: Boolean, onChange: (() -> Unit)? = null): List<Item> {
    val st = a.styles
    val k = if (player) "p" else ""
    val mode = if (player) st.playerFit(s.id) else st.fit(s.id)
    val modes = (if (player) listOf(Styles.SAME) else emptyList()) + listOf(Styles.ADAPTIVE, Styles.FILL, Styles.LAYOUT, Styles.ORIGINAL)
    fun changed() { if (onChange != null) onChange() else { if (st.current == s.id) a.applyStyle(s.id); refresh() } }
    val head = Item((if (player) uiText("Player Fit: ") else uiText("Menus Fit: ")) + mode, arrow = false) {
        val next = modes[(modes.indexOf(mode) + 1) % modes.size]
        if (player) st.setPlayerFit(s.id, next) else st.setFit(s.id, next)
        changed()
    }
    val more = when (mode) {
        Styles.ADAPTIVE -> listOf(Item(uiText("Background: ") + st.background(s.id, k), arrow = false, child = true) {
            st.setBackground(s.id, k, if (st.background(s.id, k) == Styles.MIRROR) Styles.STRETCH else Styles.MIRROR)
            changed()
        })
        // where Fill Screen adds room, and how: each third of the theme cycles its own way
        Styles.FILL -> Styles.SECTIONS.mapIndexed { i, name ->
            Item("$name: " + st.fillModes(s.id, k)[i], arrow = false, child = true) {
                val ways = listOf(Styles.STRETCH, Styles.REPEAT, Styles.COLOUR, Styles.OFF)
                st.setFillMode(s.id, k, i, ways[(ways.indexOf(st.fillModes(s.id, k)[i]) + 1) % ways.size])
                changed()
            }
        }
        else -> emptyList()
    }
    return listOf(head) + more
}

/** Most Popular, then one list per year; each list loads more themes as you scroll. */
internal fun Menus.getStyles(): ListScreen = menu(uiText("Get Styles"), uiText("No themes found")) {
    val all = a.styles.siteThemes()
    listOf(Item(uiText("Most Popular")) { pod.push(themeList(uiText("Most Popular"), all)) }) +
        all.filter { it.year > 0 }.groupBy { it.year }.toSortedMap(compareByDescending { it }).map { (y, ts) ->
            Item("$y") { pod.push(themeList("$y", ts)) }
        }
}

/** 30 themes at a time, the next 30 added as you scroll down (each row loads a preview picture) */
internal fun Menus.themeList(title: String, themes: List<SiteTheme>): ListScreen =
    paged<SiteTheme>(title, uiText("No themes found"), { from -> val i = from?.toInt() ?: 0; com.ctify.player.youtube.YtPage(themes.drop(i).take(30), (i + 30).takeIf { it < themes.size }?.toString()) }) { shown ->
        shown.map { t ->
            Item(t.name, sub = t.author.ifBlank { "unknown" } + (if (t.downloads > 0) " \u00B7 ${t.downloads} downloads" else ""),
                cover = t.image, onLong = { pod.push(themeInfo(t)) }) { installTheme(t) }
        }
    }

internal fun Menus.themeInfo(t: SiteTheme): ListScreen = menu(t.name) {
    val info = listOf(Item(uiText("Install"), arrow = false) { pod.back(); installTheme(t) }) +
        listOfNotNull("by ${t.author}", if (t.downloads > 0) "${t.downloads} downloads" else null, t.size.ifBlank { null }?.let { "Size: $it" },
            if (t.current) "Works with current Rockbox" else "Made for an older Rockbox").map { Item(it, arrow = false, enabled = false) {} }
    info + wrap(t.description, 34).map { Item(it, arrow = false, enabled = false) {} }
}

internal fun Menus.wrap(text: String, width: Int): List<String> {
    val out = ArrayList<String>(); val line = StringBuilder()
    for (w in text.split(' ')) {
        if (line.length + w.length + 1 > width && line.isNotEmpty()) { out += line.toString(); line.setLength(0) }
        if (line.isNotEmpty()) line.append(' ')
        line.append(w)
    }
    if (line.isNotEmpty()) out += line.toString()
    return out
}

internal fun Menus.installTheme(t: SiteTheme) {
    pod.flash(uiFormat("Installing {0}…", t.name))
    pod.scope.launch {
        val r = runCatching { a.styles.downloadTheme(t) }
        r.onFailure { pod.flash(it.message ?: uiText("Install failed")) }
        r.getOrNull()?.firstOrNull()?.let { a.styleInstalled(it) }
    }
}

/** Offered after installing a style whose fonts come from Rockbox's font pack. */
fun Menus.fontsPrompt(s: Style): ListScreen = menu(uiText("Fonts Needed")) {
    listOf(
        Item(uiText("Download Rockbox Fonts (10 MB)"), arrow = false) {
            pod.back(); pod.flash(uiText("Downloading fonts\u2026"))
            pod.scope.launch {
                runCatching { a.styles.downloadFontPack() }
                    .onSuccess { a.applyStyle(s.id); pod.flash(uiText("Fonts installed")) }
                    .onFailure { pod.flash(it.message ?: uiText("Font download failed")) }
            }
        },
        Item(uiText("Use Without"), arrow = false) { pod.back() },
        Item(uiFormat("{0} uses fonts from the", s.name), arrow = false, enabled = false) {},
        Item(uiText("Rockbox font pack; without it"), arrow = false, enabled = false) {},
        Item(uiText("KeyPod uses similar fonts."), arrow = false, enabled = false) {},
    )
}

/** Select sets the level and stays here, so the new feel can be tried on this very list. */
/** Every action with its key; select one and press a new key for it. [next] adds Continue (Welcome). */
internal fun Menus.keybinds(next: (() -> Unit)?): ListScreen = menu(if (next != null) "Keys \u00B7 3/9" else uiText("Keys")) {
    val c = a.controls
    val welcome = next != null
    listOfNotNull(next?.let { Item(uiText("Continue"), sub = uiText("Select an action below to give it another key")) { it() } }) +
        LearnKeys.ALL.map { (act, label) ->
            val keys = keysFor(act, "").ifEmpty { uiText("No key") } + when (act) { Act.BACK -> uiText(" (hold: Options)"); Act.SELECT -> uiText(" (hold: song menu)"); Act.OPTIONS -> uiFormat(" or hold {0}", keysFor(Act.BACK)); else -> "" }
            Item(uiText(label), sub = keys, arrow = false) { pod.push(LearnKeys(listOf(act to label), merge = true).also { it.welcome = welcome }) }
        } + listOf(
            Item(uiText("Learn All Keys"), sub = uiText("Press each button once, hold one to skip")) { pod.push(LearnKeys().also { it.welcome = welcome }) },
            Item(uiText("Reset to Default Keys"), arrow = false) { c.learned = emptyMap(); refresh(); pod.flash(uiText("Default keys")) },
        )
}

/** The keys for [act] on this phone, learned first, without the D-pad and media keys every phone has. */
internal fun Menus.keysFor(act: Act, dpad: String = "D-pad"): String {
    val c = a.controls
    val codes = c.learned.filterValues { it == act }.keys + defaultKeys(c.profile).filterValues { it == act }.keys
    val names = codes.filter { k -> android.view.KeyEvent.keyCodeToString(k).let { !it.contains("DPAD") && !it.contains("MEDIA") && !it.contains("ESCAPE") && !it.contains("NUMPAD") } }
        .filter { k -> c.profile == Profile.KEYPAD || k !in android.view.KeyEvent.KEYCODE_0..android.view.KeyEvent.KEYCODE_9 && k != android.view.KeyEvent.KEYCODE_STAR && k != android.view.KeyEvent.KEYCODE_POUND }
        .map(::keyName).distinct()
    return names.take(2).joinToString(uiText(" or ")).ifEmpty { if (dpad.isEmpty()) "" else if (dpad == "D-pad") uiText("D-pad") else uiFormat("D-pad {0}", uiText(dpad)) }
}

internal fun Menus.keyName(code: Int): String = when (code) {
    android.view.KeyEvent.KEYCODE_DEL -> uiText("Backspace")
    android.view.KeyEvent.KEYCODE_STAR -> "*"
    android.view.KeyEvent.KEYCODE_POUND -> "#"
    android.view.KeyEvent.KEYCODE_SOFT_LEFT -> uiText("Left soft key")
    android.view.KeyEvent.KEYCODE_SOFT_RIGHT -> uiText("Right soft key")
    android.view.KeyEvent.KEYCODE_DPAD_DOWN -> uiText("Dpad down")
    android.view.KeyEvent.KEYCODE_DPAD_UP -> uiText("Dpad up")
    android.view.KeyEvent.KEYCODE_DPAD_LEFT -> uiText("Dpad left")
    android.view.KeyEvent.KEYCODE_DPAD_RIGHT -> uiText("Dpad right")
    android.view.KeyEvent.KEYCODE_DPAD_CENTER -> uiText("Dpad center")
    android.view.KeyEvent.KEYCODE_BACK -> uiText("Back key")
    android.view.KeyEvent.KEYCODE_MENU -> uiText("Menu")
    android.view.KeyEvent.KEYCODE_ENTER -> uiText("Enter")
    else -> uiText(android.view.KeyEvent.keyCodeToString(code).removePrefix("KEYCODE_").replace('_', ' ').lowercase().replaceFirstChar { it.uppercase() })
}

internal fun Menus.sensitivity(): ListScreen = menu(uiText("Wheel Sensitivity")) {
    val c = a.controls
    (1..10).map { n ->
        val name = when (n) { 1 -> uiText(" (lowest)"); 5 -> uiText(" (default)"); 10 -> uiText(" (highest)"); else -> "" }
        Item((if (n == c.sensitivity) "\u2713 " else "") + "$n$name", arrow = false) { c.sensitivity = n; refresh(); pod.flash(uiFormat("Sensitivity {0}", n)) }
    }.reversed()
}.also { it.sel = 10 - a.controls.sensitivity }

internal fun Menus.artwork(): ListScreen = menu(uiText("Artwork")) {
    val c = a.controls
    listOf(300 to uiText("Standard"), 600 to uiText("High"), 1200 to uiText("Maximum")).map { (px, name) ->
        Item((if (px == c.artPx) "\u2713 " else "") + "$name ($px px)", arrow = false) { c.artPx = px; refresh(); pod.invalidate() }
    }
}

internal fun Menus.about(): ListScreen = menu(uiText("About")) {
    listOf(
        "KeyPod ${com.keypod.BuildConfig.VERSION_NAME}",
        uiFormat("Songs: {0}", repo.tracks.value.size),
        uiFormat("Layout: {0}", uiText(a.controls.profile.label)),
        "${android.os.Build.MANUFACTURER} ${android.os.Build.MODEL}",
        "Android ${android.os.Build.VERSION.RELEASE}",
        uiText("GPL-3.0 \u00b7 engine from ctify"),
    ).map { Item(it, arrow = false, enabled = false) {} }
}

internal fun Menus.sleepMenu(): ListScreen = menu(uiText("Sleep Timer")) {
    val t = com.ctify.player.player.SleepTimer
    listOfNotNull(
        if (t.endsAt.value != null) Item(uiText("Turn Off"), arrow = false) { t.cancel(); done(uiText("Sleep timer off")) } else null,
        Item(uiText("End of Song"), sub = uiText("Or episode, or chapter"), arrow = false) { t.endOfTrack(); done(uiText("Stops after this one")) },
    ) + listOf(15, 30, 45, 60, 90, 120).map { m -> Item(uiFormat("{0} Minutes", m), arrow = false) { t.start(m); done(uiFormat("Stops in {0} minutes", m)) } }
}

internal fun Menus.listenBrainzMenu(): ListScreen = menu("ListenBrainz") {
    val lb = com.ctify.player.listenbrainz.ListenBrainz
    val s = lb.state.value
    if (s.user == null) listOf(
        Item(uiText("Enter Token\u2026"), sub = "listenbrainz.org/settings") {
            pod.push(namePrompt(uiText("ListenBrainz Token"), "") { tok ->
                pod.scope.launch {
                    lb.validate(tok).onSuccess { u -> lb.setSending(true); pod.back(); refresh(); pod.flash(uiFormat("Sending as {0}", u)) }.onFailure { pod.flash(it.message ?: uiText("Token not accepted")) }
                }
            })
        },
        Item(uiText("Your listens show on your"), arrow = false, enabled = false) {},
        Item(uiText("ListenBrainz page (free)."), arrow = false, enabled = false) {},
    ) else listOf(
        Item(uiText("Sending: ") + if (s.sending) uiText("On") else uiText("Off"), sub = uiFormat("As {0}", s.user) + if (s.queued > 0) uiFormat(" ({0} waiting)", s.queued) else "", arrow = false) { lb.setSending(!s.sending); refresh() },
        Item(uiText("Disconnect"), arrow = false) { lb.disconnect(); refresh() },
    )
}

internal fun Menus.backupMenu(): ListScreen = menu(uiText("Backup & Restore")) {
    listOf(
        Item(uiText("Back Up Now"), sub = uiText("Playlists, likes, history, settings"), arrow = false) {
            pod.scope.launch {
                val r = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { runCatching { Backup.save(a, a.app) } }
                pod.flash(r.exceptionOrNull()?.message ?: ("Saved to " + r.getOrNull()!!.substringAfterLast("Download/")))
            }
        },
        Item(uiText("Restore\u2026"), sub = uiText("Pick a KeyPod backup; replaces what's here"), arrow = false) { a.pickBackup() },
    )
}

/** Update the preference without restarting playback. Rebuild the menus in the new language. */
internal fun Menus.languageMenu(): ListScreen = menu(uiText("Language")) {
    UiLanguage.entries.map { language ->
        Item((if (UiLocale.choice == language) "\u2713 " else "") + language.label(), arrow = false) {
            UiLocale.set(a, language)
            // Previously built menu titles are in the old language; drop the stale navigation history.
            pod.origin = null
            pod.home()
            pod.push(settings())
            pod.push(languageMenu())
        }
    }
}
