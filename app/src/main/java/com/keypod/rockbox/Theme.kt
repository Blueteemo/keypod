package com.keypod.rockbox

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import java.io.File
import java.util.zip.ZipFile

/** Finds a theme's files the way a FAT-formatted player would: paths ignore letter case. */
class ThemeFiles(val root: File, private val fontPack: File?) {
    private val dirs = HashMap<File, Map<String, File>>()

    /** "/.rockbox/wps/x.wps" (or "wps/x.wps" etc.) inside the theme folder. */
    fun file(path: String): File? {
        var cur = root
        for (part in path.replace('\\', '/').split('/').filter { it.isNotEmpty() && it != "." }) {
            if (part == "..") return null
            val names = dirs.getOrPut(cur) { cur.listFiles().orEmpty().associateBy { it.name.lowercase() } }
            cur = names[part.lowercase()] ?: return null
        }
        return cur.takeIf { it.isFile }
    }

    /** A font from the theme, else from the Rockbox font pack. */
    fun font(name: String): ByteArray? {
        val base = name.substringAfterLast('/')
        (file("/.rockbox/fonts/$base") ?: file(name))?.let { return it.readBytes() }
        val pack = fontPack?.takeIf { it.isFile } ?: return null
        return runCatching {
            ZipFile(pack).use { z ->
                val e = z.entries().asSequence().firstOrNull { it.name.substringAfterLast('/').equals(base, true) } ?: return null
                z.getInputStream(e).use { it.readBytes() }
            }
        }.getOrNull()
    }
}

/** A loaded picture: [subs] strips stacked top to bottom; 1-bit pictures are masks drawn in the viewport colours. */
class SkinImage(val label: String, val bitmap: Bitmap, val subs: Int, val x: Int, val y: Int, val mono: Boolean) {
    val subHeight get() = bitmap.height / maxOf(1, subs)
    /** subimage to draw this frame, -1 = hidden; [vp] is where it was asked for */
    var display = -1
    var vp: SkinVp? = null
}

enum class VpKind { DEFAULT, ALWAYS, HIDEABLE, UI }

class SkinVp(val node: Viewport, val kind: VpKind, val label: String?, val x: Int, val y: Int, val w: Int, val h: Int, val fontId: Int, var fg: Int, var bg: Int) {
    /** for %Vl viewports: shown by %Vd, hidden again when that branch stops being taken */
    var hidden = kind == VpKind.HIDEABLE
    /** %VB: draws onto the backdrop */
    var onBackdrop = false
}

class Bar(
    val kind: String, val x: Int, var y: Int, val w: Int, var h: Int,
    val image: SkinImage?, val slider: SkinImage?, val backdrop: SkinImage?,
    val invert: Boolean, val nofill: Boolean, val noborder: Boolean, val nobar: Boolean, val horizontal: Boolean,
)

class ImgShow(val img: SkinImage, val sub: Int, val token: Tag?, val offset: Int)
class Rectangle(val x: Int, val y: Int, val w: Int, val h: Int, val c0: Int?, val c1: Int?)
class AlbumArt(val vp: SkinVp, val x: Int, val y: Int, val w: Int, val h: Int, val ha: Char, val va: Char)
class TextStyle(val kind: String, val color: Int = 0, val lines: Int = 1)

/** One skin file (.sbs or .wps) ready to draw. */
class Skin(
    val viewports: List<SkinVp>,
    val fonts: Map<Int, SkinFont>,
    val images: List<SkinImage>,
    val albumArt: AlbumArt?,
    val backdrop: Bitmap?,
    /** the skin draws the menu title itself (%Lt), so the list doesn't */
    val showsTitle: Boolean,
    val missingFonts: Set<String>,
)

