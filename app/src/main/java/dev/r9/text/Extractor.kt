package dev.r9.text

import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element

/** Finds the article in a whole web page, for feeds that carry only a summary — one algorithm
 *  for every site, no rules per site:
 *
 *  1. What's never the article goes: scripts, menus, footers, forms, sidebars.
 *  2. Every run of text scores as reading modes do — by its length and its commas — given to its
 *     parent, half to its grandparent and a third further up; a name like "content" or
 *     "article" raises a block, one like "comment", "related" or "meta" lowers it; links dilute
 *     it.
 *  3. The feed's own summary anchors it: the best block holding the summary's opening words is
 *     the article, so a page full of other news cards can't win by size. Without a summary, or
 *     when the page doesn't contain it, the best block near the heading with the article's title
 *     wins, else the best on the page.
 *  4. Its siblings that score well too (a lead paragraph in a header beside the body) join it. */
object Extractor {

    class Result(
        val title: String?,
        /** The element holding the article's text, or null when nothing looked like one. */
        val content: Element?,
        /** The page's own picture for the article (`og:image`), shown first when the text has none. */
        val leadImage: String?,
        /** The next page of a multi-page article, if any. */
        val nextPage: String?,
    )

    private const val MIN_PARAGRAPH = 25
    private const val MIN_SCORE = 5.0

    private val POSITIVE = Regex("(^|[\\s_-])(article|body|content|entry|main|page|post|text|story|news|lead|anons)([\\s_-]|$)", RegexOption.IGNORE_CASE)
    private val NEGATIVE = Regex(
        "(^|[\\s_-])(comments?|meta|footer|footnote|related|recommend\\w*|sidebar|widget|share|social|promo|ad|ads|banner|" +
            "sponsor\\w*|popular|most|slider|carousel|teaser|cards?|list|menu|nav|tags?|author|byline|subscribe|rating)([\\s_-]|$)",
        RegexOption.IGNORE_CASE,
    )
    private val NEXT_TEXT = Regex("(?iu)^\\s*(next( page)?|следующая( страница)?|далее|weiter|suivant(e)?|»|›|→)\\s*[»›→]?\\s*$")

    private val TEXT_HOLDERS = setOf("p", "pre", "td", "blockquote", "li", "h2", "h3")
    private val INLINE = setOf("span", "a", "b", "strong", "i", "em", "font", "small", "u", "sup", "sub", "mark", "time", "abbr", "q", "cite", "code")

    fun extract(html: String, url: String, summary: String? = null): Result = extract(Jsoup.parse(html, url), url, summary)

    fun extract(doc: Document, url: String, summary: String? = null): Result {
        val title = meta(doc, "og:title") ?: doc.selectFirst("h1")?.text()?.takeIf { it.isNotBlank() } ?: doc.title().takeIf { it.isNotBlank() }
        val lead = meta(doc, "og:image")?.let { absolute(it, url) }
        val next = nextPage(doc, url)

        doc.select("script, style, noscript, template, nav, footer, aside, form, iframe, svg, button, select").remove()
        val body = doc.body() ?: return Result(title, null, lead, next)

        val scores = score(body)
        val anchor = summary?.let { findAnchor(body, it) }
        val top = if (anchor != null) {
            // The best-scoring block that holds the summary; at least the summary's own block.
            (listOf(anchor) + anchor.parents()).filter { it !== body && it.normalName() != "html" && (scores[it] ?: 0.0) > 0 }
                .maxByOrNull { scores.getValue(it) * (1 - linkDensity(it)) }
                ?: anchor.parent()?.takeIf { it !== body }
                ?: anchor
        } else {
            // Near the article's heading first (a page of news cards outscores one article by
            // sheer size), then anywhere.
            val region = titleRegion(body, title)
            best(scores, body) { region != null && (it === region || it.parents().contains(region)) }
                ?: best(scores, body) { true }
        }
        return Result(title, top?.let { withSiblings(it, scores) }, lead, next)
    }

    private fun best(scores: Map<Element, Double>, body: Element, where: (Element) -> Boolean): Element? =
        scores.entries
            .filter { it.key !== body && it.key.normalName() != "html" && where(it.key) }
            .map { (el, s) -> el to s * (1 - linkDensity(el)) }
            .maxByOrNull { it.second }
            ?.takeIf { it.second >= MIN_SCORE }
            ?.first

    /** Two levels above the heading that carries the page's title: where its text should be. */
    private fun titleRegion(body: Element, title: String?): Element? {
        val key = title?.let { normalize(it) }?.takeIf { it.length >= 10 } ?: return null
        val heading = body.select("h1, h2").firstOrNull { normalize(it.text()).let { t -> t == key || (t.length >= 10 && key.startsWith(t)) } } ?: return null
        var region: Element = heading
        repeat(2) { region.parent()?.takeIf { it !== body }?.let { region = it } }
        return region
    }

