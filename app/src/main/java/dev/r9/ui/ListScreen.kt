package dev.r9.ui

import android.content.Context
import android.graphics.Typeface
import android.os.Bundle
import android.text.TextUtils
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import life.furrer.nine.core.settings.openNineSettings
import life.furrer.nine.core.ui.Dimens
import life.furrer.nine.core.ui.HintBar
import life.furrer.nine.core.ui.LongPressKey
import life.furrer.nine.core.ui.MenuItem
import life.furrer.nine.core.ui.MenuSheet
import life.furrer.nine.core.ui.NineActivity
import life.furrer.nine.core.ui.Palette
import life.furrer.nine.core.ui.RowBinder
import life.furrer.nine.core.ui.RowListView
import life.furrer.nine.core.ui.TextRole
import life.furrer.nine.core.ui.applyRole
import life.furrer.nine.core.ui.applyRowSelectionStyle
import life.furrer.nine.core.ui.dp

/** One row of an R9 list: a title and a line under it. [key] keeps the selection on the same
 *  thing when the rows are built again. A [header] row is a group's name: not selectable. An
 *  [unread] row's title is bright; a read one's is dim. [lines] is how many lines the title may
 *  take (articles: 2). */
data class Row(
    val title: String,
    val detail: String = "",
    val key: Any? = null,
    val header: Boolean = false,
    val unread: Boolean = true,
    val lines: Int = 1,
)

/** The shape of every R9 list screen, as W9's and the other Nine apps': a heading, one column of
 *  rows on black, the hint bar, the numbered `*` menu (hold `*`: Settings). Up/Down move,
 *  Left/Right page, OK opens, Back leaves; `1`/`7` jump to the first/last row; a screen adds its
 *  own digits and `#`. */
abstract class ListScreen : NineActivity() {

    protected var rows: List<Row> = emptyList()
        private set
    protected lateinit var rowList: RowListView
    protected lateinit var hintBar: HintBar
    protected lateinit var menuSheet: MenuSheet
    protected lateinit var heading: TextView
    private lateinit var status: TextView
    private lateinit var flash: TextView
    protected lateinit var root: FrameLayout
    private val starKey = LongPressKey(::openMenu) { openNineSettings() }
    private val clearFlash = Runnable { flash.visibility = View.GONE }
    private val storeListener: () -> Unit = { refresh() }

    protected val selectedRow: Row? get() = rows.getOrNull(rowList.selectedIndex)?.takeIf { !it.header }

    abstract val screenTitle: String
    abstract fun buildRows(): List<Row>
    abstract fun hint(row: Row?): String
    abstract fun menuItems(row: Row?): List<MenuItem>
    protected open fun emptyText(): String = ""
    protected open fun onOk(row: Row?) {}
    protected open fun onDigit(digit: Int, row: Row?) {}
    protected open fun onHash(row: Row?) {}

    /** Called while resumed so the screen follows its stores. */
    protected open fun listen(listener: () -> Unit) {}
    protected open fun unlisten(listener: () -> Unit) {}

