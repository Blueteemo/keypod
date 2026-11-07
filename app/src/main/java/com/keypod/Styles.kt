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
    val current: Boolean, val image: String? = null, val archive: String? = null,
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
    fun install(input: InputStream, hint: String): List<Style> {
        val name = hint.substringAfterLast('/').substringBeforeLast('.').replace(Regex("[^A-Za-z0-9 _.-]"), "_").ifBlank { "theme" }
        val tmp = File(ctx.cacheDir, "style-${System.nanoTime()}").apply { mkdirs() }
        try {
            var total = 0L
            ZipInputStream(input.buffered()).use { zip ->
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
            return cfgs(target).map { Style("${target.name}/${it.name}", it.nameWithoutExtension, it, target) }
        } finally {
            tmp.deleteRecursively()
        }
    }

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

    suspend fun downloadTheme(t: SiteTheme): List<Style> = withContext(Dispatchers.IO) {
        val req = NetworkGate.request(downloadUrl(t), Feature.THEMES, Traffic.DOWNLOAD).header("User-Agent", AGENT).build()
        NetworkGate.client.newCall(req).execute().use { r ->
            val zip = r.isSuccessful && r.body.contentType()?.subtype?.contains("zip") == true
            // the site turns automated downloads away; the phone's browser gets the file instead
            if (!zip) throw BrowserNeeded(downloadUrl(t))
            install(r.body.byteStream(), t.name)
        }
    }

    /**
     * Themes for the iPod Video / classic screen (320x240) from the feed Rockbox Utility reads,
     * with download counts from the site's own listing when it answers; most downloaded first.
     */
    suspend fun siteThemes(): List<SiteTheme> = withContext(Dispatchers.IO) {
        fun get(url: String): String {
            val req = NetworkGate.request(url, Feature.THEMES).header("User-Agent", AGENT).build()
            return NetworkGate.client.newCall(req).execute().use { r ->
                if (!r.isSuccessful) error("themes.rockbox.org answered ${r.code}")
                r.body.string()
            }
        }
        val feed = parseFeed(get("$SITE/rbutilqt.php?target=ipodvideo&release=4.0&rbutilver=1.5.1"))
        val counts = runCatching { parseSite(get("$SITE/index.php?target=ipodvideo")).associate { it.id to it.downloads } }.getOrDefault(emptyMap())
        feed.map { it.copy(downloads = counts[it.id] ?: 0) }.sortedByDescending { it.downloads }
    }

    class BrowserNeeded(val url: String) : Exception("Download it in the browser, then open the zip with KeyPod")

    fun downloadUrl(t: SiteTheme) = SITE + (t.archive ?: "/download.php?themeid=${t.id}")

    companion object {
        const val AGENT = "KeyPod/${BuildConfig.VERSION_NAME} (Android; Rockbox themes)"
        const val SITE = "https://themes.rockbox.org"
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
                    id = id, name = kv["name"] ?: sec!!, author = kv["author"].orEmpty(), downloads = 0,
                    size = kv["size"]?.toLongOrNull()?.let { if (it > 1_000_000) "%.1f MB".format(it / 1e6) else "${it / 1000} kB" }.orEmpty(),
                    description = kv["about"].orEmpty().trim(), current = !kv["pass_current"].isNullOrBlank(),
                    image = kv["image"]?.takeIf { it.isNotBlank() }?.let { SITE + it }, archive = kv["archive"],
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
