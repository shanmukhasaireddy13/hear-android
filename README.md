<div align="center">
  <img src="docs/readme/icon.png" alt="Aeri app icon" width="96">
  <h1>Aeri</h1>
  <p><strong>YouTube Music in a native Android app.</strong></p>
  <p>Built in Kotlin with Jetpack Compose and Media3. The phone companion to <a href="https://github.com/grapedjuice/aeri">Aeri for Windows, macOS and Linux</a>.</p>

  <p>
    <a href="https://github.com/grapedjuice/aeri-mobile/releases"><img src="https://img.shields.io/github/v/release/grapedjuice/aeri-mobile?include_prereleases&style=flat-square&color=ff4e45" alt="Latest release"></a>
    <img src="https://img.shields.io/badge/platform-Android%208.0%2B-333?style=flat-square" alt="Platform: Android 8.0 or later">
    <img src="https://img.shields.io/badge/license-GPL--3.0-333?style=flat-square" alt="License: GPL-3.0">
    <a href="https://ko-fi.com/grapedjuice"><img src="https://img.shields.io/badge/Ko--fi-support-ff4e45?style=flat-square&logo=kofi&logoColor=white" alt="Support on Ko-fi"></a>
    <a href="https://discord.gg/wj9ycNgHV6"><img src="https://img.shields.io/badge/Discord-join-5865f2?style=flat-square&logo=discord&logoColor=white" alt="Join the Discord"></a>
  </p>

  <p>
    <a href="https://aerimusic.app/">Website</a> ·
    <a href="https://github.com/grapedjuice/aeri-mobile/releases">Download</a> ·
    <a href="#features">Features</a> ·
    <a href="#screenshots">Screenshots</a> ·
    <a href="#installation">Installation</a> ·
    <a href="#building-from-source">Build from source</a> ·
    <a href="https://github.com/grapedjuice/aeri-mobile/discussions/1">Roadmap</a> ·
    <a href="https://github.com/grapedjuice/aeri">Desktop app</a> ·
    <a href="https://discord.gg/wj9ycNgHV6">Discord</a>
  </p>
</div>

<p align="center">
  <img src="docs/readme/hero.webp" alt="Aeri on three phones in its default look: the Home page, Now Playing with the cure by Olivia Rodrigo, and the song's word-synced lyrics" width="100%">
</p>

## Why Aeri

Aeri isn't the YouTube Music website in a wrapper. Every page is drawn by the app itself and Media3 plays the music, with crossfade, a 10-band equalizer and word-by-word lyrics from several sources built in.

| | Aeri |
| --- | --- |
| Download | About 5 MB |
| Interface | Native, in Jetpack Compose |
| Web page inside | Only Google's own, to sign in |
| Works without an account | Yes, with likes and playlists kept on the phone |
| Analytics or crash reporting | None |

## Table of contents

