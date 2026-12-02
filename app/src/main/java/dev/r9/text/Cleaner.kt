package dev.r9.text

import org.jsoup.Jsoup
import org.jsoup.nodes.Element
import org.jsoup.nodes.Node
import org.jsoup.nodes.TextNode

/** Turns an article's HTML — a feed's `content:encoded`, or the part of a page [Extractor] found
 *  — into [Block]s that read cleanly on a 240-pixel-wide screen: no scripts, ads, share buttons,
 *  "read more" links or tracking pixels; paragraphs made of `<br><br>` split properly; text
 *  passed through [Typography]; pictures kept with their size and alt text; tables, lists and
 *  code kept as such for the reader to lay out.
 *
 *  [baseUrl] resolves relative and protocol-relative links (Phoronix's `//www.phoronix.net/…`). */
class Cleaner(private val baseUrl: String?) {

    fun clean(html: String, title: String? = null): List<Block> {
        val body = Jsoup.parseBodyFragment(html, baseUrl ?: "").body()
        return clean(body, title)
    }

    fun clean(root: Element, title: String? = null): List<Block> {
        val copy = root.clone()
        removeJunk(copy)
        val sink = Sink()
        children(copy, sink)
        sink.flush()
        return tidy(sink.blocks, title?.let { normalizeForCompare(it) })
    }

    // --- Junk ---

    private fun removeJunk(root: Element) {
        root.select(JUNK_TAGS).remove()
        // Comments, ads and share bars by their class or id; never the root itself.
        for (el in root.select("[class], [id]").toList()) {
            if (el === root || el.parent() == null) continue
            val names = (el.className() + " " + el.id()).lowercase()
            if (JUNK_NAMES.containsMatchIn(names) && !KEEP_NAMES.containsMatchIn(names)) el.remove()
        }
        for (el in root.select("[style]").toList()) {
            val style = el.attr("style").lowercase().replace(" ", "")
            if ("display:none" in style || "visibility:hidden" in style) el.remove()
        }
        root.select("[hidden], [aria-hidden=true]:not(img)").remove()
        // A header holding the title repeats what the reader already shows above the text.
        root.select("header:has(h1)").remove()
    }

    // --- Walking the tree ---

    /** Collects inlines into the paragraph being built and blocks into [blocks]. */
    private inner class Sink {
        val blocks = mutableListOf<Block>()
        private val inlines = mutableListOf<Inline>()

        fun inline(inline: Inline) {
            inlines += inline
        }

        fun block(block: Block) {
            flush()
            blocks += block
        }

        /** Ends the paragraph being built. Two or more line breaks in a row inside it split it into
         *  separate paragraphs, as Phoronix and many feeds write paragraphs. */
        fun flush() {
            if (inlines.isEmpty()) return
            val parts = mutableListOf<MutableList<Inline>>(mutableListOf())
            var breaks = 0
            for (inline in inlines) {
                if (inline == Inline.Break) {
                    breaks++
                    continue
                }
                if (inline is Inline.Text && inline.text.isBlank() && breaks > 0) continue
                if (breaks >= 2) parts.add(mutableListOf()) else if (breaks == 1) parts.last() += Inline.Break
                breaks = 0
                parts.last() += inline
            }
            inlines.clear()
            for (part in parts) {
                val normalized = normalizeSpaces(part)
                if (normalized.plainText().isNotBlank()) blocks += Block.Paragraph(normalized)
            }
        }
    }

    private fun children(element: Element, sink: Sink) {
        for (child in element.childNodes()) node(child, sink)
    }

    private fun node(node: Node, sink: Sink) {
        when (node) {
            is TextNode -> {
                val text = node.wholeText
                if (text.isNotEmpty()) sink.inline(Inline.Text(text))
            }
            is Element -> element(node, sink)
        }
    }

