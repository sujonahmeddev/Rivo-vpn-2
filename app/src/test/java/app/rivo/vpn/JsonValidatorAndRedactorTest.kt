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
}
