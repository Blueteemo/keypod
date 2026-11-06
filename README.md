# KeyPod

**The iPod classic, rebuilt for Android phones with real buttons.**

KeyPod is a music player that looks and feels like the iPod classic: the grey title bar,
the blue highlighted menus, the split main menu with album art, the click of the wheel and
the Now Playing screen. It is made for phones you drive with keys instead of your thumb:
Unihertz Titan phones (with Scroll Assist), Android flip phones and keypad "dumbphones".

### [⬇ Download the latest APK](https://github.com/twixxiye/keypod/releases/latest)

Android 5.0 or newer · under 1 MB · no account, no ads, no tracking

<p>
  <img src="docs/main.png" width="32%" alt="Main menu">
  <img src="docs/artists.png" width="32%" alt="Artists">
  <img src="docs/now.png" width="32%" alt="Now Playing">
</p>
<p>
  <img src="docs/titan-square.png" width="32%" alt="Square screen (Unihertz Titan)">
  <img src="docs/portrait.png" width="16%" alt="Tall screen">
</p>

## Features

- **iPod classic interface** drawn at real iPod resolution and scaled to any screen. Wide and
  square screens get the classic split main menu; tall keypad screens get a full-width list.
- **Your music library**: Artists, Albums, Songs, Genres and Playlists, sorted the iPod way
  ("The Cure" sits under C).
- **Shuffle Songs** and an **On-The-Go playlist**: hold select on any song to add it.
- **Now Playing** with album art, track count and progress. The wheel sets the volume; press
  select to scrub through the song instead.
- **Background playback** with lock screen and notification controls; unplugging headphones pauses.
- **Clicker**: the wheel tick sound, switchable in Settings.
- **Light on old phones**: runs in about 25 MB of RAM on a 512 MB Android 5 phone.

Coming next: streaming search, artist pages and Discover (charts, moods, new releases),
downloads with tags and lyrics, and live radio.

## Controls

| Action | Keys |
|---|---|
| Scroll (the wheel) | D-pad up/down, `2` / `8`, Scroll Assist, swipe, mouse wheel |
| Select | D-pad centre, Enter, `5` (hold: add to On-The-Go) |
| Menu / back | Back, `*`, D-pad left |
| Play / pause | `#`, Space, headset button |
| Previous / next | `4` / `6`, D-pad left/right on Now Playing |
| Jump to letter | Any letter key on QWERTY phones |

Phone behaves oddly? **Settings → Key Test** shows exactly what KeyPod receives from every key,
swipe and scroll, so you can report it in an issue.

## Install

1. Download `KeyPod-x.y.z.apk` from [Releases](https://github.com/twixxiye/keypod/releases/latest).
2. Open it on your phone and allow installing from this source when Android asks.
3. Start KeyPod and allow access to your music.

## Build

JDK 17 and the Android SDK, then:

```
./gradlew assembleRelease
```

The APK lands in `app/build/outputs/apk/release/`.

## Licence

GPL-3.0. Parts are adapted from [ctify](https://github.com/vladbiber/citfy-android) and
[Levyra](https://github.com/LUC4N3X/Levyra-deepsound), both GPL-3.0; see [NOTICE](NOTICE).
KeyPod is not affiliated with Apple. iPod is a trademark of Apple Inc.
