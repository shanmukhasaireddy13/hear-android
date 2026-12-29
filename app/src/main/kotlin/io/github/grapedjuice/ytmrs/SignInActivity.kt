package io.github.grapedjuice.ytmrs

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.os.Bundle
import android.os.StrictMode
import android.view.ViewGroup.LayoutParams
import android.webkit.CookieManager
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebStorage
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import io.github.grapedjuice.ytmrs.ui.AppModel
import io.github.grapedjuice.ytmrs.ui.IconButton
import io.github.grapedjuice.ytmrs.ui.Icons
import io.github.grapedjuice.ytmrs.ui.LocalSpec
import io.github.grapedjuice.ytmrs.ui.Palette
import io.github.grapedjuice.ytmrs.ui.SystemBarIcons
import io.github.grapedjuice.ytmrs.ui.WithLook
import io.github.grapedjuice.ytmrs.ui.Ytm
import io.github.grapedjuice.ytmrs.ui.YtmTheme
import io.github.grapedjuice.ytmrs.ui.openInBrowser
import io.github.grapedjuice.ytmrs.ui.tight
import java.net.URI
import java.net.URISyntaxException
import java.net.URLEncoder
import java.util.Locale

/** Whose sign-in page [SignInActivity] shows: it begins at [start], and is through on a page under [done] that left a sign-in. */
enum class SignInSite(val start: String, val done: String, @param:StringRes val title: Int) {
    YouTube("https://accounts.google.com/ServiceLogin?service=youtube&continue=https%3A%2F%2Fmusic.youtube.com%2F", "https://music.youtube.com/", R.string.sign_in_title),
    Spotify("https://accounts.spotify.com/en/login?continue=https%3A%2F%2Fopen.spotify.com%2F", "https://open.spotify.com/", R.string.import_spotify_sign_in),
    ;

    /** [start], with [email] already typed in when there is one. Only Google's page has a way to be told. */
    fun startFor(email: String?): String =
        if (this != YouTube || email.isNullOrBlank()) start else "$start&Email=${URLEncoder.encode(email, "UTF-8")}"
}

/** What becomes of an address Spotify's sign-in page leads to. */
internal enum class SpotifyWay {
    /** Spotify's own: it opens here. */
    Here,

    /** Signing in with Google, Facebook or Apple, which they don't allow in here. */
    OtherAccount,

    /** Some other page: for the phone's browser. */
    Browser,

    Nowhere,
}

/** Where [url] goes. Told by the exact host, so an address that only looks like Spotify's isn't taken for it. */
internal fun spotifyWay(url: String): SpotifyWay {
    // Only the scheme and the host are read: what follows can hold characters a URI may not.
    val start = url.indexOf("://")
    if (start < 0) return SpotifyWay.Nowhere
    val end = url.indexOfAny(charArrayOf('/', '?', '#'), start + 3).let { if (it < 0) url.length else it }
    val uri = try {
        URI(url.substring(0, end))
    } catch (_: URISyntaxException) {
        return SpotifyWay.Nowhere
    }
    val host = uri.host?.lowercase(Locale.ROOT)
    if (host == null || uri.rawUserInfo != null || !uri.scheme.equals("https", ignoreCase = true)) return SpotifyWay.Nowhere
    return when {
        host == "spotify.com" || host.endsWith(".spotify.com") -> SpotifyWay.Here
        host == "accounts.google.com" || host == "appleid.apple.com" || host == "facebook.com" || host.endsWith(".facebook.com") -> SpotifyWay.OtherAccount
        else -> SpotifyWay.Browser
    }
}

/** What the cookie [name] holds in [line], a page's cookies as they are sent; null when it isn't there or is empty. */
internal fun cookieValue(line: String?, name: String): String? =
    line?.split(';')?.map { it.trim() }?.firstOrNull { it.startsWith("$name=") && it.length > name.length + 1 }?.substring(name.length + 1)

/**
 * Google's own sign-in page, in a WebView that exists only while this screen is open. Once
 * it lands on YouTube Music signed in, the cookies it left are handed to the app (which
 * keeps them encrypted) and everything the WebView stored is wiped: cookies, storage,
 * cache, history and form data. The app never sees the password; Google's page takes it.
 *
 * Spotify's page works the same way ([SignInSite.Spotify], see [intent]), but of its cookies
 * only the one that signs in is handed over.
 */
