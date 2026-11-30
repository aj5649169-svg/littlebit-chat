# LittleBit Chat v2 — Handoff Plan

This file is the contract for work intentionally **not** shipped in
`v2.0.0-alpha.1`. Each ticket is independently landable and must keep the
`offline` flavor free of `INTERNET` and `ACCESS_NETWORK_STATE`.

Read `AGENTS.md`, `docs/DESIGN.md`, and the routed skill before starting a
ticket. CI is the compiler; never run Gradle locally.

## Shared rules

- One ticket per PR, with pure-JVM tests for new logic.
- No new Gradle dependency without an explicit release decision and AGENTS.md
  review. Prefer platform APIs and existing Compose Material 3.
- Native work stays in `cpp/` or `image-runtime/src/main/cpp/`; never edit
  `third_party/`, `scripts/apply-patches.sh`, or the workflow.
- Keep `offline` and `standard` source-set signatures identical. Networking,
  downloads, and cloud code belong under `src/standard/`.

---

## Ticket A — Infinite chat context compaction

**Problem:** Long chats eventually hit `n_ctx` and stop mid-reply.

**Approach:** Before assembling a prompt, if the estimated prompt exceeds a
configurable fraction of capacity (for example 82%), summarize the oldest turns
into `ChatSession.summaryText`, advance `summarizedUntilOrdinal`, and rebuild the
prompt from the summary plus the retained recent window. Never summarize across
a fork boundary, and never resurrect a deleted chat from an in-flight summary.

**Extension points:**
- `data/prompt/PromptAssembler.kt` — add a compaction policy input rather than
  duplicating prompt assembly.
- `ui/ChatViewModel.kt` — `summarizeChat`, `assembleForTurn`, and
  `outputBudget` already own the turn lifecycle; add a single policy call there.
- `data/ChatSummary.kt` — pure summary formatting and retention math.
- `data/ChatStore.kt` — persist summary + ordinal atomically with the turn.

**Tests:** threshold selection, summary/retained-window assembly, deletion
race, and no-summary path below threshold.

**Out of scope:** provider tokenizers, remote summarization, or changing the
stored chat schema without a migration.

---

## Ticket B — Offline voice mode

**Problem:** Users want hands-free chat without a network.

**Approach:** Add an `AsrEngine` interface with a whisper.cpp implementation
loaded lazily from its own native library, plus a `TtsEngine` adapter over the
platform `TextToSpeech` engine. Keep audio capture behind a foreground service
with a visible notification and microphone permission disclosure. Offline TTS
must use installed engines only.

**Suggested Kotlin contract:**

```kotlin
interface AsrEngine {
    val isAvailable: Boolean
    suspend fun transcribe(pcm16: ShortArray, sampleRate: Int): Result<String>
    fun close()
}

interface TtsEngine {
    val isSpeaking: Boolean
    suspend fun speak(text: String): Result<Unit>
    fun stop()
}
```

**Extension points:** `engine/` for interfaces and fakes; `ui/ChatViewModel.kt`
for the mic state machine; `studio/` is not involved. Do not add permissions to
the shared manifest unless both flavors can justify them; microphone is an
offline feature but must still be disclosed.

**Tests:** fake ASR/TTS state transitions, cancellation, and empty transcript
handling. Native audio needs on-device verification.

**Out of scope:** cloud STT, wake-word detection, and voice cloning.

---

## Ticket C — Vision (“Ask Image”) via `mtmd` / `mmproj`

**Problem:** Current chat models cannot inspect a user-selected image.

**Approach:** Add a `VisionEngine` wrapper around the pinned llama.cpp `mtmd`
API and an `mmproj` model slot in Model Hub. Keep text-only generation as the
fallback when no projector is loaded. Reuse SAF attachment staging and never
pass a file path from Kotlin that native code reopens.

**Suggested Kotlin contract:**

```kotlin
interface VisionEngine {
    val isReady: Boolean
    suspend fun describe(image: ByteArray, prompt: String): Result<String>
}
```

**Extension points:** `engine/LlmEngine.kt` for the optional capability;
`ui/ChatViewModel.kt` attachment pipeline; `data/ModelFiles.kt` / Model Hub for
the projector slot; `cpp/llama_jni.cpp` only for the new JNI entry points.

**Tests:** capability gating, missing-projector error, and prompt assembly.
Native multimodal inference needs a device/CI artifact check.

**Out of scope:** OCR-specific models and image generation.

---

## Ticket D — Resumable Hugging Face downloads (Standard only)

**Problem:** Large GGUF downloads restart from zero and can leave partial files.

**Approach:** Implement downloads only in `src/standard/` behind a
`ModelDownloader` interface whose offline implementation returns a clear
“not available in this edition” result. Use HTTP range requests, persist bytes
in a staging file, verify size and checksum, and atomically move the completed
file into place. Never add `INTERNET` to the offline manifest.

**Suggested Kotlin contract:**

```kotlin
interface ModelDownloader {
    val supported: Boolean
    suspend fun download(url: String, destination: File, onProgress: (Long, Long) -> Unit): Result<File>
    fun cancel()
}
```

**Extension points:** `src/standard/` for the implementation and network
permission, `data/ModelFiles.kt` for destination naming, Model Hub for progress
UI. Keep `CloudFactory`/`Search` signatures unchanged.

**Tests:** range parsing, resume offset, checksum mismatch, cancellation, and
offline `supported == false`.

**Out of scope:** WorkManager scheduling and background download notifications;
land those only after the foreground downloader is verified.

---

## Ticket E — Secondary screen polish

**Problem:** Characters, Lorebooks, Prompt Inspector, Plugins, and Settings
still use older 20.dp card geometry and mixed telemetry styles.

**Approach:** Bring each screen onto `docs/DESIGN.md`: 12.dp cards, 1.dp
hairlines, mono `tnum` telemetry, single-line chips, 48.dp targets, and
reduced-motion-safe transitions. Do not change behavior or storage.

**Extension points:** `ui/AssistantsScreen.kt`, `ui/LorebooksScreen.kt`,
`ui/PromptInspectorScreen.kt`, `ui/PluginsScreen.kt`, `ui/SettingsScreen.kt`,
and shared `ui/components.kt`. Prefer adding semantic helpers in `theme/` over
per-screen hex values.

**Tests:** existing pure-JVM tests must stay green; add only logic tests for new
classifiers or formatters. Screens are verified by CI compilation and on-device
review.

**Out of scope:** redesigning the four core surfaces already covered by
`docs/DESIGN.md`.

---

## Definition of done for every ticket

- [ ] Root cause or user pain stated in the PR.
- [ ] Offline networking gate still passes.
- [ ] JNI/Kotlin signatures match and both flavors compile in CI.
- [ ] New pure-JVM tests pass in both flavors.
- [ ] `docs/DESIGN.md` followed; no clipped labels or off-main snapshot writes.
- [ ] CI green and review findings addressed before merge.
