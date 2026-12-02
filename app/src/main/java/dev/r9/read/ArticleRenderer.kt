package dev.r9.read

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Typeface
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.BackgroundColorSpan
import android.text.style.ForegroundColorSpan
import android.text.style.RelativeSizeSpan
import android.text.style.StrikethroughSpan
import android.text.style.StyleSpan
import android.text.style.SubscriptSpan
import android.text.style.SuperscriptSpan
import android.text.style.TypefaceSpan
import android.text.style.UnderlineSpan
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import dev.r9.text.Block
import dev.r9.text.Inline
import dev.r9.text.Style
import dev.r9.text.plainText
import life.furrer.nine.core.ui.Dimens
import life.furrer.nine.core.ui.Palette
import life.furrer.nine.core.ui.dp

/** The reading view's colours: the suite's black and grays, with pastel accents for what can be
 *  selected, as in O9. */
object Ink {
    const val TEXT = 0xFFD8D8D8.toInt()
    const val QUOTE = 0xFFB4B4B4.toInt()
    const val LINK = 0xFFB9A9F5.toInt()
    const val CODE_TEXT = 0xFFE8BBA6.toInt()
    const val CODE_BACKGROUND = 0xFF1C1C1C.toInt()
    const val PICTURE_BACKGROUND = 0xFF141414.toInt()
    const val NOTICE = 0xFFE8CF8A.toInt()
}

/** What [ArticleRenderer] made of an article: one column of views, and what on it can be
 *  selected. */
class RenderedArticle(val content: LinearLayout, val targets: List<Target>, val pictures: List<Action.Picture>)

/** Draws an article's [Block]s as plain Android views on black, nothing touchable, sized for a
 *  small screen: text wraps at the screen's width, code too (no sideways scrolling a keypad can't
 *  do), tables become one record per row, and every picture is fitted to the screen — never wider
 *  than it, never taller than the reading area, so a whole picture is always on screen at once,
 *  and never blown up beyond its own size.
 *
 *  [loadPicture] fills a picture in later (null when pictures are off: they show as their
 *  caption, which OK still opens). */
