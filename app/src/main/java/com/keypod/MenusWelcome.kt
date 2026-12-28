package com.keypod

// ---------- first-launch setup ----------

/** The Welcome flow: Hello, phone, Key Check, wheel, access, taste, then the keys to know. Working keys come before anything that needs them. */
fun Menus.startSetup() = pod.push(Hello { pod.push(setupPhone()) }.also { it.welcome = true })

internal fun Menus.finishSetup() {
    setupDone = true
    pod.home()
    pod.flash(uiText("Enjoy KeyPod"))
}

/** A Welcome step: a menu that fades in rather than sliding. */
internal fun Menus.step(title: String, build: suspend () -> List<Item>): ListScreen = menu(title, "", build).also { it.welcome = true }

internal fun Menus.setupPhone(): ListScreen {
    val c = a.controls
    // the real phone, not the build's fallback layout
    val titan = android.os.Build.MANUFACTURER.contains("unihertz", true) && android.os.Build.MODEL.contains("titan", true)
    return step(uiText("Phone \u00B7 2/7")) {
        listOf(
            Item("Unihertz Titan 2 Elite", sub = if (titan) uiText("Detected \u2013 tuned for it") else uiText("Keyboard and Scroll Assist")) {
                c.profile = Profile.SCROLL_ASSIST; c.circular = true; c.learned = emptyMap()
                pod.push(keyCheck())
            },
            Item(uiText("Other Keyboard Phone"), sub = uiText("QWERTY keys")) { c.profile = Profile.QWERTY; c.learned = emptyMap(); pod.push(keyCheck()) },
            Item(uiText("Other Keypad Phone"), sub = uiText("Number keys")) { c.profile = Profile.KEYPAD; c.learned = emptyMap(); pod.push(keyCheck()) },
            Item(uiText("Skip, Use Defaults"), arrow = false) { finishSetup() },
        )
    }.also { it.sel = if (titan) 0 else if (c.detected == Profile.KEYPAD) 2 else 1 }
}

/** 3/7: Down, Up, Select and Back, each taken from the key pressed for it. */
internal fun Menus.keyCheck(): Screen = KeyCheck(a.controls, { keyName(it) }) { pod.push(setupWheel()) }.also { it.welcome = true }

/** Wheel type and sensitivity, each rolled in place, so the wheel is felt while choosing. */
internal fun Menus.setupWheel(): ListScreen = step(uiText("Wheel \u00B7 4/7")) {
    val c = a.controls
    val sa = c.profile == Profile.SCROLL_ASSIST
    listOf(
        Item(uiText("Continue"), sub = if (sa) uiText("Turn the Scroll Assist circle to try it") else uiText("Scroll here to try it")) { pod.push(setupAccess()) },
        Item(uiText("Wheel: ") + if (c.circular) uiText("Circle") else uiText("Straight Swipe"), arrow = false,
            choices = listOf(uiText("Circle"), uiText("Straight Swipe")), choice = if (c.circular) 0 else 1, onChoose = { c.circular = it == 0; refresh() }) {},
        Item(uiFormat("Sensitivity: {0}", c.sensitivity), arrow = false,
            choices = (1..10).map { "$it" }, choice = c.sensitivity - 1, onChoose = { c.sensitivity = it + 1; refresh() }) {},
    )
}

/** 5/7: music, then notifications (Android 13+), asked one after the other. */
internal fun Menus.setupAccess(): ListScreen = step(uiText("Access \u00B7 5/7")) {
    listOf(
        Item(uiText("Allow"), sub = uiText("Your songs, and controls on the lock screen")) { a.askAccess { pod.push(setupYours()) } },
        Item(uiText("Not Now"), arrow = false) { pod.push(setupYours()) },
    )
}

/** 6/7, optional: only taste, Continue first so one press skips it. */
internal fun Menus.setupYours(): ListScreen = step(uiText("Yours \u00B7 6/7")) {
    val c = a.controls
    val arts = listOf(300, 600, 1200)
    val artNames = listOf(uiText("Standard"), uiText("High"), uiText("Maximum"))
    val art = arts.indexOf(c.artPx).coerceAtLeast(1)
    listOf(
        Item(uiText("Continue"), sub = uiText("Everything here can change later in Settings")) { pod.push(setupDone()) },
        Item(uiText("Style"), sub = uiText("iPod Classic or Rockbox themes")) { pod.push(setupStyle()) },
        Item(uiText("Clicker: ") + if (c.clicker) uiText("On") else uiText("Off"), arrow = false,
            choices = listOf(uiText("On"), uiText("Off")), choice = if (c.clicker) 0 else 1, onChoose = { c.clicker = it == 0; refresh() }) {},
        Item(uiText("Artwork: ") + artNames[art], arrow = false,
            choices = artNames, choice = art, onChoose = { c.artPx = arts[it]; refresh() }) {},
        Item(uiText("Like, Download, Options Keys")) { pod.push(keybinds(null).also { it.welcome = true }) },
    )
}

