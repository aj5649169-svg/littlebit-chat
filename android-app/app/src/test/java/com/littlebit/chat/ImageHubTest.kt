package com.littlebit.chat

import com.littlebit.chat.data.ChatImport
import com.littlebit.chat.net.JsonScan
import com.littlebit.chat.studio.ImageBundleModel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class ImageHubTest {
    private val asset: String by lazy {
        val candidates = listOf(File("src/main/assets/models.json"), File("app/src/main/assets/models.json"))
        candidates.first { it.isFile }.readText()
    }

    @Test fun visionUsesSeparateProjectorsFromTheMatchingPublisherRepos() {
        val entries = ChatImport.arrayBodies(asset, "visionModels")
        assertEquals(2, entries.size)
        for (size in listOf("3B", "7B")) {
            val model = "Qwen2.5-VL-$size-Instruct"
            val repository = "$model-GGUF"
            val base = "https://huggingface.co/ggml-org/$repository/resolve/main"
            val row = entries.single { JsonScan.stringField(it, "id") == repository }
            assertEquals(
                listOf("$base/$model-Q4_K_M.gguf", "$base/mmproj-$model-f16.gguf"),
                JsonScan.allStringValues(row, "url"),
            )
        }
    }

    @Test fun imageBundlesPassTheExistingMnnImporterFileValidation() {
        val bundles = ChatImport.arrayBodies(asset, "imageBundles")
        assertEquals(2, bundles.size)
        for (bundle in bundles) {
            val files = ChatImport.arrayBodies(bundle, "files")
            val names = files.map { requireNotNull(JsonScan.stringField(it, "name")) }
            assertNull(ImageBundleModel.validate(names))
            assertFalse(ImageBundleModel.hasEncoder(names))
            assertTrue(bundle.contains("Text-to-image"))
            assertTrue(files.all { file ->
                (JsonScan.longField(file, "fileBytes") ?: 0L) > 0 &&
                    JsonScan.stringField(file, "url").orEmpty().startsWith("https://huggingface.co/taobao-mnn/")
            })
        }
    }

    @Test fun everyCatalogUrlIsHttpsAndLegacyDiffusionLinksAreAbsent() {
        val urls = JsonScan.allStringValues(asset, "url")
        assertTrue(urls.isNotEmpty())
        assertTrue(urls.all { it.startsWith("https://") })
        assertFalse(asset.contains("stable-diffusion-v1-5-inpainting"))
        assertFalse(asset.contains("stabilityai/sd-turbo"))
        assertFalse(asset.contains("Qwen-Image-2.1-Turbo"))
    }
}
