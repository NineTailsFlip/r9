package dev.r9.text

/** An article as R9 shows it: a column of simple blocks, whatever the HTML it came from looked
 *  like. [Cleaner] makes it; the reader draws it. */
sealed interface Block {
    data class Heading(val level: Int, val inlines: List<Inline>) : Block

    data class Paragraph(val inlines: List<Inline>, val kind: Kind = Kind.NORMAL) : Block {
        enum class Kind { NORMAL, CAPTION }
    }

    /** A picture: [width]/[height] as the page gave them (or 0), [link] where it points when that
     *  is a bigger copy of itself. */
    data class Picture(val url: String, val alt: String, val width: Int = 0, val height: Int = 0, val link: String? = null) : Block

    data class Quote(val blocks: List<Block>) : Block

    data class ListBlock(val ordered: Boolean, val start: Int, val items: List<List<Block>>) : Block

    data class Code(val text: String) : Block

    /** A data table, as plain cells; [header] is whether its first row is the column names. */
    data class Table(val rows: List<List<String>>, val header: Boolean) : Block

    data object Rule : Block
}

enum class Style { BOLD, ITALIC, CODE, STRIKE, SUP, SUB }

sealed interface Inline {
    data class Text(val text: String) : Inline
    data class Styled(val style: Style, val children: List<Inline>) : Inline
    data class Link(val url: String, val children: List<Inline>) : Inline
    data object Break : Inline
}

@JvmName("inlinesPlainText")
fun List<Inline>.plainText(): String = buildString { appendPlain(this@plainText) }

private fun StringBuilder.appendPlain(inlines: List<Inline>) {
    for (i in inlines) {
        when (i) {
            is Inline.Text -> append(i.text)
            is Inline.Styled -> appendPlain(i.children)
            is Inline.Link -> appendPlain(i.children)
            Inline.Break -> append('\n')
        }
    }
}

/** The article's text without formatting, one block per paragraph: for tests, the list's
 *  previews and the length checks that decide whether a feed carries whole articles. */
@JvmName("blocksPlainText")
fun List<Block>.plainText(): String = joinToString("\n\n") { it.plainText() }.trim()

fun Block.plainText(): String = when (this) {
    is Block.Heading -> inlines.plainText()
    is Block.Paragraph -> inlines.plainText()
    is Block.Picture -> if (alt.isNotEmpty()) "[$alt]" else "[picture]"
    is Block.Quote -> blocks.plainText()
    is Block.ListBlock -> items.joinToString("\n") { "• " + it.plainText() }
    is Block.Code -> text
    is Block.Table -> rows.joinToString("\n") { it.joinToString(" | ") }
    Block.Rule -> "—"
}

/** The length of the text only (pictures and rules don't count). */
fun List<Block>.textLength(): Int = sumOf {
    when (it) {
        is Block.Picture, Block.Rule -> 0
        else -> it.plainText().length
    }
}
