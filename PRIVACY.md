# Privacy

Aeri for Android has no accounts of its own, no ads, no analytics and no crash reporting. It only talks to the services below, and each of them sees your IP address.

## What it connects to

- **YouTube Music, YouTube and Google:** browsing, search, playback and sign-in. Signed in, your likes, playlists and history change in your account. Songs you pick to upload go to that account with their file name.
- **Lyrics:** the details of the song playing (title, artist, album, length and YouTube ID) go to `lyrics.aerimusic.app`, a cache I run in front of Better Lyrics, with the app's version and processor type. Unison and LRCLib get song details too, and NetEase if you turn it on.
- **Translation and romanization:** Unison or Google Translate gets the lyric lines. Translation is off until you turn it on; romanization is on by default.
- **GitHub:** app updates, once a day unless you turn it off, and headphone EQ curves when you pick one.

Only when you use the feature:

- **SponsorBlock:** the start of a hash of the video's ID, so it doesn't learn which video is playing.
- **Recognize a song:** Shazam gets a fingerprint of what the microphone hears, never the recording. Nothing else uses the microphone.
- **Last.fm and ListenBrainz:** what you play.
- **Listen together:** my server at `jam.aerimusic.app` gets the room code, the queue, the place in the song and your name, which is your YouTube account name unless you type another. Others in the room see it. No audio goes through it.
- **Audio sources you add:** the title and artist of your songs, at the address you gave.
- **Links and playlist import:** Spotify, Apple, Shazam or TikTok, to read the link.
- **Signing in to Spotify:** you sign in on Spotify's own page. The app keeps only Spotify's sign-in cookie, encrypted on your phone. It goes to Spotify alone, is only used to read your name, playlists and Liked Songs for an import, and is never put in a backup. **Sign out of Spotify** on the import page removes it.

My two servers run on Cloudflare, which may log requests. For Listen together, that can include your name.

## On your local network

- **Speakers and TVs** get the song you send them, with its title, artist and cover.
- **Aeri Link:** a computer you pair with gets what's playing, the queue, equalizer settings and hidden songs, and your audio sources only if you share them. The connection is encrypted.

## On your phone

- Sign-ins are encrypted. History, settings and downloads stay in the app and are left out of Android's cloud backup.
- Backups you make are unencrypted files. Sign-ins are left out unless you include them; if you do, anyone with the file can use your accounts.
- Uninstalling the app removes everything except backup files you saved.

Questions or problems: [open an issue](https://github.com/grapedjuice/aeri-mobile/issues).
