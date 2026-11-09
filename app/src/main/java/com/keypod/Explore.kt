package com.keypod

import kotlinx.coroutines.async

/** Every genre KeyPod offers for search and radio: the big families first, then the styles people search for. */
val GENRES = listOf(
    "Pop", "Rock", "Hip-Hop", "Rap", "R&B", "Soul", "Funk", "Disco", "Electronic", "Dance", "House", "Techno",
    "Trance", "Drum & Bass", "Dubstep", "Jazz", "Blues", "Classical", "Opera", "Country", "Folk", "Bluegrass",
    "Singer-Songwriter", "Indie", "Alternative", "Grunge", "Punk", "Pop Punk", "Emo", "Metal", "Heavy Metal",
    "Hard Rock", "Classic Rock", "Psychedelic", "Progressive Rock", "Shoegaze", "New Wave", "Synthpop", "Synthwave",
    "Lo-fi", "Chill", "Ambient", "Trip-Hop", "Reggae", "Dancehall", "Ska", "Latin", "Reggaeton", "Salsa",
    "Bachata", "Bossa Nova", "Flamenco", "Afrobeats", "Amapiano", "K-Pop", "J-Pop", "City Pop", "Bollywood",
    "Arabic", "Turkish", "French", "Italian", "German", "Gospel", "Christian", "Soundtrack", "Musicals",
    "Video Game", "Anime", "Kids", "Christmas", "Trap", "Drill", "Grime", "Phonk", "Hyperpop", "Eurodance",
    "Schlager", "World",
).sortedBy { it.lowercase() }

val DECADES = listOf("1950s", "1960s", "1970s", "1980s", "1990s", "2000s", "2010s", "2020s")

/** What the filter search returns. */
enum class Kind(val label: String) { SONGS("Songs"), ALBUMS("Albums") }

/** The combined filters of Search, e.g. 1990s + Rock + Most Popular. */
data class Filters(
    val genre: String? = null,
    val decade: String? = null,
    /** last decade of a range ("1950s" to "1970s"); null for one decade */
    val decadeTo: String? = null,
    val artist: String? = null,
    val popular: Boolean = true,
    val kind: Kind = Kind.SONGS,
    /** decades picked one by one (any mix, e.g. 60s and 90s); when set it wins over [decade]..[decadeTo] */
    val picked: List<String>? = null,
) {
    val empty get() = genre == null && decade == null && artist == null

    /** One-line summary for the menu, like "90s Rock, most popular songs". */
    /** every decade asked for, oldest first; empty for any time */
    val decades get() = picked?.sorted() ?: decade?.let { from -> DECADES.filter { it >= from && it <= (decadeTo ?: from) } }.orEmpty()

    val scope get() = picked?.takeIf { it.isNotEmpty() }?.sorted()?.joinToString(", ") { shortDecade(it) }
        ?: decade?.let { shortDecade(it) + (decadeTo?.takeIf { it != decade }?.let { "\u2013" + shortDecade(it) } ?: "") }

    /** release years the scope covers, for songs on the phone */
    // shortcut: picked decades with gaps (60s, 90s) still match phone songs from the years between; fine for a rough filter
    fun years() = decades.takeIf { it.isNotEmpty() }?.let { it.first().take(4).toInt()..(it.last().take(4).toInt() + 9) }

    val label get() = listOfNotNull(artist, scope, genre).joinToString(" ").ifBlank { "All" } +
        (if (popular) ", most popular " else ", ") + kind.label.lowercase()
}

/** "1990s" -> "90s", "2000s" stays: how people search for decades. */
fun shortDecade(d: String) = if (d < "2000s") d.drop(2) else d

/**
 * The YouTube Music search that the filters stand for. YouTube has no decade or genre filter,
 * so they become words: "best 90s rock hits", "daft punk 2000s music video".
 */
