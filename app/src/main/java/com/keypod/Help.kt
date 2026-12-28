package com.keypod

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.os.SystemClock

/**
 * Help: "How Do I…" task articles, the parts of KeyPod, and Unihertz notes (after docs/previews/help.html).
 * Article text uses a tiny markup: **bold**, `code`, and {SELECT} / {BACK} / … for a key chip showing the
 * user's own key for that [Act]. Pictures live in assets/help/<name>.png.
 */
object Help {
    enum class Kind { STEPS, DL, P, TIP }
    enum class Style { TEXT, BOLD, CODE, KEY }
    data class Run(val text: String, val style: Style)

    /** A tiny drawing of a list screen; rows are "label" or "label|grey sub", row [on] highlighted. */
    class Shot(val title: String, val on: Int, vararg rows: String) { val rows = rows.toList() }
    /** [body]: steps, paragraphs or meanings; [terms]: the dl terms; [shot] drawn under step [shotAt]. */
    class Section(val title: String?, val kind: Kind, val body: List<String>, val terms: List<String> = emptyList(), val shot: Shot? = null, val shotAt: Int = -1)
    class Article(val id: String, val title: String, val icon: String, val where: List<String>, val intro: String, val sections: List<Section>, val see: List<String>, val picture: String? = null)

    private fun steps(t: String, vararg s: String, shot: Shot? = null, at: Int = s.size - 1) = Section(t, Kind.STEPS, s.toList(), shot = shot, shotAt = at)
    private fun dl(t: String, vararg d: Pair<String, String>) = Section(t, Kind.DL, d.map { it.second }, d.map { it.first })
    private fun p(t: String?, vararg s: String) = Section(t, Kind.P, s.toList())
    private fun tip(s: String) = Section(null, Kind.TIP, listOf(s))

