package com.keypod

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PodcastsTest {
    private val feed = """<?xml version="1.0" encoding="UTF-8"?>
<rss version="2.0" xmlns:itunes="http://www.itunes.com/dtds/podcast-1.0.dtd" xmlns:podcast="https://podcastindex.org/namespace/1.0">
<channel>
  <title>Test &amp; Show</title><language>en-us</language><itunes:author>Ann</itunes:author>
  <image><url>https://x/img.jpg</url><title>ignored</title></image>
  <item>
    <title>Episode 2</title><pubDate>Thu, 30 Oct 2026 18:00:00 +0000</pubDate>
    <itunes:duration>1:02:03</itunes:duration>
    <enclosure url="https://x/e2.mp3" type="audio/mpeg" length="1"/>
    <podcast:chapters url="https://x/c2.json" type="application/json"/>
    <podcast:transcript url="https://x/t2.html" type="text/html"/>
    <podcast:transcript url="https://x/t2.srt" type="application/srt"/>
  </item>
  <item><title>No audio</title></item>
  <item><title>Episode 1</title><itunes:duration>754</itunes:duration><enclosure url="https://x/e1.mp3"/><itunes:image href="https://x/e1.jpg"/></item>
</channel></rss>"""

    @Test fun feedParses() {
        val f = Podcasts.parseFeed(feed)
        assertEquals("Test & Show", f.title)
        assertEquals("Ann", f.author)
        assertEquals("en-us", f.language)
        assertEquals("https://x/img.jpg", f.image)
        assertEquals(listOf("Episode 2", "Episode 1"), f.episodes.map { it.title })
        val e = f.episodes[0]
        assertEquals(3_723_000L, e.durationMs)
        assertEquals("https://x/c2.json", e.chaptersUrl)
        assertEquals("https://x/t2.srt", e.transcriptUrl) // timed beats plain
        assertEquals("Test & Show", e.show)
        assert(e.date > 0)
        assertEquals(754_000L, f.episodes[1].durationMs)
        assertEquals("https://x/e1.jpg", f.episodes[1].image)
        assertNull(f.episodes[1].chaptersUrl)
    }

    @Test fun chaptersSkipPictureOnlyOnes() {
        val c = Podcasts.parseChapters("""{"version":"1.2.0","chapters":[{"startTime":0,"title":"Intro"},{"startTime":12.5,"img":"x"},{"startTime":95,"title":"Hidden","toc":false},{"startTime":61.25,"title":"News"}]}""")
        assertEquals(listOf("Intro" to 0L, "News" to 61_250L), c.map { it.title to it.startMs })
    }

    @Test fun transcriptsBecomeTimedLines() {
        val srt = "1\n00:00:00,780 --> 00:00:07,320\nHello <b>there</b>,\nfriends.\n\n2\n01:00:08,400 --> 01:00:11,419\nBye\n"
        val l = Podcasts.parseTranscript(srt, "application/srt").synced!!
        assertEquals(listOf(780L to "Hello there, friends.", 3_608_400L to "Bye"), l.map { it.timeMs to it.text })
        val vtt = "WEBVTT\n\n00:01.500 --> 00:03.000\n<v Ann>Hi\n"
        assertEquals(listOf(1500L to "Hi"), Podcasts.parseTranscript(vtt, "text/vtt").synced!!.map { it.timeMs to it.text })
        val json = """{"segments":[{"startTime":1.0,"body":"One"},{"startTime":1.4,"body":"two."},{"startTime":2.0,"body":"Three"}]}"""
        assertEquals(listOf(1000L to "One two.", 2000L to "Three"), Podcasts.parseTranscript(json, "application/json").synced!!.map { it.timeMs to it.text })
        assertEquals("Just text", Podcasts.parseTranscript("<p>Just   text</p>", "text/html").plain)
    }
}
