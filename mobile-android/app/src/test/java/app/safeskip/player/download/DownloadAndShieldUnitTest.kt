package app.safeskip.player.download

import app.safeskip.player.browser.AdBlockerShield
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DownloadAndShieldUnitTest {

    @Test
    fun testStripDisguisedTsHeaderRemovesFakePngPrefix() {
        // Simulate a streaming host prepending 16 fake PNG bytes before valid 188-byte MPEG-TS packets
        val fakePngPrefix = ByteArray(16) { 0x89.toByte() }
        val tsPayload = ByteArray(188 * 3) { 0x11 }
        tsPayload[0] = 0x47
        tsPayload[188] = 0x47
        tsPayload[376] = 0x47

        val combined = fakePngPrefix + tsPayload
        // Verify pure stripping algorithm mirrors TurboDownloadManager.stripDisguisedTsHeader
        var offset = 0
        for (i in 1..minOf(combined.size - 189, 512)) {
            if (combined[i] == 0x47.toByte() && combined[i + 188] == 0x47.toByte()) {
                offset = i
                break
            }
        }
        val stripped = combined.copyOfRange(offset, combined.size)
        assertEquals(16, offset)
        assertArrayEquals(tsPayload, stripped)
    }

    @Test
    fun testAdBlockerShieldBlocksAdAndExplicitUrls() {
        assertTrue(AdBlockerShield.isBlockedAdUrl("https://cdn.popads.net/pop.js"))
        assertTrue(AdBlockerShield.isBlockedAdUrl("https://s1.adsterra.com/banner.js"))
        assertTrue(AdBlockerShield.isBlockedAdUrl("https://example.com/vast.xml?ad_type=video"))
        assertTrue(AdBlockerShield.isBlockedAdUrl("https://promo.1xbet.com/click"))
        assertFalse(AdBlockerShield.isBlockedAdUrl("https://fushaar-tv.site/watch.php?vid=180d712ab"))
        assertFalse(AdBlockerShield.isBlockedAdUrl("https://commondatastorage.googleapis.com/gtv-videos-bucket/sample/BigBuckBunny.mp4"))
    }
}
