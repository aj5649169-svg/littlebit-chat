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
| `ui/components.kt`, `ui/LittleBitEmblem.kt`, `ui/LaunchSplashOverlay.kt`, `ui/MarkdownText.kt`, `ui/MarkdownParser.kt` | legacy visual, **unreachable** from the v4 shell | still compiled because `ui/SettingsScreen.kt` (the last v3 screen) imports some of them; deletion follows that migration. `MarkdownText`/`MarkdownParser` are also used by `V4ChatScreen` and stay as content renderers, not chrome |
| `ui/SettingsScreen.kt` | **migrated in place** | v4 header, section rules, chips, toggles, fields, sliders and accent stamps; every page and callback preserved. No v3 screen file remains |
| `ui/LorebooksScreen.kt` | legacy visual, **unreachable** | replaced by `ui/v4/V4LorebookScreen.kt`; no route or import remains, deletion in the next sweep with `components.kt` |

## Deleted in this revision

| File | Lines | Replaced by |
| :--- | ---: | :--- |
| `ui/ChatScreen.kt` | 1992 | `ui/v4/V4ChatScreen.kt` |
| `ui/ModelHubScreen.kt` | 1090 | `ui/v4/V4ModelHubScreen.kt` |
| `studio/ImageStudio.kt` | 880 | `ui/v4/V4StudioScreen.kt` |
| `ui/AssistantsScreen.kt` | 677 | `ui/v4/V4AssistantsScreen.kt` |
| `ui/PromptInspectorScreen.kt` | 468 | `ui/v4/V4InspectorScreen.kt` |
| `ui/PluginsScreen.kt` | 187 | `ui/v4/V4PluginsScreen.kt` |

Each was confirmed to have no route, import or top-level symbol reference outside
its own file (scripted audit over every `.kt` import and declaration before the
delete), so the removal is a source deletion rather than a behaviour change.

## Not yet removed (open)

- No reachable v3 presentation remains. `ui/SettingsScreen.kt` keeps its page
  bodies but now renders only v4 primitives; the 1,494-line file is the engine
  settings implementation, not a legacy screen.
- `CrispMotion` remains as a compatibility façade; v4 code uses `V4Ease` only.
- The six screens above were deleted whole; no v3 motion path is reachable for
  Chat, Model Hub, Image Studio, Characters, Prompt Inspector, Plugins,
  Workspace, Lorebooks, Diagnostics, Cloud, Appearance or the icon showcase.
