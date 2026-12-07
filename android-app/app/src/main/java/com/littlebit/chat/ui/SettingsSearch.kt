package com.littlebit.chat.ui

/** One focused settings sub-page, reached from the hub. */
internal data class SettingsCategory(
    val id: String,
    val title: String,
    val summary: String,
    val keywords: List<String>,
)

/**
 * The settings hub catalogue and its search.
 *
 * Pure Kotlin so the search behaviour is unit-tested on a plain JVM: a setting
 * is one tap away instead of buried at the bottom of a long scroll.
 */
internal object SettingsSearch {

    val categories: List<SettingsCategory> = listOf(
        SettingsCategory(
            "appearance",
            "Appearance & Motion",
            "Theme, brand accent, reduce motion, chat text and haptics",
            listOf(
                "theme", "accent", "colour", "color", "amoled", "dark", "light", "text",
                "font", "size", "haptic", "motion", "reduce", "caption", "performance",
            ),
        ),
        SettingsCategory(
            "model",
            "Model & Engine",
            "Threads, context, Vulkan offload, unload and benchmark",
            listOf(
                "model", "engine", "threads", "context", "vulkan", "gpu", "layers",
                "offload", "flash", "attention", "kv", "cache", "unload", "idle", "ram",
                "benchmark", "notification", "summarize", "instant", "fast", "thinking",
                "batch", "cloud", "api", "endpoint", "openai",
            ),
        ),
        SettingsCategory(
            "pocket",
            "Pocket Station",
            "Distribute one GGUF across phones on your Wi-Fi, with pairing and a worker memory budget",
            listOf(
                "pocket", "station", "distributed", "worker", "main", "phone", "pair",
                "pairing", "wifi", "lan", "discover", "node", "ram", "budget", "offload",
            ),
        ),
        SettingsCategory(
            "prompt",
            "Prompt & Samplers",
            "Persona, chat template, stop strings and the sampler suite",
            listOf(
                "prompt", "persona", "system", "template", "chatml", "stop", "strings",
                "sampler", "temperature", "top", "min", "typical", "seed", "author",
                "note", "depth", "max", "tokens",
            ),
        ),
        SettingsCategory(
            "storage",
            "Storage & Backups",
            "Chat import, export, speech models and stored history",
            listOf(
                "storage", "sqlite", "import", "export", "backup", "json", "sillytavern",
                "openai", "history", "voice", "speech", "tts", "asr", "kokoro", "parakeet",
                "dictation", "litertlm",
            ),
        ),
        SettingsCategory(
            "diagnostics",
            "Diagnostics",
            "Recent send and image-engine trace, manual export and clearing",
            listOf(
                "diagnostics", "trace", "stage", "send", "image", "stall",
                "cancel", "offline", "export",
            ),
        ),
        SettingsCategory(
            "privacy",
            "Privacy & Diagnostics",
            "Zero-network status, permissions and the crash log",
            listOf("privacy", "network", "permission", "crash", "diagnostic", "log", "stage", "offline"),
        ),
    )

    /** Categories matching [query]; a blank query lists every category. */
    fun matching(query: String): List<SettingsCategory> {
        val needle = query.trim()
        if (needle.isEmpty()) return categories
        val words = needle.split(Regex("\\s+")).filter { it.isNotEmpty() }
        return categories.filter { category ->
            val haystack = buildString {
                append(category.title).append(' ')
                append(category.summary).append(' ')
                category.keywords.joinTo(this, " ")
            }
            words.all { word -> haystack.contains(word, ignoreCase = true) }
        }
    }

    /** The category behind a sub-page id, if any. */
    fun byId(id: String?): SettingsCategory? = categories.firstOrNull { it.id == id }
}
