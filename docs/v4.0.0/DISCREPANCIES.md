# Design reference discrepancy log

| # | Reference conflict | Resolution |
| :--- | :--- | :--- |
| 1 | Interactive UI prototype uses `border-radius: 4px` on chips but `999px` pills in the v3 app | v4 follows the master design system: 4 dp controls, 8 dp sheets, 0 dp tracks |
| 2 | Prototype startup shows `2 READY` models and a RAM figure that does not exist before a scan | v4 launch screen shows the real flavour and edition only; no invented counts |
| 3 | Prototype cloud “VERIFY TLS” always returns `200 OK · 142 ms` | v4 shows the provider's returned model count or a failure; no latency claim |
| 4 | Prototype Image Studio loads remote `googleusercontent` artwork | not migrated; C09 must use real generated artwork, and no remote asset may be required |
| 5 | Prototype RMS bars animate with `Math.random()` | v4 draws only measured input: the platform recogniser's real RMS (`vm.asr.rms`) in the composer and the controls tab, and the A108 idle rule when the armed recogniser reports neither partial text nor amplitude |
| 6 | Motion Lab simulates `imePadding`, haptics, sensors and JNI telemetry in JS | native implementation only; `A149/A150` are marked blocked until sensors are wired |
| 7 | Master doc says `display-lg 40sp`; mobile prototype uses 28sp | `V4Type` ships both and the shell uses the mobile step |
| 8 | `A107` requires 5 bars from real RMS; `C11` expands an acoustic reticle | bars are driven by the platform recogniser's measured RMS, or its idle rule when no amplitude is published; no placeholder waveform is generated |
| 9 | Prototype nav has 5 fixed tabs but the doc lists 11 screens | 5 tabs plus a drawer and a tools hub; every view is reachable |
| 10 | Prototype lorebook token counts are hardcoded per page | v4 labels character-based estimates explicitly and leaves the real budget to `PromptAssembler` |
| 11 | Master doc: A141 is a 180 ms shift, C01/C02 are 5 s and “must never compete” | the shell routes the toggle through the cinematic owner; an instant cut is used when cinematics are disabled/shortened to 0 |
| 12 | Motion Lab `C01` sample applies a gradient overlay over static UI | v4 animates geometry from the touch origin and never uses a full-screen colour wash |
