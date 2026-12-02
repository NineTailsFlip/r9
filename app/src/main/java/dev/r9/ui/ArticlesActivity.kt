package dev.r9.ui

import android.content.Context
import android.content.Intent
import android.os.Bundle
import dev.r9.Prefs
import dev.r9.feed.Channels
import dev.r9.feed.FullText
import dev.r9.read.ReaderActivity
import dev.r9.store.ArticleRow
import dev.r9.store.Articles
import dev.r9.sync.Refresher
import life.furrer.nine.core.ui.MenuItem

/** One channel's articles, all channels' ("All") or the saved ones, newest first: the title on
 *  up to two lines, bright while unread. With "unread only" on, an article read here stays
 *  listed until the screen is left, so the selection doesn't jump. */
class ArticlesActivity : ListScreen() {

    private var feed: String? = null
    private var savedOnly = false
    private var articles: List<ArticleRow> = emptyList()
    private val readHere = HashSet<Long>()

    override val screenTitle: String
        get() {
            val name = when {
                savedOnly -> "Saved"
                feed == null -> "All"
                else -> Channels.byId(this, feed!!)?.title ?: "Articles"
            }
            val unread = articles.count { !it.read }
            val tail = when {
                Refresher.running -> Refresher.status
                unread > 0 -> "$unread new"
                else -> ""
            }
            return if (tail.isEmpty()) name else "$name · $tail"
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        feed = intent.getStringExtra(EXTRA_FEED)
        savedOnly = intent.getBooleanExtra(EXTRA_SAVED, false)
        super.onCreate(savedInstanceState)
        savedInstanceState?.getLongArray(STATE_READ_HERE)?.let { readHere += it.toList() }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putLongArray(STATE_READ_HERE, readHere.toLongArray())
    }

    override fun listen(listener: () -> Unit) {
        Articles.addListener(listener)
        Refresher.addListener(listener)
    }

    override fun unlisten(listener: () -> Unit) {
        Articles.removeListener(listener)
        Refresher.removeListener(listener)
    }

    override fun buildRows(): List<Row> {
        val unreadOnly = Prefs.unreadOnly(this) && !savedOnly
        articles = Articles.list(
            this,
            Articles.Filter(
                feed = feed,
                feeds = Channels.enabled(this).map { it.id },
                savedOnly = savedOnly,
                unreadOnly = unreadOnly,
                keep = readHere,
            ),
        )
        val many = feed == null
        val names = Channels.all(this).associate { it.id to it.title }
        return articles.map { a ->
            val time = Format.ago(a.published)
            val detail = (if (a.saved) "★ " else "") + if (many) "${names[a.feed] ?: a.feed} · $time" else time
            Row(a.title, detail, a.id, unread = !a.read, lines = 2)
        }
    }

    override fun emptyText(): String = when {
        savedOnly -> "No saved articles.\n\n# in the reader saves one; saved articles are never deleted."
        Prefs.unreadOnly(this) -> "Nothing unread.\n\n* → Show all articles"
        Refresher.running -> "Refreshing…"
        else -> "No articles yet.\n\n0 refreshes."
    }

    override fun hint(row: Row?): String =
        if (row == null) "0 refresh · * menu · back" else "ok read · 5 read · # save · * menu"

    override fun onOk(row: Row?) {
        val id = row?.key as? Long ?: return
        val ids = articles.map { it.id }.toLongArray()
        readHere += id
        @Suppress("DEPRECATION")
        startActivityForResult(ReaderActivity.intentFor(this, ids, ids.indexOf(id)), REQUEST_READ)
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        @Suppress("DEPRECATION")
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != REQUEST_READ) return
        // Follow the reader: the article read last is selected here.
        val last = data?.getLongExtra(ReaderActivity.RESULT_LAST, -1L) ?: -1L
        data?.getLongArrayExtra(ReaderActivity.RESULT_SEEN)?.let { readHere += it.toList() }
        if (last >= 0) {
            refresh()
            select(last)
        }
    }

    override fun onDigit(digit: Int, row: Row?) {
        when (digit) {
            0 -> refreshHere()
            5 -> {
                val id = row?.key as? Long ?: return
                val article = articles.firstOrNull { it.id == id } ?: return
                readHere += id
                Articles.setRead(this, id, !article.read)
            }
        }
    }

    override fun onHash(row: Row?) {
        val id = row?.key as? Long ?: return
        val article = articles.firstOrNull { it.id == id } ?: return
        Articles.setSaved(this, id, !article.saved)
        flash(if (article.saved) "Not saved any more" else "Saved: kept until you unsave it")
    }

    private fun refreshHere() {
        if (savedOnly) return
        val only = feed?.let { id -> Channels.byId(this, id)?.let { listOf(it) } }
        if (!Refresher.start(this, only)) flash("Already refreshing")
    }

    override fun menuItems(row: Row?): List<MenuItem> {
        val items = mutableListOf<MenuItem>()
        val unread = articles.count { !it.read }
        if (!savedOnly) {
            items += MenuItem("Mark all read", enabled = unread > 0) {
                menuSheet.confirm("Mark ${Format.count(unread, "article")} read?", "Mark read") {
                    if (feed != null) Articles.markAllRead(this, feed) else Articles.markAllRead(this, null, Channels.enabled(this).map { it.id })
                }
            }
            val unreadOnly = Prefs.unreadOnly(this)
            items += MenuItem(if (unreadOnly) "Show all articles" else "Show unread only") {
                Prefs.setUnreadOnly(this, !unreadOnly)
                readHere.clear()
                refresh()
            }
            items += MenuItem("Refresh") { refreshHere() }
        }
        val channel = feed?.let { Channels.byId(this, it) }
        if (channel != null) {
            items += MenuItem("Whole articles: ${channel.fullText.label}") {
                val next = FullText.entries[(channel.fullText.ordinal + 1) % FullText.entries.size]
                Channels.update(this, channel.copy(fullText = next))
                flash("Whole articles from the page: ${next.label}")
            }
            items += MenuItem("Switch ${channel.title} off") {
                menuSheet.confirm("Switch ${channel.title} off? Its unsaved articles go at the next clean-up.", "Switch off") {
                    Channels.setEnabled(this, channel.id, false)
                    finish()
                }
            }
        }
        return items
    }

    companion object {
        private const val EXTRA_FEED = "feed"
        private const val EXTRA_SAVED = "saved"
        private const val STATE_READ_HERE = "read_here"
        private const val REQUEST_READ = 1

        fun intentFor(context: Context, feed: String): Intent = Intent(context, ArticlesActivity::class.java).putExtra(EXTRA_FEED, feed)

        fun intentAll(context: Context): Intent = Intent(context, ArticlesActivity::class.java)

        fun intentSaved(context: Context): Intent = Intent(context, ArticlesActivity::class.java).putExtra(EXTRA_SAVED, true)
    }
}
