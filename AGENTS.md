# LittleBit Chat — agent contract

Android app (Kotlin, Compose, JNI native engines) for local GGUF chat. Two flavors:
`offline` (zero network) and `standard`. Skills live in `.agents/skills/`; read the
routed one before touching its area, one skill at a time.

## 1. Four behavioral rules (Karpathy)

1. **Think before coding.** State assumptions. If two readings exist, name both and
   pick one out loud. If blocked or ambiguous, stop and ask — do not guess silently.
2. **Simplicity first.** Minimum code that solves the request. No speculative
   abstraction, no unrequested configurability, no handling for impossible states.
   If 200 lines could be 50, rewrite it.
3. **Surgical changes.** Touch only what the task needs. Match existing style. Do not
   refactor or "improve" adjacent code. Remove only orphans your own change created.
   Every changed line must trace to the request.
4. **Goal-driven execution.** Turn the task into a checkable result and verify it.
   Build gate = CI; static gate = read/grep the real files; flavor gate = both source
   sets. Report what you actually verified — never claim a run you did not make.

## 2. Hard repository rules

- **No local Android builds.** Never install or invoke a JDK, SDK, NDK, CMake or the
  Gradle wrapper, and never run `./gradlew`. Verify Kotlin/C++ statically and let
  `.github/workflows/build-android-apk.yml` be the compiler.
- **No new Gradle dependencies.** Use what `android-app/app/build.gradle.kts` already
  has plus platform APIs.
- **Never edit** `third_party/`, `scripts/apply-patches.sh`, or
  `.github/workflows/build-android-apk.yml`. Never hand-edit the submodule; keep
  `llama.cpp` at `6aee508` with both patches applying idempotently.
- **Never push `v*` tags**, never force-push, never rewrite published history.
- **Flavors:** `offline` has no `INTERNET`, no `ACCESS_NETWORK_STATE`, no networking
  code and no cloud UI; networking lives only under `src/standard/`. `CloudFactory`
  and `Search` keep identical signatures in both sets; shared code compiles in both.
- **Secrets:** never log, copy or commit API keys, keystores, `local.properties` or
  `.env*`. Use the `AndroidKeyStore` helper in `src/standard`; never
  `EncryptedSharedPreferences`.
- **SAF:** open documents via `contentResolver.openInputStream(uri)` or a
  `ParcelFileDescriptor`; never open `/proc/self/fd/<N>` by path from Kotlin.
- **Skill folders are Markdown only:** no scripts, no `.git`, and no folders beyond
  the seven routed below.

## 3. 2-Strike anti-loop rule

If the same command, check or CI job fails the same way twice, STOP. No third attempt,
no "try something else and see". Report the exact command, the exact error lines and
both attempts, then ask. Never run `sleep`/poll loops waiting for CI; audit untouched
code instead or end the turn.

## 4. Skill routing

| When the task is | Read |
| --- | --- |
| Kotlin, Compose, ViewModel/Flow, edge-to-edge, JVM tests | `.agents/skills/kotlin-android-mastery/SKILL.md` |
| `cpp/`, JNI, CMake, ggml, llama/sd engines, `.so`, ABI alignment | `.agents/skills/cpp-jni-systems/SKILL.md` |
| Python scripts, repo automation, JSON/file tooling | `.agents/skills/python-tooling/SKILL.md` |
| Any screen, theme, colour, chip, motion, Canvas drawing | `.agents/skills/ui-ux-craft-obsidian/SKILL.md` |
| Scoping a release, sequencing work, ship decisions | `.agents/skills/ceo-product-orchestrator/SKILL.md` |
| Reviewing a diff, CI red, CodeRabbit, flavor parity | `.agents/skills/code-review-and-shipping/SKILL.md` |
| Adding or editing a skill | `.agents/skills/skill-hygiene-audit/SKILL.md` |

If a skill ever disagrees with this file, this file wins and the skill is wrong.
