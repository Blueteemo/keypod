package com.keypod

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.os.SystemClock
import android.text.TextPaint

/**
 * Help: what every part of KeyPod does, with pictures, and a tab per phone maker for its keys and
 * quirks (only Unihertz for now). Pictures live in assets/help/<name>.png (topics without one show text only).
 */
object Help {
    class Topic(val title: String, val picture: String?, val text: String)

    val TABS = listOf("KeyPod", "Unihertz")

    val KEYPOD = listOf(
        Topic("Getting Around", "main",
            "Turn the wheel to move, press select to open, and press menu (back) to go back one step. " +
                "Holding select on a song, album, playlist, show or film flips its cover over to a menu of everything you can do with it: play, shuffle, play next, add to a playlist, download, like and more.\n\n" +
                "Rows you can't use right now turn grey when you land on them instead of blue, and selecting them says why (for example while Offline Mode is on).\n\n" +
                "On phones with letter keys, typing a letter jumps to the first row starting with it."),
        Topic("Now Playing", "now",
            "The cover, the song and the time. Turning the wheel moves through the song; press select to show the lyrics (the wheel then scrolls them) and select again to go back to the cover. " +
                "If a song has no lyrics a small note says so and the cover stays.\n\n" +
                "Hold select for the song's menu, including Up Next, Sleep Timer and Sound. The phone's volume buttons set the volume."),
        Topic("Liking and Downloading", null,
            "Press L (or 1 on a keypad) anywhere to like the song that's playing; a heart pops up. Press it again to unlike. Liked songs are in Music \u2192 Playlists \u2192 Liked Songs.\n\n" +
                "Press K (or 3) to download the song that's playing. Downloads keep playing with no signal and show in Music \u2192 Downloads."),
        Topic("Search", "search",
            "Type an artist, song or album. Results come in one list: Artists, Songs, Albums and what's On Your Phone, then rows to search Podcasts, Radio, Audiobooks, Movies & TV and live recordings for the same words.\n\n" +
                "Only real artists' songs and albums are listed: no videos, uploads or compilations. Before you type, your recent searches are listed."),
        Topic("Browse", "discover",
            "Under Search: Genres, Moods, Decades, Live & Rare Recordings and Independent Artists. Nothing is picked for you.\n\n" +
                "A genre (or mood or decade) has Play, Shuffle, then its Songs, Artists and Albums. Each list starts with the best known and gets more niche the further you scroll; more loads as you go. " +
                "Genres starts with Genre Roulette, a genre picked at random, and More Genres lists hundreds of styles A to Z.\n\n" +
                "An artist has Play, Popular Songs, Albums (their own releases, no compilations), Similar Artists and their genre. " +
                "Mix by Genre & Years combines a genre, decades or an artist into one list of songs or albums. Genre, Artist and Show are chosen right in their row: select, turn the wheel to cycle the names, select to keep one (menu leaves it as it was). " +
                "Artist offers the best known artists of the chosen genre, then Type a Name. Years opens a list where you tick as many decades as you like."),
        Topic("Radio", "radio",
            "Thousands of live stations from around the world. Random Station tunes into any station at all. " +
                "Browse Favorites, Recently Played, Popular, Genres and Countries. Hold select on a station to like it. Songs heard on the radio are kept in Heard on Radio."),
        Topic("Podcasts", "podcasts",
            "Search covers Apple's directory and the open fyyd directory, and YouTube Podcasts finds shows on YouTube. Add Show by Address takes any feed link, private ones too.\n\n" +
                "Subscribe from a show's menu to see its New Episodes. Episodes remember where you stopped, and can be sped up without changing the voice. Chapters and transcripts show when a show offers them."),
        Topic("Movies & TV", "movies",
            "Free films, old TV and cartoons from the Internet Archive; search also looks through everything the Archive holds and full uploads on YouTube. " +
                "Add-ons add more catalogues. Hold select on a title to download it."),
        Topic("Audiobooks and Books", "books",
            "Music \u2192 Audiobooks has LibriVox, every audiobook on the Internet Archive and YouTube Audiobooks. Free Ebooks are read right on the screen: the wheel scrolls, select turns the page, and your place is kept."),
        Topic("Music Videos", null,
            "Search with YouTube Music and choose Music Videos for your search, or Music \u2192 Music Videos \u2192 Search. Select plays the video full screen; hold select to download it. Saved videos are in Music \u2192 Music Videos."),
        Topic("Quality", "quality",
            "Settings \u2192 Audio Quality sets the sound for streaming, and Download Quality the sound of saved songs (also as a FLAC file). Higher quality uses more data; Music \u2192 Downloads \u2192 Wi-Fi Only keeps downloads off mobile data."),
        Topic("Playlists and Up Next", null,
            "Make playlists in Music \u2192 Playlists, and add to them from any hold menu. In a playlist, hold select on a song to move it or take it out (Undo is offered). " +
                "Up Next on Now Playing's hold menu shows what plays after this song."),
        Topic("Styles", "styles",
            "Settings \u2192 Styles changes the look: the iPod classic, or Rockbox themes you get from Get Styles (the list grows as you scroll)."),
        Topic("Sound", null,
            "Bass, treble, balance, an equalizer with presets, ReplayGain and effects are in Settings \u2192 Sound, or from Now Playing's hold menu."),
        Topic("Widget, Car and Backup", null,
            "Add the KeyPod widget to the home screen for play, pause and skip. KeyPod also shows up in Android Auto. Settings \u2192 Backup saves your library, playlists and settings to Download/KeyPod/Backup and restores them."),
        Topic("Offline Mode", null,
            "Offline Mode (Settings) keeps KeyPod off the internet: only what's on the phone plays, and the online parts turn grey."),
    )

