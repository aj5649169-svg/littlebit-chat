package com.littlebit.chat.engine

/**
 * Named sampler presets referenced by [com.littlebit.chat.data.Assistant.samplerPresetId].
 *
 * Pure Kotlin so preset resolution is unit-testable on the JVM without touching
 * [SamplerConfig]'s 22-slot JNI ABI file.
 */
data class SamplerPreset(
    val id: String,
    val label: String,
    val config: SamplerConfig,
)

object SamplerPresets {

    val entries: List<SamplerPreset> = listOf(
        SamplerPreset(
            id = "default",
            label = "Balanced (Default)",
            config = SamplerConfig.DEFAULT,
        ),
        SamplerPreset(
            id = "precise",
            label = "Precise / Coding",
            config = SamplerConfig.DEFAULT.copy(
                temperature = 0.2,
                topK = 20,
                topP = 0.85,
                minP = 0.05,
                repeatPenalty = 1.12,
            ),
        ),
        SamplerPreset(
            id = "creative",
            label = "Creative / Fiction",
            config = SamplerConfig.DEFAULT.copy(
                temperature = 0.95,
                topK = 80,
                topP = 0.95,
                minP = 0.05,
                repeatPenalty = 1.15,
                dryMultiplier = 0.9,
            ),
        ),
        SamplerPreset(
            id = "deterministic",
            label = "Deterministic (Seed 42)",
            config = SamplerConfig.DEFAULT.copy(
                temperature = 0.0,
                topK = 1,
                seed = 42L,
            ),
        ),
    )

    fun byId(id: String?): SamplerPreset? {
        val clean = id?.trim().orEmpty()
        if (clean.isEmpty()) return null
        return entries.firstOrNull { it.id.equals(clean, ignoreCase = true) }
    }
}
