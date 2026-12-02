package dev.r9.store

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Handler
import android.os.Looper
import android.util.LruCache
import dev.r9.net.Http
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.Executors

/** The articles' pictures: downloaded once into the app's files (so a downloaded article reads
 *  offline with its pictures), decoded off the main thread at no more than the size they're shown
 *  at, kept in memory for scrolling back, and trimmed oldest-first to their share of the space. */
object Pictures {
    private const val MAX_PICTURE_BYTES = 8 * 1024 * 1024

    private val pool = Executors.newFixedThreadPool(3)
    private val main = Handler(Looper.getMainLooper())
    private val memory = object : LruCache<String, Bitmap>(16 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.byteCount
    }

    fun dir(context: Context): File = File(context.filesDir, "pictures").also { it.mkdirs() }

    fun file(context: Context, url: String): File = File(dir(context), hash(url))

    fun isCached(context: Context, url: String): Boolean = file(context, url).length() > 0

    /** The picture's file, downloading it if needed (blocking). Null when it can't be had. */
    fun download(context: Context, url: String): File? {
        val file = file(context, url)
        if (file.length() > 0) {
            file.setLastModified(System.currentTimeMillis())
            return file
        }
        val result = Http.get(url, maxBytes = MAX_PICTURE_BYTES, accept = "image/webp,image/png,image/jpeg,image/*;q=0.8")
        if (result !is Http.Result.Ok || result.bytes.isEmpty()) return null
        val tmp = File(file.path + ".part")
        tmp.writeBytes(result.bytes)
        return if (tmp.renameTo(file)) file else null
    }

    /** Width and height of a downloaded picture, without decoding it. */
    fun bounds(file: File): Pair<Int, Int>? {
        val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.path, options)
        return if (options.outWidth > 0 && options.outHeight > 0) options.outWidth to options.outHeight else null
    }

    /** Decodes [file] to fit within [maxWidth] × [maxHeight] (never larger than it is). */
    fun decode(file: File, maxWidth: Int, maxHeight: Int): Bitmap? = try {
        decodeOrNull(file, maxWidth, maxHeight)
    } catch (_: Exception) {
        null
    } catch (_: OutOfMemoryError) {
        null
    }

    private fun decodeOrNull(file: File, maxWidth: Int, maxHeight: Int): Bitmap? {
        val (w, h) = bounds(file) ?: return null
        val fit = minOf(maxWidth.toFloat() / w, maxHeight.toFloat() / h, 1f)
        val targetW = (w * fit).toInt()
        val targetH = (h * fit).toInt()
        var sample = 1
        while (w / (sample * 2) >= targetW && h / (sample * 2) >= targetH) sample *= 2
        val bitmap = BitmapFactory.decodeFile(file.path, BitmapFactory.Options().apply { inSampleSize = sample }) ?: return null
        val scale = minOf(maxWidth.toFloat() / bitmap.width, maxHeight.toFloat() / bitmap.height, 1f)
        return if (scale < 1f) {
            Bitmap.createScaledBitmap(bitmap, (bitmap.width * scale).toInt().coerceAtLeast(1), (bitmap.height * scale).toInt().coerceAtLeast(1), true)
        } else {
            bitmap
        }
    }

    /** Loads [url] fitted to [maxWidth] × [maxHeight] and hands it to [done] on the main thread
     *  (null if it can't be loaded). With [allowNetwork] false only a downloaded copy is used. */
    fun load(context: Context, url: String, maxWidth: Int, maxHeight: Int, allowNetwork: Boolean, done: (Bitmap?) -> Unit) {
        val key = "$url@${maxWidth}x$maxHeight"
        memory.get(key)?.let {
            done(it)
            return
        }
        val app = context.applicationContext
        pool.execute {
            val file = if (allowNetwork) download(app, url) else file(app, url).takeIf { it.length() > 0 }
            val bitmap = file?.let { decode(it, maxWidth, maxHeight) }
            if (bitmap != null) memory.put(key, bitmap)
            main.post { done(bitmap) }
        }
    }

    fun size(context: Context): Long = dir(context).listFiles()?.sumOf { it.length() } ?: 0L

    /** Deletes the least recently used pictures until they take at most [maxBytes]. */
    fun trim(context: Context, maxBytes: Long) {
        val files = dir(context).listFiles()?.sortedBy { it.lastModified() } ?: return
        var total = files.sumOf { it.length() }
        for (f in files) {
            if (total <= maxBytes) break
            total -= f.length()
            f.delete()
        }
    }

    fun clear(context: Context) {
        dir(context).listFiles()?.forEach { it.delete() }
        memory.evictAll()
    }

    private fun hash(url: String): String =
        MessageDigest.getInstance("SHA-1").digest(url.toByteArray()).joinToString("") { "%02x".format(it) }
}
