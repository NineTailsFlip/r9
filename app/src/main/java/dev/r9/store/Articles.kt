package dev.r9.store

import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.os.Handler
import android.os.Looper
import dev.r9.feed.Channel
import dev.r9.feed.FeedItem
import dev.r9.text.Cleaner
import dev.r9.text.textLength
import dev.r9.text.plainText
import java.io.File

/** An article as stored: the feed's own HTML ([feedHtml]) and, once downloaded, the page's
 *  ([pageHtml], already narrowed to the article by the extractor). Both are cleaned when shown,
 *  so a better cleanup applies to what's already downloaded. */
data class Article(
    val id: Long,
    val feed: String,
    val guid: String,
    val link: String?,
    val title: String,
    val author: String?,
    val published: Long,
    val fetched: Long,
    val summary: String,
    val feedHtml: String?,
    val pageHtml: String?,
    val pageUrl: String?,
    val full: Int,
    val image: String?,
    val read: Boolean,
    val saved: Boolean,
)

/** An article as a list shows it. */
data class ArticleRow(
    val id: Long,
    val feed: String,
    val title: String,
    val published: Long,
    val read: Boolean,
    val saved: Boolean,
    val summary: String,
)

data class FeedState(
    val id: String,
    val etag: String? = null,
    val lastModified: String? = null,
    val checked: Long = 0,
    val ok: Long = 0,
    val error: String? = null,
    val title: String? = null,
    val site: String? = null,
)

object Articles {
    /** [Article.full]: only the feed's text so far. */
    const val FULL_NONE = 0
    /** The page was downloaded and its article found. */
    const val FULL_PAGE = 1
    /** The feed carries the whole article. */
    const val FULL_IN_FEED = 2
    /** Downloading or reading the page failed. */
    const val FULL_FAILED = -1
    /** The site wanted a browser check instead of giving the page. */
    const val FULL_BLOCKED = -2

    /** A feed's text at least this long counts as the whole article. */
    const val WHOLE_ARTICLE_CHARS = 1200

    private const val SUMMARY_CHARS = 280

    private val main = Handler(Looper.getMainLooper())
    private val listeners = mutableListOf<() -> Unit>()

    fun addListener(listener: () -> Unit) {
        synchronized(listeners) { listeners += listener }
    }

    fun removeListener(listener: () -> Unit) {
        synchronized(listeners) { listeners -= listener }
    }

    /** Tells the screens something changed; from any thread. */
    fun changed() {
        main.post { synchronized(listeners) { listeners.toList() }.forEach { it() } }
    }

    private fun db(context: Context): SQLiteDatabase = Db.get(context).writableDatabase

    // --- Refresh ---

