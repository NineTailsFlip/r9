package dev.r9

import android.app.Activity
import android.os.Looper
import android.view.KeyEvent
import dev.r9.feed.Channels
import dev.r9.feed.FeedItem
import dev.r9.read.ReaderActivity
import dev.r9.store.Articles
import dev.r9.store.Db
import dev.r9.ui.ArticlesActivity
import dev.r9.ui.ChannelsActivity
import dev.r9.ui.FeedsActivity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf

/** The screens' keys: opening a channel and an article, marking read and saved, moving between
 *  articles in the reader, switching channels on and off. */
@RunWith(RobolectricTestRunner::class)
class KeysTest {
    private val context = RuntimeEnvironment.getApplication()
    private lateinit var ids: List<Long>

    @Before fun setUp() {
        Db.resetForTest()
        context.deleteDatabase(Db.NAME)
        Channels.reload()
        // No refresh starts by itself during a test.
        Prefs.setLastRefresh(context, System.currentTimeMillis())
        val now = System.currentTimeMillis()
        // Long enough to be whole articles: the reader doesn't go to the network for them.
        val body = "<p>" + "A sentence of the article, long enough to read. ".repeat(40) + "</p><p><a href=\"https://example.org/more\">A link</a></p>"
        ids = Articles.insertNew(
            context,
            "phoronix",
            (1..3).map { FeedItem("g$it", "https://example.org/$it", "Article $it", "Author", now - it * 60_000L, null, body, null) },
            now,
        )
    }

    private fun press(activity: Activity, keyCode: Int) {
        activity.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, keyCode))
        activity.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_UP, keyCode))
        settle()
    }

    /** Runs what the screens posted, including their background loads. */
    private fun settle(until: () -> Boolean = { true }) {
        val deadline = System.currentTimeMillis() + 5000
        do {
            shadowOf(Looper.getMainLooper()).idle()
            if (until()) {
                Thread.sleep(30)
                shadowOf(Looper.getMainLooper()).idle()
                return
            }
            Thread.sleep(10)
        } while (System.currentTimeMillis() < deadline)
    }

    @Test fun channelsListOpensAChannel() {
        val feeds = Robolectric.buildActivity(FeedsActivity::class.java).setup().get()
        settle()
        // "All" first; Down skips the "Tech" heading to Phoronix.
        press(feeds, KeyEvent.KEYCODE_DPAD_DOWN)
        press(feeds, KeyEvent.KEYCODE_DPAD_CENTER)
        val started = shadowOf(feeds).nextStartedActivity
        assertEquals(ArticlesActivity::class.java.name, started.component?.className)
        assertEquals("phoronix", started.getStringExtra("feed"))
    }

    @Test fun hashMarksAChannelReadAfterAsking() {
        val feeds = Robolectric.buildActivity(FeedsActivity::class.java).setup().get()
        settle()
        press(feeds, KeyEvent.KEYCODE_DPAD_DOWN)
        press(feeds, KeyEvent.KEYCODE_POUND)
        assertEquals(3, Articles.unreadCounts(context)["phoronix"])
        press(feeds, KeyEvent.KEYCODE_1) // the sheet's first answer: "Mark read"
        assertEquals(null, Articles.unreadCounts(context)["phoronix"])
    }

    @Test fun articleListKeys() {
        val list = Robolectric.buildActivity(ArticlesActivity::class.java, ArticlesActivity.intentFor(context, "phoronix")).setup().get()
        settle()
        press(list, KeyEvent.KEYCODE_5)
        assertTrue(Articles.get(context, ids[0])!!.read)
        press(list, KeyEvent.KEYCODE_5)
        assertFalse(Articles.get(context, ids[0])!!.read)
        press(list, KeyEvent.KEYCODE_DPAD_DOWN)
        press(list, KeyEvent.KEYCODE_POUND)
        assertTrue(Articles.get(context, ids[1])!!.saved)
        press(list, KeyEvent.KEYCODE_DPAD_CENTER)
        val started = shadowOf(list).nextStartedActivity
        assertEquals(ReaderActivity::class.java.name, started.component?.className)
        assertEquals(ids, started.getLongArrayExtra("ids")!!.toList())
        assertEquals(1, started.getIntExtra("index", -1))
    }

    @Test fun readerMovesBetweenArticlesAndMarks() {
        val reader = Robolectric.buildActivity(ReaderActivity::class.java, ReaderActivity.intentFor(context, ids.toLongArray(), 0)).setup().get()
        settle { Articles.get(context, ids[0])!!.read }
        assertTrue("opening marks read", Articles.get(context, ids[0])!!.read)
        press(reader, KeyEvent.KEYCODE_DPAD_RIGHT)
        settle { Articles.get(context, ids[1])!!.read }
        assertTrue(Articles.get(context, ids[1])!!.read)
        press(reader, KeyEvent.KEYCODE_POUND)
        assertTrue(Articles.get(context, ids[1])!!.saved)
        press(reader, KeyEvent.KEYCODE_5)
        assertFalse(Articles.get(context, ids[1])!!.read)
        // 6 selects the link; OK opens it in the browser.
        press(reader, KeyEvent.KEYCODE_6)
        press(reader, KeyEvent.KEYCODE_DPAD_CENTER)
        assertEquals("https://example.org/more", shadowOf(reader).nextStartedActivity?.dataString)
        press(reader, KeyEvent.KEYCODE_BACK)
        assertTrue(reader.isFinishing)
        assertEquals(ids[1], shadowOf(reader).resultIntent.getLongExtra(ReaderActivity.RESULT_LAST, -1))
    }

    @Test fun readerTextSizeKeys() {
        val reader = Robolectric.buildActivity(ReaderActivity::class.java, ReaderActivity.intentFor(context, ids.toLongArray(), 0)).setup().get()
        settle { Articles.get(context, ids[0])!!.read }
        val before = Prefs.textSize(context)
        press(reader, KeyEvent.KEYCODE_9)
        assertEquals(before + 1, Prefs.textSize(context))
        press(reader, KeyEvent.KEYCODE_3)
        press(reader, KeyEvent.KEYCODE_3)
        assertEquals(before - 1, Prefs.textSize(context))
    }

    @Test fun okSwitchesAChannelOff() {
        val screen = Robolectric.buildActivity(ChannelsActivity::class.java).setup().get()
        settle()
        assertTrue(Channels.byId(context, "phoronix")!!.enabled)
        press(screen, KeyEvent.KEYCODE_DPAD_CENTER)
        assertFalse(Channels.byId(context, "phoronix")!!.enabled)
    }
}
