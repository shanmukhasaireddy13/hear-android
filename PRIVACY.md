# Privacy

Hear for Android has no accounts of its own, no ads, no analytics, and no crash reporting. It only talks to the services below, and each of them sees your IP address.

## What it connects to

- **YouTube Music, YouTube, and Google:** browsing, search, playback, and sign-in. Signed in, your likes, playlists, and history sync with your account. Songs you pick to upload go to that account with their file name.
- **Lyrics:** the details of the song playing (title, artist, album, length, and YouTube ID) may be sent to configured lyrics providers (such as Better Lyrics proxy `lyrics.aerimusic.app` when enabled, Unison, LRCLib, and NetEase if you turn it on).
- **Translation and romanization:** Unison or Google Translate receives the lyric lines. Translation is off until you turn it on; romanization is on by default.
- **Updates and headphone curves:** GitHub (for update checks unless turned off, and headphone EQ curves when you open them).

Only when you use the feature:

- **SponsorBlock:** the start of a hash of the video's ID, so it does not learn which video is playing.
- **Recognize a song:** Shazam gets a fingerprint of what the microphone hears, never the recording. Nothing else uses the microphone.
- **Last.fm and ListenBrainz:** what you play.
- **Listen together:** the Jam relay (`jam.aerimusic.app`) receives the room code, queue, playback position, and your display name. No audio passes through it.
- **Audio sources you add:** the title and artist of your songs, at the address you provided.
- **Links and playlist import:** Spotify, Apple, Shazam, or TikTok, to read the link.
- **Signing in to Spotify:** you sign in on Spotify's own page. The app stores only Spotify's sign-in cookie, encrypted on your device, used solely to read your name, playlists, and Liked Songs for import, and never included in backups. **Sign out of Spotify** on the import page removes it.

## On your local network

- **Speakers and TVs** receive the song you cast, with its title, artist, and cover.
- **Desktop link:** a paired computer receives playback state, queue, equalizer settings, hidden songs, and your audio sources only if you choose to share them. The connection is encrypted.

## On your phone

- Sign-ins are encrypted. History, settings, and downloads stay inside the app and are excluded from Android's cloud backup.
- Backups you create are unencrypted files. Sign-ins are excluded unless you opt to include them; if you do, anyone with the file can access your accounts.
- Uninstalling the app removes everything except backup files you saved elsewhere.
