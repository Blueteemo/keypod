package com.keypod

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.view.KeyEvent
import android.widget.RemoteViews
import com.ctify.player.player.PlayerHub
import com.ctify.player.player.PlaybackService
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.flow.distinctUntilChangedBy
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.launch

/**
 * The home-screen iPod. Android widgets can't follow a finger round a wheel, so the wheel's labels
 * are buttons; the screen is redrawn when the song or play/pause changes, not every second.
 */
class Widget : AppWidgetProvider() {
    override fun onUpdate(c: Context, m: AppWidgetManager, ids: IntArray) = draw(c)

    companion object {
        private var started = false

        /** keeps the widgets in step with the player; called once from the app */
        fun start(c: Context) {
            if (started) return
            started = true
            val app = c.applicationContext
            MainScope().launch {
                PlayerHub.playback.filterNotNull().distinctUntilChangedBy { Triple(it.track?.id ?: it.station?.uuid, it.isPlaying, it.durationMs > 0) }.collect { draw(app) }
            }
        }

        /** a media key sent straight to the player service, which works even when KeyPod's screen isn't open */
        private fun key(c: Context, code: Int, keycode: Int): PendingIntent {
            val i = Intent(Intent.ACTION_MEDIA_BUTTON).setComponent(ComponentName(c, PlaybackService::class.java))
                .putExtra(Intent.EXTRA_KEY_EVENT, KeyEvent(KeyEvent.ACTION_DOWN, keycode))
            return PendingIntent.getForegroundService(c, code, i, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        }

        private fun open(c: Context, code: Int, nowPlaying: Boolean): PendingIntent {
            val i = Intent(c, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                .putExtra(MainActivity.EXTRA_NOW_PLAYING, nowPlaying)
            return PendingIntent.getActivity(c, code, i, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        }

        fun draw(c: Context) {
            val m = AppWidgetManager.getInstance(c)
            val ids = m.getAppWidgetIds(ComponentName(c, Widget::class.java))
            if (ids.isEmpty()) return
            val s = PlayerHub.playback.value
            val t = s?.track
            val v = RemoteViews(c.packageName, R.layout.widget_ipod)
            v.setTextViewText(R.id.title, s?.station?.name ?: t?.title ?: "KeyPod")
            v.setTextViewText(R.id.artist, if (s?.station != null) "Radio" else t?.artist ?: "Press the centre")
            v.setTextViewText(R.id.album, t?.album.orEmpty())
            v.setProgressBar(R.id.progress, 1000, if (s != null && s.durationMs > 0) (s.progressMs * 1000L / s.durationMs).toInt() else 0, false)
            val art = t?.let { Art.get(c, it.coverUri, it.uri, 300) { draw(c) } }
            if (art != null) v.setImageViewBitmap(R.id.art, art) else v.setImageViewResource(R.id.art, R.drawable.default_artwork)
            v.setOnClickPendingIntent(R.id.menu, open(c, 1, false))
            v.setOnClickPendingIntent(R.id.screen, open(c, 2, true))
            v.setOnClickPendingIntent(R.id.center, open(c, 2, true))
            v.setOnClickPendingIntent(R.id.play, key(c, 3, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE))
            v.setOnClickPendingIntent(R.id.next, key(c, 4, KeyEvent.KEYCODE_MEDIA_NEXT))
            v.setOnClickPendingIntent(R.id.prev, key(c, 5, KeyEvent.KEYCODE_MEDIA_PREVIOUS))
            m.updateAppWidget(ids, v)
        }
    }
}