    private fun element(el: Element, sink: Sink) {
        when (val tag = el.normalName()) {
            "br" -> sink.inline(Inline.Break)
            "img" -> picture(el)?.let { sink.block(it) } ?: emojiAlt(el)?.let { sink.inline(Inline.Text(it)) }
            "picture" -> el.selectFirst("img")?.let { element(it, sink) }
            "hr" -> sink.block(Block.Rule)
            "h1", "h2", "h3", "h4", "h5", "h6" -> {
                val inlines = normalizeSpaces(inlinesOf(el))
                if (inlines.plainText().isNotBlank()) sink.block(Block.Heading(tag[1].digitToInt(), inlines))
                else children(el, sink)
            }
            "blockquote" -> {
                val inner = Sink()
                children(el, inner)
                inner.flush()
                if (inner.blocks.isNotEmpty()) sink.block(Block.Quote(inner.blocks))
            }
            "ul", "ol" -> list(el, sink)
            "pre" -> {
                val code = preText(el).trimEnd().trimStart('\n')
                if (code.isNotBlank()) sink.block(Block.Code(code))
            }
            "table" -> table(el, sink)
            "figure" -> {
                sink.flush()
                for (child in el.childNodes()) {
                    if (child is Element && child.normalName() == "figcaption") {
                        val caption = normalizeSpaces(inlinesOf(child))
                        if (caption.plainText().isNotBlank()) sink.block(Block.Paragraph(caption, Block.Paragraph.Kind.CAPTION))
                    } else {
                        node(child, sink)
                    }
                }
                sink.flush()
            }
            "figcaption" -> {
                val caption = normalizeSpaces(inlinesOf(el))
                if (caption.plainText().isNotBlank()) sink.block(Block.Paragraph(caption, Block.Paragraph.Kind.CAPTION))
            }
            "iframe", "video", "audio" -> media(el)?.let { sink.block(it) }
            else -> {
                if (tag in BLOCK_TAGS) {
                    sink.flush()
                    children(el, sink)
                    sink.flush()
                } else if (hasBlockInside(el)) {
                    // An inline element wrapping blocks (a link around a whole card, a span
                    // around paragraphs): its blocks matter more than its style.
                    children(el, sink)
                } else {
                    for (inline in inline(el)) sink.inline(inline)
                }
            }
        }
    }

    private fun hasBlockInside(el: Element): Boolean =
        el.getAllElements().any { it !== el && (it.normalName() in BLOCK_TAGS || it.normalName() in STANDALONE_TAGS) && !(it.normalName() == "img" && isTinyOrTracking(it)) }

    /** [el] as inlines, for an element with no blocks in it. */
    private fun inline(el: Element): List<Inline> {
        val children = inlinesOf(el)
        if (children.isEmpty()) return emptyList()
        return when (el.normalName()) {
            "b", "strong" -> listOf(Inline.Styled(Style.BOLD, children))
            "i", "em", "cite", "dfn", "var" -> listOf(Inline.Styled(Style.ITALIC, children))
            "code", "kbd", "samp", "tt" -> listOf(Inline.Styled(Style.CODE, children.map { if (it is Inline.Text) Inline.Text(it.text) else it }))
            "s", "strike", "del" -> listOf(Inline.Styled(Style.STRIKE, children))
            "sup" -> listOf(Inline.Styled(Style.SUP, children))
            "sub" -> listOf(Inline.Styled(Style.SUB, children))
            "q" -> listOf(Inline.Text("“")) + children + Inline.Text("”")
            "a" -> {
                val url = linkUrl(el)
                if (url == null || JUNK_LINK_TEXT.matches(children.plainText().trim())) {
                    if (url != null) emptyList() else children
                } else {
                    listOf(Inline.Link(url, children))
                }
            }
            else -> children
        }
    }

    private fun inlinesOf(el: Element): List<Inline> {
        val out = mutableListOf<Inline>()
        for (child in el.childNodes()) {
            when (child) {
                is TextNode -> child.wholeText.takeIf { it.isNotEmpty() }?.let { out += Inline.Text(it) }
                is Element -> when (child.normalName()) {
                    "br" -> out += Inline.Break
                    "img" -> emojiAlt(child)?.let { out += Inline.Text(it) }
                    else -> if (child.normalName() in BLOCK_TAGS) {
                        // A block inside a heading or a caption: kept as text on its own line.
                        out += Inline.Break
                        out += inlinesOf(child)
                    } else {
                        out += inline(child)
                    }
                }
            }
        }
        return out
    }

    private fun list(el: Element, sink: Sink) {
        val items = mutableListOf<List<Block>>()
        for (li in el.children()) {
            if (li.normalName() != "li") continue
            val inner = Sink()
            children(li, inner)
            inner.flush()
            if (inner.blocks.isNotEmpty()) items += inner.blocks
        }
        if (items.isEmpty()) return
        val start = el.attr("start").toIntOrNull() ?: 1
        sink.block(Block.ListBlock(el.normalName() == "ol", start, items))
    }

