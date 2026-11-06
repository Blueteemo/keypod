package com.keypod

import android.Manifest
import android.app.Activity
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.os.BatteryManager
import android.os.Build
import android.os.Bundle
import android.view.KeyEvent
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.google.common.util.concurrent.ListenableFuture

class MainActivity : Activity() {
    lateinit var pod: PodView
    var player: MediaController? = null; private set
    private var future: ListenableFuture<MediaController>? = null
    private val prefs by lazy { getSharedPreferences("keypod", MODE_PRIVATE) }
    private lateinit var clicker: Clicker

    private val battRx = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            pod.battery = i.getIntExtra(BatteryManager.EXTRA_LEVEL, 100) * 100 / maxOf(1, i.getIntExtra(BatteryManager.EXTRA_SCALE, 100))
            val st = i.getIntExtra(BatteryManager.EXTRA_STATUS, 0)
            pod.charging = st == BatteryManager.BATTERY_STATUS_CHARGING || st == BatteryManager.BATTERY_STATUS_FULL
            pod.invalidate()
        }
    }

    private val playerListener = object : Player.Listener {
        override fun onEvents(p: Player, events: Player.Events) {
            (pod.stack.first() as ListScreen).refresh()
            pod.invalidate()
        }
    }

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        clicker = Clicker()
        pod = PodView(this)
        setContentView(pod)
        pod.requestFocus()
        pod.push(mainMenu())
        registerReceiver(battRx, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val perms = if (Build.VERSION.SDK_INT >= 33) arrayOf(Manifest.permission.READ_MEDIA_AUDIO, Manifest.permission.POST_NOTIFICATIONS)
        else arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE)
        if (Build.VERSION.SDK_INT < 23 || checkSelfPermission(perms[0]) == PackageManager.PERMISSION_GRANTED) loadLibrary()
        else requestPermissions(perms, 1)
    }

    override fun onRequestPermissionsResult(code: Int, perms: Array<String>, results: IntArray) {
        if (results.firstOrNull() == PackageManager.PERMISSION_GRANTED) loadLibrary()
        else pod.flash("Allow music access in Settings")
    }

    private fun loadLibrary() = Thread {
        runCatching { Library.load(this) }
        runOnUiThread { pod.stack.forEach { (it as? ListScreen)?.refresh() }; pod.invalidate() }
    }.start()

    override fun onStart() {
        super.onStart()
        val f = MediaController.Builder(this, SessionToken(this, ComponentName(this, PlaybackService::class.java))).buildAsync()
        future = f
        f.addListener({
            player = runCatching { f.get() }.getOrNull()?.also { it.addListener(playerListener) }
            (pod.stack.first() as ListScreen).refresh()
            pod.invalidate()
        }, { runOnUiThread(it) })
    }

    override fun onStop() {
        future?.let { MediaController.releaseFuture(it) }
        future = null; player = null
        super.onStop()
    }

    override fun onDestroy() {
        unregisterReceiver(battRx)
        clicker.release()
        super.onDestroy()
    }

    // ---------- keys ----------

    override fun onKeyDown(code: Int, e: KeyEvent): Boolean {
        if (pod.top is KeyTest) {
            pod.log("key ${KeyEvent.keyCodeToString(code)} ($code) scan=${e.scanCode} src=0x%x -> ${keyAct(code) ?: "-"}".format(e.source))
            if (keyAct(code) == Act.BACK) pod.back()
            return true
        }
        val a = keyAct(code)
        if (a == Act.SELECT) {
            if (e.repeatCount == 0) e.startTracking()
            return true // short press fires on key up, long press adds to On-The-Go
        }
        if (a != null) { pod.act(a); return true }
        val ch = e.unicodeChar.toChar()
        if (ch.isLetter()) { pod.jump(ch); return true }
        return super.onKeyDown(code, e)
    }

    override fun onKeyLongPress(code: Int, e: KeyEvent): Boolean {
        if (keyAct(code) == Act.SELECT) { pod.longSelect(); return true }
        return super.onKeyLongPress(code, e)
    }

    override fun onKeyUp(code: Int, e: KeyEvent): Boolean {
        if (pod.top !is KeyTest && keyAct(code) == Act.SELECT) {
            if (e.isTracking && !e.isCanceled) pod.act(Act.SELECT)
            return true
        }
        return super.onKeyUp(code, e)
    }

    fun tick() { if (prefs.getBoolean("clicker", true)) clicker.click() }

    // ---------- playback ----------

    fun playPause() { val p = player ?: return; if (p.isPlaying) p.pause() else p.play() }

    private fun play(songs: List<Song>, index: Int, shuffle: Boolean? = null) {
        val p = player ?: return pod.flash("Player is starting…")
        if (songs.isEmpty()) return
        p.setMediaItems(songs.map(Song::item), index, 0L)
        shuffle?.let { p.shuffleModeEnabled = it }
        p.prepare(); p.play()
        pod.push(NowPlaying())
    }

    // ---------- menus ----------

    private fun mainMenu() = ListScreen("KeyPod") {
        listOfNotNull(
            Item("Music") { pod.push(musicMenu()) },
            Item("Shuffle Songs", arrow = false) {
                val all = Library.songs
                if (all.isEmpty()) pod.flash("No music found") else play(all, all.indices.random(), shuffle = true)
            },
            Item("Settings") { pod.push(settingsMenu()) },
            if ((player?.mediaItemCount ?: 0) > 0) Item("Now Playing") { pod.push(NowPlaying()) } else null,
        )
    }

    private fun musicMenu() = ListScreen("Music") {
        listOf(
            Item("Playlists") { pod.push(playlistsMenu()) },
            Item("Artists") { pod.push(artistsMenu()) },
            Item("Albums") { pod.push(albumsMenu("Albums", Library.songs)) },
            Item("Songs") { pod.push(songList("Songs", Library.songs)) },
            Item("Genres") { pod.push(genresMenu()) },
        )
    }

    private fun songList(title: String, songs: List<Song>, extra: List<Item> = emptyList()) = ListScreen(title) {
        songs.mapIndexed { i, s -> Item(s.title, arrow = false, onLong = { addOtg(s) }) { play(songs, i) } } + extra
    }

    private fun artistsMenu() = ListScreen("Artists") {
        Library.artists().map { a ->
            Item(a) {
                val songs = Library.songs.filter { it.artist == a }
                pod.push(albumsMenu(a, songs))
            }
        }
    }

    private fun albumsMenu(title: String, songs: List<Song>) = ListScreen(title) {
        val albums = Library.albums(songs)
        val all = if (title != "Albums" && albums.size > 1) listOf(Item("All Songs") { pod.push(songList(title, songs)) }) else emptyList()
        all + albums.map { a -> Item(a[0].album) { pod.push(songList(a[0].album, a)) } }
    }

    private fun genresMenu() = ListScreen("Genres") {
        Library.genres.map { (g, songs) -> Item(g) { pod.push(albumsMenu(g, songs)) } }
    }

    private fun playlistsMenu() = ListScreen("Playlists") {
        listOf(Item("On-The-Go") {
            pod.push(songList("On-The-Go", otg(), listOf(Item("Clear Playlist", arrow = false) {
                prefs.edit().remove("otg").apply(); pod.flash("Playlist cleared"); pod.back()
            })))
        })
    }

    private fun otg() = prefs.getString("otg", "").orEmpty().split(',').mapNotNull { it.toLongOrNull()?.let(Library.byId::get) }

    private fun addOtg(s: Song) {
        val ids = prefs.getString("otg", "").orEmpty()
        prefs.edit().putString("otg", if (ids.isEmpty()) "${s.id}" else "$ids,${s.id}").apply()
        pod.flash("Added to On-The-Go")
    }

    private fun settingsMenu() = ListScreen("Settings") {
        val p = player
        listOf(
            Item("Shuffle: " + if (p?.shuffleModeEnabled == true) "Songs" else "Off", arrow = false) {
                p?.let { it.shuffleModeEnabled = !it.shuffleModeEnabled }; refreshTop()
            },
            Item("Repeat: " + when (p?.repeatMode) { Player.REPEAT_MODE_ALL -> "All"; Player.REPEAT_MODE_ONE -> "One"; else -> "Off" }, arrow = false) {
                p?.let { it.repeatMode = (it.repeatMode + 2) % 3 } // Off -> All -> One -> Off
                refreshTop()
            },
            Item("Clicker: " + if (prefs.getBoolean("clicker", true)) "On" else "Off", arrow = false) {
                prefs.edit().putBoolean("clicker", !prefs.getBoolean("clicker", true)).apply(); refreshTop()
            },
            Item("Key Test") { pod.push(KeyTest()) },
            Item("About") { pod.push(aboutMenu()) },
        )
    }

    private fun aboutMenu() = ListScreen("About") {
        listOf("KeyPod ${packageManager.getPackageInfo(packageName, 0).versionName}", "Songs: ${Library.songs.size}",
            "Android ${Build.VERSION.RELEASE}", "GPL-3.0").map { Item(it, arrow = false) {} }
    }

    private fun refreshTop() { (pod.top as? ListScreen)?.refresh(); pod.invalidate() }
}
