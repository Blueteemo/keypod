package com.keypod

import com.keypod.rockbox.Alternator
import com.keypod.rockbox.Cond
import com.keypod.rockbox.Line
import com.keypod.rockbox.PCode
import com.keypod.rockbox.PDec
import com.keypod.rockbox.PInt
import com.keypod.rockbox.PStr
import com.keypod.rockbox.SkinParser
import com.keypod.rockbox.Tag
import com.keypod.rockbox.Text
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class SkinParserTest {
    private fun res(name: String) = javaClass.classLoader!!.getResource("rockbox/$name")!!.readText()

    @Test fun crowPodStatusBarHasItsViewports() {
        val vps = SkinParser(res("crowPod.sbs")).parse()
        val labels = vps.mapNotNull { it.tag?.str(0) }
        // the default viewport first, then the labelled ones in file order
        assertEquals(null, vps[0].tag)
        assertTrue(labels.containsAll(listOf("clearScreen", "mainMenu", "QuickScreen", "usbScreen")))
        val ui = vps.first { it.tag?.name == "Vi" && it.tag?.str(0) == "mainMenu" }.tag!!
        assertEquals(listOf(10, 45, 200, 170, 7), ui.params.drop(1).map { (it as PInt).n })
    }

    @Test fun conditionalsAndIfParse() {
        // %?if(%cs, =, 21)<a|b> : the if tag holds a tag, an operator and a number
        val vps = SkinParser("%?if(%cs, =, 21)<%VI(x)|%Vd(y)>\n").parse()
        val cond = (vps[0].lines[0] as Line).items[0] as Cond
        assertEquals("if", cond.tag.name)
        assertEquals("cs", ((cond.tag.params[0] as PCode).node as Tag).name)
        assertEquals("=", (cond.tag.params[1] as PStr).s)
        assertEquals(21, (cond.tag.params[2] as PInt).n)
        assertEquals(2, cond.branches.size)
    }

    @Test fun sublinesInsideAConditional() {
        val vps = SkinParser("%?lh<%t(0.1)%xd(disk,5);%t(0.1)%xd(disk,1)|%xd(disk,5)>\n").parse()
        val cond = (vps[0].lines[0] as Line).items[0] as Cond
        val alt = cond.branches[0] as Alternator
        assertEquals(2, alt.lines.size)
        assertEquals(1, ((alt.lines[0].items[0] as Tag).params[0] as PDec).tenths)
    }

    @Test fun escapesAndAlignment() {
        val vps = SkinParser("%acVOL%; %pv%%\n").parse()
        val items = (vps[0].lines[0] as Line).items
        assertEquals("ac", (items[0] as Tag).name)
        assertEquals("VOL; ", (items[1] as Text).s)
        assertEquals("pv", (items[2] as Tag).name)
        assertEquals("%", (items[3] as Text).s)
    }

    @Test fun unknownTagsAreSkippedNotFatal() {
        val vps = SkinParser("%zz(1,2)hello\n").parse()
        assertEquals("hello", ((vps[0].lines[0] as Line).items.last() as Text).s)
    }

    @Test fun crowPodNowPlayingParses() {
        val vps = SkinParser(res("crowPod.wps")).parse()
        val bars = vps.flatMap { it.lines }.flatMap { (it as? Line)?.items.orEmpty() }.filterIsInstance<Tag>().filter { (it.name == "pb" || it.name == "pv") && it.params.isNotEmpty() }
        assertEquals(2, bars.size)
        val pb = bars.first { it.name == "pb" }
        assertEquals(listOf("PBB", "backdrop", "PB", "slider", "PS"), pb.params.drop(4).map { (it as PStr).s })
    }

    @Test fun themeFeedParses() {
        val t = Styles.parseFeed(res("feed.ini"))
        assertEquals(4, t.size)
        assertEquals(4239, t[0].id)
        assertEquals("teppop", t[0].name)
        assertEquals("Phil Dennison", t[0].author)
        assertEquals("https://themes.rockbox.org/themes/320x240/teppop/wps-wps.png", t[0].image)
        assertTrue(t[0].current)
        assertEquals(2026, t[0].year)
        assertEquals("A&B", Styles.parseFeed("[x]\nname=\"A&amp;B\"\narchive=\"/download.php?themeid=1\"\n")[0].name)
    }

    @Test fun waybackListMapsThemeFolders() {
        val m = Styles.parseCdx("http://themes.rockbox.org:80/themes/320x240/iClassic_v1.1/iClassic_v1.1.zip\n" +
            "http://themes.rockbox.org/themes/320x240/foo/wps.png\n")
        assertEquals(mapOf("iclassic_v1.1" to "http://themes.rockbox.org:80/themes/320x240/iClassic_v1.1/iClassic_v1.1.zip"), m)
    }

    @Test fun adaptiveKeepsTopMovesBottomSpreadsMiddle() {
        val a = com.keypod.rockbox.Adapt(320, 240, 320, 356, 4)
        assertEquals(4f, a.fy(0f), 0.01f)          // top third stays (below the camera)
        assertEquals(240f + 116f, a.fy(240f), 0.01f) // bottom third moves by all the room
        assertEquals(120f + 4f + 56f, a.fy(120f), 0.01f) // the middle moves in proportion
        assertEquals(100f, a.fx(100f), 0.01f)      // no extra width, nothing moves sideways
    }

    /** Parses every skin under $RB_THEMES (unpacked theme collections); skipped when it isn't set. */
    @Test fun manyThemesParse() {
        val dir = System.getenv("RB_THEMES")?.let(::File)?.takeIf { it.isDirectory } ?: return
        val skins = dir.walkTopDown().filter { it.isFile && it.extension.lowercase() in setOf("sbs", "wps") && "/.git/" !in it.path }.toList()
        val failed = skins.mapNotNull { f -> runCatching { SkinParser(f.readText(Charsets.ISO_8859_1)).parse() }.exceptionOrNull()?.let { "${f.path}: $it" } }
        println("parsed ${skins.size - failed.size} of ${skins.size} skins")
        failed.forEach(::println)
        assertTrue(failed.isEmpty())
    }
}
