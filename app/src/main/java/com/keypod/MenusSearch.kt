package com.keypod

import android.content.Context
import com.ctify.player.net.NetworkGate
import com.ctify.player.player.PlayerHub
import com.ctify.player.radio.StationQuery
import com.ctify.player.radio.StationSort
import com.ctify.player.youtube.YouTubeSource
import com.ctify.player.youtube.YtBrowse
import com.ctify.player.youtube.YtSearch
import com.ctify.player.youtube.YtSong
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import org.json.JSONArray

/** Search settings kept between visits: the YouTube filters and recent searches. */
object SearchPrefs {
    private lateinit var ctx: Context
    fun init(c: Context) { ctx = c.applicationContext }
    private val p get() = ctx.getSharedPreferences("keypod", Context.MODE_PRIVATE)
    var hideLive: Boolean
        get() = p.getBoolean("hide_live", false)
        set(v) = p.edit().putBoolean("hide_live", v).apply()
    var hideRemixes: Boolean
        get() = p.getBoolean("hide_remixes", false)
        set(v) = p.edit().putBoolean("hide_remixes", v).apply()
    var hideCovers: Boolean
        get() = p.getBoolean("hide_covers", false)
        set(v) = p.edit().putBoolean("hide_covers", v).apply()

    fun recent(): List<String> = runCatching { JSONArray(p.getString("recent_searches", "[]")).let { a -> (0 until a.length()).map { a.getString(it) } } }.getOrDefault(emptyList())
    fun remember(q: String) {
        val l = (listOf(q.trim()) + recent().filterNot { it.equals(q.trim(), true) }).take(10)
        p.edit().putString("recent_searches", JSONArray(l).toString()).apply()
    }
    fun clearRecent() = p.edit().remove("recent_searches").apply()
    /** Settings → Genre Order: the default [Order] (ordinal) */
    var order: Int
        get() = p.getInt("genre_order", 0)
        set(v) = p.edit().putInt("genre_order", v).apply()
    /** "Genre|Rock|rock" or "Artist|Nirvana|": the last genre, mood, decade or artist opened */
    var lastOpened: String?
        get() = p.getString("last_opened", null)
        set(v) = p.edit().putString("last_opened", v).apply()

    private val LIVE = Regex("""\blive\b|\(live|\[live|unplugged|in concert""", RegexOption.IGNORE_CASE)
    private val REMIX = Regex("""remix|\brmx\b|\bmix\)|sped up|slowed|nightcore|8d audio""", RegexOption.IGNORE_CASE)
    private val COVER = Regex("""\bcover\b|\(cover|tribute|karaoke|instrumental version""", RegexOption.IGNORE_CASE)
    /** ctify's Hide live versions / remixes / covers */
    fun keep(s: YtSong) = !(hideLive && LIVE.containsMatchIn(s.title) || hideRemixes && REMIX.containsMatchIn(s.title) || hideCovers && COVER.containsMatchIn(s.title))
}

/** a grey section title in a list; the wheel passes over it */
internal fun head(label: String) = Item(label, arrow = false, header = true) {}

/** the same row, also remembering the search it came from */
private fun Item.remembering(q: String) = Item(label, arrow, onLong?.let { f -> { SearchPrefs.remember(q); f() } }, sub, cover, audio, trackId, preview,
    marks = marks, enabled = enabled, why = why, header = header) { if (!header) SearchPrefs.remember(q); onSelect() }

/** Search: type, results come in one list of sections. Before typing: recent searches. */
fun Menus.search(): SearchScreen {
    lateinit var sc: SearchScreen
    sc = SearchScreen("Search") { q ->
        musicSearch(q).map { it.remembering(q) }.ifEmpty { listOf(Item("Nothing found \u2013 try other words", arrow = false, enabled = false) {}) }
    }
    sc.idle = {
        val recent = SearchPrefs.recent()
        if (recent.isEmpty()) listOf(Item("Type an artist, song or album", arrow = false, enabled = false) {})
        else listOf(head("Recent Searches")) + recent.map { q -> Item(q, arrow = false) { pod.searchFor(sc, q) } } +
            Item("Clear Recent Searches", arrow = false) { SearchPrefs.clearRecent(); sc.items = sc.idle(); pod.invalidate() }
    }
    sc.items = sc.idle(); sc.sel = sc.items.indexOfFirst { !it.header }.coerceAtLeast(0)
    sc.keyboard = a.controls.profile == Profile.KEYPAD
    return sc
}

/** Live concerts, netlabels and old records from the Internet Archive. */
internal fun Menus.liveAndRare(): ListScreen = menu("Live & Rare Recordings") {
    listOf(Item("Search Recordings\u2026", preview = Preview.SEARCH) { pod.push(kindSearch("Search Recordings") { q -> archiveRows(Direct.archiveAlbums(q)) + Item("More\u2026") { pod.push(archivePages("Recordings: $q", q, null)) } }) }) +
        Direct.ARCHIVE_SHELVES.map { (n, c) -> Item(n) { pod.push(musicArchive(n, c)) } }
}

internal fun Menus.independent(): ListScreen =
    endless<com.ctify.player.data.Track>("Independent Artists", { it.id }, { p -> Direct.audiusTrending(page = p) }) { l ->
        listOf(Item("Search Audius\u2026", preview = Preview.SEARCH) {
            pod.push(kindSearch("Search Audius") { q -> audiusRows(Direct.audiusSearch(q)) + Item("More\u2026") { pod.push(endless<com.ctify.player.data.Track>("Audius: $q", { it.id }, { p -> Direct.audiusSearch(q, p) }) { audiusRows(it) }) } })
        }, head("Trending")) + audiusRows(l)
    }

/** Radio's dice: any working station from anywhere, then Now Playing. */
internal fun Menus.randomStation() {
    if (NetworkGate.offline.value) return pod.toast("Offline Mode is on")
    pod.toast("Tuning in\u2026")
    pod.scope.launch {
        val list = radio.search(StationQuery(sort = StationSort.RANDOM, limit = 20)).getOrNull().orEmpty().filter { it.streamUrl.isNotBlank() }
        if (list.isEmpty()) return@launch pod.toast("No station answered \u2013 try again")
        if (PlayerHub.remote == null) return@launch pod.flash("Player is starting\u2026")
        PlayerHub.playStations(list, 0)
        pod.push(NowPlaying())
    }
}
