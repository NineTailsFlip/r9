package dev.r9.read

import android.graphics.Color
import android.text.Spannable
import android.text.style.BackgroundColorSpan
import android.text.style.ForegroundColorSpan
import android.view.View
import android.widget.TextView
import life.furrer.nine.core.ui.Palette

/** What OK does on a selected target. */
sealed interface Action {
    /** A web link: opens in the browser. */
    data class Link(val url: String) : Action

    /** A picture: opens it full screen, at [full] when the page links a bigger copy. */
    data class Picture(val url: String, val full: String?) : Action
}

/** Something `4`/`6` can select in an article: a link in a run of text, or a whole view (a
 *  picture). Positions are in the article's content coordinates. As O9's reader. */
abstract class Target(val action: Action) {
    abstract fun top(content: View): Int
    abstract fun bottom(content: View): Int
    abstract fun setSelected(selected: Boolean)
}

/** The top of [view] within [content], through any containers between them. */
fun offsetIn(view: View, content: View): Int {
    var y = 0
    var v: View = view
    while (v !== content) {
        y += v.top
        v = v.parent as? View ?: break
    }
    return y
}

class TextTarget(private val view: TextView, private val start: Int, private val end: Int, action: Action) : Target(action) {
    override fun top(content: View): Int {
        val layout = view.layout ?: return offsetIn(view, content)
        return offsetIn(view, content) + view.paddingTop + layout.getLineTop(layout.getLineForOffset(start))
    }

    override fun bottom(content: View): Int {
        val layout = view.layout ?: return offsetIn(view, content) + view.height
        return offsetIn(view, content) + view.paddingTop + layout.getLineBottom(layout.getLineForOffset((end - 1).coerceAtLeast(start)))
    }

    override fun setSelected(selected: Boolean) {
        val text = view.text as? Spannable ?: return
        if (selected) {
            text.setSpan(SELECTED_BACKGROUND, start, end, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
            text.setSpan(SELECTED_FOREGROUND, start, end, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
        } else {
            text.removeSpan(SELECTED_BACKGROUND)
            text.removeSpan(SELECTED_FOREGROUND)
        }
    }

    private companion object {
        // One pair for the whole app: only one target is ever selected.
        val SELECTED_BACKGROUND = BackgroundColorSpan(Palette.WHITE)
        val SELECTED_FOREGROUND = ForegroundColorSpan(Color.BLACK)
    }
}

/** A whole view, framed in white while selected: its own padding is the frame. */
class ViewTarget(private val view: View, action: Action) : Target(action) {
    override fun top(content: View): Int = offsetIn(view, content)

    override fun bottom(content: View): Int = offsetIn(view, content) + view.height

    override fun setSelected(selected: Boolean) {
        view.setBackgroundColor(if (selected) Palette.WHITE else Color.TRANSPARENT)
    }
}
