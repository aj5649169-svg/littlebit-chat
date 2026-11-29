# LittleBit Chat — Crisp Obsidian-Amber

Canonical UI specification for LittleBit Chat v2. Reuse these tokens through
semantic Material roles (`MaterialTheme.colorScheme`, `CrispShapes`,
`MonoTelemetry`) instead of raw hex values outside `theme/`.

## Principles

Crisp precision over decoration: deep obsidian tonal surfaces, 1.dp hairlines,
zero muddy gradients, zero heavy shadows. Amber is reserved for focus, send,
and active navigation. Emerald communicates local readiness and acceleration.
Generous negative space, honest telemetry, and no clipped labels.

## Color

| Role | Value | Use |
| --- | --- | --- |
| `surface` | `#0B0C10` | Canvas |
| `surfaceElevated` | `#14161D` | Cards, sheets, composer |
| `surfacePill` | `#1B1E28` | Chips, circular controls |
| `outline` | `#262A36` | 1.dp structural hairline |
| `outlineSubtle` | `#1E222D` | Footer dividers inside cards |
| `primary` | `#F59E0B` | Focus, send, active accent |
| `onPrimary` | `#0B0C10` | Text/icons on amber |
| `primaryHighlight` | `#FBBF24` | Active row text, luminous accents |
| `primaryContainer` | `#2A1E08` | Selected chip/row fill |
| `onPrimaryContainer` | `#FBBF24` | Selected chip/row text |
| `onSurface` | `#F4F5F7` | Primary text |
| `onSurfaceMuted` | `#9499A6` | Secondary text |
| `success` | `#10B981` | Ready/active dot |
| `successContainer` | `#0B291E` | Success badge fill |
| `onSuccessContainer` | `#34D399` | Success badge text |
| `error` | `#DC2626` | Failure, destructive actions |

AMOLED mode keeps the same accents on `#000000`. The light theme keeps a warm
`#FAF9F6` canvas and an AA amber (`#B45309`), never pure white.

## Typography

Display and section headings use a geometric sans (Plus Jakarta Sans in Stitch;
`FontFamily.SansSerif` in the app because no font dependency is allowed).
Conversation body uses the platform sans. Code, quantization tags, and all
telemetry use monospace with `fontFeatureSettings = "tnum"`.

| Token | Size / line / tracking | Weight |
| --- | --- | --- |
| display-lg | 36 / 42 / -0.75 | 700 |
| display-lg-mobile | 28 / 34 / -0.5 | 700 |
| headline-lg | 22 / 28 / -0.4 | 600 |
| headline-md | 18 / 24 / -0.25 | 600 |
| title-md | 15 / 20 / -0.15 | 600 |
| title-sm | 14 / 20 / -0.1 | 600 |
| body-md | 14 / 22 / 0 | 400 |
| body-sm | 13 / 19 / 0 | 400 |
| label-lg | 13 / 18 / 0 | 500 |
| label-md | 12 / 16 / 0.1 | 500 |
| label-sm | 11 / 14 / 0.2 | 500 |
| mono-sm | 12 / 18 / 0 | 400 |
| mono-xs | 11 / 14 / 0 | 500 |

## Spacing and layout

`4 / 8 / 12 / 16 / 24.dp` grid, `16.dp` horizontal page margins, `12.dp`
between cards, `32.dp` between sections. Target a 390.dp phone column but keep
the `760.dp` centered reading column on tablets. Every clickable target is at
least `48.dp`; chips are single-line and never clipped.

## Shapes

| Token | Radius | Use |
| --- | --- | --- |
| badge | `8.dp` | Quantization, code blocks, compact badges |
| card | `12.dp` | Model cards, rows, RAM card |
| studio | `16.dp` | Studio canvases, dialogs, image previews |
| sheet | `24.dp` | Bottom sheets and large containers |
| pill | `9999px` | Buttons, chips, composer, status |

## Elevation

Tonal steps (`#0B0C10` → `#14161D` → `#1B1E28`) plus 1.dp hairlines. The floating
composer is an elevated pill at 95% opacity with a `#262A36` outline. No blur
blobs and no drop shadows.

## Motion

Respect `ANIMATOR_DURATION_SCALE` and the app's Reduce motion setting: when
either is zero/reduced, every transition is instant.

| Token | Duration | Easing |
| --- | --- | --- |
| state-change | 100 ms | ease-out |
| surface-enter | 220 ms | `CubicBezierEasing(0.2f, 0f, 0f, 1f)` |
| surface-exit | 150 ms | `CubicBezierEasing(0.3f, 0f, 1f, 1f)` |

Animate state changes that explain something (active row, drawer, sheet).
Never animate streaming text or per-token metrics.

## Surfaces

### Model Hub

36.dp circular drawer button (`surfacePill` + hairline), 18.sp SemiBold title,
Import pill. Device RAM Budget card: status dot + tier text, 8.dp rounded bar,
mono `tnum` readout. Filter chips: `3B–4B Fast`, `8B Heavy`, `Vision`. Model
cards: title + emerald active dot, mono telemetry, quant pill, 1.dp footer
divider, RAM-fit status and Load/Unload/Download pill.

### Drawer

Compact emblem, amber-outlined New chat pill, Search chats field. Workspace
above Chats: Model Hub, Image Studio, Characters & Notes, Lorebooks, collapsible
More tools (Prompt Inspector, Plugins & Tools). Chat history below, grouped
Today / Previous 7 days / Older, Show more, amber hairline active row. Settings
pinned at the footer. Never render unsaved draft chats as history.

### Chat

Drawer icon, centered model switcher pill, New chat. Frozen completed Markdown
blocks, collapsible Thinking chip, hairline code blocks with Copy, compact mono
telemetry row (`1.2s TTFT · 24.8 t/s · 3.1 GB RAM`), Jump-to-bottom pill, and a
floating elevated composer with `+`, tools, and an amber circular send button.

### Image Studio

12.dp cards with 1.dp hairlines. Model/TAESD cards show an emerald Ready badge.
The inpainting canvas is a 16.dp studio surface. Progress is monotonic across
GPU→CPU fallback, VAE decode reports tile progress honestly, and Cancel returns
to idle. Aspect-ratio chips scroll with horizontal padding and are never clipped.

## Content

Sentence case for labels and navigation; exact casing for model names,
quantizations, and backend names. Telemetry always uses tabular numerals and
monospace. No hype, no filler, no emoji icons.

## Do / Don't

- **Do** use hairlines and tonal steps for hierarchy.
- **Do** use mono `tnum` for every rate, TTFT, RAM, and percentage.
- **Do** keep every chip and model-switcher label single-line and unclipped.
- **Don't** add gradients, glow blobs, heavy shadows, or new font dependencies.
- **Don't** animate streaming text or anything that changes per token.
