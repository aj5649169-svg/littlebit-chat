package com.littlebit.chat

import com.littlebit.chat.ui.SendGuard
import com.littlebit.chat.ui.appendDictationToDraft
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test

class DictationDraftTest {
    @Test
    fun `final dictation updates the typed draft while sending still requires a model`() {
        val draft = appendDictationToDraft("Already typed.", "  Spoken text.  ")

        assertEquals("Already typed. Spoken text.", draft)
        val decision = SendGuard.decide(SendGuard.Snapshot(hasDraft = !draft.isNullOrBlank(), modelLoaded = false))
        assertEquals(SendGuard.Gate.NO_MODEL, decision.gate)
        assertFalse(decision.proceeds)
    }

    @Test
    fun `final dictation keeps existing whitespace and supports an empty draft`() {
        assertEquals("Typed line\n  Spoken line.", appendDictationToDraft("Typed line\n  ", "Spoken line."))
        assertEquals("Spoken line.", appendDictationToDraft("", "Spoken line."))
    }

    @Test
    fun `blank final dictation leaves the draft alone`() {
        assertNull(appendDictationToDraft("Already typed.", " \n "))
    }
}
