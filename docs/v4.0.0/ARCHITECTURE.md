# v4 presentation / execution separation

## Layers and owners

| Layer | Owner in this revision | Must never own |
| :--- | :--- | :--- |
| Presentation / motion | `ui/theme/*`, `ui/v4/*` (V4Motion, V4Cinematics, V4Components, screens) | engine lifetime, operation completion, native cancellation |
| Application state | `ui/ChatViewModel.kt` (unchanged owner), `ui/ChatUiState.kt` | per-frame rendering, blocking native calls |
| Execution | `engine/*`, `studio/*`, `InferenceForegroundService` (unchanged) | animation clocks, animation completion gates |

`MainActivity` keeps exactly one `ChatViewModel` instance for the activity and
hands it to `V4App`. Theme, route, drawer and cinematic state live above the
screens but below the ViewModel, so none of them can recreate an engine session,
a download, a recording or an active generation.

## Motion clock independence

- Decorative loops use `rememberV4Sweep`, an `Animatable` loop inside a
  `LaunchedEffect` on Compose's frame clock. It starts and stops with a boolean
  derived from *observed* state, and it never reports progress.
- Determinate bars only render a `Float` that came from a real measurement
  (`loadProgress`, byte counts, step counters). An unknown measurement is
  `null`, which renders an indeterminate acknowledgement, never an invented
  percentage.
- Terminal states come from the ViewModel: `Cancelling` is shown while
  `vm.isStopping`; the error module shows `chatError` as reported; the cloud
  screen shows the model count the provider returned, not a fixed success.
- Nothing in the v4 layer calls `send`, `load`, `stop` or `cancel` from an
  effect, a composition or an animation completion. Every dispatch originates
  from a user gesture.

## Theme transition

`CinematicThemeController` is the single owner of a theme change. A new request
cancels the previous job; the target theme commits at the choreography keyframe
(C01 52 %, C02 45 %) or immediately on skip, Back, a disabled cinematic or
reduced motion. The overlay is drawn over already-correct content and holds
callbacks only for its lifetime.

## Motion policy

`V4MotionPolicy` is pure Kotlin and unit-tested. It combines the persisted
quality (Full / Balanced / Performance / Reduced), the cinematic mode
(Full / Shortened ~35 % / Disabled), the OS animator scale, power-saver and
thermal pressure. The saved preference is never mutated by device pressure.