- [Why Aeri](#why-aeri)
- [Features](#features)
- [Screenshots](#screenshots)
- [Installation](#installation)
- [Usage](#usage)
- [Building from source](#building-from-source)
- [Notes](#notes)
- [Contributing](#contributing)
- [License](#license)

## Features

**Listening**
- **Your music feed:** quick picks, your mixes, mood filters and a speed dial you can pin songs, albums, playlists and artists to. Hide Home's sections or change their order.
- **Search and explore:** songs, videos, albums, artists and playlists, plus moods and genres, charts and new releases. Paste or share a link from YouTube Music, YouTube, Spotify, Apple Music, Shazam or TikTok to find what it names.
- **Your library:** liked songs, playlists, albums, artists, uploads and history from your account. Upload your own songs too. Signed out, likes and playlists are kept on the phone. Turn on podcasts to see shows and episodes too.
- **Song lists:** find, sort or pick several songs in a playlist or album, and drag to reorder the queue and your own playlists. Save the queue as a playlist.
- **Playback:** song radio, shuffle, Smart shuffle (songs like the one playing mixed in), repeat, repeat a part of a song, autoplay, gapless playback, fade or crossfade of 1 to 12 seconds, skip silence, and a sleep timer that can fade out or finish the song.
- **Sound:** a 10-band equalizer with ready-made presets, your own, and AutoEq curves for your headphones. It can be kept separately for the phone's speaker, wired headphones and each Bluetooth device. Volume normalization, crossfeed, mono, balance and a night mode are there too.
- **Speed and effects:** 0.5× to 2×, with or without changing the pitch, transpose up to an octave either way, and reverb. A song can remember its own sound.
- **Sound quality:** about 130 kbps, or 256 kbps with YouTube Premium. Data saver picks smaller streams, and mobile data can have its own setting.
- **Your own audio sources:** add one, and songs play from it when it has them, lossless included. Aeri comes with none.
- **Songs, not music videos:** an official music video plays as its album recording when there is one. For the videos that are left, you can turn on skipping of the parts without music, as marked by SponsorBlock.
- **Recognize a song:** the button in the search box listens for up to 12 seconds and finds what is playing around you.
- **Explicit songs:** marked with an E. Hide explicit leaves them out of lists and autoplay, and YouTube's Restricted mode can be turned on as well. You can also hide any song or artist.
- **Downloads:** songs, albums and playlists for listening offline, in AAC or Opus, on Wi-Fi only unless you allow mobile data. Signed in, songs you like can download by themselves.
- **Comments:** read a song's comments and replies from Now Playing. Signed in, you can comment, reply and like.

**Lyrics and looks**
- **Synced lyrics:** word by word where a source has it, from Better Lyrics, Unison, BiniLyrics, QQ Music, KuGou, LRCLib and YouTube Music, and NetEase Cloud Music if you turn it on. Put the sources in your own order, search by hand or open a lyrics file.
- **Read along:** romanization, translation into 22 languages, and a timing offset for all songs or a single one. Text size, weight, alignment, spacing and movement can be changed.
- **Lyrics to share:** hold a line to pick it, then copy up to five lines or share them as a picture. Turn the lyrics sideways to fill the screen.
- **Three looks:** Aeri is the default: pure black, with the accent, Now Playing and the lyrics in the album art's colors. Material You takes its colors from your wallpaper (Android 12 or later) or the album art. Liquid Glass puts clear glass over the album art's colors.
- **Your colors:** Aeri and Liquid Glass follow the album art, and Material You follows your wallpaper or the album art. Or pick one of six fixed colors, red among them. Corner size, text size, the background and motion are adjustable, and Material You and Liquid Glass come in light, dark and black.

**Together and across devices**
- **Listen together:** start a jam, share the code or link, and up to 16 people hear the same song at the same moment, on phones and computers. The host decides whether guests can add songs or control playback.
- **Play on:** headphones and Bluetooth, or Chromecast, DLNA and FCast speakers and TVs on your Wi-Fi.
- **Import and export playlists:** sign in to Spotify to bring in your own playlists and Liked Songs. Public Spotify links work without signing in, and so do CSV, M3U and Apple Music XML files. Aeri asks you when it isn't sure about a match. Save any playlist as M3U or CSV.
- **Last.fm and ListenBrainz:** scrobble what you play. Last.fm is only there in builds made with an API key.
- **Aeri Link:** pair the phone with Aeri on your computer over the same network, to control either one and move the music between them. It needs Android 9 or later and Aeri 0.5.1 or later on the computer.

**On your phone**
- **Outside the app:** media controls with buttons you choose, two home screen widgets, Quick Settings tiles for playback and song recognition, and shortcuts on the app icon.
- **Android Auto:** Home, your library, liked songs and downloads in the car, with voice search.
- **History and stats:** your listening time, top songs, artists and albums, habits and a recap of the year, worked out on the phone from a history that stays there.
- **New releases:** one notification a day at most when artists you follow put something out, if you turn it on.
- **Backup:** your settings, history, sources, and the playlists and likes kept on the phone, in one file. Save it by hand, or every week to a folder you choose.
- **Automatic updates** from this repository's releases, with release notes.

## Screenshots

<p align="center">
  <img src="docs/readme/looks.webp" alt="The Home page and Now Playing in the three looks, side by side: Aeri in pure black with the album art's colors, Material You, and Liquid Glass" width="100%">
</p>

<p align="center">
  <img src="docs/readme/features.webp" alt="Light mode on the Home page and Now Playing, an artist page, the Up next queue, the 10-band equalizer, the sleep timer, Listen together, the two home screen widgets, and importing playlists" width="100%">
</p>

## Installation

Aeri for Android is in alpha, so expect bugs, and report them on the [issues page](https://github.com/grapedjuice/aeri-mobile/issues).

Downloads are on the [releases page](https://github.com/grapedjuice/aeri-mobile/releases). Aeri needs Android 8.0 or later on a 64-bit ARM phone.

<details open>
<summary><b>Install the APK</b></summary>

1. On your phone, download `aeri-mobile-<version>-arm64-v8a.apk` from the release you want.
2. Open the file. The first time, Android asks you to allow installs from the browser or file app you opened it with.
3. Go back and tap **Install**.

The `.sha256` file beside the APK holds its checksum, if you want to check the download.

</details>

<details>
<summary><b>Updates</b></summary>

Once installed, Aeri checks for a new version once a day, downloads it on Wi-Fi and tells you when it's ready to install. The first update asks you to allow Aeri to install apps. You can turn automatic updates off, let them use mobile data, and see the update channel in **Settings › Updates**. For now it is Nightly, and Stable isn't available yet.

Before installing, Aeri checks the download against the release's checksum, and makes sure it is this app, newer, and signed with the same key.

Updates install over the version you have and keep your data. The package name is `app.aerimusic.android`. Test builds from before 0.0.1 had another one, so this installs beside them; to move over, back up in the old app and restore in the new one.

</details>

<details>
<summary><b>What the app connects to</b></summary>

Aeri has no analytics. It connects to these services to do its work:

| Service | What for |
| --- | --- |
| YouTube Music, YouTube and Google | Browsing, search, covers and playback. Signed in, also your library, and the songs you play are added to your YouTube history. |
| `lyrics.aerimusic.app`, Unison and LRCLib, and NetEase if turned on | Finding lyrics, by the song's title and artist. The first two also get its album, length and video ID. |
| Unison and Google Translate | Translating lyrics, if turned on, and romanizing the ones in other scripts. |
| GitHub | Checking for updates, and the list of headphone curves when you open it. |
| SponsorBlock, if turned on | Parts to skip. It is asked with the first four digits of a hash, so it doesn't learn which video plays. |
| Shazam, when you recognize a song | A fingerprint of the sound. The sound itself never leaves the phone. |
| Last.fm and ListenBrainz, if connected | The songs you play. |
| `jam.aerimusic.app`, while you're in a jam | Your name in the jam, the queue and the place in the song. |
| Spotify, Apple, Shazam and TikTok | Reading a link of theirs that you open in Aeri. If you sign in to Spotify, also reading your playlists and Liked Songs to import them. |
| Audio sources you add | The title and artist of songs you play and the ones up next, and of downloads if you allow it. |

</details>

## Usage

Tap your picture at the top of Home to open **Settings**. The search box there finds any setting by name.

| To… | Do this |
| --- | --- |
| **Sign in** | **Settings**, tap the account card, then **Sign in with Google**. If your account has more than one YouTube channel, pick one there too. |
| **Play a song next** | Swipe it to the right. Hold a song for its menu, with playlists, downloads, radio and more. |
| **Skip songs** | Swipe the mini player left for the next song, right for the one before. |
| **Listen together** | **Settings › Listen together**, or the **⋯** menu in Now Playing and **Jam**. Start a jam and share the code or link. Songs guests play are added to the queue; the host sets how many each guest can have waiting (5 by default). |
| **Play on a speaker or TV** | Tap the button with the headphones in Now Playing, then pick it from the list. Both need to be on the same Wi-Fi. |
| **Import playlists** | **Library › Playlists › Import**, or **Settings › Import playlists**. Sign in to Spotify for your own playlists and Liked Songs, paste a link to a public Spotify playlist, or choose a file. |
| **Upload your own songs** | **Library › Uploads › Upload**, signed in. Pick MP3, M4A, FLAC, OGG or WMA files of up to 300 MB each. |
| **Download songs** | Hold a song and tap **Download**, or use the button on an album or playlist. They are in **Library › Downloaded**. Format and quality are in **Settings › Downloads and storage**. |
| **Change the look** | **Settings › Theme**. Colors, corners, text size and the background are there too. |
| **Shape the sound** | **Settings › Equalizer** has the equalizer and headphone presets, **Settings › Audio quality** normalization, **Settings › Speed and effects** speed and reverb, and **Settings › Playback** crossfade and gapless playback. |
| **Tune the lyrics** | **Settings › Lyrics** sets the look, translation, timing offset and the order of the sources. |
| **Rearrange Home** | **Settings › Home sections**, or hold a heading on Home. |
| **Scrobble** | **Settings › Last.fm and ListenBrainz**. Songs count after half their length or four minutes. |
| **Back up** | **Settings › Backup**. Sign-ins and your sources' full addresses are left out unless you include them. Your YouTube Music library isn't in it. |

## Building from source

You need JDK 21 or newer and the Android SDK, with platform 37.2 and NDK 27.3.13750724.

```sh
git clone https://github.com/grapedjuice/aeri-mobile.git
cd aeri-mobile
```

Point Gradle at the SDK with `sdk.dir` in `local.properties` or the `ANDROID_HOME` environment variable, then:

```sh
./gradlew assembleDebug
./gradlew assembleRelease
```

The APKs are in `app/build/outputs/apk/`. To run the tests:

```sh
./gradlew :innertube:test :jam:test :link:test :cast:test testDebugUnitTest
```

<details>
<summary><b>Signing</b></summary>

The release build is signed with the key named in `keystore.properties`, in the root of the project:

```properties
storeFile=release.jks
storePassword=...
keyAlias=release
keyPassword=...
```

Without that file it falls back to the debug key, so it installs for testing but is not meant for publishing.

</details>

<details>
<summary><b>Last.fm and the lyrics proxy</b></summary>

Last.fm scrobbling needs `YTM_LASTFM_API_KEY` and `YTM_LASTFM_API_SECRET` set in the environment at build time. A build without them leaves Last.fm off. Get a key at [last.fm/api](https://www.last.fm/api/account/create).

Official releases have an access key for the lyrics proxy (`lyrics.aerimusic.app`), from `LYRICS_PROXY_KEY` in the environment at build time. They send it to that address only, with the app's version, the phone's processor type and the release channel. The key is the same in every copy of a release. A build without one sends none of this, and loses the lyrics that come through the proxy once it asks for a key. Never commit a key, and don't share `app/build/` after building with one.

</details>

### Modules

| Module | What it does |
| --- | --- |
| `app` | The Compose user interface and the app itself |
| `innertube` | The YouTube Music API client and response parsing, lyrics and scrobbling |
| `player` | Playback, built on Media3 |
| `cast` | Playing on speakers and TVs over Chromecast, DLNA and FCast |
| `jam` | Listening together over the Jam relay |
| `link` | The encrypted connection to Aeri on a computer |
| `solver` | Runs the stream challenge solver in an embedded QuickJS engine |

### Releasing

<details>
<summary><b>How a release is made</b></summary>

1. Set `appVersion` in `app/build.gradle.kts` to the new version and commit it.
2. Push a tag named for it, such as `v0.0.2`. The Release workflow builds the signed APK and creates a draft release, marked as a pre-release, with the APK, a SHA-256 checksum, and a build provenance attestation while the repository is public. A draft release made beforehand for the same tag is used instead, with its title and notes kept.
3. Review the draft, add the release notes, and publish it.

The app updates itself from this repository's published releases. It reads the tag (`vX.Y.Z`, or a pre-release tagged like `v0.6.0-nightly.20261223`; the Nightly channel takes pre-releases of both kinds, Stable takes none), the release notes, the `aeri-mobile-<version>-arm64-v8a.apk` asset, and the `.sha256` file beside it (or GitHub's own digest of the APK when there is no such file). It reads them without signing in, so the repository has to be public for the app to see its releases; until then it finds nothing newer. Every release must be signed with the same key: Android and the app both refuse an update signed with another one.

The build takes these repository secrets:

| Secret | What it is | Without it |
| --- | --- | --- |
| `ANDROID_KEYSTORE_BASE64` | The keystore file, base64-encoded | The build fails |
| `ANDROID_KEYSTORE_PASSWORD`, `ANDROID_KEY_ALIAS`, `ANDROID_KEY_PASSWORD` | The keystore's password, and the key's name and password | The build fails |
| `LYRICS_PROXY_KEY_ANDROID_STABLE` | The lyrics proxy's key for Android releases | A tag fails, a dry run warns |
| `LASTFM_API_KEY`, `LASTFM_API_SECRET` | The Last.fm API key and secret | It warns, and Last.fm is off in the APK |

Create a keystore with:

```sh
keytool -genkeypair -v -keystore release.jks -alias release -keyalg RSA -keysize 4096 -validity 10000
```

Encode it for `ANDROID_KEYSTORE_BASE64` with:

```sh
base64 -w0 release.jks
```

Or in PowerShell:

```powershell
[Convert]::ToBase64String([IO.File]::ReadAllBytes("release.jks"))
```

Running the workflow by hand from the Actions tab does a dry run: it builds and checks the APK and keeps it as a workflow artifact, but creates no release.

</details>

## Notes

- Aeri is an unofficial client. It isn't made by or connected to Google or YouTube, and changes to YouTube Music or third-party services can affect playback, sign-in or lyrics.
- Google's own sign-in page opens in a web view, and the app never sees your password. The session is kept encrypted on the phone.
- YouTube sometimes asks for a sign-in before it plays a song. Signing in under **Settings** usually gets it playing.
- The 256 kbps streams, and picking up the queue from your other devices, need YouTube Premium.
- Lyrics come from other services, so availability depends on the song. Machine translations and romanization can be rough.
- Downloads stay inside the app. They are removed if you uninstall it.
- No audio goes through the Listen together relay. It only passes along what's playing and where; everyone streams the song themselves. Music on a speaker, TV or computer has to come back to the phone before you start or join a jam.
- Real glass in the Liquid Glass look needs Android 12 or later. Before that, its bars and sheets are nearly solid.
- The app's own text is in English. The language and country of what YouTube Music shows can be changed in **Settings › Filters and language**.
- If the music stops by itself in the background, set Aeri's battery use to **Unrestricted** in Android's app info.

## Contributing

Found a bug or have an idea? [Open an issue](https://github.com/grapedjuice/aeri-mobile/issues), or chat with us on [Discord](https://discord.gg/wj9ycNgHV6). What's planned is on the [roadmap](https://github.com/grapedjuice/aeri-mobile/discussions/1). For the desktop app, use [its own repository](https://github.com/grapedjuice/aeri).

> [!CAUTION]
> **The lyrics proxy is for Aeri only**
>
> The lyrics proxy at `lyrics.aerimusic.app` is a private service that I pay for. It's there for official Aeri releases.
>
> **Don't use it in anything else unless I've given you direct permission and an API key of your own.** That includes forks, other apps, scripts and personal projects.

## License

Aeri is licensed under the GNU General Public License v3.0 (GPL-3.0).
