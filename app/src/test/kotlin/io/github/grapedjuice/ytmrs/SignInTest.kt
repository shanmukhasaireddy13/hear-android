package io.github.grapedjuice.ytmrs

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SignInTest {
    private fun goes(way: SpotifyWay, vararg urls: String) = urls.forEach { assertEquals(it, way, spotifyWay(it)) }

    @Test
    fun spotifysOwnPagesOpenHere() = goes(
        SpotifyWay.Here,
        SignInSite.Spotify.start,
        SignInSite.Spotify.done,
        "https://open.spotify.com/?flow_ctx=1:2",
        "https://challenge.spotify.com/c/abc/recaptcha",
        "https://spotify.com",
        "HTTPS://Accounts.Spotify.com/en/login",
        // Not what a strict reader takes, but a browser does.
        "https://accounts.spotify.com/en/login?continue=a|b {c}^[d]",
    )

    @Test
    fun otherAccountsAreStopped() = goes(
        SpotifyWay.OtherAccount,
        "https://accounts.google.com/o/oauth2/v2/auth?client_id=1&redirect_uri=https%3A%2F%2Faccounts.spotify.com%2F",
        "https://www.facebook.com/v23.0/dialog/oauth",
        "https://m.facebook.com/login",
        "https://facebook.com/",
        "https://appleid.apple.com/auth/authorize?response_mode=form_post",
    )

    @Test
    fun otherPagesAreForTheBrowser() = goes(
        SpotifyWay.Browser,
        "https://policies.google.com/privacy",
        "https://www.apple.com/",
        // Only look like the ones above.
        "https://spotify.com.evil.example/login",
        "https://evilspotify.com/",
        "https://accounts-spotify.com/",
        "https://notfacebook.com/",
        "https://accounts.google.com.evil.example/",
        "https://evil.example/https://accounts.spotify.com/",
        "https://evil.example?https://accounts.spotify.com/",
        "https://evil.example#@accounts.spotify.com/",
    )

    @Test
    fun theRestGoesNowhere() = goes(
        SpotifyWay.Nowhere,
        "http://accounts.spotify.com/en/login",
        "http://accounts.google.com/",
        "https://accounts.spotify.com@evil.example/",
        "https://accounts.spotify.com:443@evil.example/",
        "https://someone@accounts.spotify.com/",
        "https://evil.example\\@accounts.spotify.com/",
        "https://evil.example\\.spotify.com/",
        "ftp://spotify.com/",
        "spotify:playlist:1",
        "spotify://playlist/1",
        "intent://accounts.spotify.com/#Intent;scheme=https;end",
        "javascript:alert(1)//https://spotify.com/",
        "file:///data/spotify.com",
        "about:blank",
        "data:text/html,https://spotify.com/",
        "https://",
        "https:///spotify.com/",
        "https:spotify.com",
        "://spotify.com",
        "https://spot ify.com/",
        "spotify.com",
        "",
    )

    @Test
    fun anAddressIsFilledInOnGooglesPageOnly() {
        assertEquals(SignInSite.YouTube.start + "&Email=some.one%2Btag%40gmail.com", SignInSite.YouTube.startFor("some.one+tag@gmail.com"))
        // It stays one value of the address it is put in.
        assertEquals(SignInSite.YouTube.start + "&Email=a%26continue%3Dhttps%3A%2F%2Fevil.example%23", SignInSite.YouTube.startFor("a&continue=https://evil.example#"))
        for (none in listOf(null, "", " ")) assertEquals(SignInSite.YouTube.start, SignInSite.YouTube.startFor(none))
        assertEquals(SignInSite.Spotify.start, SignInSite.Spotify.startFor("some.one@gmail.com"))
    }

    @Test
    fun oneCookieIsTakenOutOfTheLine() {
        assertEquals("AQ-b_c", cookieValue("sp_t=1; sp_dc=AQ-b_c; sp_key=2", "sp_dc"))
        assertEquals("AQ", cookieValue("sp_dc=AQ", "sp_dc"))
        assertEquals("a=b==", cookieValue("x=1;sp_dc=a=b==", "sp_dc"))
        // An empty one is as good as none, but not in another's place.
        assertEquals("AQ", cookieValue("sp_dc=; sp_dc=AQ", "sp_dc"))
        for (line in listOf(null, "", "sp_t=1", "sp_dc", "sp_dc=", "sp_dc=; sp_t=1", "xsp_dc=1", "sp_dcx=1", "sp_t=sp_dc=1")) assertNull(line, cookieValue(line, "sp_dc"))
    }
}
