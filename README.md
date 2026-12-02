# R9 — news feeds on 9 keys

An RSS and Atom reader with its own article reader, for Android phones with a keypad and no
touchscreen.

[![Build](https://github.com/NineTailsFlip/r9/actions/workflows/build.yml/badge.svg)](https://github.com/NineTailsFlip/r9/actions/workflows/build.yml)
[![Release](https://img.shields.io/github/v/release/NineTailsFlip/r9)](https://github.com/NineTailsFlip/r9/releases/latest)
[![License: GPL-3.0-or-later](https://img.shields.io/badge/license-GPL--3.0--or--later-blue)](LICENSE)

R9 uses the look and the keys of the [Nine suite](https://git.sr.ht/~timofurrer/nine) (L9, C9,
P9, M9): one column on black, a numbered `*` menu and a hint bar. It is part of
[NineTailsFlip](https://github.com/NineTailsFlip), next to [TG9](https://github.com/NineTailsFlip/tg9),
[O9](https://github.com/NineTailsFlip/o9) and [W9](https://github.com/NineTailsFlip/w9).

## Features

- **Channels built in:** Phoronix and 4PDA, switched on from the start, and the five main news
  sites of Russia, the USA, the UK, Germany and France, to switch on with OK in Channels. Any
  other feed can be added by its address — or by a site's address, whose feeds R9 finds — and
  channels import and export as OPML, folders becoming groups.
- **Its own reader:** the article is drawn natively in the Nine look, not shown as a web page.
  When a feed carries only a summary (Phoronix, 4PDA and most news sites), R9 downloads the
  article's page and keeps just the article, with one algorithm for every site (no rules per
  site): the page's blocks are scored the way reading modes do, and the feed's own summary
  anchors the choice — the article is the block that holds it, so a page full of other news
  cards can't win by size. Multi-page articles are joined into one.
- **Text put right before it's shown:** the right encoding whatever the server claims (4PDA's
  windows-1251 too), text that was decoded wrongly upstream repaired ("РџСЂРёРІРµС‚" → "Привет"),
  entities escaped twice decoded, ads, scripts, share bars, "read more" and "Читать далее" links,
  related-articles boxes and tracking pixels removed, paragraphs written as `<br><br>` split,
  spaces, dashes and ellipses tidied, the "[...]" at the end of a summary made "…".
- **Fitted to the screen:** every picture is scaled to the screen's width and the reading area's
  height, so a whole picture is always on screen, and never blown up past its own size; OK opens
  it full screen, where it zooms (benchmark charts become readable) and the D-pad moves around
  it. Tables become one record per row, code wraps, nothing is wider than the screen.
- **Background refresh** with JobScheduler, every 30 minutes to once a day or by hand, on any
  network or Wi-Fi only. Unread counts per channel, mark read (one, a channel, everything),
  unread-only lists.
- **Offline:** whole articles and their pictures are downloaded ahead with each refresh (on
  Wi-Fi by default). Saved articles are kept until unsaved; the rest go after a set number of
  days, and everything stays within a size limit (100 MB by default).
- Settings: refresh, text size (also `3`/`9` in the reader), pictures (shown, on Wi-Fi only, or
  as captions), downloading ahead, storage. Backup exports the channels with the settings.
- **Updates** from GitHub Releases come through the phone's Settings → Updates, with the other
  Nine apps.

## Installation

Download the APK from [Releases](https://github.com/NineTailsFlip/r9/releases/latest) and
install it. On NineTailsFlip's LineageOS, new releases come through the phone's Settings →
Updates, which updates every Nine app from one place; R9 doesn't check for updates itself.

## Usage

| Key | Channels | Articles | Reader |
|---|---|---|---|
| Up / Down | Move | Move | Scroll |
| Left / Right | Page | Page | Previous / next article |
| OK | Open | Read | Open the selected link or picture; else page down |
| `2` / `8` | — | — | Page up / down |
| `4` / `6` | — | — | Select the previous / next link or picture |
| `1` / `7` | First / last | First / last | Top / end |
| `3` / `9` | — | — | Smaller / larger text |
| `5` | — | Read / unread | Mark unread |
| `#` | Mark the channel read (asks) | Save / unsave | Save / unsave |
| `0` | Refresh all | Refresh | Open the page in the browser |
| `*` | Menu: refresh, channels, add a feed, OPML | Menu: mark all read, unread only, whole articles | Menu: page or feed text, download again, share |
| Hold `*` | Settings | Settings | Settings |
| Back | Leave | Back | Back |

In Channels, OK switches the selected channel on or off. A picture opened full screen zooms with
OK and `0`. The full key map is in the app: Settings → About → Key mapping.

Sites that answer automated clients with a "are you human" check get no further: R9 never tries
to get past one. The reader then shows the feed's text and says so; `0` opens the page in the
browser.

## Building

Requirements: JDK 17+, Android SDK (platform 34, build-tools 34).

```bash
git clone --recursive https://github.com/NineTailsFlip/r9.git
cd r9
echo "sdk.dir=$HOME/Library/Android/sdk" > local.properties
./gradlew :app:assembleDebug
```

The APK is `app/build/outputs/apk/debug/app-debug.apk`. Tests (Robolectric: RSS 2.0, RSS 1.0,
Atom, the Phoronix and 4PDA feeds and pages saved as fixtures, encodings, the text cleanup, the
storage, the keys): `./gradlew testDebugUnitTest`.

Releases are built by GitHub Actions from a `v<versionName>` tag — see
[RELEASING.md](https://github.com/NineTailsFlip/.github/blob/main/RELEASING.md).

## Project structure

| Path | What's there |
|---|---|
| `app/src/main/java/dev/r9/feed` | Feeds: the RSS/Atom parser, dates, OPML, the built-in catalog and the channels the user has |
| `app/src/main/java/dev/r9/text` | Turning HTML into readable text: encodings, typography, the cleaner (HTML → blocks), the article extractor for whole pages |
| `app/src/main/java/dev/r9/net` | HTTP: redirects, conditional requests, size limits, recognising a site's browser check |
| `app/src/main/java/dev/r9/store` | The articles (SQLite) and the pictures (files), and keeping them within their space |
| `app/src/main/java/dev/r9/sync` | Refreshing, the background job, downloading whole articles |
| `app/src/main/java/dev/r9/ui` | The channels, articles and channel-list screens, adding a feed |
| `app/src/main/java/dev/r9/read` | The reader and the full-screen picture |
| `nine-core/` | Git submodule: [nine-core](https://github.com/NineTailsFlip/nine-core) — the Nine suite's `core/` and `update/` (the setup's look, and how Settings finds R9's releases). After a change there: `git -C nine-core pull` and commit the pointer |

## Requirements and limitations

- Android 14+ (minSdk 34), as the Nine suite.
- Articles behind a paywall or a browser check show the feed's text only.
- JSON Feed isn't read; RSS 0.9x–2.0, RSS 1.0 and Atom are.
- English only, like the rest of the suite (the articles are in whatever language they're in).

## Contributing

Issues and pull requests are welcome; see
[CONTRIBUTING](https://github.com/NineTailsFlip/.github/blob/main/CONTRIBUTING.md).

## License

GPL-3.0-or-later — see [LICENSE](LICENSE). It includes the Nine suite's `core/`, which is
GPL-3.0. It uses [jsoup](https://jsoup.org) (MIT).
