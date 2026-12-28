package com.keypod

import android.content.Context
import com.ctify.player.net.Feature
import com.ctify.player.net.NetworkGate
import com.ctify.player.net.Traffic
import com.keypod.rockbox.Theme
import com.keypod.rockbox.ThemeFiles
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.InputStream
import java.util.zip.ZipInputStream

/** One theme on themes.rockbox.org. */
data class SiteTheme(
    val id: Int, val name: String, val author: String, val downloads: Int, val size: String, val description: String,
    val current: Boolean, val image: String? = null, val archive: String? = null, val year: Int = 0,
)

/** An installed style: a .cfg inside an unpacked theme zip. */
data class Style(val id: String, val name: String, val cfg: File, val root: File)

/**
 * Settings → Styles: Rockbox themes unpacked under files/styles/<pack>/, the current one in prefs,
 * the theme list from themes.rockbox.org and the Rockbox font pack many themes rely on.
 */
class Styles(private val ctx: Context) {
    private val prefs = ctx.getSharedPreferences("keypod", Context.MODE_PRIVATE)
    private val dir = File(ctx.filesDir, "styles").apply { mkdirs() }
    val fontPack = File(ctx.filesDir, "rockbox-fonts.zip")

    /** null = the built-in iPod Classic look */
    var current: String?
        get() = prefs.getString("style", null)
        set(v) { prefs.edit().putString("style", v).apply() }

    fun installed(): List<Style> = dir.listFiles().orEmpty().filter { it.isDirectory }.sortedBy { it.name.lowercase() }.flatMap { pack ->
        cfgs(pack).map { Style("${pack.name}/${it.name}", it.nameWithoutExtension, it, pack) }
    }

    private fun cfgs(pack: File) = pack.walkTopDown().maxDepth(4)
        .filter { it.isFile && it.extension.equals("cfg", true) && it.parentFile?.name.equals("themes", true) }.toList()

    /** How a style meets the screen: ORIGINAL, ADAPTIVE (the default: its parts placed for the screen), FILL (its frames made taller) or LAYOUT (KeyPod's layout in its parts) */
    fun fit(id: String): String = prefs.getString("fitmode:$id", null)?.let { if (it == FILL_REPEAT) FILL else it } ?: if (prefs.getBoolean("fit:$id", false)) LAYOUT else ADAPTIVE
    fun setFit(id: String, v: String) = prefs.edit().putString("fitmode:$id", v).apply()

    /** Now Playing's own fit: SAME (follow the menus, the default) or any of the menus' modes */
    fun playerFit(id: String): String = prefs.getString("pfitmode:$id", null) ?: SAME
    fun setPlayerFit(id: String, v: String) = prefs.edit().putString("pfitmode:$id", v).apply()

    /** Fill Screen: how the top, middle and bottom thirds grow; [k] = "" for the menus, "p" for Now Playing */
    fun fillModes(id: String, k: String = ""): List<String> = List(3) { i ->
        prefs.getString("${k}fill$i:$id", null) ?: if (k == "" && prefs.getString("fitmode:$id", null) == FILL_REPEAT) REPEAT else STRETCH
    }
    fun setFillMode(id: String, k: String, section: Int, v: String) = prefs.edit().putString("${k}fill$section:$id", v).apply()

    /** Adaptive's background picture: MIRROR (default) or STRETCH; [k] as for [fillModes] */
    fun background(id: String, k: String = ""): String = prefs.getString("${k}back:$id", null) ?: MIRROR
    fun setBackground(id: String, k: String, v: String) = prefs.edit().putString("${k}back:$id", v).apply()

    /** One screen's fit: its mode, Fill Screen's thirds and Adaptive's background */
    class Fit(val mode: String, val fill: List<String> = listOf(STRETCH, STRETCH, STRETCH), val mirror: Boolean = true)
    fun fitOf(id: String, player: Boolean): Fit {
        if (player && playerFit(id) == SAME) return fitOf(id, false)
        val k = if (player) "p" else ""
        return Fit(if (player) playerFit(id) else fit(id), fillModes(id, k), background(id, k) == MIRROR)
    }

    fun find(id: String?) = id?.let { i -> installed().firstOrNull { it.id == i } }

    fun load(s: Style): Theme = Theme.load(ThemeFiles(s.root, fontPack), s.cfg)

    fun delete(s: Style) {
        if (current == s.id) current = null
        s.root.deleteRecursively()
    }

