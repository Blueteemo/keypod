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
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.ctify.player.CtifyApp
import com.ctify.player.player.PlaybackService
import com.ctify.player.player.PlayerHub
import com.ctify.player.ui.songs.Snack
import com.google.common.util.concurrent.ListenableFuture
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

class MainActivity : Activity() {
    lateinit var pod: PodView
    lateinit var controls: Controls
    lateinit var menus: Menus
    lateinit var styles: Styles
    val app: CtifyApp get() = application as CtifyApp
    private var future: ListenableFuture<MediaController>? = null
    private lateinit var clicker: Clicker
    private var skipping = false

    private val battRx = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            pod.battery = i.getIntExtra(BatteryManager.EXTRA_LEVEL, 100) * 100 / maxOf(1, i.getIntExtra(BatteryManager.EXTRA_SCALE, 100))
            val st = i.getIntExtra(BatteryManager.EXTRA_STATUS, 0)
            pod.charging = st == BatteryManager.BATTERY_STATUS_CHARGING || st == BatteryManager.BATTERY_STATUS_FULL
            pod.invalidate()
        }
    }

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        UiLocale.init(this)
        // draw under the camera cutout too, so no black strip is left above the title bar
        if (Build.VERSION.SDK_INT >= 28) window.attributes = window.attributes.apply {
            layoutInDisplayCutoutMode = android.view.WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        }
        PlayerHub.init(this)
        controls = Controls(this)
        clicker = Clicker()
        pod = PodView(this)
        menus = Menus(this)
        menus.start()
        styles = Styles(this)
        styles.current?.let { applyStyle(it) }
        setContentView(pod)
        handleZipIntent(intent)
        pod.requestFocus()
        pod.push(menus.main())
        openNowFromWidget(intent)
        registerReceiver(battRx, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        pod.scope.launch { Snack.messages.collect { pod.flash(it.text) } }
        pod.scope.launch { PlayerHub.playback.collect { pod.invalidate() } }
        // the main menu shows Now Playing only once something plays
        pod.scope.launch {
            PlayerHub.playback.map { it?.track?.id ?: it?.station?.uuid }.distinctUntilChanged().collect { pod.load(pod.stack.first() as ListScreen) }
        }
        val perms = if (Build.VERSION.SDK_INT >= 33) arrayOf(Manifest.permission.READ_MEDIA_AUDIO, Manifest.permission.POST_NOTIFICATIONS)
        else arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE)
        when {
            checkSelfPermission(perms[0]) == PackageManager.PERMISSION_GRANTED -> loadLibrary(true)
            // first launch: the Welcome steps ask, each with its reason
            !menus.setupDone -> { loadLibrary(false); menus.startSetup() }
            else -> { loadLibrary(false); requestPermissions(perms, 1) }
        }
    }

    private val audioPerm get() = if (Build.VERSION.SDK_INT >= 33) Manifest.permission.READ_MEDIA_AUDIO else Manifest.permission.READ_EXTERNAL_STORAGE
    fun askMusic() { if (checkSelfPermission(audioPerm) != PackageManager.PERMISSION_GRANTED) requestPermissions(arrayOf(audioPerm), 1) }
    /** Welcome's Access step: music, then notifications (Android 13+) right after, then [then]. */
    fun askAccess(then: () -> Unit) {
        afterAccess = then
        requestPermissions(if (Build.VERSION.SDK_INT >= 33) arrayOf(audioPerm, Manifest.permission.POST_NOTIFICATIONS) else arrayOf(audioPerm), 1)
    }
    private var afterAccess: (() -> Unit)? = null
    fun askNotifications() { if (Build.VERSION.SDK_INT >= 33) requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 2) }

    // the iPod has no status or navigation bar; swipe from an edge to bring them back for a moment
    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (!hasFocus) return
        if (Build.VERSION.SDK_INT >= 30) {
            window.setDecorFitsSystemWindows(false)
            window.insetsController?.let {
                it.hide(android.view.WindowInsets.Type.systemBars())
                it.systemBarsBehavior = android.view.WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            }
        } else {
            @Suppress("DEPRECATION")
            window.decorView.systemUiVisibility = android.view.View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY or
                android.view.View.SYSTEM_UI_FLAG_FULLSCREEN or android.view.View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or
                android.view.View.SYSTEM_UI_FLAG_LAYOUT_STABLE
        }
    }

    override fun onRequestPermissionsResult(code: Int, perms: Array<String>, results: IntArray) {
        if (code != 1) return
        if (results.firstOrNull() == PackageManager.PERMISSION_GRANTED) loadLibrary(true)
        else pod.flash(uiText("Allow music access to see your songs"))
        afterAccess?.let { afterAccess = null; it() }
    }

    private fun loadLibrary(device: Boolean) = pod.scope.launch {
        runCatching { app.repository.load(includeDevice = device) }
        pod.refreshAll()
    }

    override fun onStart() {
        super.onStart()
        val f = MediaController.Builder(this, SessionToken(this, ComponentName(this, PlaybackService::class.java))).buildAsync()
        future = f
        f.addListener({
            val c = runCatching { f.get() }.getOrNull() ?: return@addListener
            PlayerHub.remote = c
            pod.invalidate()
        }, { runOnUiThread(it) })
    }

    override fun onStop() {
        future?.let { MediaController.releaseFuture(it) }
        future = null
        PlayerHub.remote = null
        super.onStop()
    }

    override fun onDestroy() {
        unregisterReceiver(battRx)
        clicker.release()
        pod.scope.coroutineContext[kotlinx.coroutines.Job]?.cancel()
        super.onDestroy()
    }

    // ---------- keys ----------

    private fun isModifier(code: Int) = code in setOf(
        KeyEvent.KEYCODE_SHIFT_LEFT, KeyEvent.KEYCODE_SHIFT_RIGHT, KeyEvent.KEYCODE_ALT_LEFT, KeyEvent.KEYCODE_ALT_RIGHT,
        KeyEvent.KEYCODE_CTRL_LEFT, KeyEvent.KEYCODE_CTRL_RIGHT, KeyEvent.KEYCODE_SYM, KeyEvent.KEYCODE_FUNCTION,
        KeyEvent.KEYCODE_CAPS_LOCK, KeyEvent.KEYCODE_META_LEFT, KeyEvent.KEYCODE_META_RIGHT,
    )

    override fun onKeyDown(code: Int, e: KeyEvent): Boolean {
        if (code == KeyEvent.KEYCODE_VOLUME_UP || code == KeyEvent.KEYCODE_VOLUME_DOWN) { pod.volumeKey(); return super.onKeyDown(code, e) }
        val top = pod.top
        if (top is KeyTest) {
            pod.log("key ${KeyEvent.keyCodeToString(code)} ($code) scan=${e.scanCode} meta=0x%x dev=${e.device?.name} -> ${controls.act(code) ?: "-"}".format(e.metaState))
            if (controls.act(code) == Act.BACK) pod.back()
            return true
        }
        // Welcome: any key begins, and Key Check takes the key itself, not what it does yet
        if (top is Hello && !isModifier(code)) { top.act(Act.SELECT, pod); return true }
        if (top is KeyCheck && !isModifier(code)) return top.key(code, e, pod)
        if (top is LearnKeys) {
            if (isModifier(code)) return super.onKeyDown(code, e)
            if (e.repeatCount == 1) { skipping = true; pod.learn(null) }
            return true
        }
        if (isModifier(code)) return super.onKeyDown(code, e)
        // keypads drive the on-screen letter wheel with their digits instead of typing them
        if (top is SearchScreen && !top.keyboard && controls.profile != Profile.KEYPAD) {
            if (code == KeyEvent.KEYCODE_DEL && pod.erase()) return true
            val ch = e.unicodeChar
            if (ch != 0 && !Character.isISOControl(ch) && code !in setOf(KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER)) {
                pod.letter(ch.toChar()); return true
            }
        }
        val a = controls.act(code)
        // the default L/K still jump to letters in lists; keys you bind yourself act everywhere
        if ((a == Act.LIKE || a == Act.DOWNLOAD) && code !in controls.learned && pod.top !is NowPlaying) {
            val ch = e.unicodeChar.toChar()
            if (ch.isLetterOrDigit() && pod.letter(ch)) return true
        }
        if (a == Act.SELECT || a == Act.BACK) {
            if (e.repeatCount == 0) e.startTracking()
            return true // short press fires on key up; holding select opens the song menu, holding back the options
        }
        if (a != null) { pod.act(a); return true }
        val ch = e.unicodeChar.toChar()
        if (ch.isLetterOrDigit() && pod.letter(ch)) return true
        return super.onKeyDown(code, e)
    }

    override fun onKeyLongPress(code: Int, e: KeyEvent): Boolean {
        if (controls.act(code) == Act.SELECT) { pod.longSelect(); return true }
        if (controls.act(code) == Act.BACK && pod.top !is LearnKeys && pod.top !is KeyTest) { menus.options(); return true }
        return super.onKeyLongPress(code, e)
    }

    override fun onKeyUp(code: Int, e: KeyEvent): Boolean {
        val top = pod.top
        if (top is KeyCheck && !isModifier(code)) return top.key(code, e, pod)
        if (top is LearnKeys) {
            if (isModifier(code)) return super.onKeyUp(code, e)
            if (skipping) skipping = false else pod.learn(code)
            return true
        }
        val a = controls.act(code)
        if (top !is KeyTest && (a == Act.SELECT || a == Act.BACK)) {
            if (e.isTracking && !e.isCanceled) pod.act(a)
            return true
        }
        return super.onKeyUp(code, e)
    }

    fun tick() { if (controls.clicker) clicker.click() }

    // ---------- styles ----------

    /** Switches to a Rockbox theme (null = iPod Classic); a theme that fails to load falls back. */
    fun applyStyle(id: String?) {
        styles.current = id
        val s = styles.find(id)
        if (s == null) { pod.look = null; pod.theme = null; return }
        pod.scope.launch {
            val t = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { runCatching { styles.load(s) } }
            t.onSuccess { if (styles.current == id) {
                pod.menuFit = styles.fitOf(s.id, false)
                pod.playerFit = styles.fitOf(s.id, true)
                pod.look = if (pod.menuFit.mode == Styles.LAYOUT || pod.playerFit.mode == Styles.LAYOUT) com.keypod.rockbox.Look(it) else null
                pod.theme = it
            } }
            t.onFailure {
                styles.current = null; pod.look = null; pod.theme = null
                pod.flash("Can't show ${s.name}: ${it.message ?: it.javaClass.simpleName}")
            }
        }
    }

    /** After an install: use the style, and offer the font pack if its fonts are missing. */
    fun styleInstalled(s: Style) {
        pod.scope.launch {
            val missing = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { styles.missingFonts(s) }
            applyStyle(s.id)
            (pod.top as? ListScreen)?.let { pod.load(it) }
            if (missing.isNotEmpty() && !styles.fontPack.isFile) pod.push(menus.fontsPrompt(s)) else pod.flash("Style: ${s.name}")
        }
    }

    /** A zip opened with KeyPod (from the browser's downloads or a file manager) installs as a style. */
    private fun handleZipIntent(i: Intent?) {
        val uri = when (i?.action) {
            Intent.ACTION_VIEW -> i.data
            Intent.ACTION_SEND -> if (android.os.Build.VERSION.SDK_INT >= 33) i.getParcelableExtra(Intent.EXTRA_STREAM, android.net.Uri::class.java)
                else @Suppress("DEPRECATION") i.getParcelableExtra(Intent.EXTRA_STREAM)
            else -> null
        } ?: return
        i!!.action = null
        installZip(uri)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleZipIntent(intent)
        openNowFromWidget(intent)
    }

    /** the widget's screen and centre button open Now Playing (once something plays) */
    private fun openNowFromWidget(i: Intent?) {
        if (i?.getBooleanExtra(EXTRA_NOW_PLAYING, false) != true) return
        i.removeExtra(EXTRA_NOW_PLAYING)
        if (PlayerHub.playback.value?.let { it.track != null || it.station != null } == true && pod.top !is NowPlaying) pod.push(NowPlaying())
    }

    fun importStyle() {
        val i = Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*")
            .putExtra(Intent.EXTRA_MIME_TYPES, arrayOf("application/zip", "application/x-zip-compressed", "application/octet-stream"))
            // opens in Download/KeyPod/Styles, where zips you copy over are easy to find
            .putExtra(android.provider.DocumentsContract.EXTRA_INITIAL_URI,
                android.provider.DocumentsContract.buildDocumentUri("com.android.externalstorage.documents", "primary:" + Styles.FOLDER.trimEnd('/')))
        runCatching { startActivityForResult(i, IMPORT) }.onFailure { pod.flash(uiText("No file picker on this phone")) }
    }

    @Suppress("OVERRIDE_DEPRECATION", "DEPRECATION") // the result API needs AndroidX; a plain Activity keeps the app small
    override fun onActivityResult(code: Int, result: Int, data: Intent?) {
        super.onActivityResult(code, result, data)
        val uri = data?.data
        if (result != RESULT_OK || uri == null) return
        if (code == RESTORE) return restoreFrom(uri)
        if (code == IMPORT) installZip(uri)
    }

    fun pickBackup() {
        val i = Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*")
            .putExtra(android.provider.DocumentsContract.EXTRA_INITIAL_URI,
                android.provider.DocumentsContract.buildDocumentUri("com.android.externalstorage.documents", "primary:" + Backup.FOLDER.trimEnd('/')))
        runCatching { startActivityForResult(i, RESTORE) }.onFailure { pod.flash(uiText("No file picker on this phone")) }
    }

    private fun restoreFrom(uri: android.net.Uri) {
        pod.scope.launch {
            val r = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { runCatching { contentResolver.openInputStream(uri)!!.use { Backup.restore(this@MainActivity, it) } } }
            r.onFailure { pod.flash(it.message ?: uiText("Restore failed")) }
            r.onSuccess { pod.flash(uiText("Restored \u2013 restarting")); pod.postDelayed({ Backup.restartApp(this@MainActivity) }, 1200) }
        }
    }

    private fun installZip(uri: android.net.Uri) {
        val name = contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) c.getString(0) else null
        } ?: "theme.zip"
        pod.flash("Installing $name\u2026")
        pod.scope.launch {
            val r = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                runCatching { contentResolver.openInputStream(uri)!!.use { styles.install(it, name) } }
            }
            r.onFailure { pod.flash(it.message ?: uiText("Import failed")) }
            r.getOrNull()?.firstOrNull()?.let { styleInstalled(it) }
        }
    }

    companion object {
        private const val IMPORT = 7
        private const val RESTORE = 8
        const val EXTRA_NOW_PLAYING = "now_playing"
    }
}
