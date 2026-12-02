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

    @Test fun alternativeClipNameIsAccepted() {
        val renamed = complete - "text_encoder.mnn" + "clip.mnn"
        assertNull(ImageBundleModel.validate(renamed))
    }

    @Test fun vaeEncoderIsOptionalButDetected() {
        assertFalse(ImageBundleModel.hasEncoder(complete))
        assertTrue(ImageBundleModel.hasEncoder(complete + "vae_encoder.mnn"))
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
