package dev.r9

import dev.r9.feed.Channels
import dev.r9.feed.FeedItem
import dev.r9.store.Articles
import dev.r9.store.Db
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

@RunWith(RobolectricTestRunner::class)
class ArticlesTest {
    private val context = RuntimeEnvironment.getApplication()
    private val day = 24 * 3600 * 1000L

    @Before fun setUp() {
        Db.resetForTest()
        context.deleteDatabase(Db.NAME)
        Channels.reload()
    }

    private fun item(n: Int, published: Long?, body: String = "<p>Short $n</p>") =
        FeedItem("guid-$n", "https://example.org/$n", "Title $n", null, published, body, null, null)

    @Test fun storesNewItemsOnce() {
        val now = 1_000 * day
        val ids = Articles.insertNew(context, "phoronix", listOf(item(1, now - 1000), item(2, now - 2000)), now)
        assertEquals(2, ids.size)
        assertEquals(emptyList<Long>(), Articles.insertNew(context, "phoronix", listOf(item(1, now - 1000)), now))
        assertEquals(mapOf("phoronix" to 2), Articles.unreadCounts(context))
        val rows = Articles.list(context, Articles.Filter(feed = "phoronix"))
        assertEquals(listOf("Title 1", "Title 2"), rows.map { it.title })
        assertEquals("Short 1", rows[0].summary)
        // The feed's text was short: the page is wanted. A long one is the whole article.
        assertEquals(Articles.FULL_NONE, Articles.get(context, ids[0])!!.full)
        val long = Articles.insertNew(context, "phoronix", listOf(item(3, now, "<p>" + "Words and more words. ".repeat(80) + "</p>")), now)
        assertEquals(Articles.FULL_IN_FEED, Articles.get(context, long[0])!!.full)
    }

    @Test fun undatedItemsKeepTheFeedsOrder() {
        val now = 1_000 * day
        Articles.insertNew(context, "4pda", listOf(item(1, null), item(2, null), item(3, null)), now)
        assertEquals(listOf("Title 1", "Title 2", "Title 3"), Articles.list(context, Articles.Filter(feed = "4pda")).map { it.title })
    }

    @Test fun marksAndFilters() {
        val now = 1_000 * day
        val ids = Articles.insertNew(context, "phoronix", listOf(item(1, now), item(2, now - 1)), now)
        Articles.insertNew(context, "4pda", listOf(item(3, now - 2)), now)
        Articles.setRead(context, ids[0], true)
        Articles.setSaved(context, ids[1], true)
        assertEquals(listOf("Title 2"), Articles.list(context, Articles.Filter(feed = "phoronix", unreadOnly = true)).map { it.title })
        assertEquals(listOf("Title 1", "Title 2"), Articles.list(context, Articles.Filter(feed = "phoronix", unreadOnly = true, keep = setOf(ids[0]))).map { it.title })
        assertEquals(listOf("Title 2"), Articles.list(context, Articles.Filter(savedOnly = true)).map { it.title })
        assertEquals(3, Articles.list(context, Articles.Filter(feeds = listOf("phoronix", "4pda"))).size)
        Articles.markAllRead(context, null, listOf("phoronix", "4pda"))
        assertEquals(emptyMap<String, Int>(), Articles.unreadCounts(context))
        assertEquals(1, Articles.savedCount(context))
    }

    @Test fun trimKeepsSavedAndRecent() {
        val now = 1_000 * day
        val ids = Articles.insertNew(
            context,
            "phoronix",
            listOf(item(1, now - 1 * day), item(2, now - 20 * day), item(3, now - 20 * day), item(4, now - 40 * day)),
            now,
        )
        Articles.insertNew(context, "u-removed", listOf(item(5, now)), now)
        Articles.setRead(context, ids[1], true)
        Articles.setRead(context, ids[2], true)
        Articles.setSaved(context, ids[2], true)
        Articles.trim(context, Channels.all(context), keepDays = 14, maxBytes = Long.MAX_VALUE, now = now)
        assertTrue(Articles.get(context, ids[0]) != null) // recent
        assertNull(Articles.get(context, ids[1])) // read and old
        assertTrue(Articles.get(context, ids[2]) != null) // saved
        assertNull(Articles.get(context, ids[3])) // unread but very old
        assertTrue(Articles.list(context, Articles.Filter(feed = "u-removed")).isEmpty()) // channel gone
    }

    @Test fun keepsAtMostSoManyPerChannel() {
        val now = 1_000 * day
        Articles.insertNew(context, "phoronix", (1..30).map { item(it, now - it * 1000L) }, now)
        Articles.trim(context, Channels.all(context), keepDays = 14, maxBytes = Long.MAX_VALUE, perFeed = 10, now = now)
        val left = Articles.list(context, Articles.Filter(feed = "phoronix"))
        assertEquals(10, left.size)
        assertEquals("Title 1", left.first().title)
        assertFalse(left.any { it.title == "Title 11" })
    }
}