    /** A data table becomes a [Block.Table]. A layout table (one holding paragraphs, pictures or
     *  other tables, as old sites and newsletters use) is just walked through. */
    private fun table(el: Element, sink: Sink) {
        val layout = el.select("td p, td div, td img, td table, td ul, td h1, td h2, td h3, th img").isNotEmpty()
        val rows = el.select("tr").toList().filter { it.closest("table") === el }
        if (layout || rows.isEmpty()) {
            sink.flush()
            for (row in rows) for (cell in row.children()) {
                children(cell, sink)
                sink.flush()
            }
            if (rows.isEmpty()) children(el, sink)
            return
        }
        val cells = rows.map { row ->
            row.children().toList().filter { it.normalName() == "td" || it.normalName() == "th" }.map { Typography.line(it.text()) }
        }.filter { r -> r.any { it.isNotEmpty() } }
        if (cells.isEmpty()) return
        val header = el.selectFirst("thead") != null || rows.first().children().all { it.normalName() == "th" }
        if (cells.size == 1 && cells[0].size == 1) {
            sink.block(Block.Paragraph(listOf(Inline.Text(cells[0][0]))))
            return
        }
        sink.block(Block.Table(cells, header))
    }

    private fun preText(el: Element): String = buildString {
        fun walk(node: Node) {
            when (node) {
                is TextNode -> append(node.wholeText)
                is Element -> if (node.normalName() == "br") append('\n') else node.childNodes().forEach(::walk)
            }
        }
        el.childNodes().forEach(::walk)
    }.replace("\r\n", "\n").replace('\t', ' ').replace("\u00A0", " ")

    // --- Pictures and media ---

    private fun picture(img: Element): Block.Picture? {
        if (isTinyOrTracking(img)) return null
        val url = imageUrl(img) ?: return null
        val alt = Typography.line(img.attr("alt").ifEmpty { img.attr("title") })
        val parentLink = img.closest("a")?.let { linkUrl(it) }?.let(::fullImageUrl)
        return Block.Picture(url, alt, dimension(img, "width"), dimension(img, "height"), parentLink)
    }

    /** A small inline picture standing for a character (emoji, smileys): its alt text. */
    private fun emojiAlt(img: Element): String? {
        val alt = img.attr("alt").trim()
        val small = dimension(img, "width") in 1..32 || img.hasClass("emoji") || img.hasClass("wp-smiley")
        return if (small && alt.isNotEmpty() && alt.length <= 8) alt else null
    }

    private fun isTinyOrTracking(img: Element): Boolean {
        val w = dimension(img, "width")
        val h = dimension(img, "height")
        if ((w in 1..2) || (h in 1..2)) return true
        if ((w in 1..32 && h in 1..32) || img.hasClass("emoji") || img.hasClass("wp-smiley")) return true
        val src = img.attr("src").lowercase()
        return TRACKING_IMAGE.containsMatchIn(src)
    }

    private fun imageUrl(img: Element): String? {
        val srcset = img.attr("srcset").ifEmpty { img.attr("data-srcset") }
        val fromSet = if (srcset.isNotEmpty()) pickFromSrcset(srcset) else null
        val raw = listOf("data-src", "data-lazy-src", "data-original", "data-full-src", "src")
            .map { img.attr(it).trim() }
            .firstOrNull { it.isNotEmpty() && !it.startsWith("data:") }
            ?: fromSet
            ?: return null
        return absolute(fromSet ?: raw)
    }

    /** The smallest candidate at least [PREFERRED_WIDTH] wide, else the widest: enough for a
     *  240–480 pixel screen and a zoom, without downloading a 4K original. */
    private fun pickFromSrcset(srcset: String): String? {
        val candidates = srcset.split(',').mapNotNull { part ->
            val bits = part.trim().split(Regex("\\s+"))
            val url = bits.getOrNull(0)?.takeIf { it.isNotEmpty() && !it.startsWith("data:") } ?: return@mapNotNull null
            val width = bits.getOrNull(1)?.let { d -> if (d.endsWith("w")) d.dropLast(1).toIntOrNull() else d.dropLast(1).toFloatOrNull()?.let { (it * 400).toInt() } } ?: 0
            url to width
        }
        if (candidates.isEmpty()) return null
        return (candidates.filter { it.second >= PREFERRED_WIDTH }.minByOrNull { it.second } ?: candidates.maxByOrNull { it.second })?.first
    }

    private fun media(el: Element): Block? {
        val src = el.attr("src").ifEmpty { el.selectFirst("source")?.attr("src").orEmpty() }
        val url = absolute(src) ?: return null
        val label = when {
            "youtube" in url || "youtu.be" in url -> "▶ Video on YouTube"
            "vimeo" in url -> "▶ Video on Vimeo"
            "rutube" in url -> "▶ Video on Rutube"
            "vk.com/video" in url || "vkvideo" in url -> "▶ Video on VK"
            el.normalName() == "audio" -> "♪ Audio"
            el.normalName() == "video" -> "▶ Video"
            else -> return null
        }
        val watch = if ("youtube" in url) url.replace("/embed/", "/watch?v=").substringBefore('&') else url
        return Block.Paragraph(listOf(Inline.Link(watch, listOf(Inline.Text(label)))))
    }

