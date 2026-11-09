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

internal fun Menus.settings(): ListScreen = menu("Settings") {
    val ui = PlayerHub.ui.value
    listOf(
        Item("Shuffle: " + if (ui.shuffle) "Songs" else "Off", arrow = false) { PlayerHub.toggleShuffle(); pod.postDelayed({ refresh() }, 150) },
        Item("Repeat: " + when (ui.repeatMode) { Player.REPEAT_MODE_ALL -> "All"; Player.REPEAT_MODE_ONE -> "One"; else -> "Off" }, arrow = false) {
            PlayerHub.cycleRepeat(); pod.postDelayed({ refresh() }, 150)
        },
        Item("Styles: " + (a.styles.find(a.styles.current)?.name ?: "iPod Classic")) { pod.push(stylesMenu()) },
        Item("Wheel Sensitivity: ${a.controls.sensitivity}") { pod.push(sensitivity()) },
        Item("Artwork: " + when (a.controls.artPx) { 300 -> "Standard"; 1200 -> "Maximum"; else -> "High" }) { pod.push(artwork()) },
        Item("Controls") { pod.push(controlsMenu()) },
        Item("Help", sub = "Every feature explained, with pictures") { pod.push(helpMenu()) },
        Item("Setup", sub = "Run the welcome steps again") { startSetup() },
        Item("Clicker: " + if (a.controls.clicker) "On" else "Off", arrow = false) { a.controls.clicker = !a.controls.clicker; refresh() },
        Item("Offline Mode: " + if (NetworkGate.offline.value) "On" else "Off", arrow = false) {
            NetworkGate.setOffline(!NetworkGate.offline.value)
            pod.flash(if (NetworkGate.offline.value) "Offline: only music on your phone" else "Online")
            refresh()
        },
        Item("Audio Quality: " + Videos.AUDIO_QUALITIES.first { it.first == Videos.audioItag(a) }.second, sub = "Streaming and song downloads, when YouTube has it", arrow = false) {
            val q = Videos.AUDIO_QUALITIES; Videos.setAudioItag(a, q[(q.indexOfFirst { it.first == Videos.audioItag(a) } + 1) % q.size].first); refresh()
        },
        Item("Download Quality: " + Quality.label(a).substringBefore(" ("), sub = "How saved songs are made") {
            pod.push(menu("Download Quality") {
                Quality.DOWNLOAD.map { (v, label) ->
                    Item((if (v == Quality.download(a)) "\u2713 " else "") + label, arrow = false,
                        sub = if (v == -1) "Same sound as the source, never squeezed again" else null) { Quality.setDownload(a, v); pod.back(); refresh() }
                }
            })
        },
        Item("Sound", sub = "Bass, treble, equalizer, effects") { pod.push(soundMenu()) },
        Item("Sleep Timer: " + (com.ctify.player.player.SleepTimer.endsAt.value?.let { if (it == com.ctify.player.player.SleepTimer.END_OF_TRACK) "End of Song" else "${((it - System.currentTimeMillis()) / 60_000) + 1} min left" } ?: "Off")) { pod.push(sleepMenu()) },
        Item("ListenBrainz", sub = com.ctify.player.listenbrainz.ListenBrainz.state.value.let { s -> if (s.user == null) "Share what you listen to" else (if (s.sending) "Sending as " else "Paused \u2013 ") + s.user }) { pod.push(listenBrainzMenu()) },
        Item("Backup & Restore") { pod.push(backupMenu()) },
        Item("Downloads", sub = if (NetworkGate.wifiOnlyDownloads.value) "Wi-Fi only" else "Wi-Fi and mobile data") { pod.push(downloadSettings()) },
        Item("About") { pod.push(about()) },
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
    listOf(Item((if (cur == null) "\u2713 " else "") + "iPod Classic", arrow = false) { a.applyStyle(null); refresh() }) +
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
// ---------- first-launch setup ----------


/** The Welcome flow: KeyPod fading in, then phone, wheel, keys, sounds, style, permissions, tour, keys to know. */
fun Menus.startSetup() = pod.push(Hello { pod.push(setupPhone()) }.also { it.welcome = true })

internal fun Menus.finishSetup() {
    setupDone = true
    pod.home()
    pod.flash("Enjoy KeyPod")
}

/** A Welcome step: a menu that fades in rather than sliding. */
internal fun Menus.step(title: String, build: suspend () -> List<Item>): ListScreen = menu(title, "", build).also { it.welcome = true }

internal fun Menus.setupPhone(): ListScreen {
    val c = a.controls
    // the real phone, not the build's fallback layout
    val titan = android.os.Build.MANUFACTURER.contains("unihertz", true) && android.os.Build.MODEL.contains("titan", true)
    return step("Your Phone \u00B7 1/9") {
        listOf(
            Item("Which phone is this?", arrow = false, enabled = false) {},
            Item("Unihertz Titan 2 Elite", sub = if (titan) "Detected \u2013 tuned for it" else "Keyboard and Scroll Assist") {
                c.profile = Profile.SCROLL_ASSIST; c.circular = true; c.learned = emptyMap()
                pod.push(setupWheel())
            },
            Item("Other Keyboard Phone", sub = "QWERTY keys") { c.profile = Profile.QWERTY; c.learned = emptyMap(); pod.push(setupWheel()) },
            Item("Other Keypad Phone", sub = "Number keys") { c.profile = Profile.KEYPAD; c.learned = emptyMap(); pod.push(setupWheel()) },
            Item("Skip, Use Defaults", arrow = false) { finishSetup() },
        )
    }.also { it.sel = if (titan) 1 else if (c.detected == Profile.KEYPAD) 3 else 2 }
}

/** Wheel type and sensitivity, tried out on this very list. */
internal fun Menus.setupWheel(): ListScreen = step("Wheel \u00B7 2/9") {
    val c = a.controls
    val sa = c.profile == Profile.SCROLL_ASSIST
    listOf(
        Item("Continue", sub = if (sa) "Turn the Scroll Assist circle to try the levels" else "Scroll here to try the levels") { pod.push(setupKeybinds()) },
        Item("Wheel: " + if (c.circular) "Circle" else "Straight Swipe", sub = if (c.circular) "Draw circles, like the iPod's wheel" else "Swipe up and down", arrow = false) { c.circular = !c.circular; refresh() },
    ) + (10 downTo 1).map { n ->
        val name = when (n) { 1 -> " (lowest)"; 5 -> " (default)"; 10 -> " (highest)"; else -> "" }
        Item((if (n == c.sensitivity) "\u2713 " else "") + "Sensitivity $n$name", arrow = false) { c.sensitivity = n; refresh(); pod.flash("Sensitivity $n") }
    }
}

internal fun Menus.setupKeybinds(): ListScreen = keybinds { pod.push(setupSounds()) }.also { it.welcome = true }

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

internal fun Menus.setupSounds(): ListScreen = step("Sound \u00B7 4/9") {
    val c = a.controls
    listOf(
        Item("Continue") { pod.push(setupStyle()) },
        Item("Clicker: " + if (c.clicker) "On" else "Off", sub = "The wheel's tick sound", arrow = false) { c.clicker = !c.clicker; refresh() },
        Item("Artwork: " + when (c.artPx) { 300 -> "Standard"; 1200 -> "Maximum"; else -> "High" }, sub = "Sharper covers use more data", arrow = false) {
            c.artPx = when (c.artPx) { 300 -> 600; 600 -> 1200; else -> 300 }; refresh()
        },
    )
}

internal fun Menus.setupStyle(): ListScreen = step("Style \u00B7 5/9") {
    val st = a.styles
    listOf(
        Item("Continue", sub = "Using " + (st.find(st.current)?.name ?: "iPod Classic")) { pod.push(setupMusic()) },
        Item("iPod Classic", sub = "The look you see now", arrow = false) { a.applyStyle(null); refresh() },
        Item("Get Styles", sub = "Rockbox themes, fitted to your screen") { pod.push(getStyles()) },
    )
}

internal fun Menus.setupMusic(): ListScreen = step("Music \u00B7 6/9") {
    listOf(
        Item("Allow Music Access", sub = "To find the songs on your phone") { a.askMusic(); pod.push(setupNotify()) },
        Item("Not Now", arrow = false) { pod.push(setupNotify()) },
    )
}

internal fun Menus.setupNotify(): Screen =
    if (android.os.Build.VERSION.SDK_INT < 33) tour()
    else step("Notifications \u00B7 7/9") {
        listOf(
            Item("Allow Notifications", sub = "Player controls on the lock screen") { a.askNotifications(); pod.push(tour()) },
            Item("Not Now", arrow = false) { pod.push(tour()) },
        )
    }

/** 8/9: what KeyPod can do, one feature a page. */
internal fun Menus.tour(): Screen {
    val keypad = a.controls.profile == Profile.KEYPAD
    val blue = 0xFF58C7EF.toInt() to 0xFF2E6FB0.toInt()
    return Tour(listOf(
        Tour.Page("\u266B", blue.first, blue.second, "Your Music", "Artists, albums, playlists and Cover Flow,", "sorted the iPod way."),
        Tour.Page("\u2315", 0xFF8FD16A.toInt(), 0xFF3F8F2F.toInt(), "Stream and Search", "Search YouTube Music as you type, or mix", "filters: 90s + Rock + Most Popular."),
        Tour.Page("\u2665", 0xFFFF8A9E.toInt(), 0xFFD0204A.toInt(), "Liked and Downloads", "Press " + keysFor(Act.LIKE, "") + " to like, " + keysFor(Act.DOWNLOAD, "") + " to download.", "Forgot a key? Hold " + keysFor(Act.BACK) + " for Options."),
        Tour.Page("\u25C9", 0xFFFFC46B.toInt(), 0xFFE07B12.toInt(), "Radio", "Thousands of live stations by genre or country,", "and a list of the songs you heard."),
        Tour.Page("\u25D0", 0xFFC59BFF.toInt(), 0xFF6B3FC0.toInt(), "Styles", "Dress KeyPod in Rockbox themes,", "fitted to your screen."),
        Tour.Page("\u2601", 0xFFB7C2CF.toInt(), 0xFF5E6B7A.toInt(), "Offline Mode", "Only the music on your phone,", "nothing goes online."),
        Tour.Page("\u201C", 0xFF7FE0D6.toInt(), 0xFF1F9A8E.toInt(), "Lyrics", "On Now Playing press select twice", "for lyrics that follow the song."),
    )) { pod.push(setupDone()) }.also { it.welcome = true }
}

/** The keys to know on this phone, then Start. */
internal fun Menus.setupDone(): ListScreen = step("Ready \u00B7 9/9") {
    val c = a.controls
    val keypad = c.profile == Profile.KEYPAD
    val scroll = when { c.profile == Profile.SCROLL_ASSIST -> "Scroll Assist " + if (c.circular) "circle" else "swipe"; c.profile == Profile.QWERTY -> keysFor(Act.UP) + " / " + keysFor(Act.DOWN); else -> "2 / 8" }
    listOf(Item("Start", arrow = false) { finishSetup() }) + listOf(
        "Scroll" to scroll,
        "Select (hold: song menu)" to keysFor(Act.SELECT),
        "Back / menu" to keysFor(Act.BACK),
        "Play / pause" to keysFor(Act.PLAY),
        "Previous / next" to keysFor(Act.PREV, "Left").let { p -> "$p / " + keysFor(Act.NEXT, "Right") },
        "Like" to keysFor(Act.LIKE, ""),
        "Download" to keysFor(Act.DOWNLOAD, ""),
        "Options (forgot a key?)" to "Hold " + keysFor(Act.BACK),
    ).map { (what, keys) -> Item(what, sub = keys, arrow = false, enabled = false) {} }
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
