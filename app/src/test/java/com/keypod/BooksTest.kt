package com.keypod

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class BooksTest {
    @Test fun gutenbergFeed() {
        val xml = javaClass.getResource("/gutenberg-search.xml")!!.readText()
        val f = Books.parseFeed(xml, "https://www.gutenberg.org/ebooks/search.opds/?query=sherlock")
        assertTrue(f.next!!.startsWith("https://www.gutenberg.org/ebooks/search.opds/"))
        assertTrue(f.search!!.endsWith("osd-books.xml") && f.searchIsDescription)
        // search results are links to book pages (folders), with no data: images as covers
        val books = f.entries.filter { it.feed?.matches(Regex(".*/ebooks/\\d+\\.opds")) == true }
        assertTrue(books.size > 10)
        assertTrue(f.entries.none { it.cover?.startsWith("data:") == true })
    }

    @Test fun gutenbergBookPage() {
        val f = Books.parseFeed(javaClass.getResource("/gutenberg-book.xml")!!.readText(), "https://www.gutenberg.org/ebooks/84.opds")
        val book = f.entries.first { it.gets.isNotEmpty() }
        assertTrue(book.title.startsWith("Frankenstein"))
        assertEquals("https://www.gutenberg.org/ebooks/84.epub.noimages", book.best!!.url)
    }

    @Test fun bestFilePrefersPlainEpub() {
        val e = Books.Entry("A", null, null, null, listOf(
            Books.Get("k", "application/x-mobipocket-ebook", "Kindle"),
            Books.Get("e", "application/epub+zip", "EPUB3"),
            Books.Get("n", "application/epub+zip", "EPUB (no images)"),
        ), null)
        assertEquals("n", e.best!!.url)
    }

    @Test fun lengths() {
        assertEquals(3_906_000L, Books.lengthMs("3906.74").let { it / 1000 * 1000 })
        assertEquals(3_906_000L, Books.lengthMs("65:06"))
        assertEquals(3_723_000L, Books.lengthMs("1:02:03"))
    }

    @Test fun gutenbergLicenceCut() {
        val t = "header\n*** START OF THE PROJECT GUTENBERG EBOOK X ***\nStory.\n*** END OF THE PROJECT GUTENBERG EBOOK X ***\nlicence"
        assertEquals("Story.", Books.gutenbergBody(t))
    }

    @Test fun html() {
        assertEquals("One\nTwo \u2014 three", Books.htmlText("<html><head><title>x</title></head><body><p>One</p><p>Two &mdash; three</p></body></html>"))
    }
}
