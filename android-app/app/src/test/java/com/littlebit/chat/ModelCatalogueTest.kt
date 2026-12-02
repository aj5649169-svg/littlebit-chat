package com.littlebit.chat

import com.littlebit.chat.data.ChatImport
import com.littlebit.chat.data.ChatQuantization
import com.littlebit.chat.data.ModelEntry
import com.littlebit.chat.data.ModelsCatalog
import com.littlebit.chat.net.JsonScan
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class ModelCatalogueTest {
    private val asset = listOf(File("src/main/assets/models.json"), File("app/src/main/assets/models.json"))
        .first { it.isFile }.readText()
    private val chat = ChatImport.arrayBodies(asset, "models")
    private val byUrl = chat.associateBy { JsonScan.stringField(it, "url") }
    private val quants = listOf("Q2_K", "Q3_K_M", "Q4_K_M", "Q8_0")

    @Test
    fun `requested Unsloth direct files preserve the publisher byte counts`() {
        val publisherSizes = mapOf(
            "Qwen3-0.6B" to listOf(296238784L, 347127488L, 396705472L, 639447744L),
            "Qwen3-1.7B" to listOf(777796160L, 939539008L, 1107409472L, 1834426944L),
            "Qwen3-4B" to listOf(1669500192L, 2075618592L, 2497281312L, 4280405792L),
            "Qwen3-8B" to listOf(3281733440L, 4124161856L, 5027784512L, 8709519168L),
            "Qwen3-14B" to listOf(5753984384L, 7321313664L, 9001753984L, 15698534784L),
            "DeepSeek-R1-0528-Qwen3-8B" to listOf(3281734144L, 4124162560L, 5027785216L, 8709519872L),
        )
        val categories = listOf("TWO", "THREE", "FOUR", "EIGHT")
        for ((model, sizes) in publisherSizes) {
            for ((index, quant) in quants.withIndex()) {
                val url = "https://huggingface.co/unsloth/$model-GGUF/resolve/main/$model-$quant.gguf"
                val row = byUrl.getValue(url)
                assertEquals(url, sizes[index], requireNotNull(JsonScan.longField(row, "fileBytes")))
                assertEquals(quant, JsonScan.stringField(row, "quant"))
                assertEquals(categories[index], JsonScan.stringField(row, "category"))
            }
            val iq = byUrl.getValue("https://huggingface.co/unsloth/$model-GGUF/resolve/main/$model-UD-IQ2_XXS.gguf")
            assertEquals("UD-IQ2_XXS", JsonScan.stringField(iq, "quant"))
            assertEquals("TWO", JsonScan.stringField(iq, "category"))
        }
    }

    @Test
    fun `Qwen Research and experimental DeepSeek model metadata stay explicit`() {
        for (quant in quants) {
            val qwen = byUrl.getValue(
                "https://huggingface.co/Qwen/Qwen2.5-3B-Instruct-GGUF/resolve/main/qwen2.5-3b-instruct-${quant.lowercase()}.gguf",
            )
            assertEquals("Qwen Research License", JsonScan.stringField(qwen, "license"))
            val coder = byUrl.getValue(
                "https://huggingface.co/second-state/DeepSeek-Coder-V2-Lite-Instruct-GGUF/resolve/main/DeepSeek-Coder-V2-Lite-Instruct-$quant.gguf",
            )
            assertEquals(true, JsonScan.booleanField(coder, "experimental"))
            assertTrue(JsonScan.stringField(coder, "compatibility").orEmpty().contains("unverified"))
        }
    }

    @Test
    fun `the only LittleBit listing is the genuine experimental conversion guide`() {
        val littleBit = chat.single { JsonScan.stringField(it, "category") == "LITTLEBIT" }
        assertEquals("LittleBit Q1_0", JsonScan.stringField(littleBit, "quant"))
        assertEquals(false, JsonScan.booleanField(littleBit, "downloadable"))
        assertEquals(
            "https://github.com/aj5649169-svg/littlebit-gguf#2-convert-the-model-in-google-colab",
            JsonScan.stringField(littleBit, "url"),
        )
        assertFalse(asset.contains("gemma", ignoreCase = true))
        assertEquals(chat.size, byUrl.size)
        assertEquals(chat.size, chat.map { JsonScan.stringField(it, "id") }.distinct().size)
    }

    @Test
    fun `chat filters combine quantization with exact parameter count`() {
        val sample = ModelEntry(
            id = "sample", name = "Qwen3 8B", quant = "Q4_K_M", category = ChatQuantization.FOUR,
            parametersB = 8.0, publisher = "unsloth", intendedUse = "Chat", compatibility = "GGUF",
            url = "https://example.com/model.gguf", fileBytes = 5027784512L, estimatedSizeGB = 0.0,
            downloadable = true, experimental = false, ramWarning = null, minRamGb = 8,
            recommendedRamGb = 12, license = null, licenseUrl = null,
        )
        assertTrue(ModelsCatalog.matches(sample, null, null))
        assertTrue(ModelsCatalog.matches(sample, ChatQuantization.FOUR, 8.0))
        assertFalse(ModelsCatalog.matches(sample, ChatQuantization.TWO, 8.0))
        assertFalse(ModelsCatalog.matches(sample, ChatQuantization.FOUR, 4.0))
    }
}
