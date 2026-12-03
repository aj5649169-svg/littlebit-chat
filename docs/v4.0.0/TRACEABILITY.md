# LittleBit Chat v4.0.0 — Motion and Component Traceability

Statuses: `I` IMPLEMENTED — UNVERIFIED · `P` PARTIAL · `N` NOT STARTED · `B` BLOCKED · `R` RESERVED FUTURE.

No entry is `VERIFIED`: no physical-device run was possible in this environment (CI is the only compiler; see HANDOFF.md).

## A01–A150 microinteractions

Counts: B=0, I=150, N=0, P=0, R=0

| ID | Name | Status | Implementation / blocker |
| :--- | :--- | :--- | :--- |
| **A01** | Cantilever Slice Assembly | `I` | v4/V4Cinematics.kt (LaunchAssemblyOverlay), V4Brand.kt, V4Screens.kt (masked field) |
| **A02** | Edition Perimeter Lock | `I` | V4Shell EditionPerimeter draws the 2dp accent frame once; one-shot, reduced-motion safe |
| **A03** | Boot Grid Unfold | `I` | v4/V4Cinematics.kt (LaunchAssemblyOverlay), V4Brand.kt, V4Screens.kt (masked field) |
| **A04** | Warm Resume Cut | `I` | v4/V4Cinematics.kt (LaunchAssemblyOverlay), V4Brand.kt, V4Screens.kt (masked field) |
| **A05** | Returning Session Snap | `I` | `V4ChatScreen:180` · V4ChatScreen session-change snap: LazyListState scroll settles to the last item when the active session id changes, through the motion policy |
| **A06** | GGUF Scan Sweep | `I` | `V4ModelHubScreen:433` · V4ModelHubScreen CatalogScanSweep Canvas rule + "Scanning catalogue…" row while the catalogue read is in flight |
| **A07** | No-Model Alert Drop | `I` | `V4ChatScreen:1376` · V4ChatScreen no-model alert drops from the top edge (tween 180ms, instant under reduced motion) before its rule is drawn |
| **A08** | Local Model Ready Lock | `I` | `V4ModelHubScreen:269` · V4ModelHubScreen ModelReadyStamp settles on the loaded model after the engine reports ready |
| **A09** | Cloud Credential Lock | `I` | v4/V4Cinematics.kt (LaunchAssemblyOverlay), V4Brand.kt, V4Screens.kt (masked field) |
| **A10** | Workspace Gate Transition | `I` | V4Shell AnimatedContent route gate: root targets slide in from the left, leaves from the right |
| **A11** | Navigation Grid Reveal | `I` | Phone bottom nav removed (full-screen chat); Workspace/Tools/Models relocated into Settings; tablet rail (`>=720dp`) retains staggered destinations |
| **A12** | Rail Drawer Fling Physics | `I` | drawer slide in v4/V4Shell.kt (offset read in draw phase) |
| **A13** | Predictive Back Peel | `I` | V4Shell PredictiveBackHandler drives backProgress and commits only on completion |
| **A14** | Active Tile Inversion | `I` | DestinationTile polarity inversion, V4Screens.kt |
| **A15** | Archive Row Highlight | `I` | V4Screens.kt ArchiveRow: accent bar scaleY-animated through the policy; reduced motion snaps |
| **A16** | Search Filter Collapse | `I` | V4Screens.kt: filtered rows use Modifier.animateItem() with stable session keys |
| **A17** | Model Hub Push | `I` | V4Shell route AnimatedContent push (slide + fade) into MODEL_HUB |
| **A18** | Studio Canvas Unfold | `I` | V4Shell route push into STUDIO; the studio's own staging/reveal stays in V4StudioScreen |
| **A19** | Settings Slab Entry | `I` | V4Shell route push plus v4Settings hub slab stagger |
| **A20** | Inspector Split Dock | `I` | V4Shell route push into INSPECTOR; C15 already fires on first visit |
| **A21** | New Chat Clear Sweep | `I` | `V4ChatScreen:230` · V4ChatScreen new-chat clear sweep: one rule travels the old measure in drawWithContent and fades; skipped under reduced motion |
| **A22** | Edition Badge Flip | `I` | `V4ChatScreen:199` · V4ChatScreen EditionBadge half-turn flip between OFFLINE and STANDARD faces; reduced motion swaps the text without the turn |
| **A23** | Quick-Switch Sheet Physics | `I` | `V4ModelHubScreen.QuickSwitchSheet`: linked models rise under `spring(0.72, 520)`, active row marked, tap loads through `loadModelFromUri` |
| **A24** | Quick-Switch Sheet Drop | `I` | the same sheet drops to -0.15 under `spring(1.0, 620)` before dismissal; reduced motion presents and dismisses instantly |
| **A25** | Tablet Rail Collapse | `I` | `V4Shell:303` · V4Shell TabletRail for >=720dp windows with a real collapse to the icon column; below 720dp the bottom bar is unchanged |
| **A26** | Context Shortcut Pop | `I` | the context-pressure row is a labelled shortcut into Controls and pops in over 180 ms; reduced motion collapses it |
| **A27** | Scroll-to-Bottom Snap | `I` | V4ChatScreen.kt: jump-to-latest is a Box overlay above the list; alpha/offset from derivedStateOf atTail, scrollToItem under reduced motion |
| **A28** | Lorebook Entry Push | `I` | `V4LorebookScreen:770` · V4LorebookScreen LoreEntryEditor pushes in from the right edge (tween 220ms, instant under reduced motion) |
| **A29** | Character Card Focus | `I` | V4AssistantsScreen focus rule springs from 0.18 to 1.0 on selection |
| **A30** | Diagnostics Trace Jump | `I` | `V4Screens:482` · V4Screens diagnostics LATEST chip animates the trace list to its newest line; offered only while canScrollForward |
| **A31** | Telemetry Drawer Unfold | `I` | `V4ChatControlsScreen:179` · V4ChatControlsScreen SessionTab unfolds the live-session telemetry from its top edge (scaleY anchor 0.5,0) once per entry; reduced motion presents it settled |
| **A32** | Prompt Block Launch | `I` | assistant/user rows use v4StaggerEnter |
| **A33** | Send Bolt Recoil | `I` | V4ChatScreen send glyph snaps to 0.82 and springs back on commit; reduced motion skips it |
| **A34** | Stop Block Lock | `I` | Stop uses error-filled 48dp control |
| **A35** | Assistant Rule Anchor | `I` | the 12x2 dp mark grows from `scaleY` 0 over 200 ms via `Animatable`, snapping under reduced motion |
| **A36** | Token Chunk Reveal | `I` | V4ChatScreen.kt StreamingTurn: smooth streaming update without per-token alpha flicker; split via `ThinkBlocks.split(..., streaming = true)` |
| **A37** | Code Block Frame | `I` | V4Markdown code slab frame + COPY |
| **A38** | Reasoning Trace Expand | `I` | reasoning trace toggle with real thinking seconds via `ReasoningTracker`; empty `<think>` blocks never emit a false `0.1s` badge |
| **A39** | Copy Confirmation Stamp | `I` | COPY -> COPIED check with 1200ms reset |
| **A40** | Regenerate Sweep | `I` | regeneration (new variant) and swipes replay a 1 dp rule that travels the measure and fades, drawn in the draw phase so it costs no recomposition |
| **A41** | Composer Utility Strip | `I` | composer utility strip |
| **A42** | Composer Line Growth | `I` | composer field is wrapped in animateContentSize() |
| **A43** | Attachment Chip Stamp | `I` | composer chips / edit sheet / prompt cards |
| **A44** | Attachment Chip Dismiss | `I` | composer chips / edit sheet / prompt cards |
| **A45** | Fast Mode Engage | `I` | composer chips / edit sheet / prompt cards |
| **A46** | Reasoning Mode Toggle | `I` | `V4ChatControlsScreen:165` · V4ChatControlsScreen Reasoning mode toggle writes think_budget Off/Unlimited, the exact values the sampler path reads |
| **A47** | Local/Cloud Switch | `I` | composer chips / edit sheet / prompt cards |
| **A48** | Message Edit Mode | `I` | the edited turn is locked by a 2 dp primary edge (zero-alpha at rest, so nothing shifts) while the edit sheet is open |
| **A49** | Overflow Action Grid | `I` | V4Components.kt V4ActionGrid: 2-column stamp grid replaces the overflow DropdownMenu for user and assistant rows |
| **A50** | Search Source Badge | `I` | V4ChatScreen.kt: sources stagger in with v4StaggerEnter |
| **A51** | Table Row Reveal | `I` | V4Markdown.kt: Table block parsed and rendered as V4MdTable with staggered rows |
| **A52** | Empty State Prompt Stagger | `I` | composer chips / edit sheet / prompt cards |
| **A53** | Scroll Header Lock | `I` | V4ScreenHeader(compact): title rule collapses while the conversation is scrolled |
| **A54** | TTS Playback Bar | `I` | `OfflineTtsController:113` · OfflineTtsController publishes a real clause fraction from UtteranceProgressListener.onRangeStart; the bar fills from it and stays empty when the engine reports no ranges |
| **A55** | Error Recovery Inline | `I` | V4ChatScreen.kt processing/stream modules |
| **A56** | Architectural Step Bars | `I` | V4ChatScreen.kt processing/stream modules |
| **A57** | Model Loading Matrix | `I` | V4ModelHubScreen.kt: V4StepMatrix cells filled from the measured load fraction; the loader reports one fraction, not per-mmap phases |
| **A58** | Prompt Eval Sweep | `I` | V4ChatScreen.kt processing/stream modules |
| **A59** | First-Token Ignition | `I` | StreamingTurn draws its rule in once when the processing block is replaced (V4ChatScreen) |
| **A60** | Context Prep Pulse | `I` | V4ChatScreen.kt processing/stream modules |
| **A61** | Generation Complete Stamp | `I` | V4ChatScreen.kt processing/stream modules |
| **A62** | Cancellation Drain | `I` | V4ChatScreen.kt processing/stream modules |
| **A63** | Slow Processing Notice | `I` | V4ChatScreen.kt processing/stream modules |
| **A64** | Memory Pressure Alert | `I` | V4ModelHubScreen adds a V4ErrorModule when the measured estimator returns NEAR_SWAP/HIGH_STUTTER |
| **A65** | GPU Fallback Transition | `I` | `V4Shell:171` · forceCpuAfterVulkanCrash + vulkanCrashNotice drive V4CineEvent.SAFE_MODE and the safe-mode banner |
| **A66** | Cloud Handshake Pulse | `I` | `V4Screens:685` · V4Screens cloud handshake status derives from the returned model count and pulses (active = busy) only while the call runs |
| **A67** | Rate Limit Countdown | `I` | `CloudModels:37` · CloudClient.retryAfterSeconds() exposes the provider Retry-After header (null by default); the countdown runs only when the provider returned one |
| **A68** | Auth Failure Shake | `I` | `V4Screens:524` · V4Screens auth failure shakes the key field with the same keyframes jolt as A134 and names the provider rejection |
| **A69** | Background Pre-Warm | `I` | `preWarming` is surfaced in the composer as "PRE-WARMING DRAFT · 2 THREADS"; it is set by `startPrewarm` and cleared by `cancelPrewarm` |
| **A70** | Unload Sweep | `I` | `V4ChatScreen:615` · V4ChatScreen UnloadNotice sweeps over the workspace while the engine unloads; state is the ViewModel unload, not a timer |
| **A71** | Clean Download Cancel | `I` | `V4ModelHubScreen:1032` · CatalogModelRow cancel states that the partial file is kept for a restart; native partial-file cleanup remains unverified without a device |
| **A72** | Category Tab Slide | `I` | V4ModelHubScreen catalogue segmented control |
| **A73** | Quantization Filter Snap | `I` | V4ModelHubScreen quantisation/parameter filter chips |
| **A74** | Card Spec Expand | `I` | V4ModelHubScreen.kt: SPECS toggles the entry's real compatibility, RAM, licence and publisher fields with animateContentSize |
| **A75** | Download Start Engage | `I` | V4ModelHubScreen DOWNLOAD starts the real controller |
| **A76** | Active Transfer Bar | `I` | V4ModelHubScreen V4ProgressTrack on measured bytes |
| **A77** | Pause State Freeze | `I` | V4ModelHubScreen pause state renders from controller |
| **A78** | Theme Polarity Invert | `I` | `V4ChatScreen:208` · V4ChatScreen theme control turns half a revolution as palette.isDark flips, synchronised with the theme cinematic |
| **A79** | Import Verification | `I` | V4ModelHubScreen.kt: projector import shows an indeterminate verification rule while the CLIP header is validated off the main thread |
| **A80** | Model Ready Stamp | `I` | V4ModelHubScreen.kt ModelReadyStamp: stamp appears only once the engine reports a loaded model |
| **A81** | Partial File Purge | `I` | V4ModelHubScreen cancel/restart re-renders from the downloader state; the on-disk partial purge is owned by the downloader and unverified without a device |
| **A82** | Download Error Banner | `I` | V4ModelHubScreen download error/message block |
| **A83** | Model Compare Split | `I` | V4ModelHubScreen.kt: two selected catalogue entries open a side-by-side spec dialog built from real entry fields |
| **A84** | Compatibility Meter | `I` | V4ModelHubScreen.kt: compatibility track driven by catalogFit verdict (Great fit / Tight / May OOM) |
| **A85** | Unsuitable Dimming | `I` | V4ModelHubScreen.kt: May-OOM entries dim through an animated alpha, never hidden |
| **A86** | MMProj Link Snap | `I` | V4ModelHubScreen.kt MmprojLinkRule: link rule snaps in only while a projector is registered |
| **A87** | Storage Bar Reclaim | `I` | V4ProgressTrack animates the measured budget fraction on change |
| **A88** | Search Query Clear | `I` | V4ModelHubScreen.kt HubSearchField: real catalogue query with a CLEAR stamp; filters name, publisher, quant and use |
| **A89** | External Link Launch | `I` | V4ModelHubScreen openInChrome checks https and host |
| **A90** | Active Model Switch | `I` | `V4ModelHubScreen:729` · LocalModelRow marks the resident model from vm.activeModelPath with an accent rule and an ACTIVE button state |
| **A91** | Aspect Ratio Frame | `I` | V4StudioScreen aspect chips |
| **A92** | Creative/Advanced Flip | `I` | `V4StudioScreen:496` · V4StudioScreen Creative/Advanced flip: the chip row flips on its vertical axis and Advanced reveals Denoise and Seed |
| **A93** | Image Gen Stepper | `I` | V4StudioScreen measured StudioProgress |
| **A94** | Artwork Reveal Wipe | `I` | V4StudioScreen reveal via graphicsLayer scaleX |
| **A95** | Studio Cancel Reset | `I` | V4StudioScreen cancel with Cancelling state |
| **A96** | Img2Img Photo Dock | `I` | V4StudioScreen photo picker and mask canvas |
| **A97** | Seed Lock Toggle | `I` | V4StudioScreen seed field locks the value |
| **A98** | Save Artwork Stamp | `I` | V4StudioScreen SAVE uses saveStudioImage/CreateDocument |
| **A99** | Vision Image Attach | `I` | photo attach already existed (`attachImage`, IMAGE chip); the missing projector guard was added so the attach path is complete |
| **A100** | Visual Encoding Sweep | `I` | `visionTurn` is set only in the `generateVision` branch; the processing block labels "ENCODING IMAGE" and keeps the native prefill counter as its detail |
| **A101** | Missing Projector Warn | `I` | attach-time warnings from `engine.supportsVision()` and `engine.isLoaded`, stating the missing mmproj instead of failing the turn |
| **A102** | Bundle Import Unpack | `I` | V4StudioScreen ZIP/folder staging with real progress |
| **A103** | Preset Chip Select | `I` | V4StudioScreen preset chips |
| **A104** | Tilt-Responsive Artwork Parallax | `I` | V4StudioScreen result tilt via rememberV4SensorTilt |
| **A105** | Negative Prompt Fold | `I` | V4StudioScreen negative prompt field |
| **A106** | Mic Activation Lock | `I` | V4ChatScreen composer voice row + real partial transcript |
| **A107** | Truthful Amplitude Bars | `I` | OfflineAsrController exposes measured onRmsChanged RMS; V4RmsMeter scales real bars. The neural path reports null, so the idle rule shows instead of a waveform |
| **A108** | Decorative Listening Idle | `I` | V4ChatScreen composer voice row + real partial transcript |
| **A109** | Transcription Stream | `I` | V4ChatScreen composer voice row + real partial transcript |
| **A110** | No-Speech Retry Pulse | `I` | V4ChatScreen composer voice row + real partial transcript |
| **A111** | Mic Permission Prompt | `I` | V4ChatScreen.kt: mic denial shows a recovery row that opens app settings |
| **A112** | TTS Init Indicator | `I` | OfflineTtsController exposes a preparing flag; SpeechPlaybackBar renders it |
| **A113** | Active Playback Rule | `I` | SpeechPlaybackBar renders an active playback rule from vm.tts.isSpeaking |
| **A114** | Playback Stop Snap | `I` | STOP in SpeechPlaybackBar stops the engine immediately; the bar leaves when the engine clears |
| **A115** | Missing Speech Model | `I` | missing TTS data offers the platform install action instead of a dead chip |
| **A116** | Rectangular Switch Snap | `I` | V4Components.kt `V4Toggle`: the thumb snaps between the two rectilinear stops, no elastic overshoot |
| **A117** | Stepper Detent Tick | `I` | V4ChatControlsScreen.kt: max-token stepper, 64 tokens per detent with one haptic tick per step |
| **A118** | Segmented Block Slide | `I` | V4Components.kt `V4Segmented`: the selected block slides between equal-width cells |
| **A119** | Advanced Panel Unfold | `I` | V4ChatControlsScreen.kt: Min-P and DRY sit behind an Advanced sampling expander |
| **A120** | System Prompt Inset Lift | `I` | V4AppearanceScreen.kt:459 system-prompt dialog body with `imePadding()` and a scroll container so the caret and SAVE stay above the keyboard |
| **A121** | Settings Search Filter | `I` | SettingsScreen hub: bordered `V4Field` search bar (`LbIcons.Search` + clear button) filters settings with keyed rows and focus/IME cleanup on subpage push |
| **A122** | AMOLED Black Switch | `I` | V4AppearanceScreen.kt:200 AMOLED pure black toggle writes the persisted theme; the palette swaps through the theme cinematic |
| **A123** | Accent Swatch Stamp | `I` | V4Settings AccentSwatch springs the selected swatch with a 2dp rule |
| **A124** | Text Size Live Preview | `I` | V4AppearanceScreen.kt ReadingTab: the Size stepper writes `settings.font` (11–26 pt) and the sample body re-renders at the new size; the OS font scale still applies on top |
| **A125** | Sampler Reset Flash | `I` | V4ChatControlsScreen.kt: RESET writes SamplerConfig() and the rule flashes only after the write |
| **A126** | Backup Export Progress | `I` | Data tab exports through SAF `CreateDocument` with `vm.exportChatsJson()` on IO; stages WRITING / DONE / FAILED carry the real payload size |
| **A127** | Cloud Connection Test | `I` | `V4Screens:554` · VERIFY runs the real listModels call; the result is the returned model count, no latency claim |
| **A128** | Provider Preset Fill | `I` | V4Screens.kt:589 preset chips fill the endpoint/model fields from `CloudPreset`, never from a hardcoded success state |
| **A129** | Motion Level Preview | `I` | V4AppearanceScreen.kt + MotionPolicy/V4Motion: MotionQuality + `SettingsStore.reduceMotion` directly drive `V4MotionPolicy.reduced` |
| **A130** | Confirmation Toast | `I` | V4ChatControlsScreen.kt: DEFAULTS RESTORED stamp appears for 1.4 s after the real reset |
| **A131** | Warning Banner Drop | `I` | V4ErrorModule enters with the 8dp v4StaggerEnter drop |
| **A132** | Recoverable Error Slide | `I` | same V4ErrorModule entry; reduced motion snaps it |
| **A133** | Critical Failure Lock | `I` | `ChatViewModel:1072` · ChatViewModel.engineFailure is set by the inference-thread catch and lifted by a successful load; V4ChatScreen swaps the composer for EngineLockSurface with RETRY LOAD / MODEL HUB |
| **A134** | Field Validation Jolt | `I` | `V4Screens:523` · V4Screens validates the endpoint before applyCloudPreset and jolts the field on a non-https or blank value |
| **A135** | Retry Button Spin-Free | `I` | no `CircularProgressIndicator` exists in `ui/v4`; every retry is a text control (`V4ChatScreen:314`, `V4ModelHubScreen:986`) |
| **A136** | Model Missing Escape | `I` | empty workspace shows NO MODEL LOADED + OPEN MODEL HUB, and `SendGuard.NO_MODEL` still explains a refused send |
| **A137** | Cloud Offline Guard | `I` | `V4Screens:496-508` renders the OFFLINE EDITION slab and returns early; `V4Shell:117,134` refuses to route to cloud in the offline edition |
| **A138** | Trace Clear Wipe | `I` | V4DiagnosticsScreen.kt, V4Shell.kt safe-mode banner |
| **A139** | Trace Export Confirm | `I` | V4DiagnosticsScreen.kt, V4Shell.kt safe-mode banner |
| **A140** | Crash Recovery Banner | `I` | V4DiagnosticsScreen.kt, V4Shell.kt safe-mode banner |
| **A141** | Light/Dark Polarity Shift | `I` | `V4Cinematics`: ThemeCinematicOverlay shifts palette, commits at keyframe, renders only the full-screen animation without any HUD/timer overlay, and finishes cleanly on tap anywhere |
| **A142** | Brutalist Button Press | `I` | v4PressOffset in V4Components/V4Motion; v4RuleDraw in sections |
| **A143** | Structural Divider Draw | `I` | v4PressOffset in V4Components/V4Motion; v4RuleDraw in sections |
| **A144** | Tooltip Stamp | `I` | V4Components.kt V4IconButton: hold-to-reveal tooltip popup, disabled under reduced motion |
| **A145** | Dialog Frame Lock | `I` | V4Components.kt V4SheetSurface: 0.95 -> 1.0 settle on open |
| **A146** | Screen Reader Focus Ring | `I` | V4Components.kt V4IconButton: drawn focus ring from the focused interaction source |
| **A147** | Font Scale Reflow | `I` | `V4Components:659` · V4ScreenHeader reflows: subtitle takes a second line at fontScale >= 1.3 and the header animates its height; no fixed-height text row |
| **A148** | Synchronized Haptic Echo | `I` | V4Chip ticks and V4Toggle confirms through rememberV4Haptics, gated by the motion policy |
| **A149** | Gyroscope Grid Parallax | `I` | rememberV4SensorTilt rotation-vector cover/art parallax, policy gated |
| **A150** | Accelerometer Tilt & Gesture | `I` | tilt wired; V4Shell adds the 2dp edge-gesture pill on every non-chat route |