    /**
     * Unpacks a theme zip. Paths are checked so a zip can't write outside its folder,
     * and the total size is capped. Returns the styles it contains.
     */
    fun install(input: InputStream, hint: String, keep: Boolean = true): List<Style> {
        val name = packName(hint)
        val tmp = File(ctx.cacheDir, "style-${System.nanoTime()}").apply { mkdirs() }
        val zipFile = File(ctx.cacheDir, "style-${System.nanoTime()}.zip")
        try {
            // the zip lands in a file first, so a copy can go to Download/KeyPod/Styles
            zipFile.outputStream().use { o -> input.copyTo(o) }
            if (zipFile.length() > MAX_BYTES) throw IllegalArgumentException("Theme is too big")
            var total = 0L
            ZipInputStream(zipFile.inputStream().buffered()).use { zip ->
                while (true) {
                    val e = zip.nextEntry ?: break
                    val out = File(tmp, e.name).canonicalFile
                    if (!out.path.startsWith(tmp.canonicalPath + File.separator)) throw IllegalArgumentException("Unsafe path in zip: ${e.name}")
                    if (e.isDirectory) { out.mkdirs(); continue }
                    out.parentFile?.mkdirs()
                    out.outputStream().use { o ->
                        val buf = ByteArray(64 * 1024)
                        while (true) {
                            val n = zip.read(buf)
                            if (n < 0) break
                            total += n
                            if (total > MAX_BYTES) throw IllegalArgumentException("Theme is too big")
                            o.write(buf, 0, n)
                        }
                    }
                }
            }
            if (cfgs(tmp).isEmpty()) throw IllegalArgumentException("No Rockbox theme (.cfg) in this zip")
            var target = File(dir, name)
            var k = 2
            while (target.exists()) target = File(dir, "$name $k").also { k++ }
            if (!tmp.renameTo(target)) { tmp.copyRecursively(target, true); tmp.deleteRecursively() }
            if (keep) runCatching { keepCopy(zipFile, "$name.zip") }
            return cfgs(target).map { Style("${target.name}/${it.name}", it.nameWithoutExtension, it, target) }
        } finally {
            tmp.deleteRecursively()
            zipFile.delete()
        }
    }

    private fun packName(hint: String) = hint.substringAfterLast('/').substringBeforeLast('.').replace(Regex("[^A-Za-z0-9 _.-]"), "_").ifBlank { "theme" }

    /** Download/KeyPod/Styles: every installed zip is kept there (Android 10+, no permission needed). */
    private fun keepCopy(zip: File, fileName: String) {
        // shortcut: Android 8-9 would need the storage permission to write there, so they keep no copy
        if (android.os.Build.VERSION.SDK_INT < 29) return
        if (saved().any { it.first.equals(fileName, true) }) return
        val cr = ctx.contentResolver
        val values = android.content.ContentValues().apply {
            put(android.provider.MediaStore.MediaColumns.DISPLAY_NAME, fileName)
            put(android.provider.MediaStore.MediaColumns.MIME_TYPE, "application/zip")
            put(android.provider.MediaStore.MediaColumns.RELATIVE_PATH, FOLDER)
        }
        val uri = cr.insert(android.provider.MediaStore.Downloads.EXTERNAL_CONTENT_URI, values) ?: return
        cr.openOutputStream(uri)?.use { o -> zip.inputStream().use { it.copyTo(o) } }
    }

    /** The zips KeyPod saved in Download/KeyPod/Styles, by file name. */
    fun saved(): List<Pair<String, android.net.Uri>> {
        if (android.os.Build.VERSION.SDK_INT < 29) return emptyList()
        val out = ArrayList<Pair<String, android.net.Uri>>()
        val col = android.provider.MediaStore.Downloads.EXTERNAL_CONTENT_URI
        ctx.contentResolver.query(col, arrayOf(android.provider.MediaStore.MediaColumns._ID, android.provider.MediaStore.MediaColumns.DISPLAY_NAME),
            "${android.provider.MediaStore.MediaColumns.RELATIVE_PATH} = ?", arrayOf(FOLDER), null)?.use { c ->
            while (c.moveToNext()) out += c.getString(1) to android.content.ContentUris.withAppendedId(col, c.getLong(0))
        }
        return out.sortedBy { it.first.lowercase() }
    }