    private fun dimension(el: Element, name: String): Int =
        el.attr(name).trim().removeSuffix("px").toIntOrNull() ?: 0

    private fun linkUrl(a: Element): String? {
        val href = a.attr("href").trim()
        if (href.isEmpty() || href.startsWith("#") || href.startsWith("javascript:", true) || href.startsWith("mailto:", true)) return null
        return absolute(href)
    }

    private fun absolute(url: String): String? {
        if (url.isEmpty()) return null
        if (url.startsWith("http://") || url.startsWith("https://")) return url
        if (url.startsWith("//")) return "https:$url"
        val base = baseUrl ?: return null
        return try {
            java.net.URL(java.net.URL(base), url).toString()
        } catch (_: Exception) {
            null
        }
    }

    // --- Tidying ---

    private fun tidy(blocks: List<Block>, title: String?): List<Block> {
        val out = mutableListOf<Block>()
        for (block in blocks) {
            when (block) {
                is Block.Paragraph -> {
                    val text = block.inlines.plainText().trim()
                    if (JUNK_PARAGRAPH.matches(text)) continue
                    if (out.isEmpty() && title != null && normalizeForCompare(text) == title) continue
                    if (isLinkList(block) && RELATED.containsMatchIn(text)) continue
                }
                is Block.Heading -> {
                    if (title != null && normalizeForCompare(block.inlines.plainText()) == title) continue
                    if (RELATED_HEADING.matches(block.inlines.plainText().trim())) continue
                }
                is Block.Picture -> {
                    // The same picture twice in a row (a thumbnail, then the full one).
                    val previous = out.lastOrNull() as? Block.Picture
                    if (previous != null && (previous.url == block.url || previous.link == block.url)) continue
                }
                else -> {}
            }
            out += block
        }
        // Trailing rules and a "related" heading left with nothing under it.
        while (out.lastOrNull() == Block.Rule || out.lastOrNull() is Block.Heading) out.removeAt(out.size - 1)
        while (out.firstOrNull() == Block.Rule) out.removeAt(0)
        return out
    }

    private fun isLinkList(p: Block.Paragraph): Boolean {
        val all = p.inlines.plainText().trim().length
        if (all == 0) return false
        val linked = p.inlines.filterIsInstance<Inline.Link>().sumOf { it.children.plainText().length }
        return linked * 10 >= all * 6
    }

