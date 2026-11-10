package com.keypod

// ---------- first-launch setup ----------

/** The Welcome flow: Hello, phone, Key Check, wheel, access, taste, then the keys to know. Working keys come before anything that needs them. */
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
    return step("Phone \u00B7 2/7") {
        listOf(
            Item("Unihertz Titan 2 Elite", sub = if (titan) "Detected \u2013 tuned for it" else "Keyboard and Scroll Assist") {
                c.profile = Profile.SCROLL_ASSIST; c.circular = true; c.learned = emptyMap()
                pod.push(keyCheck())
            },
            Item("Other Keyboard Phone", sub = "QWERTY keys") { c.profile = Profile.QWERTY; c.learned = emptyMap(); pod.push(keyCheck()) },
            Item("Other Keypad Phone", sub = "Number keys") { c.profile = Profile.KEYPAD; c.learned = emptyMap(); pod.push(keyCheck()) },
            Item("Skip, Use Defaults", arrow = false) { finishSetup() },
        )
    }.also { it.sel = if (titan) 0 else if (c.detected == Profile.KEYPAD) 2 else 1 }
}

/** 3/7: Down, Up, Select and Back, each taken from the key pressed for it. */
internal fun Menus.keyCheck(): Screen = KeyCheck(a.controls, { keyName(it) }) { pod.push(setupWheel()) }.also { it.welcome = true }

/** Wheel type and sensitivity, each rolled in place, so the wheel is felt while choosing. */
internal fun Menus.setupWheel(): ListScreen = step("Wheel \u00B7 4/7") {
    val c = a.controls
    val sa = c.profile == Profile.SCROLL_ASSIST
    listOf(
        Item("Continue", sub = if (sa) "Turn the Scroll Assist circle to try it" else "Scroll here to try it") { pod.push(setupAccess()) },
        Item("Wheel: " + if (c.circular) "Circle" else "Straight Swipe", arrow = false,
            choices = listOf("Circle", "Straight Swipe"), choice = if (c.circular) 0 else 1, onChoose = { c.circular = it == 0; refresh() }) {},
        Item("Sensitivity: ${c.sensitivity}", arrow = false,
            choices = (1..10).map { "$it" }, choice = c.sensitivity - 1, onChoose = { c.sensitivity = it + 1; refresh() }) {},
    )
}

/** 5/7: music, then notifications (Android 13+), asked one after the other. */
internal fun Menus.setupAccess(): ListScreen = step("Access \u00B7 5/7") {
    listOf(
        Item("Allow", sub = "Your songs, and controls on the lock screen") { a.askAccess { pod.push(setupYours()) } },
        Item("Not Now", arrow = false) { pod.push(setupYours()) },
    )
}

/** 6/7, optional: only taste, Continue first so one press skips it. */
internal fun Menus.setupYours(): ListScreen = step("Yours \u00B7 6/7") {
    val c = a.controls
    val arts = listOf(300, 600, 1200)
    val artNames = listOf("Standard", "High", "Maximum")
    val art = arts.indexOf(c.artPx).coerceAtLeast(1)
    listOf(
        Item("Continue", sub = "Everything here can change later in Settings") { pod.push(setupDone()) },
        Item("Style", sub = "iPod Classic or Rockbox themes") { pod.push(setupStyle()) },
        Item("Clicker: " + if (c.clicker) "On" else "Off", arrow = false,
            choices = listOf("On", "Off"), choice = if (c.clicker) 0 else 1, onChoose = { c.clicker = it == 0; refresh() }) {},
        Item("Artwork: " + artNames[art], arrow = false,
            choices = artNames, choice = art, onChoose = { c.artPx = arts[it]; refresh() }) {},
        Item("Like, Download, Options Keys") { pod.push(keybinds(null).also { it.welcome = true }) },
    )
}

internal fun Menus.setupStyle(): ListScreen = step("Style") {
    val st = a.styles
    listOf(
        Item("iPod Classic", sub = if (st.current == null) "Using it now" else "Using " + (st.find(st.current)?.name ?: "iPod Classic"), arrow = false) { a.applyStyle(null); refresh() },
        Item("Get Styles", sub = "Rockbox themes, fitted to your screen") { pod.push(getStyles()) },
    )
}

/** Show Me Around: what KeyPod can do, one feature a page, then back to Ready. */
internal fun Menus.tour(): Screen {
    val blue = 0xFF58C7EF.toInt() to 0xFF2E6FB0.toInt()
    return Tour(listOf(
        Tour.Page("\u266B", blue.first, blue.second, "Your Music", "Artists, albums, playlists and Cover Flow,", "sorted the iPod way."),
        Tour.Page("\u2315", 0xFF8FD16A.toInt(), 0xFF3F8F2F.toInt(), "Stream and Search", "Search, or Mix a genre, years and artist", "in one row."),
        Tour.Page("\u2665", 0xFFFF8A9E.toInt(), 0xFFD0204A.toInt(), "Liked and Downloads", "Press " + keysFor(Act.LIKE, "") + " to like, " + keysFor(Act.DOWNLOAD, "") + " to download.", "Forgot a key? Hold " + keysFor(Act.BACK) + " for Options."),
        Tour.Page("\u25C9", 0xFFFFC46B.toInt(), 0xFFE07B12.toInt(), "Radio", "Thousands of live stations by genre or country,", "and a list of the songs you heard."),
        Tour.Page("\u25D0", 0xFFC59BFF.toInt(), 0xFF6B3FC0.toInt(), "Styles", "Dress KeyPod in Rockbox themes,", "fitted to your screen."),
        Tour.Page("\u2601", 0xFFB7C2CF.toInt(), 0xFF5E6B7A.toInt(), "Offline Mode", "Only the music on your phone,", "nothing goes online."),
        Tour.Page("\u201C", 0xFF7FE0D6.toInt(), 0xFF1F9A8E.toInt(), "Lyrics", "On Now Playing press select twice", "for lyrics that follow the song."),
    )) { pod.back() }.also { it.welcome = true }
}

/** 7/7: the keys to know on this phone (as Key Check left them), Start, and the optional tour. */
internal fun Menus.setupDone(): ListScreen = step("Ready \u00B7 7/7") {
    val c = a.controls
    val scroll = when { c.profile == Profile.SCROLL_ASSIST -> "Scroll Assist " + if (c.circular) "circle" else "swipe"; c.profile == Profile.QWERTY -> keysFor(Act.UP) + " / " + keysFor(Act.DOWN); else -> "2 / 8" }
    listOf(
        Item("Start", arrow = false) { finishSetup() },
        Item("Show Me Around", sub = "A short tour, 7 pages") { pod.push(tour()) },
    ) + listOf(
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
