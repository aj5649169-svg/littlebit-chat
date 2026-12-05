package com.littlebit.chat.engine

import android.content.Context
import androidx.core.content.edit

/**
 * One measured benchmark run for one preset (T48).
 *
 * The numbers are exactly what the engine reported; nothing is inferred. A
 * measurement is usable only when every field is finite and positive, so a
 * cancelled or failed run can never become a persisted tuning decision.
 */
data class PresetMeasurement(
    val preset: CandidatePreset,
    val tokensPerSec: Double,
    val prefillPerSec: Double,
    val ttftMs: Double,
    val tokens: Int,
    val threads: Int,
    val gpuLayers: Int,
    val measuredAtEpochMs: Long,
) {
    /** Comparable 0..100 score; see [BenchmarkScore]. */
    val score: Int get() = BenchmarkScore.of(tokensPerSec, tokens)

    fun isUsable(): Boolean =
        tokensPerSec.isFinite() && tokensPerSec > 0.0 &&
            prefillPerSec.isFinite() && prefillPerSec >= 0.0 &&
            ttftMs.isFinite() && ttftMs >= 0.0 &&
            tokens > 0 && threads > 0 && gpuLayers >= 0

    /** One line for diagnostics; raw numbers always accompany the score. */
    fun describe(): String = "preset=${preset.id} tps=" +
        String.format(java.util.Locale.US, "%.2f", tokensPerSec) +
        " pps=" + String.format(java.util.Locale.US, "%.1f", prefillPerSec) +
        " ttft=" + String.format(java.util.Locale.US, "%.0f", ttftMs) +
        "ms tokens=$tokens threads=$threads gpu=$gpuLayers score=$score"
}

/**
 * The best measured configuration for one hardware + model identity (T48).
 * [hardwareKey] and [modelKey] are the invalidation identity, exactly as in
 * [PresetProfile]: a different device, backend, configuration, engine build or
 * model file makes the record unusable instead of subtly wrong.
 */
data class MeasuredProfile(
    val version: Int,
    val hardwareKey: String,
    val modelKey: String,
    val best: PresetMeasurement,
)

/**
 * Versioned, pure-JVM codec for a measured profile. Free-text keys are
 * Base64url-encoded (a hardware key contains `|`), and any record that does not
 * decode exactly is dropped, never guessed.
 */
object MeasuredProfileCodec {

    const val VERSION = 1

    private const val FIELD_COUNT = 11
    private const val SEPARATOR = "|"

    fun encode(profile: MeasuredProfile): String = listOf(
        profile.version.toString(),
        PresetProfileCodec.encodeField(profile.hardwareKey),
        PresetProfileCodec.encodeField(profile.modelKey),
        profile.best.preset.id,
        profile.best.tokensPerSec.toString(),
        profile.best.prefillPerSec.toString(),
        profile.best.ttftMs.toString(),
        profile.best.tokens.toString(),
        profile.best.threads.toString(),
        profile.best.gpuLayers.toString(),
        profile.best.measuredAtEpochMs.toString(),
    ).joinToString(SEPARATOR)

    fun decode(line: String?): MeasuredProfile? {
        if (line.isNullOrEmpty()) return null
        val parts = line.split(SEPARATOR)
        if (parts.size != FIELD_COUNT) return null
        if (parts[0].toIntOrNull() != VERSION) return null
        val hardware = PresetProfileCodec.decodeField(parts[1]) ?: return null
        val model = PresetProfileCodec.decodeField(parts[2]) ?: return null
        val preset = CandidatePreset.fromId(parts[3]) ?: return null
        val measurement = PresetMeasurement(
            preset = preset,
            tokensPerSec = parts[4].toDoubleOrNull() ?: return null,
            prefillPerSec = parts[5].toDoubleOrNull() ?: return null,
            ttftMs = parts[6].toDoubleOrNull() ?: return null,
            tokens = parts[7].toIntOrNull() ?: return null,
            threads = parts[8].toIntOrNull() ?: return null,
            gpuLayers = parts[9].toIntOrNull() ?: return null,
            measuredAtEpochMs = parts[10].toLongOrNull() ?: return null,
        )
        if (!measurement.isUsable()) return null
        return MeasuredProfile(VERSION, hardware, model, measurement)
    }
}

/**
 * Turns benchmark output into a persisted preset decision (T48).
 *
 * The heuristic in [PresetRecommender] remains the fallback. Once a real run
 * exists for this hardware and model, it wins: a measured configuration is
 * evidence, a heuristic is a guess. Safety still has the last word — the chosen
 * preset is clamped against the live RAM/thermal preset, so a measurement from a
 * cool device can never raise caps while the device is throttling.
 */
object PresetAutotuner {

    /**
     * The preset to use, or null when there is no usable measurement for this
     * exact hardware and model (the caller then uses the heuristic).
     */
    fun select(
        stored: MeasuredProfile?,
        hardwareKey: String,
        modelKey: String,
        liveSafety: CandidatePreset?,
    ): CandidatePreset? {
        val profile = stored ?: return null
        if (profile.hardwareKey != hardwareKey || profile.modelKey != modelKey) return null
        if (!profile.best.isUsable()) return null
        return PresetRecommender.clampToSafety(profile.best.preset, liveSafety)
    }

    /**
     * Folds [measurement] into [stored]. Keeps the higher score; on a tie the
     * newer run wins, because it reflects the current build and configuration.
     * Returns null when the measurement itself is unusable. A record from a
     * different identity is replaced, never merged: its numbers came from a
     * different device, backend or engine build.
     */
    fun record(
        stored: MeasuredProfile?,
        hardwareKey: String,
        modelKey: String,
        measurement: PresetMeasurement,
    ): MeasuredProfile? {
        if (!measurement.isUsable()) return null
        val current = stored?.takeIf {
            it.hardwareKey == hardwareKey && it.modelKey == modelKey && it.best.isUsable()
        }
        val best = if (current != null && current.best.score > measurement.score) {
            current.best
        } else {
            measurement
        }
        return MeasuredProfile(MeasuredProfileCodec.VERSION, hardwareKey, modelKey, best)
    }
}

/**
 * SharedPreferences store for [MeasuredProfile]s, one per model. [load] returns
 * a record only when it was measured for the current identity; a stale record is
 * removed so it cannot be re-read after a downgrade.
 */
class MeasuredProfileStore(context: Context) {

    private val prefs = context.getSharedPreferences(
        "littlebit_measured_profiles",
        Context.MODE_PRIVATE,
    )

    fun load(hardwareKey: String, modelKey: String): MeasuredProfile? {
        val profile = MeasuredProfileCodec.decode(prefs.getString(slot(modelKey), null)) ?: return null
        if (profile.hardwareKey == hardwareKey && profile.modelKey == modelKey) return profile
        invalidate(modelKey)
        return null
    }

    fun save(profile: MeasuredProfile) {
        prefs.edit { putString(slot(profile.modelKey), MeasuredProfileCodec.encode(profile)) }
    }

    fun invalidate(modelKey: String) {
        prefs.edit { remove(slot(modelKey)) }
    }

    fun clearAll() {
        prefs.edit { clear() }
    }

    private fun slot(modelKey: String): String = "m_" + PresetProfileCodec.encodeField(modelKey)
}
