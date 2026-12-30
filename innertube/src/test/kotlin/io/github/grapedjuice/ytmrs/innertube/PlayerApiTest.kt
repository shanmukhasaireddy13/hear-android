package io.github.grapedjuice.ytmrs.innertube

import kotlinx.serialization.json.JsonElement
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PlayerApiTest {
    private fun parse(s: String) = InnerTube.json.parseToJsonElement(s)

    @Test
    fun hlsAudioRenditionAndSegments() {
        val master = """
            #EXTM3U
            #EXT-X-MEDIA:URI="https://m/itag/233/index.m3u8",TYPE=AUDIO,GROUP-ID="233",NAME="Default"
            #EXT-X-MEDIA:URI="https://m/itag/234/index.m3u8",TYPE=AUDIO,GROUP-ID="234",NAME="Default",DEFAULT=YES
            #EXT-X-STREAM-INF:BANDWIDTH=149344,CODECS="avc1.4D400C,mp4a.40.2",AUDIO="234"
            https://m/video.m3u8
        """.trimIndent()
        assertEquals("https://m/itag/234/index.m3u8", PlayerApi.hlsAudioPlaylist(master, "234", null))
        // A track the manifest doesn't name: the group's first.
        assertEquals("https://m/itag/234/index.m3u8", PlayerApi.hlsAudioPlaylist(master, "234", "en.4"))
        assertNull(PlayerApi.hlsAudioPlaylist(master, "140", null))
        val media = "#EXTM3U\n#EXT-X-TARGETDURATION:7\n#EXTINF:7.0,\nhttps://s/0\n#EXTINF:7.0,\nhttps://s/1\n#EXTINF:5.04,\nhttps://s/2\n#EXT-X-ENDLIST\n"
        assertEquals(listOf(0.0 to "https://s/0", 7.0 to "https://s/1", 14.0 to "https://s/2") to 19.04, PlayerApi.hlsSegments(media))
        // A duration that doesn't read counts as 0 s.
        val odd = "#EXTM3U\n#EXTINF:7.0,\nhttps://s/0\n#EXTINF:abc,\nhttps://s/1\n#EXTINF:5.0,\nhttps://s/2\n#EXT-X-ENDLIST\n"
        assertEquals(listOf(0.0 to "https://s/0", 7.0 to "https://s/1", 7.0 to "https://s/2") to 12.0, PlayerApi.hlsSegments(odd))
    }

    @Test
    fun aDubbedVideosHlsPlaysItsOwnTrack() {
        val master = """
            #EXTM3U
            #EXT-X-MEDIA:URI="https://m/234/ar",TYPE=AUDIO,GROUP-ID="234",LANGUAGE="ar",NAME="Arabic - dubbed",YT-EXT-AUDIO-CONTENT-ID="ar.3",DEFAULT=NO
            #EXT-X-MEDIA:URI="https://m/234/en",TYPE=AUDIO,GROUP-ID="234",LANGUAGE="en-US",NAME="American English - original",YT-EXT-AUDIO-CONTENT-ID="en-US.4",DEFAULT=NO
        """.trimIndent()
        assertEquals("https://m/234/en", PlayerApi.hlsAudioPlaylist(master, "234", "en-US.4"))
        assertEquals("https://m/234/ar", PlayerApi.hlsAudioPlaylist(master, "234", null))
        val uriless = "#EXT-X-MEDIA:TYPE=AUDIO,GROUP-ID=\"234\",NAME=\"Muxed\"\n$master"
        assertEquals("https://m/234/ar", PlayerApi.hlsAudioPlaylist(uriless, "234", null))
    }

    @Test
    fun aDubbedVideoPlaysItsOriginalTrack() {
        val dub = "Cg8KBWFjb250EgZkdWJiZWQKCgoEbGFuZxICYXI"
        val original = "ChEKBWFjb250EghvcmlnaW5hbAoNCgRsYW5nEgVlbi1VUw"
        assertTrue(PlayerApi.isOriginal(original))
        assertFalse(PlayerApi.isOriginal(dub))
        assertFalse(PlayerApi.isOriginal("not base64!"))
        fun f(itag: Int, xtags: String?, id: String, default: Boolean) = parse(
            """{"itag":$itag,"url":"https://a/$itag/$id","audioTrack":{"id":"$id","audioIsDefault":$default}""" +
                (xtags?.let { ""","xtags":"$it"""" } ?: "") + "}",
        )
        val dubbed = listOf(f(140, dub, "ar.3", false), f(140, original, "en-US.4", true), f(251, dub, "ar.3", true), f(251, original, "en-US.4", false))
        assertEquals("https://a/140/en-US.4", PlayerApi.audioFormat(dubbed, 140)["url"].str)
        // The original even where a dub is marked default.
        assertEquals("https://a/251/en-US.4", PlayerApi.audioFormat(dubbed, 251)["url"].str)
        // Without xtags, the default track.
        val untagged = listOf(f(140, null, "ar.3", false), f(140, null, "en.4", true))
        assertEquals("https://a/140/en.4", PlayerApi.audioFormat(untagged, 140)["url"].str)
        val song = listOf(parse("""{"itag":140,"url":"https://a/140"}"""))
        assertEquals("https://a/140", PlayerApi.audioFormat(song, 140)["url"].str)
        assertNull(PlayerApi.audioFormat(song, 251))
    }

    @Test
    fun pickAudioPrefersOpusThenAac() {
        val resp = parse(
            """{"streamingData":{"adaptiveFormats":[
            {"itag":139,"url":"https://a/139","contentLength":"1126625","approxDurationMs":"182000"},
            {"itag":251,"url":"https://a/251","contentLength":"2200000","approxDurationMs":"182000","loudnessDb":-3.5}]},
            "playerConfig":{"audioConfig":{"perceptualLoudnessDb":-10.0}}}""",
        )
        val opus = PlayerApi.pickAudio(resp, Want.Play, "ua")!!
        assertEquals(Triple("https://a/251", 2_200_000L, true), Triple(opus.url, opus.size, opus.opus))
        assertEquals(-3.5f, opus.loudnessDb)
        val aac = PlayerApi.pickAudio(resp, Want.Aac, "ua")!!
        assertEquals(Triple("https://a/139", 1_126_625L, false), Triple(aac.url, aac.size, aac.opus))
        // No loudness of its own: the track's, against the -14 LUFS target.
        assertEquals(4.0f, aac.loudnessDb)
        assertEquals(182_000L, aac.durationMs)
        // A format without a URL is skipped.
        assertNull(PlayerApi.pickAudio(parse("""{"streamingData":{"adaptiveFormats":[{"itag":140,"contentLength":"1"}]}}"""), Want.Play, "ua"))
    }

    @Test
    fun loudnessIsTheSameWhicheverClientAnswered() {
        fun answer(db: Double, target: Int) = parse(
            """{"streamingData":{"adaptiveFormats":[{"itag":251,"loudnessDb":$db,"trackAbsoluteLoudnessLkfs":-3.52}]},
            "playerConfig":{"audioConfig":{"loudnessTargetLkfs":$target}}}""",
        )
        fun of(resp: JsonElement) = PlayerApi.loudness(resp, PlayerApi.formats(resp).single())!!
        val visionos = of(answer(10.48, -14))
        assertEquals(10.48f, visionos, 0.001f)
        assertEquals(visionos, of(answer(3.48, -7)))
    }

    @Test
    fun loudnessFallsBackInOrder() {
        fun of(format: String, audio: String) =
            PlayerApi.loudness(parse("""{"playerConfig":{"audioConfig":{$audio}}}"""), parse("{$format}"))
        val track = """"trackAbsoluteLoudnessLkfs":-9,"perceptualLoudnessDb":-10"""
        // The format's absolute figure, before everything else.
        assertEquals(6f, of(""""trackAbsoluteLoudnessLkfs":-8,"loudnessDb":1""", """"loudnessTargetLkfs":-7,$track"""))
        // Its own figure, against the response's target, -14 when it names none.
        assertEquals(8f, of(""""loudnessDb":1""", """"loudnessTargetLkfs":-7,$track"""))
        assertEquals(1f, of(""""loudnessDb":1""", track))
        // The track's absolute figure, then its perceptual one, whatever the target.
        assertEquals(5f, of("", """"loudnessTargetLkfs":-7,$track"""))
        assertEquals(4f, of("", """"loudnessTargetLkfs":-7,"perceptualLoudnessDb":-10"""))
        assertEquals(4f, of("", """"perceptualLoudnessDb":-10"""))
        assertNull(of("", """"loudnessTargetLkfs":-7"""))
        assertNull(PlayerApi.loudness(parse("{}"), null))
    }

    @Test
    fun betweenFindsYtcfgValues() {
        val html = """ytcfg.set({"INNERTUBE_CLIENT_VERSION":"1.20261006.10.00","VISITOR_DATA":"Cgt4eXo%3D"});"""
        assertEquals("1.20261006.10.00", between(html, "\"INNERTUBE_CLIENT_VERSION\":\"", "\""))
        assertEquals("Cgt4eXo%3D", between(html, "\"VISITOR_DATA\":\"", "\""))
        assertNull(between(html, "\"MISSING\":\"", "\""))
    }

    @Test
    fun squareCropsStayCropped() {
        val base = "https://yt3.ggpht.com/abc"
        assertEquals("$base=w544-h544-p-l90-rj", sized("$base=w120-h120-p-l90-rj", 544))
        assertEquals("$base=w544-h544-p-l90-rj", sized("$base=s88-c-k-c0x00ffffff-no-rj", 544))
        // Album art doesn't ask, and a wide banner isn't squared.
        assertEquals("https://lh3.googleusercontent.com/x=w544-h544-l90-rj", sized("https://lh3.googleusercontent.com/x=w120-h120-l90-rj", 544))
        assertEquals("https://lh3.googleusercontent.com/x=w544-h544-l90-rj", sized("https://lh3.googleusercontent.com/x=w1440-h600-p-l90-rj", 544))
        // Other hosts are left alone.
        assertEquals("https://i.ytimg.com/vi/a/hq720.jpg", sized("https://i.ytimg.com/vi/a/hq720.jpg", 544))
        assertEquals("https://i.ytimg.com/vi/3JBKp0YbSEc/maxresdefault.jpg", ytimgMax("https://i.ytimg.com/vi/3JBKp0YbSEc/hq720.jpg?sqp=-oay"))
        assertNull(ytimgMax("https://lh3.googleusercontent.com/abc=w544-h544"))
        val thumbs = listOf(Thumb("a", 60, 60), Thumb("b", 120, 120), Thumb("c", 544, 544))
        assertEquals("b", pickThumb(thumbs, 120)?.url)
        assertEquals("c", pickThumb(thumbs, 1000)?.url)
    }

    @Test
    fun localesFallBackOneByOne() {
        assertEquals(YtLocale("ja", "JP"), YtLocale.fromCodes("ja", "JP"))
        assertEquals(YtLocale("en", "JP"), YtLocale.fromCodes("xx", "JP"))
        assertEquals(YtLocale("iw", "IL"), YtLocale.fromSystem("he", "IL"))
        assertEquals(YtLocale("zh-TW", "TW"), YtLocale.fromSystem("zh", "TW"))
        assertEquals(YtLocale("en-GB", "GB"), YtLocale.fromSystem("en", "GB"))
        assertEquals(YtLocale("es-419", "MX"), YtLocale.fromSystem("es", "MX"))
        assertEquals(YtLocale("en", "US"), YtLocale.fromSystem("en", "US"))
    }

    @Test
    fun retriesAreForRefusalsAndTimeouts() {
        assertTrue(InnerTube.retryable(ApiError(403, "")))
        assertTrue(InnerTube.retryable(ApiError(400, "")))
        assertTrue(InnerTube.retryable(ApiError(503, "")))
        assertFalse(InnerTube.retryable(ApiError(404, "")))
        assertTrue(InnerTube.retryable(java.net.SocketTimeoutException()))
        assertFalse(InnerTube.retryable(java.net.UnknownHostException()))
    }
}
