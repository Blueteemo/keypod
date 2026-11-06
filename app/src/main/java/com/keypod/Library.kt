package com.keypod

import android.content.ContentUris
import android.content.Context
import android.net.Uri
import android.provider.MediaStore
import android.provider.MediaStore.Audio.Genres
import android.provider.MediaStore.Audio.Media
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata

/** iPod ordering: case-insensitive, leading "The " ignored. */
fun sortKey(s: String) = s.trim().lowercase().removePrefix("the ").trimStart()

fun artistName(a: String?) = if (a.isNullOrBlank() || a == "<unknown>") "Unknown Artist" else a

data class Song(
    val id: Long, val title: String, val artist: String, val album: String,
    val albumId: Long, val track: Int, val duration: Long,
) {
    val uri: Uri get() = ContentUris.withAppendedId(Media.EXTERNAL_CONTENT_URI, id)
    val artUri: Uri get() = ContentUris.withAppendedId(Uri.parse("content://media/external/audio/albumart"), albumId)

    fun item(): MediaItem = MediaItem.Builder()
        .setMediaId(id.toString())
        .setUri(uri)
        .setMediaMetadata(
            MediaMetadata.Builder().setTitle(title).setArtist(artist).setAlbumTitle(album)
                .setArtworkUri(artUri).build()
        ).build()
}

object Library {
    @Volatile var songs: List<Song> = emptyList(); private set
    @Volatile var byId: Map<Long, Song> = emptyMap(); private set
    @Volatile var genres: Map<String, List<Song>> = emptyMap(); private set

    fun load(ctx: Context) {
        val cr = ctx.contentResolver
        val out = ArrayList<Song>()
        cr.query(
            Media.EXTERNAL_CONTENT_URI,
            arrayOf(Media._ID, Media.TITLE, Media.ARTIST, Media.ALBUM, Media.ALBUM_ID, Media.TRACK, Media.DURATION),
            "${Media.IS_MUSIC} != 0", null, null,
        )?.use { c ->
            while (c.moveToNext()) out += Song(
                c.getLong(0), c.getString(1) ?: "Unknown", artistName(c.getString(2)),
                c.getString(3) ?: "Unknown Album", c.getLong(4), c.getInt(5), c.getLong(6),
            )
        }
        out.sortBy { sortKey(it.title) }
        val ids = out.associateBy { it.id }
        val g = java.util.TreeMap<String, List<Song>>(compareBy(::sortKey))
        // some OEM MediaStores lack genre tables; the library still works without them
        runCatching {
            cr.query(Genres.EXTERNAL_CONTENT_URI, arrayOf(Genres._ID, Genres.NAME), null, null, null)?.use { c ->
                while (c.moveToNext()) {
                    val name = c.getString(1)
                    if (name.isNullOrBlank()) continue
                    val members = ArrayList<Song>()
                    cr.query(Genres.Members.getContentUri("external", c.getLong(0)), arrayOf(Genres.Members.AUDIO_ID), null, null, null)
                        ?.use { m -> while (m.moveToNext()) ids[m.getLong(0)]?.let(members::add) }
                    if (members.isNotEmpty()) g[name] = members.sortedBy { sortKey(it.title) }
                }
            }
        }
        songs = out; byId = ids; genres = g
    }

    fun artists() = songs.map { it.artist }.distinct().sortedBy(::sortKey)

    /** Albums as song lists in track order, sorted by album name. */
    fun albums(of: List<Song> = songs) =
        of.groupBy { it.albumId }.values.map { a -> a.sortedBy { it.track } }.sortedBy { sortKey(it[0].album) }
}
