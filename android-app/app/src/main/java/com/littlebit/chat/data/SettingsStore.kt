package com.littlebit.chat.data

import androidx.compose.runtime.mutableStateOf
import kotlin.properties.ReadWriteProperty
import kotlin.reflect.KProperty
import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit
import com.littlebit.chat.engine.ChatTemplate
import com.littlebit.chat.engine.SamplerConfig
import kotlin.math.roundToInt

/**
 * App settings backed by SharedPreferences. Inference defaults follow the
 * Realme P3 Ultra tuning: 4 threads (Big.LITTLE performance cores), 2048 ctx,
 * repeat penalty 1.18, DRY 0.8.
 */
class SettingsStore(context: Context) {

    companion object {
        /** Warm luminous amber is the first impression; other swatches stay available. */
        const val DEFAULT_ACCENT = "Amber"

        const val DEFAULT_SYSTEM_PROMPT =
            "You are LittleBit Chat, a helpful and knowledgeable AI assistant. Provide accurate, clear and relevant answers. " +
                "Follow the user's instructions, be concise when appropriate, and acknowledge uncertainty rather than inventing information."

        private const val LEGACY_SYSTEM_PROMPT =
            "You are LittleBit Chat, a helpful on-device AI assistant. Be concise and accurate. " +
                "Answer general knowledge, coding, math, and creative questions directly using your training knowledge. " +
                "Only mention that you are offline if the user specifically asks for live, real-time data " +
                "(such as today's weather, live scores, or breaking news)."

        internal fun resolveSystemPrompt(stored: String?, persona: String?): String = when {
            stored == null -> DEFAULT_SYSTEM_PROMPT
            stored == LEGACY_SYSTEM_PROMPT && persona != "Custom" -> DEFAULT_SYSTEM_PROMPT
            else -> stored
        }

        private const val PROJECTOR_KEY_PREFIX = "vision_projector:"

        private const val KEY_TEMPERATURE = "temperature"
        private const val KEY_TOP_K = "top_k"
        private const val KEY_TOP_P_PERCENT = "top_p_percent"
        private const val KEY_MIN_P_PERCENT = "min_p_percent"
        private const val KEY_REPEAT_PENALTY = "repeat_penalty"
        private const val KEY_PENALTY_LAST_N = "penalty_last_n"
        private const val KEY_FREQUENCY_PENALTY = "frequency_penalty"
        private const val KEY_PRESENCE_PENALTY = "presence_penalty"
        private const val KEY_DRY_MULTIPLIER = "dry_multiplier"
        private const val KEY_DRY_BASE = "dry_base"
        private const val KEY_DRY_ALLOWED_LENGTH = "dry_allowed_length"
        private const val KEY_DRY_PENALTY_LAST_N = "dry_penalty_last_n"
        private const val KEY_XTC_PROBABILITY = "xtc_probability"
        private const val KEY_XTC_THRESHOLD = "xtc_threshold"
        private const val KEY_TOP_N_SIGMA = "top_n_sigma"
        private const val KEY_TYPICAL_P = "typical_p"
        private const val KEY_DYNATEMP_RANGE = "dynatemp_range"
        private const val KEY_DYNATEMP_EXPONENT = "dynatemp_exponent"
        private const val KEY_MIROSTAT_ENABLED = "mirostat_enabled"
        private const val KEY_MIROSTAT_TAU = "mirostat_tau"
        private const val KEY_MIROSTAT_ETA = "mirostat_eta"
        private const val KEY_SAMPLER_SEED = "sampler_seed"
    }

    private val prefs: SharedPreferences =
        context.getSharedPreferences("littlebit_settings", Context.MODE_PRIVATE)

    private val samplerState = mutableStateOf(readSamplerConfig())

