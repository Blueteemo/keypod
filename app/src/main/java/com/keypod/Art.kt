package com.keypod

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.LruCache
import android.util.Size
import java.util.concurrent.Executors

/** Album art, decoded small on one background thread so low-RAM phones stay responsive. */
object Art {
    private const val PX = 300
    private val cache = LruCache<Long, Bitmap>(12)
    private val none = HashSet<Long>()
    private val pending = HashSet<Long>()
    private val exec = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())

    fun get(ctx: Context, song: Song, ready: () -> Unit): Bitmap? {
        cache.get(song.albumId)?.let { return it }
        if (song.albumId in none || !pending.add(song.albumId)) return null
        val app = ctx.applicationContext
        exec.execute {
            val b = runCatching { load(app, song) }.getOrNull() ?: runCatching { embedded(app, song) }.getOrNull()
            main.post {
                pending.remove(song.albumId)
                if (b != null) cache.put(song.albumId, b) else none.add(song.albumId)
                ready()
            }
        }
        return null
    }

    /** Fallback when MediaStore has no album art: decode the picture embedded in the file. */
    private fun embedded(ctx: Context, song: Song): Bitmap? {
        val r = MediaMetadataRetriever()
        try {
            r.setDataSource(ctx, song.uri)
            val bytes = r.embeddedPicture ?: return null
            val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, o)
            return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply {
                inSampleSize = sampleFor(o); inPreferredConfig = Bitmap.Config.RGB_565
            })
        } finally { r.release() }
    }

    private fun sampleFor(o: BitmapFactory.Options): Int {
        var sample = 1
        while (maxOf(o.outWidth, o.outHeight) / (sample * 2) >= PX) sample *= 2
        return sample
    }

    private fun load(ctx: Context, song: Song): Bitmap? {
        val cr = ctx.contentResolver
        if (Build.VERSION.SDK_INT >= 29) return cr.loadThumbnail(song.uri, Size(PX, PX), null)
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        cr.openInputStream(song.artUri)?.use { BitmapFactory.decodeStream(it, null, o) } ?: return null
        val opts = BitmapFactory.Options().apply { inSampleSize = sampleFor(o); inPreferredConfig = Bitmap.Config.RGB_565 }
        return cr.openInputStream(song.artUri)?.use { BitmapFactory.decodeStream(it, null, opts) }
    }
}
