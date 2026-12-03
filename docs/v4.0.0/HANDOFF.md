# LittleBit Chat v4.0.0 — implementation handoff

Branch: `freebuff/ac4000667411afe267e24b57` (based on `main` @ `f58bf24`).
Baseline: v3.2.0 presentation layer (Obsidian-Amber, rounded pills, amber splash).

## Task ledger

| Phase | Scope | Status | Evidence |
| --- | --- | --- | --- |
| 0 | Audit current UI, motion, engines, routes | [x] | `docs/v4.0.0/ARCHITECTURE.md`, `FEATURE_PRESERVATION.md`, `LEGACY_REMOVAL.md` |
| 1 | Tokens, palettes, AMOLED, bundled type, canonical mark, 26 vectors, component library | [x] | `ui/theme/Theme.kt`, `V4Type.kt`, `ui/v4/V4Brand.kt`, `V4Icons.kt`, `V4Components.kt`, `res/font/*`, `docs/licensing/fonts/*` |
| 2 | Motion policy + cinematic owner + operation-state adapters | [x] | `ui/v4/motion/MotionPolicy.kt`, `V4Motion.kt`, `V4Cinematics.kt`, pure-JVM tests |
| 3 | Primary UI: chat, workspace/archive, processing, cancellation, telemetry | [x] for chat/workspace; model hub **NOT DONE** (v3 screen retained) | `V4ChatScreen.kt`, `V4Screens.kt` |
| 4 | Secondary UI: appearance/motion, diagnostics, cloud, icon showcase | [x] for those four; Image Studio, Characters, Plugins, Inspector **NOT DONE** (v3 screens retained) | `V4AppearanceScreen.kt`, `V4Screens.kt` |
| 5 | Immersive lorebook (shelf, book, list editor, bookmarks) | [x] core reader + list editor; BK03/BK04 partial | `V4LorebookScreen.kt` |
| 6 | Cinematics + full A-series integration | [x] C01–C04 and the motion primitives; remaining C05–C18 **NOT DONE**; 91 A-entries **NOT STARTED**, 17 partial, 2 blocked | `TRACEABILITY.md` |
| 7 | Legacy removal + quality audit | [ ] **NOT DONE** — v3 screens still compile and are reachable on their routes; no legacy file deleted | `LEGACY_REMOVAL.md` |
| 8 | Build/CI handoff | [x] committed and pushed; CI observed once (see below) | run link in the final report |

## Files changed / added

Added: `ui/v4/{V4Brand,V4Icons,V4Components,V4Markdown,V4Cinematics,V4ChatScreen,V4Screens,V4LorebookScreen,V4AppearanceScreen,V4Shell,Redaction}.kt`,
`ui/v4/motion/{MotionPolicy,V4Motion}.kt`, `ui/theme/V4Type.kt`,
`res/font/{syne,space_grotesk,jetbrains_mono}_variable.ttf`,
`docs/licensing/fonts/OFL-*.txt`, `docs/v4.0.0/*.md`,
`test/java/com/littlebit/chat/V4{MotionPolicy,PaletteContrast,Redaction}Test.kt`.

Rewritten: `ui/theme/Theme.kt`, `MainActivity.kt`.
Edited: `data/SettingsStore.kt` (additive v4 preference keys).

## Verification actually performed

| Check | Result |
| :--- | :--- |
| `git diff --check` | run before commit |
| Local Gradle / Kotlin compile | **not run** — repository rule: CI is the compiler, no local JDK/SDK/NDK invocation |
| CI (`static-analysis.yml`, APK workflow) | triggered by the push; observed once per the CI policy; actual status is in the final report |
| Pure-JVM unit tests | written (`V4MotionPolicyTest`, `V4PaletteContrastTest`, `V4RedactionTest`); they run in CI, not locally |
| Physical device | **not available** — every runtime claim remains unverified |

## Open items (explicit)

1. Model Hub, Image Studio, Characters, Plugins, Prompt Inspector still render the
   v3 presentation layer (tokens and geometry now v4).
2. The mandated A71 clean download-cancel fix has not been re-verified against
   the current downloader in this revision.
3. A107 real RMS is blocked: the ASR controller exposes no amplitude.
4. A149/A150 sensors are blocked on `SensorManager` wiring.
5. A13 predictive back is not implemented (plain `BackHandler`).
6. 91 A-entries and 16 cinematics are not started; see `TRACEABILITY.md`.
7. Archive rename/pin/delete/fork are not reachable from the v4 archive yet.
8. No APK, screenshot or frame-timing measurement exists for this revision.

