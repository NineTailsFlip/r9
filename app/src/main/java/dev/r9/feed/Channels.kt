package dev.r9.feed

import android.content.Context
import dev.r9.text.Extractor
import life.furrer.nine.core.prefs.NinePrefs
import org.json.JSONArray
import org.json.JSONObject

/** Whether to download the whole article from its page: [AUTO] when the feed carries only a
 *  summary, [ALWAYS], or [NEVER] (the feed's text is all there is). */
enum class FullText(val label: String) { AUTO("when short"), ALWAYS("always"), NEVER("never") }

/** A feed R9 knows: one of the [Catalog]'s or one added by the user. [id] is what articles are
 *  stored under; [group] is a country, "Tech" or the user's own ("Mine", an OPML folder). */
data class Channel(
    val id: String,
    val title: String,
    val url: String,
    val group: String,
    val enabled: Boolean = false,
    val builtIn: Boolean = false,
    val fullText: FullText = FullText.AUTO,
)

/** The channels and which are on, kept as JSON in the app's preferences — so Settings → Backup
 *  carries them with the settings. Built-in channels store only what the user changed (on/off, a
 *  new name, full text); their URLs always come from the [Catalog]. */
object Channels {
    const val MINE = "Mine"
    private const val KEY = "channels"

    private var cached: List<Channel>? = null
    private val listeners = mutableListOf<() -> Unit>()

    fun addListener(listener: () -> Unit) {
        listeners += listener
    }

    fun removeListener(listener: () -> Unit) {
        listeners -= listener
    }

    @Synchronized
    fun all(context: Context): List<Channel> {
        cached?.let { return it }
        val loaded = decode(NinePrefs.of(context).getString(KEY, null))
        cached = loaded
        return loaded
    }

    fun enabled(context: Context): List<Channel> = all(context).filter { it.enabled }

    fun byId(context: Context, id: String): Channel? = all(context).firstOrNull { it.id == id }

    /** The groups in order: the catalog's, then the user's own. */
    fun groups(context: Context): List<String> =
        (Catalog.groups + all(context).map { it.group }).distinct()

    @Synchronized
    fun save(context: Context, channels: List<Channel>) {
        cached = channels
        NinePrefs.of(context).edit().putString(KEY, encode(channels)).apply()
        listeners.toList().forEach { it() }
    }

    fun update(context: Context, channel: Channel) {
        save(context, all(context).map { if (it.id == channel.id) channel else it })
    }

    fun setEnabled(context: Context, id: String, enabled: Boolean) {
        val channel = byId(context, id) ?: return
        update(context, channel.copy(enabled = enabled))
    }

    /** Adds a feed by URL, or switches on the channel that already has it. Returns the channel. */
    fun add(context: Context, url: String, title: String, group: String = MINE): Channel {
        val existing = all(context).firstOrNull { sameUrl(it.url, url) }
        if (existing != null) {
            if (!existing.enabled) update(context, existing.copy(enabled = true))
            return existing.copy(enabled = true)
        }
        val channel = Channel(idFor(url), title.ifBlank { Extractor.hostOf(url) }, url, group.ifBlank { MINE }, enabled = true)
        save(context, all(context) + channel)
        return channel
    }

    fun remove(context: Context, id: String) {
        save(context, all(context).filter { it.id != id || it.builtIn })
    }

    /** Forgets what's cached, after a backup was imported. */
    @Synchronized
    fun reload() {
        cached = null
    }

    fun idFor(url: String): String = "u-" + Integer.toHexString(normalizeUrl(url).hashCode())

    fun sameUrl(a: String, b: String): Boolean = normalizeUrl(a) == normalizeUrl(b)

    private fun normalizeUrl(url: String): String =
        url.trim().lowercase().removePrefix("https://").removePrefix("http://").removePrefix("www.").trimEnd('/')

    // --- JSON ---

    fun decode(json: String?): List<Channel> {
        val saved = HashMap<String, JSONObject>()
        val order = mutableListOf<String>()
        if (json != null) {
            try {
                val array = JSONArray(json)
                for (i in 0 until array.length()) {
                    val o = array.optJSONObject(i) ?: continue
                    val id = o.optString("id").takeIf { it.isNotEmpty() } ?: continue
                    saved[id] = o
                    order += id
                }
            } catch (_: Exception) {
            }
        }
        val out = mutableListOf<Channel>()
        for (builtIn in Catalog.channels) {
            val o = saved[builtIn.id]
            out += if (o == null) builtIn else builtIn.copy(
                enabled = o.optBoolean("enabled", builtIn.enabled),
                title = o.optString("title").ifEmpty { builtIn.title },
                fullText = fullText(o.optString("fullText")),
            )
        }
        for (id in order) {
            if (Catalog.byId(id) != null) continue
            val o = saved.getValue(id)
            val url = o.optString("url").takeIf { it.isNotEmpty() } ?: continue
            out += Channel(id, o.optString("title").ifEmpty { url }, url, o.optString("group").ifEmpty { MINE }, o.optBoolean("enabled", true), false, fullText(o.optString("fullText")))
        }
        return out
    }

    fun encode(channels: List<Channel>): String {
        val array = JSONArray()
        for (c in channels) {
            val o = JSONObject().put("id", c.id).put("enabled", c.enabled)
            val catalog = Catalog.byId(c.id)
            if (catalog == null || c.title != catalog.title) o.put("title", c.title)
            if (c.fullText != FullText.AUTO) o.put("fullText", c.fullText.name)
            if (catalog == null) o.put("url", c.url).put("group", c.group)
            array.put(o)
        }
        return array.toString()
    }

    private fun fullText(name: String): FullText = FullText.entries.firstOrNull { it.name == name } ?: FullText.AUTO
}
