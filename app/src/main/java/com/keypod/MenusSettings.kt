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
internal fun Menus.settings(): ListScreen = menu("Settings") {
    val ui = PlayerHub.ui.value
    val c = a.controls
    fun sw(label: String, on: Boolean, flip: () -> Unit) = Item(label, arrow = false, switch = on) { flip(); refresh() }
    fun roll(label: String, choices: List<String>, at: Int, set: (Int) -> Unit) =
        Item(label, arrow = false, value = choices.getOrElse(at) { "" }, choices = choices, choice = at.coerceAtLeast(0), onChoose = { i -> set(i); refresh() }) {}
    val repeatModes = listOf(Player.REPEAT_MODE_OFF, Player.REPEAT_MODE_ONE, Player.REPEAT_MODE_ALL)
    val arts = listOf(300, 600, 1200)
    val q = Videos.AUDIO_QUALITIES
    val sleep = com.ctify.player.player.SleepTimer.endsAt.value?.let { if (it == com.ctify.player.player.SleepTimer.END_OF_TRACK) "End of Song" else "${((it - System.currentTimeMillis()) / 60_000) + 1} min" } ?: "Off"
    val lb = com.ctify.player.listenbrainz.ListenBrainz.state.value
    listOf(
        head("Playback"),
        sw("Shuffle", ui.shuffle) { PlayerHub.toggleShuffle(); pod.postDelayed({ refresh() }, 150) },
        roll("Repeat", listOf("Off", "One", "All"), repeatModes.indexOf(ui.repeatMode).coerceAtLeast(0)) { i ->
            PlayerHub.remote?.repeatMode = repeatModes[i]; pod.postDelayed({ refresh() }, 150)
        },
        Item("Sleep Timer", value = sleep) { pod.push(sleepMenu()) },
        Item("Sound", sub = "Bass, treble, equalizer, effects") { pod.push(soundMenu()) },
        head("Look"),
        Item("Style", value = a.styles.find(a.styles.current)?.name ?: Pal.NAMES[Pal.mode]) { pod.push(stylesMenu()) },
        roll("Menu Size", listOf("Compact", "Standard", "Large"), c.menuSize) { c.menuSize = it; pod.invalidate() },
        roll("Artwork", listOf("Standard", "High", "Maximum"), arts.indexOf(c.artPx).coerceAtLeast(1)) { c.artPx = arts[it] },
        head("Controls"),
        Item("Controls", value = c.profile.label) { pod.push(controlsMenu()) },
        roll("Wheel Sensitivity", (1..10).map { "$it" }, c.sensitivity - 1) { c.sensitivity = it + 1 },
        roll("Wheel Speed-up", listOf("Off", "Gentle", "Strong"), c.speedUp) { c.speedUp = it },
        sw("Clicker", c.clicker) { c.clicker = !c.clicker },
        head("Quality & Data"),
        roll("Audio Quality", q.map { it.second }, q.indexOfFirst { it.first == Videos.audioItag(a) }) { Videos.setAudioItag(a, q[it].first) },
        Item("Download Quality", value = Quality.label(a).substringBefore(" (")) {
            pod.push(menu("Download Quality") {
                Quality.DOWNLOAD.map { (v, label) ->
                    Item((if (v == Quality.download(a)) "\u2713 " else "") + label, arrow = false,
                        sub = if (v == -1) "Same sound as the source, never squeezed again" else null) { Quality.setDownload(a, v); pod.back(); refresh() }
                }
            })
        },
        Item("Downloads", value = if (NetworkGate.wifiOnlyDownloads.value) "Wi-Fi only" else "Any network") { pod.push(downloadSettings()) },
        sw("Offline Mode", NetworkGate.offline.value) {
            NetworkGate.setOffline(!NetworkGate.offline.value)
            pod.flash(if (NetworkGate.offline.value) "Offline: only music on your phone" else "Online")
        },
        roll("Genre Order", Order.entries.map { it.label }, SearchPrefs.order) { SearchPrefs.order = it },
        sw("Hide Live Versions", SearchPrefs.hideLive) { SearchPrefs.hideLive = !SearchPrefs.hideLive },
        sw("Hide Remixes", SearchPrefs.hideRemixes) { SearchPrefs.hideRemixes = !SearchPrefs.hideRemixes },
        sw("Hide Covers", SearchPrefs.hideCovers) { SearchPrefs.hideCovers = !SearchPrefs.hideCovers },
        head("Account"),
        Item("ListenBrainz", value = if (lb.user == null) "Off" else if (lb.sending) lb.user!! else "Paused") { pod.push(listenBrainzMenu()) },
        Item("Backup & Restore") { pod.push(backupMenu()) },
        head("Help"),
        Item("Help", sub = "Every feature explained, step by step") { pod.push(helpMenu()) },
        Item("Setup", sub = "Run the welcome steps again") { startSetup() },
        Item("About", value = com.keypod.BuildConfig.VERSION_NAME) { pod.push(about()) },
    )
}

