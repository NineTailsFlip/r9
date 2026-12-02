package dev.r9.feed

import dev.r9.text.Typography
import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import org.jsoup.parser.Parser

/** One entry of a feed as it came, before cleaning: [summaryHtml] is the short description,
 *  [contentHtml] the whole article when the feed carries it (`content:encoded`, Atom `content`). */
data class FeedItem(
    val guid: String,
    val link: String?,
    val title: String,
    val author: String?,
    val published: Long?,
    val summaryHtml: String?,
    val contentHtml: String?,
    val imageUrl: String?,
)

data class ParsedFeed(val title: String?, val siteLink: String?, val items: List<FeedItem>)

class NotAFeedException(message: String) : Exception(message)

/** RSS 2.0, RSS 1.0 (RDF) and Atom, read with jsoup's lenient XML parser: feeds in the wild have
 *  bare `&` and HTML entities XML doesn't know, which a strict parser rejects whole. */
object FeedParser {

    fun parse(text: String, feedUrl: String? = null): ParsedFeed {
        val doc = Jsoup.parse(text, feedUrl ?: "", Parser.xmlParser())
        val root = doc.children().firstOrNull { it.normalName() !in setOf("#comment", "?xml") }
            ?: throw NotAFeedException("Empty document")
        return when (local(root)) {
            "rss" -> rss(root, root.firstChildNamed("channel") ?: root, feedUrl)
            "rdf" -> rss(root, root.firstChildNamed("channel") ?: root, feedUrl)
            "feed" -> atom(root, feedUrl)
            "html" -> throw NotAFeedException("This is a web page, not a feed")
            else -> throw NotAFeedException("Not RSS or Atom (<${root.tagName()}>)")
        }
    }

    /** Is [text] a feed at all (and not a web page that might link to one)? */
    fun looksLikeFeed(text: String): Boolean {
        val head = text.take(2048).lowercase()
        return "<rss" in head || "<feed" in head || "<rdf:rdf" in head || "<rdf " in head
    }

    /** The feeds a web page links to (`<link rel="alternate" type="application/rss+xml">`), for
     *  subscribing by a site's address. */
    fun discover(html: String, pageUrl: String): List<Pair<String, String>> {
        val doc: Document = Jsoup.parse(html, pageUrl)
        return doc.select("link[rel~=(?i)alternate][type~=(?i)(rss|atom)\\+xml], link[rel~=(?i)alternate][type~=(?i)application/feed\\+json]")
            .toList().filter { !it.attr("type").contains("json") }
            .mapNotNull { link ->
                val href = link.absUrl("href").takeIf { it.isNotEmpty() } ?: return@mapNotNull null
                href to Typography.line(link.attr("title"))
            }
            .distinctBy { it.first }
    }

    private fun rss(root: Element, channel: Element, feedUrl: String?): ParsedFeed {
        val title = channel.firstChildNamed("title")?.let { textOf(it) }
        val site = linkText(channel)
        // RSS 2.0 keeps items in the channel; RSS 1.0 next to it.
        val items = (channel.childrenNamed("item") + if (channel !== root) root.childrenNamed("item") else emptyList())
            .mapNotNull { rssItem(it, site ?: feedUrl) }
        return ParsedFeed(title?.takeIf { it.isNotEmpty() }, site, items)
    }

    private fun rssItem(item: Element, base: String?): FeedItem? {
        val title = item.firstChildNamed("title")?.let { textOf(it) }.orEmpty()
        val link = linkText(item)
            ?: item.attr("rdf:about").takeIf { it.isNotEmpty() }
            ?: item.firstChildNamed("guid")?.takeIf { it.attr("isPermaLink") != "false" }?.text()?.trim()?.takeIf { it.startsWith("http") }
        val guid = item.firstChildNamed("guid")?.text()?.trim()?.takeIf { it.isNotEmpty() } ?: link ?: title
        if (guid.isEmpty()) return null
        val date = item.firstChildNamed("pubDate", "date", "published", "updated", "issued")?.text()
        val summary = item.firstChildNamed("description", "summary")?.let { htmlOf(it) }
        val content = item.firstChildNamed("encoded", "content")?.let { htmlOf(it) }
        val author = (item.firstChildNamed("creator") ?: item.firstChildNamed("author"))?.text()?.let { Typography.line(it) }?.takeIf { it.isNotEmpty() }
        return FeedItem(
            guid = guid,
            link = link?.let { absolute(it, base) },
            title = title.ifEmpty { plainStart(summary ?: content) },
            author = author,
            published = Dates.parse(date),
            summaryHtml = summary,
            contentHtml = content,
            imageUrl = image(item),
        )
    }

    /** RSS's `<link>` text; an `<atom:link rel="self">` next to it (4PDA has one first) has none. */
    private fun linkText(el: Element): String? =
        el.childrenNamed("link").map { it.text().trim() }.firstOrNull { it.isNotEmpty() }