    /** Saved zips whose style isn't installed (deleted, or a fresh install of KeyPod). */
    fun notInstalled() = saved().filter { (n, _) -> !File(dir, packName(n)).exists() }

    fun installSaved(uri: android.net.Uri, name: String) = ctx.contentResolver.openInputStream(uri)!!.use { install(it, name, keep = false) }

    /** Fonts a style names that are neither in its zip nor in the font pack. */
    fun missingFonts(s: Style): List<String> = runCatching { load(s).missingFonts.toList() }.getOrDefault(emptyList())

    suspend fun downloadFontPack() = withContext(Dispatchers.IO) {
        val tmp = File(fontPack.path + ".part")
        val req = NetworkGate.request(FONTS_URL, Feature.THEMES, Traffic.DOWNLOAD).build()
        NetworkGate.client.newCall(req).execute().use { r ->
            if (!r.isSuccessful) error("Font download failed (HTTP ${r.code})")
            tmp.outputStream().use { o -> r.body.byteStream().copyTo(o) }
        }
        if (!tmp.renameTo(fontPack)) error("Couldn't save the fonts")
    }

    /** The site's copy first (in case it comes back), else the Wayback Machine's. */
    suspend fun downloadTheme(t: SiteTheme): List<Style> = withContext(Dispatchers.IO) {
        // the archive answers 503 when busy, so it gets a second try
        for (url in listOfNotNull("$SITE/download.php?themeid=${t.id}", t.archive, t.archive)) {
            val req = NetworkGate.request(url, Feature.THEMES, Traffic.DOWNLOAD).header("User-Agent", AGENT).build()
            val got = runCatching {
                NetworkGate.client.newCall(req).execute().use { r ->
                    val zip = r.isSuccessful && r.body.contentType()?.subtype?.contains("zip") == true
                    if (zip) install(r.body.byteStream(), t.name) else null
                }
            }
            got.getOrNull()?.let { return@withContext it }
            got.exceptionOrNull()?.let { if (it is IllegalArgumentException) throw it } // a bad zip, not a missing one
            if (url == t.archive) kotlinx.coroutines.delay(2000)
        }
        error("${t.name} isn't available any more")
    }

    /**
     * Themes for the iPod Video / classic screen (320x240) from the feed Rockbox Utility reads,
     * with download counts from the site's own listing when it answers; most downloaded first.
     */
    suspend fun siteThemes(): List<SiteTheme> = withContext(Dispatchers.IO) {
        fun get(url: String): String {
            val req = NetworkGate.request(url, Feature.THEMES).header("User-Agent", AGENT).build()
            return NetworkGate.client.newCall(req).execute().use { r ->
                if (!r.isSuccessful) error("${r.request.url.host} answered ${r.code}, try again in a minute")
                r.body.string()
            }
        }
        val feed = parseFeed(get("$SITE/rbutilqt.php?target=ipodvideo&release=4.0&rbutilver=1.5.1"))
        val counts = runCatching { parseSite(get("$SITE/index.php?target=ipodvideo")).associate { it.id to it.downloads } }.getOrDefault(emptyMap())
        // the site lost its theme files; the Wayback Machine kept most of them
        // the Wayback list, saved into the app: the lost files won't come back, and its API rate-limits
        val zips = parseCdx(ctx.assets.open("rockbox-themes-archive.txt").bufferedReader().readText())
        feed.mapNotNull { t ->
            val dir = themeDir(t.image) ?: return@mapNotNull null
            val zip = zips[dir] ?: return@mapNotNull null
            t.copy(downloads = counts[t.id] ?: 0, archive = "$WAYBACK$zip", image = t.image?.let { "$WAYBACK$it" })
        }.sortedByDescending { it.downloads }
    }

