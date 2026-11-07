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
    /** size of big covers (Now Playing, Cover Flow, previews): Settings → Artwork */
    var px = 600
    /** an eighth of the app's memory: a handful of big covers plus the row thumbnails */
    private val cache = object : LruCache<String, Bitmap>((Runtime.getRuntime().maxMemory() / 8).toInt()) {
        override fun sizeOf(key: String, value: Bitmap) = value.byteCount
    }
    private val failed = HashSet<String>()
    private val pending = HashSet<String>()
    private var loader: ImageLoader? = null
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    /** [cover] is the track's cover (content:, file:, http:), [audio] its audio uri for the embedded picture fallback. */
    fun get(ctx: Context, cover: String?, audio: String?, px: Int = this.px, ready: () -> Unit): Bitmap? {
        val key = "$px|" + (cover ?: audio ?: return null)
        cache.get(key)?.let { return it }
        if (key in failed || !pending.add(key)) return null
        val app = ctx.applicationContext
        val l = loader ?: ImageLoader(app).also { loader = it }
        scope.launch {
            suspend fun load(url: String) = (l.execute(ImageRequest.Builder(app).data(url).size(px).allowHardware(false).build()).drawable as? BitmapDrawable)?.bitmap
            val big = cover?.let { sized(it, px) }
            val b = (big?.let { load(it) } ?: cover?.let { if (it != big) load(it) else null })
                ?: audio?.takeIf { it.startsWith("content:") || it.startsWith("file:") }?.let { withContext(Dispatchers.IO) { embedded(app, it, px) } }
            pending.remove(key)
            if (b != null) cache.put(key, b) else failed.add(key)
            ready()
        }
        return null
    }

    /**
     * Asks YouTube's image servers for the cover at [px] instead of the small default they hand out
     * (lh3/yt3 take a size in the url; ytimg has fixed sizes). Other covers are left alone.
     */
    fun sized(url: String, px: Int): String = when {
        "googleusercontent.com" in url || "ggpht.com" in url ->
            if (Regex("=[wsh]\\d+").containsMatchIn(url)) url.replace(Regex("=[^/=]*$"), "=w$px-h$px-l90-rj") else "$url=w$px-h$px-l90-rj"
        "i.ytimg.com" in url && px > 120 ->
            url.replace(Regex("/(default|mqdefault|hqdefault|sddefault|maxresdefault|hq720)(\\.jpg|\\.webp)"), "/" + (if (px > 480) "sddefault" else "hqdefault") + "$2").substringBefore("?")
        else -> url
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