    /** Complete local sampler suite, stored as one atomic preference update. */
    var samplerConfig: SamplerConfig
        get() = samplerState.value
        set(value) {
            val safe = value.clamped()
            prefs.edit {
                putSamplerDouble(KEY_TEMPERATURE, safe.temperature)
                putInt(KEY_TOP_K, safe.topK)
                putSamplerDouble(KEY_TOP_P_PERCENT, safe.topP)
                putSamplerDouble(KEY_MIN_P_PERCENT, safe.minP)
                putSamplerDouble(KEY_REPEAT_PENALTY, safe.repeatPenalty)
                putInt(KEY_PENALTY_LAST_N, safe.penaltyLastN)
                putSamplerDouble(KEY_FREQUENCY_PENALTY, safe.frequencyPenalty)
                putSamplerDouble(KEY_PRESENCE_PENALTY, safe.presencePenalty)
                putSamplerDouble(KEY_DRY_MULTIPLIER, safe.dryMultiplier)
                putSamplerDouble(KEY_DRY_BASE, safe.dryBase)
                putInt(KEY_DRY_ALLOWED_LENGTH, safe.dryAllowedLength)
                putInt(KEY_DRY_PENALTY_LAST_N, safe.dryPenaltyLastN)
                putSamplerDouble(KEY_XTC_PROBABILITY, safe.xtcProbability)
                putSamplerDouble(KEY_XTC_THRESHOLD, safe.xtcThreshold)
                putSamplerDouble(KEY_TOP_N_SIGMA, safe.topNSigma)
                putSamplerDouble(KEY_TYPICAL_P, safe.typicalP)
                putSamplerDouble(KEY_DYNATEMP_RANGE, safe.dynatempRange)
                putSamplerDouble(KEY_DYNATEMP_EXPONENT, safe.dynatempExponent)
                putBoolean(KEY_MIROSTAT_ENABLED, safe.mirostatEnabled)
                putSamplerDouble(KEY_MIROSTAT_TAU, safe.mirostatTau)
                putSamplerDouble(KEY_MIROSTAT_ETA, safe.mirostatEta)
                putLong(KEY_SAMPLER_SEED, safe.seed)
            }
            samplerState.value = safe
        }

    private fun SharedPreferences.Editor.putSamplerDouble(
        key: String,
        value: Double,
    ): SharedPreferences.Editor = putLong(key, SamplerPreferenceCodec.encode(value))

    // Shared observable preferences let settings changes reach the open chat immediately.
    private fun <T> preference(key: String, default: T, read: (String, T) -> T,
                               write: (SharedPreferences.Editor, String, T) -> Unit): ReadWriteProperty<Any?, T> {
        val state = mutableStateOf(read(key, default))
        return object : ReadWriteProperty<Any?, T> {
            override fun getValue(thisRef: Any?, property: KProperty<*>) = state.value
            override fun setValue(thisRef: Any?, property: KProperty<*>, value: T) {
                prefs.edit { write(this, key, value) }
                state.value = value
            }
        }
    }
    private fun flag(key: String, default: Boolean) =
        preference(key, default, prefs::getBoolean) { e, k, v -> e.putBoolean(k, v) }
    private fun number(key: String, default: Int) =
        preference(key, default, prefs::getInt) { e, k, v -> e.putInt(k, v) }
    private fun label(key: String, default: String) =
        preference(key, default, { k, d -> prefs.getString(k, d) ?: d }) { e, k, v -> e.putString(k, v) }

    var unloadPolicy by label("background_unload", "After 1 min")
    var keepAwake by flag("keep_awake", true)
    var notifyGeneration by flag("notify_generation", true)
    var thinkingBudget by label("think_budget", "Unlimited")
    var searchProvider by label("search_provider", "DuckDuckGo")
    var searxUrl by label("searx_url", "")
    var linkedModelNames by label("linked_model_names", "{}")
    var lastDocumentName by label("last_document_name", "")

    /** Chat context meter under the composer. */
    var showContextBar by flag("show_context_bar", true)

    /**
     * Pre-load RAM warning modal. Default ON; power users can bypass the
     * estimate entirely (the benchmark setup dialog stays informational).
     */
    var ramSafetyWarnings by flag("ram_safety_warnings", true)

