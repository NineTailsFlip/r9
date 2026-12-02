package dev.r9.ui

import android.app.Activity
import android.content.Intent
import android.widget.Toast
import dev.r9.feed.Channels
import dev.r9.feed.Opml
import dev.r9.text.Encodings
import life.furrer.nine.core.util.Async

/** Exporting the channels to an OPML file and importing one, through Android's file picker, from
 *  any screen that offers it. The screen passes its [Activity.onActivityResult] here. */
object OpmlFlow {
    private const val REQUEST_EXPORT = 9101
    private const val REQUEST_IMPORT = 9102

    fun export(activity: Activity) {
        val intent = Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "text/x-opml"
            putExtra(Intent.EXTRA_TITLE, "r9-channels.opml")
        }
        start(activity, intent, REQUEST_EXPORT)
    }

    fun chooseImport(activity: Activity) {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "*/*"
        }
        start(activity, intent, REQUEST_IMPORT)
    }

    private fun start(activity: Activity, intent: Intent, request: Int) {
        try {
            @Suppress("DEPRECATION")
            activity.startActivityForResult(intent, request)
        } catch (_: Exception) {
            Toast.makeText(activity, "No file picker on this phone", Toast.LENGTH_SHORT).show()
        }
    }

    /** True if the result was ours. [done] runs on the main thread with a line to show. */
    fun handleResult(activity: Activity, requestCode: Int, resultCode: Int, data: Intent?, done: (String) -> Unit): Boolean {
        if (requestCode != REQUEST_EXPORT && requestCode != REQUEST_IMPORT) return false
        val uri = data?.data
        if (resultCode != Activity.RESULT_OK || uri == null) return true
        val app = activity.applicationContext
        if (requestCode == REQUEST_EXPORT) {
            val channels = Channels.all(app)
            Async.run({
                try {
                    app.contentResolver.openOutputStream(uri, "wt")?.use { it.write(Opml.write(channels).toByteArray()) } != null
                } catch (_: Exception) {
                    false
                }
            }) { ok -> done(if (ok) "Exported ${Format.count(channels.size, "channel")}" else "Couldn't write the file") }
        } else {
            Async.run({
                try {
                    val bytes = app.contentResolver.openInputStream(uri)?.use { it.readBytes() } ?: return@run null
                    val text = Encodings.decode(bytes)
                    Opml.parse(text) to Opml.offUrls(text)
                } catch (_: Exception) {
                    null
                }
            }) { parsed ->
                if (parsed == null || parsed.first.isEmpty()) {
                    done("No feeds in that file")
                } else {
                    val (merged, added) = Opml.merge(Channels.all(app), parsed.first, parsed.second)
                    Channels.save(app, merged)
                    done(if (added == 0) "No new channels in that file" else "Added ${Format.count(added, "channel")}")
                }
            }
        }
        return true
    }
}
