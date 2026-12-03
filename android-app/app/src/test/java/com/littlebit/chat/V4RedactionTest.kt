package com.littlebit.chat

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
}
