package com.littlebit.chat

import com.littlebit.chat.ui.v4.hasResidualSecrets
import com.littlebit.chat.ui.v4.redactSecrets
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Diagnostics must never display or export a credential.
 *
 * These cases mirror what real traces contain: provider headers, OpenAI-style
 * keys, `key=value` pairs and bare bearer tokens.
 */
class V4RedactionTest {

    @Test
    fun bearerTokenIsMasked() {
        val out = redactSecrets("request header: Authorization: Bearer sk-live-abcdef123456")
        assertFalse(out.contains("abcdef123456"))
        assertTrue(out.contains("••••••••"))
    }

    @Test
    fun openAiStyleKeyIsMasked() {
        val out = redactSecrets("provider key sk-or-v1-9f8e7d6c5b4a accepted")
        assertFalse(out.contains("9f8e7d6c5b4a"))
    }

    @Test
    fun queryAndAssignmentFormsAreMasked() {
        val out = redactSecrets("GET /v1/models?api_key=plainsecretvalue&x=1\npassword: hunter2")
        assertFalse(out.contains("plainsecretvalue"))
        assertFalse(out.contains("hunter2"))
        assertTrue(out.contains("x=1"))
    }

    @Test
    fun ordinaryDiagnosticsSurviveUnchanged() {
        val input = "Vulkan device: Mali-G615 (16 layers)\nGGUF mmap: 2140 MB pinned"
        assertEquals(input, redactSecrets(input))
    }

    @Test
    fun redactionIsIdempotent() {
        val once = redactSecrets("token=abcd1234secret")
        assertEquals(once, redactSecrets(once))
    }

    @Test
    fun jsonCloudAndPrivateKeysAreMasked() {
        val googleKey = "AIza" + "abcde01234".repeat(3) + "_-XYZ"
        val awsKey = "AKIA" + "IOSFODNN7EXAMPLE"
        val out = redactSecrets(
            "{\"api_key\":\"json-secret-value\",\"x\":1} " +
                "$awsKey $googleKey " +
                "-----BEGIN PRIVATE KEY-----\nMIIEvQIBADANBg\n-----END PRIVATE KEY-----",
        )
        assertFalse(out.contains("json-secret-value"))
        assertFalse(out.contains(awsKey))
        assertTrue(hasResidualSecrets(googleKey))
        assertTrue(hasResidualSecrets(awsKey))
        assertFalse(hasResidualSecrets(out))
        assertFalse(out.contains(googleKey))
        assertFalse(out.contains("MIIEvQIBADANBg"))
        assertTrue(out.contains("\"x\":1"))
    }

    @Test
    fun residualGateAcceptsRedactedTraceAndRejectsRawHeader() {
        val redacted = redactSecrets("X-API-Key: plainsecretvalue\nAuthorization: Bearer abcdef12345678")
        assertFalse(hasResidualSecrets(redacted))
        assertTrue(hasResidualSecrets("X-API-Key: plainsecretvalue"))
        assertTrue(hasResidualSecrets("Bearer abcdef12345678"))
    }

    @Test
    fun quotedAssignmentIsMaskedAndResidualCheckRejectsQuotedSecret() {
        val redacted = redactSecrets("""api_key: "plain-secret-value"; password="another-secret" """)
        assertFalse(redacted.contains("plain-secret-value"))
        assertFalse(redacted.contains("another-secret"))
        assertFalse(hasResidualSecrets(redacted))
        assertTrue(hasResidualSecrets("""api_key: "plain-secret-value""""))
    }

    @Test
    fun quotedCredentialsWithEscapesAndSingleQuotesAreMaskedInFull() {
        val input = """{"authToken":"first\"second","detail":"retained"} password='two words'"""
        assertTrue(hasResidualSecrets(input))
        val redacted = redactSecrets(input)
        assertEquals("""{"authToken":"••••••••","detail":"retained"} password='••••••••'""", redacted)
        assertFalse(hasResidualSecrets(redacted))
        assertEquals(redacted, redactSecrets(redacted))
    }

    @Test
    fun incompleteQuotedCredentialIsMaskedThroughEndOfTrace() {
        val input = "password=\"unfinished\nsecret\\"
        assertTrue(hasResidualSecrets(input))
        val redacted = redactSecrets(input)
        assertEquals("password=\"••••••••\"", redacted)
        assertFalse(hasResidualSecrets(redacted))
    }

    @Test
    fun providerQualifiedKeysAndAuthorizationAreMasked() {
        val input = "openai_api_key=synthetic-value\nhttp.authorization: Basic synthetic-value"
        assertTrue(hasResidualSecrets(input))
        val redacted = redactSecrets(input)
        assertEquals("openai_api_key=••••••••\nhttp.authorization: ••••••••", redacted)
        assertFalse(hasResidualSecrets(redacted))
    }

    @Test
    fun credentialWithMaskPrefixIsStillResidual() {
        assertTrue(hasResidualSecrets("token=••••••••suffix"))
    }
}
