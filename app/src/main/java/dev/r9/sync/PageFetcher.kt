package dev.r9.sync

import android.content.Context
import dev.r9.feed.Channel
import dev.r9.feed.FullText
import dev.r9.net.Http
import dev.r9.store.Article
import dev.r9.store.Articles
import dev.r9.text.Block
import dev.r9.text.Cleaner
import dev.r9.text.Encodings
import dev.r9.text.Extractor
import dev.r9.text.textLength

/** Downloads an article's own page and keeps the part [Extractor] finds — anchored on the
 *  feed's summary — for feeds that give only a summary. Multi-page articles are joined, up to
 *  [MAX_PAGES]. */
object PageFetcher {
    private const val MAX_PAGES = 12

    /** Whether [article] should have its page downloaded, by its channel's choice. */
    fun wants(article: Article, channel: Channel?): Boolean {
        if (article.link == null) return false
        return when (channel?.fullText ?: FullText.AUTO) {
            FullText.NEVER -> false
            FullText.ALWAYS -> article.full != Articles.FULL_PAGE
            FullText.AUTO -> article.full == Articles.FULL_NONE || article.full == Articles.FULL_FAILED
        }
    }

    sealed interface Outcome {
        data object Done : Outcome
        /** The page held no more text than the feed: the feed's text stays. */
        data object NothingMore : Outcome
        data object Blocked : Outcome
        class Failed(val message: String) : Outcome
    }

    /** Downloads and stores [article]'s page (blocking). */
    fun fetch(context: Context, article: Article): Outcome {
        val link = article.link ?: return Outcome.Failed("No link")
        val pages = StringBuilder()
        var url: String? = link
        var firstUrl = link
        var lead: String? = null
        val seen = HashSet<String>()
        var count = 0
        while (url != null && count < MAX_PAGES && seen.add(url)) {
            when (val result = Http.get(url, accept = "text/html,application/xhtml+xml;q=0.9,*/*;q=0.5")) {
                is Http.Result.Ok -> {
                    val html = Encodings.decode(result.bytes, result.charset)
                    val extracted = Extractor.extract(html, result.finalUrl, article.summary.takeIf { count == 0 })
                    if (count == 0) {
                        firstUrl = result.finalUrl
                        lead = extracted.leadImage
                    }
                    val content = extracted.content
                    if (content == null) {
                        if (count == 0) {
                            Articles.setPage(context, article.id, null, null, Articles.FULL_FAILED)
                            return Outcome.Failed("No article found on the page")
                        }
                        break
                    }
                    // Links inside are made absolute now: the parts come from different pages.
                    content.select("a[href]").forEach { it.attr("href", it.absUrl("href")) }
                    content.select("img[src]").forEach { it.attr("src", it.absUrl("src")) }
                    if (count > 0) pages.append("<hr>")
                    pages.append(content.outerHtml())
                    url = extracted.nextPage
                    count++
                }
                is Http.Result.Blocked -> {
                    if (count > 0) break
                    Articles.setPage(context, article.id, null, null, Articles.FULL_BLOCKED)
                    return Outcome.Blocked
                }
                is Http.Result.Failed -> {
                    if (count > 0) break
                    Articles.setPage(context, article.id, null, null, Articles.FULL_FAILED)
                    return Outcome.Failed(result.message)
                }
                Http.Result.NotModified -> break
            }
        }
        var html = pages.toString()
        val blocks = Cleaner(firstUrl).clean(html, article.title)
        val feedBlocks = article.feedHtml?.let { Cleaner(article.link).clean(it, article.title) }.orEmpty()
        if (blocks.textLength() <= feedBlocks.textLength()) {
            Articles.setPage(context, article.id, null, null, Articles.FULL_FAILED)
            return Outcome.NothingMore
        }
        // The page's own picture first, when the text has none of its own.
        val leadImage = lead ?: article.image
        if (leadImage != null && blocks.none { it is Block.Picture }) html = "<p><img src=\"${leadImage.replace("\"", "%22")}\" alt=\"\"></p>$html"
        Articles.setPage(context, article.id, html, firstUrl, Articles.FULL_PAGE)
        return Outcome.Done
    }
}