    val UNIHERTZ = listOf(
        Topic("Titan 2 and Titan 2 Elite", "keys",
            "KeyPod sets itself up for the Titan 2 on its own. Scroll Assist (swiping on the keyboard) is the wheel: turn it in a circle, or swipe up and down if you set Wheel to Straight Swipe in Settings \u2192 Controls.\n\n" +
                "Enter is select, Del is menu (back), Space plays and pauses, L likes and K downloads. Any key can be changed in Settings \u2192 Controls \u2192 Learn Keys."),
        Topic("Turning on Scroll Assist", null,
            "If swiping on the keyboard does nothing, Scroll Assist is off in the phone's own settings: open the phone's Settings and search for \u201Cscroll\u201D. " +
                "Wheel Sensitivity in KeyPod's Settings sets how far you swipe for one step."),
        Topic("Other Titans", null,
            "The Titan, Titan Pocket and Titan Slim use the same keys. If your model has no Scroll Assist, choose Keyboard in Settings \u2192 Controls: W and S move, A and D skip, Del goes back."),
        Topic("The Square Screen", null,
            "The Titan's 1080 \u00D7 1200 screen is almost square, so menus show a preview beside them and Now Playing puts the text next to the cover. " +
                "Rockbox themes made for tall iPods are fitted to it; Settings \u2192 Styles \u2192 Player Options sets how."),
        Topic("Keeping KeyPod Playing", null,
            "If music stops after a while with the screen off, allow KeyPod to run in the background: in the phone's Settings \u2192 Apps \u2192 KeyPod \u2192 Battery, choose Unrestricted."),
        Topic("Key Test", null,
            "Settings \u2192 Controls \u2192 Key Test shows what each key sends, which helps when a key doesn't do what you expect."),
    )

    fun topics(tab: Int) = if (tab == 1) UNIHERTZ else KEYPOD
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

/** One Help page: its picture, then the text; the wheel scrolls. */
class HelpPage(private val topic: Help.Topic) : Custom(topic.title) {
    private var pic: Bitmap? = null
    private var loaded = false
    private var scroll = 0f
    private var maxScroll = 0f
    private val glide = Glide()
    private val body = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 11f; color = 0xFF2B2F35.toInt() }
    private val head = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 14f; typeface = Typeface.DEFAULT_BOLD; color = 0xFF1E2126.toInt() }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val r = RectF()
    private val opened = SystemClock.uptimeMillis()
    override val animating get() = glide.moving || SystemClock.uptimeMillis() - opened < 400

    override fun act(a: Act, v: PodView) {
        when (a) {
            Act.DOWN -> { scroll = (scroll + 24f).coerceAtMost(maxScroll); glide.go(scroll); v.app.tick() }
            Act.UP -> { scroll = (scroll - 24f).coerceAtLeast(0f); glide.go(scroll); v.app.tick() }
            Act.BACK, Act.LEFT, Act.SELECT -> v.back()
            else -> {}
        }
    }

    override fun draw(c: Canvas, v: PodView, k: Skin, w: Float, top: Float, h: Float) {
        if (!loaded) {
            loaded = true
            pic = topic.picture?.let { n -> runCatching { v.app.assets.open("help/$n.png").use { BitmapFactory.decodeStream(it) } }.getOrNull() }
        }
        fill.color = 0xFFFFFFFF.toInt(); c.drawRect(0f, top, w, h, fill)
        val fade = ease((SystemClock.uptimeMillis() - opened) / 300f)
        c.save(); c.translate(0f, -glide.now())
        var y = top + 10f
        c.drawText(topic.title, 10f, y + 12f, head); y += 22f
        pic?.let { b ->
            // the picture at most half the screen tall, in a thin frame
            val ph = minOf((h - top) * 0.5f, (w - 20f) * b.height / b.width)
            val pw = ph * b.width / b.height
            r.set((w - pw) / 2, y, (w + pw) / 2, y + ph)
            fill.alpha = (255 * fade).toInt(); c.drawBitmap(b, null, r, fill); fill.alpha = 255
            fill.style = Paint.Style.STROKE; fill.color = 0xFFC9CED5.toInt(); c.drawRect(r, fill); fill.style = Paint.Style.FILL
            y += ph + 10f
        }
        for (para in topic.text.split("\n\n")) {
            for (line in wrapText(para, w - 20f) { body.measureText(it) }) { c.drawText(line, 10f, y + 11f, body); y += 15f }
            y += 7f
        }
        c.restore()
        maxScroll = maxOf(0f, y - h + 10f)
        if (maxScroll > 0f) {
            // a thin bar showing where you are
            val view = h - top; val th = maxOf(16f, view * view / (view + maxScroll)); val ty = top + (view - th) * (glide.now() / maxScroll)
            fill.color = 0x553C4048; c.drawRoundRect(w - 4f, ty, w - 1.5f, ty + th, 1.5f, 1.5f, fill)
        }
    }
}

/** Settings → Help: a tab per phone maker (left / right, or the first row), topics under it. */
internal fun Menus.helpMenu(): ListScreen {
    lateinit var scr: ListScreen
    scr = menu("Help") {
        val tab = scr.tab
        listOf(Item("Showing: " + Help.TABS[tab], sub = "Select (or left / right) for " + Help.TABS[(tab + 1) % Help.TABS.size], arrow = false) {
            scr.tab = (tab + 1) % Help.TABS.size; scr.sel = 0; refresh()
        }) + Help.topics(tab).map { t -> Item(t.title, preview = Preview.SETTINGS) { pod.push(HelpPage(t)) } }
    }
    scr.tabs = Help.TABS
    return scr
}
