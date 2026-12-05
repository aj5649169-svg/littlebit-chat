package com.littlebit.chat.engine

import java.util.Locale

val outputLimits = listOf(256, 512, 1024, 2048, 4096, 8192)

fun outputBudget(limit: Int, capacity: Int, used: Int) =
    minOf(limit, (capacity - used - 1).coerceAtLeast(0))

fun duration(ms: Double): String {
    val seconds = ms.toLong() / 1000
    return if (ms < 60_000) String.format(Locale.ROOT, "%.1fs", ms / 1000)
    else "${seconds / 60}m ${seconds % 60}s"
}

data class ReplyTiming(val promptTokens: Int, val promptMs: Double, val tokens: Int, val genMs: Double,
                       val firstMs: Double, val used: Int, val capacity: Int,
                       val residentBytes: Long = 0L,
                       val thinkingMs: Double = 0.0) {
    val thinkingSeconds: Double? get() = if (thinkingMs > 0.0) thinkingMs / 1000.0 else null
    val promptRate get() = if (promptMs > 0) promptTokens * 1000 / promptMs else 0.0
    val genRate get() = if (genMs > 0) tokens * 1000 / genMs else 0.0

    /** `1.2s TTFT · 24.8 t/s · 3.1 GB RAM` — the compact live-metrics row. */
    fun hudText(): String {
        val ttft = when {
            firstMs <= 0 -> null
            firstMs >= 1000 -> String.format(Locale.ROOT, "%.1fs TTFT", firstMs / 1000.0)
            else -> String.format(Locale.ROOT, "%.0f ms TTFT", firstMs)
        }
        val rate = if (genRate > 0) String.format(Locale.ROOT, "%.1f t/s", genRate) else null
        val ram = if (residentBytes > 0) String.format(Locale.ROOT, "%.1f GB RAM", residentBytes / 1_000_000_000.0) else null
        return listOfNotNull(ttft, rate, ram).joinToString(" · ")
    }

    /**
     * Resident memory only, for the row under [caption].
     *
     * REG-03: the caption already prints TTFT and t/s, so repeating them in a
     * second HUD row was the duplicated telemetry from the device screenshot.
     * This keeps that row for the one value the caption cannot carry.
     */
    fun residentText(): String =
        if (residentBytes > 0) String.format(Locale.ROOT, "%.1f GB RAM", residentBytes / 1_000_000_000.0) else ""

    fun caption(mode: String): String {
        // TTFT sits next to the rate so a slow first token is visible without
        // opening the telemetry sheet. Hidden when the engine reported no TTFT.
        val ttft = if (firstMs > 0) String.format(Locale.ROOT, " · %.0f ms TTFT", firstMs) else ""
        val gen = String.format(Locale.ROOT, "%.1f t/s (%s)%s", genRate, duration(genMs), ttft)
        return when (mode) {
            "Detailed" -> String.format(Locale.ROOT, "Prompt: %.1f t/s (%s) · Gen: %s", promptRate, duration(promptMs), gen)
            "Off" -> ""
            else -> gen
        }
    }
    fun followedBy(next: ReplyTiming?) = next?.copy(promptTokens = promptTokens + next.promptTokens,
        promptMs = promptMs + next.promptMs, tokens = tokens + next.tokens, genMs = genMs + next.genMs,
        firstMs = firstMs, residentBytes = maxOf(residentBytes, next.residentBytes),
        thinkingMs = thinkingMs + next.thinkingMs) ?: this
}
