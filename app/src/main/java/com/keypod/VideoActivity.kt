package com.keypod

import android.app.Activity
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.view.Gravity
import android.view.KeyEvent
import android.view.SurfaceView
import android.widget.FrameLayout
import android.widget.TextView
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import com.ctify.player.youtube.sabr.SabrDataSource
import com.ctify.player.youtube.sabr.SabrStreamSpec
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.MergingMediaSource
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import com.ctify.player.player.PlayerHub
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/** Full-screen music video, iPod Videos style: select pauses, ◀ ▶ skip 10 s, menu leaves. */
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
class VideoActivity : Activity() {
    private lateinit var player: ExoPlayer
    private lateinit var label: TextView
    private val scope = MainScope()
    private lateinit var controls: Controls

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        controls = Controls(this)
        PlayerHub.remote?.pause()
        val surface = SurfaceView(this)
        label = TextView(this).apply {
            setTextColor(Color.WHITE); setShadowLayer(4f, 0f, 1f, Color.BLACK); textSize = 16f; setPadding(24, 24, 24, 24)
            text = intent.getStringExtra(EXTRA_TITLE).orEmpty()
        }
        val cues = TextView(this).apply {
            setTextColor(Color.WHITE); setShadowLayer(6f, 0f, 2f, Color.BLACK); textSize = 18f; gravity = Gravity.CENTER; setPadding(32, 0, 32, 48)
        }
        setContentView(FrameLayout(this).apply {
            setBackgroundColor(Color.BLACK)
            addView(surface, FrameLayout.LayoutParams(-1, -1, Gravity.CENTER))
            addView(cues, FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL))
            addView(label, FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM))
        })
        // magnet links (add-on torrent streams) are read through the torrent engine, everything else as before
        player = ExoPlayer.Builder(this)
            .setMediaSourceFactory(androidx.media3.exoplayer.source.DefaultMediaSourceFactory(TorrentDataSource.Factory(androidx.media3.datasource.DefaultDataSource.Factory(this))))
            .build().also { it.setVideoSurfaceView(surface) }
        player.addListener(object : Player.Listener {
            override fun onCues(c: androidx.media3.common.text.CueGroup) { cues.text = c.cues.joinToString("\n") { it.text ?: "" } }
            override fun onIsPlayingChanged(playing: Boolean) { if (playing) label.postDelayed({ if (player.isPlaying) label.alpha = 0f }, 3000) }
            // keep the film's shape: fit it inside the screen instead of stretching
            override fun onVideoSizeChanged(v: androidx.media3.common.VideoSize) {
                if (v.width == 0 || v.height == 0) return
                val root = surface.parent as FrameLayout
                val ar = v.width * v.pixelWidthHeightRatio / v.height
                val w = root.width; val h = root.height
                val (sw, sh) = if (w / ar <= h) w to (w / ar).toInt() else (h * ar).toInt() to h
                surface.layoutParams = FrameLayout.LayoutParams(sw, sh, Gravity.CENTER)
            }
            override fun onPlaybackStateChanged(s: Int) { if (s == Player.STATE_ENDED) finish() }
            override fun onPlayerError(e: androidx.media3.common.PlaybackException) { label.text = "Can't play this video (${e.errorCodeName})"; label.alpha = 1f }
        })
        val uri = intent.data
        val id = intent.getStringExtra(EXTRA_ID)
        if (uri != null) start(uri) else if (id != null) {
            label.text = uiText("Loading\u2026")
            scope.launch {
                runCatching { Videos.streams(id) }
                    .onSuccess { (v, a) ->
                        label.text = intent.getStringExtra(EXTRA_TITLE).orEmpty()
                        // separate picture and sound files, played together
                        // each file needs the headers of the client that found it
                        fun source(st: com.ctify.player.youtube.YtStream) = ProgressiveMediaSource.Factory(
                            Videos.mediaHttp(st).let { if (SabrStreamSpec.isSabrUri(st.url)) SabrDataSource.Factory(it) else it },
                        ).createMediaSource(MediaItem.fromUri(st.url))
                        player.setMediaSource(if (v === a) source(v) else MergingMediaSource(source(v), source(a)))
                        player.prepare(); player.play()
                    }
                    .onFailure { label.text = it.message ?: uiText("Can't play this video"); label.alpha = 1f }
            }
        }
        label.postDelayed({ if (player.isPlaying) label.alpha = 0f }, 6000)
    }

    private fun start(uri: Uri) {
        // subtitles from the film's page or an add-on, the chosen language first (it's the one shown)
        val subs = intent.getStringArrayExtra(EXTRA_SUBS).orEmpty().mapIndexed { i, u ->
            MediaItem.SubtitleConfiguration.Builder(Uri.parse(u))
                .setMimeType(if (u.substringBefore('?').endsWith(".vtt", true)) androidx.media3.common.MimeTypes.TEXT_VTT else androidx.media3.common.MimeTypes.APPLICATION_SUBRIP)
                .setLanguage(intent.getStringArrayExtra(EXTRA_SUB_LANGS)?.getOrNull(i))
                .setSelectionFlags(if (i == 0) androidx.media3.common.C.SELECTION_FLAG_DEFAULT else 0)
                .build()
        }
        // show the chosen subtitles whatever their language tag says
        if (subs.isNotEmpty()) player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
            .setPreferredTextLanguage(subs[0].language).setSelectUndeterminedTextLanguage(true).build()
        player.setMediaItem(MediaItem.Builder().setUri(uri).setSubtitleConfigurations(subs).build(), resumeAt())
        player.prepare(); player.play()
    }

    /** films carry on where you stopped */
    private val posKey get() = "vpos:" + (intent.data?.toString() ?: intent.getStringExtra(EXTRA_ID)).hashCode()
    private fun resumeAt() = getSharedPreferences("keypod", MODE_PRIVATE).getLong(posKey, 0L)

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus && Build.VERSION.SDK_INT >= 30) window.insetsController?.hide(android.view.WindowInsets.Type.systemBars())
    }

    override fun onKeyDown(code: Int, e: KeyEvent): Boolean {
        when (controls.act(code) ?: return super.onKeyDown(code, e)) {
            Act.SELECT, Act.PLAY -> { if (player.isPlaying) player.pause() else player.play(); label.alpha = if (player.isPlaying) 0f else 1f }
            Act.LEFT, Act.PREV, Act.UP -> player.seekTo((player.currentPosition - 10_000).coerceAtLeast(0))
            Act.RIGHT, Act.NEXT, Act.DOWN -> player.seekTo(player.currentPosition + 10_000)
            Act.BACK -> finish()
            else -> return super.onKeyDown(code, e)
        }
        return true
    }

    override fun onPause() {
        super.onPause(); player.pause()
        // the last two minutes count as watched
        val end = player.duration > 0 && player.currentPosition > player.duration - 120_000
        getSharedPreferences("keypod", MODE_PRIVATE).edit().putLong(posKey, if (end) 0L else player.currentPosition).apply()
    }

    override fun onDestroy() { scope.cancel(); player.release(); if (intent.data?.scheme == "magnet") Torrents.release(); super.onDestroy() }

    companion object {
        const val EXTRA_ID = "id"
        const val EXTRA_TITLE = "title"
        const val EXTRA_SUBS = "subs"
        const val EXTRA_SUB_LANGS = "sub_langs"
    }
}