    /** Idle auto-unload of the loaded model: "Off", "2 min", "5 min", "10 min". */
    var idleUnload by label("idle_unload", "5 min")
    var captionMode by label("caption_mode", if (prefs.getBoolean("show_performance", true)) "Minimal" else "Off")
    var batch by number("prefill_batch", 512)
    var flash by flag("flash_attention", true)
    var topK: Int
        get() = samplerConfig.topK
        set(value) { samplerConfig = samplerConfig.copy(topK = value) }
    var topPercent: Int
        get() = (samplerConfig.topP * 100.0).roundToInt()
        set(value) { samplerConfig = samplerConfig.copy(topP = value / 100.0) }
    var minPercent: Int
        get() = (samplerConfig.minP * 100.0).roundToInt()
        set(value) { samplerConfig = samplerConfig.copy(minP = value / 100.0) }
    var maxTokens by number("max_tokens", 1024)
    var theme by label("appearance_mode", "System")
    var accent by label("appearance_accent", DEFAULT_ACCENT)
    var font by number("chat_font_sp", 15)
    var haptics by flag("chat_haptics", true)
    var reduceMotion by flag("reduce_motion", false)
    var calculator by flag("plugin_calc", true)
    var clock by flag("plugin_clock", false)

    /** Folds older turns into a rolling summary at ~80% of context. */
    var autoSummarize by flag("auto_summarize", true)

    // ---------------------------------------------------------------- v4.0.0
    // Microinteraction quality and cinematic length are separate on purpose:
    // a user may want full cinematics with cheap hover/press feedback. Both
    // default to the v4 approved values and are additive keys, so an existing
    // install keeps every v3 preference it already had.
    var v4MotionQuality by label(
        "v4_motion_quality",
        if (prefs.getBoolean("reduce_motion", false)) "Reduced" else "Balanced",
    )
    var v4Cinematics by label("v4_cinematics", "Full")
    var v4SensorMotion by flag("v4_sensor_motion", false)

    /** One-shot gates for first-launch / first-operation cinematics. */
    var v4Launched by flag("v4_launched", false)
    var v4FirstModelSeen by flag("v4_first_model_seen", false)
    var v4FirstInstallSeen by flag("v4_first_install_seen", false)
    var v4FirstCloudSeen by flag("v4_first_cloud_seen", false)
    var v4FirstVoiceSeen by flag("v4_first_voice_seen", false)

    /** Lorebook reader bookmark, persisted as `bookId#pageIndex`. */
    var v4LoreBookmark by label("v4_lore_bookmark", "")

    /** Whether the lorebook opens as a physical book or the dense list editor. */
    var v4LoreView by label("v4_lore_view", "Book")

    /** Author's Note text, injected at [authorNoteDepth] from the bottom. */
    var authorNote by label("author_note", "")

    /** Depth from the bottom of history for [authorNote]. */
    var authorNoteDepth by number("author_note_depth", 4)

    /** Lorebook applied to new turns, blank for none. */
    var activeLorebookId by label("active_lorebook", "")
    var benchmarkHistory by label("benchmarks", "[]")

    /**
     * Model-driven tool use (T46). On by default: the system prompt offers the
     * calculator protocol and one bounded tool round may run per turn. Off
     * leaves every prompt byte-identical to the pre-T46 build.
     */
    var toolUse by flag("tool_use", true)
    var customPrompt by label("custom_prompt", systemPrompt)
    var persona by label("persona", if (systemPrompt == DEFAULT_SYSTEM_PROMPT) "Concise" else "Custom")

    /**
     * On-disk KV cache: OFF by default, and never written automatically.
     *
     * REG-07-01: the old default-on setting scheduled a native write after every
     * reply; on the device one write held the engine for 26.2 s and 31.0 s while
     * the composer was already accepting the next message. The key was only ever
     * written by an explicit toggle, so an absent legacy key falls back to
     * [com.littlebit.chat.engine.KvCachePolicy.DEFAULT_DISK_PERSISTENCE] (false),
     * while an explicit value is preserved. Restoring a compatible sidecar still
     * works; writing one is the explicit "Save cache now" action.
     */
    var saveKvCache by flag(
        "save_kv_cache",
        com.littlebit.chat.engine.KvCachePolicy.DEFAULT_DISK_PERSISTENCE,
    )