    /** Stores the items not stored yet. Returns the new articles' ids, newest first. */
    fun insertNew(context: Context, feed: String, items: List<FeedItem>, now: Long = System.currentTimeMillis()): List<Long> {
        val db = db(context)
        val ids = mutableListOf<Long>()
        db.beginTransaction()
        try {
            for ((index, item) in items.withIndex()) {
                val existing = db.rawQuery("SELECT id FROM articles WHERE feed = ? AND guid = ?", arrayOf(feed, item.guid)).use { if (it.moveToFirst()) it.getLong(0) else null }
                if (existing != null) {
                    // A corrected title or text in the feed replaces the old one.
                    db.update(
                        "articles",
                        ContentValues().apply {
                            put("title", item.title)
                            put("feed_html", item.contentHtml ?: item.summaryHtml)
                        },
                        "id = ? AND (title != ? OR IFNULL(feed_html, '') != ?)",
                        arrayOf(existing.toString(), item.title, item.contentHtml ?: item.summaryHtml ?: ""),
                    )
                    continue
                }
                val html = item.contentHtml ?: item.summaryHtml
                val blocks = html?.let { Cleaner(item.link).clean(it, item.title) }.orEmpty()
                val text = blocks.filter { it !is dev.r9.text.Block.Picture }.plainText().replace(Regex("\\s+"), " ").trim()
                val summary = if (text.length > SUMMARY_CHARS) text.take(SUMMARY_CHARS).substringBeforeLast(' ') + "…" else text
                val full = if (blocks.textLength() >= WHOLE_ARTICLE_CHARS) FULL_IN_FEED else FULL_NONE
                // Items without a date keep the feed's order, just before now.
                val published = item.published?.coerceAtMost(now + 60_000) ?: (now - index * 1000L)
                val values = ContentValues().apply {
                    put("feed", feed)
                    put("guid", item.guid)
                    put("link", item.link)
                    put("title", item.title.ifEmpty { "(untitled)" })
                    put("author", item.author)
                    put("published", published)
                    put("fetched", now)
                    put("summary", summary)
                    put("feed_html", html)
                    put("full", full)
                    put("image", item.imageUrl)
                }
                val id = db.insert("articles", null, values)
                if (id >= 0) ids += id
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        return ids
    }

    fun setPage(context: Context, id: Long, html: String?, url: String?, full: Int) {
        val values = ContentValues().apply {
            put("full", full)
            if (html != null) {
                put("page_html", html)
                put("page_url", url)
            }
        }
        db(context).update("articles", values, "id = ?", arrayOf(id.toString()))
    }

    // --- Reading ---

    class Filter(
        /** One channel, or null for every one in [feeds]. */
        val feed: String? = null,
        /** The channels "All" covers: the ones switched on. */
        val feeds: Collection<String> = emptyList(),
        val savedOnly: Boolean = false,
        val unreadOnly: Boolean = false,
        /** Shown even when read (the ones read during this visit to an unread-only list). */
        val keep: Set<Long> = emptySet(),
        val limit: Int = 500,
    )

    fun list(context: Context, filter: Filter): List<ArticleRow> {
        val where = StringBuilder()
        val args = mutableListOf<String>()
        when {
            filter.savedOnly -> where.append("saved = 1")
            filter.feed != null -> {
                where.append("feed = ?")
                args += filter.feed
            }
            else -> {
                if (filter.feeds.isEmpty()) return emptyList()
                where.append("feed IN (").append(filter.feeds.joinToString(",") { "?" }).append(")")
                args += filter.feeds
            }
        }
        if (filter.unreadOnly) {
            where.append(" AND (read = 0")
            if (filter.keep.isNotEmpty()) where.append(" OR id IN (").append(filter.keep.joinToString(",")).append(")")
            where.append(")")
        }
        val sql = "SELECT id, feed, title, published, read, saved, summary FROM articles WHERE $where ORDER BY published DESC, id DESC LIMIT ${filter.limit}"
        return db(context).rawQuery(sql, args.toTypedArray()).use { c ->
            val out = ArrayList<ArticleRow>(c.count)
            while (c.moveToNext()) {
                out += ArticleRow(c.getLong(0), c.getString(1), c.getString(2), c.getLong(3), c.getInt(4) != 0, c.getInt(5) != 0, c.getString(6))
            }
            out
        }
    }

    fun get(context: Context, id: Long): Article? =
        db(context).rawQuery("SELECT * FROM articles WHERE id = ?", arrayOf(id.toString())).use { c -> if (c.moveToFirst()) article(c) else null }

    /** Articles still lacking their page, newest first, for downloading ahead. */
    fun withoutPage(context: Context, feed: String, limit: Int): List<Article> =
        db(context).rawQuery(
            "SELECT * FROM articles WHERE feed = ? AND full = $FULL_NONE AND link IS NOT NULL ORDER BY published DESC LIMIT $limit",
            arrayOf(feed),
        ).use { c ->
            val out = mutableListOf<Article>()
            while (c.moveToNext()) out += article(c)
            out
        }

    private fun article(c: Cursor): Article = Article(
        id = c.getLong(c.getColumnIndexOrThrow("id")),
        feed = c.getString(c.getColumnIndexOrThrow("feed")),
        guid = c.getString(c.getColumnIndexOrThrow("guid")),
        link = c.getString(c.getColumnIndexOrThrow("link")),
        title = c.getString(c.getColumnIndexOrThrow("title")),
        author = c.getString(c.getColumnIndexOrThrow("author")),
        published = c.getLong(c.getColumnIndexOrThrow("published")),
        fetched = c.getLong(c.getColumnIndexOrThrow("fetched")),
        summary = c.getString(c.getColumnIndexOrThrow("summary")),
        feedHtml = c.getString(c.getColumnIndexOrThrow("feed_html")),
        pageHtml = c.getString(c.getColumnIndexOrThrow("page_html")),
        pageUrl = c.getString(c.getColumnIndexOrThrow("page_url")),
        full = c.getInt(c.getColumnIndexOrThrow("full")),
        image = c.getString(c.getColumnIndexOrThrow("image")),
        read = c.getInt(c.getColumnIndexOrThrow("read")) != 0,
        saved = c.getInt(c.getColumnIndexOrThrow("saved")) != 0,
    )

    fun unreadCounts(context: Context): Map<String, Int> =
        db(context).rawQuery("SELECT feed, COUNT(*) FROM articles WHERE read = 0 GROUP BY feed", null).use { c ->
            val out = HashMap<String, Int>()
            while (c.moveToNext()) out[c.getString(0)] = c.getInt(1)
            out
        }

    fun savedCount(context: Context): Int =
        db(context).rawQuery("SELECT COUNT(*) FROM articles WHERE saved = 1", null).use { if (it.moveToFirst()) it.getInt(0) else 0 }

    // --- Marks ---

    fun setRead(context: Context, id: Long, read: Boolean) {
        db(context).update("articles", ContentValues().apply { put("read", if (read) 1 else 0) }, "id = ?", arrayOf(id.toString()))
        changed()
    }

    /** Marks a channel's articles read, or every one of [feeds]'. */
    fun markAllRead(context: Context, feed: String?, feeds: Collection<String> = emptyList()) {
        val values = ContentValues().apply { put("read", 1) }
        if (feed != null) {
            db(context).update("articles", values, "feed = ? AND read = 0", arrayOf(feed))
        } else if (feeds.isNotEmpty()) {
            db(context).update("articles", values, "read = 0 AND feed IN (${feeds.joinToString(",") { "?" }})", feeds.toTypedArray())
        }
        changed()
    }

    fun setSaved(context: Context, id: Long, saved: Boolean) {
        db(context).update("articles", ContentValues().apply { put("saved", if (saved) 1 else 0) }, "id = ?", arrayOf(id.toString()))
        changed()
    }

    // --- Channels' state ---

    fun feedState(context: Context, id: String): FeedState =
        db(context).rawQuery("SELECT etag, last_modified, checked, ok, error, title, site FROM feeds WHERE id = ?", arrayOf(id)).use { c ->
            if (c.moveToFirst()) FeedState(id, c.getString(0), c.getString(1), c.getLong(2), c.getLong(3), c.getString(4), c.getString(5), c.getString(6)) else FeedState(id)
        }

    fun feedStates(context: Context): Map<String, FeedState> =
        db(context).rawQuery("SELECT id, etag, last_modified, checked, ok, error, title, site FROM feeds", null).use { c ->
            val out = HashMap<String, FeedState>()
            while (c.moveToNext()) out[c.getString(0)] = FeedState(c.getString(0), c.getString(1), c.getString(2), c.getLong(3), c.getLong(4), c.getString(5), c.getString(6), c.getString(7))
            out
        }

    fun putFeedState(context: Context, state: FeedState) {
        val values = ContentValues().apply {
            put("id", state.id)
            put("etag", state.etag)
            put("last_modified", state.lastModified)
            put("checked", state.checked)
            put("ok", state.ok)
            put("error", state.error)
            put("title", state.title)
            put("site", state.site)
        }
        db(context).insertWithOnConflict("feeds", null, values, SQLiteDatabase.CONFLICT_REPLACE)
    }

    // --- Keeping it small ---

    /** Deletes what's no longer wanted: articles of removed channels, read articles older than
     *  [keepDays], more than [perFeed] per channel, and then the oldest until the database fits
     *  in [maxBytes]. Saved articles are never deleted. */
    fun trim(context: Context, channels: List<Channel>, keepDays: Int, maxBytes: Long, perFeed: Int = 300, now: Long = System.currentTimeMillis()) {
        val db = db(context)
        val ids = channels.map { it.id }
        if (ids.isNotEmpty()) {
            db.delete("articles", "saved = 0 AND feed NOT IN (${ids.joinToString(",") { "?" }})", ids.toTypedArray())
            db.delete("feeds", "id NOT IN (${ids.joinToString(",") { "?" }})", ids.toTypedArray())
        }
        val cutoff = now - keepDays * 24L * 3600 * 1000
        db.delete("articles", "saved = 0 AND read = 1 AND published < ?", arrayOf(cutoff.toString()))
        // Unread ones go too, a little later: a channel nobody reads mustn't grow forever.
        db.delete("articles", "saved = 0 AND published < ?", arrayOf((cutoff - keepDays * 24L * 3600 * 1000).toString()))
        for (id in ids) {
            db.execSQL(
                "DELETE FROM articles WHERE feed = ? AND saved = 0 AND id NOT IN (SELECT id FROM articles WHERE feed = ? ORDER BY published DESC LIMIT $perFeed)",
                arrayOf(id, id),
            )
        }
        var guard = 0
        while (size(context) > maxBytes && guard++ < 50) {
            val deleted = db.delete(
                "articles",
                "id IN (SELECT id FROM articles WHERE saved = 0 ORDER BY read DESC, published ASC LIMIT 100)",
                null,
            )
            if (deleted == 0) break
            db.execSQL("PRAGMA wal_checkpoint(TRUNCATE)")
            if (guard % 5 == 0) db.execSQL("VACUUM")
        }
    }

    /** Deletes every downloaded article except the saved ones. */
    fun clear(context: Context) {
        val db = db(context)
        db.delete("articles", "saved = 0", null)
        db.execSQL("UPDATE feeds SET etag = NULL, last_modified = NULL")
        db.execSQL("PRAGMA wal_checkpoint(TRUNCATE)")
        db.execSQL("VACUUM")
        changed()
    }

    /** The database's size on disk, with its write-ahead log. */
    fun size(context: Context): Long {
        val file = context.getDatabasePath(Db.NAME)
        return file.length() + File(file.path + "-wal").length()
    }
}