class SignInActivity : ComponentActivity() {
    private var web by mutableStateOf<WebView?>(null)
    private var done = false
    private var page by mutableStateOf("")

    /** Google, Facebook or Apple was picked on Spotify's page: what to do instead is said above it. */
    private var otherAccount by mutableStateOf(false)
    private var turnedBack = 0

    /** The page that comes next is the one it was turned back to: what is said above it stays. */
    private var turning = false

    private val site by lazy { SignInSite.entries.firstOrNull { it.name == intent.getStringExtra(SITE) } ?: SignInSite.YouTube }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
        )
        super.onCreate(savedInstanceState)
        onBackPressedDispatcher.addCallback(
            this,
            object : OnBackPressedCallback(true) {
                override fun handleOnBackPressed() {
                    val view = web
                    if (view != null && view.canGoBack()) view.goBack() else finishWith(null)
                }
            },
        )
        setContent {
            WithLook(AppModel.get(this).look) { YtmTheme(Palette.tokens(null, LocalSpec.current)) {
                SystemBarIcons(Ytm.light)
                Column(Modifier.fillMaxSize().background(Ytm.bg).statusBarsPadding().navigationBarsPadding().imePadding()) {
                    Row(Modifier.fillMaxWidth().height(56.dp).padding(start = 6.dp, end = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                        IconButton(Icons.Close, stringResource(R.string.close), { finishWith(null) })
                        Spacer(Modifier.width(6.dp))
                        Column(Modifier.weight(1f)) {
                            Text(stringResource(site.title), color = Ytm.text, style = tight(16.sp, FontWeight.Bold), maxLines = 1)
                            Text(
                                page.substringAfter("://").substringBefore('/').ifEmpty { stringResource(R.string.sign_in_loading) },
                                color = Ytm.dim, fontSize = 12.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                    if (otherAccount) {
                        BoxWithConstraints(Modifier.fillMaxWidth()) {
                            Text(
                                stringResource(R.string.import_spotify_use_email), color = Ytm.text, fontSize = 13.5.sp, lineHeight = 1.4.em, fontWeight = FontWeight.SemiBold,
                                // At most half of what is left under the bar, then it scrolls: the page keeps the other half.
                                modifier = Modifier.fillMaxWidth().heightIn(max = maxHeight / 2).verticalScroll(rememberScrollState())
                                    .padding(start = 16.dp, end = 16.dp, bottom = 12.dp).semantics { liveRegion = LiveRegionMode.Polite },
                            )
                        }
                    }
                    web?.let { view -> AndroidView(factory = { view }, modifier = Modifier.fillMaxWidth().weight(1f)) }
                }
            } }
        }
        // The first WebView of the process loads its engine, which can take seconds: the screen
        // shows first (one frame drawn), then the WebView is made.
        android.view.Choreographer.getInstance().postFrameCallback {
            window.decorView.post { if (!isFinishing && !isDestroyed) makeWeb(savedInstanceState) }
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun makeWeb(savedInstanceState: Bundle?) {
        // The system WebView reads its own files as it starts; that is its business, not the app's.
        val policy = StrictMode.allowThreadDiskReads()
        val view = try {
            WebView(this)
        } finally {
            StrictMode.setThreadPolicy(policy)
        }
        // Said before a page loads: left out, the height counts as "wrap content", and the WebView
        // then lays pages out with no height, so one that fills the screen (100vh) shows nothing.
        view.layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT)
        val cookies = CookieManager.getInstance()
        // Start clean: no one else's session is picked up.
        cookies.removeAllCookies(null)
        cookies.setAcceptCookie(true)
        cookies.setAcceptThirdPartyCookies(view, true)
        view.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            cacheMode = WebSettings.LOAD_NO_CACHE
            setSupportMultipleWindows(false)
            // The phone's own browser, as far as the page can tell: an embedded view's marks
            // ("; wv" and "Version/4.0") are left out. Spotify's page gets the WebView's own.
            if (site == SignInSite.YouTube) userAgentString = userAgentString.replace("; wv", "").replace(Regex("Version/\\d+(\\.\\d+)* "), "")
        }
        view.webViewClient = object : WebViewClient() {
            /** Asked about redirects too. Frames in a page are left alone: Spotify's check that a person signs in is one. */
            override fun shouldOverrideUrlLoading(v: WebView, request: WebResourceRequest): Boolean {
                if (site != SignInSite.Spotify || !request.isForMainFrame) return false
                val url = request.url.toString()
                when (spotifyWay(url)) {
                    SpotifyWay.Here -> return false
                    SpotifyWay.OtherAccount -> otherAccount = true
                    SpotifyWay.Browser -> if (request.hasGesture()) openInBrowser(this@SignInActivity, url)
                    SpotifyWay.Nowhere -> {}
                }
                return true
            }

            /** The few ways to a page that aren't asked about above (a form sent there) end here. */
            override fun onPageStarted(v: WebView, url: String, favicon: Bitmap?) {
                if (site != SignInSite.Spotify || spotifyWay(url) != SpotifyWay.OtherAccount) return
                otherAccount = true
                v.stopLoading()
                // Not for ever, should the page lead there by itself.
                if (turnedBack++ < MAX_TURNS) {
                    turning = true
                    v.loadUrl(site.start)
                }
            }

            /** Only for a page that did come, never for one that was stopped on its way. */
            override fun onPageCommitVisible(v: WebView, url: String) {
                if (site != SignInSite.Spotify || spotifyWay(url) != SpotifyWay.Here) return
                if (turning) turning = false else otherAccount = false
            }

            override fun onPageFinished(v: WebView, url: String) {
                // A page that was stopped ends up here too, with its address: Spotify's is still the one that shows.
                val at = if (site == SignInSite.Spotify) v.url ?: url else url
                page = at
                if (!at.startsWith(site.done)) return
                val cookie = cookies.getCookie(site.done)
                when (site) {
                    SignInSite.YouTube -> if (cookie != null && cookie.split(';').any { it.trim().startsWith("SAPISID=") }) finishWith(cookie)
                    SignInSite.Spotify -> cookieValue(cookie, "sp_dc")?.let { finishWith(it) }
                }
            }
        }
        // Spotify's later steps need the cookies that were just cleared, so its page begins again.
        if (savedInstanceState == null || site == SignInSite.Spotify) view.loadUrl(site.startFor(intent.getStringExtra(EMAIL))) else view.restoreState(savedInstanceState)
        web = view
        pages++
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        // Spotify's page begins again, and what it keeps can hold the email that was typed.
        if (site == SignInSite.YouTube) web?.saveState(outState)
    }

    /** Hands [cookie] over (null: closed without signing in) and closes. Of Spotify's it is the value alone. */
    private fun finishWith(cookie: String?) {
        if (done) return
        done = true
        val model = AppModel.get(this)
        when (site) {
            SignInSite.YouTube -> model.account.completeSignIn(cookie)
            SignInSite.Spotify -> model.spotify.completeSignIn(cookie)
        }
        // At once: Android may take its time to get to [onDestroy].
        if (web != null) clearCookies()
        finish()
    }

    override fun onDestroy() {
        wipe()
        super.onDestroy()
    }

    /** Nothing of the sign-in stays in the WebView: cookies, storage, cache, history, form data. */
    private fun wipe() {
        val view = web ?: return
        web = null
        pages--
        // A newer sign-in page needs its own, and wipes as it closes.
        if (pages == 0) {
            clearCookies()
            WebStorage.getInstance().deleteAllData()
        }
        view.stopLoading()
        view.clearCache(true)
        view.clearHistory()
        view.clearFormData()
        (view.parent as? android.view.ViewGroup)?.removeView(view)
        view.destroy()
    }

    private fun clearCookies() {
        CookieManager.getInstance().apply {
            removeAllCookies(null)
            flush()
        }
    }

    companion object {
        private const val SITE = "site"
        private const val EMAIL = "email"
        private const val MAX_TURNS = 3

        /** How many of these have a WebView now: what WebViews keep is theirs, and they wipe it as they begin and as they end. For the main thread. */
        internal var pages = 0
            private set

        /** Opens the sign-in page of [site], once however often it is tapped. [email] is filled in there ([SignInSite.startFor]). */
        fun intent(context: Context, site: SignInSite, email: String? = null): Intent =
            Intent(context, SignInActivity::class.java).putExtra(SITE, site.name).putExtra(EMAIL, email).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP)
    }
}
