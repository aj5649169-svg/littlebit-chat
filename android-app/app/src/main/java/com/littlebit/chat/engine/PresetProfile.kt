package com.littlebit.chat.engine

import android.content.Context
import androidx.core.content.edit
import java.util.Base64

/**
 * A persisted tuning profile for one hardware + model pair (Testing 4.0 / T48).
 *
 * [hardwareKey] and [modelKey] are the invalidation identity: a profile is used
 * only when both still match the device and the model file on disk.
 */
data class PresetProfile(
    val version: Int,
    val hardwareKey: String,
    val modelKey: String,
    val preset: CandidatePreset,
)

/**
 * Versioned, pure-JVM codec. Free-text fields are Base64url-encoded so a model
 * file name containing separators cannot corrupt a record. Any record that does
 * not decode exactly (wrong version, unknown preset, bad field count, bad
 * Base64) is dropped, never guessed.
 */
object PresetProfileCodec {

    /** Bump when the meaning of a stored profile changes; older records are discarded. */
    const val VERSION = 1

    private const val FIELD_COUNT = 4
    private const val SEPARATOR = "|"

    fun encode(profile: PresetProfile): String = listOf(
        profile.version.toString(),
        encodeField(profile.hardwareKey),
        encodeField(profile.modelKey),
        profile.preset.id,
    ).joinToString(SEPARATOR)

    fun decode(line: String?): PresetProfile? {
        if (line.isNullOrEmpty()) return null
        val parts = line.split(SEPARATOR)
        if (parts.size != FIELD_COUNT) return null
        val version = parts[0].toIntOrNull() ?: return null
        if (version != VERSION) return null
        val hardware = decodeField(parts[1]) ?: return null
        val model = decodeField(parts[2]) ?: return null
        val preset = CandidatePreset.fromId(parts[3]) ?: return null
        return PresetProfile(version, hardware, model, preset)
    }

    internal fun encodeField(value: String): String =
        Base64.getUrlEncoder().withoutPadding().encodeToString(value.toByteArray(Charsets.UTF_8))

    internal fun decodeField(value: String): String? = try {
        String(Base64.getUrlDecoder().decode(value), Charsets.UTF_8)
    } catch (_: IllegalArgumentException) {
        null
    }
}

/**
 * SharedPreferences store for [PresetProfile]s, one profile per model. [load]
 * returns null unless the stored profile matches the current hardware and model
 * identity; a stale record is removed.
 */
class PresetProfileStore(context: Context) {

    private val prefs = context.getSharedPreferences("littlebit_preset_profiles", Context.MODE_PRIVATE)

    /** Profile for [modelKey] only when it was recorded on [hardwareKey] and is still current. */
    fun load(hardwareKey: String, modelKey: String): PresetProfile? {
        val profile = PresetProfileCodec.decode(prefs.getString(slot(modelKey), null)) ?: return null
        if (profile.hardwareKey == hardwareKey && profile.modelKey == modelKey) return profile
        invalidate(modelKey)
        return null
    }

    fun save(profile: PresetProfile) {
        prefs.edit { putString(slot(profile.modelKey), PresetProfileCodec.encode(profile)) }
    }

    fun invalidate(modelKey: String) {
        prefs.edit { remove(slot(modelKey)) }
    }

    fun clearAll() {
        prefs.edit { clear() }
    }

    private fun slot(modelKey: String): String = "p_" + PresetProfileCodec.encodeField(modelKey)
}
