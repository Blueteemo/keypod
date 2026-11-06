package com.keypod

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.drawable.BitmapDrawable
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.util.LruCache
import coil.ImageLoader
import coil.request.ImageRequest
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Album art and thumbnails through Coil, small and software bitmaps so the custom view can draw them. */
object Art {
    private const val PX = 300
    /** bytes, so many small row thumbnails or a few big covers fit */
    private val cache = object : LruCache<String, Bitmap>(24 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap) = value.byteCount
    }
    private val failed = HashSet<String>()
    private val pending = HashSet<String>()
    private var loader: ImageLoader? = null
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    /** [cover] is the track's cover (content:, file:, http:), [audio] its audio uri for the embedded picture fallback. */
    fun get(ctx: Context, cover: String?, audio: String?, px: Int = PX, ready: () -> Unit): Bitmap? {
        val key = "$px|" + (cover ?: audio ?: return null)
        cache.get(key)?.let { return it }
        if (key in failed || !pending.add(key)) return null
        val app = ctx.applicationContext
        val l = loader ?: ImageLoader(app).also { loader = it }
        scope.launch {
            val req = ImageRequest.Builder(app).data(cover).size(px).allowHardware(false).build()
            val b = (cover?.let { (l.execute(req).drawable as? BitmapDrawable)?.bitmap })
                ?: audio?.takeIf { it.startsWith("content:") || it.startsWith("file:") }?.let { withContext(Dispatchers.IO) { embedded(app, it, px) } }
            pending.remove(key)
            if (b != null) cache.put(key, b) else failed.add(key)
            ready()
        }
        return null
    }

    private fun embedded(ctx: Context, uri: String, px: Int): Bitmap? = runCatching {
        val r = MediaMetadataRetriever()
        try {
            r.setDataSource(ctx, Uri.parse(uri))
            val bytes = r.embeddedPicture ?: return null
            val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, o)
            var sample = 1
            while (maxOf(o.outWidth, o.outHeight) / (sample * 2) >= px) sample *= 2
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample })
        } finally { r.release() }
    }.getOrNull()
}