class ArticleRenderer(
    private val context: Context,
    private val textSp: Int,
    /** The height of the reading area, in pixels: no picture is taller. */
    private val viewportHeight: Int,
    private val loadPicture: ((url: String, maxWidth: Int, maxHeight: Int, done: (Bitmap?) -> Unit) -> Unit)?,
) {
    private val targets = mutableListOf<Target>()
    private val pictures = mutableListOf<Action.Picture>()
    private val side = context.dp(Dimens.SIDE_PADDING_DP)
    private val screenWidth = context.resources.displayMetrics.widthPixels
    private val density = context.resources.displayMetrics.density

    private class Pending(val start: Int, val end: Int, val action: Action)

    private data class Tone(val color: Int, val sizeSp: Float)

    fun render(meta: String, title: String, notice: String?, blocks: List<Block>): RenderedArticle {
        val column = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(side, context.dp(6), side, context.dp(28))
        }
        column.addView(
            TextView(context).apply {
                text = meta
                textSize = 11f
                setTextColor(Palette.GRAY_MUTED)
            },
        )
        column.addView(
            TextView(context).apply {
                text = title
                textSize = textSp + 4f
                setTextColor(Palette.WHITE)
                setTypeface(typeface, Typeface.BOLD)
                setLineSpacing(0f, 1.05f)
            },
            spaced(2),
        )
        if (notice != null) {
            column.addView(
                TextView(context).apply {
                    text = notice
                    textSize = textSp - 3f
                    setTextColor(Ink.NOTICE)
                },
                spaced(8),
            )
        }
        renderBlocks(column, blocks, Tone(Ink.TEXT, textSp.toFloat()), first = true)
        if (blocks.isEmpty()) {
            column.addView(
                TextView(context).apply {
                    text = "No text in the feed for this article."
                    textSize = textSp - 2f
                    setTextColor(Palette.GRAY_DIM)
                },
                spaced(12),
            )
        }
        return RenderedArticle(column, targets.toList(), pictures.toList())
    }

    private fun spaced(topDp: Int): LinearLayout.LayoutParams =
        LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = context.dp(topDp) }

    private fun textView(tone: Tone): TextView = TextView(context).apply {
        textSize = tone.sizeSp
        setTextColor(tone.color)
        setLineSpacing(0f, 1.15f)
    }

    private fun addText(parent: LinearLayout, sb: SpannableStringBuilder, pending: List<Pending>, tone: Tone, topDp: Int): TextView {
        val view = textView(tone)
        view.setText(sb, TextView.BufferType.SPANNABLE)
        for (p in pending) targets += TextTarget(view, p.start, p.end, p.action)
        parent.addView(view, spaced(topDp))
        return view
    }

    private fun renderBlocks(parent: LinearLayout, blocks: List<Block>, tone: Tone, first: Boolean = false) {
        blocks.forEachIndexed { index, block ->
            val top = if (index == 0 && !first) 0 else 10
            when (block) {
                is Block.Heading -> heading(parent, block, tone, if (index == 0) top else 16)
                is Block.Paragraph -> paragraph(parent, block, tone, top)
                is Block.Picture -> picture(parent, block, if (index == 0 && !first) 0 else 12)
                is Block.Quote -> container(parent, Palette.GRAY_FAINT, top) { renderBlocks(it, block.blocks, tone.copy(color = Ink.QUOTE)) }
                is Block.ListBlock -> list(parent, block, tone, top)
                is Block.Code -> code(parent, block, top)
                is Block.Table -> table(parent, block, tone, top)
                Block.Rule -> View(context).apply { setBackgroundColor(Palette.DIVIDER) }.also {
                    parent.addView(it, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, context.dp(1)).apply { topMargin = context.dp(16); bottomMargin = context.dp(4) })
                }
            }
        }
    }

    private fun heading(parent: LinearLayout, block: Block.Heading, tone: Tone, topDp: Int) {
        val extra = when (block.level) {
            1 -> 4f
            2 -> 3f
            3 -> 2f
            4 -> 1f
            else -> 0f
        }
        val sb = SpannableStringBuilder()
        val pending = mutableListOf<Pending>()
        append(sb, block.inlines, pending, tone)
        val view = addText(parent, sb, pending, tone.copy(color = Palette.WHITE, sizeSp = tone.sizeSp + extra), topDp)
        view.setTypeface(view.typeface, Typeface.BOLD)
    }

    private fun paragraph(parent: LinearLayout, block: Block.Paragraph, tone: Tone, topDp: Int) {
        val sb = SpannableStringBuilder()
        val pending = mutableListOf<Pending>()
        if (block.kind == Block.Paragraph.Kind.CAPTION) {
            append(sb, block.inlines, pending, tone.copy(color = Palette.GRAY_DIM))
            val view = addText(parent, sb, pending, Tone(Palette.GRAY_DIM, tone.sizeSp - 3), 4)
            view.setTypeface(view.typeface, Typeface.ITALIC)
            return
        }
        append(sb, block.inlines, pending, tone)
        addText(parent, sb, pending, tone, topDp)
    }

    /** A picture fitted to the screen: its own size (in the page's pixels, which are dp) when it
     *  fits, else scaled down to the width and to the reading area's height. */
    private fun picture(parent: LinearLayout, block: Block.Picture, topDp: Int) {
        val maxWidth = screenWidth - 2 * side
        val maxHeight = (viewportHeight - context.dp(24)).coerceAtLeast(context.dp(80))
        val action = Action.Picture(block.url, block.link)
        pictures += action
        val load = loadPicture
        if (load == null) {
            caption(parent, block, action, topDp)
            return
        }
        val image = ImageView(context).apply {
            scaleType = ImageView.ScaleType.FIT_CENTER
            val pad = context.dp(2)
            setPadding(pad, pad, pad, pad)
            contentDescription = block.alt
        }
        val frame = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
        }
        // Until it's loaded: the size the page gave it, else a short dark box.
        val (w, h) = fit(block.width, block.height, maxWidth, maxHeight)
        image.setBackgroundColor(Ink.PICTURE_BACKGROUND)
        frame.addView(image, LinearLayout.LayoutParams(if (w > 0) w else maxWidth, if (h > 0) h else context.dp(72)))
        parent.addView(frame, spaced(topDp))
        targets += ViewTarget(image, action)
        load(block.url, maxWidth, maxHeight) { bitmap ->
            if (bitmap == null) {
                image.setBackgroundColor(android.graphics.Color.TRANSPARENT)
                frame.removeView(image)
                val label = textView(Tone(Palette.GRAY_DIM, textSp - 3f)).apply {
                    text = "▣ " + block.alt.ifEmpty { "Picture" } + " (not loaded)"
                    setPadding(context.dp(2), context.dp(2), context.dp(2), context.dp(2))
                }
                frame.addView(label, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
                retarget(image, label, action)
                return@load
            }
            val (fw, fh) = fit(bitmap.width, bitmap.height, maxWidth, maxHeight, decoded = true)
            image.setBackgroundColor(android.graphics.Color.TRANSPARENT)
            image.setImageBitmap(bitmap)
            image.layoutParams = LinearLayout.LayoutParams(fw + image.paddingLeft + image.paddingRight, fh + image.paddingTop + image.paddingBottom)
        }
    }

    /** The view size for a picture of [w] × [h]: page pixels count as dp; a [decoded] bitmap is
     *  already no bigger than the room, so only a small one is scaled up (to its dp size). */
    private fun fit(w: Int, h: Int, maxWidth: Int, maxHeight: Int, decoded: Boolean = false): Pair<Int, Int> {
        if (w <= 0 || h <= 0) return 0 to 0
        val wanted = if (decoded) density.coerceAtLeast(1f) else density
        val scale = minOf(wanted, maxWidth.toFloat() / w, maxHeight.toFloat() / h)
        return (w * scale).toInt().coerceAtLeast(1) to (h * scale).toInt().coerceAtLeast(1)
    }

    private fun retarget(old: View, new: TextView, action: Action) {
        val index = targets.indexOfFirst { it is ViewTarget && it.action === action }
        if (index >= 0) targets[index] = ViewTarget(new, action)
        old.visibility = View.GONE
    }

    private fun caption(parent: LinearLayout, block: Block.Picture, action: Action, topDp: Int) {
        val sb = SpannableStringBuilder("▣ " + block.alt.ifEmpty { "Picture" })
        sb.setSpan(ForegroundColorSpan(Ink.LINK), 0, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        addText(parent, sb, listOf(Pending(0, sb.length, action)), Tone(Palette.GRAY_DIM, textSp - 2f), topDp)
    }

    /** A bar down the left of [build]'s blocks: quotes. */
    private fun container(parent: LinearLayout, barColor: Int, topDp: Int, build: (LinearLayout) -> Unit) {
        val row = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }
        row.addView(View(context).apply { setBackgroundColor(barColor) }, LinearLayout.LayoutParams(context.dp(3), ViewGroup.LayoutParams.MATCH_PARENT))
        val column = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(context.dp(10), context.dp(2), 0, context.dp(4))
        }
        row.addView(column, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        build(column)
        parent.addView(row, spaced(topDp))
    }

    private fun list(parent: LinearLayout, block: Block.ListBlock, tone: Tone, topDp: Int) {
        val column = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        block.items.forEachIndexed { index, item ->
            val row = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }
            val marker = textView(tone.copy(color = Palette.GRAY_DIM)).apply {
                text = if (block.ordered) "${block.start + index}." else "•"
                setPadding(0, 0, context.dp(6), 0)
                minWidth = context.dp(if (block.ordered) 20 else 12)
            }
            row.addView(marker, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            val content = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
            row.addView(content, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            renderBlocks(content, item, tone)
            column.addView(row, spaced(if (index == 0) 0 else 4))
        }
        parent.addView(column, spaced(topDp))
    }

    private fun code(parent: LinearLayout, block: Block.Code, topDp: Int) {
        val view = TextView(context).apply {
            text = block.text
            textSize = (textSp - 4f).coerceAtLeast(10f)
            typeface = Typeface.MONOSPACE
            setTextColor(0xFFCFCFCF.toInt())
            setBackgroundColor(Ink.CODE_BACKGROUND)
            setLineSpacing(0f, 1.05f)
            setPadding(context.dp(6), context.dp(4), context.dp(6), context.dp(6))
        }
        parent.addView(view, spaced(topDp))
    }

    /** A table no wider than the screen: with column names, one record per row ("Name: value"
     *  lines); two columns without names (a spec sheet), "first: second"; else the cells of a row
     *  joined by dots. */
    private fun table(parent: LinearLayout, block: Block.Table, tone: Tone, topDp: Int) {
        val cellTone = tone.copy(sizeSp = tone.sizeSp - 2)
        val sb = SpannableStringBuilder()
        fun key(text: String) {
            val start = sb.length
            sb.append(text).append(": ")
            sb.setSpan(ForegroundColorSpan(Palette.GRAY_DIM), start, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        val columns = block.rows.maxOf { it.size }
        if (block.header && columns >= 2 && block.rows.size >= 2) {
            val names = block.rows.first()
            block.rows.drop(1).forEachIndexed { r, row ->
                if (r > 0) sb.append("\n\n")
                row.forEachIndexed { c, cell ->
                    if (c > 0) sb.append('\n')
                    if (c == 0 && names.getOrNull(0).isNullOrBlank()) {
                        val start = sb.length
                        sb.append(cell)
                        sb.setSpan(StyleSpan(Typeface.BOLD), start, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                    } else {
                        key(names.getOrNull(c)?.ifBlank { null } ?: "${c + 1}")
                        sb.append(cell)
                    }
                }
            }
        } else if (columns == 2) {
            block.rows.forEachIndexed { r, row ->
                if (r > 0) sb.append('\n')
                key(row.getOrElse(0) { "" })
                sb.append(row.getOrElse(1) { "" })
            }
        } else {
            block.rows.forEachIndexed { r, row ->
                if (r > 0) sb.append('\n')
                val start = sb.length
                sb.append(row.filter { it.isNotBlank() }.joinToString(" · "))
                if (r == 0 && block.header) sb.setSpan(StyleSpan(Typeface.BOLD), start, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            }
        }
        container(parent, Palette.DIVIDER, topDp) { addText(it, sb, emptyList(), cellTone, 0) }
    }

    private fun append(sb: SpannableStringBuilder, inlines: List<Inline>, pending: MutableList<Pending>, tone: Tone) {
        for (inline in inlines) {
            when (inline) {
                is Inline.Text -> sb.append(inline.text)
                is Inline.Styled -> {
                    val start = sb.length
                    append(sb, inline.children, pending, tone)
                    if (sb.length == start) continue
                    when (inline.style) {
                        Style.BOLD -> {
                            sb.setSpan(StyleSpan(Typeface.BOLD), start, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                            if (tone.color == Ink.TEXT || tone.color == Ink.QUOTE) sb.setSpan(ForegroundColorSpan(Palette.WHITE), start, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                        }
                        Style.ITALIC -> sb.setSpan(StyleSpan(Typeface.ITALIC), start, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                        Style.STRIKE -> sb.setSpan(StrikethroughSpan(), start, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                        Style.CODE -> {
                            sb.setSpan(BackgroundColorSpan(Ink.CODE_BACKGROUND), start, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                            sb.setSpan(ForegroundColorSpan(Ink.CODE_TEXT), start, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                            sb.setSpan(TypefaceSpan("monospace"), start, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                        }
                        Style.SUP -> {
                            sb.setSpan(SuperscriptSpan(), start, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                            sb.setSpan(RelativeSizeSpan(0.75f), start, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                        }
                        Style.SUB -> {
                            sb.setSpan(SubscriptSpan(), start, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                            sb.setSpan(RelativeSizeSpan(0.75f), start, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                        }
                    }
                }
                is Inline.Link -> {
                    val start = sb.length
                    append(sb, inline.children, pending, tone)
                    if (sb.length == start) sb.append(inline.url)
                    sb.setSpan(ForegroundColorSpan(Ink.LINK), start, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                    sb.setSpan(UnderlineSpan(), start, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                    pending += Pending(start, sb.length, Action.Link(inline.url))
                }
                Inline.Break -> sb.append('\n')
            }
        }
    }

    companion object {
        /** A one-line preview of [blocks], for tests and logs. */
        fun preview(blocks: List<Block>): String = blocks.plainText().take(200)
    }
}
