package dev.r9.ui

import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.text.InputType
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.autofill.AutofillManager
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import dev.r9.feed.Channels
import dev.r9.feed.FeedParser
import dev.r9.net.Http
import dev.r9.sync.Refresher
import dev.r9.text.Encodings
import life.furrer.nine.core.ui.Dimens
import life.furrer.nine.core.ui.HintBar
import life.furrer.nine.core.ui.NineActivity
import life.furrer.nine.core.ui.Palette
import life.furrer.nine.core.ui.applyRowSelectionStyle
import life.furrer.nine.core.ui.dp
import life.furrer.nine.core.util.Async

/** Subscribes to a feed by its address — typed with the phone's keyboard (K9), shared from the
 *  browser, or opened as a feed link. A web page's address works too: R9 looks for the feeds the
 *  page links to and, when there are several, lists them to choose from. */
class AddFeedActivity : NineActivity() {

    private lateinit var editText: EditText
    private lateinit var status: TextView
    private lateinit var choicesView: LinearLayout
    private lateinit var hintBar: HintBar
    private var choices: List<Pair<String, String>> = emptyList()
    private var selected = 0
    private var busy = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val heading = TextView(this).apply {
            text = "Feed or site address"
            textSize = 13f
            setTextColor(Palette.GRAY_MUTED)
            setPadding(dp(Dimens.SIDE_PADDING_DP), dp(16), dp(Dimens.SIDE_PADDING_DP), dp(6))
        }
        editText = EditText(this).apply {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
            setSingleLine()
            textSize = 17f
            setTextColor(Color.WHITE)
            hint = "https://…"
            setHintTextColor(Palette.GRAY_FAINT)
            setPadding(dp(Dimens.SIDE_PADDING_DP), dp(6), dp(Dimens.SIDE_PADDING_DP), dp(6))
            importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO
            setText(savedInstanceState?.getString(STATE_TEXT) ?: incomingUrl() ?: "https://")
            setSelection(text.length)
        }
        status = TextView(this).apply {
            textSize = 14f
            setTextColor(Palette.GRAY_DIM)
            setPadding(dp(Dimens.SIDE_PADDING_DP), dp(12), dp(Dimens.SIDE_PADDING_DP), dp(6))
        }
        choicesView = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        hintBar = HintBar(this).apply { setText("ok add · back cancel") }
        setContentView(
            LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setBackgroundColor(Palette.BLACK)
                importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS
                addView(heading)
                addView(editText, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
                addView(status)
                addView(choicesView)
                addView(View(this@AddFeedActivity), LinearLayout.LayoutParams(0, 0, 1f))
                addView(hintBar)
            },
        )
        editText.requestFocus()
        // Shared or opened from elsewhere: check it straight away.
        if (savedInstanceState == null && incomingUrl() != null) check(editText.text.toString())
    }

    private fun incomingUrl(): String? {
        intent.data?.toString()?.let { return it }
        val text = intent.getStringExtra(Intent.EXTRA_TEXT) ?: return null
        return Regex("https?://\\S+").find(text)?.value
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString(STATE_TEXT, editText.text.toString())
    }

    override fun onDestroy() {
        super.onDestroy()
        getSystemService(AutofillManager::class.java)?.cancel()
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        val down = event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0
        when (event.keyCode) {
            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER -> {
                if (down && !busy) {
                    if (choices.isNotEmpty()) add(choices[selected].first, choices[selected].second) else check(editText.text.toString())
                }
                return true
            }
            KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN -> if (choices.isNotEmpty()) {
                if (event.action == KeyEvent.ACTION_DOWN) {
                    selected = (selected + if (event.keyCode == KeyEvent.KEYCODE_DPAD_UP) -1 else 1).coerceIn(0, choices.size - 1)
                    showChoices()
                }
                return true
            }
            KeyEvent.KEYCODE_BACK -> {
                if (down) {
                    if (choices.isNotEmpty()) {
                        choices = emptyList()
                        showChoices()
                        status.text = ""
                    } else {
                        getSystemService(AutofillManager::class.java)?.cancel()
                        finish()
                    }
                }
                return true
            }
        }
        if (choices.isNotEmpty() && event.action == KeyEvent.ACTION_DOWN) {
            // Typing again: back to the address.
            choices = emptyList()
            showChoices()
        }
        return super.dispatchKeyEvent(event)
    }

    private fun check(input: String) {
        var url = input.trim()
        if (url.isEmpty() || url == "https://" || url == "http://") {
            status.text = "Type an address first."
            return
        }
        if (!url.startsWith("http://") && !url.startsWith("https://")) url = "https://$url"
        busy = true
        status.text = "Checking…"
        Async.run({ inspect(url) }) { result ->
            busy = false
            if (isDestroyed) return@run
            when (result) {
                is Found.Feed -> add(result.url, result.title)
                is Found.Several -> {
                    choices = result.feeds
                    selected = 0
                    status.text = "This site has ${choices.size} feeds. Choose one:"
                    showChoices()
                }
                is Found.Nothing -> status.text = result.message
            }
        }
    }

    private sealed interface Found {
        class Feed(val url: String, val title: String) : Found
        class Several(val feeds: List<Pair<String, String>>) : Found
        class Nothing(val message: String) : Found
    }

    /** What's at [url]: a feed, a page linking to feeds, or neither. Blocking. */
    private fun inspect(url: String, depth: Int = 0): Found {
        return when (val result = Http.get(url, accept = dev.r9.sync.Refresher.FEED_ACCEPT + ", text/html;q=0.8")) {
            is Http.Result.Ok -> {
                val text = Encodings.decode(result.bytes, result.charset)
                if (FeedParser.looksLikeFeed(text)) {
                    try {
                        val feed = FeedParser.parse(text, result.finalUrl)
                        Found.Feed(result.finalUrl, feed.title ?: dev.r9.text.Extractor.hostOf(result.finalUrl))
                    } catch (_: Exception) {
                        Found.Nothing("That looks like a feed but can't be read.")
                    }
                } else {
                    val feeds = FeedParser.discover(text, result.finalUrl)
                    when {
                        feeds.isEmpty() -> Found.Nothing("No feed found at that address.")
                        feeds.size == 1 && depth == 0 -> inspect(feeds[0].first, depth + 1)
                        else -> Found.Several(feeds.map { (u, t) -> u to t.ifEmpty { u } })
                    }
                }
            }
            is Http.Result.Blocked -> Found.Nothing("The site asks for a browser check; R9 can't read it.")
            is Http.Result.Failed -> Found.Nothing("Couldn't open it: ${result.message}")
            Http.Result.NotModified -> Found.Nothing("No answer.")
        }
    }

    private fun add(url: String, title: String) {
        val channel = Channels.add(this, url, title)
        Refresher.start(this, listOf(channel))
        Toast.makeText(this, "Added ${channel.title}", Toast.LENGTH_SHORT).show()
        getSystemService(AutofillManager::class.java)?.cancel()
        finish()
    }

    private fun showChoices() {
        choicesView.removeAllViews()
        choices.forEachIndexed { index, (url, title) ->
            choicesView.addView(
                TextView(this).apply {
                    text = if (title == url) url else "$title\n$url"
                    textSize = 15f
                    maxLines = 2
                    setPadding(dp(Dimens.SIDE_PADDING_DP), dp(4), dp(Dimens.SIDE_PADDING_DP), dp(4))
                    applyRowSelectionStyle(index == selected)
                },
            )
        }
        hintBar.setText(if (choices.isEmpty()) "ok add · back cancel" else "ok add this one · back type again")
    }

    companion object {
        private const val STATE_TEXT = "text"
    }
}
