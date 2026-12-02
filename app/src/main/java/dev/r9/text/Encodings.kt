package dev.r9.text

import java.io.ByteArrayInputStream
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction
import java.util.zip.GZIPInputStream

/** Turns what a server sent into text, whatever it claims. Feeds and pages in the wild lie about
 *  their encoding: 4PDA's feed is windows-1251, some servers say UTF-8 over windows-1251 bytes,
 *  some gzip without saying so. The order: a byte-order mark, then the HTTP header if the bytes
 *  agree with it, then the document's own declaration (`<?xml encoding=…?>`, `<meta charset>`),
 *  then valid UTF-8, then a guess between windows-1251 and windows-1252 from the bytes. */
object Encodings {
    private val WINDOWS_1251: Charset = Charset.forName("windows-1251")
    private val WINDOWS_1252: Charset = Charset.forName("windows-1252")

    private val DECLARED = Regex("""(?:encoding\s*=\s*["']|charset\s*=\s*["']?)([A-Za-z0-9_.:-]+)""", RegexOption.IGNORE_CASE)

    /** Gunzips [bytes] if they are gzip (whether or not the server said so). */
    fun ungzip(bytes: ByteArray): ByteArray {
        if (bytes.size < 2 || bytes[0] != 0x1f.toByte() || bytes[1] != 0x8b.toByte()) return bytes
        return try {
            GZIPInputStream(ByteArrayInputStream(bytes)).use { it.readBytes() }
        } catch (_: Exception) {
            bytes
        }
    }

    fun decode(raw: ByteArray, headerCharset: String? = null): String {
        val bytes = ungzip(raw)
        bom(bytes)?.let { (charset, skip) -> return String(bytes, skip, bytes.size - skip, charset) }
        val header = lookup(headerCharset)
        if (header != null && (header != Charsets.UTF_8 || isUtf8(bytes))) {
            // A header saying UTF-8 over bytes that aren't is a lie told often enough; anything
            // else it says is believed.
            return String(bytes, header)
        }
        val declared = lookup(declaredCharset(bytes))
        if (declared != null && (declared != Charsets.UTF_8 || isUtf8(bytes))) return String(bytes, declared)
        if (isUtf8(bytes)) return String(bytes, Charsets.UTF_8)
        return String(bytes, guessSingleByte(bytes))
    }

    /** The charset a document declares in its first kilobyte, if any. */
    fun declaredCharset(bytes: ByteArray): String? {
        val head = String(bytes, 0, minOf(bytes.size, 2048), Charsets.ISO_8859_1)
        val decl = head.indexOf("<?xml")
        if (decl >= 0) {
            val end = head.indexOf("?>", decl)
            if (end > decl) DECLARED.find(head.substring(decl, end))?.let { return it.groupValues[1] }
        }
        var at = 0
        while (true) {
            val meta = head.indexOf("<meta", at, ignoreCase = true)
            if (meta < 0) return null
            val end = head.indexOf('>', meta)
            if (end < 0) return null
            val tag = head.substring(meta, end)
            if (tag.contains("charset", ignoreCase = true)) DECLARED.find(tag)?.let { return it.groupValues[1] }
            at = end
        }
    }

    fun lookup(name: String?): Charset? {
        val clean = name?.trim()?.trim('"', '\'')?.lowercase() ?: return null
        if (clean.isEmpty()) return null
        val alias = when (clean) {
            "cp1251", "win-1251", "x-cp1251", "windows1251" -> "windows-1251"
            "utf8" -> "UTF-8"
            // Browsers read "latin1" as windows-1252, which is a superset with real quotes.
            "iso-8859-1", "latin1", "us-ascii", "ascii" -> "windows-1252"
            else -> clean
        }
        return try {
            Charset.forName(alias)
        } catch (_: Exception) {
            null
        }
    }

    fun isUtf8(bytes: ByteArray): Boolean = try {
        Charsets.UTF_8.newDecoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)
            .decode(ByteBuffer.wrap(bytes))
        true
    } catch (_: CharacterCodingException) {
        false
    }

    private fun bom(bytes: ByteArray): Pair<Charset, Int>? = when {
        bytes.size >= 3 && bytes[0] == 0xEF.toByte() && bytes[1] == 0xBB.toByte() && bytes[2] == 0xBF.toByte() -> Charsets.UTF_8 to 3
        bytes.size >= 2 && bytes[0] == 0xFE.toByte() && bytes[1] == 0xFF.toByte() -> Charsets.UTF_16BE to 2
        bytes.size >= 2 && bytes[0] == 0xFF.toByte() && bytes[1] == 0xFE.toByte() -> Charsets.UTF_16LE to 2
        else -> null
    }

    /** Cyrillic in windows-1251 is mostly the bytes C0–FF in runs (whole words); Western text in
     *  windows-1252 has them only now and then, between ASCII letters (é, ü). */
    private fun guessSingleByte(bytes: ByteArray): Charset {
        var high = 0
        var runs = 0
        var previousHigh = false
        for (b in bytes) {
            val v = b.toInt() and 0xFF
            val isHigh = v >= 0xC0
            if (isHigh) {
                high++
                if (previousHigh) runs++
            }
            previousHigh = isHigh
        }
        return if (high > 0 && runs * 2 >= high) WINDOWS_1251 else WINDOWS_1252
    }
}