    val ARTICLES = listOf(
        Article("addon", "Add a Movies & TV Add-on", "Film", listOf("Movies & TV", "Add-ons", "Browse Add-ons"),
            "Add-ons bring more films and shows into Movies & TV: lists to browse, posters and episode lists, the video itself, and subtitles. They are Stremio's add-ons, the same ones the Stremio app uses, and KeyPod lists them for you.",
            listOf(
                dl("What add-ons do", "Catalogues" to "Lists such as Popular Movies or New Series. They show up as rows in Movies & TV.",
                    "Info" to "Posters, years and the seasons and episodes of a series.",
                    "Streams" to "The video. Without a stream add-on a film opens but says “No streams found”.",
                    "Subtitles" to "Subtitle languages, chosen on the film's page before you play."),
                tip("KeyPod comes with two: **Cinemeta** (catalogues and info) and **OpenSubtitles** (subtitles). Neither has streams, so out of the box only Free Movies & TV plays. Add a stream add-on to watch the rest."),
                steps("Pick one from the lists",
                    "**Open Movies & TV → Add-ons → Browse Add-ons.** Stremio's official list comes first, then the community list (several hundred).",
                    "**Narrow it down.** The **Show** row rolls in place: All, Streams, Catalogues or Subtitles. Or select **Search Add-ons…** and type a name or a word like “anime” or “subtitles”.",
                    "**Hold {SELECT}** on one to read what it does and its address.",
                    "**Press {SELECT}** to install it. **Installed <name>** means it worked; a ✓ marks it in the list from then on.",
                    "**Go back to Movies & TV** with {BACK}. Its catalogues are new rows there. Open any film: the streams from all your add-ons are listed, {SELECT} plays one, holding {SELECT} downloads it to `Movies/KeyPod`.",
                    shot = Shot("Add-ons", 0, "Browse Add-ons|Stremio's official and community lists", "Type an Address…|Its manifest.json link", "Installed", "Cinemeta|The official add-on for movie…"), at = 0),
                steps("Grey rows: set up on their website first",
                    "Some add-ons need your settings (language, quality, an account) before they work. They're grey; select one to see its setup address.",
                    "Open that address in the phone's browser, finish the setup, and copy the add-on address it gives you at the end (it ends in `manifest.json`, or starts with `stremio://`).",
                    "Back in **Add-ons**, a **Paste Address** row is waiting with the copied link: select it."),
                steps("An add-on that isn't listed",
                    "Copy its address in the browser (an **Install** button's link works too) and use **Paste Address**, or select **Type an Address…** and type it. You can leave out `https://` and `/manifest.json`."),
                p("Good to know", "Web streams are listed first, then torrents (marked ⇄ Torrent). A torrent comes from other people sharing it, so it starts in a few seconds when many share it and not at all when nobody does; then try another one. While it plays your phone also shares a little of it (at most 100 kB/s), and your IP address is visible to the others sharing it. When you close the film, what was fetched is deleted. Torrents play but can't be saved yet.",
                    "**Remove** an add-on: hold {SELECT} on it in Add-ons. **Reset to Defaults** brings back just Cinemeta and OpenSubtitles.",
                    "Offline Mode hides Add-ons and the catalogues. Downloaded films still play."),
                dl("If something goes wrong", "“Isn't answering”" to "The lists still show some add-ons that have shut down. Pick another one.",
                    "“Not an add-on”" to "The address is mistyped or cut short. Check every letter, or copy and paste it instead.",
                    "“Not reachable” under its name" to "The add-on's server is down or moved. Try later, or remove it and add its new address.",
                    "“No streams found”" to "None of your add-ons has a stream for this title, or you have no stream add-on yet.",
                    "“No one is sharing this torrent”" to "Nobody has that torrent right now. Pick another stream, ideally one with many people sharing it (add-ons often show the count).",
                    "“Only torrent streams” when saving" to "Torrents play but can't be saved yet. Hold {SELECT} on a web stream to save that instead.",
                    "No new rows in Movies & TV" to "The add-on has no catalogues; it only adds streams or subtitles. That's normal."),
            ), listOf("movies", "offline", "flac")),

        Article("playlist", "Make a Playlist and Colour It", "Playlists", listOf("Music", "Playlists", "New Playlist…"),
            "Playlists are your own lists of songs, from your phone and from streaming alike. Each one can have a colour, so you find it at a glance.",
            listOf(
                steps("Make one", "Open **Music → Playlists** and select **New Playlist…**",
                    "Type a name and press {SELECT}. It's made, empty, and comes first in the list.",
                    "Find a song anywhere (an album, a search, a genre) and **hold {SELECT}** on it. Its cover flips over to the song's menu.",
                    "Choose **Add to Playlist**, then your playlist. A whole album, artist or search result works the same way: hold {SELECT} on it and every song in it is added.",
                    shot = Shot("Song menu", 3, "Play", "Play Next", "Add to Queue", "Add to Playlist", "Download")),
                steps("Give it a colour", "In **Music → Playlists**, hold {SELECT} on the playlist.",
                    "Select **Colour**. The colour now rolls inside the row: turn the wheel through the nine colours.",
                    "Press {SELECT} to keep one, or {BACK} to leave it as it was. The dot before the name and the highlight take that colour."),
                dl("Change it later", "Move or remove a song" to "Open the playlist and hold {SELECT} on the song: Move Up, Move Down, Remove. Undo is offered at the top for a while.",
                    "Rename or delete" to "Hold {SELECT} on the playlist. Delete can be undone from the top of Playlists.",
                    "On-The-Go" to "A quick list for right now: the song menu's Add to On-The-Go. Clear it when you're done."),
                p("Good to know", "Liked Songs, Recently Played and Top 25 are made for you and can't be edited or coloured.", "Playlists are part of Settings → Backup & Restore."),
            ), listOf("getting-around", "music", "offline")),

        Article("mix", "Mix 90s–2000s Rock", "Mix", listOf("Search / Discover", "Mix"),
            "The Mix row builds one long list from a genre, a range of years and, if you like, an artist. Best known songs come first, rarer ones as you scroll.",
            listOf(
                steps("Steps", "Open **Search / Discover** and turn to the **Mix** row: “Mix: Any genre · Any years · Any artist”.",
                    "Press {SELECT}. The genre lights up: turn to **Rock**, press {SELECT}.",
                    "**From** lights up: turn to **90s**, press {SELECT}.",
                    "**To** lights up. It only offers the 90s and later: turn to **2000s**, press {SELECT}. (Leave it on 90s for just the 90s.)",
                    "**Artist** lights up: leave Any artist, or pick one of the genre's best known, or Type a Name…; press {SELECT}. The mix opens as “Rock 90s–2000s”.",
                    shot = Shot("Search / Discover", 1, "Search…", "Mix|Rock · 90s – 2000s · Any artist", "Genres")),
                p("Good to know", "Press {BACK} at any step to cancel; the row keeps what it had.",
                    "The mix keeps loading as you scroll and gets more niche the further you go.",
                    "Each decade in the range is fetched separately, so a long range like 60s–2020s takes a moment longer.",
                    "Hide Live Versions, Remixes and Covers in **Settings → Quality & Data** apply to mixes too."),
                dl("If something goes wrong", "Few songs" to "A small genre in a short range has little to offer. Widen the years or pick Any artist.",
                    "Row is grey" to "Offline Mode is on. Mixes need the internet."),
            ), listOf("search", "offline")),

        Article("flac", "Save Songs as FLAC", "Downloads", listOf("Settings", "Download Quality"),
            "Downloaded songs play with no signal. Download Quality decides how they're saved: smaller AAC files or FLAC.",
            listOf(
                steps("Choose FLAC", "Open **Settings → Download Quality**.", "Select **FLAC**. The tick moves to it.",
                    "From now on every download is saved as FLAC. Songs you saved before stay as they were."),
                steps("Download a song", "Press {DOWNLOAD} while a song plays, or hold {SELECT} on any song, album or playlist and choose **Download**.",
                    "A note says it's downloading. Saved songs show ↓ at the end of their row and are in **Music → Downloads**."),
                p("What FLAC means here", "FLAC keeps the sound exactly as KeyPod received it, never squeezed a second time. For songs streamed from YouTube that's the best stream there is, not studio quality: it can't sound better than the source, but it can't lose anything more either.",
                    "Live recordings from the Internet Archive and some Audius uploads are real FLAC originals; those are saved as they are.",
                    "FLAC files are about 5 times bigger than AAC 256k."),
                p("Good to know", "**Settings → Downloads → Wi-Fi Only** holds downloads until you're on Wi-Fi; a note says “Waits for Wi-Fi”.",
                    "**Audio Quality** (in the same section) is for streaming, not for saved songs."),
            ), listOf("offline", "music")),

        Article("keys", "Change What a Key Does", "Key", listOf("Settings", "Controls", "Keys"),
            "Every action can have the key you want: select, back, play, like, download, skipping and more.",
            listOf(
                steps("Change one key", "Open **Settings → Controls → Keys**. Each action is listed with its key under it.",
                    "Select the action, for example **Like**.", "Press the new key. It's saved at once, and the list shows it.",
                    shot = Shot("Keys", 2, "Select|{SELECT} (hold: song menu)", "Back|{BACK} (hold: Options)", "Like|{LIKE}", "Download|{DOWNLOAD}")),
                steps("Set them all at once", "Select **Learn All Keys**.", "Press each key as it's asked for. Hold any key to skip one and keep what it had."),
                p("Good to know", "**Reset Keys** goes back to the phone's defaults.",
                    "Forgot a key? Hold {BACK} anywhere: the Options popup lists every action with its key.",
                    "**Key Test** (also in Controls) shows what each key sends, if one does nothing.",
                    "Setup (in Settings) runs the Key Check again: Up, Down, Select, Back."),
                dl("If something goes wrong", "A key does nothing" to "Some keys never reach apps (the home key, some side keys). Pick another one.",
                    "Typing jumps around in lists" to "Letter keys jump to the first row starting with that letter. If you gave a letter an action, that key does the action instead."),
            ), listOf("getting-around", "titan")),

        Article("podcast", "Subscribe to a Podcast", "Podcast", listOf("Podcasts", "Search…"),
            "Subscribe to a show and its new episodes collect in New Episodes, with a count of how many are waiting.",
            listOf(
                steps("Steps", "Open **Podcasts → Search…** and type the show's name. Apple's and the open fyyd directory are both searched.",
                    "Select the show. Its page lists the episodes, newest first.",
                    "Select **Subscribe**, the first row. It changes to ✓ Subscribed.",
                    "New episodes now show in **Podcasts → New Episodes**; the red bubble says how many."),
                dl("Episodes", "Blue dot" to "Not played yet.", "Thin bar" to "How far you got. Episodes start where you stopped.",
                    "Hold {SELECT}" to "Download, Mark as Unplayed, Delete Download.",
                    "Speed" to "Podcasts → Speed rolls in place: 0.75× to 2×, the voice keeps its pitch."),
                dl("Other ways in", "YouTube Podcasts" to "Shows and video podcasts on YouTube.",
                    "Add Show by Address…" to "Any podcast feed (RSS) link, private ones too.",
                    "Language" to "Rolls in place; sets the language for search and Top Shows."),
                dl("If something goes wrong", "“Not a podcast feed”" to "The address isn't an RSS feed. Copy the feed link, not the show's web page.",
                    "Nothing new" to "New Episodes only lists shows you subscribed to."),
            ), listOf("podcasts", "offline")),

        Article("offline", "Listen With No Internet", "Cloud", listOf("Settings", "Offline Mode"),
            "Download what you want first, then Offline Mode keeps KeyPod off the internet completely.",
            listOf(
                steps("Before you go", "Download songs, albums or playlists: hold {SELECT} on them and choose **Download**, or press {DOWNLOAD} on the playing song.",
                    "Podcast episodes: hold {SELECT} on the episode, **Download**. Films: hold {SELECT} on a stream.",
                    "Check **Music → Downloads**: everything saved is there."),
                steps("Turn it on", "Open **Settings** and select **Offline Mode**. The switch turns green.", "A note says “Offline: only music on your phone”."),
                p("What changes", "Search / Discover, Radio and add-ons turn grey; selecting them says why.",
                    "Music only lists songs on your phone and downloads. Downloaded Episodes and Movies & TV → Downloaded still play."),
            ), listOf("flac", "music")),

        Article("style", "Get a Rockbox Style", "Palette", listOf("Settings", "Styles", "Get Styles"),
            "Styles dress KeyPod in Rockbox themes made for real iPods, fitted to your screen.",
            listOf(
                steps("Steps", "Open **Settings → Styles → Get Styles**.", "Pick **Most Popular** or a year. The list grows as you scroll.",
                    "Select a theme to see who made it, how often it was downloaded and whether it works with current Rockbox.",
                    "Select **Install**. KeyPod downloads it and switches to it."),
                steps("Fit it to your screen", "In **Settings → Styles**, hold {SELECT} on the style.",
                    "**Player Options** sets how Now Playing is fitted: the theme's own layout, or KeyPod's layout in the theme's colours.",
                    "Menus Fit and Background roll in place."),
                p("Good to know", "Themes are kept in `Download/KeyPod/Styles`; **Import .zip…** installs one you got elsewhere.",
                    "**iPod Classic** at the top goes back to the normal look.",
                    "Under a style, the menus keep its look: icons, colours and the mini player follow the theme or step aside."),
                dl("If something goes wrong", "Looks squashed" to "Made for a tall iPod screen. Try the other Player Fit.",
                    "“Made for an older Rockbox”" to "It may miss parts. Most still work."),
            ), listOf("square")),

        Article("sleep", "Fall Asleep to Music", "Moon", listOf("Settings", "Sleep Timer"),
            "The sleep timer stops playback after a while, or at the end of the song.",
            listOf(steps("Steps", "Open **Settings → Sleep Timer**, or hold {SELECT} on Now Playing.",
                "Pick **End of Song** (or episode, or chapter), or 15, 30, 45, 60, 90 or 120 minutes.",
                "Settings shows the minutes left. **Turn Off** cancels it.")), listOf("now")),

        Article("battery", "Stop Music Cutting Out", "Battery", listOf("Phone Settings", "Apps", "KeyPod", "Battery"),
            "If music stops a while after the screen goes off, the phone is putting KeyPod to sleep to save battery.",
            listOf(
                steps("Steps", "Open the phone's own **Settings → Apps → KeyPod**.", "Select **Battery** (on some phones: App battery usage).", "Choose **Unrestricted**."),
                p("Good to know", "Allow notifications for KeyPod too: the player in the notification keeps it running and gives you controls on the lock screen.",
                    "Streaming stops if the signal drops. Downloaded songs don't."),
            ), listOf("offline", "titan")),

        Article("getting-around", "Getting Around", "Help", listOf("Anywhere"),
            "KeyPod works like an iPod classic: a list, a wheel, select and menu.",
            listOf(
                dl("The basics", "Turn the wheel" to "Moves through the list. On the Titan: Scroll Assist, or your Up and Down keys.",
                    "Select ({SELECT})" to "Opens the highlighted row.", "Menu ({BACK})" to "Goes back one step.",
                    "Hold select" to "On a song, album, playlist, show or film: its cover flips over to everything you can do with it.",
                    "Hold menu" to "Options: every action with its key, and Help for This Screen."),
                dl("What the screen tells you", "Grey row" to "Can't be used right now; selecting it says why.",
                    "Grey section title" to "The wheel skips it; it stays pinned at the top while you're in that section.",
                    "Coloured dot" to "A playlist's or genre's colour.", "Mini player" to "At the bottom: what's playing."),
                p("Good to know", "On phones with letter keys, typing a letter jumps to the first row starting with it.", "**Settings → Menu Size**: Compact, Standard or Large rows."),
            ), listOf("keys", "music"), "main"),
        Article("music", "Music", "Songs", listOf("Music"), "Your songs: on the phone, downloaded and streamed ones you saved.",
            listOf(
                p("Cover Flow on top", "Turn up past the first row into the covers; turn to flip through your albums; {SELECT} turns one round to its songs. {BACK} drops back to the list."),
                dl("The rows", "Playlists, Artists, Albums, Songs" to "With how many each holds.",
                    "More" to "Opens in place: Genres, Composers, Compilations, Audiobooks, Recently Added, Smart Playlists, Downloads, Music Videos."),
            ), listOf("playlist", "flac")),
        Article("search", "Search / Discover", "Search", listOf("Search / Discover"), "Search for anything, or browse by genre, mood and decade. Nothing is picked for you.",
            listOf(dl("The rows", "Search…" to "Type an artist, song or album. Real artists only: no uploads, compilations or videos.",
                "Jump Back In" to "Your last 3 searches and the last genre or artist you opened.",
                "Mix" to "Genre, years from–to and artist in one row.",
                "Genres, Moods, Decades" to "Best known first, more niche as you scroll. The **Order** row on each page (or **Settings → Genre Order**) switches to Mixed, Deep Cuts or Shuffled.",
                "Live & Rare, Independent" to "Concerts and old records from the Internet Archive; artists' own uploads on Audius.")), listOf("mix"), "search"),
        Article("radio", "Radio", "Tower", listOf("Radio"), "Thousands of live stations from around the world.",
            listOf(dl("The rows", "Random Station" to "Any station at all.",
                "Tune" to "Like the Mix: roll a genre and a country, {SELECT} plays a random match. Hold {SELECT} to list them all.",
                "Popular, Heard on Radio" to "Most liked stations, and the songs you caught on air.",
                "Your favorites" to "Listed at the bottom. Hold {SELECT} on a station to like or unlike it.")), listOf("now"), "radio"),
        Article("podcasts", "Podcasts", "Podcast", listOf("Podcasts"), "Shows from Apple's directory, fyyd and YouTube, and any feed by its address.",
            listOf(p(null, "See **Subscribe to a Podcast** for the steps.")), listOf("podcast")),
        Article("movies", "Movies & TV", "Film", listOf("Movies & TV"), "Free films and old TV from the Internet Archive, and more through add-ons.",
            listOf(dl("The rows", "Free Movies & TV" to "Public domain films, old TV, cartoons. These always play.",
                "Movies, TV" to "Catalogues from your add-ons.", "Downloaded" to "Films you saved; they play offline.",
                "Add-ons" to "See Add a Movies & TV Add-on.")), listOf("addon")),
        Article("books", "Audiobooks and Books", "Audiobooks", listOf("Music", "More", "Audiobooks"),
            "LibriVox, every audiobook on the Internet Archive, YouTube audiobooks, and free ebooks you read on the screen.",
            listOf(p("Reading", "In an ebook the wheel scrolls, {SELECT} turns the page, and your place is kept.")), listOf("music")),
        Article("now", "Now Playing", "Music Videos", listOf("Now Playing"), "The cover, the song and the time.",
            listOf(dl("Keys", "Wheel" to "Moves through the song.", "Select" to "Lyrics; select again for the cover.",
                "Hold select" to "The song's menu: Up Next, Start Radio, Sleep Timer, Sound, Music Video.")), listOf("sleep"), "now"),
        Article("settings", "Settings", "Key", listOf("Settings"),
            "Grouped under Playback, Look, Controls, Quality & Data, Account and Help. The value is on the right; switches flip with {SELECT}; rolling values change in place.",
            emptyList(), listOf("keys", "flac", "style")),

        Article("titan", "Titan 2 and Titan 2 Elite", "Key", listOf("Unihertz"), "KeyPod sets itself up for the Titan 2 on its own.",
            listOf(dl("Default keys", "Scroll Assist" to "The wheel: circles, or straight swipes (Settings → Controls).",
                "{SELECT} / {BACK}" to "Select / menu.", "{PLAY}" to "Play and pause.", "{LIKE} / {DOWNLOAD}" to "Like / download.")), listOf("scroll", "keys")),
        Article("scroll", "Turning on Scroll Assist", "Key", listOf("Phone Settings"),
            "If swiping on the keyboard does nothing, Scroll Assist is off in the phone's own settings.",
            listOf(steps("Steps", "Open the phone's **Settings** and search for “scroll”.", "Turn on **Scroll Assist**.",
                "Back in KeyPod, set **Settings → Wheel Sensitivity** to taste, and **Wheel Speed-up** to Off if fast turns skip rows.")), listOf("titan")),
        Article("square", "The Square Screen", "Key", listOf("Unihertz"),
            "The Titan's 1080 × 1200 screen is almost square, so menus show a preview beside them and Now Playing puts the text next to the cover. Rockbox themes made for tall iPods are fitted to it.",
            emptyList(), listOf("style")),
    )

