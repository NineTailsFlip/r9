package dev.r9

import android.app.Application
import dev.r9.sync.RefreshJob
import io.github.ninetailsflip.update.SetupChoices
import life.furrer.nine.core.KeyHelp
import life.furrer.nine.core.Nine
import life.furrer.nine.core.NineApp
import life.furrer.nine.core.NineSurface

class R9Application : Application() {
    override fun onCreate() {
        super.onCreate()
        Nine.init(r9App)
        SetupChoices.adopt(this)
        RefreshJob.schedule(this)
    }
}

private val r9App = NineApp(
    id = "r9",
    name = "R9",
    tagline = "News feeds on 9 keys",
    settingsActivity = SettingsActivity::class.java,
    websiteUrl = "https://github.com/NineTailsFlip/r9",
    sourceUrl = "https://github.com/NineTailsFlip/r9",
    trackerUrl = "https://github.com/NineTailsFlip/r9/issues",
    surfaces = listOf(
        NineSurface(
            id = "",
            name = "R9",
            introText = """
                R9 ("RSS on 9 keys") reads news feeds — RSS and Atom — on a keypad phone with no
                touchscreen, in the look and with the keys of the Nine apps.

                It comes with Phoronix and 4PDA switched on, and the five main news sites of
                Russia, the USA, the UK, Germany and France to switch on in Channels. Any other
                site's feed can be added by its address, and channels can be imported and
                exported as OPML.

                Articles open in R9's own reader: the text is drawn in the Nine look, not as a web
                page. When a feed carries only a summary, R9 downloads the article's page and keeps
                just the article. On the way it cleans it up: wrong encodings and leftover
                entities, ads, share buttons and "read more" links go; paragraphs, dashes and
                spaces are put right; pictures are fitted to the screen, tables and code laid out
                for its width.

                The channels are checked in the background (Settings → Refresh), and articles are
                downloaded ahead on Wi-Fi to read offline. Saved articles ("#" in the reader) are
                never deleted.
            """.trimIndent(),
            keyMap = listOf(
                KeyHelp("— Channels —", ""),
                KeyHelp("Up / Down", "Move the selection."),
                KeyHelp("Left / Right", "Page up/down."),
                KeyHelp("OK", "Open the channel's articles."),
                KeyHelp("0", "Refresh every channel."),
                KeyHelp("#", "Mark the channel read."),
                KeyHelp("*", "Open the menu: refresh, channels, add a feed, OPML, settings."),
                KeyHelp("Hold *", "Open Settings."),
                KeyHelp("Back", "Leave."),
                KeyHelp("— Articles —", ""),
                KeyHelp("Up / Down, Left / Right", "Move, page."),
                KeyHelp("OK", "Read the article."),
                KeyHelp("5", "Mark read or unread."),
                KeyHelp("#", "Save or unsave."),
                KeyHelp("0", "Refresh."),
                KeyHelp("1 / 7", "First/last article."),
                KeyHelp("*", "Open the menu: mark all read, unread only, refresh."),
                KeyHelp("Back", "Back to the channels."),
                KeyHelp("— Reader —", ""),
                KeyHelp("Up / Down", "Scroll."),
                KeyHelp("2 / 8", "Page up/down."),
                KeyHelp("OK", "Open the selected link or picture; else page down."),
                KeyHelp("4 / 6", "Select the previous/next link or picture."),
                KeyHelp("Left / Right", "Previous/next article."),
                KeyHelp("1 / 7", "Top/end of the article."),
                KeyHelp("3 / 9", "Smaller/larger text."),
                KeyHelp("5", "Mark unread."),
                KeyHelp("#", "Save or unsave."),
                KeyHelp("0", "Open the article's page in the browser."),
                KeyHelp("*", "Open the menu: page or feed text, download again, share, settings."),
                KeyHelp("Back", "Back to the list."),
                KeyHelp("— Picture —", ""),
                KeyHelp("OK / 0", "Zoom in/out."),
                KeyHelp("D-pad", "Move around a zoomed picture; else the previous/next picture."),
                KeyHelp("Back", "Back to the article."),
                KeyHelp("— Channels list —", ""),
                KeyHelp("OK", "Switch the channel on or off."),
                KeyHelp("*", "Add, full text, remove, OPML."),
            ),
        ),
    ),
)