    companion object {
        const val FOLDER = "Download/KeyPod-test/Styles/"
        const val ORIGINAL = "Original"
        const val SAME = "Same as Menus"
        const val ADAPTIVE = "Adaptive"
        const val MIRROR = "Mirror"
        const val FILL = "Fill Screen"
        /** 0.8.0's mode, read as Fill Screen with Repeat in all thirds */
        const val FILL_REPEAT = "Fill Screen (Repeat)"
        const val STRETCH = "Stretch"
        const val REPEAT = "Repeat"
        const val COLOUR = "Background Colour"
        const val OFF = "Off"
        val SECTIONS = listOf("Top", "Middle", "Bottom")
        const val LAYOUT = "KeyPod Layout"
        const val AGENT = "KeyPod/${BuildConfig.VERSION_NAME} (Android; Rockbox themes)"
        const val SITE = "https://themes.rockbox.org"
        /** raw archived files (id_), the newest copy Wayback has */
        const val WAYBACK = "https://web.archive.org/web/2030id_/"

        private fun themeDir(url: String?) = url?.let { Regex("""/themes/320x240/([^/]+)/""").find(it)?.groupValues?.get(1)?.lowercase() }

        /** Wayback's list of archived theme zips: theme folder -> zip url (the last one listed wins). */
        fun parseCdx(text: String): Map<String, String> = text.lineSequence().map { it.trim() }
            .filter { it.lowercase().endsWith(".zip") }.mapNotNull { u -> themeDir(u)?.let { it to u } }.toMap()
        const val FONTS_URL = "https://download.rockbox.org/daily/fonts/rockbox-fonts.zip"
        private const val MAX_BYTES = 60L * 1024 * 1024

        private fun clean(s: String) = s.replace(Regex("<[^>]+>"), " ").replace("&nbsp;", " ").replace("&amp;", "&")
            .replace("&lt;", "<").replace("&gt;", ">").replace("&quot;", "\"").replace("&#039;", "'").replace(Regex("\\s+"), " ").trim()

        /** Reads the INI feed made for Rockbox Utility: one [section] per theme. */
        fun parseFeed(ini: String): List<SiteTheme> {
            val out = ArrayList<SiteTheme>()
            var sec: String? = null
            var kv = HashMap<String, String>()
            fun flush() {
                val id = kv["archive"]?.let { Regex("""themeid=(\d+)""").find(it)?.groupValues?.get(1)?.toInt() }
                if (sec != null && sec != "error" && sec != "status" && id != null) out += SiteTheme(
                    id = id, name = clean(kv["name"] ?: sec!!), author = clean(kv["author"].orEmpty()), downloads = 0,
                    size = kv["size"]?.toLongOrNull()?.let { if (it > 1_000_000) "%.1f MB".format(it / 1e6) else "${it / 1000} kB" }.orEmpty(),
                    description = clean(kv["about"].orEmpty()), current = !kv["pass_current"].isNullOrBlank(),
                    image = kv["image"]?.takeIf { it.isNotBlank() }?.let { SITE + it },
                    year = kv["version"]?.take(4)?.toIntOrNull() ?: 0,
                )
            }
            for (raw in ini.lineSequence()) {
                val line = raw.trim()
                if (line.startsWith("[") && line.endsWith("]")) { flush(); sec = line.substring(1, line.length - 1); kv = HashMap(); continue }
                val eq = line.indexOf('=')
                if (eq > 0) kv[line.substring(0, eq).trim()] = line.substring(eq + 1).trim().removeSurrounding("\"")
            }
            flush()
            return out
        }

        /** Reads the theme table: names come in header rows, details in the cells below, matched by theme id. */
        fun parseSite(html: String): List<SiteTheme> {
            val names = Regex("""themeid=(\d+)&amp;target=\w+">([^<]*)</a>""").findAll(html).associate { it.groupValues[1].toInt() to clean(it.groupValues[2]) }
            val cells = html.split("<td>").drop(1)
            return cells.mapNotNull { cell ->
                val id = Regex("""download\.php\?themeid=(\d+)""").find(cell)?.groupValues?.get(1)?.toInt() ?: return@mapNotNull null
                val body = cell.substringBefore("</td>")
                SiteTheme(
                    id = id,
                    name = names[id] ?: "Theme $id",
                    author = Regex("""Submitter:</strong>\s*(?:&nbsp;)?([^<]*)""").find(body)?.groupValues?.get(1)?.let(::clean).orEmpty(),
                    downloads = Regex("""Downloaded (\d+) times""").find(body)?.groupValues?.get(1)?.toInt() ?: 0,
                    size = Regex("""Size:\s*([^<]*)""").find(body)?.groupValues?.get(1)?.trim().orEmpty(),
                    description = Regex("""Description:</strong><br />(.*?)(<strong>|$)""", RegexOption.DOT_MATCHES_ALL).find(body)?.groupValues?.get(1)?.let(::clean).orEmpty(),
                    current = body.contains("current iPod Video dev build") || body.contains("Works with current"),
                )
            }.distinctBy { it.id }
        }
    }
}
