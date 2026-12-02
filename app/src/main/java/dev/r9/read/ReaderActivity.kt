package dev.r9.read

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.util.TypedValue
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import dev.r9.Prefs
import dev.r9.feed.Channels
import dev.r9.net.Http
import dev.r9.store.Article
import dev.r9.store.Articles
import dev.r9.store.Pictures
import dev.r9.sync.PageFetcher
import dev.r9.text.Block
import dev.r9.text.Cleaner
import dev.r9.text.Extractor
import dev.r9.ui.Format
import java.util.concurrent.Executors
import life.furrer.nine.core.settings.openNineSettings
import life.furrer.nine.core.ui.Dimens
import life.furrer.nine.core.ui.HintBar
import life.furrer.nine.core.ui.LongPressKey
import life.furrer.nine.core.ui.MenuItem
import life.furrer.nine.core.ui.MenuSheet
import life.furrer.nine.core.ui.NineActivity
import life.furrer.nine.core.ui.Palette
import life.furrer.nine.core.ui.dp
import life.furrer.nine.core.util.Async

/** R9's own reader: one article at a time, drawn natively from its cleaned-up text (no web
 *  page). When the feed gave only a summary, the whole article is downloaded from its page while
 *  the summary is already shown. Left/Right go through the list it was opened from.
 *
 *  Up/Down scroll, `2`/`8` page, OK pages down — or, with a link or picture selected by `4`/`6`,
 *  opens it. */
class ReaderActivity : NineActivity() {

    private class Prepared(val article: Article, val blocks: List<Block>, val channelTitle: String, val fromPage: Boolean)

    private var ids = LongArray(0)
    private var index = 0
    private var article: Article? = null
    private var rendered: RenderedArticle? = null
    private var selected = -1
    private var loadToken = 0
    private var textSize = Prefs.DEFAULT_TEXT_SIZE
    /** Show the feed's own text even when the page was downloaded (the `*` menu's choice). */
    private var feedTextOnly = false
    private var notice: String? = null
    private var downloading = -1L
    private val seen = LinkedHashSet<Long>()

    private lateinit var scrollView: ScrollView
    private lateinit var status: TextView
    private lateinit var hintBar: HintBar
    private lateinit var menuSheet: MenuSheet

    private val starKey = LongPressKey(::openMenu) { openNineSettings() }
    private val clearStatus = Runnable { status.visibility = View.GONE }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        textSize = Prefs.textSize(this)
        ids = intent.getLongArrayExtra(EXTRA_IDS) ?: LongArray(0)
        index = savedInstanceState?.getInt(STATE_INDEX) ?: intent.getIntExtra(EXTRA_INDEX, 0)
        if (ids.isEmpty()) {
            finish()
            return
        }
        index = index.coerceIn(0, ids.size - 1)