    /** The Help menu: section header, then its article ids. Only "How Do I…" rows get icons. */
    val MENU = listOf(
        "How Do I…" to listOf("addon", "playlist", "mix", "flac", "keys", "podcast", "offline", "style", "sleep", "battery"),
        "Parts of KeyPod" to listOf("getting-around", "music", "search", "radio", "podcasts", "movies", "books", "now", "settings"),
        "Unihertz" to listOf("titan", "scroll", "square"),
    )

    private val byId = ARTICLES.associateBy { it.id }
    fun byId(id: String): Article? = byId[id]

    /** Screen title → its article, for "Help for This Screen". */
    internal val SCREENS = mapOf(
        "KeyPod" to "getting-around", "Music" to "music", "Playlists" to "playlist", "Search / Discover" to "search", "Search" to "search",
        "Mix" to "mix", "Radio" to "radio", "Podcasts" to "podcast", "Movies & TV" to "movies", "Add-ons" to "addon",
        "Audiobooks" to "books", "Now Playing" to "now", "Settings" to "settings", "Controls" to "keys", "Keys" to "keys",
        "Styles" to "style", "Get Styles" to "style", "Sleep Timer" to "sleep", "Download Quality" to "flac",
    )
    fun forScreen(title: String): Article? = (SCREENS[title] ?: SCREENS.entries.firstOrNull { uiText(it.key) == title }?.value)?.let(::byId)

