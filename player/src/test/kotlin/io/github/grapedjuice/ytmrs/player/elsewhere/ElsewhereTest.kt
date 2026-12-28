package io.github.grapedjuice.ytmrs.player.elsewhere

import io.github.grapedjuice.ytmrs.player.transfer.WantedSong
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.InetAddress

class ElsewhereTest {
    private val spotify = "4PTG3Z6ehGkBFwjybzWkR8"

    @Test
    fun readsSpotifyLinks() {
        for (url in listOf(
            "https://open.spotify.com/track/$spotify",
            "https://open.spotify.com/track/$spotify?si=1a2b3c4d5e6f",
            "https://open.spotify.com/intl-de/track/$spotify?si=x&context=y",
            "http://open.spotify.com/embed/track/$spotify",
            "open.spotify.com/track/$spotify",
            "<https://open.spotify.com/track/$spotify>!",
        )) assertEquals(url, ElsewhereLink.SpotifyTrack(spotify), ElsewhereLinks.parse(url))
        assertEquals(ElsewhereLink.SpotifyAlbum("6eUW0wxWtzkFdaEFsTJto6"), ElsewhereLinks.parse("https://open.spotify.com/album/6eUW0wxWtzkFdaEFsTJto6?si=abc"))
        assertEquals(ElsewhereLink.SpotifyPlaylist("37i9dQZF1DXcBWIGoYBM5M"), ElsewhereLinks.parse("https://open.spotify.com/intl-fr/playlist/37i9dQZF1DXcBWIGoYBM5M"))
        assertEquals(ElsewhereLink.SpotifyPlaylist("37i9dQZF1DXcBWIGoYBM5M"), ElsewhereLinks.parse("https://open.spotify.com/user/ann/playlist/37i9dQZF1DXcBWIGoYBM5M"))
        assertEquals(ElsewhereLink.SpotifyPlaylist("37i9dQZF1DXcBWIGoYBM5M"), ElsewhereLinks.parse("spotify:playlist:37i9dQZF1DXcBWIGoYBM5M"))
        assertEquals(ElsewhereLink.SpotifyPlaylist("37i9dQZF1DXcBWIGoYBM5M"), ElsewhereLinks.parse("spotify:user:ann:playlist:37i9dQZF1DXcBWIGoYBM5M"))
        assertEquals(ElsewhereLink.Short("https://spotify.link/ZcVGq9dB2Mb"), ElsewhereLinks.parse("https://spotify.link/ZcVGq9dB2Mb"))
        assertEquals(ElsewhereLink.Short("https://spotify.app.link/aB_12-3"), ElsewhereLinks.parse("https://spotify.app.link/aB_12-3"))
    }

    @Test
    fun readsAppleMusicLinks() {
        fun song(id: String, country: String) = ElsewhereLink.AppleSong(id, country)
        assertEquals(song("1559523359", "us"), ElsewhereLinks.parse("https://music.apple.com/us/album/never-gonna-give-you-up/1559523357?i=1559523359"))
        assertEquals(song("1559523359", "de"), ElsewhereLinks.parse("https://music.apple.com/DE/album/never-gonna-give-you-up/1559523357?l=en&i=1559523359"))
        assertEquals(song("1559523359", "gb"), ElsewhereLinks.parse("https://music.apple.com/gb/song/never-gonna-give-you-up/1559523359"))
        assertEquals(song("1559523359", "jp"), ElsewhereLinks.parse("https://music.apple.com/jp/song/1559523359"))
        assertEquals(song("1559523359", "us"), ElsewhereLinks.parse("https://geo.music.apple.com/album/never-gonna-give-you-up/1559523357?i=1559523359&app=music"))
        assertEquals(ElsewhereLink.AppleAlbum("1559523357", "us"), ElsewhereLinks.parse("https://music.apple.com/us/album/3-originals/1559523357?i=abc"))
    }