        scrollView = ScrollView(this).apply {
            isFocusable = false
            isFocusableInTouchMode = false
            descendantFocusability = ViewGroup.FOCUS_BLOCK_DESCENDANTS
            isVerticalScrollBarEnabled = true
            setBackgroundColor(Palette.BLACK)
        }
        status = TextView(this).apply {
            textSize = 13f
            setTextColor(Palette.WHITE)
            setBackgroundColor(0xFF1E1E1E.toInt())
            setPadding(dp(Dimens.SIDE_PADDING_DP), dp(8), dp(Dimens.SIDE_PADDING_DP), dp(8))
            visibility = View.GONE
        }
        hintBar = HintBar(this)
        menuSheet = MenuSheet(this)
        val column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(scrollView, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
            addView(status)
            addView(hintBar)
        }
        setContentView(
            FrameLayout(this).apply {
                setBackgroundColor(Palette.BLACK)
                addView(column, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
                addView(menuSheet, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
            },
        )
        scrollView.viewTreeObserver.addOnScrollChangedListener { onScrolled() }
        // Laid out first, so pictures know the reading area's height.
        scrollView.post { load(scrollTo = savedInstanceState?.getInt(STATE_SCROLL) ?: 0) }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putInt(STATE_INDEX, index)
        outState.putInt(STATE_SCROLL, scrollView.scrollY)
    }

    override fun onResume() {
        super.onResume()
        if (Prefs.textSize(this) != textSize) {
            textSize = Prefs.textSize(this)
            if (article != null) load(scrollTo = scrollView.scrollY)
        }
        updateHint()
    }

    override fun onPause() {
        super.onPause()
        starKey.reset()
    }

    override fun finish() {
        setResult(RESULT_OK, Intent().putExtra(RESULT_LAST, ids.getOrElse(index) { -1L }).putExtra(RESULT_SEEN, seen.toLongArray()))
        super.finish()
    }

    // --- Loading ---

    private fun load(scrollTo: Int = 0) {
        val id = ids[index]
        val token = ++loadToken
        val app = applicationContext
        val feedOnly = feedTextOnly
        Async.run({ prepare(app, id, feedOnly) }) { prepared ->
            if (token != loadToken || isDestroyed) return@run
            if (prepared == null) {
                showMissing()
                return@run
            }
            show(prepared, scrollTo)
            maybeDownload(prepared.article)
        }
    }

    private fun prepare(context: Context, id: Long, feedOnly: Boolean): Prepared? {
        val article = Articles.get(context, id) ?: return null
        val fromPage = article.full == Articles.FULL_PAGE && article.pageHtml != null && !feedOnly
        val html = if (fromPage) article.pageHtml else article.feedHtml
        val base = if (fromPage) article.pageUrl ?: article.link else article.link
        var blocks = html?.let { Cleaner(base).clean(it, article.title) }.orEmpty()
        // The feed's own picture for the article, when the text has none.
        if (!fromPage && article.image != null && blocks.none { it is Block.Picture }) {
            blocks = listOf(Block.Picture(article.image, "")) + blocks
        }
        val channel = Channels.byId(context, article.feed)?.title ?: article.feed
        return Prepared(article, blocks, channel, fromPage)
    }

    private fun show(prepared: Prepared, scrollTo: Int) {
        val a = prepared.article
        article = a
        selected = -1
        seen += a.id
        if (!a.read && Prefs.markReadOnOpen(this)) Articles.setRead(this, a.id, true)
        val metaParts = mutableListOf(prepared.channelTitle, Format.dateTime(a.published))
        a.author?.takeIf { it.isNotBlank() && it.length < 40 }?.let { metaParts += it }
        if (a.saved) metaParts += "★ saved"
        val position = if (ids.size > 1) "  ${index + 1}/${ids.size}" else ""
        val renderer = ArticleRenderer(this, textSize, scrollView.height.takeIf { it > 0 } ?: resources.displayMetrics.heightPixels, pictureLoader())
        val note = notice ?: when {
            prepared.fromPage -> null
            a.full == Articles.FULL_BLOCKED -> "${hostOf(a)} asks for a browser check, so this is the feed's text only. 0 opens the page in the browser."
            else -> null
        }
        val result = renderer.render(metaParts.joinToString(" · ") + position, a.title, note, prepared.blocks)
        rendered = result
        scrollView.removeAllViews()
        scrollView.addView(result.content)
        scrollView.post {
            scrollView.scrollTo(0, scrollTo)
            updateHint()
        }
    }

    private fun showMissing() {
        article = null
        rendered = null
        scrollView.removeAllViews()
        scrollView.addView(
            TextView(this).apply {
                text = "This article isn't downloaded any more."
                textSize = 15f
                setTextColor(Palette.GRAY_DIM)
                setPadding(dp(24), dp(24), dp(24), dp(24))
            },
        )
        updateHint()
    }

    /** Pictures as Settings want them on this network: shown, or as captions (a downloaded one is
     *  always shown). */
    private fun pictureLoader(): ((String, Int, Int, (android.graphics.Bitmap?) -> Unit) -> Unit)? {
        val network = when (Prefs.pictures(this)) {
            Prefs.Pictures.OFF -> return null
            Prefs.Pictures.WIFI -> Http.isUnmetered(this)
            Prefs.Pictures.ON -> true
        }
        val app = applicationContext
        return { url, w, h, done -> Pictures.load(app, url, w, h, network || Pictures.isCached(app, url), done) }
    }

    /** Downloads the whole article when its channel wants it and it isn't here yet. */
    private fun maybeDownload(a: Article, force: Boolean = false) {
        val channel = Channels.byId(this, a.feed)
        if (!force && (feedTextOnly || !PageFetcher.wants(a, channel))) return
        if (a.link == null || downloading == a.id) return
        if (!Http.isOnline(this)) {
            if (a.full != Articles.FULL_PAGE) flash("Offline: the feed's text only")
            return
        }
        downloading = a.id
        flash("Downloading the whole article…", long = true)
        val app = applicationContext
        val token = loadToken
        downloader.execute {
            val outcome = PageFetcher.fetch(app, a)
            runOnUiThread {
                downloading = -1L
                if (isDestroyed || token != loadToken) return@runOnUiThread
                when (outcome) {
                    PageFetcher.Outcome.Done -> {
                        status.visibility = View.GONE
                        Articles.changed()
                        load(scrollTo = scrollView.scrollY)
                    }
                    PageFetcher.Outcome.NothingMore -> flash("The page has nothing more than the feed")
                    PageFetcher.Outcome.Blocked -> load(scrollTo = scrollView.scrollY)
                    is PageFetcher.Outcome.Failed -> flash("Couldn't download the article: ${outcome.message}")
                }
            }
        }
    }

    private fun hostOf(a: Article): String = Extractor.hostOf(a.link ?: "")

    // --- Moving around ---

    private fun lineStep(): Int =
        (TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, textSize.toFloat(), resources.displayMetrics) * 1.3f * 3).toInt()