/** A Rockbox theme: the .cfg settings plus its status-bar skin (.sbs) and Now Playing skin (.wps). */
class Theme(
    val name: String,
    val lcdW: Int, val lcdH: Int,
    val fg: Int, val bg: Int,
    val selector: String,
    val selStart: Int, val selEnd: Int, val selText: Int,
    val uiFont: SkinFont, val sysFont: SkinFont,
    val backdrop: Bitmap?,
    val scrollbar: String, val scrollbarWidth: Int,
    val separator: Int, val separatorColor: Int,
    val statusbar: String,
    val uiViewport: IntArray?,
    val sbs: Skin?, val wps: Skin?,
    val missingFonts: Set<String>,
) {
    companion object {
        private val SIZES = listOf(
            128 to 128, 132 to 80, 128 to 160, 160 to 128, 176 to 132, 176 to 220, 220 to 176, 240 to 240,
            320 to 240, 240 to 320, 360 to 400, 400 to 240, 240 to 400, 480 to 272, 320 to 480, 480 to 320,
            640 to 480, 480 to 640, 800 to 480, 480 to 800, 720 to 1280,
        )

        fun color(s: String?): Int? {
            val t = s?.trim()?.removePrefix("#") ?: return null
            if (t.length != 6) return null
            return t.toIntOrNull(16)?.let { it or 0xFF000000.toInt() }
        }

        private fun readCfg(f: File): Map<String, String> = f.readLines(Charsets.UTF_8).mapNotNull { l ->
            val t = l.trim()
            if (t.startsWith("#") || ':' !in t) null else t.substringBefore(':').trim().lowercase() to t.substringAfter(':').trim()
        }.toMap()

        /** Loads the theme described by [cfg] inside [files]. */
        fun load(files: ThemeFiles, cfg: File): Theme {
            val c = readCfg(cfg)
            val missing = HashSet<String>()
            fun path(key: String) = c[key]?.takeIf { it.isNotBlank() && it != "-" }
            val sbsSrc = path("sbs")?.let { files.file(it) }
            val wpsSrc = path("wps")?.let { files.file(it) }
            val sbsTree = sbsSrc?.let { SkinParser(it.readText()).parse() }
            val wpsTree = wpsSrc?.let { SkinParser(it.readText()).parse() }
            val uiVp = path("ui viewport")?.split(',')?.mapNotNull { it.trim().toIntOrNull() }?.takeIf { it.size >= 4 }?.toIntArray()
            val (w, h) = lcdSize(listOfNotNull(sbsTree, wpsTree), uiVp)
            val fg = color(c["foreground color"]) ?: Color.BLACK
            val bg = color(c["background color"]) ?: 0xFFB6C6E5.toInt()
            val uiFont: SkinFont = path("font")?.let { name ->
                files.font(name)?.let { runCatching { RbFont.load(it) }.getOrNull() } ?: run { missing += name.substringAfterLast('/'); null }
            } ?: sizeFromName(path("font"))?.let { SysFont(it) } ?: SysFont(14)
            val sysFont: SkinFont = files.font("08-Schumacher-Clean.fnt")?.let { runCatching { RbFont.load(it) }.getOrNull() } ?: SysFont(8)
            val ctx = Ctx(files, w, h, fg, bg, uiFont, sysFont, missing)
            val sbs = sbsTree?.let { ctx.skin(it, sbsSrc!!) }
            val wps = wpsTree?.let { ctx.skin(it, wpsSrc!!) }
            val backdrop = path("backdrop")?.let { files.file(it) }?.let { loadBmp(it)?.first }
            return Theme(
                name = cfg.nameWithoutExtension, lcdW = w, lcdH = h, fg = fg, bg = bg,
                selector = c["selector type"] ?: "bar (inverse)",
                selStart = color(c["line selector start color"]) ?: 0xFFFFEB9C.toInt(),
                selEnd = color(c["line selector end color"]) ?: 0xFFFFD700.toInt(),
                selText = color(c["line selector text color"]) ?: Color.BLACK,
                uiFont = uiFont, sysFont = sysFont, backdrop = backdrop,
                scrollbar = c["scrollbar"] ?: "right", scrollbarWidth = c["scrollbar width"]?.toIntOrNull() ?: 6,
                separator = c["list separator height"]?.toIntOrNull() ?: 0,
                separatorColor = color(c["list separator color"]) ?: fg,
                statusbar = c["statusbar"] ?: "top",
                uiViewport = uiVp, sbs = sbs, wps = wps, missingFonts = missing,
            )
        }

        /** "14-LanaPixel.fnt" is about 14 px tall. */
        private fun sizeFromName(name: String?) = name?.substringAfterLast('/')?.substringBefore('-')?.toIntOrNull()

        /** The smallest player screen every viewport fits on (themes don't say their size). */
        private fun lcdSize(trees: List<List<Viewport>>, ui: IntArray?): Pair<Int, Int> {
            var mx = 0; var my = 0
            fun n(p: Param?) = (p as? PInt)?.n?.takeIf { it > 0 } ?: 0
            for (t in trees) for (v in t) {
                val tag = v.tag ?: continue
                val o = if (tag.params.size == 6) 1 else 0
                mx = maxOf(mx, n(tag.params.getOrNull(o)) + n(tag.params.getOrNull(o + 2)))
                my = maxOf(my, n(tag.params.getOrNull(o + 1)) + n(tag.params.getOrNull(o + 3)))
            }
            if (ui != null) { mx = maxOf(mx, ui[0] + ui[2]); my = maxOf(my, ui[1] + ui[3]) }
            if (mx == 0 && my == 0) return 320 to 240
            return SIZES.filter { it.first >= mx && it.second >= my }.minByOrNull { it.first * it.second } ?: (maxOf(mx, 320) to maxOf(my, 240))
        }

        /** BMP as Rockbox reads it: magenta is see-through, 1-bit pictures become masks (dark = set). */
        fun loadBmp(f: File): Pair<Bitmap, Boolean>? {
            val bytes = runCatching { f.readBytes() }.getOrNull() ?: return null
            val bits = if (bytes.size > 30) (bytes[28].toInt() and 0xFF) or ((bytes[29].toInt() and 0xFF) shl 8) else 24
            val src = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inScaled = false }) ?: return null
            val w = src.width; val h = src.height
            val px = IntArray(w * h)
            src.getPixels(px, 0, w, 0, 0, w, h)
            val mono = bits == 1
            for (k in px.indices) {
                val p = px[k]
                if (mono) {
                    val r = (p shr 16) and 0xFF; val g = (p shr 8) and 0xFF; val b = p and 0xFF
                    px[k] = if ((r * 77 + g * 150 + b * 29) shr 8 < 128) Color.WHITE else Color.TRANSPARENT
                } else if (p and 0xFFFFFF == 0xFF00FF) px[k] = Color.TRANSPARENT
            }
            return Bitmap.createBitmap(px, w, h, Bitmap.Config.ARGB_8888) to mono
        }
    }

    /** Turns a parsed skin into viewports, fonts and pictures. */
    private class Ctx(
        val files: ThemeFiles, val lcdW: Int, val lcdH: Int, val fg: Int, val bg: Int,
        val uiFont: SkinFont, val sysFont: SkinFont, val missing: MutableSet<String>,
    ) {
        fun skin(tree: List<Viewport>, src: File): Skin {
            val fonts = HashMap<Int, SkinFont>()
            fonts[0] = sysFont; fonts[1] = uiFont
            val images = LinkedHashMap<String, SkinImage>()
            val imgDir = src.path.substringBeforeLast('.')
            var aa: AlbumArt? = null
            var backdrop: Bitmap? = null
            val vps = ArrayList<SkinVp>()
            val text = src.readText()
            val showsTitle = text.contains("%Lt") || text.contains("%?Lt")

            fun image(label: String, file: String, x: Int, y: Int, n: Int): SkinImage? {
                images[label]?.let { return it }
                if (file == "__list_icons__") return null
                val rel = File(imgDir, file).relativeTo(files.root).path
                val f = files.file(rel) ?: files.file("/.rockbox/" + file) ?: return null
                val (b, mono) = loadBmp(f) ?: return null
                return SkinImage(label, b, maxOf(1, n), x, y, mono).also { images[label] = it }
            }

            fun pct(p: Param?, of: Int): Int = when (p) {
                is PInt -> p.n
                is PPct -> p.tenths * of / 1000
                is PDec -> p.tenths / 10
                else -> 0
            }

            for (v in tree) {
                val t = v.tag
                val vp = if (t == null) SkinVp(v, VpKind.DEFAULT, null, 0, 0, lcdW, lcdH, 1, fg, bg) else {
                    val labelled = t.params.size == 6
                    val kind = when (t.name) { "Vi" -> VpKind.UI; "Vl" -> VpKind.HIDEABLE; else -> VpKind.ALWAYS }
                    val label = if (labelled) (t.params[0] as? PStr)?.s else null
                    val o = if (labelled) 1 else 0
                    fun coord(i: Int, full: Int, isSize: Boolean, origin: Int): Int {
                        val p = t.params.getOrNull(o + i)
                        return when (p) {
                            null, PDefault -> if (isSize) full - origin else 0
                            is PInt -> if (p.n < 0) (if (isSize) p.n + full - origin else p.n + full) else p.n
                            is PPct -> p.tenths * full / 1000
                            else -> 0
                        }
                    }
                    val x = coord(0, lcdW, false, 0).coerceIn(0, lcdW - 1)
                    val y = coord(1, lcdH, false, 0).coerceIn(0, lcdH - 1)
                    val w = coord(2, lcdW, true, x).coerceIn(1, lcdW - x)
                    val h = coord(3, lcdH, true, y).coerceIn(1, lcdH - y)
                    val font = (t.params.getOrNull(o + 4) as? PInt)?.n ?: 1
                    SkinVp(v, kind, label, x, y, w, h, font, fg, bg)
                }
                vps += vp
                // colours on the viewport's own line are its defaults
                if (v.inline) (v.lines.firstOrNull() as? Line)?.items?.forEach { n ->
                    if (n is Tag && (n.name == "Vf" || n.name == "Vb")) {
                        val col = color(n.str(0)) ?: (if (n.name == "Vf") fg else bg)
                        if (n.name == "Vf") vp.fg = col else vp.bg = col
                    }
                }

                fun walk(n: Node) {
                    when (n) {
                        is Line -> n.items.forEach(::walk)
                        is Alternator -> n.lines.forEach(::walk)
                        is Cond -> { walk(n.tag); n.branches.forEach(::walk) }
                        is Tag -> {
                            when (n.name) {
                                "Fl" -> {
                                    val id = n.int(0) ?: return
                                    val name = n.str(1) ?: return
                                    val font = files.font(name)?.let { runCatching { RbFont.load(it) }.getOrNull() }
                                    if (font == null) missing += name
                                    fonts[id] = font ?: SysFont(sizeFromName(name) ?: uiFont.height)
                                }
                                "xl", "x" -> {
                                    val label = n.str(0) ?: return
                                    val file = n.str(1) ?: return
                                    val c = n.params.size
                                    val sub = if (c == 3) n.int(2) ?: 1 else if (c == 5) n.int(4) ?: 1 else 1
                                    val x = if (c > 3) pct(n.params[2], vp.w) else 0
                                    val y = if (c > 3) pct(n.params[3], vp.h) else 0
                                    val img = image(label, file, x, y, sub)
                                    if (n.name == "x") n.data = img
                                }
                                "X" -> n.str(0)?.takeIf { it != "-" && it != "d" }?.let { f ->
                                    files.file(File(imgDir, f).relativeTo(files.root).path)?.let { backdrop = loadBmp(it)?.first }
                                }
                                "xd", "x9" -> {
                                    var label = n.str(0) ?: return
                                    var sub = 0
                                    var token: Tag? = null
                                    var offset = 0
                                    if (n.params.size == 1 && label.length <= 2 && images[label] == null) {
                                        val c = label.getOrNull(1)
                                        label = label.take(1)
                                        sub = when (c) { null -> 0; in 'a'..'z' -> c - 'a'; in 'A'..'Z' -> c - 'A' + 26; else -> 0 }
                                    }
                                    val img = images[label] ?: return
                                    when (val p = n.params.getOrNull(1)) {
                                        is PCode -> token = p.node as? Tag
                                        is PInt -> sub = p.n - 1
                                        else -> {}
                                    }
                                    offset = n.int(2) ?: 0
                                    n.data = ImgShow(img, sub, token, offset)
                                }
                                "Cl" -> {
                                    val x = pct(n.params.getOrNull(0), vp.w); val y = pct(n.params.getOrNull(1), vp.h)
                                    val w = pct(n.params.getOrNull(2), vp.w).takeIf { it > 0 } ?: (vp.w - x)
                                    val h = pct(n.params.getOrNull(3), vp.h).takeIf { it > 0 } ?: (vp.h - y)
                                    aa = AlbumArt(vp, x, y, w, h, n.str(4)?.firstOrNull() ?: 'c', n.str(5)?.firstOrNull() ?: 'c')
                                }
                                "dr" -> {
                                    val x = pct(n.params.getOrNull(0), vp.w); val y = pct(n.params.getOrNull(1), vp.h)
                                    val w = n.params.getOrNull(2).let { if (it == null || it == PDefault) vp.w - x else pct(it, vp.w) }
                                    val h = n.params.getOrNull(3).let { if (it == null || it == PDefault) vp.h - y else pct(it, vp.h) }
                                    n.data = Rectangle(x, y, w, h, color(n.str(4)), color(n.str(5)) ?: color(n.str(4)))
                                }
                                "Vs" -> n.data = when (n.str(0)?.lowercase()) {
                                    "invert" -> TextStyle("invert")
                                    "color", "colour" -> TextStyle("color", color(n.str(1)) ?: fg)
                                    "gradient" -> TextStyle("gradient", lines = n.str(1)?.toIntOrNull() ?: 1)
                                    else -> TextStyle("clear")
                                }
                                "Vf", "Vb" -> n.data = color(n.str(0)) ?: (if (n.name == "Vf") fg else bg)
                                "pb", "pv", "bl", "pP", "pX", "LB", "tr", "pL", "pR" ->
                                    if (n.name == "pb" || n.params.isNotEmpty()) n.data = bar(n, vp, fonts, ::image, images)
                                "if" -> (n.params.getOrNull(0) as? PCode)?.node?.let(::walk)
                                "and", "or" -> n.params.forEach { (it as? PCode)?.node?.let(::walk) }
                                "ss" -> (n.params.getOrNull(2) as? PCode)?.node?.let(::walk)
                                "VB" -> vp.onBackdrop = true
                            }
                        }
                        else -> {}
                    }
                }
                v.lines.forEach(::walk)
            }
            return Skin(vps, fonts, images.values.toList(), aa, backdrop, showsTitle, missing.toSet())
        }

        private fun bar(n: Tag, vp: SkinVp, fonts: Map<Int, SkinFont>, image: (String, String, Int, Int, Int) -> SkinImage?, images: Map<String, SkinImage>): Bar {
            fun pct(p: Param?, of: Int): Int? = when (p) { is PInt -> p.n; is PPct -> p.tenths * of / 1000; else -> null }
            val x = pct(n.params.getOrNull(0), vp.w) ?: 0
            val y = pct(n.params.getOrNull(1), vp.h) ?: -1
            val w = pct(n.params.getOrNull(2), vp.w) ?: (vp.w - x)
            var h = pct(n.params.getOrNull(3), vp.h) ?: -1
            var img: SkinImage? = null; var slider: SkinImage? = null; var back: SkinImage? = null
            var invert = false; var nofill = false; var noborder = false; var nobar = false
            var horizontal = if (h > 0) w > h else true
            var k = 4
            if (n.params.getOrNull(4) == PDefault) k++
            while (k < n.params.size) {
                val s = (n.params[k] as? PStr)?.s
                when (s?.lowercase()) {
                    "invert" -> invert = true
                    "nofill" -> nofill = true
                    "noborder" -> noborder = true
                    "nobar" -> nobar = true
                    "vertical" -> { horizontal = false; if (n.params.getOrNull(3) == PDefault || n.params.getOrNull(3) == null) h = vp.h - maxOf(0, y) }
                    "horizontal" -> horizontal = true
                    "slider" -> { k++; slider = (n.params.getOrNull(k) as? PStr)?.s?.let { images[it] } }
                    "backdrop" -> { k++; back = (n.params.getOrNull(k) as? PStr)?.s?.let { images[it] } }
                    "image" -> { k++; img = (n.params.getOrNull(k) as? PStr)?.s?.let { images[it] ?: image(it, it, 0, 0, 1) } }
                    "notouch", "hold" -> {}
                    "touchlabel", "setting", "soffset" -> k++
                    null -> {}
                    else -> if (k == 4 || (k == 5 && n.params[4] == PDefault)) img = images[s] ?: image(s, s, 0, 0, 1)
                }
                k++
            }
            if (h < 0) h = -1
            return Bar(n.name, x, y, w, h, img, slider, back, invert, nofill, noborder, nobar, horizontal)
        }
    }
}
