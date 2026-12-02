package dev.r9

import android.content.Context
import life.furrer.nine.core.prefs.NinePrefs

/** R9's own settings, in the same prefs file as core's so Settings → Backup exports them
 *  together (the channels too, see [dev.r9.feed.Channels]). */
object Prefs {
    private const val KEY_TEXT_SIZE = "text_size"
    private const val KEY_REFRESH_MINUTES = "refresh_minutes"
    private const val KEY_WIFI_ONLY = "refresh_wifi_only"
    private const val KEY_PICTURES = "pictures"
    private const val KEY_PREFETCH = "prefetch_full_text"
    private const val KEY_MARK_READ = "mark_read_on_open"
    private const val KEY_UNREAD_ONLY = "unread_only"
    private const val KEY_KEEP_DAYS = "keep_days"
    private const val KEY_STORAGE_MB = "storage_mb"
    private const val KEY_LAST_REFRESH = "last_refresh"

    const val DEFAULT_TEXT_SIZE = 16
    const val MIN_TEXT_SIZE = 12
    const val MAX_TEXT_SIZE = 26

    /** Minutes between background refreshes; 0 is never. */
    val REFRESH_CHOICES = listOf(0, 30, 60, 120, 240, 480, 1440)
    val KEEP_DAYS_CHOICES = listOf(3, 7, 14, 30, 90)
    val STORAGE_CHOICES = listOf(25, 50, 100, 200, 500)

    enum class Pictures(val label: String) { ON("shown"), WIFI("on Wi-Fi"), OFF("as captions") }

    private fun prefs(context: Context) = NinePrefs.of(context)

    fun textSize(context: Context): Int =
        prefs(context).getInt(KEY_TEXT_SIZE, DEFAULT_TEXT_SIZE).coerceIn(MIN_TEXT_SIZE, MAX_TEXT_SIZE)

    fun setTextSize(context: Context, value: Int) {
        prefs(context).edit().putInt(KEY_TEXT_SIZE, value.coerceIn(MIN_TEXT_SIZE, MAX_TEXT_SIZE)).apply()
    }

    fun refreshMinutes(context: Context): Int = prefs(context).getInt(KEY_REFRESH_MINUTES, 120)

    fun setRefreshMinutes(context: Context, value: Int) {
        prefs(context).edit().putInt(KEY_REFRESH_MINUTES, value).apply()
    }

    /** Background refresh only on Wi-Fi (an unmetered network). Off by default: a keypad phone
     *  is often on mobile data only, and feeds are small. */
    fun wifiOnly(context: Context): Boolean = prefs(context).getBoolean(KEY_WIFI_ONLY, false)

    fun setWifiOnly(context: Context, value: Boolean) {
        prefs(context).edit().putBoolean(KEY_WIFI_ONLY, value).apply()
    }

    fun pictures(context: Context): Pictures =
        prefs(context).getString(KEY_PICTURES, null)?.let { n -> Pictures.entries.firstOrNull { it.name == n } } ?: Pictures.ON

    fun setPictures(context: Context, value: Pictures) {
        prefs(context).edit().putString(KEY_PICTURES, value.name).apply()
    }

    enum class Prefetch(val label: String) { WIFI("on Wi-Fi"), ALWAYS("always"), NEVER("never") }

    /** Download whole articles and their pictures with each refresh, to read them offline. On
     *  Wi-Fi only by default: a page is a hundred times a feed's item. */
    fun prefetch(context: Context): Prefetch =
        prefs(context).getString(KEY_PREFETCH, null)?.let { n -> Prefetch.entries.firstOrNull { it.name == n } } ?: Prefetch.WIFI

    fun setPrefetch(context: Context, value: Prefetch) {
        prefs(context).edit().putString(KEY_PREFETCH, value.name).apply()
    }

    fun markReadOnOpen(context: Context): Boolean = prefs(context).getBoolean(KEY_MARK_READ, true)

    fun setMarkReadOnOpen(context: Context, value: Boolean) {
        prefs(context).edit().putBoolean(KEY_MARK_READ, value).apply()
    }

    /** Article lists show only unread articles (and the ones read in this visit). */
    fun unreadOnly(context: Context): Boolean = prefs(context).getBoolean(KEY_UNREAD_ONLY, false)

    fun setUnreadOnly(context: Context, value: Boolean) {
        prefs(context).edit().putBoolean(KEY_UNREAD_ONLY, value).apply()
    }

    /** Read articles older than this many days are deleted (saved ones never). */
    fun keepDays(context: Context): Int = prefs(context).getInt(KEY_KEEP_DAYS, 14)

    fun setKeepDays(context: Context, value: Int) {
        prefs(context).edit().putInt(KEY_KEEP_DAYS, value).apply()
    }

    /** The most space articles and pictures may take, in megabytes. */
    fun storageMb(context: Context): Int = prefs(context).getInt(KEY_STORAGE_MB, 100)

    fun setStorageMb(context: Context, value: Int) {
        prefs(context).edit().putInt(KEY_STORAGE_MB, value).apply()
    }

    fun lastRefresh(context: Context): Long = prefs(context).getLong(KEY_LAST_REFRESH, 0L)

    fun setLastRefresh(context: Context, value: Long) {
        prefs(context).edit().putLong(KEY_LAST_REFRESH, value).apply()
    }
}