internal fun Menus.controlsMenu(): ListScreen = menu("Controls") {
    val c = a.controls
    listOf(
        Item("Layout: ${c.profile.label}", arrow = false) { c.profile = Profile.entries[(c.profile.ordinal + 1) % Profile.entries.size]; refresh() },
        Item("Detect Layout (found ${c.detected.label})", arrow = false) { c.auto(); refresh(); pod.flash(c.profile.label) },
        Item("Keys", sub = "See and change every key") { pod.push(keybinds(null)) },
        Item("Learn Keys") { pod.push(LearnKeys()) },
        Item("Reset Keys" + if (c.learned.isEmpty()) "" else " (${c.learned.size} learned)", arrow = false) { c.learned = emptyMap(); refresh(); pod.flash("Default keys") },
        Item("Wheel Sensitivity: ${c.sensitivity}") { pod.push(sensitivity()) },
        Item("Wheel: " + if (c.circular) "Circular" else "Straight", arrow = false) { c.circular = !c.circular; refresh() },
        Item("Invert Scroll: " + if (c.invert) "On" else "Off", arrow = false) { c.invert = !c.invert; refresh() },
        Item("Key Test") { pod.push(KeyTest()) },
    )
}

// ---------- styles (Rockbox themes) ----------

internal fun Menus.stylesMenu(): ListScreen = menu("Styles") {
    val st = a.styles
    val cur = st.current
    // the built-in looks: light, dark and OLED black
    Pal.NAMES.mapIndexed { i, n -> Item((if (cur == null && Pal.mode == i) "\u2713 " else "") + n, arrow = false) { Pal.set(a, i); a.applyStyle(null); refresh(); pod.invalidate() } } +
        st.installed().map { s ->
            Item((if (s.id == cur) "\u2713 " else "") + s.name, arrow = false, onLong = { pod.push(styleActions(s)) }) {
                a.applyStyle(s.id); refresh()
            }
        } +
        // zips kept in Download/KeyPod/Styles whose style isn't installed (deleted, or KeyPod reinstalled)
        st.notInstalled().map { (name, uri) ->
            Item(name.removeSuffix(".zip"), sub = "In your Styles folder \u2013 select to install", arrow = false) {
                pod.scope.launch {
                    val r = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { runCatching { st.installSaved(uri, name) } }
                    r.onFailure { pod.flash(it.message ?: "Install failed") }
                    r.getOrNull()?.firstOrNull()?.let { a.styleInstalled(it) }
                }
            }
        } +
        listOf(
            Item("Import .zip\u2026", sub = "Opens Download/KeyPod/Styles", arrow = false) { a.importStyle() },
            Item("Get Styles") { pod.push(getStyles()) },
        )
}

internal fun Menus.styleActions(s: Style): ListScreen = menu(s.name) {
    listOf(Item("Use This Style", arrow = false) { pod.back(); a.applyStyle(s.id); refresh() }) +
        fitItems(s, player = false) +
        Item("Player Options") {
            // the preview needs the style on screen
            if (a.styles.current != s.id) a.applyStyle(s.id)
            pod.push(PlayerOptions { fitItems(s, player = true) { a.applyStyle(s.id) } })
        } +
        Item("Delete", arrow = false) {
            val wasCurrent = a.styles.current == s.id
            a.styles.delete(s)
            if (wasCurrent) a.applyStyle(null)
            pod.back(); refresh(); pod.flash("Deleted ${s.name}")
        }
}

