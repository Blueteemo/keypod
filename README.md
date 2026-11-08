# KeyPod

**The iPod classic, rebuilt for Android phones with real buttons.**

KeyPod is a music player that looks and feels like the iPod classic: the grey title bar,
the blue highlighted menus, the split main menu with album art, the click of the wheel and
the Now Playing screen. It is made for phones you drive with keys instead of your thumb:
Unihertz Titan phones (with Scroll Assist), Android flip phones and keypad "dumbphones".

### [⬇ Download the latest APK](https://github.com/twixxiye/keypod/releases/latest)

Android 8.0 or newer · no account, no ads, no tracking

Pick the build for your phone (they all recognise the keys by themselves, the build only sets the fallback):

| Build | For |
|---|---|
| `KeyPod-x.y.z-titan.apk` | Unihertz Titan phones: keyboard + Scroll Assist (Titan 2, Titan 2 Elite, Pocket, Slim) |
| `KeyPod-x.y.z-keyboard.apk` | Other phones with a QWERTY keyboard, no Scroll Assist |
| `KeyPod-x.y.z-keypad.apk` | Flip and keypad phones with number keys only |

<p>
  <img src="docs/main.png" width="32%" alt="Main menu">
  <img src="docs/search.png" width="32%" alt="Search while you type">
  <img src="docs/now.png" width="32%" alt="Now Playing">
</p>
<p>
  <img src="docs/coverflow.png" width="32%" alt="Cover Flow">
  <img src="docs/radio.png" width="32%" alt="Live radio">
</p>
<p><img src="docs/animations.gif" width="32%" alt="Menus sliding, previews changing, Now Playing opening"></p>
<sub>Screenshots at the Titan 2 Elite's 1080 × 1200 screen.</sub>

## Features

- **iPod classic interface** drawn at real iPod resolution and scaled to any screen. Wide and
  square screens get the classic split main menu; tall keypad screens get a full-width list.
- **The real iPod classic feel**: the main menu's right half previews what you highlight (a
  slowly drifting album-art slideshow, Now Playing, Settings), two-line rows with artwork, the
  tilted Now Playing cover with its reflection, and **Cover Flow** (Music → Cover Flow).
- **iPod animations**: menus slide in and out, the preview pane slides to the new preview, the
  Now Playing cover swings into its tilt, Cover Flow albums turn round to their track list, the
  letter wheel and messages slide up.
- **Your music library**: Artists, Albums, Songs, Playlists, Liked Songs, Recently Played and
  Top 25 Most Played, sorted the iPod way ("The Cure" sits under C).
- **Streaming and search**: YouTube Music's own search while you type: a few of your songs, the
  top artists, the top songs and albums, then All Songs, All Albums, Playlists and Music Videos
  for the same words, each a full list that keeps going with More… at the end.
- **Search by filters**: open Search → Filters (it unfolds in place) and combine Genre, Decade,
  Artist and Most Popular into one list, e.g.
  90s + Rock + Most Popular gives the top rock hits of the 90s, as Songs, Albums, Playlists or
  Music Videos. Songs come from the best playlists made for that mix, taken in turns, with video
  titles cleaned up ("Artist - Song [Official Video]" becomes Song by Artist): hundreds of songs,
  not a handful.
- **Years** (Search / Discover → Filters): From and To rows right in the filters; select steps
  through the decades in place, e.g. From 50s To 70s, or From 90s To 2000s. Show Results then mixes every decade in the range,
  and typed searches only give songs released in those years (dated by Apple's music catalog,
  most popular first, played from YouTube; songs on your phone by their year tag).
- **Songs**, **Albums**, **Playlists** and **Music Videos** each have a search at the top: your own
  first, then YouTube Music's results for that kind, and an "All … for" row with the full paged list.
- **The rest of the iPod library**: Genres, Composers, Compilations, Recently Added (30 days) and
  Smart Playlists (Never Played, Liked Not Played Lately, Most Played, and a list per decade),
  read from your songs' tags.
