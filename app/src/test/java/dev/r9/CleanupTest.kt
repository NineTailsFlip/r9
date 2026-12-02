package dev.r9

import dev.r9.text.Block
import dev.r9.text.Cleaner
import dev.r9.text.Encodings
import dev.r9.text.Extractor
import dev.r9.text.Inline
import dev.r9.text.Style
import dev.r9.text.Typography
import dev.r9.text.plainText
import java.io.ByteArrayOutputStream
import java.util.zip.GZIPOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** "Message correction": what R9 does to an article's text and markup before showing it. */
class CleanupTest {

    // --- Typography ---

    @Test fun entitiesEscapedTwice() {
        assertEquals("\"Minor Bug Fixes & Improvements\"", Typography.line("&quot;Minor Bug Fixes &amp; Improvements&quot;"))
        assertEquals("Q&A — it's fine", Typography.line("Q&A &mdash; it&#39;s fine"))
        // Not entities: left alone.
        assertEquals("AT&T; R&D", Typography.line("AT&T; R&D"))
    }

    @Test fun utf8ReadAsWindows1251() {
        val broken = String("Привет, мир! Это тест".toByteArray(Charsets.UTF_8), charset("windows-1251"))
        assertEquals("РџСЂРёРІРµС‚, РјРёСЂ! Р\u00ADС‚Рѕ С‚РµСЃС‚", broken)
        assertEquals("Привет, мир! Это тест", Typography.line(broken))
    }

    @Test fun utf8ReadAsWindows1252() {
        val broken = String("Café — don’t, Größe, привет".toByteArray(Charsets.UTF_8), charset("windows-1252"))
        assertEquals("Café — don’t, Größe, привет", Typography.line(broken))
    }

    @Test fun realTextIsNotTakenForMojibake() {
        for (text in listOf("РСФСР и СССР", "Сёмга, Рёбра", "Ça va? Âge, Être", "Ñandú")) assertEquals(text, Typography.line(text))
    }

    @Test fun spacesDashesDots() {
        assertEquals("Linux — the kernel", Typography.line("Linux  -  the\tkernel"))
        assertEquals("Wait… what", Typography.line("Wait... what"))
        assertEquals("Ещё не всё…", Typography.line("Ещё не всё [...]"))
        assertEquals("Ещё не всё…", Typography.line("Ещё не всё […]"))
        assertEquals("one, two.", Typography.line("one , two ."))
        assertEquals("5\u00A0Мп", Typography.line("5&nbsp;Мп"))
        assertEquals("soft hyphen", Typography.line("so\u00ADft hy\u200Bphen"))
        assertEquals("well-known x-ray", Typography.line("well-known x-ray"))
        assertEquals("1.2.3", Typography.line("1.2.3"))
    }

    // --- Encodings ---