    private fun atom(feed: Element, feedUrl: String?): ParsedFeed {
        val title = feed.firstChildNamed("title")?.let { textOf(it) }
        val site = alternate(feed)
        val items = feed.childrenNamed("entry").mapNotNull { atomEntry(it, site ?: feedUrl) }
        return ParsedFeed(title?.takeIf { it.isNotEmpty() }, site, items)
    }

    private fun atomEntry(entry: Element, base: String?): FeedItem? {
        val link = alternate(entry)
        val title = entry.firstChildNamed("title")?.let { textOf(it) }.orEmpty()
        val guid = entry.firstChildNamed("id")?.text()?.trim()?.takeIf { it.isNotEmpty() } ?: link ?: title
        if (guid.isEmpty()) return null
        val summary = entry.firstChildNamed("summary")?.let { htmlOf(it) }
        val content = entry.firstChildNamed("content")?.let { htmlOf(it) }
        val author = entry.firstChildNamed("author")?.firstChildNamed("name")?.text()?.let { Typography.line(it) }?.takeIf { it.isNotEmpty() }
        val date = entry.firstChildNamed("published", "issued")?.text() ?: entry.firstChildNamed("updated", "modified")?.text()
        return FeedItem(guid, link?.let { absolute(it, base) }, title.ifEmpty { plainStart(summary ?: content) }, author, Dates.parse(date), summary, content, image(entry))
    }

    private fun alternate(el: Element): String? {
        val links = el.childrenNamed("link")
        val chosen = links.firstOrNull { it.attr("rel").let { r -> r.isEmpty() || r == "alternate" } && it.attr("type").let { t -> t.isEmpty() || "html" in t } }
            ?: links.firstOrNull { it.attr("rel").isEmpty() || it.attr("rel") == "alternate" }
        return chosen?.attr("href")?.trim()?.takeIf { it.isNotEmpty() }
    }

    /** The item's own picture: an image enclosure, `media:content`, `media:thumbnail`. */
    private fun image(item: Element): String? {
        for (child in item.children()) {
            val name = local(child)
            val type = child.attr("type")
            val url = child.attr("url").ifEmpty { child.attr("href") }.trim()
            if (url.isEmpty()) continue
            when {
                name == "enclosure" && type.startsWith("image/") -> return url
                name == "media:content" && (type.startsWith("image/") || child.attr("medium") == "image" || type.isEmpty()) -> return url
                name == "media:thumbnail" -> return url
                name == "link" && child.attr("rel") == "enclosure" && type.startsWith("image/") -> return url
            }
        }
        item.childrenNamed("media:group").firstOrNull()?.let { return image(it) }
        return null
    }

    /** A title: the text of the element, HTML in it (Atom `type="html"`, escaped markup in RSS)
     *  taken out, entities decoded, through [Typography]. */
    private fun textOf(el: Element): String {
        val raw = el.text()
        val plain = if ('<' in raw && '>' in raw) Jsoup.parse(raw).text() else raw
        return Typography.line(plain)
    }

    /** HTML content: CDATA and escaped HTML are text to the XML parser; Atom `type="xhtml"` is
     *  real elements. */
    private fun htmlOf(el: Element): String? {
        val type = el.attr("type").lowercase()
        val html = when {
            // Real elements: Atom xhtml, or HTML a feed put in without escaping it.
            type == "xhtml" || el.children().isNotEmpty() -> el.html()
            type == "text" -> org.jsoup.nodes.Entities.escape(el.wholeText()).replace("\n", "<br>")
            else -> el.wholeText()
        }
        return html.trim().takeIf { it.isNotEmpty() }
    }

    private fun plainStart(html: String?): String {
        if (html.isNullOrEmpty()) return ""
        val text = Typography.line(Jsoup.parse(html).text())
        return if (text.length > 80) text.take(80).substringBeforeLast(' ') + "…" else text
    }

    private fun absolute(url: String, base: String?): String = when {
        url.startsWith("http://") || url.startsWith("https://") -> url
        url.startsWith("//") -> "https:$url"
        base != null -> try {
            java.net.URL(java.net.URL(base), url).toString()
        } catch (_: Exception) {
            url
        }
        else -> url
    }

    /** The name without its namespace prefix: `content:encoded` → `encoded`, `rdf:RDF` → `rdf`.
     *  Media RSS keeps its prefix, so `media:content` is never taken for Atom's `content`. */
    private fun local(el: Element): String {
        val name = el.tagName().lowercase()
        return if (name.startsWith("media:")) name else name.substringAfter(':')
    }

    private fun Element.childrenNamed(name: String): List<Element> = children().toList().filter { local(it) == name }

    private fun Element.firstChildNamed(vararg names: String): Element? {
        for (name in names) children().firstOrNull { local(it) == name.lowercase() }?.let { return it }
        return null
    }
}
