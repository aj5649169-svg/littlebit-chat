package com.littlebit.chat

import com.littlebit.chat.data.ModelsCatalog
import org.junit.Assert.*
import org.junit.Test
import java.io.File

/**
 * Image Studio no longer ships or links image weights: the MNN bundle is
 * imported by the user from a ZIP or SAF folder, so the catalog must not offer
 * unverified GGUF/SafeTensors downloads that the MNN engine cannot load.
 */
class ImageHubTest {
    private val json: String by lazy {
        val candidates = listOf(File("src/main/assets/models.json"), File("app/src/main/assets/models.json"))
        candidates.first { it.isFile }.readText()
    }

    @Test fun noImageTierRemainsInTheHub() {
        assertFalse("Image" in ModelsCatalog.TIER_ORDER)
        assertFalse(json.contains("\"tier\": \"Image\""))
    }

    @Test fun noLegacyDiffusionDownloadsRemain() {
        assertFalse(json.contains("stable-diffusion-v1-5-inpainting"))
        assertFalse(json.contains("stabilityai/sd-turbo"))
        assertFalse(json.contains("Qwen-Image-2.1-Turbo"))
    }

    @Test fun everyCatalogUrlIsHttps() {
        for (url in Regex("\"url\": \"([^\"]+)\"").findAll(json).map { it.groupValues[1] }) {
            assertTrue("Non-HTTPS catalog URL: $url", url.startsWith("https://"))
        }
    }
}