    private val binder = object : RowBinder {
        override fun rowCount(): Int = rows.size
        override fun createRowView(context: Context): View = RowView(context)
        override fun bind(view: View, index: Int, selected: Boolean) = (view as RowView).bind(rows[index], selected)
        override fun rowHeight(index: Int): Int = rows[index].let {
            when {
                it.header -> 30
                it.lines > 1 -> 74
                it.detail.isEmpty() -> 40
                else -> 54
            }
        }
        override fun isSelectable(index: Int): Boolean = !rows[index].header
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        heading = TextView(this).apply {
            textSize = 13f
            setTextColor(Palette.GRAY_MUTED)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            setPadding(dp(Dimens.SIDE_PADDING_DP), dp(10), dp(Dimens.SIDE_PADDING_DP), dp(4))
        }
        rowList = RowListView(this).apply { setBinder(binder) }
        status = TextView(this).apply {
            textSize = 14f
            gravity = Gravity.CENTER
            setTextColor(Palette.GRAY_DIM)
            setPadding(dp(24), 0, dp(24), 0)
            visibility = View.GONE
        }
        flash = TextView(this).apply {
            textSize = 13f
            setTextColor(Palette.WHITE)
            setBackgroundColor(0xFF1E1E1E.toInt())
            setPadding(dp(Dimens.SIDE_PADDING_DP), dp(8), dp(Dimens.SIDE_PADDING_DP), dp(8))
            visibility = View.GONE
        }
        hintBar = HintBar(this)
        menuSheet = MenuSheet(this)
        val listArea = FrameLayout(this).apply {
            addView(rowList, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
            addView(status, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        }
        val column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(heading)
            addView(listArea, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
            addView(flash)
            addView(hintBar)
        }
        root = FrameLayout(this).apply {
            setBackgroundColor(Palette.BLACK)
            addView(column, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
            addView(menuSheet, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        }
        setContentView(root)
    }

    override fun onResume() {
        super.onResume()
        listen(storeListener)
        refresh()
    }

    override fun onPause() {
        super.onPause()
        unlisten(storeListener)
        starKey.reset()
    }

    /** Builds the rows again, keeping the selection on the same [Row.key]. */
    protected fun refresh() {
        val keep = selectedRow?.key
        rows = buildRows()
        heading.text = screenTitle
        rowList.notifyDataChanged()
        val index = if (keep != null) rows.indexOfFirst { it.key == keep && !it.header } else -1
        if (index >= 0) {
            if (index != rowList.selectedIndex) rowList.setSelectedIndex(index)
        } else if (rows.getOrNull(rowList.selectedIndex)?.header != false) {
            rowList.selectFirstSelectable()
        }
        val empty = emptyText()
        status.text = empty
        status.visibility = if (rows.none { !it.header } && empty.isNotEmpty()) View.VISIBLE else View.GONE
        hintBar.setText(hint(selectedRow))
    }

    protected fun select(key: Any?) {
        val index = rows.indexOfFirst { it.key == key && !it.header }
        if (index >= 0) rowList.setSelectedIndex(index)
        hintBar.setText(hint(selectedRow))
    }

    /** A line over the hint bar for a few seconds. */
    protected fun flash(message: String) {
        flash.text = message
        flash.visibility = View.VISIBLE
        flash.removeCallbacks(clearFlash)
        flash.postDelayed(clearFlash, 2500)
    }

    private fun openMenu() {
        menuSheet.show(menuItems(selectedRow) + MenuItem("Settings") { openNineSettings() })
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (menuSheet.interceptKeyEvent(event)) return true
        if (event.keyCode == KeyEvent.KEYCODE_STAR) {
            when (event.action) {
                KeyEvent.ACTION_DOWN -> starKey.onDown(event.repeatCount)
                KeyEvent.ACTION_UP -> starKey.onUp()
            }
            return true
        }
        if (event.action == KeyEvent.ACTION_UP) {
            return if (handles(event.keyCode)) true else super.dispatchKeyEvent(event)
        }
        if (event.action != KeyEvent.ACTION_DOWN || !handles(event.keyCode)) return super.dispatchKeyEvent(event)
        val first = event.repeatCount == 0
        when (event.keyCode) {
            KeyEvent.KEYCODE_DPAD_UP -> rowList.moveSelection(-1)
            KeyEvent.KEYCODE_DPAD_DOWN -> rowList.moveSelection(1)
            KeyEvent.KEYCODE_DPAD_LEFT -> repeat(PAGE_ROWS) { rowList.moveSelection(-1) }
            KeyEvent.KEYCODE_DPAD_RIGHT -> repeat(PAGE_ROWS) { rowList.moveSelection(1) }
            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER -> if (first) onOk(selectedRow)
            KeyEvent.KEYCODE_BACK -> if (first) finish()
            KeyEvent.KEYCODE_POUND -> if (first) onHash(selectedRow)
            KeyEvent.KEYCODE_1 -> rowList.selectFirstSelectable()
            KeyEvent.KEYCODE_7 -> rowList.selectLastSelectable()
            in KeyEvent.KEYCODE_0..KeyEvent.KEYCODE_9 -> if (first) onDigit(event.keyCode - KeyEvent.KEYCODE_0, selectedRow)
        }
        hintBar.setText(hint(selectedRow))
        return true
    }

    private fun handles(keyCode: Int): Boolean = when (keyCode) {
        KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT,
        KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_BACK, KeyEvent.KEYCODE_POUND,
        in KeyEvent.KEYCODE_0..KeyEvent.KEYCODE_9 -> true
        else -> false
    }

    private class RowView(context: Context) : LinearLayout(context) {
        private val title = TextView(context).apply {
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        private val detail = TextView(context).apply {
            textSize = 12f
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }

        init {
            orientation = VERTICAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(Dimens.SIDE_PADDING_DP), 0, dp(Dimens.SIDE_PADDING_DP), 0)
            addView(title)
            addView(detail)
        }

        fun bind(row: Row, selected: Boolean) {
            title.text = if (row.header) row.title.uppercase() else row.title
            if (row.header) {
                title.applyRole(TextRole.SECTION)
                title.setTypeface(Typeface.create(title.typeface, Typeface.NORMAL))
                title.paintFlags = title.paintFlags and android.graphics.Paint.UNDERLINE_TEXT_FLAG.inv()
                title.maxLines = 1
                detail.visibility = GONE
                setPadding(dp(Dimens.SIDE_PADDING_DP), dp(8), dp(Dimens.SIDE_PADDING_DP), 0)
                return
            }
            setPadding(dp(Dimens.SIDE_PADDING_DP), 0, dp(Dimens.SIDE_PADDING_DP), 0)
            title.textSize = if (row.lines > 1) 15f else 17f
            title.maxLines = row.lines
            title.letterSpacing = 0f
            title.applyRowSelectionStyle(selected)
            title.setTypeface(Typeface.create(title.typeface, if (row.unread) Typeface.BOLD else Typeface.NORMAL))
            if (!row.unread && !selected) title.setTextColor(Palette.GRAY_MUTED)
            detail.text = row.detail
            detail.visibility = if (row.detail.isEmpty()) GONE else VISIBLE
            detail.setTextColor(if (selected) Palette.GRAY_DIM else Palette.GRAY_MUTED)
        }
    }

    companion object {
        const val PAGE_ROWS = 5
    }
}
