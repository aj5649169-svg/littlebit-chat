package com.littlebit.chat

import com.littlebit.chat.studio.TaesdModel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TaesdModelTest {

    @Test fun `official full taesd url and filename are used`() {
        assertEquals(
            "https://huggingface.co/madebyollin/taesd/resolve/main/diffusion_pytorch_model.safetensors",
            TaesdModel.URL,
        )
        assertEquals("diffusion_pytorch_model.safetensors", TaesdModel.FILE_NAME)
    }

    @Test fun `official full taesd file passes validation`() {
        assertNull(
            TaesdModel.validate(
                displayName = "diffusion_pytorch_model.safetensors",
                bytes = 9_793_292L,
            ),
        )
    }

    @Test fun `decoder only taesd passes validation`() {
        assertNull(
            TaesdModel.validate(
                displayName = "taesd_decoder.safetensors",
                bytes = 4_895_612L,
            ),
        )
    }

    @Test fun `encoder only taesd is rejected because it cannot decode`() {
        val error = TaesdModel.validate(
            displayName = "taesd_encoder.safetensors",
            bytes = 4_895_600L,
        )

        assertNotNull(error)
        assertTrue(error!!.contains("decode"))
    }
}
