package dev.r9.text

import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element

/** Finds the article in a whole web page, for feeds that carry only a summary (Phoronix, 4PDA and
 *  most news sites): first by the site's own markup (known sites, then the usual names for an
 *  article's body), else by scoring the page's blocks the way reading modes do — where the long
 *  paragraphs with commas and few links are. */
object Extractor {

    class Result(
        val title: String?,
        /** The element holding the article's text, or null when nothing looked like one. */
        val content: Element?,
        /** The page's own picture for the article (`og:image`), shown first when the text has none. */
        val leadImage: String?,
        /** The next page of a multi-page article (Phoronix reviews), if any. */
        val nextPage: String?,
    )

    /** Known sites: the element holding the article, and what in it isn't the article. */
    private class SiteRule(val host: String, val content: List<String>, val remove: String = "", val next: String? = null)

    private val SITES = listOf(
        SiteRule(
            "phoronix.com",
            listOf("article .content", "#main .content", ".content"),
            remove = "img[src*=/assets/categories/], div[style*=float]:has(img[src*=/assets/categories/])",
            next = ".pagination a:matchesOwn((?i)next page), .pagination a[href]:matchesOwn(^\\d+$)",
        ),
        SiteRule(
            "4pda.to",
            listOf("[itemprop=articleBody]", ".content-box", "article .content", "article"),
            remove = ".materials-box, .article-footer, .article-tags, .slider-holder, .rating, .post-meta",
        ),
        SiteRule("4pda.ru", listOf("[itemprop=articleBody]", ".content-box", "article")),
        SiteRule("lenta.ru", listOf(".topic-body__content", ".topic-page__container")),
        SiteRule("ria.ru", listOf(".article__body", ".layout-article__main")),
        SiteRule("tass.ru", listOf("[class*=NewsBody], .text-content, article")),
        SiteRule("interfax.ru", listOf("article[itemprop=articleBody]", "[itemprop=articleBody]")),
        SiteRule("kommersant.ru", listOf(".doc__body, .article_text_wrapper")),
        SiteRule("bbc.co.uk", listOf("article", "main")),
        SiteRule("bbc.com", listOf("article", "main")),
        SiteRule("spiegel.de", listOf("[data-area=body]", "article")),
        SiteRule("tagesschau.de", listOf("article.container", "article", "main")),
    )

    private val GENERIC = listOf(
        "[itemprop=articleBody]",
        "article .entry-content", ".entry-content",
        "article .post-content", ".post-content",
        ".article-body", ".article__body", ".article-content", ".article__content", ".article__text", ".article-text",
        ".story-body", ".story-content", ".news-text", ".news-body", ".text-content", ".post-body", ".content-body",
        "article", "main", "[role=main]",
    )

    private const val MIN_TEXT = 200

    fun extract(html: String, url: String): Result {
        val doc = Jsoup.parse(html, url)
        return extract(doc, url)
    }

    fun extract(doc: Document, url: String): Result {
        val title = meta(doc, "og:title") ?: doc.selectFirst("h1")?.text()?.takeIf { it.isNotBlank() } ?: doc.title().takeIf { it.isNotBlank() }
        val lead = meta(doc, "og:image")?.let { absolute(it, url) }
        val host = hostOf(url)
        val site = SITES.firstOrNull { host == it.host || host.endsWith("." + it.host) }
        var next: String? = null
        if (site?.next != null) {
            next = doc.select(site.next).firstOrNull { a ->
                val href = a.absUrl("href")
                href.isNotEmpty() && href != url && (a.text().contains("next", true) || isNextNumber(a, url))
            }?.absUrl("href")
        }
        if (next == null) next = doc.selectFirst("link[rel=next], a[rel=next]")?.absUrl("href")?.takeIf { it.isNotEmpty() && it != url }

        doc.select("script, style, noscript, template, nav, footer, form, iframe[src*=ads]").remove()
        if (site != null && site.remove.isNotEmpty()) doc.select(site.remove).remove()

        val candidates = (site?.content.orEmpty() + GENERIC)
        for (selector in candidates) {
            val found = doc.select(selector).toList().filter { textLength(it) >= MIN_TEXT }
            if (found.isNotEmpty()) return Result(title, found.maxByOrNull { textLength(it) }, lead, next)
        }
        return Result(title, score(doc), lead, next)
    }

    private fun isNextNumber(a: Element, url: String): Boolean {
        val n = a.text().trim().toIntOrNull() ?: return false
        val current = Regex("/(\\d+)/?$").find(url.substringBefore('?'))?.groupValues?.get(1)?.toIntOrNull() ?: 1
        return n == current + 1
    }

    /** The block with the most "article-like" text: each paragraph scores by its length and its
     *  commas, given fully to its parent and half to its grandparent; links dilute a score. */
    private fun score(doc: Document): Element? {
        val scores = HashMap<Element, Double>()
        for (p in doc.select("p, pre, td, blockquote, li")) {
            val text = p.text()
            if (text.length < 25) continue
            val points = 1.0 + text.count { it == ',' } + minOf(text.length / 100.0, 3.0)
            val parent = p.parent() ?: continue
            scores[parent] = (scores[parent] ?: 0.0) + points
            parent.parent()?.let { scores[it] = (scores[it] ?: 0.0) + points / 2 }
        }
        // Text straight in a div with <br>s (no <p>), as old sites write it.
        for (div in doc.select("div")) {
            val own = div.ownText()
            if (own.length >= 200) scores[div] = (scores[div] ?: 0.0) + own.count { it == ',' } + own.length / 100.0
        }
        return scores.entries
            .map { (el, s) -> el to s * (1 - linkDensity(el)) }
            .maxByOrNull { it.second }
            ?.takeIf { it.second >= 5 }
            ?.first
    }

    private fun linkDensity(el: Element): Double {
        val all = el.text().length
        if (all == 0) return 1.0
        val linked = el.select("a").sumOf { it.text().length }
        return linked.toDouble() / all
    }

    private fun textLength(el: Element): Int = el.text().length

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