fun mixQuery(f: Filters, decade: String? = f.decade): String {
    val core = listOfNotNull(f.artist, decade?.let(::shortDecade), f.genre?.lowercase()).joinToString(" ")
    val words = ArrayList<String>()
    if (f.popular && f.artist == null && core.isNotBlank()) words += "best"
    words += core.ifBlank { if (f.popular) "top" else "new" }
    when (f.kind) {
        Kind.SONGS -> if (f.popular || core.isBlank()) words += "hits"
        Kind.ALBUMS -> if (core.isBlank()) words += "albums"
    }
    return words.joinToString(" ").replace(Regex("\\s+"), " ").trim()
}

/** One search per decade of the range, taken in turns, so 50s–70s isn't all 70s. */
suspend fun <T> perDecade(f: Filters, key: (T) -> String, search: suspend (String?) -> List<T>): List<T> = kotlinx.coroutines.coroutineScope {
    val ds = f.decades.ifEmpty { listOf(null) }
    val lists = ds.map { d -> async { runCatching { search(d) }.getOrDefault(emptyList()) } }.map { it.await() }
    interleave(lists).distinctBy(key)
}

fun <T> interleave(lists: List<List<T>>): List<T> = buildList { for (i in 0 until (lists.maxOfOrNull { it.size } ?: 0)) lists.forEach { l -> l.getOrNull(i)?.let(::add) } }

/** A song Apple's catalog dates: [year] is its release year. */
data class Dated(val title: String, val artist: String, val year: Int, val durationMs: Long)

/**
 * YouTube can't search by year, so a Years-scoped search asks Apple's catalog (which knows each
 * song's release year and sorts by popularity) and keeps the songs released in [years].
 */
suspend fun datedSongs(q: String, years: IntRange): List<Dated> = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
    val country = java.util.Locale.getDefault().country.lowercase().ifBlank { "us" }
    val url = "https://itunes.apple.com/search?entity=song&limit=200&country=$country&term=" + java.net.URLEncoder.encode(q, "UTF-8")
    val body = com.ctify.player.net.NetworkGate.client.newCall(com.ctify.player.net.NetworkGate.request(url, com.ctify.player.net.Feature.YOUTUBE).build()).execute().use { r ->
        if (!r.isSuccessful) error("Search answered ${r.code}") else r.body!!.string()
    }
    parseDated(body).filter { it.year in years }
}

fun parseDated(json: String): List<Dated> {
    val a = org.json.JSONObject(json).optJSONArray("results") ?: return emptyList()
    return (0 until a.length()).map { a.getJSONObject(it) }.mapNotNull { o ->
        val year = o.optString("releaseDate").take(4).toIntOrNull() ?: return@mapNotNull null
        Dated(o.optString("trackName").ifBlank { return@mapNotNull null }, o.optString("artistName"), year, o.optLong("trackTimeMillis"))
    }.distinctBy { (it.artist + "|" + it.title.substringBefore(" (")).lowercase() }
}

private val VIDEO_TAGS = Regex("\\s*[(\\[][^)\\]]*(official|video|lyric|audio|visuali[sz]er|\\bhd\\b|\\b4k\\b)[^)\\]]*[)\\]]", RegexOption.IGNORE_CASE)

/**
 * Videos in people's playlists are named like "Charlie Puth - Light Switch [Official Video]" and
 * uploaded by "CharliePuthVEVO": this makes them "Light Switch" by "Charlie Puth".
 */
fun cleanSong(title: String, artist: String): Pair<String, String> {
    val channel = artist.removeSuffix(" - Topic").removeSuffix("VEVO").removeSuffix("Vevo").trim()
    var t = title.replace(VIDEO_TAGS, "").trim()
    var a = channel.ifBlank { artist }
    val dash = t.indexOf(" - ").takeIf { it > 0 } ?: t.indexOf(" \u2013 ").takeIf { it > 0 }
    if (dash != null) {
        val left = t.substring(0, dash).trim(); val right = t.substring(dash + 3).trim()
        val squash = { x: String -> x.lowercase().filter { it.isLetterOrDigit() } }
        if (artist.endsWith("VEVO", true) || squash(left).contains(squash(a)) || squash(a).contains(squash(left))) { a = left; t = right }
        else if (squash(right) == squash(a)) t = left // "In The End - Linkin Park"
    }
    return t to a
}
