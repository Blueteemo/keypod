package com.keypod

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
enum class Kind(val label: String) { SONGS("Songs"), ALBUMS("Albums"), PLAYLISTS("Playlists"), VIDEOS("Music Videos") }

/** The combined filters of Search, e.g. 1990s + Rock + Most Popular. */
data class Filters(
    val genre: String? = null,
    val decade: String? = null,
    val artist: String? = null,
    val popular: Boolean = true,
    val kind: Kind = Kind.SONGS,
) {
    val empty get() = genre == null && decade == null && artist == null

    /** One-line summary for the menu, like "90s Rock, most popular songs". */
    val label get() = listOfNotNull(artist, decade?.let(::shortDecade), genre).joinToString(" ").ifBlank { "All" } +
        (if (popular) ", most popular " else ", ") + kind.label.lowercase()
}

/** "1990s" -> "90s", "2000s" stays: how people search for decades. */
fun shortDecade(d: String) = if (d < "2000s") d.drop(2) else d

/**
 * The YouTube Music search that the filters stand for. YouTube has no decade or genre filter,
 * so they become words: "best 90s rock hits", "daft punk 2000s music video".
 */
fun mixQuery(f: Filters): String {
    val core = listOfNotNull(f.artist, f.decade?.let(::shortDecade), f.genre?.lowercase()).joinToString(" ")
    val words = ArrayList<String>()
    if (f.popular && f.artist == null && core.isNotBlank()) words += "best"
    words += core.ifBlank { if (f.popular) "top" else "new" }
    when (f.kind) {
        Kind.SONGS -> if (f.popular || core.isBlank()) words += "hits"
        Kind.ALBUMS -> if (core.isBlank()) words += "albums"
        Kind.PLAYLISTS -> words += if (f.popular) "hits" else "mix"
        Kind.VIDEOS -> words += "music video"
    }
    return words.joinToString(" ").replace(Regex("\\s+"), " ").trim()
}
