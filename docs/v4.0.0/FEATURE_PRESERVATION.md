# Feature preservation matrix

| Capability | v3 owner | v4 status |
| :--- | :--- | :--- |
| Local GGUF load / unload / prewarm | `ChatViewModel` + `LlamaEngine` | untouched; chat header and composer read the same state |
| Vulkan / CPU fallback, safe mode | `ChatViewModel` | untouched; `V4App` surfaces the real crash notice with a CPU re-load action |
| Send / stream / stop / cancellation ownership | `ChatViewModel` | untouched; `V4ChatScreen` dispatches only on gesture, shows `CANCELLING` while acknowledged |
| Duplicate-send and transaction guards | `SendGuard`, `SendTransaction` | untouched |
| Conversation store, paging, summaries | `ChatStore`, `ChatDao` | untouched; workspace archive reads `sortedSessions`, paging button preserved |
| Rename / pin / delete | `ChatViewModel` | restored in the v4 archive row menu with confirmation; reads and writes the same store methods as v3 |
| Fork from a message | `ChatViewModel.fork(index)` | API retained; v3 had no UI entry point for it either, so nothing was removed. Still unreachable — OPEN |
| Draft and shared-text merge | `ChatViewModel` | preserved through the v4 shared-text sheet and `onInputChange` |
| Attachments (text/PDF-limited) and vision images | `ChatViewModel` | preserved via SAF pickers in the v4 composer |
| Dictation (Parakeet / platform ASR) | `OfflineAsrController` | preserved; partial transcript shown plus `V4RmsMeter` bars driven by the measured `onRmsChanged` RMS. The neural path reports no amplitude, so the idle rule shows instead of an invented waveform |
| TTS playback | `OfflineTtsController` | preserved via `SpeechPlaybackBar`: real preparing flag, real speaking state, immediate STOP and the platform install action when the voice data is missing. A54 publishes the platform engine's `onRangeStart` word position as a clause fraction, so the bar fills from real playback and stays empty when the engine reports no ranges |
| Model Hub (catalog, import, download, cancellation, mmproj pairing) | `ChatViewModel` + catalog/downloader | v4 screen (`V4ModelHubScreen`) over the same view-model and downloader; cancellation renders from the real controller state, the catalogue has a real query field and a two-entry spec compare, and May-OOM entries dim from the estimator verdict. Native partial-file cleanup remains unverified |
| Image Studio | `ImageStudio` | v4 screen (`V4StudioScreen`) over the same staging and render entry points; engine untouched |
| Cloud providers / credentials | `ChatViewModel` + `net/CloudModels` | v4 cloud screen with masked key, presets, real model listing |
| Settings, samplers, engine options | `SettingsScreen` | reachable from v4 Appearance (“ENGINE →”); migrated in place to v4 chrome/sections/chips/fields while keeping every page and callback. System prompt stays in the IME-safe v4 editor |
| Diagnostics trace, redaction, export | `Diagnostics` | v4 screen; redaction runs before display and export; export reports write/share outcome |
| Characters, notes, plugins | `ChatViewModel` character/note owners, `PluginRegistry` | v4 screens (`V4AssistantsScreen`, `V4PluginsScreen`) over the same import, linking, note and plugin owners; no behaviour change |
| Lorebooks, keywords, activation, insertion order | `Lorebook` + `PromptAssembler` | preserved; v4 codex edits the same entries and never re-implements scanning |
| Offline network isolation | manifests + build check | untouched: no permission, no new dependency, no runtime asset |
| Fonts / icons offline | new | Syne, Space Grotesk, JetBrains Mono bundled with OFL notices; 26 vectors native |