    /** Splits markup into runs: **bold**, `code`, {ACT} (a key chip; its text is the Act name). */
    fun parse(s: String): List<Run> {
        val out = ArrayList<Run>()
        val b = StringBuilder()
        var bold = false
        var code = false
        fun flush() { if (b.isNotEmpty()) { out += Run(b.toString(), if (code) Style.CODE else if (bold) Style.BOLD else Style.TEXT); b.clear() } }
        var i = 0
        while (i < s.length) {
            val e = if (s[i] == '{' && !code) s.indexOf('}', i) else -1
            when {
                !code && s.startsWith("**", i) -> { flush(); bold = !bold; i += 2 }
                s[i] == '`' -> { flush(); code = !code; i++ }
                e > i -> { flush(); out += Run(s.substring(i + 1, e), Style.KEY); i = e + 1 }
                else -> { b.append(s[i]); i++ }
            }
        }
        flush()
        return out
    }

    /** Wraps runs into lines no wider than [w], breaking only at spaces: code and key chips never split. */
    fun wrap(runs: List<Run>, w: Float, measure: (Run) -> Float): List<List<Run>> {
        // The original English wrapper inserts spaces between words. Chinese has legal
        // line boundaries between ideographs; preserve the original punctuation and spacing.
        if (runs.any { it.text.any { ch -> ch in '\u3400'..'\u9fff' } }) {
            val lines = ArrayList<List<Run>>()
            var line = ArrayList<Run>()
            var used = 0f
            fun append(run: Run) {
                val size = measure(run)
                if (line.isNotEmpty() && used + size > w) {
                    lines += line
                    line = ArrayList()
                    used = 0f
                }
                line += run
                used += size
            }
            for (run in runs) {
                if (run.style == Style.CODE || run.style == Style.KEY) { append(run); continue }
                val breaks = java.text.BreakIterator.getLineInstance(java.util.Locale.SIMPLIFIED_CHINESE)
                breaks.setText(run.text)
                var start = breaks.first()
                var end = breaks.next()
                while (end != java.text.BreakIterator.DONE) {
                    append(Run(run.text.substring(start, end), run.style))
                    start = end
                    end = breaks.next()
                }
            }
            if (line.isNotEmpty()) lines += line
            return lines
        }
        val words = ArrayList<List<Run>>()
        var word = ArrayList<Run>()
        for (r in runs) {
            if (r.style == Style.CODE || r.style == Style.KEY) { word += r; continue }
            r.text.split(' ').forEachIndexed { i, part ->
                if (i > 0 && word.isNotEmpty()) { words += word; word = ArrayList() }
                if (part.isNotEmpty()) word += Run(part, r.style)
            }
        }
        if (word.isNotEmpty()) words += word
        val space = Run(" ", Style.TEXT)
        val sp = measure(space)
        val lines = ArrayList<List<Run>>()
        var line = ArrayList<Run>()
        var x = 0f
        for (wd in words) {
            val ww = wd.sumOf { measure(it).toDouble() }.toFloat()
            if (line.isNotEmpty() && x + sp + ww > w) { lines += line; line = ArrayList(); x = 0f }
            if (line.isNotEmpty()) { line += space; x += sp }
            line += wd; x += ww
        }
        if (line.isNotEmpty()) lines += line
        return lines
    }
}

