package com.littlebit.chat

import com.littlebit.chat.data.ModelValidation
import com.littlebit.chat.engine.GgufReport
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * T44: the pure evaluator must distinguish an incomplete prefix window from a
 * corrupt file, and must block a file that is the wrong role.
 */
class ModelValidationTest {

    private fun report(
        status: Int = 0,
        flags: Int = ModelValidation.FLAG_HAS_ARCHITECTURE or
            ModelValidation.FLAG_HAS_TOKENIZER or
            ModelValidation.FLAG_HAS_CHAT_TEMPLATE,
        compat: Int = 0,
    ) = GgufReport(
        status = status,
        flags = flags,
        compat = compat,
        version = 3,
        tensorCount = 1,
        kvCount = 4,
        tensorBytes = 1024,
        alignment = 32,
        blockCount = 1,
        contextLength = 4096,
        headCount = 8,
        headCountKv = 8,
        embeddingLength = 128,
        fileType = 15,
        tensorTypeCount = 1,
    )

    @Test
    fun `a valid text model passes`() {
        val verdict = ModelValidation.evaluate(report(), ModelValidation.ROLE_TEXT)
        assertTrue(verdict.ok)
        assertNull(verdict.message)
        assertTrue(verdict.warnings.isEmpty())
    }

    @Test
    fun `an incomplete window is inconclusive not corrupt`() {
        val verdict = ModelValidation.evaluate(
            report(status = ModelValidation.ERR_INCOMPLETE),
            ModelValidation.ROLE_TEXT,
        )
        assertTrue(verdict.ok)
        assertTrue(verdict.inconclusive)
        assertNull(verdict.message)
    }

    @Test
    fun `a genuinely truncated file is refused`() {
        val verdict = ModelValidation.evaluate(
            report(status = ModelValidation.ERR_TRUNCATED),
            ModelValidation.ROLE_TEXT,
        )
        assertFalse(verdict.ok)
        assertTrue(verdict.message.orEmpty().contains("ends before its GGUF header"))
    }

    @Test
    fun `every structural error is refused with a specific message`() {
        val errors = listOf(
            ModelValidation.ERR_BAD_MAGIC,
            ModelValidation.ERR_VERSION,
            ModelValidation.ERR_COUNTS,
            ModelValidation.ERR_METADATA,
            ModelValidation.ERR_DUPLICATE,
            ModelValidation.ERR_TENSOR,
            ModelValidation.ERR_ALIGNMENT,
            ModelValidation.ERR_OVERFLOW,
        )
        for (status in errors) {
            val verdict = ModelValidation.evaluate(report(status = status), ModelValidation.ROLE_TEXT)
            assertFalse("status=$status", verdict.ok)
            assertTrue("status=$status", !verdict.message.isNullOrBlank())
        }
    }

    @Test
    fun `a projector is refused as a text model`() {
        val verdict = ModelValidation.evaluate(
            report(compat = ModelValidation.COMPAT_ERR_PROJECTOR_AS_TEXT),
            ModelValidation.ROLE_TEXT,
        )
        assertFalse(verdict.ok)
        assertTrue(verdict.message.orEmpty().contains("projector"))
    }

    @Test
    fun `a text model is refused as a projector`() {
        val verdict = ModelValidation.evaluate(
            report(compat = ModelValidation.COMPAT_ERR_TEXT_AS_PROJECTOR),
            ModelValidation.ROLE_PROJECTOR,
        )
        assertFalse(verdict.ok)
        assertTrue(verdict.message.orEmpty().contains("not a CLIP vision projector"))
    }

    @Test
    fun `a diffusion file is refused as a text model`() {
        val verdict = ModelValidation.evaluate(
            report(compat = ModelValidation.COMPAT_ERR_DIFFUSION_AS_TEXT),
            ModelValidation.ROLE_TEXT,
        )
        assertFalse(verdict.ok)
        assertTrue(verdict.message.orEmpty().contains("diffusion"))
    }

    @Test
    fun `an unsupported quantization is refused`() {
        val verdict = ModelValidation.evaluate(
            report(compat = ModelValidation.COMPAT_ERR_UNSUPPORTED_QUANTIZATION),
            ModelValidation.ROLE_TEXT,
        )
        assertFalse(verdict.ok)
        assertTrue(verdict.message.orEmpty().contains("quantization"))
    }

    @Test
    fun `warnings never block a load`() {
        val verdict = ModelValidation.evaluate(
            report(
                compat = ModelValidation.COMPAT_WARN_MISSING_TOKENIZER or
                    ModelValidation.COMPAT_WARN_NO_CHAT_TEMPLATE or
                    ModelValidation.COMPAT_WARN_TENSOR_BOUNDS_UNCHECKED,
            ),
            ModelValidation.ROLE_TEXT,
        )
        assertTrue(verdict.ok)
        assertEquals(3, verdict.warnings.size)
    }

    @Test
    fun `a custom quantization warning is informative only`() {
        val verdict = ModelValidation.evaluate(
            report(compat = ModelValidation.COMPAT_WARN_TENSOR_BOUNDS_UNCHECKED),
            ModelValidation.ROLE_TEXT,
        )
        assertTrue(verdict.ok)
        assertTrue(verdict.warnings.single().contains("tensor bounds"))
    }
}