    @Test fun encodings() {
        val cyrillic = "Новости 4PDA".toByteArray(charset("windows-1251"))
        assertEquals("Новости 4PDA", Encodings.decode(cyrillic))
        assertEquals("Новости 4PDA", Encodings.decode(cyrillic, "utf-8"))
        val french = "Élysée café".toByteArray(charset("windows-1252"))
        assertEquals("Élysée café", Encodings.decode(french))
        val bom = byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte()) + "Ünïcode".toByteArray()
        assertEquals("Ünïcode", Encodings.decode(bom, "windows-1251"))
        // Gzip the server didn't mention (The Independent's feed comes so).
        val zipped = ByteArrayOutputStream().also { out -> GZIPOutputStream(out).use { it.write("<rss>ok</rss>".toByteArray()) } }.toByteArray()
        assertEquals("<rss>ok</rss>", Encodings.decode(zipped))
        assertEquals("windows-1251", Encodings.declaredCharset("<html><head><meta http-equiv=\"Content-Type\" content=\"text/html; charset=windows-1251\">".toByteArray()))
        assertEquals("koi8-r", Encodings.declaredCharset("<?xml version=\"1.0\" encoding=\"koi8-r\"?><rss/>".toByteArray()))
    }

    // --- Cleaning markup ---

    @Test fun brParagraphsAndJunk() {
        val html = """
            <div class="share-buttons"><a href="https://x.com/share">Share</a></div>
            <script>alert(1)</script>
            First   paragraph with <b>bold</b> and <a href="/x">a link</a>.
            <br><br>Second paragraph,<br>with a line break.
            <p><a href="https://example.org/post">Read more »</a></p>
            <p>Поделиться</p>
            <img src="https://feeds.feedburner.com/~r/x/~4/pixel" width="1" height="1">
            <p>The post Something appeared first on Some Site.</p>
        """.trimIndent()
        val blocks = Cleaner("https://example.org/a/").clean(html)
        assertEquals(2, blocks.size)
        val first = blocks[0] as Block.Paragraph
        assertEquals("First paragraph with bold and a link.", first.inlines.plainText())
        assertTrue(first.inlines.contains(Inline.Styled(Style.BOLD, listOf(Inline.Text("bold")))))
        assertTrue(first.inlines.contains(Inline.Link("https://example.org/x", listOf(Inline.Text("a link")))))
        assertEquals("Second paragraph,\nwith a line break.", blocks[1].plainText())
    }

    @Test fun picturesListsTablesCode() {
        val html = """
            <figure><img data-src="//cdn.example.org/a.jpg" src="data:image/gif;base64,R0lGOD" alt="A chart" width="600" height="300">
            <figcaption>Figure 1: results</figcaption></figure>
            <p><img srcset="https://e.org/s.jpg 320w, https://e.org/m.jpg 640w, https://e.org/l.jpg 1600w" src="https://e.org/l.jpg" alt=""></p>
            <p>Smile <img src="https://e.org/smile.png" class="emoji" alt="😀" width="16" height="16"> please</p>
            <ul><li>One</li><li>Two <ol start="3"><li>Three</li></ol></li></ul>
            <table><thead><tr><th>Test</th><th>Result</th></tr></thead><tbody><tr><td>Build</td><td>12.3 s</td></tr><tr><td>Boot</td><td>4.1 s</td></tr></tbody></table>
            <pre><code>make -j8&#10;  ./run --fast</code></pre>
            <blockquote><p>Quoted words.</p></blockquote>
            <iframe src="https://www.youtube.com/embed/abc123"></iframe>
        """.trimIndent()
        val blocks = Cleaner("https://example.org/").clean(html)
        val picture = blocks[0] as Block.Picture
        assertEquals("https://cdn.example.org/a.jpg", picture.url)
        assertEquals("A chart", picture.alt)
        assertEquals(600 to 300, picture.width to picture.height)
        assertEquals(Block.Paragraph(listOf(Inline.Text("Figure 1: results")), Block.Paragraph.Kind.CAPTION), blocks[1])
        assertEquals("https://e.org/m.jpg", (blocks[2] as Block.Picture).url)
        assertEquals("Smile 😀 please", blocks[3].plainText())
        val list = blocks[4] as Block.ListBlock
        assertFalse(list.ordered)
        assertEquals(2, list.items.size)
        val nested = list.items[1].last() as Block.ListBlock
        assertTrue(nested.ordered)
        assertEquals(3, nested.start)
        assertEquals(Block.Table(listOf(listOf("Test", "Result"), listOf("Build", "12.3 s"), listOf("Boot", "4.1 s")), header = true), blocks[5])
        assertEquals(Block.Code("make -j8\n  ./run --fast"), blocks[6])
        assertEquals("Quoted words.", (blocks[7] as Block.Quote).blocks.plainText())
        val video = (blocks[8] as Block.Paragraph).inlines.single() as Inline.Link
        assertEquals("https://www.youtube.com/watch?v=abc123", video.url)
    }

    @Test fun layoutTablesAreWalkedThrough() {
        val html = "<table><tr><td><p>Long text in a layout table.</p><img src='https://e.org/p.png' width='300' height='200'></td></tr></table>"
        val blocks = Cleaner(null).clean(html)
        assertEquals("Long text in a layout table.", blocks[0].plainText())
        assertTrue(blocks[1] is Block.Picture)
    }

    @Test fun titleRepeatedAtTheTopGoes() {
        val blocks = Cleaner(null).clean("<h1>Big News Today</h1><p>Big news today!</p><p>Text.</p>", "Big News Today")
        assertEquals(listOf("Text."), blocks.map { it.plainText() })
    }

    // --- Whole pages ---

    /** The feed's summary of an article, as the reader has it when it downloads the page. */
    private fun summaryOf(feed: String, charset: String, link: String): String {
        val item = dev.r9.feed.FeedParser.parse(Encodings.decode(Fixtures.bytes(feed), charset)).items.first { it.link == link }
        return Cleaner(link).clean(item.summaryHtml!!).plainText()
    }

    @Test fun phoronixArticle() {
        val url = "https://www.phoronix.com/news/Steam-Survey-November-2026"
        val result = Extractor.extract(Fixtures.text("phoronix-article.html"), url, summaryOf("phoronix.rss", "utf-8", url))
        assertEquals("Steam On Linux Use Back Above 4% During November 2026", result.title)
        assertEquals("https://www.phoronix.net/image.php?id=2026&image=steam_nov_1_med", result.leadImage)
        val blocks = Cleaner(url).clean(result.content!!, result.title)
        val text = blocks.plainText()
        assertTrue(text, text.startsWith("Steam on Linux during October 2026 was just under 4% after hovering"))
        assertTrue(text.endsWith("up on SteamPowered.com."))
        // No category logo, sidebar, ad slot, comment link or menu.
        for (junk in listOf("VALVE", "Latest Linux News", "freestar", "Add A Comment", "Forums", "Copyright")) assertFalse(junk, text.contains(junk))
        // The <br><br> text became paragraphs; the three charts are pictures.
        val pictures = blocks.filterIsInstance<Block.Picture>()
        assertEquals(3, pictures.size)
        assertEquals("https://www.phoronix.net/image.php?id=2026&image=steam_nov_1_med", pictures[0].url)
        assertEquals("Steam November OS stats", pictures[0].alt)
        assertTrue(blocks.filterIsInstance<Block.Paragraph>().size >= 5)
        assertTrue(text.contains("comes in at…98.7%"))
    }

    @Test fun phoronixArticleWithoutASummary() {
        val url = "https://www.phoronix.com/news/Steam-Survey-November-2026"
        val result = Extractor.extract(Fixtures.text("phoronix-article.html"), url)
        val text = Cleaner(url).clean(result.content!!, result.title).plainText()
        assertTrue(text, text.startsWith("Steam on Linux during October 2026"))
        assertFalse(text.contains("Latest Linux News"))
    }

    /** A real 4PDA page (scripts and styles taken out), in windows-1251: the article sits among
     *  thirty cards of other news, each an <article itemtype=Article> of its own. */
    @Test fun fourPdaArticleInWindows1251() {
        val url = "https://4pda.to/2026/12/01/463899/honor_gotovit_k_vypusku_smartfon_s_peremennoj_diafragmoj/"
        val html = Encodings.decode(Fixtures.bytes("4pda-article.html"), null)
        val result = Extractor.extract(html, url, summaryOf("4pda.rss", "windows-1251", url))
        assertEquals("Honor готовит к выпуску смартфон с переменной диафрагмой", result.title)
        val blocks = Cleaner(url).clean(result.content!!, result.title)
        val text = blocks.plainText()
        assertTrue(text, text.startsWith("Складной Magic V7 должен выйти только в марте 2027 года"))
        assertTrue(text, text.contains("Honor уже тестирует работу камеры с переменной диафрагмой в прототипе Magic V7"))
        assertTrue(text, text.contains("сенсор OmniVision OVB0D размером 1/1,12 дюйма."))
        for (junk in listOf("Самые комментируемые", "АвтоВАЗ", "Xiaomi 18 Fold", "01.12.26", "Автор:", "Honor Magic10 Pro Max", "Новости")) assertFalse(junk, text.contains(junk))
        val picture = blocks.filterIsInstance<Block.Picture>().single()
        assertEquals("https://4pda.to/s/as6yz2tYRwBSXapGz2NDtnkIyrdu0khOELut34.webp", picture.url)
        assertEquals("Honor Magic7 Pro", picture.alt)
        assertEquals(1024 to 576, picture.width to picture.height)
    }

    @Test fun withoutTheSummaryTheBestBlockStillWins() {
        val url = "https://4pda.to/2026/12/01/463899/honor_gotovit_k_vypusku_smartfon_s_peremennoj_diafragmoj/"
        val result = Extractor.extract(Encodings.decode(Fixtures.bytes("4pda-article.html"), null), url)
        val text = Cleaner(url).clean(result.content!!, result.title).plainText()
        assertTrue(text, text.contains("Honor уже тестирует работу камеры"))
        for (junk in listOf("Самые комментируемые", "АвтоВАЗ", "Xiaomi 18 Fold")) assertFalse(junk, text.contains(junk))
    }

    @Test fun genericPageByScoring() {
        val paragraph = "This is a long paragraph of the article, with commas, clauses, and enough words to count as real text for a reader."
        val html = """<html><body>
            <div class="menu"><a href="/1">Home</a> <a href="/2">World</a> <a href="/3">Sport</a></div>
            <div class="x9f"><div class="q1">${"<p>$paragraph</p>".repeat(6)}</div></div>
            <div class="y2"><p><a href="/a">Some related headline that is a link</a></p><p><a href="/b">Another related headline here</a></p></div>
            </body></html>"""
        val result = Extractor.extract(html, "https://news.example.org/story")
        assertNotNull(result.content)
        val blocks = Cleaner("https://news.example.org/story").clean(result.content!!)
        assertEquals(6, blocks.size)
        assertFalse(blocks.plainText().contains("related headline"))
        assertNull(result.nextPage)
    }

    @Test fun phoronixNextPage() {
        val html = """<html><body><article><div class="content">${"<p>Benchmark text, with numbers, and more numbers here.</p>".repeat(8)}</div>
            <div class="foot"><div class="pagination"><a href="/review/gpu-test">1</a> <a href="/review/gpu-test/2">2</a> <a href="/review/gpu-test/2">Next Page</a></div></div></article></body></html>"""
        assertEquals("https://www.phoronix.com/review/gpu-test/2", Extractor.extract(html, "https://www.phoronix.com/review/gpu-test").nextPage)
        assertNull(Extractor.extract(html.replace("Next Page", "").replace(">2<", "><"), "https://www.phoronix.com/review/gpu-test/2").nextPage)
    }
}
