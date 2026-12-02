package dev.r9.text

import java.nio.ByteBuffer
import java.nio.CharBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction
import org.jsoup.parser.Parser

/** Fixes a run of text the way a careful editor would before it reaches a small screen: entities
 *  that were escaped twice (`&amp;quot;`), text decoded with the wrong charset somewhere upstream
 *  ("РџСЂРёРІРµС‚", "Ð¿Ñ€Ð¸Ð²ÐµÑ‚", "donâ€™t"), invisible characters, runs of spaces, hyphens
 *  standing for dashes, three dots, and the "[...]" feeds end a summary with. */
object Typography {
    private val WINDOWS_1251: Charset = Charset.forName("windows-1251")
    private val WINDOWS_1252: Charset = Charset.forName("windows-1252")

    private val ENTITY = Regex("""&(?:#[0-9]{1,7}|#[xX][0-9a-fA-F]{1,6}|[A-Za-z][A-Za-z0-9]{1,31});""")

    /** UTF-8 Cyrillic read as windows-1251: every letter becomes Р or С and a symbol. */
    private val MOJIBAKE_1251 = Regex("[РС][ЂЃ‚ѓ„…†‡€‰Љ‹ЊЌЋЏђ‘’“”•–—™љ›њќћџЎўЈ¤Ґ¦§Ё©Є«¬®Ї°±Ііґµ¶·ё№є»јЅѕї]")

    /** UTF-8 read as windows-1252: "Ã©", "Ð¿", "â€™". */
    private val MOJIBAKE_1252 = Regex("[ÃÂÐÑâ][\u0080-¿ŒœŠšŸŽžƒˆ˜–—‘-„†-•…‰‹›€™]")

    private val INVISIBLE = Regex("[\u00AD\u200B\u200E\u200F\u2060\uFEFF\u0000-\u0008\u000B\u000C\u000E-\u001F\u007F]")
    private val SPACES = Regex("[ \t\r\n\u00A0\u2000-\u200A\u202F\u205F\u3000]{2,}|[\t\r\n\u2000-\u200A\u205F\u3000]")
    private val HYPHEN_DASH = Regex("""(?<=[\p{L}\p{N}.,!?»")])\s+(?:-|--|―)\s+(?=[\p{L}\p{N}«"(])""")
    private val DOUBLE_HYPHEN = Regex("""(?<=\p{L})--(?=\p{L})""")
    private val DOTS = Regex("""(?<!\.)\.\s?\.\s?\.(?!\.)""")
    private val ELLIPSIS_MARK = Regex("""\s*[\[(]\s*(?:…|\.\.\.)\s*[])]\s*$""")
    private val SPACE_BEFORE_COMMA = Regex("""(?<=\p{L}|\p{N}|[»")])\s+(?=[,.](?:\s|$))""")

    /** Everything below, in order, for a run of text that may still contain line breaks (they
     *  become spaces). */
    fun fix(text: String): String {
        if (text.isEmpty()) return text
        var s = unescapeLeftovers(text)
        s = repairMojibake(s)
        s = INVISIBLE.replace(s, "")
        s = SPACES.replace(s) { m -> if (m.value.all { it == '\u00A0' || it == '\u202F' }) "\u00A0" else " " }
        s = DOUBLE_HYPHEN.replace(s, "—")
        s = HYPHEN_DASH.replace(s, " — ")
        s = ELLIPSIS_MARK.replace(s, "…")
        s = DOTS.replace(s, "…")
        s = SPACE_BEFORE_COMMA.replace(s, "")
        return s
    }

    /** A title or a one-line text: [fix], trimmed. */
    fun line(text: String): String = fix(text).trim()

    /** Entities left in text that was escaped twice: `&amp;quot;` parses to `&quot;`, which is
     *  shown as is unless decoded once more. */
    fun unescapeLeftovers(text: String): String {
        if (text.indexOf('&') < 0) return text
        return ENTITY.replace(text) { m ->
            val decoded = Parser.unescapeEntities(m.value, false)
            if (decoded == m.value) m.value else decoded
        }
    }

    /** Undoes UTF-8 bytes decoded as windows-1251 or windows-1252, when the text has enough of
     *  the tell-tale pairs and re-decoding gives valid UTF-8 — real Russian or French text almost
     *  never does both. */
    fun repairMojibake(text: String): String {
        var s = text
        if (MOJIBAKE_1251.findAll(s).take(2).count() >= 2 || (s.length < 12 && MOJIBAKE_1251.containsMatchIn(s))) {
            redecode(s, WINDOWS_1251)?.let { s = it }
        }
        if (MOJIBAKE_1252.findAll(s).take(2).count() >= 2 || (s.length < 12 && MOJIBAKE_1252.containsMatchIn(s))) {
            redecode(s, WINDOWS_1252)?.let { s = it }
        }
        return s
    }

    private fun redecode(text: String, wrong: Charset): String? {
        return try {
            val bytes = wrong.newEncoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
                .encode(CharBuffer.wrap(text))
            val array = ByteArray(bytes.remaining()).also { bytes.get(it) }
            val fixed = Charsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
                .decode(ByteBuffer.wrap(array))
                .toString()
            if (fixed.length < text.length) fixed else null
        } catch (_: CharacterCodingException) {
            null
        }
    }
}
