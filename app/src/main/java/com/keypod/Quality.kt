package com.keypod

import android.content.Context

/**
 * Settings → Download Quality: how saved songs are made, apart from what streams. YouTube's sources
 * top out at about 256k AAC (when offered) or 160k Opus, so FLAC is a lossless copy of the best stream:
 * nothing is lost again, and players that want FLAC get it, but it can't sound better than the source.
 */
object Quality {
    /** itag to fetch for downloads; 0 = same as streaming, -1 = FLAC */
    val DOWNLOAD = listOf(
        0 to "Same as Streaming",
        141 to "Best AAC (256k when offered)",
        140 to "AAC 128k",
        139 to "Small (48k)",
        -1 to "FLAC (lossless copy of the best stream)",
    )

    private fun p(ctx: Context) = ctx.getSharedPreferences("keypod", Context.MODE_PRIVATE)
    fun download(ctx: Context) = p(ctx).getInt("download_itag", 0)
    fun setDownload(ctx: Context, v: Int) {
        p(ctx).edit().putInt("download_itag", v).apply()
        com.ctify.player.youtube.YtClients.downloadItag = itagFor(v)
        com.ctify.player.youtube.StreamResolver.clear()
    }
    fun label(ctx: Context) = DOWNLOAD.firstOrNull { it.first == download(ctx) }?.second ?: DOWNLOAD[0].second
    fun flac(ctx: Context) = download(ctx) == -1
    /** what the download resolver should prefer: FLAC starts from Opus 251, YouTube's richest sound */
    fun itagFor(v: Int): Int? = when (v) { 0 -> null; -1 -> 251; else -> v }
}
