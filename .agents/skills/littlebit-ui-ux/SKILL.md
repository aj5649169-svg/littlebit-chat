---
name: littlebit-ui-ux
description: >-
  The LittleBit Chat Obsidian-Amber design system and local-LLM UX standards, with the
  animation matrix that says where to animate and where not to. Use for any Compose,
  Material 3, motion, theming or screen-layout work in this repository — especially the
  v1.4.0 flagship UI pass.
---

# LittleBit Chat — Obsidian-Amber Design System

Dark-first, warm-lit, editorial. The app should feel like a candle in a dark room:
calm surfaces, one amber accent doing real work, and motion that only appears where it
answers a question the user is already asking.

Reference points: Claude's calm warmth and editorial restraint, Kimi's living ambient
orb and crisp top model switcher, Gemini's effortless streaming chat and pill
composer, Freebuff's clean sub-page power controls, and the Reddit local-LLM crowd's
non-negotiable: the model should feel fast, honest, and never in the way.

## 1. Colour

### Dark (default)

| Role | Value | Use |
| --- | --- | --- |
| Canvas | `#0B0C10` | app background; AMOLED option `#000000` |
| Elevated card / sheet | `#14161D` | cards, sheets, dialogs |
| Hairline border | `Color.White.copy(alpha = 0.06f)` | 1.dp card outline, replaces shadows |
| Interactive pill / chip | `#1B1E28` | composer, chips, floating surfaces |
| Pill top highlight | `Color.White.copy(alpha = 0.08f)` | 1.dp inner edge on interactive pills |
| **Brand primary** | `#F59E0B` | warm luminous amber — the default first impression |
| **Luminous glow** | `#FBBF24` | active row highlight, streaming caret, focus ring |
| On-accent | `#111216` | text/icons on amber |
| Text primary | `#F3F4F6` | body, headings |
| Text secondary | `#9CA3AF` | labels, metadata |
| Text muted | `#6B7280` | timestamps, hints |
| Success | `#34D399` | saved, loaded |
| Warning | `#FBBF24` | RAM, thermal |
| Error | `#F87171` | failures, destructive |

### Light

Canvas `#FAF9F6`, cards `#FFFFFF` with a 1.dp `#E7E5E4` hairline, pills `#F3F1EC`,
accent deep amber `#D97706`. Never a pure-white canvas.

### Accent swatches

Amber is the default. Emerald, Indigo, Violet and Rose stay available as swatches and
re-tint the logo, glow and active-row highlight together — never one without the other.

## 2. Layout and typography

- 16.dp horizontal screen padding; 12.dp vertical gap between cards.
- Card radius 20.dp; floating pill composer radius 26.dp.
- Minimum touch target 48.dp on every clickable element, always.
- Body 15.sp with 23.sp line height. Reasoning/thinking text one step smaller and muted.
- Generous whitespace beats density: if a screen feels busy, remove a surface, not a
  shade.
- Retire harsh neon mint-green as a default anywhere it appears.

### Visual Craft & Component Polish Standards

- **Single-line button safety:** Pill buttons, segmented controls, and action chips must never split words mid-token (`maxLines = 1`, `softWrap = false` where supported or `overflow = TextOverflow.Ellipsis` with concise labels).
- **Strict touch targets & gutters:** Enforce `>= 48.dp` minimum touch target (`minimumInteractiveComponentSize()` or `heightIn(min = 48.dp)`) on every clickable element and `16.dp` horizontal screen gutters across all 8 screens.
- **Zero raw unstyled text links:** Never drop unstyled clickable text links inside cards or rows; use tonal pill buttons (`#1B1E28` / `surfaceVariant` with hairline top highlight) or clean `...` overflow menus (`DropdownMenu`).
- **Calm empty states & readable chips:** Every empty state pairs a calm, centered visual anchor with one clear next action; privacy/permission badges map raw Android `android.permission.*` names to concise human-readable chips with single-line ellipsis (never raw wrapping strings).
- **Consistent elevation & border rhythm:** Layered cards (`#14161D` dark / `#FFFFFF` warm light) share `20.dp` corners (or `16.dp` compact rows), `1.dp` hairline borders (`0.06f` white in dark, `#E7E5E4` in light), and `12.dp` vertical spacing without drop-shadow clutter.

## 3. Motion — where TO animate

| Moment | Motion |
| --- | --- |
| Cold start | Pure-Compose opening mark: the emblem draws itself, the amber glow blooms, then the chat surface settles. No video, no Lottie, no external assets. |
| Sending a message | Composer pill collapses; the turn lifts into the list with a short, softened arc. |
| First token arriving | A 1.dp amber caret, then accelerating reveal of the first ~60 characters. |
| Streaming body | Text appears token-clean, no per-token shake, no page reflow. |
| Swipes `< 1 / 3 >` | A 120–180 ms cross-fade between the two replies. |
| Active chat row | A subtle amber-left-edge glow that stays put while its reply streams. |
| Model switcher sheet | Bottom sheet with 240 ms rise and a scrim; the current model marked with the glow. |
| Settings sub-page | Forward push with parallax depth, back with the same. |
| Arriving / dismissing errors | A 160 ms slide and fade, never a modal dialog. |

## 4. Motion — where NOT to animate

- Never animate a list scroll, or the message text itself while it streams.
- No shimmer skeletons, no spinners for content already on screen.
- No entrance animation for the History drawer contents; animate the drawer only.
- No animation on the token counter, or anything that re-renders every token.
- No animation that delays first text by more than ~80 ms.
- Respect `Settings.reduceMotion` and the system animator duration scale: when motion
  is reduced, every amber transition becomes an instant state change.

## 5. Screen contract

Every screen reads `ChatUiState` and dispatches `ChatAction`. No composable touches
`ChatViewModel` fields directly, and no screen owns its own copy of model/lore/summary
state.

| Screen | Required states |
| --- | --- |
| Chat | empty (orb + composer), streaming, stopped, cut-off, error, swipes, sources |
| History drawer | list, empty, search-hit, swipe-to-delete |
| Model Hub | staged, loading, loaded, GPU offloaded, RAM warning, unloaded |
| Settings | sub-page hub, each panel with 48.dp rows and real on/off states |
| Image Studio | idle, generating, progress, result, error, model missing |
| Assistants / Characters | list, import, link, editing, empty |
| Lorebooks | list, entry editor, matched-entries preview, import |
| Prompt inspector | assembled prompt, matched lore, hash, token estimate |

## 6. Non-negotiables

- Zero new Gradle dependencies: Compose Canvas, `Animatable`, `rememberInfiniteTransition`,
  `AnimatedContent` and the Material 3 APIs already in the build file.
- Offline flavor stays free of `INTERNET` and `ACCESS_NETWORK_STATE`; no visual feature
  may reintroduce either.
- Semantic theme roles only: no hard-coded colour literals outside `theme/`, so the
  amber accent and the AMOLED option both work.
- Accessibility: every icon gets a content description, every control a 48.dp target,
  and the amber accent never carries meaning alone.