- **Up Next**: hold select on Now Playing (or the main menu's Up Next) to see the queue, play a
  song from it, move songs up and down, remove them or clear the rest. On tall screens Now Playing
  shows the line being sung and the next songs under the cover.
- **Audiobooks** (Music → Audiobooks): books on your phone (an Audiobooks folder, .m4b files)
  and LibriVox's 20,000 free audiobooks (search, most listened, genres, 12 languages; stream or
  Download Book). Chapters, Continue where you stopped, and the podcast speed.
- **Free ebooks**: Project Gutenberg built in, plus any OPDS catalog you add by its address
  (Free Ebooks → Add Library…). Books open in an iPod-style reader: the wheel scrolls, select turns
  the page, and your page is kept.
- **Search everywhere**: song searches end with rows for podcasts, radio stations, audiobooks and
  films matching the same words.
- **Sound** (Settings → Sound), laid out like Rockbox: Bass, Treble, Balance, Channels (stereo,
  mono, swapped), Equalizer on/off, Equalizer Presets (Rock, Jazz, Classical and 16 more, or follow
  each song's genre), a 10-band Graphic Equalizer you set with the wheel, ReplayGain, and Effects
  (speed, reverb, 8D, stereo width, rain, vinyl).
- **Sleep Timer** (Settings): 15 minutes to 2 hours, or the end of the song, episode or chapter.
- **ListenBrainz** (Settings): enter your token and what you play is shared to your profile.
- **Backup & Restore** (Settings): one zip in Download/KeyPod/Backup with playlists, likes, play
  history, podcast subscriptions, keys, styles and sound; restoring it restarts KeyPod.
- **Home-screen widget**: a whole iPod classic showing the cover, song and progress; MENU opens
  KeyPod, the centre or the screen opens Now Playing, and ⏮ ⏯ ⏭ work even when KeyPod is closed
  (⏯ picks up the last song). Android widgets can't follow a finger round a wheel, so it doesn't
  spin, and it redraws when the song or play/pause changes.
- **Android Auto**: KeyPod shows up in the car with its library and radio.
- **Download arrow**: while anything downloads, ↓ and a percentage (or a count) sit in the title bar.
- **Movies & TV downloads**: hold select on a film → Download picks the best stream by itself,
  with subtitles; series episodes have Download on hold select too. More sources go in Movies & TV
  → Add-ons (any Stremio add-on address).
- **Lyrics offline**: lyrics are kept on the phone once found, so they show in Offline Mode too.
- **One menu for everything**: hold select on any row (song, album, artist, playlist, episode,
  show, station, film) and its cover lifts from where it is (the row or Now Playing's art) and
  flips over to show the menu on its back (with a style, the menu just fades in), always in the same
  order: Play, Shuffle, Play Next, Add to Queue, Add to Playlist, Download, Like, Go to Artist /
  Album, then Rename, Delete or Remove. Every song list starts with Play, Shuffle, Download.
- **Playlists**: New Playlist… at the top; Add to Playlist works for songs, albums, artists and
  playlists, newest-used first. In your playlists, hold select on a song for Remove, Move Up and
  Move Down; on a playlist for Rename and Delete (Undo is at the top of Playlists and in Options).
- **Downloads** (Settings → Downloads): Wi-Fi Only is on by default, and then mobile data is
  never used. Songs, albums, discographies, liked songs, episodes, films and music videos wait
  for Wi-Fi, start by themselves, and stop if the phone falls back to mobile data. The same
  screen lists what is waiting, downloading and saved.
- **Search / Discover** (one menu, built like Levyra's): Search…, Filters, then Genres & Moods
  (YouTube Music's own pages: each has Top Songs drawn from its best playlists, its featured and
  community playlists, albums, and a By Decade list; More Genres has 79 more styles), Charts,
  Decades, New Albums and Home.
- **Downloads**: save a song, an album or a whole playlist as tagged files for offline listening.
- **Liked Songs and downloads at a glance**: song rows show ♥ for liked and ↓ for downloaded songs.
  On Now Playing press **L** to like the song (a heart shows in the title bar) and **K** to
  download it (keypads: **1** and **3**). Settings → **Download Liked Songs** saves every liked
  song automatically, on Wi-Fi only.
- **Offline Mode** (Settings): only music on your phone shows and plays; Discover, Search and
  Radio hide and nothing goes online.
- **Radio**: thousands of live stations by genre or country, favourites, and a list of the songs
  you heard on air (find any of them online with one press).
- **Song menu**: hold select on any song for Play Next, Add to Queue, On-The-Go, Add to Playlist,
  Like, Download, Start Radio and Go to Artist.
- **Now Playing** with album art, track count and progress. The wheel moves through the song
  (the phone's volume buttons do volume, with KeyPod's own volume bar); select switches to
  synced lyrics and back.
- **Quality** (Settings): Audio Quality (Best up to 256k AAC when YouTube offers it, High 128k,
  Data Saver 48k) for streaming and song downloads; Video Downloads up to 4K for music videos
  (above 1080p saved as WebM/VP9). Movies & TV lists every file of a film, best first.
- **Movies & TV** (main menu): search films and series; Free Movies & TV from the Internet
  Archive (feature films, classic TV, cartoons, silent and short films, by genre and decade);
  Stremio add-ons (Cinemeta catalogs and OpenSubtitles come installed, add any other by its
  manifest address). Series open by season and episode. Select a stream to watch full screen
  (kept in shape, carries on where you stopped, subtitles in your language), hold select to
  download it to Movies/KeyPod with its subtitles. Only direct web streams play, not torrents.
- **Artists and discographies**: search shows artists first; an artist page (also Go to Artist)
  lists all Albums and Singles & EPs from YouTube Music, newest first with their years, plus Top
  Songs. Every album opens with Download Album; Download Discography counts the songs and asks
  before fetching every album (Wi-Fi only). Downloads join Music → Albums with their covers.
- **Back to where you picked it**: Now Playing remembers the menus you started the music or
  episode from; Back walks through them again (episode list, show, your search with its
  results, Podcasts), even if you opened Now Playing from the main menu. Podcasts also keeps
  Recent Searches.
- **Options** (hold Back, or a key you bind): Like, Download, the song menu, play controls,
  chapters, Now Playing, Main Menu and Keys, each showing its key, for when you forget them.
- **Keys** (Settings → Controls → Keys, and in Welcome): every action with its key, including
  Like (L / 1), Download (K / 3) and Options; select one and press a new key. Keys you bind
  work on every screen; the default L and K still jump to letters in lists.
- **Podcasts** (main menu): search any show, Top Shows per language/country and category,
  subscribe (New Episodes gathers the latest from all of them), stream or download episodes
  (saved in Podcasts/KeyPod), carry on where you stopped, speed 0.8–2× without chipmunk voices,
  back 15 s / ahead 30 s, chapters (select one to jump; the current one shows on Now Playing)
  and transcripts that follow along like lyrics, for shows that publish them. Shows come from
  Apple's podcast directory and each show's own feed.
- **Lyrics** (select twice on Now Playing): long lines wrap so every word shows; synced lyrics
  glide to the current line, which grows a little and turns blue while sung lines fade to grey.
  Taller screens put the cover on the left and the lyrics beside it. With a Rockbox style the
  lyrics use the theme's font and colours, without animation.
- **Background playback** with lock screen and notification controls; unplugging headphones pauses.
- **Sharp artwork**: streamed covers are fetched at 600 px (Settings → Artwork: Standard 300,
  High 600 or Maximum 1200).
- **Rockbox themes** (Settings → Styles): use themes made for Rockbox iPods. KeyPod reads their
  status bar, menu and Now Playing skins, pictures and bitmap fonts, and keeps its own
  animations. Get Styles lists about 620 iPod Video themes from
  [themes.rockbox.org](https://themes.rockbox.org), most popular first or by year (each year's
  top 30), with previews; pick one to install it. Hold select on a style for **Menus Fit** and **Player Options** (Now Playing as the style
  draws it, with its own Player Fit and settings in a panel underneath, changing live as you
  pick; it follows the menus unless you give it its own):
  - **Adaptive** (the default) places the theme's own parts for your screen's shape, tall or
    wide: parts at the top stay at the top, parts at the bottom go to the bottom, the ones between
    keep their relative place, and the menu area grows. Icons and text keep their pixel size; each
    part carries the bit of background picture behind it, and the picture itself is mirrored past
    its edges or stretched (your choice).
  - **Original** draws the theme exactly as made, scaled, with bands on screens of another shape.
  - **Fill Screen** keeps the theme's frames but makes them as tall as the screen at a quiet row
    in its top, middle and bottom thirds; each third can Stretch, Repeat, use the Background
    Colour or stay Off.
  - **KeyPod Layout** keeps KeyPod's own layout and dresses it in the theme's colours, font,
    selection bar, background picture, battery and play icons and bar pictures.
- **Wheel speed**: spin slowly for one item per click, faster to move up to four items per click; the speed is read continuously, and input that goes missing (a pause or lost touch events) is skipped rather than made up with a jump.
- **Clicker**: the wheel tick sound, switchable in Settings.
- **Welcome steps** on first launch (again any time from Settings → Setup, or skip them), with
  slow fades: KeyPod fades in, then your phone (a Unihertz Titan 2 Elite is recognised and gets
  its tuned setup), wheel type and sensitivity tried out live, keybinds (select an action, press
  its new key), clicker and artwork, a style, music access and notifications, a feature tour,
  and the keys to know.
- **Styles folder**: every style you download or import is kept as a zip in
  Download/KeyPod/Styles, to back up or share; styles in that folder that aren't installed show
  up in Settings → Styles to install again, and Import .zip opens that folder.
- **Learns your phone**: KeyPod recognises Titan, keyboard and keypad phones by itself, and
  Settings → Controls → Learn Keys lets you press each button once to teach it any layout.

## Controls

| Action | Titan (Scroll Assist) | Keyboard | Keypad |
|---|---|---|---|
| Scroll (the wheel) | Scroll Assist, swipe, D-pad | `W` / `S`, D-pad | `2` / `8`, D-pad |
| Select (hold: song menu) | Enter, D-pad centre | Enter | `5`, D-pad centre, Call |
| Menu / back | Backspace, Back | Backspace, Back | `*`, Back, left soft key |
| Play / pause | Space | Space | `#`, right soft key |
| Previous / next | D-pad left / right | `A` / `D` | `4` / `6` |
| Type / jump to letter | letter keys | letter keys (search) | letter wheel in Search |

Turn the wheel by drawing circles with Scroll Assist (or a finger on the screen): clockwise scrolls
down, like the iPod's click wheel, 12 clicks per turn; small wobbles are ignored. Too fast or too slow? Settings → Wheel
Sensitivity (1–10, applies right away). Settings → Controls → Invert Scroll flips it; Wheel: Straight goes back
to plain up/down swipes.

The title bar makes room for the camera: on phones with a notch or a hole in the corner it grows
and moves the title and the battery out of the way.

Phone behaves oddly? **Settings → Controls → Key Test** shows exactly what KeyPod receives from every key,
swipe and scroll, so you can report it in an issue.

Keypad phones type in Search with the iPod's letter wheel: turn to a letter, select to add it, ✓ to
see the results.

## Install

1. Download the APK for your phone from [Releases](https://github.com/twixxiye/keypod/releases/latest).
2. Open it on your phone and allow installing from this source when Android asks.
3. Start KeyPod and allow access to your music.

## Build

JDK 17 and the Android SDK, then:

```
./gradlew assembleRelease
```

The APKs land in `app/build/outputs/apk/<titan|keyboard|keypad>/release/`.

## Licence

The look is redrawn after [ipod-classic-js](https://github.com/tvillarete/ipod-classic-js) (MIT).

GPL-3.0. The playback, streaming, download, lyrics and radio engine is
[ctify](https://github.com/vladbiber/citfy-android)'s, and the YouTube extractor is
[Levyra](https://github.com/LUC4N3X/Levyra-deepsound)'s, both GPL-3.0; see [NOTICE](NOTICE).
The Rockbox theme engine is a Kotlin port of [Rockbox](https://www.rockbox.org)'s skin parser,
renderer and font loader (GPL-2.0-or-later). Themes belong to their authors.
Streaming and downloading from YouTube Music is against YouTube's terms; use it at your own risk.
KeyPod is not affiliated with Apple. iPod is a trademark of Apple Inc.