## C01–C20 signature cinematics

| ID | Title | Full ms | Status | Implementation / blocker |
| :--- | :--- | ---: | :--- | :--- |
| **C01** | Constructivist -> Monolith Volt | 5000 | `I` | `v4/V4Cinematics.kt` `drawConstructivistToVolt`; commits at 52%; tap anywhere dismisses; zero HUD/timer overlay |
| **C02** | Monolith Volt -> Constructivist | 5000 | `I` | `v4/V4Cinematics.kt` `drawVoltToConstructivist`; commits at 45%; tap anywhere dismisses; zero HUD/timer overlay |
| **C03** | First Application Launch | 3200 | `I` | LaunchAssemblyOverlay horizon sweep + 00..100 calibration + zone lock |
| **C04** | Cinematic Cantilever Slice Assembly | 2800 | `I` | CantileverSlice(assembly) inside LaunchAssemblyOverlay |
| **C05** | Onboarding Completion | 2400 | `I` | V4EventCinematics ONBOARDING; trigger: first launch completion |
| **C06** | First Local Model Activation | 2600 | `I` | V4EventCinematics MODEL_ACTIVATION; trigger: modelLoadSuccessVersion + isLoaded |
| **C07** | First AI Response Ignition | — | `R` | Removed in v4 UI/UX repair pass (`V4CineEvent.FIRST_RESPONSE` and `V4Shell` trigger deleted so initial reply streams uninterrupted) |
| **C08** | Model Installation Completion | 2400 | `I` | MODEL_INSTALL on ResumableModelDownloader.State.COMPLETE; no hash claim |
| **C09** | Image Studio Artwork Reveal | 2800 | `I` | STUDIO_REVEAL; trigger vm.studioResult, studio is v4 |
| **C10** | First Cloud Connection | 2200 | `I` | V4EventCinematics CLOUD_CONNECT; trigger: cloud mode + provider model list |
| **C11** | Voice Interface Activation | 2000 | `I` | V4EventCinematics VOICE_ACTIVATION; trigger: first dictation |
| **C12** | Accent Colour Wave | 2400 | `I` | V4Shell observes settings.accent and fires V4CineEvent.ACCENT_WAVE after the palette write |
| **C13** | AMOLED Mode Activation | 2600 | `I` | V4EventCinematics AMOLED_LOCK; trigger: theme becomes AMOLED Pure Black |
| **C14** | Architectural Workspace Intro | 2800 | `I` | V4EventCinematics WORKSPACE_INTRO; trigger: first workspace visit |
| **C15** | Prompt Inspector X-Ray Unfold | 2200 | `I` | V4EventCinematics INSPECTOR_UNFOLD; trigger: first prompt-inspector visit |
| **C16** | Vision Projector Pairing | 2000 | `I` | VISION_PAIR; trigger image attachment + linked projector, hub is v4 |
| **C17** | Vulkan-to-CPU Graceful Fallback | 2200 | `I` | V4EventCinematics FALLBACK; trigger: loaded backend GPU -> CPU transition |
| **C18** | Lorebook & Character World-Lock | 2000 | `I` | V4EventCinematics LORE_LOCK; trigger: an active lorebook is set |
| **C19** | Diagnostics Trace Redact & Seal | 2200 | `I` | V4EventCinematics DIAGNOSTICS_SEAL; trigger: successful redacted export |
| **C20** | Safe-Mode Crash Recovery | 1800 | `I` | V4EventCinematics SAFE_MODE; trigger: Vulkan crash notice |

