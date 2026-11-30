package app.rivo.vpn.core.security

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DeviceTokenCodecTest {

    @Test
    fun `deriveToken is deterministic per seed, unique across seeds, and matches RIVO1 format`() {
        val seedA = ByteArray(32) { i -> (i + 1).toByte() }
        val seedB = ByteArray(32) { i -> (i + 2).toByte() }

        val tokenA1 = DeviceTokenCodec.deriveToken(seedA)
        val tokenA2 = DeviceTokenCodec.deriveToken(seedA)
        val tokenB = DeviceTokenCodec.deriveToken(seedB)

        assertEquals(tokenA1, tokenA2)
        assertNotEquals(tokenA1, tokenB)
        assertTrue(DeviceTokenCodec.VALID_TOKEN_REGEX.matches(tokenA1))
        assertTrue(tokenA1.startsWith("RIVO1-"))
        assertEquals(9, tokenA1.split('-').size) // "RIVO1" + 8 groups of 4 hex chars
    }

    @Test
    fun `normalize accepts lowercase, whitespace, and repeated dashes, and rejects invalid strings`() {
        val seed = ByteArray(32) { 0x5A.toByte() }
        val canonical = DeviceTokenCodec.deriveToken(seed)

        val messy = "  ${canonical.lowercase().replace("-", " --  ")}  "
        assertEquals(canonical, DeviceTokenCodec.normalize(messy))

        assertNull(DeviceTokenCodec.normalize(""))
        assertNull(DeviceTokenCodec.normalize("RIVO2-AAAA-BBBB-CCCC-DDDD-EEEE-FFFF-0000-1111"))
        assertNull(DeviceTokenCodec.normalize("RIVO1-AAAA-BBBB-CCCC-DDDD-EEEE-FFFF-0000")) // only 7 groups
        assertNull(DeviceTokenCodec.normalize("RIVO1-ZZZZ-BBBB-CCCC-DDDD-EEEE-FFFF-0000-1111")) // non-hex
        assertNull(DeviceTokenCodec.normalize("not a token"))
    }

    @Test
    fun `fingerprint returns 8 colon-separated uppercase hex bytes deterministically`() {
        val seed = ByteArray(32) { 0x11.toByte() }
        val token = DeviceTokenCodec.deriveToken(seed)
        val fp1 = DeviceTokenCodec.fingerprint(token)
        val fp2 = DeviceTokenCodec.fingerprint(token)

        assertEquals(fp1, fp2)
        assertTrue(Regex("^[0-9A-F]{2}(:[0-9A-F]{2}){7}$").matches(fp1))
    }
}
