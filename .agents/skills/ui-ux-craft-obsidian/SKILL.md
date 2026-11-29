---
name: ui-ux-craft-obsidian
description: Obsidian-Amber design system, anti-slop polish and Material 3 Expressive motion for LittleBit Chat, covering any Compose screen, theme, colour role, chip or badge, empty state, settings row, bottom sheet, onboarding, Canvas drawing, animation or reduced-motion work.
---

# UI/UX craft — Obsidian-Amber

Dark-first, warm-lit, editorial. Calm surfaces, one amber accent doing real work, motion
only where it answers a question the user already asked. References: Claude's warmth and
restraint, Kimi's ambient orb, Gemini's streaming chat and pill composer, Freebuff's clean
sub-page controls — plus the local-LLM crowd's demand that the model feel fast and honest.

## 1. Tokens (dark, default)

| Role | Value | Use |
| --- | --- | --- |
| Canvas | `#0B0C10` | app background; AMOLED option `#000000` |
| Elevated surface | `#14161D` | cards, sheets, dialogs |
| Interactive pill | `#1B1E28` | composer, chips, floating surfaces |
| Hairline | `White @ 0.06f`, 1.dp | card outline instead of shadow |
| Pill top highlight | `White @ 0.08f`, 1.dp | inner edge on interactive pills |
| Brand primary | `#F59E0B` | the amber accent |
| Luminous glow | `#FBBF24` | active row, streaming caret, focus ring |
| On-accent | `#111216` | text/icons on amber |
| Text primary / secondary / muted | `#F3F4F6` / `#9CA3AF` / `#6B7280` | body / labels / hints |
| Success / Warning / Error | `#34D399` / `#FBBF24` / `#F87171` | saved / RAM,thermal / failure |

Light: canvas `#FAF9F6`, cards `#FFFFFF` with `#E7E5E4` hairline, pills `#F3F1EC`, accent
`#D97706`. Never a pure-white canvas. Alternate swatches (Emerald, Indigo, Violet, Rose)
must re-tint accent, glow and active row **together**.

**Semantic roles only.** No hex literal outside `theme/`. Accessibility: 4.5:1 minimum,
every icon has a content description, colour never carries meaning alone.

## 2. Layout and type

- 16.dp screen gutters, 12.dp gap between cards, 20.dp card radius, 26.dp composer pill.
- 48.dp minimum touch target on every clickable element, no exceptions.
- Body 15.sp / 23.sp line height; reasoning text one step smaller and muted.
- Generous whitespace beats density: a busy screen loses a surface, not a shade.

## 3. Component polish (no clipped pills, ever)

- Chips, badges and segmented controls: `maxLines = 1`, `overflow = Ellipsis`, concise
  labels. A chip that wraps or clips is a bug, not a style choice.
- Permission and privacy badges map raw `android.permission.*` names to short human
  labels — never render the raw string.
- No unstyled clickable text inside cards or rows: use tonal pill buttons or a proper
  `DropdownMenu` overflow.
- Empty states: one calm visual anchor plus one clear next action.
- Consistent elevation rhythm: layered cards share corners, 1.dp hairline, 12.dp spacing,
  no drop-shadow clutter.
- Every screen has real states: loading, empty, error, and the recovered state — not just
  the happy path.

## 4. Anti-slop checklist

Reject these defaults unless the brief explicitly asks for them: identical rounded cards
for every content type; a gradient wash as decoration; all-caps tracked eyebrow labels
above every heading; one-word italic/bold accent inside a headline; numbered `01 / 02`
markers when the content is not a sequence; a soft grey shadow on everything; emoji as
icons; filler copy ("Seamlessly unlock…").

Before shipping ask: *which single element is the memorable one?* Spend boldness there and
keep the rest quiet. Cut one accessory.

## 5. Motion

Material 3 Expressive curves: emphasized easing `CubicBezierEasing(0.2f, 0f, 0f, 1f)` with
120–400 ms, spring for physical interactions. One authored motion moment per screen; no
bounce past 1.0; never `scale(0)` — grow lines and bars from zero.

Animate: cold-start mark, composer collapse on send, the first-token caret, swipe
cross-fade (120–180 ms), active-row glow, bottom-sheet rise (240 ms) with scrim, forward
sub-page push with parallax, error slide+fade (160 ms).

Do **not** animate: list scrolling, message text while streaming, skeletons or spinners for
content already on screen, the History drawer's contents (animate the drawer), the token
counter, or anything that re-renders per token. Never delay first text by more than ~80 ms.

**Zero per-token jitter.** Streaming must append text without re-layout shake; keep
completed markdown blocks memoized and do not re-measure the whole message per token.

**Reduced motion is mandatory.** Read the system animator duration scale (and
`Settings.reduceMotion`); when it is 0 or reduced, every transition becomes an instant
state change. Check `ValueAnimator.areAnimatorsEnabled()` before starting one, and never
animate from a `LaunchedEffect` that ignores the setting.

## 6. Canvas and custom drawing

- Clip all drawing to the composable bounds (`clipPath`/`clipRect` inside
  `drawWithCache`) so glow and arc overshoot never bleed into neighbours.
- Never set `shadowElevation` on a Canvas-drawn pill; fake depth with the hairline and the
  top highlight.
- Cache `Path`, `Paint`, `Brush` in `drawWithCache`; `Path.rewind()` in hot loops.
- No blur radius above ~14.dp; heavy blur on a low-end Mali GPU is jank.

## 7. Non-negotiables

- Zero new Gradle dependencies: Compose Canvas, `Animatable`, `AnimatedContent`,
  `rememberInfiniteTransition`, Material 3 only.
- `offline` stays free of `INTERNET`/`ACCESS_NETWORK_STATE`; no visual feature may
  reintroduce either.
- Every new shared visual API compiles in both flavors.