/** Menus Fit / Player Fit and the settings of the chosen mode, each row cycling its choices. */
internal fun Menus.fitItems(s: Style, player: Boolean, onChange: (() -> Unit)? = null): List<Item> {
    val st = a.styles
    val k = if (player) "p" else ""
    val mode = if (player) st.playerFit(s.id) else st.fit(s.id)
    val modes = (if (player) listOf(Styles.SAME) else emptyList()) + listOf(Styles.ADAPTIVE, Styles.FILL, Styles.LAYOUT, Styles.ORIGINAL)
    fun changed() { if (onChange != null) onChange() else { if (st.current == s.id) a.applyStyle(s.id); refresh() } }
    val head = Item((if (player) "Player Fit: " else "Menus Fit: ") + mode, arrow = false) {
        val next = modes[(modes.indexOf(mode) + 1) % modes.size]
        if (player) st.setPlayerFit(s.id, next) else st.setFit(s.id, next)
        changed()
    }
    val more = when (mode) {
        Styles.ADAPTIVE -> listOf(Item("Background: " + st.background(s.id, k), arrow = false, child = true) {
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
internal fun Menus.getStyles(): ListScreen = menu("Get Styles", "No themes found") {
    val all = a.styles.siteThemes()
    listOf(Item("Most Popular") { pod.push(themeList("Most Popular", all)) }) +
        all.filter { it.year > 0 }.groupBy { it.year }.toSortedMap(compareByDescending { it }).map { (y, ts) ->
            Item("$y") { pod.push(themeList("$y", ts)) }
        }
}

/** 30 themes at a time, the next 30 added as you scroll down (each row loads a preview picture) */
internal fun Menus.themeList(title: String, themes: List<SiteTheme>): ListScreen =
    paged<SiteTheme>(title, "No themes found", { from -> val i = from?.toInt() ?: 0; com.ctify.player.youtube.YtPage(themes.drop(i).take(30), (i + 30).takeIf { it < themes.size }?.toString()) }) { shown ->
        shown.map { t ->
            Item(t.name, sub = t.author.ifBlank { "unknown" } + (if (t.downloads > 0) " \u00B7 ${t.downloads} downloads" else ""),
                cover = t.image, onLong = { pod.push(themeInfo(t)) }) { installTheme(t) }
        }
    }

internal fun Menus.themeInfo(t: SiteTheme): ListScreen = menu(t.name) {
    val info = listOf(Item("Install", arrow = false) { pod.back(); installTheme(t) }) +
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
    pod.flash("Installing ${t.name}\u2026")
    pod.scope.launch {
        val r = runCatching { a.styles.downloadTheme(t) }
        r.onFailure { pod.flash(it.message ?: "Install failed") }
        r.getOrNull()?.firstOrNull()?.let { a.styleInstalled(it) }
    }
}

/** Offered after installing a style whose fonts come from Rockbox's font pack. */
fun Menus.fontsPrompt(s: Style): ListScreen = menu("Fonts Needed") {
    listOf(
        Item("Download Rockbox Fonts (10 MB)", arrow = false) {
            pod.back(); pod.flash("Downloading fonts\u2026")
            pod.scope.launch {
                runCatching { a.styles.downloadFontPack() }
                    .onSuccess { a.applyStyle(s.id); pod.flash("Fonts installed") }
                    .onFailure { pod.flash(it.message ?: "Font download failed") }
            }
        },
        Item("Use Without", arrow = false) { pod.back() },
        Item("${s.name} uses fonts from the", arrow = false, enabled = false) {},
        Item("Rockbox font pack; without it", arrow = false, enabled = false) {},
        Item("KeyPod uses similar fonts.", arrow = false, enabled = false) {},
    )
}

/** Select sets the level and stays here, so the new feel can be tried on this very list. */
/** Every action with its key; select one and press a new key for it. [next] adds Continue (Welcome). */
internal fun Menus.keybinds(next: (() -> Unit)?): ListScreen = menu(if (next != null) "Keys \u00B7 3/9" else "Keys") {
    val c = a.controls
    val welcome = next != null
    listOfNotNull(next?.let { Item("Continue", sub = "Select an action below to give it another key") { it() } }) +
        LearnKeys.ALL.map { (act, label) ->
            val keys = keysFor(act, "").ifEmpty { "No key" } + when (act) { Act.BACK -> " (hold: Options)"; Act.SELECT -> " (hold: song menu)"; Act.OPTIONS -> " \u00b7 or hold " + keysFor(Act.BACK); else -> "" }
            Item(label, sub = keys, arrow = false) { pod.push(LearnKeys(listOf(act to label), merge = true).also { it.welcome = welcome }) }
        } + listOf(
            Item("Learn All Keys", sub = "Press each button once, hold one to skip") { pod.push(LearnKeys().also { it.welcome = welcome }) },
            Item("Reset to Default Keys", arrow = false) { c.learned = emptyMap(); refresh(); pod.flash("Default keys") },
        )
}

/** The keys for [act] on this phone, learned first, without the D-pad and media keys every phone has. */
internal fun Menus.keysFor(act: Act, dpad: String = "D-pad"): String {
    val c = a.controls
    val codes = c.learned.filterValues { it == act }.keys + defaultKeys(c.profile).filterValues { it == act }.keys
    val names = codes.filter { k -> android.view.KeyEvent.keyCodeToString(k).let { !it.contains("DPAD") && !it.contains("MEDIA") && !it.contains("ESCAPE") && !it.contains("NUMPAD") } }
        .filter { k -> c.profile == Profile.KEYPAD || k !in android.view.KeyEvent.KEYCODE_0..android.view.KeyEvent.KEYCODE_9 && k != android.view.KeyEvent.KEYCODE_STAR && k != android.view.KeyEvent.KEYCODE_POUND }
        .map(::keyName).distinct()
    return names.take(2).joinToString(" or ").ifEmpty { if (dpad.isEmpty()) "" else if (dpad == "D-pad") dpad else "D-pad $dpad".lowercase().replaceFirstChar { it.uppercase() } }
}

internal fun Menus.keyName(code: Int): String = when (code) {
    android.view.KeyEvent.KEYCODE_DEL -> "Backspace"
    android.view.KeyEvent.KEYCODE_STAR -> "*"
    android.view.KeyEvent.KEYCODE_POUND -> "#"
    android.view.KeyEvent.KEYCODE_SOFT_LEFT -> "Left soft key"
    android.view.KeyEvent.KEYCODE_SOFT_RIGHT -> "Right soft key"
    else -> android.view.KeyEvent.keyCodeToString(code).removePrefix("KEYCODE_").replace('_', ' ').lowercase().replaceFirstChar { it.uppercase() }
}

internal fun Menus.sensitivity(): ListScreen = menu("Wheel Sensitivity") {
    val c = a.controls
    (1..10).map { n ->
        val name = when (n) { 1 -> " (lowest)"; 5 -> " (default)"; 10 -> " (highest)"; else -> "" }
        Item((if (n == c.sensitivity) "\u2713 " else "") + "$n$name", arrow = false) { c.sensitivity = n; refresh(); pod.flash("Sensitivity $n") }
    }.reversed()
}.also { it.sel = 10 - a.controls.sensitivity }

internal fun Menus.artwork(): ListScreen = menu("Artwork") {
    val c = a.controls
    listOf(300 to "Standard", 600 to "High", 1200 to "Maximum").map { (px, name) ->
        Item((if (px == c.artPx) "\u2713 " else "") + "$name ($px px)", arrow = false) { c.artPx = px; refresh(); pod.invalidate() }
    }
}

internal fun Menus.about(): ListScreen = menu("About") {
    listOf(
        "KeyPod ${com.keypod.BuildConfig.VERSION_NAME}",
        "Songs: ${repo.tracks.value.size}",
        "Layout: ${a.controls.profile.label}",
        "${android.os.Build.MANUFACTURER} ${android.os.Build.MODEL}",
        "Android ${android.os.Build.VERSION.RELEASE}",
        "GPL-3.0 \u00b7 engine from ctify",
    ).map { Item(it, arrow = false, enabled = false) {} }
}

internal fun Menus.sleepMenu(): ListScreen = menu("Sleep Timer") {
    val t = com.ctify.player.player.SleepTimer
    listOfNotNull(
        if (t.endsAt.value != null) Item("Turn Off", arrow = false) { t.cancel(); done("Sleep timer off") } else null,
        Item("End of Song", sub = "Or episode, or chapter", arrow = false) { t.endOfTrack(); done("Stops after this one") },
    ) + listOf(15, 30, 45, 60, 90, 120).map { m -> Item("$m Minutes", arrow = false) { t.start(m); done("Stops in $m minutes") } }
}

internal fun Menus.listenBrainzMenu(): ListScreen = menu("ListenBrainz") {
    val lb = com.ctify.player.listenbrainz.ListenBrainz
    val s = lb.state.value
    if (s.user == null) listOf(
        Item("Enter Token\u2026", sub = "listenbrainz.org/settings") {
            pod.push(namePrompt("ListenBrainz Token", "") { tok ->
                pod.scope.launch {
                    lb.validate(tok).onSuccess { u -> lb.setSending(true); pod.back(); refresh(); pod.flash("Sending as $u") }.onFailure { pod.flash(it.message ?: "Token not accepted") }
                }
            })
        },
        Item("Your listens show on your", arrow = false, enabled = false) {},
        Item("ListenBrainz page (free).", arrow = false, enabled = false) {},
    ) else listOf(
        Item("Sending: " + if (s.sending) "On" else "Off", sub = "As ${s.user}" + if (s.queued > 0) " \u00b7 ${s.queued} waiting" else "", arrow = false) { lb.setSending(!s.sending); refresh() },
        Item("Disconnect", arrow = false) { lb.disconnect(); refresh() },
    )
}

internal fun Menus.backupMenu(): ListScreen = menu("Backup & Restore") {
    listOf(
        Item("Back Up Now", sub = "Playlists, likes, history, settings", arrow = false) {
            pod.scope.launch {
                val r = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { runCatching { Backup.save(a, a.app) } }
                pod.flash(r.exceptionOrNull()?.message ?: ("Saved to " + r.getOrNull()!!.substringAfterLast("Download/")))
            }
        },
        Item("Restore\u2026", sub = "Pick a KeyPod backup; replaces what's here", arrow = false) { a.pickBackup() },
    )
}
