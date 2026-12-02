package com.littlebit.chat.data

import android.content.Context
import org.json.JSONObject
import java.util.Locale

enum class ChatQuantization(val label: String, val description: String) {
    LITTLEBIT("0.55-bit", "Experimental LittleBit"),
    TWO("2-bit", "Ultra-low memory"),
    THREE("3-bit", "Memory efficient"),
    FOUR("4-bit", "Recommended balance"),
    EIGHT("8-bit", "Higher precision"),
}

data class ModelEntry(
    val id: String,
    val name: String,
    val quant: String,
    val category: ChatQuantization,
    val parametersB: Double,
    val publisher: String,
    val intendedUse: String,
    val compatibility: String,
    val url: String,
    val fileBytes: Long,
    val estimatedSizeGB: Double,
    val downloadable: Boolean,
    val experimental: Boolean,
    val ramWarning: String?,
    val minRamGb: Int,
    val recommendedRamGb: Int,
    val license: String?,
    val licenseUrl: String?,
) {
    val sizeGB: Double get() = if (downloadable) fileBytes / 1e9 else estimatedSizeGB
}

data class PublishedModelFile(val name: String, val url: String, val fileBytes: Long)

data class VisionCatalogEntry(
    val id: String,
    val name: String,
    val publisher: String,
    val quant: String,
    val model: PublishedModelFile,
    val projector: PublishedModelFile,
    val ramNote: String,
)

data class ImageCatalogEntry(
    val id: String,
    val name: String,
    val publisher: String,
    val url: String,
    val files: List<PublishedModelFile>,
    val capabilities: String,
    val ramNote: String,
) {
    val fileBytes: Long get() = files.sumOf { it.fileBytes }
}

data class ModelHubCatalog(
    val chat: List<ModelEntry>,
    val vision: List<VisionCatalogEntry>,
    val images: List<ImageCatalogEntry>,
)

object ModelsCatalog {
    fun load(context: Context): ModelHubCatalog {
        val text = context.assets.open("models.json").bufferedReader().use { it.readText() }
        val data = JSONObject(text)
        val chat = data.entries("models") { row ->
            ModelEntry(
                id = row.getString("id"),
                name = row.getString("name"),
                quant = row.getString("quant"),
                category = ChatQuantization.valueOf(row.getString("category")),
                parametersB = row.getDouble("parametersB"),
                publisher = row.getString("publisher"),
                intendedUse = row.getString("intendedUse"),
                compatibility = row.getString("compatibility"),
                url = row.getString("url"),
                fileBytes = row.optLong("fileBytes"),
                estimatedSizeGB = row.optDouble("estimatedSizeGB", 0.0),
                downloadable = row.optBoolean("downloadable", true),
                experimental = row.optBoolean("experimental"),
                ramWarning = row.optString("ramWarning").takeIf { it.isNotBlank() },
                minRamGb = row.getInt("minRamGb"),
                recommendedRamGb = row.getInt("recommendedRamGb"),
                license = row.optString("license").takeIf { it.isNotBlank() },
                licenseUrl = row.optString("licenseUrl").takeIf { it.isNotBlank() },
            )
        }
        val vision = data.entries("visionModels") { row ->
            VisionCatalogEntry(
                id = row.getString("id"),
                name = row.getString("name"),
                publisher = row.getString("publisher"),
                quant = row.getString("quant"),
                model = publishedFile(row.getJSONObject("model")),
                projector = publishedFile(row.getJSONObject("projector")),
                ramNote = row.getString("ramNote"),
            )
        }
        val images = data.entries("imageBundles") { row ->
            ImageCatalogEntry(
                id = row.getString("id"),
                name = row.getString("name"),
                publisher = row.getString("publisher"),
                url = row.getString("url"),
                files = row.entries("files", ::publishedFile),
                capabilities = row.getString("capabilities"),
                ramNote = row.getString("ramNote"),
            )
        }
        return ModelHubCatalog(chat, vision, images)
    }

    private fun publishedFile(row: JSONObject): PublishedModelFile {
        val url = row.getString("url")
        return PublishedModelFile(row.optString("name", url.substringAfterLast('/')), url, row.getLong("fileBytes"))
    }

    private inline fun <T> JSONObject.entries(key: String, read: (JSONObject) -> T): List<T> {
        val rows = getJSONArray(key)
        return List(rows.length()) { index -> read(rows.getJSONObject(index)) }
    }

    fun matches(entry: ModelEntry, category: ChatQuantization?, parametersB: Double?): Boolean =
        (category == null || entry.category == category) && (parametersB == null || entry.parametersB == parametersB)
}

internal fun catalogueFileSize(bytes: Long): String = if (bytes >= 1_000_000_000L) {
    String.format(Locale.US, "%.2f GB", bytes / 1e9)
} else {
    String.format(Locale.US, "%.0f MB", bytes / 1e6)
}

internal fun catalogueParameters(count: Double): String =
    if (count == count.toInt().toDouble()) "${count.toInt()}B" else "${count}B"