/** A value that glides to where it's sent (ease-out), for smooth scrolling. */
internal class Glide {
    private var from = 0f
    private var to = 0f
    private var at = 0L
    fun now(): Float { val p = ((SystemClock.uptimeMillis() - at) / 240f).coerceIn(0f, 1f); return from + (to - from) * ease(p) }
    fun go(v: Float) { if (v == to) return; from = now(); to = v; at = SystemClock.uptimeMillis() }
    val moving get() = SystemClock.uptimeMillis() - at < 260
}

/**
 * One Help article: where it is, intro, sections, See Also rows. The wheel scrolls; the section being read
 * stays pinned on top. At the bottom the wheel moves through See Also, select opens one.
 * [keyName] names the user's key for an action, for the key chips.
 */
class HelpPage(private val a: Help.Article, private val keyName: (Act) -> String) : Custom(uiText("Help")) {
    // every colour of the page, in one place so a dark palette can swap them
    private val bg = Pal.c(0xFFFFFFFF)
    private val text = Pal.c(0xFF2B2F35)
    private val head = Pal.c(0xFF1E2126)
    private val band = Pal.c(0xFFF2F4F7)
    private val bandText = Pal.c(0xFF8A9098)
    private val bandLine = Pal.c(0xFFE2E5E9)
    private val chipBg = Pal.c(0xFFE6F0FB)
    private val chipText = 0xFF1D5FAE.toInt()
    private val sepText = Pal.c(0xFF9AA1AA)
    private val keyBg = Pal.c(0xFFF7F8FA)
    private val keyEdge = Pal.c(0xFFB9C0C8)
    private val codeBg = Pal.c(0xFFF2F4F7)
    private val accent = 0xFF2A69D3.toInt()
    private val tipBg = Pal.c(0xFFF1F9F4)
    private val tipEdge = 0xFF3FAE6A.toInt()
    private val rule = Pal.c(0xFFEEF0F3)
    private val frame = Pal.c(0xFFC9CED5)
    private val subText = Pal.c(0xFF777777)
    private val onText = 0xFFFFFFFF.toInt()
    private val onSub = 0xFFE6F2FF.toInt()
    private val selA = 0xFF3CB8FF.toInt()
    private val selB = 0xFF347AB5.toInt()
    private val barTop = Pal.c(0xFFFEFFFF)
    private val barBottom = Pal.c(0xFFB1B6B9)
    private val barLine = 0xFF7995A3.toInt()
    private val thumb = 0x553C4048

