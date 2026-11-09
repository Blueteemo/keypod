// Ported from Levyra (GPL-3.0, github.com/LUC4N3X/Levyra-deepsound): app/src/main/java/com/luc4n3x/levyra/data/PlaybackSabrDelivery.kt
// and the SABR candidate code of data/PlaybackResolver.kt (sabrDeliveryContext, sabrFormatCandidates, sabrVideoDescriptors)
package com.ctify.player.youtube.sabr

import com.ctify.player.youtube.StreamIdentity
import com.ctify.player.youtube.YtStream
import org.json.JSONObject
import java.util.Base64

/** Music video picture + sound as SABR streams (YouTube's only delivery when formats have no URL), or null if the response has none. */
internal fun sabrStreams(root: JSONObject, videoId: String, via: String, identity: StreamIdentity, clientVersion: String, maxHeight: Int, poToken: String? = null): Pair<YtStream, YtStream>? {
    val streaming = root.optJSONObject("streamingData") ?: return null
    val endpoint = streaming.optString("serverAbrStreamingUrl").takeIf { SabrEndpoint.isAllowed(it) } ?: return null
    val config = decodeSabrUstreamerConfig(
        root.optJSONObject("playerConfig")?.optJSONObject("mediaCommonConfig")?.optJSONObject("mediaUstreamerRequestConfig")
            ?.optString("videoPlaybackUstreamerConfig").orEmpty()
    ) ?: return null
    val clientName = identity.headerName.toIntOrNull() ?: return null
    val details = root.optJSONObject("videoDetails")
    val durationMs = (details?.optString("lengthSeconds")?.toLongOrNull() ?: 0L) * 1000L
    if (durationMs <= 0L) return null
    val formats = streaming.optJSONArray("adaptiveFormats") ?: return null
    val all = (0 until formats.length()).mapNotNull { formats.optJSONObject(it) }.filter {
        it.optInt("itag") > 0 && (it.optString("lastModified").toLongOrNull() ?: 0L) > 0L && (it.optString("contentLength").toLongOrNull() ?: 0L) > 0L
    }
    fun mime(f: JSONObject) = f.optString("mimeType")
    // H.264 first (every phone decodes it), VP9 when that's all there is under maxHeight
    val video = all.filter { mime(it).startsWith("video/") && it.optInt("height") <= maxHeight && ("avc1" in mime(it) || "vp9" in mime(it) || "vp09" in mime(it)) }
        .sortedWith(compareByDescending<JSONObject> { it.optInt("height") }.thenByDescending { "avc1" in mime(it) }.thenByDescending { it.optInt("bitrate") })
        .firstOrNull() ?: return null
    val webm = mime(video).startsWith("video/webm")
    // sound in the matching container: AAC 140 with MP4, Opus 251 with WebM
    val audio = all.filter { mime(it).startsWith(if (webm) "audio/webm" else "audio/mp4") }
        .sortedWith(compareByDescending<JSONObject> { it.optInt("itag") == (if (webm) 251 else 140) }.thenByDescending { it.optInt("bitrate") })
        .firstOrNull() ?: return null

    fun id(f: JSONObject) = SabrFormatId(f.optInt("itag"), f.optString("lastModified").toLong())
    fun stream(f: JSONObject, isVideo: Boolean): YtStream {
        val clen = f.optString("contentLength").toLong()
        val spec = SabrStreamSpec(endpoint, config, id(f), if (isVideo) id(audio) else null, clen, durationMs, isVideo, clientName, clientVersion, identity.userAgent, poToken.orEmpty())
        return YtStream(
            videoId = videoId, url = spec.toUri(), mimeType = mime(f).substringBefore(';'), itag = f.optInt("itag"), bitrate = f.optInt("bitrate"),
            contentLength = clen, durationMs = durationMs, expiresAt = System.currentTimeMillis() + 5 * 3600_000L, via = "$via+sabr", identity = identity,
            title = details?.optString("title")?.takeIf { it.isNotBlank() }, author = details?.optString("author")?.takeIf { it.isNotBlank() },
        )
    }
    return stream(video, true) to stream(audio, false)
}

internal fun decodeSabrUstreamerConfig(value: String): ByteArray? {
    val trimmed = value.trim()
    if (trimmed.isEmpty() || trimmed.length > MAX_USTREAMER_CONFIG_CHARS) return null
    val normalized = trimmed.replace('-', '+').replace('_', '/').trimEnd('=')
    val padding = (4 - normalized.length % 4) % 4
    return runCatching {
        Base64.getDecoder().decode(normalized + "=".repeat(padding))
    }.getOrNull()?.takeIf { it.isNotEmpty() }
}

private const val MAX_USTREAMER_CONFIG_CHARS = 16 * 1024
