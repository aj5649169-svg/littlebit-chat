package com.littlebit.chat

import com.littlebit.chat.studio.ImageProgress
import com.littlebit.chat.studio.TaesdModel
import java.io.ByteArrayInputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * v1.5.0 regressions that do not need Android or a native engine.
 *
 * 1. TAESD must be identified by its SafeTensors tensor keys, so a browser-renamed
 *    download is accepted and a random `.safetensors` checkpoint is rejected.
 * 2. Image progress must stay monotonic across the sampling → VAE → done handoff,
 *    never rewinding to `Step 1 / 5` or back to weight loading.
 */
class V150RegressionTest {

    // ---------------------------------------------------------------- SafeTensors

    /** Builds a SafeTensors-style header: every key carries a `dtype` entry. */
    private fun header(vararg tensorNames: String): ByteArray = buildString {
        append('{')
        tensorNames.forEachIndexed { index, name ->
            if (index > 0) append(',')
            append("\"$name\":{\"dtype\":\"F32\",\"shape\":[1],\"data_offsets\":[0,4]}")
        }
        append('}')
    }.toByteArray()

    private fun fileWith(json: ByteArray): ByteArray {
        val prefix = ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN).putLong(json.size.toLong()).array()
        return prefix + json
    }

    @Test
    fun `full encoder decoder taesd passes`() {
        val json = header("decoder.0.weight", "decoder.1.weight", "encoder.0.weight")
        assertNull(TaesdModel.validate("diffusion_pytorch_model.safetensors", 9_793_292L, json))
    }

    @Test
    fun `decoder only taesd passes`() {
        val json = header("decoder.0.weight", "decoder.3.weight")
        assertNull(TaesdModel.validate("taesd_decoder.safetensors", 4_895_612L, json))
    }

    @Test
    fun `browser renamed taesd passes because validation is content based`() {
        val json = header("decoder.0.weight", "encoder.0.weight")
        assertNull(TaesdModel.validate("diffusion_pytorch_model (1).safetensors", 9_793_292L, json))
        assertNull(TaesdModel.validate("taesd (2).safetensors", 9_793_292L, json))
    }

    @Test
    fun `encoder only file is rejected with a decode explanation`() {
        val json = header("encoder.0.weight", "encoder.5.weight")
        val error = TaesdModel.validate("taesd_encoder.safetensors", 4_895_600L, json)
        assertNotNull(error)
        assertTrue(error!!.contains("decode"))
    }

    @Test
    fun `safetensors file without decoder tensors is rejected`() {
        val json = header("first_stage_model.post_quant_conv.weight", "model.diffusion_model.input_blocks.0.0.weight")
        assertNotNull(TaesdModel.validate("vae.safetensors", 9_793_292L, json))
    }

    @Test
    fun `garbage or truncated header is rejected`() {
        assertNotNull(TaesdModel.validate("taesd.safetensors", 9_793_292L, "not json at all".toByteArray()))
        assertNotNull(TaesdModel.validate("taesd.safetensors", 9_793_292L, ByteArray(0)))
        assertNotNull(TaesdModel.validate("taesd.safetensors", 9_793_292L, "{".toByteArray()))
    }

    @Test
    fun `malformed json header is rejected even when a pattern matches`() {
        val broken = "{\"decoder.0.weight\":{\"dtype\":}}".toByteArray()
        assertNull(TaesdModel.tensorNames(broken))
        assertNotNull(TaesdModel.validate("taesd.safetensors", 9_793_292L, broken))
    }

    @Test
    fun `unrelated decoder namespaces are rejected`() {
        val json = header("transformer.decoder.layers.0.weight")
        assertNotNull(TaesdModel.validate("taesd.safetensors", 9_793_292L, json))
    }

    @Test
    fun `taesd namespaced decoder tensors are accepted`() {
        val json = header("taesd.decoder.0.weight", "taesd.encoder.0.weight")
        assertNull(TaesdModel.validate("renamed (1).safetensors", 9_793_292L, json))
    }

    @Test
    fun `failed probe is rejected even for a taesd filename`() {
        assertNotNull(TaesdModel.validate("taesd.safetensors", 9_793_292L, null, headerRead = true))
    }

    @Test
    fun `non safetensors extension and tiny files are rejected`() {
        val json = header("decoder.0.weight")
        assertNotNull(TaesdModel.validate("model.gguf", 9_793_292L, json))
        assertNotNull(TaesdModel.validate("taesd.safetensors", 12L, json))
    }

    @Test
    fun `readHeader parses the length prefix and round trips the json`() {
        val json = header("decoder.0.weight", "encoder.0.weight")
        val file = fileWith(json)
        val parsed = TaesdModel.readHeader(ByteArrayInputStream(file), file.size.toLong())
        assertNotNull(parsed)
        assertEquals("decoder.0.weight", TaesdModel.tensorNames(parsed!!)?.first())
        assertNull(TaesdModel.validate("renamed (1).safetensors", 9_793_292L, parsed))
    }

    @Test
    fun `readHeader rejects an impossible declared length`() {
        val bogus = ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN).putLong(Long.MAX_VALUE).array()
        assertNull(TaesdModel.readHeader(ByteArrayInputStream(bogus), 1024L))
        val truncated = fileWith(header("decoder.0.weight")).copyOf(10)
        assertNull(TaesdModel.readHeader(ByteArrayInputStream(truncated), truncated.size.toLong()))
    }

    // -------------------------------------------------------------- ImageProgress

    @Test
    fun `sampling label keeps the requested denominator`() {
        assertEquals("Step 5 / 5", ImageProgress.samplingLabel(5, 5, 5))
        assertEquals("Step 1 / 5", ImageProgress.samplingLabel(1, 5, 5))
        // A loader callback must never be rendered as a step.
        assertFalse(ImageProgress.isSampling(1, 686, 5))
    }

    @Test
    fun `tracker goes sampling to vae without rewinding`() {
        val tracker = ImageProgress.Tracker()
        tracker.reset()
        val atStep = tracker.update(ImageProgress.Snapshot(ImageProgress.PHASE_SAMPLING, 5, 5, 5))
        assertEquals("Step 5 / 5", atStep.first)
        val stepFraction = atStep.second

        val decode = tracker.update(ImageProgress.Snapshot(ImageProgress.PHASE_VAE, 5, 5, 5))
        assertEquals("Decoding VAE…", decode.first)
        assertTrue(decode.second >= stepFraction)

        // The GPU→CPU fallback replays the loader; the UI must not fall back with it.
        val lazyLoad = tracker.update(ImageProgress.Snapshot(ImageProgress.PHASE_LOADING, 1, 686, 5))
        assertFalse(lazyLoad.first.startsWith("Loading weights"))
        assertFalse(lazyLoad.first == "Step 1 / 5")
        assertTrue(lazyLoad.second >= decode.second)
    }

    @Test
    fun `vae callback phase never leaves the decode phase`() {
        assertEquals(
            ImageProgress.PHASE_VAE,
            ImageProgress.callbackPhase(ImageProgress.PHASE_VAE, 1, 686, 5),
        )
    }

    @Test
    fun `sampler counters never leak into the decode label`() {
        // Native leaves the final sampler counters in the snapshot when it enters
        // the decode phase; those are steps, not tiles.
        assertEquals("Decoding VAE…", ImageProgress.label(ImageProgress.PHASE_VAE, 20, 20, 20))
        assertEquals("Decoding VAE…", ImageProgress.label(ImageProgress.PHASE_VAE, 0, 0, 5))
    }
}