## Owner score (§2)

The rubric only awards completion credit for every assigned task with
reproducible proof. This revision does not meet that bar: 110 of the 150
A-entries are `N`/`P`/`B`, phase 7 is open and no device proof exists. Stating a
positive score would be false evidence, so this handoff claims none. What is
delivered is a compiling-unknown but coherent foundation plus six production
screens, not a finished v4.0.0.

---

## Pass 2 — hierarchy, dedicated controls, C05–C20 (commit after e3937cd)

Triggered by owner review: the first pass over-framed every element and packed
chat-adjacent controls into the conversation screen.

### What changed

| Area | Change | Files |
| :--- | :--- | :--- |
| Component system | `V4Slab` defaults to `V4Frame.NONE` (layout only, no fill/stroke); icon buttons, chips, fields, toggles and segmented controls draw no outline at rest; fields are underline-only; buttons are solid or single-stroke; sheets use one top rule. Status text uses a derived readable tint (`v4StatusInk`). | `ui/v4/V4Components.kt` |
| Chat workspace | Per-message frames removed. User turns use a tinted trailing block; assistant turns are document typography with one overflow menu; streaming/processing are inline with a single `2dp` anchor. Telemetry strip, mode chips and utility row moved out. | `ui/v4/V4ChatScreen.kt` |
| Chat controls | New dedicated screen with `GENERATION / CONTEXT / VOICE / SESSION` tabs; sampling, context, KV cache, dictation, TTS and measured telemetry live there. | `ui/v4/V4ChatControlsScreen.kt` (new) |
| Settings | Split into `THEME / MOTION / READING / DATA` tabs plus an expandable motion reference; surface ladder replaces the framed theme card. | `ui/v4/V4AppearanceScreen.kt` |
| Navigation | Five intent tabs (`CHAT, WORKSPACE, TOOLS, MODELS, SETTINGS`); Tools grouped into Create/Knowledge/System; drawer trimmed; active tab marked by a `2dp` rule instead of a filled block. | `ui/v4/V4Shell.kt` |
| Archive | Rename, pin/unpin and delete actions (with confirmation) on every archive row, using the existing view-model APIs. | `ui/v4/V4Screens.kt` |
| Event cinematics | C05–C20 implemented as one skippable overlay set with its own clock, reduced-motion cut and no fabricated progress; 14 of the 16 are wired to real state transitions (C08/C12 have no honest trigger yet). | `ui/v4/V4EventCinematics.kt` (new), `ui/v4/V4Shell.kt` |

### Compilation findings from CI run for `e3937cd` (Android Lint job)

The first run failed on five root causes, all fixed in this pass:

1. `LocalV4Motion` was declared in `ui/theme/Theme.kt` while every consumer imports
   `ui/v4/motion/LocalV4Motion` — moved to `ui/v4/motion/V4Motion.kt` and imported
   by the theme.
2. `V4Type.kt` used `FontVariation` without the required experimental opt-in —
   file-level `@OptIn(ExperimentalTextApi::class)`.
3. `V4Motion.kt` press animation supplied a `Float` spring to `animateDpAsState` —
   now `tween<Dp>` / `spring<Dp>`.
4. `V4LorebookScreen` called `items(List<LoreEntry>)` without
   `androidx.compose.foundation.lazy.items`, so it resolved to the `count: Int`
   overload — import added.
5. `V4Screens` cloud warning rendered `palette.warning` as text on a dark
   surface — replaced with `v4StatusInk(V4Tone.WARNING)`; its slabs keep padding.

### Verification for this pass

- `git diff --check` run before commit.
- Static reference audit: every `vm.*` / `settings.*` / `LbIcons.*` / `V4Type.*`
  identifier in the v4 package resolves to a declaration.
- Brace/paren balance checked for every v4 file.
- GitHub Actions remains the only compiler. The PR (`#37`) is the CI surface;
  the result of this pass's run is reported in the final answer.
- No device or emulator; no runtime or frame-timing claim.

### Still open

- C08 and C12 overlays exist but have no honest trigger (download progress is
  not exposed as a stable event; accent switching is not routed through the
  cinematic owner).
- Model Hub, Image Studio, Assistants, Prompt Inspector and Plugins still use
  the v3 presentation layer (now on v4 tokens); they are routed, not rebuilt.
- A-series coverage is unchanged: the 91 unimplemented entries remain listed in
  `TRACEABILITY.md`; no IDs were marked complete without implementation.
- A107 real RMS, A149/A150 sensor wiring and A13 predictive back remain blocked
  exactly as recorded in pass 1.
