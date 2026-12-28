<div align="center">
  <img src="docs/readme/hear-icon.svg" alt="Hear app icon" width="96">
  <h1>Hear</h1>
  <p><strong>A fast, native Android music player built with Kotlin, Jetpack Compose, and Media3.</strong></p>

  <p>
    <img src="https://img.shields.io/badge/platform-Android%208.0%2B-333?style=flat-square" alt="Platform: Android 8.0 or later">
    <img src="https://img.shields.io/badge/abi-arm64--v8a-333?style=flat-square" alt="ABI: arm64-v8a">
    <img src="https://img.shields.io/badge/license-GPL--3.0-333?style=flat-square" alt="License: GPL-3.0">
  </p>

  <p>
    <a href="#overview">Overview</a> ·
    <a href="#features">Features</a> ·
    <a href="#hear-customizations">Customizations</a> ·
    <a href="#modules">Modules</a> ·
    <a href="#building-from-source">Build from source</a> ·
    <a href="#license">License</a>
  </p>
</div>

## Overview

Hear is a native Android YouTube Music client (`app.hear.music`). Every screen is rendered in Jetpack Compose and audio is played through Media3 ExoPlayer—no embedded web wrapper for browsing, no ads, and no analytics.

| | Hear |
| --- | --- |
| Package ID | `app.hear.music` |
| Release APK | ~5.1 MB (`arm64-v8a`, R8 minified, resource-shrunk) |
| Minimum Android | Android 8.0 (API 26) |
| Target Android | Android 17 (API 37) |
| UI & Audio | Kotlin, Jetpack Compose, Media3 ExoPlayer |
| Analytics / Ads | None |

## Hear Customizations

- **Hear identity & icons:** Custom headphones/ear-spiral launcher and monochrome marks (`#FF2D37` on `#0C0A0E`), plus a lightweight wave playback icon.
- **Greeting header & custom pull-to-refresh:** `HEAR` eyebrow with time-of-day greetings (`Good morning` / `Good afternoon` / `Good evening` / `Late night listening`) and a custom canvas pull-to-refresh animation that stays hidden at rest.
- **Ambient cover-art glow:** Subtle dark backdrop lights driven by the active song's cover colors across pages (idle when paused or covered).
- **Smooth full-card mini-player progress:** Translucent full-card progress fill interpolated per frame while playing, replacing the thin bottom bar.
- **Offline & reconnect video banners:** Transparent blended `hear_offline.mp4` and `hear_reconnect.mp4` top banners with rotating, lighthearted status messages. Automatically hides the pull-to-refresh mark during reconnect refreshes.
- **Notification & battery tuning:** Resized media notification controls with Shuffle hidden by default (keeping Like and Repeat), dynamic local vs. network wake mode, and a 30-second playback state save interval.
- **Clean home & about experience:** Removed onboarding walkthrough overlay and streamlined the About page.

## Features

**Listening & Library**
- **Personalized Home & Explore:** Quick picks, mixes, mood filters, pinned speed dial, charts, new releases, and customizable Home section ordering.
- **Search & link handling:** Songs, videos, albums, artists, and playlists, plus opening links from YouTube Music, YouTube, Spotify, Apple Music, Shazam, and TikTok.
- **Library & offline downloads:** Liked songs, playlists, albums, artists, uploads, and listening history. Works signed out with local likes/playlists. Download songs, albums, and playlists in AAC or Opus.
- **Playlist import/export:** Import from Spotify (account sign-in or public links), CSV, M3U, and Apple Music XML; export as M3U or CSV.

**Playback & Sound**
- **Full playback controls:** Song radio, shuffle, smart shuffle, repeat, A–B repeat, autoplay, gapless playback, 1–12s crossfade, skip silence, and sleep timer (fade-out or end-of-song).
- **10-band equalizer & effects:** Presets, custom curves, AutoEq headphone profiles, per-device EQ profiles, loudness normalization, crossfeed, mono/balance, speed/pitch control, transpose, and reverb.
- **Audio quality & recovery:** Configurable Wi-Fi/mobile quality, data saver, persistent queue/position restoration, and automatic connectivity recovery.
- **Audio version matching & SponsorBlock:** Prefer album audio over music videos and optionally skip non-music segments.

**Lyrics & Extras**
- **Word-synced lyrics:** Multiple lyrics providers with custom ordering, manual search, romanization, translation, timing offsets, landscape mode, and shareable lyric cards.
- **Casting & listening together:** Cast over Chromecast, DLNA, and FCast, or host/join a Jam session.
- **Android integration:** Media controls, home screen widgets, Quick Settings tiles, Android Auto, listening stats, scheduled local backups, and Last.fm/ListenBrainz scrobbling.

## Modules

| Module | Purpose |
| --- | --- |
| `app` | Jetpack Compose UI, screens, widgets, and app wiring |
| `innertube` | YouTube Music API client, response parsing, lyrics, and scrobbling |
| `player` | Media3 ExoPlayer playback service, caching, queue, and audio effects |
| `cast` | Chromecast, DLNA, and FCast output support |
| `jam` | Listen-together session sync client |
| `link` | Encrypted desktop companion connection |
| `solver` | Embedded QuickJS stream challenge solver |

## Building from Source

### Prerequisites
- JDK 21 or newer
- Android SDK platform `37.2`
- Android NDK `27.1.12297006`
- `local.properties` pointing `sdk.dir` to your Android SDK (or `ANDROID_HOME` set)

### Build APKs

```sh
./gradlew assembleDebug
./gradlew :app:assembleRelease --no-daemon --max-workers=2
```

On Windows PowerShell:

```powershell
.\gradlew.bat :app:assembleRelease --no-daemon --max-workers=2
```

Output APKs are written to `app/build/outputs/apk/`.

### Signing

Create an untracked `keystore.properties` in the repository root to sign release builds with your own key:

```properties
storeFile=release.jks
storePassword=...
keyAlias=release
keyPassword=...
```

Without `keystore.properties`, release builds fall back to the debug key for local testing.

### Optional Build Environment Variables

- `YTM_LASTFM_API_KEY` and `YTM_LASTFM_API_SECRET` — enables Last.fm scrobbling when provided at build time.
- `LYRICS_PROXY_KEY` — optional proxy key (omitted builds still use direct lyrics providers).

### Tests

```sh
./gradlew :innertube:test :jam:test :link:test :cast:test testDebugUnitTest
```

## Notes

- Hear is an unofficial client and is not affiliated with Google or YouTube.
- Google sign-in opens Google's own page and stores session credentials encrypted on-device.
- If the network restricts IPv6 when downloading Gradle dependencies, pass `-Djava.net.preferIPv4Stack=true` via `JAVA_TOOL_OPTIONS` / `GRADLE_OPTS`.
- If Android stops playback in the background, set battery usage for Hear to **Unrestricted**.
- Keep `local.properties`, `keystore.properties`, and release APKs out of version control.

## License

Hear is licensed under the **GNU General Public License v3.0 (GPL-3.0)**. See [LICENSE](LICENSE) and [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md).

This project is based on [`aeri-mobile`](https://github.com/grapedjuice/aeri-mobile) (GPL-3.0) with Hear branding, UI/UX refinements, custom animations, and playback/notification tuning.
