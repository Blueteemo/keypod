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
import androidx.media3.datasource.okhttp.OkHttpDataSource
import com.ctify.player.net.Feature
import com.ctify.player.net.NetworkGate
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
        setContentView(FrameLayout(this).apply {
            setBackgroundColor(Color.BLACK)
            addView(surface, FrameLayout.LayoutParams(-1, -1, Gravity.CENTER))
            addView(label, FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM))
        })
        player = ExoPlayer.Builder(this).build().also { it.setVideoSurfaceView(surface) }
        player.addListener(object : Player.Listener {
            override fun onPlaybackStateChanged(s: Int) { if (s == Player.STATE_ENDED) finish() }
            override fun onPlayerError(e: androidx.media3.common.PlaybackException) { label.text = "Can't play this video (${e.errorCodeName})"; label.alpha = 1f }
        })
        val uri = intent.data
        val id = intent.getStringExtra(EXTRA_ID)
        if (uri != null) start(uri) else if (id != null) {
            label.text = "Loading\u2026"
            scope.launch {
                runCatching { Videos.streams(id) }
                    .onSuccess { (v, a) ->
                        label.text = intent.getStringExtra(EXTRA_TITLE).orEmpty()
                        // separate picture and sound files, played together
                        // each file needs the headers of the client that found it
                        fun source(st: com.ctify.player.youtube.YtStream) = ProgressiveMediaSource.Factory(
                            OkHttpDataSource.Factory(NetworkGate.mediaClient)
                                .setDefaultRequestProperties(st.headers() + (NetworkGate.FEATURE_HEADER to Feature.YOUTUBE.key)),
                        ).createMediaSource(MediaItem.fromUri(st.url))
                        player.setMediaSource(MergingMediaSource(source(v), source(a)))
                        player.prepare(); player.play()
                    }
                    .onFailure { label.text = it.message ?: "Can't play this video"; label.alpha = 1f }
            }
        }
        label.postDelayed({ if (player.isPlaying) label.alpha = 0f }, 6000)
    }

    private fun start(uri: Uri) {
        player.setMediaItem(MediaItem.fromUri(uri))
        player.prepare(); player.play()
    }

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

    override fun onPause() { super.onPause(); player.pause() }

    override fun onDestroy() { scope.cancel(); player.release(); super.onDestroy() }

    companion object {
        const val EXTRA_ID = "id"
        const val EXTRA_TITLE = "title"
    }
}
