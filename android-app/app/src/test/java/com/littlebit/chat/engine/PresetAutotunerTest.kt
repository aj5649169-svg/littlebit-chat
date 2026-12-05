package com.littlebit.chat.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** T48: measured benchmark runs select and persist the preset, bounded by live safety. */
class PresetAutotunerTest {

    private fun measurement(
        preset: CandidatePreset,
        tps: Double,
        tokens: Int = 128,
        ttft: Double = 400.0,
        prefill: Double = 40.0,
    ) = PresetMeasurement(
        preset = preset,
        tokensPerSec = tps,
        prefillPerSec = prefill,
        ttftMs = ttft,
        tokens = tokens,
        threads = preset.threadCap,
        gpuLayers = if (preset.gpuAllowed) 99 else 0,
        measuredAtEpochMs = 1_700_000_000_000L,
    )

    private val hardware = "b4l4r8192v1g1|vk_mali|c4096_g99_f1|1_1"
    private val model = "qwen2.5-1.5b-q4_k_m.gguf|986000000"

    @Test
    fun `a measured profile wins over the heuristic`() {
        val stored = MeasuredProfile(
            MeasuredProfileCodec.VERSION, hardware, model,
            measurement(CandidatePreset.THROUGHPUT, 21.5),
        )
        // No live hazard, so the measurement is used as recorded: it outranks
        // any heuristic the caller would otherwise apply.
        assertEquals(
            CandidatePreset.THROUGHPUT,
            PresetAutotuner.select(stored, hardware, model, liveSafety = null),
        )
        // With a live hazard of BALANCED the same record is clamped down; that is
        // covered by the clamp test below and is why this one passes null.
    }

    @Test
    fun `a measurement from other hardware or another model is ignored`() {
        val stored = MeasuredProfile(
            MeasuredProfileCodec.VERSION, hardware, model,
            measurement(CandidatePreset.THROUGHPUT, 21.5),
        )
        assertNull(PresetAutotuner.select(stored, "b2l4r4096v0g0|cpu|c2048_g0_f0|1_1", model, null))
        assertNull(PresetAutotuner.select(stored, hardware, "other.gguf|1", null))
        assertNull(PresetAutotuner.select(null, hardware, model, null))
    }

    @Test
    fun `live safety clamps a measured preset down but never up`() {
        val stored = MeasuredProfile(
            MeasuredProfileCodec.VERSION, hardware, model,
            measurement(CandidatePreset.THROUGHPUT, 21.5),
        )
        // Throttling or low RAM lowers the measured choice.
        assertEquals(
            CandidatePreset.LOW_POWER,
            PresetAutotuner.select(stored, hardware, model, CandidatePreset.LOW_POWER),
        )
        // Without a live hazard the measurement stands, even above the heuristic.
        assertEquals(
            CandidatePreset.THROUGHPUT,
            PresetAutotuner.select(stored, hardware, model, null),
        )
    }

    @Test
    fun `recording keeps the better score and the newer run on a tie`() {
        val slow = measurement(CandidatePreset.LOW_POWER, 6.0, tokens = 64)
        val fast = measurement(CandidatePreset.THROUGHPUT, 24.0, tokens = 256)

        val first = PresetAutotuner.record(null, hardware, model, slow)
        assertEquals(CandidatePreset.LOW_POWER, first?.best?.preset)

        val improved = PresetAutotuner.record(first, hardware, model, fast)
        assertEquals(CandidatePreset.THROUGHPUT, improved?.best?.preset)

        val worse = PresetAutotuner.record(improved, hardware, model, slow.copy(measuredAtEpochMs = 2L))
        assertEquals("a slower run must not replace a better one", CandidatePreset.THROUGHPUT, worse?.best?.preset)

        val tie = fast.copy(measuredAtEpochMs = 3L, preset = CandidatePreset.BALANCED)
        val tied = PresetAutotuner.record(improved, hardware, model, tie)
        assertEquals("the newer run wins a tie", 3L, tied?.best?.measuredAtEpochMs ?: -1L)
    }

    @Test
    fun `an unusable measurement is never persisted or selected`() {
        val broken = measurement(CandidatePreset.THROUGHPUT, Double.NaN)
        assertFalse(broken.isUsable())
        assertNull(PresetAutotuner.record(null, hardware, model, broken))
        val zeroTokens = measurement(CandidatePreset.THROUGHPUT, 20.0, tokens = 0)
        assertNull(PresetAutotuner.record(null, hardware, model, zeroTokens))
        assertNull(PresetAutotuner.select(null, hardware, model, null))
    }

    @Test
    fun `the codec round-trips a profile exactly`() {
        val profile = MeasuredProfile(
            MeasuredProfileCodec.VERSION, hardware, model,
            measurement(CandidatePreset.BALANCED, 12.25, tokens = 200, ttft = 512.5, prefill = 33.75),
        )
        assertEquals(profile, MeasuredProfileCodec.decode(MeasuredProfileCodec.encode(profile)))
    }

    @Test
    fun `corrupt, stale or unsafe records are dropped`() {
        val good = MeasuredProfileCodec.encode(
            MeasuredProfile(
                MeasuredProfileCodec.VERSION, hardware, model,
                measurement(CandidatePreset.BALANCED, 12.25),
            ),
        )
        assertNull(MeasuredProfileCodec.decode(null))
        assertNull(MeasuredProfileCodec.decode(""))
        assertNull(MeasuredProfileCodec.decode("1" + good.substring(good.indexOf('|'))))
        assertNull(MeasuredProfileCodec.decode(good + "|extra"))
        assertNull(MeasuredProfileCodec.decode(good.replace("balanced", "turbo")))
        // A record carrying a non-finite rate is rejected on read, not trusted.
        assertNull(
            MeasuredProfileCodec.decode(
                MeasuredProfileCodec.encode(
                    MeasuredProfile(
                        MeasuredProfileCodec.VERSION, hardware, model,
                        measurement(CandidatePreset.BALANCED, 12.25),
                    ),
                ).replace("|12.25|", "|NaN|"),
            ),
        )
    }

    @Test
    fun `the score prefers throughput and is label-compatible`() {
        assertTrue(
            measurement(CandidatePreset.THROUGHPUT, 30.0).score >
                measurement(CandidatePreset.THROUGHPUT, 10.0).score,
        )
        assertEquals(0, measurement(CandidatePreset.LOW_POWER, 0.0).score)
        assertTrue(measurement(CandidatePreset.BALANCED, 12.0).describe().contains("score="))
    }
    @Test
    fun `median sample and effective identity prevent a fast outlier from winning`() {
        val samples = listOf(4.0, 6.0, 7.0, 8.0, 100.0).map {
            measurement(CandidatePreset.BALANCED, it).copy(effectiveConfiguration = "ctx=512;threads=4")
        }
        val representative = requireNotNull(PresetAutotuner.representative(samples))
        assertEquals(7.0, representative.tokensPerSec, 0.0)
        assertNull(PresetAutotuner.representative(samples.dropLast(1)))
        assertNull(PresetAutotuner.representative(samples.dropLast(1) + samples.last().copy(tokens = 120)))
        assertNull(PresetAutotuner.representative(samples.dropLast(1) +
            samples.last().copy(effectiveConfiguration = "ctx=512;threads=2")))
        val other = representative.copy(preset = CandidatePreset.LOW_POWER, tokensPerSec = 7.7)
        assertEquals(other, PresetAutotuner.winner(listOf(representative, other)))
    }

}