internal fun Menus.setupStyle(): ListScreen = step(uiText("Style")) {
    val st = a.styles
    listOf(
        Item(uiText("iPod Classic"), sub = if (st.current == null) uiText("Using it now") else uiFormat("Using {0}", st.find(st.current)?.name ?: "iPod Classic"), arrow = false) { a.applyStyle(null); refresh() },
        Item(uiText("Get Styles"), sub = uiText("Rockbox themes, fitted to your screen")) { pod.push(getStyles()) },
    )
}

/** Show Me Around: what KeyPod can do, one feature a page, then back to Ready. */
internal fun Menus.tour(): Screen {
    val blue = 0xFF58C7EF.toInt() to 0xFF2E6FB0.toInt()
    return Tour(listOf(
        Tour.Page("\u266B", blue.first, blue.second, uiText("Your Music"), uiText("Artists, albums, playlists and Cover Flow,"), uiText("sorted the iPod way.")),
        Tour.Page("\u2315", 0xFF8FD16A.toInt(), 0xFF3F8F2F.toInt(), uiText("Stream and Search"), uiText("Search, or Mix a genre, years and artist"), uiText("in one row.")),
        Tour.Page("\u2665", 0xFFFF8A9E.toInt(), 0xFFD0204A.toInt(), uiText("Liked and Downloads"), uiFormat("Press {0} to like, {1} to download.", keysFor(Act.LIKE, ""), keysFor(Act.DOWNLOAD, "")), uiFormat("Forgot a key? Hold {0} for Options.", keysFor(Act.BACK))),
        Tour.Page("\u25C9", 0xFFFFC46B.toInt(), 0xFFE07B12.toInt(), uiText("Radio"), uiText("Thousands of live stations by genre or country,"), uiText("and a list of the songs you heard.")),
        Tour.Page("\u25D0", 0xFFC59BFF.toInt(), 0xFF6B3FC0.toInt(), uiText("Styles"), uiText("Dress KeyPod in Rockbox themes,"), uiText("fitted to your screen.")),
        Tour.Page("\u2601", 0xFFB7C2CF.toInt(), 0xFF5E6B7A.toInt(), uiText("Offline Mode"), uiText("Only the music on your phone,"), uiText("nothing goes online.")),
        Tour.Page("\u201C", 0xFF7FE0D6.toInt(), 0xFF1F9A8E.toInt(), uiText("Lyrics"), uiText("On Now Playing press select twice"), uiText("for lyrics that follow the song.")),
    )) { pod.back() }.also { it.welcome = true }
}

/** 7/7: the keys to know on this phone (as Key Check left them), Start, and the optional tour. */
internal fun Menus.setupDone(): ListScreen = step(uiText("Ready \u00B7 7/7")) {
    val c = a.controls
    val scroll = when { c.profile == Profile.SCROLL_ASSIST -> "Scroll Assist " + if (c.circular) "circle" else "swipe"; c.profile == Profile.QWERTY -> keysFor(Act.UP) + " / " + keysFor(Act.DOWN); else -> "2 / 8" }
    listOf(
        Item(uiText("Start"), arrow = false) { finishSetup() },
        Item(uiText("Show Me Around"), sub = uiText("A short tour, 7 pages")) { pod.push(tour()) },
    ) + listOf(
        "Scroll" to scroll,
        "Select (hold: song menu)" to keysFor(Act.SELECT),
        "Back / menu" to keysFor(Act.BACK),
        "Play / pause" to keysFor(Act.PLAY),
        "Previous / next" to keysFor(Act.PREV, "Left").let { p -> "$p / " + keysFor(Act.NEXT, "Right") },
        "Like" to keysFor(Act.LIKE, ""),
        "Download" to keysFor(Act.DOWNLOAD, ""),
        "Options (forgot a key?)" to uiFormat("Hold {0}", keysFor(Act.BACK)),
    ).map { (what, keys) -> Item(uiText(what), sub = keys, arrow = false, enabled = false) {} }
}
