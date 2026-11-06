package com.keypod

import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack

/** The click wheel tick: a 5 ms decaying square burst played from a static buffer. */
class Clicker {
    private val track: AudioTrack? = runCatching {
        val n = 220
        val pcm = ShortArray(n) { i ->
            val env = 1f - i / n.toFloat()
            ((if (i % 6 < 3) 1 else -1) * env * env * 7000).toInt().toShort()
        }
        @Suppress("DEPRECATION")
        AudioTrack(AudioManager.STREAM_MUSIC, 44100, AudioFormat.CHANNEL_OUT_MONO,
            AudioFormat.ENCODING_PCM_16BIT, n * 2, AudioTrack.MODE_STATIC).also { it.write(pcm, 0, n) }
    }.getOrNull()

    fun click() {
        val t = track ?: return
        runCatching { t.stop(); t.reloadStaticData(); t.play() }
    }

    fun release() { track?.release() }
}
