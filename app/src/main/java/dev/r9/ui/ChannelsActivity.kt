package dev.r9.ui

import android.content.Intent
import dev.r9.feed.Channel
import dev.r9.feed.Channels
import dev.r9.feed.FullText
import dev.r9.sync.Refresher
import life.furrer.nine.core.ui.MenuItem

/** Every channel R9 knows, by group — Tech, the five countries, the user's own — with OK
 *  switching one on or off. The `*` menu adds a feed by address, imports and exports OPML, sets
 *  whether whole articles are downloaded, and removes a channel the user added. */
class ChannelsActivity : ListScreen() {

    override val screenTitle: String
        get() {
            val all = Channels.all(this)
            return "Channels · ${all.count { it.enabled }} of ${all.size} on"
        }

    override fun listen(listener: () -> Unit) = Channels.addListener(listener)

    override fun unlisten(listener: () -> Unit) = Channels.removeListener(listener)

    override fun buildRows(): List<Row> {
        val all = Channels.all(this)
        val out = mutableListOf<Row>()
        for (group in Channels.groups(this)) {
            val members = all.filter { it.group == group }
            if (members.isEmpty()) continue
            out += Row(group, header = true, key = "group:$group")
            for (c in members) out += Row((if (c.enabled) "● " else "○ ") + c.title, detail(c), c.id, unread = c.enabled)
        }
        return out
    }

    private fun detail(c: Channel): String {
        val host = dev.r9.text.Extractor.hostOf(c.url)
        val full = if (c.fullText != FullText.AUTO) " · whole articles ${c.fullText.label}" else ""
        return (if (c.enabled) "on · " else "off · ") + host + full
    }

    private fun channel(row: Row?): Channel? = (row?.key as? String)?.let { Channels.byId(this, it) }

    override fun hint(row: Row?): String {
        val c = channel(row) ?: return "* menu · back"
        return if (c.enabled) "ok switch off · * menu · back" else "ok switch on · * menu · back"
    }

    override fun onOk(row: Row?) {
        val c = channel(row) ?: return
        Channels.setEnabled(this, c.id, !c.enabled)
        if (!c.enabled) {
            // Its articles straight away, rather than at the next refresh.
            Refresher.start(this, listOf(c.copy(enabled = true)))
            flash("${c.title} is on")
        }
    }

    override fun menuItems(row: Row?): List<MenuItem> {
        val items = mutableListOf<MenuItem>()
        val c = channel(row)
        if (c != null) items += MenuItem(if (c.enabled) "Switch ${c.title} off" else "Switch ${c.title} on") { onOk(row) }
        items += MenuItem("Add a feed") { startActivity(Intent(this, AddFeedActivity::class.java)) }
        if (c != null) {
            items += MenuItem("Whole articles: ${c.fullText.label}") {
                val next = FullText.entries[(c.fullText.ordinal + 1) % FullText.entries.size]
                Channels.update(this, c.copy(fullText = next))
            }
            if (!c.builtIn) {
                items += MenuItem("Remove ${c.title}") {
                    menuSheet.confirm("Remove ${c.title}? Its unsaved articles go too.", "Remove") { Channels.remove(this, c.id) }
                }
            }
        }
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
}