    private fun pageStep(): Int = (scrollView.height - dp(36)).coerceAtLeast(lineStep())

    private fun scrollBy(dy: Int, smooth: Boolean) {
        if (smooth) scrollView.smoothScrollBy(0, dy) else scrollView.scrollBy(0, dy)
    }

    private fun atEnd(): Boolean {
        val child = scrollView.getChildAt(0) ?: return true
        return scrollView.scrollY + scrollView.height >= child.height - dp(4)
    }

    private fun onScrolled() {
        val r = rendered ?: return
        val target = r.targets.getOrNull(selected) ?: return
        if (!isOnScreen(target)) select(-1)
    }

    private fun isOnScreen(target: Target): Boolean {
        val content = rendered?.content ?: return false
        val top = target.top(content)
        val bottom = target.bottom(content)
        return bottom > scrollView.scrollY && top < scrollView.scrollY + scrollView.height
    }

    /** The next link or picture in [direction]: the neighbour of the selected one, else the first
     *  one on screen from that side; one just off screen is scrolled to. As O9's reader. */
    private fun moveTarget(direction: Int) {
        val r = rendered ?: return
        val all = r.targets
        if (all.isEmpty()) {
            flash("No links or pictures in this article")
            return
        }
        val content = r.content
        val viewTop = scrollView.scrollY
        val viewBottom = viewTop + scrollView.height
        val position = if (selected >= 0 && isOnScreen(all[selected])) {
            selected + direction
        } else if (direction > 0) {
            all.indexOfFirst { it.bottom(content) > viewTop }
        } else {
            all.indexOfLast { it.top(content) < viewBottom }
        }
        val target = all.getOrNull(position) ?: return
        val top = target.top(content)
        val bottom = target.bottom(content)
        val reach = scrollView.height / 2
        val near = isOnScreen(target) || (direction > 0 && top < viewBottom + reach) || (direction < 0 && bottom > viewTop - reach)
        if (!near) return
        select(position)
        if (top < viewTop || bottom > viewBottom) {
            val y = if (top < viewTop) top - dp(24) else minOf(top - dp(24), bottom - scrollView.height + dp(24))
            scrollView.scrollTo(0, y.coerceAtLeast(0))
        }
    }

    private fun select(i: Int) {
        val targets = rendered?.targets ?: return
        if (i == selected) return
        targets.getOrNull(selected)?.setSelected(false)
        selected = i
        targets.getOrNull(selected)?.setSelected(true)
        updateHint()
    }

    private fun go(step: Int) {
        val next = index + step
        if (next !in ids.indices) {
            flash(if (step > 0) "That was the last article" else "This is the first article")
            return
        }
        index = next
        feedTextOnly = false
        notice = null
        load()
    }

    // --- Opening ---

    private fun activate(): Boolean {
        val target = rendered?.targets?.getOrNull(selected) ?: return false
        when (val action = target.action) {
            is Action.Link -> openUrl(action.url)
            is Action.Picture -> openPicture(action)
        }
        return true
    }

    private fun openPicture(action: Action.Picture) {
        val all = rendered?.pictures.orEmpty()
        val at = all.indexOf(action).coerceAtLeast(0)
        startActivity(PictureActivity.intentFor(this, all.map { it.full ?: it.url }, all.map { it.url }, at))
    }

