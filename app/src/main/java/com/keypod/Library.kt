package com.keypod

import android.content.ContentUris
import android.content.Context
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import com.ctify.player.data.Track

/**
 * What the music library itself doesn't keep: genre, composer, year, when a song was added and
 * whether it's a compilation, read from Android's media index for songs on the phone ("dev_<id>").
 * Also finds audiobooks (marked as such, in an Audiobooks folder, or .m4b files).
 */
object Library {
    data class Info(
        val genre: String?,
        val composer: String?,
        val year: Int?,
        val addedSec: Long,
        val compilation: Boolean,
        val albumArtist: String?,
    )

    @Volatile private var info: Map<String, Info> = emptyMap()
    @Volatile private var readAt = 0L

    /** Everything at once; re-read at most every 30 s (the media index changes when songs are saved). */
    fun info(c: Context): Map<String, Info> {
        if (System.currentTimeMillis() - readAt < 30_000 && info.isNotEmpty()) return info
        info = runCatching { read(c) }.getOrDefault(info)
        readAt = System.currentTimeMillis()
        return info
    }

    fun of(c: Context, t: Track) = info(c)[t.id]

    private fun read(c: Context): Map<String, Info> {
        val out = HashMap<String, Info>()
        val q30 = Build.VERSION.SDK_INT >= 30
        val cols = listOfNotNull(
            MediaStore.Audio.Media._ID, "composer", "year", "date_added", "album_artist",
            if (q30) "genre" else null, if (q30) "compilation" else null,
        ).toTypedArray()
        c.contentResolver.query(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, cols, null, null, null)?.use { cur ->
            fun s(n: String) = cur.getColumnIndex(n).takeIf { it >= 0 }?.let { cur.getString(it) }?.takeIf { it.isNotBlank() && it != "<unknown>" }
            while (cur.moveToNext()) {
                val id = cur.getLong(0)
                out["dev_$id"] = Info(
                    genre = s("genre")?.let(::cleanGenre),
                    composer = s("composer"),
                    year = s("year")?.toIntOrNull()?.takeIf { it in 1900..2100 },
                    addedSec = s("date_added")?.toLongOrNull() ?: 0L,
                    compilation = s("compilation") == "1",
                    albumArtist = s("album_artist"),
                )
            }
        }
        if (!q30) {
            // older Android keeps genres in their own table
            runCatching {
                c.contentResolver.query(MediaStore.Audio.Genres.EXTERNAL_CONTENT_URI, arrayOf(MediaStore.Audio.Genres._ID, MediaStore.Audio.Genres.NAME), null, null, null)?.use { g ->
                    while (g.moveToNext()) {
                        val name = g.getString(1)?.let(::cleanGenre) ?: continue
                        c.contentResolver.query(MediaStore.Audio.Genres.Members.getContentUri("external", g.getLong(0)), arrayOf(MediaStore.Audio.Genres.Members.AUDIO_ID), null, null, null)?.use { m ->
                            while (m.moveToNext()) { val k = "dev_" + m.getLong(0); out[k]?.let { out[k] = it.copy(genre = name) } }
                        }
                    }
                }
            }
        }
        return out
    }

    /** "(17)" style ID3 numbers and "Rock;Pop" lists are reduced to one readable name */
    fun cleanGenre(g: String): String? {
        val first = g.split(';', '/', '\u0000').first().trim()
        val n = Regex("^\\((\\d+)\\)$").find(first)?.groupValues?.get(1)?.toIntOrNull()
        val name = if (n != null) ID3.getOrNull(n) ?: return null else first
        return name.takeIf { it.isNotBlank() }?.replaceFirstChar { it.uppercase() }
    }

    private val ID3 = listOf("Blues", "Classic Rock", "Country", "Dance", "Disco", "Funk", "Grunge", "Hip-Hop", "Jazz", "Metal", "New Age", "Oldies", "Other", "Pop", "R&B", "Rap", "Reggae", "Rock", "Techno", "Industrial", "Alternative", "Ska", "Death Metal", "Pranks", "Soundtrack", "Euro-Techno", "Ambient", "Trip-Hop", "Vocal", "Jazz+Funk", "Fusion", "Trance", "Classical", "Instrumental", "Acid", "House", "Game", "Sound Clip", "Gospel", "Noise", "Alternative Rock", "Bass", "Soul", "Punk", "Space", "Meditative", "Instrumental Pop", "Instrumental Rock", "Ethnic", "Gothic", "Darkwave", "Techno-Industrial", "Electronic", "Pop-Folk", "Eurodance", "Dream", "Southern Rock", "Comedy", "Cult", "Gangsta", "Top 40", "Christian Rap", "Pop/Funk", "Jungle", "Native American", "Cabaret", "New Wave", "Psychedelic", "Rave", "Showtunes", "Trailer", "Lo-Fi", "Tribal", "Acid Punk", "Acid Jazz", "Polka", "Retro", "Musical", "Rock & Roll", "Hard Rock")

    // ---------- audiobooks on the phone ----------

    const val BOOK = "book_"

    /** Audiobook files as tracks, album = the book; each file is a chapter. */
    fun audiobooks(c: Context): List<Track> = runCatching {
        val out = ArrayList<Track>()
        val coll = MediaStore.Audio.Media.EXTERNAL_CONTENT_URI
        val where = (if (Build.VERSION.SDK_INT >= 29) "is_audiobook != 0 OR " else "") +
            "_data LIKE '%/Audiobooks/%' OR _data LIKE '%.m4b' OR _data LIKE '%/LibriVox/%'"
        val cols = arrayOf(MediaStore.Audio.Media._ID, MediaStore.Audio.Media.TITLE, MediaStore.Audio.Media.ARTIST, MediaStore.Audio.Media.ALBUM, MediaStore.Audio.Media.ALBUM_ID, MediaStore.Audio.Media.DURATION, "track")
        c.contentResolver.query(coll, cols, where, null, "album COLLATE NOCASE, track, title")?.use { cur ->
            val art = Uri.parse("content://media/external/audio/albumart")
            while (cur.moveToNext()) {
                val id = cur.getLong(0)
                out += Track(
                    id = BOOK + id,
                    title = cur.getString(1) ?: "Chapter",
                    artist = cur.getString(2)?.takeIf { it != "<unknown>" } ?: "Unknown author",
                    album = cur.getString(3) ?: cur.getString(1) ?: "Book",
                    uri = ContentUris.withAppendedId(coll, id).toString(),
                    coverUri = ContentUris.withAppendedId(art, cur.getLong(4)).toString(),
                    durationMs = cur.getLong(5),
                    isDemo = false,
                )
            }
        }
        out
    }.getOrDefault(emptyList())

    /** media ids of audiobook files, so they can be kept out of Songs */
    fun bookIds(c: Context): Set<String> = audiobooks(c).map { "dev_" + it.id.removePrefix(BOOK) }.toSet()
}
