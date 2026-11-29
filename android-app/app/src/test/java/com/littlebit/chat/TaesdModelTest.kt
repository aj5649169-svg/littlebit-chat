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

    @Test fun `diffusers layout and the 9_79 mb full model are accepted`() {
        assertNull(
            TaesdModel.validate(
                displayName = "diffusion_pytorch_model.safetensors",
                bytes = 9_790_000L,
                header = safeTensorsHeader(
                    """{"decoder.layers.0.weight":{"dtype":"F32"},"decoder.layers.0.bias":{"dtype":"F32"},"encoder.layers.0.weight":{"dtype":"F32"}}""",
                ),
                headerRead = true,
            ),
        )
        // The namespaced variant of the same Diffusers layout.
        assertNull(
            TaesdModel.validate(
                displayName = "diffusion_pytorch_model.safetensors",
                bytes = 9_793_292L,
                header = safeTensorsHeader("""{"taesd.decoder.layers.1.bias":{"dtype":"F32"}}"""),
                headerRead = true,
            ),
        )
    }

    @Test fun `diffusers encoder only file is still rejected`() {
        val error = TaesdModel.validate(
            displayName = "diffusion_pytorch_model.safetensors",
            bytes = 9_790_000L,
            header = safeTensorsHeader("""{"encoder.layers.0.weight":{"dtype":"F32"}}"""),
            headerRead = true,
        )
        assertNotNull(error)
        assertTrue(error!!.contains("decode"))
    }

    @Test fun `a decoder prefix inside another namespace is not a taesd decoder`() {
        val error = TaesdModel.validate(
            displayName = "diffusion_pytorch_model.safetensors",
            bytes = 9_790_000L,
            header = safeTensorsHeader(
                """{"unet.decoder.layers.0.weight":{"dtype":"F32"},"transformer.decoder.layers.1.weight":{"dtype":"F32"}}""",
            ),
            headerRead = true,
        )
        assertNotNull(error)
    }

    private fun safeTensorsHeader(json: String): ByteArray = json.toByteArray(Charsets.UTF_8)

    @Test fun `encoder only taesd is rejected because it cannot decode`() {
        val error = TaesdModel.validate(
            displayName = "taesd_encoder.safetensors",
            bytes = 4_895_600L,
        )

        assertNotNull(error)
        assertTrue(error!!.contains("decode"))
    }
}