    /** Standard-edition cloud API (the offline build never reads these for networking). */
    var cloudMode by flag("cloud_mode", false)
    var cloudPreset by label("cloud_preset", "OpenRouter")
    var cloudEndpoint by label("cloud_endpoint", "https://openrouter.ai/api/v1")
    var cloudModel by label("cloud_model", "")

    /** CPU threads 2–8. Default 4 = optimal for Big.LITTLE performance cores. */
    var threads: Int
        get() = prefs.getInt("threads", 4)
        set(v) { prefs.edit { putInt("threads", v.coerceIn(2, 8)) } }

    /** True once the user picked a context size (a 6 GB phone keeps the 2K default). */
    val contextSizeChosen: Boolean get() = prefs.contains("context_size")

    /** Context size 1024–8192. Applies on next model load. */
    var contextSize: Int
        get() = prefs.getInt("context_size", 2048)
        set(v) { prefs.edit { putInt("context_size", v.coerceIn(1024, 16384)) } }

    var temperature: Double
        get() = samplerConfig.temperature
        set(value) { samplerConfig = samplerConfig.copy(temperature = value) }

    var repeatPenalty: Double
        get() = samplerConfig.repeatPenalty
        set(value) { samplerConfig = samplerConfig.copy(repeatPenalty = value) }

    var dryMultiplier: Double
        get() = samplerConfig.dryMultiplier
        set(value) { samplerConfig = samplerConfig.copy(dryMultiplier = value) }

    var systemPrompt: String
        get() = resolveSystemPrompt(prefs.getString("system_prompt", null), prefs.getString("persona", null))
        set(v) { prefs.edit { putString("system_prompt", v) } }

    /** Selected chat template id; MODEL_DEFAULT keeps the GGUF template. */
    var chatTemplate by label("chat_template", ChatTemplate.MODEL_DEFAULT.id)

    /** User-edited template, only used when chatTemplate is CUSTOM. */
    var customTemplate by label("custom_template", ChatTemplate.DEFAULT_CUSTOM)

    /** Hard stop strings, one per line (max 8, 64 chars each). */
    var stopStrings by label("stop_strings", "")

    /** Instant Reply (background speculative pre-warm). Default OFF. */
    var instantReply: Boolean
        get() = prefs.getBoolean("instant_reply", false)
        set(v) { prefs.edit { putBoolean("instant_reply", v) } }

    /** Fast mode appends /no_think (no reasoning chain). Default ON — thinking
     *  doubles wait time and throttles the phone. */
    var fastMode: Boolean
        get() = prefs.getBoolean("fast_mode", true)
        set(v) { prefs.edit { putBoolean("fast_mode", v) } }

    /**
     * mmproj vision projector imported for [modelPath], or null when the model
     * has none. Stored as a separate preference key per model so a multi-gigabyte
     * model path never has to be re-encoded inside one JSON blob.
     */
    fun projectorFor(modelPath: String): String? =
        prefs.getString(PROJECTOR_KEY_PREFIX + modelPath, null)

    /** Replaces or clears the projector registered for [modelPath]. */
    fun setProjectorFor(modelPath: String, projectorPath: String?) {
        val key = PROJECTOR_KEY_PREFIX + modelPath
        prefs.edit { if (projectorPath == null) remove(key) else putString(key, projectorPath) }
    }

    /** Last successfully loaded local GGUF for one-tap reload. */
    var lastModelPath: String?
        get() = prefs.getString("last_model_path", null)
        set(v) { prefs.edit { putString("last_model_path", v) } }

    /** Vulkan is enabled by default; persist explicit CPU selections. */
    var vulkanOffload: Boolean
        get() = prefs.getBoolean("vulkan_offload", true)
        set(v) { prefs.edit { putBoolean("vulkan_offload", v) } }

