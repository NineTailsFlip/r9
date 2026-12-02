package dev.r9.sync

import android.content.Context
import android.os.Handler
import android.os.Looper
import dev.r9.Prefs
import dev.r9.feed.Channel
import dev.r9.feed.Channels
import dev.r9.feed.FeedParser
import dev.r9.feed.NotAFeedException
import dev.r9.net.Http
import dev.r9.store.Articles
import dev.r9.store.FeedState
import dev.r9.store.Pictures
import dev.r9.text.Block
import dev.r9.text.Cleaner
import dev.r9.text.Encodings
import java.util.concurrent.Callable
import java.util.concurrent.Executors

/** Checks the channels for new articles — from the screens (one channel or all) and from the
 *  background job — then downloads whole articles ahead when the settings say so, and trims the
 *  storage. One refresh at a time; the screens follow [running] and [status] through listeners. */
object Refresher {
    private const val PARALLEL = 4
    private const val PREFETCH_PER_CHANNEL = 15
    private const val PICTURES_PER_ARTICLE = 8
    const val FEED_ACCEPT = "application/rss+xml, application/atom+xml, application/rdf+xml;q=0.9, application/xml;q=0.9, text/xml;q=0.9, */*;q=0.5"

    private val runner = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())
    private val listeners = mutableListOf<() -> Unit>()

    @Volatile var running = false
        private set

    /** What the refresh is doing, or how the last one ended; empty when there's nothing to say. */
    @Volatile var status = ""
        private set

    fun addListener(listener: () -> Unit) {
        listeners += listener
    }

    fun removeListener(listener: () -> Unit) {
        listeners -= listener
    }

    private fun notifyChanged() {
        main.post { listeners.toList().forEach { it() } }
    }

    /** Starts a refresh of [only] (or every channel that's on) in the background, unless one is
     *  running. [done] runs on the main thread after it. */
    fun start(context: Context, only: List<Channel>? = null, done: (() -> Unit)? = null): Boolean {
        if (running) return false
        val app = context.applicationContext
        running = true
        status = "Refreshing…"
        notifyChanged()
        runner.execute {
            try {
                refreshBlocking(app, only ?: Channels.enabled(app))
            } finally {
                running = false
                notifyChanged()
                done?.let { main.post(it) }
            }
        }
        return true
    }

    /** Refreshes [channels] on this thread: the background job's entry. */
    fun refreshBlocking(context: Context, channels: List<Channel>, background: Boolean = false) {
        if (!Http.isOnline(context)) {
            status = "No connection"
            notifyChanged()
            return
        }
        val pool = Executors.newFixedThreadPool(PARALLEL)
        var newCount = 0
        var failed = 0
        try {
            var done = 0
            val results = pool.invokeAll(
                channels.map { channel ->
                    Callable {
                        val n = refreshOne(context, channel)
                        synchronized(this) {
                            done++
                            status = "Refreshing… $done of ${channels.size}"
                        }
                        notifyChanged()
                        n
                    }
                },
            )
            for (r in results) {
                val n = try { r.get() } catch (_: Exception) { -1 }
                if (n < 0) failed++ else newCount += n
            }
            Articles.changed()
            if (shouldPrefetch(context)) {
                status = "Downloading articles…"
                notifyChanged()
                pool.invokeAll(channels.map { channel -> Callable { prefetch(context, channel) } })
                Articles.changed()
            }
        } finally {
            pool.shutdown()
        }
        if (channels.size > 1 || background) Prefs.setLastRefresh(context, System.currentTimeMillis())
        trim(context)
        status = when {
            failed > 0 && newCount > 0 -> "$newCount new · $failed channel${if (failed == 1) "" else "s"} failed"
            failed > 0 -> "$failed channel${if (failed == 1) "" else "s"} failed"
            newCount > 0 -> "$newCount new"
            else -> "Nothing new"
        }
        notifyChanged()
    }

    /** One channel: the new articles' count, or -1 when the feed couldn't be had. */
    fun refreshOne(context: Context, channel: Channel): Int {
        val state = Articles.feedState(context, channel.id)
        val now = System.currentTimeMillis()
        val result = Http.get(channel.url, state.etag, state.lastModified, accept = FEED_ACCEPT)
        when (result) {
            Http.Result.NotModified -> {
                Articles.putFeedState(context, state.copy(checked = now, ok = now, error = null))
                return 0
            }
            is Http.Result.Blocked -> {
                Articles.putFeedState(context, state.copy(checked = now, error = "The site asks for a browser check"))
                return -1
            }
            is Http.Result.Failed -> {
                Articles.putFeedState(context, state.copy(checked = now, error = result.message))
                return -1
            }
            is Http.Result.Ok -> {
                val text = Encodings.decode(result.bytes, result.charset)
                return try {
                    val feed = FeedParser.parse(text, result.finalUrl)
                    val ids = Articles.insertNew(context, channel.id, feed.items, now)
                    Articles.putFeedState(context, FeedState(channel.id, result.etag, result.lastModified, now, now, null, feed.title, feed.siteLink))
                    ids.size
                } catch (e: NotAFeedException) {
                    Articles.putFeedState(context, state.copy(checked = now, error = e.message))
                    -1
                } catch (e: Exception) {
                    Articles.putFeedState(context, state.copy(checked = now, error = "Couldn't read the feed"))
                    -1
                }
            }
        }
    }

    private fun shouldPrefetch(context: Context): Boolean = when (Prefs.prefetch(context)) {
        Prefs.Prefetch.NEVER -> false
        Prefs.Prefetch.WIFI -> Http.isUnmetered(context)
        Prefs.Prefetch.ALWAYS -> true
    }

    /** Downloads the pages of [channel]'s newest articles that need one, and their pictures when
     *  pictures are wanted on this network. Polite: one page at a time per site. */
    private fun prefetch(context: Context, channel: Channel) {
        val pictures = when (Prefs.pictures(context)) {
            Prefs.Pictures.ON -> true
            Prefs.Pictures.WIFI -> Http.isUnmetered(context)
            Prefs.Pictures.OFF -> false
        }
        for (article in Articles.withoutPage(context, channel.id, PREFETCH_PER_CHANNEL)) {
            if (!PageFetcher.wants(article, channel)) continue
            val outcome = PageFetcher.fetch(context, article)
            // A site asking for a browser check will ask for every page.
            if (outcome is PageFetcher.Outcome.Blocked) break
            if (pictures && outcome == PageFetcher.Outcome.Done) {
                val stored = Articles.get(context, article.id) ?: continue
                val html = stored.pageHtml ?: continue
                Cleaner(stored.pageUrl).clean(html).filterIsInstance<Block.Picture>().take(PICTURES_PER_ARTICLE).forEach { Pictures.download(context, it.url) }
            }
        }
    }

    /** Keeps the downloads within the space Settings gives them: a third for pictures. */
    fun trim(context: Context) {
        val total = Prefs.storageMb(context) * 1024L * 1024L
        Pictures.trim(context, total / 3)
        Articles.trim(context, Channels.all(context), Prefs.keepDays(context), total - minOf(Pictures.size(context), total / 3))
    }
}