    companion object {
        const val PREFERRED_WIDTH = 480

        private const val JUNK_TAGS = "script, style, noscript, template, form, button, input, select, textarea, " +
            "svg, canvas, nav, aside, footer, object, embed, link, meta, map, dialog, ins"

        private val BLOCK_TAGS = setOf(
            "p", "div", "section", "article", "main", "header", "center", "address", "dl", "dt", "dd",
            "h1", "h2", "h3", "h4", "h5", "h6", "ul", "ol", "li", "blockquote", "pre", "table", "thead",
            "tbody", "tfoot", "tr", "td", "th", "figure", "figcaption", "hr", "details", "summary",
        )
        private val STANDALONE_TAGS = setOf("img", "picture", "iframe", "video", "audio")

        private val JUNK_NAMES = Regex(
            "(^|[\\s_-])(share|sharing|social|socials|related|recommend\\w*|advert\\w*|ads?|adv|adfox|banner|promo|" +
                "subscribe|subscription|newsletter|comments?|disqus|sidebar|breadcrumbs?|rating|cookie\\w*|popup|modal|" +
                "outbrain|taboola|freestar|leaderboard|sponsor\\w*|yandex_rtb|reklama|paywall|signup|read-?more|" +
                "more-news|also-read|see-also|widget|toolbar|print-only|sr-only|visually-hidden|byline|author-box|tags)([\\s_-]|$)",
        )
        // A wrapper named "article-tags-and-body" or "has-ads-but-content" must not take the text
        // with it.
        private val KEEP_NAMES = Regex("(^|[\\s_-])(content|article-?body|entry-content|post-content|articlebody|text)([\\s_-]|$)")

        private val TRACKING_IMAGE = Regex("feedburner|/pixel|pixel\\.|doubleclick|mc\\.yandex|counter|/stat/|tracking|beacon|/ads?/|analytics|gravatar\\.com/avatar|/assets/categories/")

        private val JUNK_LINK_TEXT = Regex(
            "(?iu)(read more|read the full (article|story)|continue reading|full story|подробнее|читать (далее|дальше|полностью)|" +
                "(?:читать|смотреть) на сайте|share|поделиться|add a comment|комментировать|комментарии)\\s*[.…»>→]*",
        )
        private val JUNK_PARAGRAPH = Regex(
            "(?isu)(read more|continue reading|подробнее|читать (далее|дальше|полностью)|share( this)?|поделиться|" +
                "add a comment|комментарии|the post .{1,200} appeared first on .{1,200}|" +
                "(?:этот|данный) материал .{0,40}(?:впервые )?опубликован .{0,120}|" +
                "(?:реклама|advertisement|anzeige|publicité)|загрузка\\.\\.\\.|loading\\.\\.\\.)[.…:!]*",
        )
        private val RELATED = Regex("(?iu)(читайте также|см\\. также|по теме|related|see also|more from|lesen sie auch|à lire aussi|mehr zum thema)")
        private val RELATED_HEADING = Regex("(?iu)(читайте также|см\\. также|по теме|related( articles| stories)?|see also|more (from|news|stories).{0,40}|lesen sie auch|à lire aussi|mehr zum thema|recommended)[:.]?")

        fun normalizeForCompare(text: String): String =
            Typography.line(text).lowercase().replace(Regex("[^\\p{L}\\p{N}]+"), " ").trim()

        /** Collapses whitespace across the boundaries of [inlines] (and fixes each text run with
         *  [Typography]): no space at the start, at the end or around a line break, never two in a
         *  row; drops styles and links left empty. */
        fun normalizeSpaces(inlines: List<Inline>): List<Inline> {
            var lastWasSpace = true
            fun pass(list: List<Inline>): List<Inline> {
                val out = mutableListOf<Inline>()
                for (inline in list) {
                    when (inline) {
                        is Inline.Text -> {
                            var t = Typography.fix(inline.text.replace('\n', ' ').replace('\r', ' ').replace('\t', ' '))
                            if (lastWasSpace) t = t.trimStart(' ')
                            if (t.isEmpty()) continue
                            lastWasSpace = t.endsWith(' ')
                            val previous = out.lastOrNull()
                            if (previous is Inline.Text) out[out.size - 1] = Inline.Text(previous.text + t) else out += Inline.Text(t)
                        }
                        is Inline.Styled -> {
                            val children = pass(inline.children)
                            if (children.plainText().isNotEmpty()) out += Inline.Styled(inline.style, children)
                        }
                        is Inline.Link -> {
                            val children = pass(inline.children)
                            if (children.plainText().isNotBlank()) out += Inline.Link(inline.url, children)
                        }
                        Inline.Break -> {
                            trimEnd(out)
                            out += Inline.Break
                            lastWasSpace = true
                        }
                    }
                }
                return out
            }
            val result = pass(inlines).toMutableList()
            trimEnd(result)
            while (result.firstOrNull() == Inline.Break) result.removeAt(0)
            while (result.lastOrNull() == Inline.Break) {
                result.removeAt(result.size - 1)
                trimEnd(result)
            }
            return result
        }

        private fun trimEnd(list: MutableList<Inline>) {
            while (true) {
                val last = list.lastOrNull() ?: return
                when (last) {
                    is Inline.Text -> {
                        val t = last.text.trimEnd(' ')
                        if (t.isEmpty()) list.removeAt(list.size - 1) else {
                            list[list.size - 1] = Inline.Text(t)
                            return
                        }
                    }
                    is Inline.Styled -> {
                        val children = last.children.toMutableList()
                        trimEnd(children)
                        if (children.isEmpty()) list.removeAt(list.size - 1) else {
                            list[list.size - 1] = Inline.Styled(last.style, children)
                            return
                        }
                    }
                    is Inline.Link -> {
                        val children = last.children.toMutableList()
                        trimEnd(children)
                        if (children.isEmpty()) list.removeAt(list.size - 1) else {
                            list[list.size - 1] = Inline.Link(last.url, children)
                            return
                        }
                    }
                    Inline.Break -> return
                }
            }
        }

        /** The bigger picture a link around a picture points to, if it is one: an image file, or
         *  Phoronix's image viewer page, whose image is at phoronix.net. */
        fun fullImageUrl(url: String): String? {
            if ("phoronix.com/image-viewer.php" in url) return url.replace(Regex("https?://(www\\.)?phoronix\\.com/image-viewer\\.php"), "https://www.phoronix.net/image.php")
            val path = url.substringBefore('?').lowercase()
            val image = path.endsWith(".jpg") || path.endsWith(".jpeg") || path.endsWith(".png") || path.endsWith(".webp") || path.endsWith(".gif")
            return if (image) url else null
        }
    }
}
