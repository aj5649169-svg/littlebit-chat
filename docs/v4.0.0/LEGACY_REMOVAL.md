# Legacy UI / motion removal audit

## Removed or replaced in this revision

| Legacy | Replacement | State |
| :--- | :--- | :--- |
| Obsidian-Amber palette (`#F59E0B` amber, `#0B0C10` canvas, rounded pills) | v4 `V4Palette` (Constructivist Grid / Monolith Volt, AMOLED step) | removed from source; `ObsidianAmber` names now carry v4 values |
| Stitch geometry (`CrispShapes`: 8/12/16/24 dp, 999 dp pills) | 2/4/4/8/4 dp sharp slabs | replaced in `ui/theme/Theme.kt` |
| Ambler Material `Typography()` defaults | `V4Type` with bundled Syne / Space Grotesk / JetBrains Mono | replaced |
| `LaunchSplashOverlay` radial amber bloom + spring emblem | `LaunchAssemblyOverlay` (C03 + C04) | old file no longer referenced by `MainActivity` |
| `ModalNavigationDrawer` + `ModalDrawerSheet` root shell | `V4App` shell with a drawn drawer (A12) | replaced in `MainActivity` |
| `RootScaffold` / `DrawerContent` / `ChatHistoryRow` / `HistoryMenu` root navigation | `V4Shell.kt` routes, drawer, bottom navigation | old shell deleted from `MainActivity.kt` |
| `LaunchSplashOverlay` cold-start gate in the activity | launch overlay inside `V4App`, once per install | replaced |

## Retained, and why

| File | Classification | Reason |
| :--- | :--- | :--- |
| `ui/ChatViewModel.kt`, `ui/ChatUiState.kt` | application state, not presentation | single owner of engine/operation state; the contract forbids rewriting it for animation |
| `ui/components.kt`, `ui/LittleBitEmblem.kt`, `ui/LaunchSplashOverlay.kt`, `ui/MarkdownText.kt`, `ui/MarkdownParser.kt` | legacy visual, **unreachable** from the v4 shell | still compiled because v3 screens import them; deletion belongs to the phase-7 sweep once those screens are migrated |
| `ui/ChatScreen.kt` (1992 lines) | legacy visual, **unreachable** | replaced by `ui/v4/V4ChatScreen.kt`; still compiled |
| `ui/ModelHubScreen.kt`, `studio/ImageStudio.kt`, `ui/AssistantsScreen.kt`, `ui/PromptInspectorScreen.kt`, `ui/PluginsScreen.kt`, `ui/SettingsScreen.kt`, `ui/LorebooksScreen.kt` | legacy visual, **reachable** on their routes | functional coverage retained; their layouts are the largest remaining migration unit |
| `ui/LorebooksScreen.kt` | legacy visual, **unreachable** | replaced by `ui/v4/V4LorebookScreen.kt`; route now points at the v4 codex |

## Not yet removed (open)

- v3 screens listed above still render with v4 tokens and v4 geometry, but their
  internal motion (pill crossfades, sheet springs) is not the approved catalogue.
- `CrispMotion` remains as a compatibility façade; v4 code uses `V4Ease` only.
- No legacy file has been deleted in this revision, so a review diff stays
  readable. The removal is staged, not silently mixed: no v3 motion path is
  reachable for Chat, Workspace, Lorebooks, Diagnostics, Cloud, Appearance or the
  icon showcase.
