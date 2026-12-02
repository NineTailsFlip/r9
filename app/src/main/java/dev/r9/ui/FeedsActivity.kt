package dev.r9.ui

import android.content.Intent
import dev.r9.Prefs
import dev.r9.feed.Channel
import dev.r9.feed.Channels
import dev.r9.store.Articles
import dev.r9.store.FeedState
import dev.r9.sync.Refresher
import life.furrer.nine.core.ui.MenuItem

/** The launcher entry: "All", "Saved" and the channels that are on, by group, each with its
 *  number of new articles. A refresh starts by itself when the last one is older than half an
 *  hour. */
class FeedsActivity : ListScreen() {

    private var counts: Map<String, Int> = emptyMap()
    private var states: Map<String, FeedState> = emptyMap()
    private var saved = 0

    override val screenTitle: String
        get() = when {
            Refresher.running -> Refresher.status
            Prefs.lastRefresh(this) == 0L -> "News"
            else -> "News · " + (Refresher.status.takeIf { it.isNotEmpty() }?.let { "$it · " } ?: "") + "updated " + Format.ago(Prefs.lastRefresh(this))
        }

    override fun onResume() {
        super.onResume()
        val stale = System.currentTimeMillis() - Prefs.lastRefresh(this) > AUTO_REFRESH_MS
        if (stale && Channels.enabled(this).isNotEmpty()) Refresher.start(this)
    }

    override fun listen(listener: () -> Unit) {
        Articles.addListener(listener)
        Refresher.addListener(listener)
        Channels.addListener(listener)
    }

    override fun unlisten(listener: () -> Unit) {
        Articles.removeListener(listener)
        Refresher.removeListener(listener)
        Channels.removeListener(listener)
    }

    override fun buildRows(): List<Row> {
        counts = Articles.unreadCounts(this)
        states = Articles.feedStates(this)
        saved = Articles.savedCount(this)
        val enabled = Channels.enabled(this)
        if (enabled.isEmpty() && saved == 0) return emptyList()
        val out = mutableListOf<Row>()
        val total = enabled.sumOf { counts[it.id] ?: 0 }
        out += Row("All", if (total == 0) "nothing new" else "$total new", KEY_ALL, unread = total > 0)
        if (saved > 0) out += Row("Saved", Format.count(saved, "article"), KEY_SAVED, unread = false)
        for (group in Channels.groups(this)) {
            val members = enabled.filter { it.group == group }
            if (members.isEmpty()) continue
            out += Row(group, header = true, key = "group:$group")
            for (c in members) out += channelRow(c)
        }
        return out
    }

    private fun channelRow(c: Channel): Row {
        val n = counts[c.id] ?: 0
        val state = states[c.id]
        val detail = when {
            state?.error != null -> "⚠ " + state.error
            state == null || state.checked == 0L -> if (Refresher.running) "checking…" else "not checked yet"
            n > 0 -> "$n new"
            else -> "nothing new"
        }
        return Row(c.title, detail, c.id, unread = n > 0)
    }

    override fun emptyText(): String = "No channels are on.\n\n* → Channels to switch some on, or add a feed by its address."

    override fun hint(row: Row?): String = when (row?.key) {
        null -> "* menu · back"
        KEY_ALL, KEY_SAVED -> "ok open · 0 refresh · * menu"
        else -> "ok open · 0 refresh · # read · * menu"
    }

    override fun onOk(row: Row?) {
        val key = row?.key as? String ?: return
        startActivity(
            when (key) {
                KEY_ALL -> ArticlesActivity.intentAll(this)
                KEY_SAVED -> ArticlesActivity.intentSaved(this)
                else -> ArticlesActivity.intentFor(this, key)
            },
        )
    }

    override fun onDigit(digit: Int, row: Row?) {
        if (digit == 0) refreshAll()
    }

    override fun onHash(row: Row?) {
        val key = row?.key as? String ?: return
        if (key == KEY_SAVED) return
        val n = if (key == KEY_ALL) counts.values.sum() else counts[key] ?: 0
        if (n == 0) {
            flash("Nothing unread")
            return
        }
        menuSheet.confirm("Mark ${Format.count(n, "article")} in ${row.title} read?", "Mark read") { markRead(key) }
    }

    private fun markRead(key: String) {
        if (key == KEY_ALL) Articles.markAllRead(this, null, Channels.enabled(this).map { it.id }) else Articles.markAllRead(this, key)
    }

    private fun refreshAll() {
        if (Channels.enabled(this).isEmpty()) {
            flash("No channels are on")
            return
        }
        if (!Refresher.start(this)) flash("Already refreshing")
    }

    override fun menuItems(row: Row?): List<MenuItem> {
        val items = mutableListOf<MenuItem>()
        items += MenuItem("Refresh all") { refreshAll() }
        val key = row?.key as? String
        if (key != null && key != KEY_ALL && key != KEY_SAVED) {
            Channels.byId(this, key)?.let { c -> items += MenuItem("Refresh ${c.title}") { if (!Refresher.start(this, listOf(c))) flash("Already refreshing") } }
        }
        items += MenuItem("Mark all read", enabled = counts.values.sum() > 0) { onHash(rows.firstOrNull { it.key == KEY_ALL }) }
        items += MenuItem("Channels") { startActivity(Intent(this, ChannelsActivity::class.java)) }
        items += MenuItem("Add a feed") { startActivity(Intent(this, AddFeedActivity::class.java)) }
        items += MenuItem("Import OPML") { OpmlFlow.chooseImport(this) }
        items += MenuItem("Export OPML") { OpmlFlow.export(this) }
        return items
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        @Suppress("DEPRECATION")
        super.onActivityResult(requestCode, resultCode, data)
        OpmlFlow.handleResult(this, requestCode, resultCode, data) { flash(it) }
    }

    companion object {
        const val KEY_ALL = "\u0000all"
        const val KEY_SAVED = "\u0000saved"
        private const val AUTO_REFRESH_MS = 30 * 60_000L
    }
}
