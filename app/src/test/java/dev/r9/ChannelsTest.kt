package dev.r9

import dev.r9.feed.Catalog
import dev.r9.feed.Channel
import dev.r9.feed.Channels
import dev.r9.feed.FullText
import dev.r9.feed.Opml
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

@RunWith(RobolectricTestRunner::class)
class ChannelsTest {
    private val context = RuntimeEnvironment.getApplication()

    @Before fun setUp() {
        Channels.reload()
    }

    @Test fun catalog() {
        val all = Channels.all(context)
        assertEquals(listOf("phoronix", "4pda"), all.filter { it.enabled }.map { it.id })
        assertEquals("https://www.phoronix.com/rss.php", Channels.byId(context, "phoronix")!!.url)
        assertEquals("https://4pda.to/feed/", Channels.byId(context, "4pda")!!.url)
        // Five countries, five channels each, all off.
        for (country in listOf("Russia", "USA", "UK", "Germany", "France")) {
            val members = all.filter { it.group == country }
            assertEquals(country, 5, members.size)
            assertTrue(members.none { it.enabled })
        }
        assertEquals(all.size, all.map { it.id }.toSet().size)
        assertEquals(all.size, all.map { it.url }.toSet().size)
    }

    @Test fun savedAsTheUserLeftThem() {
        Channels.setEnabled(context, "ru-ria", true)
        Channels.setEnabled(context, "phoronix", false)
        val mine = Channels.add(context, "https://example.org/feed.xml", "Example")
        Channels.update(context, mine.copy(fullText = FullText.NEVER))
        Channels.reload()
        val again = Channels.all(context)
        assertTrue(again.first { it.id == "ru-ria" }.enabled)
        assertFalse(again.first { it.id == "phoronix" }.enabled)
        val back = again.first { it.id == mine.id }
        assertEquals(Channel(mine.id, "Example", "https://example.org/feed.xml", Channels.MINE, enabled = true, builtIn = false, fullText = FullText.NEVER), back)
        // Adding the same feed again (another spelling) doesn't duplicate it.
        Channels.add(context, "http://www.example.org/feed.xml/", "Again")
        assertEquals(1, Channels.all(context).count { it.url.contains("example.org") })
        // A built-in can't be removed, only switched off; one's own can.
        Channels.remove(context, "phoronix")
        Channels.remove(context, mine.id)
        assertTrue(Channels.byId(context, "phoronix") != null)
        assertTrue(Channels.byId(context, mine.id) == null)
    }

    @Test fun builtInUrlsComeFromTheCatalog() {
        val stored = """[{"id":"phoronix","enabled":true,"url":"https://old.example/rss"},{"id":"gone","url":"https://x.example/rss","title":"X","group":"Blogs","enabled":false}]"""
        val channels = Channels.decode(stored)
        assertEquals(Catalog.byId("phoronix")!!.url, channels.first { it.id == "phoronix" }.url)
        val gone = channels.first { it.id == "gone" }
        assertEquals("Blogs", gone.group)
        assertFalse(gone.enabled)
        assertEquals(channels, Channels.decode(Channels.encode(channels)))
    }

    @Test fun opmlRoundTrip() {
        val channels = Channels.all(context) + Channel("u-1", "Tom & \"Jerry\"", "https://example.org/rss?a=1&b=2", "Blogs", enabled = true)
        val text = Opml.write(channels)
        val entries = Opml.parse(text)
        assertEquals(channels.size, entries.size)
        val tom = entries.first { it.url == "https://example.org/rss?a=1&b=2" }
        assertEquals("Tom & \"Jerry\"", tom.title)
        assertEquals("Blogs", tom.group)
        assertEquals(channels.filter { !it.enabled }.map { it.url }.toSet(), Opml.offUrls(text))
    }

    @Test fun opmlFromAnotherReader() {
        val text = """<?xml version="1.0"?><opml version="1.0"><head/><body>
            <outline text="Linux"><outline text="Phoronix" type="rss" xmlUrl="https://www.phoronix.com/rss.php"/>
            <outline text="LWN" type="rss" xmlUrl="https://lwn.net/headlines/rss"/></outline>
            <outline text="Loose" type="rss" xmlUrl="https://loose.example/feed"/></body></opml>"""
        val entries = Opml.parse(text)
        assertEquals(listOf("Linux", "Linux", Channels.MINE), entries.map { it.group })
        val start = Channels.all(context).map { if (it.id == "phoronix") it.copy(enabled = false) else it }
        val (merged, added) = Opml.merge(start, entries)
        assertEquals(2, added)
        // Phoronix is the built-in one, switched back on, not a second copy.
        assertEquals(1, merged.count { it.url == "https://www.phoronix.com/rss.php" })
        assertTrue(merged.first { it.id == "phoronix" }.enabled)
        assertEquals("Linux", merged.first { it.title == "LWN" }.group)
    }
}
