package com.keypod

import com.keypod.Help.Run
import com.keypod.Help.Style
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HelpTest {
    @Test fun articlesAreConsistent() {
        assertEquals(22, Help.ARTICLES.size)
        assertEquals(Help.ARTICLES.size, Help.ARTICLES.map { it.id }.toSet().size)
        for (a in Help.ARTICLES) for (id in a.see) assertNotNull("${a.id} → $id", Help.byId(id))
        assertEquals(Help.ARTICLES.map { it.id }.sorted(), Help.MENU.flatMap { it.second }.sorted())
        for (id in Help.SCREENS.values) assertNotNull(id, Help.byId(id))
        // every key token names a real action, and markup is balanced
        for (a in Help.ARTICLES) for (s in listOf(a.intro) + a.sections.flatMap { it.body + it.terms }) {
            Help.parse(s).filter { it.style == Style.KEY }.forEach { Act.valueOf(it.text) }
            assertEquals(s, 0, Regex("\\*\\*").findAll(s).count() % 2)
            assertEquals(s, 0, s.count { it == '`' } % 2)
        }
        assertEquals("addon", Help.forScreen("Add-ons")?.id)
    }

    @Test fun parseSplitsRuns() {
        assertEquals(
            listOf(Run("Press ", Style.TEXT), Run("SELECT", Style.KEY), Run(" to open ", Style.TEXT), Run("Music → ", Style.BOLD),
                Run("BACK", Style.KEY), Run(" in ", Style.TEXT), Run("a/b.json", Style.CODE), Run(".", Style.TEXT)),
            Help.parse("Press {SELECT} to open **Music → {BACK}** in `a/b.json`."))
    }

    @Test fun wrapNeverBreaksChips() {
        val measure: (Run) -> Float = { it.text.length * 5f + if (it.style == Style.KEY || it.style == Style.CODE) 10f else 0f }
        val runs = listOf(Run("press the ", Style.TEXT), Run("Left soft key", Style.KEY), Run(", then open ", Style.TEXT), Run("Movies/Key Pod", Style.CODE), Run(" now", Style.TEXT))
        for (w in listOf(40f, 80f, 120f, 1000f)) {
            val lines = Help.wrap(runs, w, measure)
            val all = lines.flatten()
            assertTrue(Run("Left soft key", Style.KEY) in all)
            assertTrue(Run("Movies/Key Pod", Style.CODE) in all)
            // only a line holding a single over-wide word may exceed the width
            for (ln in lines) assertTrue("$w $ln", ln.sumOf { measure(it).toDouble() } <= w || ln.none { it.text == " " })
            assertEquals("press the Left soft key, then open Movies/Key Pod now", lines.joinToString(" ") { l -> l.joinToString("") { it.text } })
        }
    }
}
