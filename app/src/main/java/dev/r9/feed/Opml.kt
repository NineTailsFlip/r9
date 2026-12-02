package dev.r9.feed

import dev.r9.text.Typography
import org.jsoup.Jsoup
import org.jsoup.nodes.Element
import org.jsoup.nodes.Entities
import org.jsoup.parser.Parser

/** OPML, the file every feed reader imports and exports subscriptions as. Folders become R9's
 *  groups. */
object Opml {

    data class Entry(val title: String, val url: String, val group: String)

    fun parse(text: String): List<Entry> {
        val doc = Jsoup.parse(text, "", Parser.xmlParser())
        val body = doc.getElementsByTag("body").firstOrNull() ?: doc
        val out = mutableListOf<Entry>()
        fun walk(el: Element, group: String?) {
            for (child in el.children()) {
                if (!child.tagName().equals("outline", true)) continue
                val url = child.attr("xmlUrl").ifEmpty { child.attr("xmlurl") }.trim()
                val title = Typography.line(child.attr("title").ifEmpty { child.attr("text") })
                if (url.isNotEmpty()) {
                    out += Entry(title.ifEmpty { url }, url, group ?: Channels.MINE)
                } else {
                    walk(child, title.ifEmpty { group })
                }
            }
        }
        walk(body, null)
        return out.distinctBy { it.url }
    }

    fun write(channels: List<Channel>): String = buildString {
        append("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n")
        append("<opml version=\"2.0\" xmlns:r9=\"https://github.com/NineTailsFlip/r9\">\n")
        append("  <head><title>R9 channels</title></head>\n")
        append("  <body>\n")
        for ((group, members) in channels.groupBy { it.group }) {
            append("    <outline text=\"").append(attr(group)).append("\" title=\"").append(attr(group)).append("\">\n")
            for (c in members) {
                append("      <outline type=\"rss\" text=\"").append(attr(c.title)).append("\" title=\"").append(attr(c.title))
                append("\" xmlUrl=\"").append(attr(c.url)).append("\"")
                if (!c.enabled) append(" r9:off=\"true\"")
                append("/>\n")
            }
            append("    </outline>\n")
        }
        append("  </body>\n")
        append("</opml>\n")
    }

    /** Which of the [parse]d entries were off when R9 exported them. */
    fun offUrls(text: String): Set<String> {
        val doc = Jsoup.parse(text, "", Parser.xmlParser())
        return doc.getElementsByAttributeValue("r9:off", "true").map { it.attr("xmlUrl") }.toSet()
    }

    /** Adds what's new in [entries] to [current]; a built-in channel's feed switches it on. */
    fun merge(current: List<Channel>, entries: List<Entry>, off: Set<String> = emptySet()): Pair<List<Channel>, Int> {
        val out = current.toMutableList()
        var added = 0
        for (e in entries) {
            val index = out.indexOfFirst { Channels.sameUrl(it.url, e.url) }
            val enabled = e.url !in off
            if (index >= 0) {
                if (enabled && !out[index].enabled) out[index] = out[index].copy(enabled = true)
                continue
            }
            out += Channel(Channels.idFor(e.url), e.title, e.url, e.group, enabled = enabled)
            added++
        }
        return out to added
    }

    private fun attr(s: String): String = Entities.escape(s).replace("\"", "&quot;")
}