    private fun openUrl(url: String) {
        try {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addCategory(Intent.CATEGORY_BROWSABLE))
        } catch (_: ActivityNotFoundException) {
            flash("No app on this phone opens web pages")
        }
    }

    private fun share() {
        val a = article ?: return
        val link = a.link ?: return
        try {
            startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_SUBJECT, a.title).putExtra(Intent.EXTRA_TEXT, "${a.title}\n$link"), "Share"))
        } catch (_: ActivityNotFoundException) {
            flash("No app to share with")
        }
    }

    private fun toggleSaved() {
        val a = article ?: return
        Articles.setSaved(this, a.id, !a.saved)
        article = a.copy(saved = !a.saved)
        flash(if (a.saved) "Not saved any more" else "Saved: kept until you unsave it")
    }

    private fun markUnread() {
        val a = article ?: return
        Articles.setRead(this, a.id, false)
        flash("Marked unread")
    }

    private fun changeTextSize(delta: Int) {
        val next = (textSize + delta).coerceIn(Prefs.MIN_TEXT_SIZE, Prefs.MAX_TEXT_SIZE)
        if (next == textSize) return
        val child = scrollView.getChildAt(0)
        val fraction = if (child != null && child.height > 0) scrollView.scrollY.toFloat() / child.height else 0f
        textSize = next
        Prefs.setTextSize(this, next)
        load()
        scrollView.postDelayed({ scrollView.getChildAt(0)?.let { scrollView.scrollTo(0, (it.height * fraction).toInt()) } }, 150)
        flash("Text size $next")
    }

    private fun flash(message: String, long: Boolean = false) {
        status.text = message
        status.visibility = View.VISIBLE
        status.removeCallbacks(clearStatus)
        status.postDelayed(clearStatus, if (long) 15_000 else 2500)
    }

    // --- Keys ---

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        if (menuSheet.handleKeyDown(keyCode, event)) return true
        val repeat = event.repeatCount > 0
        when (keyCode) {
            KeyEvent.KEYCODE_DPAD_UP -> scrollBy(-lineStep(), !repeat)
            KeyEvent.KEYCODE_DPAD_DOWN -> scrollBy(lineStep(), !repeat)
            KeyEvent.KEYCODE_DPAD_LEFT -> if (!repeat) go(-1)
            KeyEvent.KEYCODE_DPAD_RIGHT -> if (!repeat) go(1)
            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER -> if (!repeat && !activate()) {
                if (atEnd()) go(1) else scrollBy(pageStep(), true)
            }
            KeyEvent.KEYCODE_2 -> scrollBy(-pageStep(), !repeat)
            KeyEvent.KEYCODE_8 -> scrollBy(pageStep(), !repeat)
            KeyEvent.KEYCODE_4 -> moveTarget(-1)
            KeyEvent.KEYCODE_6 -> moveTarget(1)
            KeyEvent.KEYCODE_1 -> scrollView.scrollTo(0, 0)
            KeyEvent.KEYCODE_7 -> scrollView.scrollTo(0, scrollView.getChildAt(0)?.height ?: 0)
            KeyEvent.KEYCODE_3 -> if (!repeat) changeTextSize(-1)
            KeyEvent.KEYCODE_9 -> if (!repeat) changeTextSize(1)
            KeyEvent.KEYCODE_5 -> if (!repeat) markUnread()
            KeyEvent.KEYCODE_0 -> if (!repeat) article?.link?.let { openUrl(it) }
            KeyEvent.KEYCODE_POUND -> if (!repeat) toggleSaved()
            KeyEvent.KEYCODE_STAR -> {
                starKey.onDown(event.repeatCount)
                return true
            }
            KeyEvent.KEYCODE_BACK -> if (!repeat) finish()
            else -> return super.onKeyDown(keyCode, event)
        }
        return true
    }

    override fun onKeyUp(keyCode: Int, event: KeyEvent): Boolean {
        if (keyCode == KeyEvent.KEYCODE_STAR) {
            starKey.onUp()
            return true
        }
        return super.onKeyUp(keyCode, event)
    }

    private fun updateHint() {
        val action = rendered?.targets?.getOrNull(selected)?.action
        hintBar.setText(
            when (action) {
                is Action.Link -> "ok open link · 4 6 links · ‹ › articles"
                is Action.Picture -> "ok picture · 4 6 links · ‹ › articles"
                null -> "ok page · ‹ › articles · # save · * menu"
            },
        )
    }

    private fun openMenu() {
        val a = article
        val items = mutableListOf<MenuItem>()
        if (a != null) {
            items += MenuItem("Open the page in the browser", enabled = a.link != null) { a.link?.let { openUrl(it) } }
            items += MenuItem(if (a.saved) "Unsave" else "Save (keep offline)") { toggleSaved() }
            items += MenuItem("Mark unread") { markUnread() }
            if (a.full == Articles.FULL_PAGE) {
                items += MenuItem(if (feedTextOnly) "Show the whole article" else "Show the feed's text only") {
                    feedTextOnly = !feedTextOnly
                    load()
                }
            }
            items += MenuItem("Download the article again", enabled = a.link != null) {
                feedTextOnly = false
                maybeDownload(a, force = true)
            }
            items += MenuItem("Share the link", enabled = a.link != null) { share() }
        }
        items += MenuItem("Larger text") { changeTextSize(1) }
        items += MenuItem("Smaller text") { changeTextSize(-1) }
        items += MenuItem("Settings") { openNineSettings() }
        menuSheet.show(items)
    }

    companion object {
        private const val EXTRA_IDS = "ids"
        private const val EXTRA_INDEX = "index"
        private const val STATE_INDEX = "index"
        private const val STATE_SCROLL = "scroll"
        const val RESULT_LAST = "last"
        const val RESULT_SEEN = "seen"

        private val downloader = Executors.newSingleThreadExecutor()

        fun intentFor(context: Context, ids: LongArray, index: Int): Intent =
            Intent(context, ReaderActivity::class.java).putExtra(EXTRA_IDS, ids).putExtra(EXTRA_INDEX, index)
    }
}
