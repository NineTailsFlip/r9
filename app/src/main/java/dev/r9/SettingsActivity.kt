package dev.r9

import android.content.Intent
import dev.r9.feed.Channels
import dev.r9.store.Articles
import dev.r9.store.Pictures
import dev.r9.sync.RefreshJob
import dev.r9.sync.Refresher
import dev.r9.ui.ChannelsActivity
import dev.r9.ui.Format
import dev.r9.ui.OpmlFlow
import life.furrer.nine.core.NineSurface
import life.furrer.nine.core.settings.NineSettingsActivity
import life.furrer.nine.core.settings.SettingsScreen

/** R9's Settings: channels, refresh, reading and storage; Theme, Backup and About come from
 *  :core like in every Nine app (Backup carries the channels too). */
class SettingsActivity : NineSettingsActivity() {

    override fun buildAppSections(screen: SettingsScreen, surface: NineSurface) {
        val context = this
        screen.section("Channels") {
            action("Channels", value = {
                val all = Channels.all(context)
                "${all.count { it.enabled }} of ${all.size} on"
            }) { startActivity(Intent(context, ChannelsActivity::class.java)) }
            action("Import OPML") { OpmlFlow.chooseImport(context) }
            action("Export OPML") { OpmlFlow.export(context) }
        }
        screen.section("Refresh") {
            choice(
                label = "Every",
                options = { Prefs.REFRESH_CHOICES },
                get = { Prefs.refreshMinutes(context) },
                set = { value ->
                    Prefs.setRefreshMinutes(context, value ?: 0)
                    RefreshJob.schedule(context)
                },
                render = { minutes -> refreshLabel(minutes) },
            )
            toggle(
                label = "Only on Wi-Fi",
                get = { Prefs.wifiOnly(context) },
                set = {
                    Prefs.setWifiOnly(context, it)
                    RefreshJob.schedule(context)
                },
            )
            action("Refresh now", value = {
                when {
                    Refresher.running -> Refresher.status
                    Prefs.lastRefresh(context) == 0L -> "never yet"
                    else -> "last " + Format.ago(Prefs.lastRefresh(context))
                }
            }) { Refresher.start(context) { refresh() } }
        }
        screen.section("Reading") {
            intRange(
                label = "Text size",
                min = Prefs.MIN_TEXT_SIZE,
                max = Prefs.MAX_TEXT_SIZE,
                get = { Prefs.textSize(context) },
                set = { Prefs.setTextSize(context, it) },
            )
            choice(
                label = "Pictures",
                options = { Prefs.Pictures.entries },
                get = { Prefs.pictures(context) },
                set = { it?.let { p -> Prefs.setPictures(context, p) } },
                render = { it.label },
            )
            choice(
                label = "Download ahead",
                options = { Prefs.Prefetch.entries },
                get = { Prefs.prefetch(context) },
                set = { it?.let { p -> Prefs.setPrefetch(context, p) } },
                render = { it.label },
            )
            toggle(
                label = "Mark read when opened",
                get = { Prefs.markReadOnOpen(context) },
                set = { Prefs.setMarkReadOnOpen(context, it) },
            )
            toggle(
                label = "Lists show",
                get = { Prefs.unreadOnly(context) },
                set = { Prefs.setUnreadOnly(context, it) },
                on = "unread only",
                off = "all articles",
            )
        }
        screen.section("Storage") {
            choice(
                label = "Keep read articles",
                options = { Prefs.KEEP_DAYS_CHOICES },
                get = { Prefs.keepDays(context) },
                set = { it?.let { d -> Prefs.setKeepDays(context, d) } },
                render = { d -> "$d days" },
            )
            choice(
                label = "Space for articles",
                options = { Prefs.STORAGE_CHOICES },
                get = { Prefs.storageMb(context) },
                set = { it?.let { mb -> Prefs.setStorageMb(context, mb) } },
                render = { mb -> "$mb MB" },
            )
            action("Downloaded", value = { Format.megabytes(Articles.size(context) + Pictures.size(context)) + " · clear" }) {
                confirm("Delete every downloaded article and picture except the saved articles?", "Delete") {
                    Articles.clear(context)
                    Pictures.clear(context)
                }
            }
        }
    }

    private fun refreshLabel(minutes: Int): String = when {
        minutes <= 0 -> "never (by hand)"
        minutes < 60 -> "$minutes minutes"
        minutes == 60 -> "hour"
        minutes < 1440 -> "${minutes / 60} hours"
        else -> "day"
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        if (OpmlFlow.handleResult(this, requestCode, resultCode, data) { message ->
                android.widget.Toast.makeText(this, message, android.widget.Toast.LENGTH_SHORT).show()
                refresh()
            }
        ) {
            return
        }
        super.onActivityResult(requestCode, resultCode, data)
        // An imported backup may bring other channels and another refresh schedule.
        Channels.reload()
        RefreshJob.schedule(this)
    }
}
