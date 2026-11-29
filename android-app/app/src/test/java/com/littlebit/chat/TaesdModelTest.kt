package com.littlebit.chat

import com.littlebit.chat.studio.TaesdModel
import java.nio.ByteBuffer
import java.nio.ByteOrder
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

    @Test fun `browser renamed full taesd copy passes content validation`() {
        assertNull(
            TaesdModel.validate(
                displayName = "diffusion_pytorch_model (1).safetensors",
                bytes = 9_793_292L,
                header = safeTensorsHeader("""{"decoder.0.weight":{"dtype":"F32"}}"""),
                headerRead = true,
            ),
        )
        assertNull(
            TaesdModel.validate(
                displayName = "taesd (2).safetensors",
                bytes = 9_793_292L,
                header = safeTensorsHeader("""{"taesd.decoder.1.bias":{"dtype":"F32"}}"""),
                headerRead = true,
            ),
        )
    }

    @Test fun `renamed non-taesd safetensors is still rejected`() {
        val error = TaesdModel.validate(
            displayName = "diffusion_pytorch_model (1).safetensors",
            bytes = 9_793_292L,
            header = safeTensorsHeader("""{"transformer.decoder.layers.0.weight":{"dtype":"F32"}}"""),
            headerRead = true,
        )
        assertNotNull(error)
        assertTrue(error!!.contains("decoder"))
    }

    private fun safeTensorsHeader(json: String): ByteArray {
        val body = json.toByteArray(Charsets.UTF_8)
        return ByteBuffer.allocate(8 + body.size)
            .order(ByteOrder.LITTLE_ENDIAN)
            .putLong(body.size.toLong())
            .put(body)
            .array()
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