    /** Requested GPU layers. 99 asks llama.cpp to offload all eligible layers. */
    var vulkanGpuLayers: Int
        get() = prefs.getInt("vulkan_gpu_layers", 99).coerceIn(0, 99)
        set(v) { prefs.edit { putInt("vulkan_gpu_layers", v.coerceIn(0, 99)) } }

    private fun readSamplerConfig(): SamplerConfig {
        fun value(key: String, default: Double) = readSamplerDouble(key, default)
        fun percent(key: String, default: Double) = readSamplerPercent(key, default)
        return SamplerConfig(
            temperature = value(KEY_TEMPERATURE, SamplerConfig.DEFAULT_TEMPERATURE),
            topK = prefs.getInt(KEY_TOP_K, SamplerConfig.DEFAULT_TOP_K),
            topP = percent(KEY_TOP_P_PERCENT, SamplerConfig.DEFAULT_TOP_P),
            minP = percent(KEY_MIN_P_PERCENT, SamplerConfig.DEFAULT_MIN_P),
            repeatPenalty = value(KEY_REPEAT_PENALTY, SamplerConfig.DEFAULT_REPEAT_PENALTY),
            penaltyLastN = prefs.getInt(KEY_PENALTY_LAST_N, SamplerConfig.DEFAULT_PENALTY_LAST_N),
            frequencyPenalty = value(KEY_FREQUENCY_PENALTY, SamplerConfig.DEFAULT_FREQUENCY_PENALTY),
            presencePenalty = value(KEY_PRESENCE_PENALTY, SamplerConfig.DEFAULT_PRESENCE_PENALTY),
            dryMultiplier = value(KEY_DRY_MULTIPLIER, SamplerConfig.DEFAULT_DRY_MULTIPLIER),
            dryBase = value(KEY_DRY_BASE, SamplerConfig.DEFAULT_DRY_BASE),
            dryAllowedLength = prefs.getInt(KEY_DRY_ALLOWED_LENGTH, SamplerConfig.DEFAULT_DRY_ALLOWED_LENGTH),
            dryPenaltyLastN = prefs.getInt(KEY_DRY_PENALTY_LAST_N, SamplerConfig.DEFAULT_DRY_PENALTY_LAST_N),
            xtcProbability = value(KEY_XTC_PROBABILITY, SamplerConfig.DEFAULT_XTC_PROBABILITY),
            xtcThreshold = value(KEY_XTC_THRESHOLD, SamplerConfig.DEFAULT_XTC_THRESHOLD),
            topNSigma = value(KEY_TOP_N_SIGMA, SamplerConfig.DEFAULT_TOP_N_SIGMA),
            typicalP = value(KEY_TYPICAL_P, SamplerConfig.DEFAULT_TYPICAL_P),
            dynatempRange = value(KEY_DYNATEMP_RANGE, SamplerConfig.DEFAULT_DYNATEMP_RANGE),
            dynatempExponent = value(KEY_DYNATEMP_EXPONENT, SamplerConfig.DEFAULT_DYNATEMP_EXPONENT),
            mirostatEnabled = prefs.getBoolean(KEY_MIROSTAT_ENABLED, SamplerConfig.DEFAULT_MIROSTAT_ENABLED),
            mirostatTau = value(KEY_MIROSTAT_TAU, SamplerConfig.DEFAULT_MIROSTAT_TAU),
            mirostatEta = value(KEY_MIROSTAT_ETA, SamplerConfig.DEFAULT_MIROSTAT_ETA),
            seed = prefs.getLong(KEY_SAMPLER_SEED, SamplerConfig.DEFAULT_SEED),
        ).clamped()
    }

    /** Reads current raw-bit values while accepting the original float storage. */
    private fun readSamplerDouble(key: String, default: Double): Double =
        SamplerPreferenceCodec.decode(prefs.all[key]) ?: default

    /** Migrates the original integer-percentage keys without rounding current values. */
    private fun readSamplerPercent(key: String, default: Double): Double =
        SamplerPreferenceCodec.decodePercent(prefs.all[key]) ?: default
}