    /** The scores of the blocks that hold text: each run of text — a paragraph, or text written
     *  straight into a block between `<br>`s — scored by length and commas and handed upwards. */
    private fun score(body: Element): HashMap<Element, Double> {
        val scores = HashMap<Element, Double>()
        fun give(el: Element, points: Double) {
            var current: Element? = el
            var level = 0
            while (current != null && level < 3) {
                scores[current] = (scores[current] ?: initial(current)) + points / (level + 1)
                current = current.parent()
                level++
            }
        }
        for (el in body.getAllElements()) {
            val name = el.normalName()
            if (name in TEXT_HOLDERS) {
                val text = el.text()
                if (text.length >= MIN_PARAGRAPH) el.parent()?.let { give(it, points(text)) }
            } else if (name == "div" || name == "section" || name == "article") {
                val own = el.textNodes().joinToString(" ") { it.text() }.trim()
                if (own.length >= MIN_PARAGRAPH) give(el, points(own))
            }
        }
        return scores
    }

    private fun points(text: String): Double = 1.0 + text.count { it == ',' } + minOf(text.length / 100.0, 3.0)

    /** A block's starting score from its name: an "article-body" starts ahead, a "comments" or
     *  "related-news" behind. */
    private fun initial(el: Element): Double {
        val names = el.className() + " " + el.id()
        var score = 0.0
        if (POSITIVE.containsMatchIn(names)) score += 10
        if (NEGATIVE.containsMatchIn(names)) score -= 15
        if (el.normalName() == "article" || el.attr("itemtype").endsWith("Article")) score += 5
        return score
    }

    /** The first block whose own text holds the summary's opening words. */
    private fun findAnchor(body: Element, summary: String): Element? {
        val key = normalize(summary).split(' ').filter { it.isNotEmpty() }.take(8).joinToString(" ")
        if (key.length < 20) return null
        for (el in body.getAllElements()) {
            if (el === body || el.normalName() in INLINE) continue
            // A block made only of other blocks is tested through them, not as a whole.
            if (el.textNodes().none { it.text().isNotBlank() } && el.children().any { it.normalName() !in INLINE && it.normalName() != "br" }) continue
            if (normalize(el.text()).contains(key)) return el
        }
        return null
    }

    /** [top] with its siblings that are article too: a lead in a header beside the body, the
     *  body split into parts. Others (cards of other news) stay out. */
    private fun withSiblings(top: Element, scores: Map<Element, Double>): Element {
        val parent = top.parent() ?: return top
        val threshold = maxOf(10.0, (scores[top] ?: 0.0) * 0.2)
        val siblings = parent.children().filter { s ->
            s === top || ((scores[s] ?: 0.0) >= threshold && linkDensity(s) < 0.25 && !NEGATIVE.containsMatchIn(s.className() + " " + s.id()))
        }
        if (siblings.size == 1) return top
        val wrapper = Element("div")
        for (s in siblings) wrapper.appendChild(s.clone())
        return wrapper
    }

    /** `rel="next"`, else a pager's "Next", else the number after the current page's. */
    private fun nextPage(doc: Document, url: String): String? {
        fun ok(href: String?) = href?.takeIf { it.isNotEmpty() && it != url }
        ok(doc.selectFirst("link[rel=next], a[rel=next]")?.absUrl("href"))?.let { return it }
        val pager = doc.select("[class*=pagination] a[href], [class*=pager] a[href], [class*=page-numbers] a[href], .nav-links a[href]")
        ok(pager.firstOrNull { NEXT_TEXT.matches(it.text()) }?.absUrl("href"))?.let { return it }
        val current = Regex("/(\\d+)/?$").find(url.substringBefore('?'))?.groupValues?.get(1)?.toIntOrNull() ?: 1
        return ok(pager.firstOrNull { it.text().trim().toIntOrNull() == current + 1 }?.absUrl("href"))
    }

    private fun linkDensity(el: Element): Double {
        val all = el.text().length
        if (all == 0) return 1.0
        val linked = el.select("a").sumOf { it.text().length }
        return linked.toDouble() / all
    }

    private fun normalize(text: String): String =
        Typography.line(text).lowercase().replace(Regex("[^\\p{L}\\p{N}]+"), " ").trim()

    private fun meta(doc: Document, property: String): String? =
        (doc.selectFirst("meta[property=$property]") ?: doc.selectFirst("meta[name=$property]"))
            ?.attr("content")?.trim()?.takeIf { it.isNotEmpty() }

    fun hostOf(url: String): String =
        url.substringAfter("://", url).substringBefore('/').substringBefore(':').substringAfter('@').lowercase().removePrefix("www.")

    private fun absolute(url: String, base: String): String? = when {
        url.startsWith("http://") || url.startsWith("https://") -> url
        url.startsWith("//") -> "https:$url"
        else -> try {
            java.net.URL(java.net.URL(base), url).toString()
        } catch (_: Exception) {
            null
        }
    }
}