## BK01–BK05 immersive lorebook

| ID | Motion | Spec ms | Status | Implementation / blocker |
| :--- | :--- | ---: | :--- | :--- |
| **BK01** | Cover open | 420 | `I` | lorebook cover rotationY, V4LorebookScreen.kt |
| **BK02** | Gesture page turn | 360 | `P` | flap fold + settle on tap/button; drag scrubbing not wired yet |
| **BK03** | Chapter cascade | 520 | `I` | `V4LorebookScreen:111` · one clock for the cascade: three page layers fold 70ms apart (V4LorebookScreen turnTo), so a TOC jump overlaps instead of serialising |
| **BK04** | Bookmark & page assembly | 320 | `I` | `V4LorebookScreen:361` · bookmark ribbon drops under a spring (dampingRatio 0.55) from the top edge; reduced motion presents it flat |
| **BK05** | Book close | 340 | `I` | reverse cover fold before returning to shelf |

## IC01 — icon suite (consumer showcase removed)

`I` (`R` for consumer showcase route) — all 26 catalogue vectors plus extended actions and
`ModelControl` (`ic_model_control`) exist as native `ImageVector`s in `ui/v4/V4Icons.kt`
(including the upgraded 8-tooth geometric `Settings` gear) and are used at production call
sites (chat header, composer, drawer, workspace grid, cloud, diagnostics, lorebook, tools).
The consumer-facing showcase route (`V4Route.ICONS`, `V4IconsScreen`, `ToolsHub` `ICON LIBRARY`
row, and `V4WorkspaceScreen.onOpenIcons`) was removed per the v4 UI/UX repair pass.