    @Test
    fun readsShazamAndTikTokLinks() {
        for (url in listOf(
            "https://www.shazam.com/song/5933917/never-gonna-give-you-up",
            "https://shazam.com/de-de/song/5933917/never-gonna-give-you-up",
            "https://www.shazam.com/en/track/5933917?referrer=share",
        )) assertEquals(url, ElsewhereLink.Shazam("5933917"), ElsewhereLinks.parse(url))
        assertEquals(ElsewhereLink.TikTokVideo("some.one_2", "6718335390845095173"), ElsewhereLinks.parse("https://m.tiktok.com/@some.one_2/video/6718335390845095173?is_from_webapp=1"))
        assertEquals(ElsewhereLink.TikTokSound("Never Gonna Give You Up"), ElsewhereLinks.parse("https://www.tiktok.com/music/Never-Gonna-Give-You-Up-6705100960446122754?lang=en"))
        assertEquals(ElsewhereLink.TikTokSound("夜に駆ける"), ElsewhereLinks.parse("https://www.tiktok.com/music/%E5%A4%9C%E3%81%AB%E9%A7%86%E3%81%91%E3%82%8B-6812345678901234567"))
        assertEquals(ElsewhereLink.Short("https://vm.tiktok.com/ZMabc123/"), ElsewhereLinks.parse("https://vm.tiktok.com/ZMabc123/"))
        assertEquals(ElsewhereLink.Short("https://www.tiktok.com/t/ZTabc123/"), ElsewhereLinks.parse("https://www.tiktok.com/t/ZTabc123/"))
    }

    @Test
    fun lookAlikesAndOtherPagesAreNoLinks() {
        for (url in listOf(
            "https://evil-spotify.com/track/$spotify",
            "https://open.spotify.com.evil.example/track/$spotify",
            "https://evil.example/open.spotify.com/track/$spotify",
            "https://user@open.spotify.com/track/$spotify",
            "https://open.spotify.com:8443/track/$spotify",
            "ftp://open.spotify.com/track/$spotify",
            "spotify.com/track/$spotify",
            "https://open.spotify.com/track/short",
            "https://open.spotify.com/track/$spotify/extra",
            "https://open.spotify.com/artist/0gxyHStUsqpMadRV0Di1Qt",
            "https://open.spotify.com/",
            "https://spotify.link/a/b",
            "https://notmusic.apple.com/us/song/x/1559523359",
            "https://music.apple.com/us/artist/rick-astley/669771",
            "https://music.apple.com/us/song/x/notanid",
            "https://music.apple.com/us/album/a/b/c/1559523357",
            "https://www.shazam.com/artist/5933917/x",
            "https://www.shazam.com/song/abc/x",
            "https://www.tiktok.com/@/video/6718335390845095173",
            "https://www.tiktok.com/music/no-id",
            "https://www.tiktok.com/music/%ZZ-6705100960446122754",
            "https://www.tiktok.com/foryou",
            "https://vm.tiktok.com/../../etc",
            "https://evil.tiktok.com/ZMabc123/",
            "hello",
        )) assertNull(url, ElsewhereLinks.parse(url))
    }

    @Test
    fun onlyTheServicesAreAsked() {
        fun ok(url: String) = Elsewhere.allowed(url.toHttpUrl())
        assertTrue(ok("https://open.spotify.com/embed/track/$spotify") && ok("https://itunes.apple.com/lookup?id=1") && ok("https://www.tiktok.com/@a/video/1"))
        for (u in listOf("http://open.spotify.com/", "https://open.spotify.com:444/", "https://a@open.spotify.com/", "https://spotify.com/", "https://127.0.0.1/", "https://localhost/", "https://open.spotify.com.evil.example/")) {
            assertFalse(u, ok(u))
        }
        for (ip in listOf("127.0.0.1", "10.1.2.3", "192.168.0.1", "172.16.5.4", "169.254.169.254", "100.64.0.1", "0.0.0.0", "::1", "fd00::1", "fe80::1", "::ffff:192.168.0.1")) {
            assertFalse(ip, Elsewhere.isPublic(InetAddress.getByName(ip)))
        }
        for (ip in listOf("151.101.1.1", "17.253.144.10", "2a04:4e42::1")) assertTrue(ip, Elsewhere.isPublic(InetAddress.getByName(ip)))
    }

    private fun page(id: String, json: String) = "<html><script id=\"$id\" type=\"application/json\">$json</script></html>"

    private fun entity(json: String) = page("__NEXT_DATA__", "{\"props\":{\"pageProps\":{\"state\":{\"data\":{\"entity\":$json}}}}}")

