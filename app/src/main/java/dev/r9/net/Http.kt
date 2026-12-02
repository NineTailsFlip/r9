package dev.r9.net

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

/** Plain HTTP GETs for feeds, pages and pictures: redirects followed across http/https (which
 *  HttpURLConnection won't do itself), conditional requests for feeds, a size limit, and a word
 *  for a site that answers with a "are you human" check instead of the page (Cloudflare's, 4PDA's
 *  own) — R9 never tries to get past one; the reader offers the browser instead. */
object Http {

    /** Identifies R9 honestly; some sites serve feeds only to a known reader. */
    const val USER_AGENT = "Mozilla/5.0 (Linux; Android 14; Mobile) R9/0.1 (feed reader; +https://github.com/NineTailsFlip/r9)"

    private const val TIMEOUT_MS = 20_000
    private const val MAX_REDIRECTS = 6

    sealed interface Result {
        class Ok(
            val bytes: ByteArray,
            val charset: String?,
            val contentType: String?,
            val finalUrl: String,
            val etag: String?,
            val lastModified: String?,
        ) : Result

        /** The feed hasn't changed since [etag]/[lastModified]. */
        data object NotModified : Result

        /** The site wants a browser check (a captcha or a JavaScript challenge). */
        class Blocked(val url: String) : Result

        class Failed(val message: String, val code: Int = 0) : Result
    }

    fun get(
        url: String,
        etag: String? = null,
        lastModified: String? = null,
        maxBytes: Int = 8 * 1024 * 1024,
        accept: String = "*/*",
    ): Result {
        var current = url
        repeat(MAX_REDIRECTS) {
            val connection = try {
                URL(current).openConnection() as HttpURLConnection
            } catch (e: Exception) {
                return Result.Failed("Bad address")
            }
            try {
                connection.instanceFollowRedirects = false
                connection.connectTimeout = TIMEOUT_MS
                connection.readTimeout = TIMEOUT_MS
                connection.setRequestProperty("User-Agent", USER_AGENT)
                connection.setRequestProperty("Accept", accept)
                connection.setRequestProperty("Accept-Language", "ru,en;q=0.8,de;q=0.6,fr;q=0.6")
                if (etag != null) connection.setRequestProperty("If-None-Match", etag)
                if (lastModified != null) connection.setRequestProperty("If-Modified-Since", lastModified)
                val code = connection.responseCode
                when (code) {
                    301, 302, 303, 307, 308 -> {
                        val location = connection.getHeaderField("Location") ?: return Result.Failed("Redirect without an address", code)
                        current = URL(URL(current), location).toString()
                        return@repeat
                    }
                    304 -> return Result.NotModified
                }
                val stream = if (code >= 400) connection.errorStream else connection.inputStream
                val bytes = stream?.use { readLimited(it, maxBytes) } ?: ByteArray(0)
                if (code >= 400) {
                    return if (isChallenge(code, connection, bytes)) Result.Blocked(current) else Result.Failed(httpMessage(code), code)
                }
                val type = connection.contentType
                return Result.Ok(bytes, charsetOf(type), type, current, connection.getHeaderField("ETag"), connection.getHeaderField("Last-Modified"))
            } catch (e: TooLargeException) {
                return Result.Failed("Too large")
            } catch (e: IOException) {
                return Result.Failed(networkMessage(e))
            } finally {
                connection.disconnect()
            }
        }
        return Result.Failed("Too many redirects")
    }

    private class TooLargeException : IOException()

    private fun readLimited(input: java.io.InputStream, max: Int): ByteArray {
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(16 * 1024)
        while (true) {
            val n = input.read(buffer)
            if (n < 0) break
            out.write(buffer, 0, n)
            if (out.size() > max) throw TooLargeException()
        }
        return out.toByteArray()
    }

    fun charsetOf(contentType: String?): String? =
        contentType?.split(';')?.map { it.trim() }?.firstOrNull { it.startsWith("charset=", true) }
            ?.substringAfter('=')?.trim('"', '\'', ' ')?.takeIf { it.isNotEmpty() }

    /** Cloudflare's "Just a moment…", 4PDA's "Всё в порядке, но…", DDoS-Guard and the like. */
    fun isChallenge(code: Int, connection: HttpURLConnection?, body: ByteArray): Boolean {
        if (code != 403 && code != 429 && code != 503) return false
        if (connection?.getHeaderField("cf-mitigated") != null) return true
        val head = String(body, 0, minOf(body.size, 16 * 1024), Charsets.UTF_8)
        return CHALLENGE_MARKS.any { head.contains(it, ignoreCase = true) }
    }

    private val CHALLENGE_MARKS = listOf(
        "Just a moment", "cf_chl", "challenge-platform", "Attention Required", "DDoS-Guard",
        "Всё в порядке, но", "Все в порядке, но", "captcha", "are you a robot", "Checking your browser",
    )

    private fun httpMessage(code: Int): String = when (code) {
        401, 403 -> "The site refused ($code)"
        404, 410 -> "Not found ($code)"
        429 -> "Too many requests (429)"
        in 500..599 -> "The site has a problem ($code)"
        else -> "Error $code"
    }

    private fun networkMessage(e: IOException): String = when (e) {
        is java.net.UnknownHostException -> "No connection, or no such site"
        is java.net.SocketTimeoutException -> "The site didn't answer"
        is javax.net.ssl.SSLException -> "Secure connection failed"
        else -> e.message?.take(80) ?: "Network error"
    }

    // --- The network ---

    fun isOnline(context: Context): Boolean = capabilities(context)?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) == true

    /** Wi-Fi or another network that isn't counted (Ethernet, an unmetered hotspot). */
    fun isUnmetered(context: Context): Boolean = capabilities(context)?.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED) == true

    private fun capabilities(context: Context): NetworkCapabilities? {
        val cm = context.getSystemService(ConnectivityManager::class.java) ?: return null
        return cm.getNetworkCapabilities(cm.activeNetwork ?: return null)
    }
}