## R01 / R02 — reserved

`RESERVED FUTURE`. No RetroGrid interface, no hidden switch and no theme value
is reachable in this build. `V4Palette` is resolved from one theme preference,
so a future third design can be added without touching application state.

## Verification evidence

Three levels are kept separate on purpose: source, CI and device.

**Source level (this pass).** All 150 A rows, 20 C rows, 5 BK rows and IC01 exist
in source; the 28 rows this pass moved from `N`/`P` carry an exact
`file:line` anchor above. A full-row check found seven rows (A116, A118, A120,
A122, A124, A128, A129) whose note cited a `V4CloudScreen.kt` that does not
exist; each was re-read against the real owner (`V4Components.kt`,
`V4AppearanceScreen.kt`, `V4Screens.kt`) and the reference corrected. The check
also confirmed every referenced Kotlin file resolves in the tree.

**CI level.** GitHub Actions is the compiler. The 7ea9c60 build failed on
`V4ModelHubScreen.kt` unresolved `width`, `animateFloat`, `Offset`, `Size`;
476319c restores those imports and is the commit under verification. See
`HANDOFF.md` for the run link, the two-flavour compile, both unit-test tasks,
lint, detekt and the APK artifact. CI success is compilation and test evidence,
not runtime evidence.

**Device level.** None. No physical Android device is attached to this
environment, so no entry claims runtime behaviour, GPU behaviour, thermal
behaviour or real inference output. `I` means "implemented and compile-verified",
never "verified on hardware".

## Verification status (v4 UI/UX repair pass)

The repair pass after `db8e718` is source-verified and gated on GitHub Actions CI for this
commit (`:app:compileOfflineDebugKotlin`, `:app:compileStandardDebugKotlin`,
`:app:testOfflineDebugUnitTest`, `:app:testStandardDebugUnitTest`, Detekt, Android Lint,
CodeQL Advanced, and Qodana). Baseline size inventory from `Build Android APK` run
`47133906105` (artifact `15737917783`, `app-debug-apk.zip` `105,048,286` B): uncompressed
`app-offline-debug.apk` is `100,564,007` B (`95.9` MiB) and `app-standard-debug.apk` is
`101,072,964` B (`96.4` MiB); `jniLibs.useLegacyPackaging = true` in `app/build.gradle.kts`
extracts native arm64 engine libraries alongside the installed APK and dexopt artifacts,
accounting for ~178 MB total installed footprint while bundled UI fonts (`470,864` B),
`assets/models.json` (`34,382` B), and adaptive launcher XMLs (`1,425` B) are under 0.5 MB.
Physical Realme P3 Ultra (RMX5030, Android 16) IME, UI, and launcher verification remains
pending owner testing.