    private fun paint(size: Float, color: Int, bold: Boolean = false, face: Typeface = Typeface.DEFAULT) = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = size; this.color = color; typeface = if (bold) Typeface.create(face, Typeface.BOLD) else face
    }
    private val body = paint(11f, text)
    private val bold = paint(11f, text, true)
    private val titleP = paint(14f, head, true)
    private val chip = paint(9.5f, chipText, true)
    private val sep = paint(9.5f, sepText, true)
    private val keyP = paint(9.5f, text, true)
    private val mono = paint(9.5f, text, face = Typeface.MONOSPACE)
    private val caps = paint(9f, bandText, true).apply { letterSpacing = 0.06f }
    private val num = paint(9f, onText, true).apply { textAlign = Paint.Align.CENTER }
    private val shotRow = paint(10f, text, true)
    private val shotSub = paint(8.5f, subText)
    private val shotTitle = paint(8.5f, text, true).apply { textAlign = Paint.Align.CENTER }
    private val see = paint(11f, chipText, true)
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val r = RectF()

    private var pic: Bitmap? = null
    private var loaded = false
    private var scroll = 0f
    private var maxScroll = 0f
    private var seeSel = -1
    private var lastTurn = -10_000L
    private val glide = Glide()
    private val opened = SystemClock.uptimeMillis()
    private val keys = HashMap<String, String>()
    private val wrapped = HashMap<Triple<String, Float, Boolean>, List<List<Help.Run>>>()
    override val animating get() = glide.moving || SystemClock.uptimeMillis().let { it - opened < 400 || it - lastTurn < 1300 }

    override fun act(a: Act, v: PodView) {
        when (a) {
            Act.DOWN -> {
                if (scroll >= maxScroll - 1f && this.a.see.isNotEmpty()) seeSel = minOf(this.a.see.size - 1, seeSel + 1)
                else { scroll = (scroll + 24f).coerceAtMost(maxScroll); glide.go(scroll) }
                lastTurn = SystemClock.uptimeMillis(); v.app.tick(); v.invalidate()
            }
            Act.UP -> {
                if (seeSel >= 0) seeSel-- else { scroll = (scroll - 24f).coerceAtLeast(0f); glide.go(scroll) }
                lastTurn = SystemClock.uptimeMillis(); v.app.tick(); v.invalidate()
            }
            Act.SELECT -> if (seeSel >= 0) Help.byId(this.a.see[seeSel])?.let { v.push(HelpPage(it, keyName)) } else v.back()
            Act.BACK, Act.LEFT -> v.back()
            else -> {}
        }
    }

    private fun key(name: String) = keys.getOrPut(name) { runCatching { keyName(Act.valueOf(name)) }.getOrDefault(name) }
    /** [s] as plain text, keys named (for the small screen drawings) */
    private fun plain(s: String) = Help.parse(uiText(s)).joinToString("") { if (it.style == Help.Style.KEY) key(it.text) else it.text }

    private fun measure(run: Help.Run, strong: Boolean): Float = when (run.style) {
        Help.Style.TEXT -> (if (strong) bold else body).measureText(run.text)
        Help.Style.BOLD -> bold.measureText(run.text)
        Help.Style.CODE -> mono.measureText(run.text) + 6f
        Help.Style.KEY -> keyP.measureText(run.text) + 12f
    }

    private fun lines(s: String, w: Float, strong: Boolean) = wrapped.getOrPut(Triple(s, w, strong)) {
        Help.wrap(Help.parse(uiText(s)).map { if (it.style == Help.Style.KEY) Help.Run(key(it.text), it.style) else it }, w) { measure(it, strong) }
    }

    /** Draws rich text [s] wrapped into [w] from (x, y); returns the y under it. [strong]: all bold (dl terms). */
    private fun para(c: Canvas, s: String, x0: Float, y0: Float, w: Float, strong: Boolean = false): Float {
        var y = y0
        bold.color = if (strong) head else text
        for (ln in lines(s, w, strong)) {
            var x = x0
            val base = y + 12f
            for (run in ln) {
                val m = measure(run, strong)
                when (run.style) {
                    Help.Style.TEXT -> c.drawText(run.text, x, base, if (strong) bold else body)
                    Help.Style.BOLD -> c.drawText(run.text, x, base, bold)
                    Help.Style.CODE -> { fill.color = codeBg; r.set(x + 1f, y + 2.5f, x + m - 1f, y + 15f); c.drawRoundRect(r, 2f, 2f, fill); c.drawText(run.text, x + 3f, base, mono) }
                    Help.Style.KEY -> {
                        // a key cap: grey edge, thicker at the bottom
                        fill.color = keyEdge; r.set(x + 1f, y + 1f, x + m - 1f, y + 16f); c.drawRoundRect(r, 3f, 3f, fill)
                        fill.color = keyBg; r.set(x + 2f, y + 2f, x + m - 2f, y + 14f); c.drawRoundRect(r, 2f, 2f, fill)
                        c.drawText(run.text, x + 6f, base - 0.5f, keyP)
                    }
                }
                x += m
            }
            y += LH
        }
        return y
    }

    private fun gradient(t: Float, b: Float, from: Int, to: Int) { fill.color = from; fill.shader = LinearGradient(0f, t, 0f, b, from, to, Shader.TileMode.CLAMP) }

    private fun shot(c: Canvas, s: Help.Shot, x: Float, y: Float, w: Float): Float {
        val h = 14f + 16f * s.rows.size
        c.save(); c.clipRect(x, y, x + w, y + h)
        gradient(y, y + 14f, barTop, barBottom); c.drawRect(x, y, x + w, y + 14f, fill); fill.shader = null
        fill.color = barLine; c.drawRect(x, y + 13.5f, x + w, y + 14f, fill)
        c.drawText(uiText(s.title), x + w / 2, y + 10.5f, shotTitle)
        s.rows.forEachIndexed { i, row ->
            val ry = y + 14f + 16f * i
            val on = i == s.on
            if (on) { gradient(ry, ry + 16f, selA, selB); c.drawRect(x, ry, x + w, ry + 16f, fill); fill.shader = null }
            val label = plain(row.substringBefore('|'))
            shotRow.color = if (on) onText else text
            c.drawText(label, x + 6f, ry + 11.5f, shotRow)
            if ('|' in row) { shotSub.color = if (on) onSub else subText; c.drawText(plain(row.substringAfter('|')), x + 10f + shotRow.measureText(label), ry + 11.5f, shotSub) }
        }
        c.restore()
        fill.style = Paint.Style.STROKE; fill.color = frame; r.set(x, y, x + w, y + h); c.drawRoundRect(r, 2f, 2f, fill); fill.style = Paint.Style.FILL
        return y + h
    }

    private fun heading(c: Canvas, t: String, y: Float, w: Float) {
        fill.color = band; c.drawRect(0f, y, w, y + 16f, fill)
        c.drawText(uiText(t).uppercase(), L, y + 11.5f, caps)
    }

    override fun draw(c: Canvas, v: PodView, k: Skin, w: Float, top: Float, h: Float) {
        if (!loaded) {
            loaded = true
            pic = a.picture?.let { n -> runCatching { v.app.assets.open("help/$n.png").use { BitmapFactory.decodeStream(it) } }.getOrNull() }
        }
        val now = SystemClock.uptimeMillis()
        val tw = w - L - 14f
        val heads = ArrayList<Pair<Float, String>>()
        fill.color = bg; c.drawRect(0f, top, w, h, fill)
        val at = glide.now()
        c.save(); c.translate(0f, -at)
        var y = top + 10f
        c.drawText(uiText(a.title), L, y + 13f, titleP); y += 20f
        // where: the menus to open, as chips
        var x = L
        y += 2f
        a.where.forEachIndexed { i, wh ->
            val sw = if (i > 0) sep.measureText("›") + 6f else 0f
            val cw = chip.measureText(uiText(wh)) + 12f
            if (x + sw + cw > L + tw && x > L) { x = L; y += 17f }
            if (i > 0) { c.drawText("›", x + 3f, y + 10.5f, sep); x += sw }
            fill.color = chipBg; r.set(x, y, x + cw, y + 14f); c.drawRoundRect(r, 7f, 7f, fill)
            c.drawText(uiText(wh), x + 6f, y + 10.5f, chip); x += cw
        }
        y += 14f + 8f
        y = para(c, a.intro, L, y, tw)
        pic?.let { b ->
            // the picture at most half the screen tall, in a thin frame
            val ph = minOf((h - top) * 0.5f, tw * b.height / b.width)
            val pw = ph * b.width / b.height
            r.set((w - pw) / 2, y + 8f, (w + pw) / 2, y + 8f + ph)
            fill.alpha = (255 * ease((now - opened) / 300f)).toInt(); c.drawBitmap(b, null, r, fill); fill.alpha = 255
            fill.style = Paint.Style.STROKE; fill.color = frame; c.drawRect(r, fill); fill.style = Paint.Style.FILL
            y += ph + 8f
        }
        for (s in a.sections) {
            if (!s.title.isNullOrEmpty()) { y += 12f; heading(c, s.title, y, w); heads += y to s.title; y += 22f } else y += 6f
            when (s.kind) {
                Help.Kind.STEPS -> s.body.forEachIndexed { i, step ->
                    fill.color = accent; c.drawCircle(L + 7.5f, y + 8.5f, 7.5f, fill)
                    c.drawText("${i + 1}", L + 7.5f, y + 11.5f, num)
                    y = para(c, step, L + 22f, y, tw - 22f)
                    if (i == s.shotAt && s.shot != null) y = shot(c, s.shot, L + 22f, y + 4f, tw - 22f) + 8f
                    y += 8f
                }
                Help.Kind.DL -> s.body.forEachIndexed { i, d -> y = para(c, s.terms[i], L, y, tw, strong = true); y = para(c, d, L, y, tw) + 6f }
                Help.Kind.P -> s.body.forEach { y = para(c, it, L, y, tw) + 6f }
                Help.Kind.TIP -> {
                    val th = lines(s.body[0], tw - 19f, false).size * LH + 10f
                    fill.color = tipBg; c.drawRect(L, y, L + tw, y + th, fill)
                    fill.color = tipEdge; c.drawRect(L, y, L + 3f, y + th, fill)
                    para(c, s.body[0], L + 11f, y + 5f, tw - 19f)
                    y += th + 6f
                }
            }
        }
        if (a.see.isNotEmpty()) {
            y += 12f; heading(c, "See also", y, w); heads += y to "See also"; y += 22f
            a.see.forEachIndexed { i, id ->
                val on = i == seeSel
                if (on) { gradient(y, y + ROW, selA, selB); c.drawRect(0f, y, w, y + ROW, fill); fill.shader = null }
                see.color = if (on) onText else chipText
                c.drawText(Help.byId(id)?.title?.let(::uiText) ?: id, L, y + 15.5f, see)
                fill.color = rule; c.drawRect(L, y + ROW - 1f, L + tw, y + ROW, fill)
                y += ROW
            }
        }
        y += 30f
        c.restore()
        maxScroll = maxOf(0f, y - h)
        // the section being read stays pinned on top
        heads.lastOrNull { it.first - at < top }?.let { (_, t) ->
            heading(c, t, top, w)
            fill.color = bandLine; c.drawRect(0f, top + 16f, w, top + 17f, fill)
        }
        // a thin bar showing where you are, while turning; fades 0.9 s after the last turn
        val fade = 1f - ((now - lastTurn - 900f) / 300f).coerceIn(0f, 1f)
        if (maxScroll > 0f && fade > 0f) {
            val view = h - top; val th = maxOf(16f, view * view / (view + maxScroll)); val ty = top + (view - th) * (at / maxScroll)
            fill.color = thumb; fill.alpha = (0x55 * fade).toInt()
            c.drawRoundRect(w - 4f, ty, w - 1.5f, ty + th, 1.5f, 1.5f, fill); fill.alpha = 255
        }
    }

    private companion object { const val L = 10f; const val LH = 16.5f; const val ROW = 22.5f }
}

/** Opens [a] with the user's own key names on its key chips. */
internal fun Menus.helpPage(a: Help.Article) = HelpPage(a) { act -> keysFor(act, "").substringBefore(" or ").ifEmpty { act.name.lowercase().replaceFirstChar(Char::uppercase) } }

/** The Help article about the screen titled [title] (for "Help for This Screen"), or null if there's none. */
internal fun Menus.helpFor(title: String): Screen? = Help.forScreen(title)?.let(::helpPage)

/** Settings → Help: "How Do I…" tasks, the parts of KeyPod, Unihertz, under grey section headers. */
internal fun Menus.helpMenu(): ListScreen = menu(uiText("Help")) {
    Help.MENU.flatMapIndexed { n, (head, ids) ->
        listOf(Item(uiText(head), header = true) {}) + ids.mapNotNull(Help::byId).map { a ->
            Item(uiText(a.title), icon = if (n == 0) a.icon else null, preview = Preview.SETTINGS) { pod.push(helpPage(a)) }
        }
    }
}.also { it.sel = 1 }
