package app.rivo.vpn

import app.rivo.vpn.core.security.CredentialCipher
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Two encryption eras must coexist without ever losing a stored credential.
 *
 * Legacy:  key = SHA-256(seed file)
 * Keystore: key = SHA-256(seed file + secret that only the chip can unwrap)
 *
 * The important properties are behavioural, so they are tested without a real
 * Keystore: a Keystore-era value is tagged and readable, a legacy value is still
 * readable after the Keystore exists, and nothing silently decrypts to "".
 */
class CredentialCipherKeystoreTest {

    private val seed = ByteArray(32) { (it * 7).toByte() }
    private val keystoreSecret = ByteArray(32) { (it * 13).toByte() }

    @Test
    fun `legacy values stay readable once the keystore key exists`() {
        val legacy = CredentialCipher(seed)
        val stored = legacy.encrypt("super-secret")
        assertFalse("legacy values must not be tagged", stored.startsWith(CredentialCipher.KEYSTORE_PREFIX))

        // After the upgrade the cipher has both keys and must still read the old row.
        val upgraded = CredentialCipher(seed, keystoreSecret)
        assertEquals("super-secret", upgraded.decrypt(stored))
    }

    @Test
    fun `new values use the keystore era and are tagged`() {
        val cipher = CredentialCipher(seed, keystoreSecret)
        val stored = cipher.encrypt("super-secret")
        assertTrue(
            "a Keystore-era value must be tagged so the migration can find it",
            stored.startsWith(CredentialCipher.KEYSTORE_PREFIX),
        )
        assertEquals("super-secret", cipher.decrypt(stored))
        assertTrue(cipher.needsMigration("legacy-value-without-prefix"))
        assertFalse(cipher.needsMigration(stored))
    }

    @Test
    fun `a value from another device cannot be decrypted`() {
        val otherDevice = CredentialCipher(ByteArray(32) { 9 }, ByteArray(32) { 4 })
        val stored = otherDevice.encrypt("super-secret")
        val thisDevice = CredentialCipher(seed, keystoreSecret)
        // Falls back instead of throwing or returning garbage.
        assertEquals("", thisDevice.decrypt(stored))
    }

    @Test
    fun `the keystore key alone is not enough without the seed file`() {
        // This is the whole point of combining both halves: copying the Keystore
        // wrapped secret off the device still yields nothing without the seed.
        val withSeed = CredentialCipher(seed, keystoreSecret)
        val stored = withSeed.encrypt("super-secret")
        val seedOnly = CredentialCipher(seed)
        assertEquals("", seedOnly.decrypt(stored))
        val secretOnly = CredentialCipher(ByteArray(32) { 1 }, keystoreSecret)
        assertEquals("", secretOnly.decrypt(stored))
    }

    @Test
    fun `round trip works for empty and unicode values`() {
        val cipher = CredentialCipher(seed, keystoreSecret)
        assertEquals("", cipher.encrypt(""))
        assertEquals("", cipher.decrypt(""))
        val text = "পাসওয়ার্ড · ünïcode · 🔐"
        assertEquals(text, cipher.decrypt(cipher.encrypt(text)))
    }

    @Test
    fun `ciphertext differs for the same plaintext`() {
        val cipher = CredentialCipher(seed, keystoreSecret)
        assertNotEquals(cipher.encrypt("same"), cipher.encrypt("same"))
    }
}
