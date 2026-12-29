package io.github.grapedjuice.ytmrs.player

import androidx.media3.exoplayer.scheduler.Requirements
import io.github.grapedjuice.ytmrs.innertube.PlayerApi
import io.github.grapedjuice.ytmrs.innertube.Want
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class QualityRulesTest {
    @Test
    fun onWifiTheWifiQualityIsUsedWhateverTheMobileOne() {
        for (q in Quality.entries) for (m in listOf(null) + Quality.entries) {
            assertEquals(q, QualityRules.streaming(q, m, metered = false))
        }
    }

    @Test
    fun onMobileDataTheMobileQualityWinsWhenThereIsOne() {
        assertEquals(Quality.Saver, QualityRules.streaming(Quality.High, Quality.Saver, metered = true))
        assertEquals(Quality.High, QualityRules.streaming(Quality.Saver, Quality.High, metered = true))
        // "Same as Wi-Fi".
        assertEquals(Quality.Standard, QualityRules.streaming(Quality.Standard, null, metered = true))
    }

    @Test
    fun streamingFormatsPerQualityNetworkAndPremium() {
        // Premium or not, the asked format is the same: the resolver falls back quietly where the account has no 256 kbps stream.
        val table = mapOf(Quality.High to Want.High, Quality.Standard to Want.Play, Quality.Saver to Want.Saver)
        for ((q, want) in table) assertEquals(want, QualityRules.want(q))
        // Without Premium High plays what Standard does.
        assertEquals(Want.Play, QualityRules.want(Quality.High).standard)
        assertEquals(PlayerApi.itagsFor(Want.Play), PlayerApi.itagsFor(QualityRules.want(Quality.High).standard))
        // With it, the 256 kbps itags come first.
        assertEquals(774, PlayerApi.itagsFor(QualityRules.want(Quality.High)).first())
        assertEquals(250, PlayerApi.itagsFor(QualityRules.want(Quality.Saver)).first())
        assertEquals(251, PlayerApi.itagsFor(QualityRules.want(Quality.Standard)).first())
    }

    @Test
    fun untilAQualityIsPickedAPremiumAccountGetsHigh() {
        assertEquals(Quality.High, QualityRules.effective(null, premium = true))
        // Free, signed out or not known yet.
        assertEquals(Quality.Standard, QualityRules.effective(null, premium = false))
        for (q in Quality.entries) for (premium in listOf(false, true)) assertEquals(q, QualityRules.effective(q, premium))
    }

    @Test
    fun downloadsAreFetchedInTheFormatAndQualityAsked() {
        assertEquals(Want.Aac, QualityRules.download(Quality.Standard, DownloadFormat.Aac))
        assertEquals(Want.AacSaver, QualityRules.download(Quality.Saver, DownloadFormat.Aac))
        assertEquals(Want.HighAac, QualityRules.download(Quality.High, DownloadFormat.Aac))
        assertEquals(Want.Play, QualityRules.download(Quality.Standard, DownloadFormat.Opus))
        assertEquals(Want.Saver, QualityRules.download(Quality.Saver, DownloadFormat.Opus))
        assertEquals(Want.HighOpus, QualityRules.download(Quality.High, DownloadFormat.Opus))
        // AAC downloads never ask for Opus, High or not.
        for (q in Quality.entries) {
            val itags = PlayerApi.itagsFor(QualityRules.download(q, DownloadFormat.Aac))
            assertTrue(itags.none { it in PlayerApi.OPUS })
        }
        // And a High one without Premium is the standard one.
        assertEquals(Want.Aac, QualityRules.download(Quality.High, DownloadFormat.Aac).standard)
        assertEquals(Want.Play, QualityRules.download(Quality.High, DownloadFormat.Opus).standard)
    }

    @Test
    fun aDownloadRequestKeepsItsFormatAndQuality() {
        for (f in DownloadFormat.entries) for (q in Quality.entries) {
            assertEquals(f to q, Offline.parseRequestData(Offline.requestData(f, q)))
        }
        // Downloads made before the quality existed hold the format alone.
        assertEquals(DownloadFormat.Opus to Quality.Standard, Offline.parseRequestData("Opus"))
        assertEquals(DownloadFormat.Aac to Quality.Standard, Offline.parseRequestData("garbage"))
    }

    @Test
    fun wifiOnlyHoldsDownloadsOnAMeteredNetworkAndAnyNetworkLetsThemRunOtherwise() {
        val wifiOnly = Offline.requirements(true)
        val any = Offline.requirements(false)
        // Media3 counts an unmetered network as a network too.
        assertEquals(Requirements.NETWORK_UNMETERED or Requirements.NETWORK, wifiOnly.requirements)
        assertEquals(Requirements.NETWORK, any.requirements)
        // What Media3 checks the network against: the flag for an unmetered one is what mobile data lacks.
        assertTrue(wifiOnly.requirements and Requirements.NETWORK_UNMETERED != 0)
        assertTrue(any.requirements and Requirements.NETWORK_UNMETERED == 0)
        assertNull(Offline.waitingText(0))
        assertEquals(R.string.download_waiting_wifi, Offline.waitingText(Requirements.NETWORK_UNMETERED))
        assertEquals(R.string.download_waiting_network, Offline.waitingText(Requirements.NETWORK))
    }

    @Test
    fun nothingPickedIsAskedInHighUnlessTheAccountCantHaveIt() {
        assertEquals(Quality.High, QualityRules.asked(null, mayHavePremium = true))
        assertEquals(Quality.Standard, QualityRules.asked(null, mayHavePremium = false))
        assertEquals(Quality.Standard, QualityRules.asked(Quality.High, mayHavePremium = false))
        assertEquals(Quality.High, QualityRules.asked(Quality.High, mayHavePremium = true))
        for (q in listOf(Quality.Standard, Quality.Saver)) for (may in listOf(false, true)) assertEquals(q, QualityRules.asked(q, may))
    }

    @Test
    fun aVpnOverWiFiOrACableIsNotMobileData() {
        fun mobile(vpn: Boolean, wifi: Boolean = false, ethernet: Boolean = false, cellular: Boolean = false, under: Boolean = true) =
            QualityRules.mobileData(metered = true, vpn = vpn, wifi = wifi, ethernet = ethernet, cellular = cellular) { under }
        assertFalse(mobile(vpn = true, wifi = true))
        assertFalse(mobile(vpn = true, ethernet = true))
        assertTrue(mobile(vpn = true, cellular = true))
        assertTrue(mobile(vpn = true, wifi = true, cellular = true))
        assertTrue(mobile(vpn = true))
        // A Wi-Fi marked metered, a phone's hotspot say.
        assertTrue(mobile(vpn = false, wifi = true))
        assertFalse(QualityRules.mobileData(metered = false, vpn = false, wifi = false, ethernet = false, cellular = true) { false })
        // A metered Wi-Fi or cable under the VPN, or none found.
        assertTrue(mobile(vpn = true, wifi = true, under = false))
        assertTrue(mobile(vpn = true, ethernet = true, under = false))
    }

    @Test
    fun onlyAnUnmeteredWiFiOrCableThatIsNoVpnCountsUnderOne() {
        fun base(vpn: Boolean = false, wifi: Boolean = false, ethernet: Boolean = false, notMetered: Boolean = true) =
            QualityRules.unmeteredBase(vpn = vpn, wifi = wifi, ethernet = ethernet, notMetered = notMetered)
        assertTrue(base(wifi = true))
        assertTrue(base(ethernet = true))
        assertFalse(base(wifi = true, notMetered = false))
        assertFalse(base(ethernet = true, notMetered = false))
        assertFalse(base(vpn = true, wifi = true))
        // Mobile data.
        assertFalse(base())
    }

    @Test
    fun theNetworkUnderneathIsLookedForOnlyForAVpn() {
        val look: () -> Boolean = { error("not to be asked") }
        assertFalse(QualityRules.mobileData(metered = false, vpn = true, wifi = true, ethernet = false, cellular = false, look))
        assertTrue(QualityRules.mobileData(metered = true, vpn = false, wifi = true, ethernet = false, cellular = false, look))
        assertTrue(QualityRules.mobileData(metered = true, vpn = true, wifi = false, ethernet = false, cellular = true, look))
    }

    @Test
    fun aSavedNoRulesPremiumOutUnlessSaidByHand() {
        assertTrue(QualityRules.mayHavePremium(notRuledOut = true, byHand = false, saved = null))
        assertTrue(QualityRules.mayHavePremium(notRuledOut = true, byHand = false, saved = true))
        assertFalse(QualityRules.mayHavePremium(notRuledOut = true, byHand = false, saved = false))
        assertTrue(QualityRules.mayHavePremium(notRuledOut = true, byHand = true, saved = false))
        // Signed out, or this launch's check said no.
        assertFalse(QualityRules.mayHavePremium(notRuledOut = false, byHand = false, saved = true))
    }
}