    @Test
    fun readsWhatThePagesSay() {
        val song = ElsewhereRead.Song(WantedSong("Never Gonna Give You Up", listOf("Rick Astley"), duration = 214))
        assertEquals(song, ElsewhereParse.spotifySong(entity("""{"name":"Never Gonna Give You Up","artists":[{"name":"Rick Astley"}],"duration":213573}""")))
        assertEquals(ElsewhereRead.Album("Whenever You Need Somebody", "Rick Astley"), ElsewhereParse.spotifyAlbum(entity("""{"name":"Whenever You Need Somebody","subtitle":"Rick Astley"}""")))
        assertEquals(song, ElsewhereParse.apple(ElsewhereParse.json("""{"results":[{"wrapperType":"track","artistName":"Rick Astley","trackName":"Never Gonna Give You Up","trackTimeMillis":213573}]}""")))
        assertEquals(ElsewhereRead.Album("3 Originals", "Rick Astley"), ElsewhereParse.apple(ElsewhereParse.json("""{"results":[{"wrapperType":"collection","artistName":"Rick Astley","collectionName":"3 Originals"}]}""")))
        assertEquals(ElsewhereRead.Song(WantedSong("Stairway to Heaven", listOf("Led Zeppelin"))), ElsewhereParse.shazam(ElsewhereParse.json("""{"title":"Stairway to Heaven","subtitle":"Led Zeppelin"}""")))
        // Pages in another shape, or none: nothing, and no failure.
        assertNull(ElsewhereParse.spotifySong("<html>Page not found</html>"))
        for (data in listOf("[1]", "{\"props\":\"x\"}", "{")) assertNull(ElsewhereParse.spotifySong(page("__NEXT_DATA__", data)))
        assertNull(ElsewhereParse.spotifySong(entity("""{"name":"x","artists":[]}""")))
        assertNull(ElsewhereParse.apple(ElsewhereParse.json("""{"results":[]}""")))
        assertNull(ElsewhereParse.apple(null))
    }

    private fun tikTok(music: String) =
        ElsewhereParse.tikTok(page("__UNIVERSAL_DATA_FOR_REHYDRATION__", "{\"__DEFAULT_SCOPE__\":{\"webapp.video-detail\":{\"itemInfo\":{\"itemStruct\":{\"music\":$music}}}}}"))

    @Test
    fun readsATikToksSound() {
        // What was heard in it comes first, even under an "original sound".
        assertEquals(
            TikTokSound.Apple("1196431693"),
            tikTok("""{"title":"original sound","authorName":"tiff","original":true,"tt2dsp":{"tt_to_dsp_song_infos":[{"SongId":"0pDm4yIa48J2C8pEP7XWJO"},{"SongId":"1196431693"}]}}"""),
        )
        assertEquals(TikTokSound.Spotify("0pDm4yIa48J2C8pEP7XWJO"), tikTok("""{"title":"x","authorName":"y","tt2dsp":{"tt_to_dsp_song_infos":[{"SongId":"0pDm4yIa48J2C8pEP7XWJO"}]}}"""))
        // The clip's length is not the song's.
        assertEquals(TikTokSound.Named(WantedSong("Never Gonna Give You Up", listOf("Rick Astley"))), tikTok("""{"title":"Never Gonna Give You Up","authorName":"Rick Astley","original":false,"duration":60}"""))
        assertNull(tikTok("""{"title":"original sound - tiff","authorName":"tiff","original":true}"""))
        assertNull(ElsewhereParse.tikTok("<html></html>"))
        assertTrue(ElsewhereParse.ownSound("Original Sound - someone") && !ElsewhereParse.ownSound("Originally"))
    }

    @Test
    fun albumsAreFoundByTitleAndArtist() {
        val title = "Whenever You Need Somebody"
        assertTrue(AlbumMatch.same(title, "Album • Rick Astley • 1987", title, "Rick Astley"))
        assertTrue(AlbumMatch.same("RŮDE", "Album • Tyler, The Creator & Kali Uchis", "Rude", "Tyler, The Creator & Kali Uchis"))
        assertTrue(AlbumMatch.same(title, "Album • Rick Astley & Friends • 2020", title, "Rick Astley"))
        assertFalse(AlbumMatch.same("$title (Deluxe)", "Album • Rick Astley", title, "Rick Astley"))
        assertFalse(AlbumMatch.same(title, "Album • Rick Astley Tribute Band • 2020", title, "Rick Astley"))
    }
}
