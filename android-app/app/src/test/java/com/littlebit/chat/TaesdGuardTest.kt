package com.littlebit.chat

import com.littlebit.chat.studio.TaesdGuard
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TaesdGuardTest {

    private val decoderOnly = 4_895_612L
    private val fullTaesd = 9_793_292L

    @Test fun `decoder only taesd falls back for photo edits`() {
        val decision = TaesdGuard.evaluate(decoderOnly, hasInitImage = true)

        assertFalse(decision.useTaesd)
        assertTrue(decision.notice!!.contains("decoder-only"))
        assertTrue(decision.notice.contains("full tiled VAE"))
    }

    @Test fun `decoder only taesd is allowed for text to image`() {
        val decision = TaesdGuard.evaluate(decoderOnly, hasInitImage = false)

        assertTrue(decision.useTaesd)
        assertTrue(decision.notice == null)
    }

    @Test fun `full taesd is allowed for text to image and photo edits`() {
        assertTrue(TaesdGuard.evaluate(fullTaesd, hasInitImage = false).useTaesd)
        assertTrue(TaesdGuard.evaluate(fullTaesd, hasInitImage = true).useTaesd)
    }

    @Test fun `disabled taesd never emits a fallback notice`() {
        val decision = TaesdGuard.evaluate(
            sizeBytes = decoderOnly,
            hasInitImage = true,
            enabled = false,
        )

        assertFalse(decision.useTaesd)
        assertTrue(decision.notice == null)
    }
}
