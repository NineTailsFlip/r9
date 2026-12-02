package dev.r9

import dev.r9.feed.Dates
import dev.r9.feed.FeedParser
import dev.r9.feed.NotAFeedException
import dev.r9.text.Cleaner
import dev.r9.text.Encodings
import dev.r9.text.plainText
import java.time.OffsetDateTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FeedParserTest {

    @Test fun phoronixRss() {
        val feed = FeedParser.parse(Encodings.decode(Fixtures.bytes("phoronix.rss"), "utf-8"), "https://www.phoronix.com/rss.php")
        assertEquals("Phoronix", feed.title)
        assertEquals("https://www.phoronix.com/", feed.siteLink)
        assertTrue(feed.items.size >= 25)
        val first = feed.items[0]
        assertEquals("Steam On Linux Use Back Above 4% During November 2026", first.title)
        assertEquals("https://www.phoronix.com/news/Steam-Survey-November-2026", first.link)
        assertEquals(first.link, first.guid)
        assertEquals("Michael Larabel", first.author)
        assertEquals(OffsetDateTime.parse("2026-12-01T20:21:57-05:00").toInstant().toEpochMilli(), first.published)
        // Escaped quotes and ampersands in a title come out as text.
        assertEquals("NVIDIA 620.85.02 Linux Driver Brings More \"Minor Bug Fixes & Improvements\"", feed.items[1].title)
        // Phoronix gives only the start of each article.
        assertNull(first.contentHtml)
        assertTrue(first.summaryHtml!!.endsWith("4%..."))
    }

    @Test fun fourPdaRssInWindows1251() {
        val bytes = Fixtures.bytes("4pda.rss")
        // As served (the header says windows-1251), with no header (the XML declaration says it)
        // and with a header that lies: the same text each time.
        for (header in listOf("windows-1251", null, "utf-8")) {
            val feed = FeedParser.parse(Encodings.decode(bytes, header), "https://4pda.to/feed/")
            assertEquals("4PDA", feed.title)
            // The <atom:link rel="self"> before <link> isn't the site.
            assertEquals("https://4pda.to/", feed.siteLink)
            assertEquals(30, feed.items.size)
            val first = feed.items[0]
            assertEquals("Во что поиграть в декабре? 10 главных новинок месяца", first.title)
            assertEquals("https://4pda.to/2026/12/01/463914/vo_chto_poigrat_v_dekabre_10_glavnykh_novinok_mesyatsa/", first.link)
            assertEquals("News", first.author)
            assertNotNull(first.published)
        }
    }

    @Test fun fourPdaSummaryLosesItsBracketedEllipsis() {
        val feed = FeedParser.parse(Encodings.decode(Fixtures.bytes("4pda.rss"), "windows-1251"))
        val honor = feed.items.first { it.title.startsWith("Honor готовит") }
        val text = Cleaner(honor.link).clean(honor.summaryHtml!!).plainText()
        assertTrue(text, text.endsWith("из Magic7…"))
        assertFalse(text.contains("[...]"))
    }

    @Test fun atom() {
        val feed = FeedParser.parse(Fixtures.text("github-releases.atom"))
        assertEquals("Release notes from w9", feed.title)
        assertEquals("https://github.com/NineTailsFlip/w9/releases", feed.siteLink)
        val entry = feed.items.single()
        assertEquals("W9 0.1.0", entry.title)
        assertEquals("https://github.com/NineTailsFlip/w9/releases/tag/v0.1.0", entry.link)
        assertEquals("tag:github.com,2008:Repository/1477196038/v0.1.0", entry.guid)
        assertEquals("github-actions[bot]", entry.author)
        assertEquals(OffsetDateTime.parse("2026-11-30T00:42:15Z").toInstant().toEpochMilli(), entry.published)
        assertTrue(entry.contentHtml!!.contains("<a href=\"https://github.com/NineTailsFlip/w9/commits/v0.1.0\">"))
        assertEquals("https://avatars.githubusercontent.com/in/15368?s=60&v=4", entry.imageUrl)
    }

    @Test fun atomXhtmlAndHtmlTitles() {
        val xml = """
            <feed xmlns="http://www.w3.org/2005/Atom"><title type="html">A &lt;b&gt;bold&lt;/b&gt; blog</title>
            <link href="https://example.org/"/>
            <entry><id>1</id><title>One</title><link rel="alternate" href="/posts/1"/><updated>2026-01-02T03:04:05+03:00</updated>
            <content type="xhtml"><div xmlns="http://www.w3.org/1999/xhtml"><p>Hello <b>world</b></p></div></content></entry>
            </feed>
        """.trimIndent()
        val feed = FeedParser.parse(xml, "https://example.org/feed")
        assertEquals("A bold blog", feed.title)
        val entry = feed.items.single()
        assertEquals("https://example.org/posts/1", entry.link)
        assertEquals("Hello world", Cleaner(entry.link).clean(entry.contentHtml!!).plainText())
    }

    @Test fun rss1Rdf() {
        val xml = """
            <?xml version="1.0"?>
            <rdf:RDF xmlns:rdf="http://www.w3.org/1999/02/22-rdf-syntax-ns#" xmlns="http://purl.org/rss/1.0/" xmlns:dc="http://purl.org/dc/elements/1.1/">
            <channel rdf:about="https://example.org/"><title>Old style</title><link>https://example.org/</link></channel>
            <item rdf:about="https://example.org/a"><title>A</title><link>https://example.org/a</link><dc:date>2026-03-04T05:06:07Z</dc:date><description>Text A</description></item>
            <item rdf:about="https://example.org/b"><title>B</title><link>https://example.org/b</link></item>
            </rdf:RDF>
        """.trimIndent()
        val feed = FeedParser.parse(xml)
        assertEquals("Old style", feed.title)
        assertEquals(listOf("A", "B"), feed.items.map { it.title })
        assertEquals(OffsetDateTime.parse("2026-03-04T05:06:07Z").toInstant().toEpochMilli(), feed.items[0].published)
    }

    @Test fun brokenXmlStillReads() {
        // HTML entities XML doesn't know, a bare ampersand, unescaped HTML in a description,
        // content:encoded with the whole article, a media thumbnail.
        val xml = """
            <rss version="2.0" xmlns:content="http://purl.org/rss/1.0/modules/content/" xmlns:media="http://search.yahoo.com/mrss/"><channel><title>Tom &amp; Jerry&nbsp;News</title>
            <item><title>Q&A: what&rsquo;s new</title><link>https://example.org/qa</link>
            <description>Short <b>teaser</b></description>
            <content:encoded><![CDATA[<p>The whole story.</p><p>Second paragraph.</p>]]></content:encoded>
            <media:thumbnail url="https://example.org/t.jpg"/>
            <pubDate>Wed, 2 Dec 2026 09:15 MSK</pubDate></item>
            </channel></rss>
        """.trimIndent()
        val feed = FeedParser.parse(xml)
        assertEquals("Tom & Jerry News", feed.title)
        val item = feed.items.single()
        assertEquals("Q&A: what’s new", item.title)
        assertEquals("https://example.org/qa", item.guid)
        assertEquals("<p>The whole story.</p><p>Second paragraph.</p>", item.contentHtml)
        assertEquals("Short teaser", Cleaner(null).clean(item.summaryHtml!!).plainText())
        assertEquals("https://example.org/t.jpg", item.imageUrl)
        assertEquals(OffsetDateTime.parse("2026-12-02T09:15:00+03:00").toInstant().toEpochMilli(), item.published)
    }

    @Test(expected = NotAFeedException::class) fun aWebPageIsNotAFeed() {
        FeedParser.parse("<!DOCTYPE html><html><head><title>x</title></head><body>hi</body></html>")
    }

    @Test fun discoversFeedsOnAPage() {
        val html = """<html><head>
            <link rel="alternate" type="application/rss+xml" title="All news" href="/rss/all">
            <link rel="alternate" type="application/atom+xml" title="Blog" href="https://example.org/blog.atom">
            <link rel="stylesheet" href="/s.css"></head></html>"""
        assertEquals(
            listOf("https://example.org/rss/all" to "All news", "https://example.org/blog.atom" to "Blog"),
            FeedParser.discover(html, "https://example.org/"),
        )
        assertTrue(FeedParser.looksLikeFeed(Fixtures.text("phoronix.rss")))
        assertFalse(FeedParser.looksLikeFeed(html))
    }

    @Test fun dates() {
        fun at(iso: String) = OffsetDateTime.parse(iso).toInstant().toEpochMilli()
        assertEquals(at("2026-12-01T20:21:57-05:00"), Dates.parse("Tue, 01 Dec 2026 20:21:57 -0500"))
        assertEquals(at("2026-12-02T02:28:00+01:00"), Dates.parse("Wed, 2 Dec 2026 02:28:00 +0100"))
        assertEquals(at("2026-12-01T21:40:26Z"), Dates.parse("Tue, 01 Dec 2026 21:40:26 GMT"))
        assertEquals(at("2026-12-01T20:00:00-05:00"), Dates.parse("Tue, 01 Dec 2026 20:00:00 EST"))
        assertEquals(at("2026-12-02T01:10:05Z"), Dates.parse("Wed, 02 Dec 2026 01:10:05 -0000"))
        assertEquals(at("2026-09-03T10:00:00Z"), Dates.parse("03 Sept 2026 10:00 UT"))
        assertEquals(at("2026-12-02T00:21:02Z"), Dates.parse("2026-12-02T00:21:02Z"))
        assertEquals(at("2026-12-02T00:21:02.123+03:00"), Dates.parse("2026-12-02T00:21:02.123+03:00"))
        assertEquals(at("2026-12-02T00:21:00+03:00"), Dates.parse("2026-12-02T00:21+0300"))
        assertEquals(at("2026-12-02T00:00:00Z"), Dates.parse("2026-12-02"))
        assertNull(Dates.parse("yesterday"))
        assertNull(Dates.parse(""))
    }
}
