package com.littlebit.chat

import com.littlebit.chat.studio.ImageBundleModel
import com.littlebit.chat.studio.ImageModelStaging
import com.littlebit.chat.studio.align64
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.nio.file.Files

class ImageStagingTest {

    private val complete = listOf(
        "text_encoder.mnn",
        "text_encoder.mnn.weight",
        "unet.mnn",
        "unet.mnn.weight",
        "vae_decoder.mnn",
        "vae_decoder.mnn.weight",
        "vocab.json",
        "merges.txt",
        "alphas.txt",
    )

    @Test fun completeBundleIsAccepted() {
        assertNull(ImageBundleModel.validate(complete))
    }

    @Test fun missingRequiredModuleIsReported() {
        assertNotNull(ImageBundleModel.validate(complete - "text_encoder.mnn"))
        assertNotNull(ImageBundleModel.validate(complete - "unet.mnn"))
        assertNotNull(ImageBundleModel.validate(complete - "vae_decoder.mnn"))
        assertNotNull(ImageBundleModel.validate(complete - "vocab.json"))
        assertNotNull(ImageBundleModel.validate(complete - "merges.txt"))
    }

    @Test fun graphWithoutExternalWeightsIsRejected() {
        // IMG-04: MNN loads `<graph>.mnn.weight`; a graph alone must not be Ready.
        assertNotNull(ImageBundleModel.validate(complete - "unet.mnn.weight"))
        assertNotNull(ImageBundleModel.validate(complete - "text_encoder.mnn.weight"))
        assertNotNull("weights without a graph are harmless", ImageBundleModel.validate(complete + "vae_encoder.mnn.weight"))
        assertNotNull("an optional graph still needs its weights", ImageBundleModel.validate(complete + "vae_encoder.mnn"))
    }

    @Test fun alternativeClipNameIsAccepted() {
        val renamed = complete - "text_encoder.mnn" - "text_encoder.mnn.weight" +
            "clip.mnn" + "clip.mnn.weight"
        assertNull(ImageBundleModel.validate(renamed))
    }

    @Test fun vaeEncoderIsOptionalButDetected() {
        assertFalse(ImageBundleModel.hasEncoder(complete))
        assertTrue(ImageBundleModel.hasEncoder(complete + "vae_encoder.mnn"))
    }

    @Test fun truncatedBundleIsRejectedAtImport() {
        val root = Files.createTempDirectory("bundle").toFile()
        try {
            complete.forEach { File(root, it).writeBytes(ByteArray(if (it.endsWith(".weight")) 1024 * 1024 else 8)) }
            // Names alone pass; the size check is what catches a truncated copy.
            assertNull(ImageBundleModel.validate(complete))
            val small = ImageBundleModel.validate(root)
            assertNotNull(small)
            assertTrue(small!!.contains("incomplete"))
            // A zero-length weight keeps its name and still cannot be loaded.
            File(root, "unet.mnn.weight").writeBytes(ByteArray(0))
            val empty = ImageBundleModel.validate(root)
            assertNotNull(empty)
            assertTrue(empty!!.contains("empty"))
        } finally {
            root.deleteRecursively()
        }
    }

    @Test fun stagingOnlyAcceptsKnownExtensions() {
        assertTrue(ImageBundleModel.allowed("unet.mnn"))
        assertTrue(ImageBundleModel.allowed("unet.mnn.weight"))
        assertTrue(ImageBundleModel.allowed("vocab.json"))
        assertFalse(ImageBundleModel.allowed("model.gguf"))
        assertFalse(ImageBundleModel.allowed("payload.so"))
    }

    @Test fun namesCannotEscapeTheStagingDirectory() {
        assertEquals("a_b.zip", ImageModelStaging.safeName("a/b.zip"))
        assertEquals("a_b.zip", ImageModelStaging.safeName("a\\b.zip"))
        assertEquals("model.gguf", ImageModelStaging.safeName("   "))
        assertFalse(ImageModelStaging.safeName("../../etc/passwd").contains("/"))
    }

    @Test fun bundleDirectoryIsStableForTheSameName() {
        val dir = Files.createTempDirectory("bundle").toFile()
        val base = ImageModelStaging.safeName("sd15.zip").substringBeforeLast('.')
        assertEquals("sd15.bundle", "$base.bundle")
        assertTrue(dir.isDirectory)
        ImageModelStaging.deleteRecursively(dir)
        assertFalse(dir.exists())
    }

    @Test fun resolutionAlignsToSixtyFourAndStaysInRange() {
        assertEquals(64, align64(1))
        assertEquals(512, align64(500))
        assertEquals(768, align64(760))
        assertEquals(1024, align64(4000))
    }

    @Test fun byteFormattingIsReadable() {
        assertEquals("10 B", ImageModelStaging.formatBytes(10))
        assertEquals("2 KB", ImageModelStaging.formatBytes(2_000))
        assertEquals("1.50 GB", ImageModelStaging.formatBytes(1_500_000_000))
    }

    @Test fun totalBytesWalksNestedFiles() {
        val root = Files.createTempDirectory("bundle-size").toFile()
        File(root, "a").mkdirs()
        File(root, "a/unet.mnn").writeBytes(ByteArray(10))
        File(root, "vocab.json").writeBytes(ByteArray(5))
        assertEquals(15L, ImageBundleModel.totalBytes(root))
        ImageModelStaging.deleteRecursively(root)
    }
}
