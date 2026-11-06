package com.ctify.player.ui.youtube

import com.ctify.player.data.Track
import com.ctify.player.youtube.YtSong

// Non-Compose helpers kept from ctify's ui/youtube/YtTrackStatus.kt; the engine imports them from here.

/** The YouTube video behind a streamed (yts_) or downloaded (yt_) track. */
fun Track.ytVideoId(): String? = when {
    id.startsWith(YtSong.STREAM_PREFIX) -> id.removePrefix(YtSong.STREAM_PREFIX)
    id.startsWith("yt_") -> id.removePrefix("yt_")
    else -> null
}

fun Track.isStreamed() = id.startsWith(YtSong.STREAM_PREFIX)

fun Track.toYtSong(trackNumber: Int? = null) = YtSong(
    videoId = ytVideoId() ?: id,
    title = title,
    artist = artist,
    album = album.takeIf { it != "YouTube" },
    durationMs = durationMs,
    thumbnail = coverUri,
    trackNumber = trackNumber,
)
