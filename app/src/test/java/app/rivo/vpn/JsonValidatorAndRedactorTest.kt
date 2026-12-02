package app.rivo.vpn

import app.rivo.vpn.core.security.Redactor
import app.rivo.vpn.net.tools.JsonValidationResult
import app.rivo.vpn.net.tools.JsonValidator
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class JsonValidatorAndRedactorTest {

    @Test
    fun `JsonValidator validates and pretty-prints valid JSON and computes compact length`() {
        val res = JsonValidator.validate("""{ "b": 2 , "a": [ true, null ] }""")
        assertTrue(res is JsonValidationResult.Valid)
        val valid = res as JsonValidationResult.Valid
        assertEquals("""{"b":2,"a":[true,null]}""".length, valid.compactLength)
        assertTrue(valid.prettyPrinted.contains("\n"))
    }

    @Test
    fun `JsonValidator reports accurate 1-based line, column, and 0-based offset on invalid JSON`() {
        val input = "{\n  \"a\": 1,\n  \"b\": ,\n}"
        val res = JsonValidator.validate(input)
        assertTrue(res is JsonValidationResult.Invalid)
        val invalid = res as JsonValidationResult.Invalid
        assertEquals(3, invalid.line)
        assertEquals(8, invalid.column)
        assertEquals(input.indexOf(",\n}"), invalid.offset)
    }

    @Test
    fun `Redactor masks passwords and PEM private keys while preserving publicKey`() {
        val raw = """
            password="mySecretPassword"
            -----BEGIN RSA PRIVATE KEY-----
            MIIEowIBAAKCAQEA
            -----END RSA PRIVATE KEY-----
        """.trimIndent()
        val redacted = Redactor.redact(raw)

        assertFalse(redacted.contains("mySecretPassword"))
        assertFalse(redacted.contains("MIIEowIBAAKCAQEA"))
        assertTrue(redacted.contains("password=<redacted>"))
        assertTrue(redacted.contains("[REDACTED PRIVATE KEY]"))

        assertFalse(Redactor.isSensitiveKey("publicKey"))
        assertFalse(Redactor.isSensitiveKey("hostKeyFingerprint"))
        assertTrue(Redactor.isSensitiveKey("password"))
        assertTrue(Redactor.isSensitiveKey("privateKey"))
    }

    @Test
    fun `a locked stage is scrubbed even when nothing is armed yet`() {
        // Home renders the status card from the *selected* config, which is not
        // necessarily armed in the redactor yet. The engine's own stage words name
        // the protocol, so scrubbing has to work on demand.
        Redactor.clearActiveLockedSecrets()
        val stage = "Verifying SSH host key for edge.example.com:2222 (vless)"
        val scrubbed = Redactor.scrubLockedStage(stage)
        listOf("SSH", "vless", "VLESS").forEach { forbidden ->
            assertFalse("\"$forbidden\" leaked from a locked stage: $scrubbed", scrubbed.contains(forbidden))
        }
        // The reason itself survives: the user still has to know what failed.
        assertTrue(scrubbed.contains("host key"))
        assertEquals("", Redactor.scrubLockedStage(""))
    }

    @Test
    fun `a protocol name alone is replaced with a neutral word`() {
        val scrubbed = Redactor.scrubLockedStage("DNSTT+SSH handshake failed")
        assertFalse(scrubbed.contains("DNSTT"))
        assertFalse(scrubbed.contains("SSH"))
        assertTrue(scrubbed.contains("tunnel"))
    }
}
