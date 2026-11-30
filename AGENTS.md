LittleBit Chat — Agent Contract (v2.0 Strict Execution)
Android application (Kotlin, Jetpack Compose, Material 3, JNI/C++ native engines) for 100% local on-device GGUF chat and Stable Diffusion image generation.
Two build flavors exist:
offline: Strictly zero network (INTERNET and ACCESS_NETWORK_STATE forbidden, zero networking code, zero cloud UI).
standard: Full local capabilities plus optional online model downloads and cloud integrations isolated strictly under src/standard/.
Skills live in .agents/skills/. Read the routed skill before modifying files in its domain (one skill at a time).
 * Four Behavioral Rules (Karpathy Engineering Standard)
 * Think before coding. Read the real target files first. State assumptions explicitly. If two interpretations exist, name both and declare which one you are taking. If genuinely blocked or ambiguous, stop and ask—never guess silently.
 * Simplicity first. Write the minimum clean code that solves the exact root cause. No speculative abstractions, no unrequested configurability, no dead wrappers. If 200 lines can be 50 clear lines, write 50.
 * Surgical changes. Touch only files required by the assigned tasks. Match surrounding Kotlin/Compose/C++ style. Do not refactor unrelated code. Clean up only unused imports or orphans introduced by your own diff. Every changed line must trace directly to an assigned task ID.
 * Goal-driven execution. Convert every task into a verifiable acceptance check. Build gate = GitHub Actions CI; static gate = reading/grepping real files and verifying JNI/Kotlin parity, brace balance, imports, and flavor manifests; flavor gate = both offline and standard source sets. Report ONLY checks you actually executed—never claim a build or test run you did not perform.
 * Mandatory Task Ledger & Zero-Skip Enforcement (CRITICAL)
   All active engineering work is tracked in 5 mandatory folders under docs/tasks/:
 * docs/tasks/01-stability-and-ram/TASKS.md
 * docs/tasks/02-context-and-infinite-chat/TASKS.md
 * docs/tasks/03-image-studio-and-taesd/TASKS.md
 * docs/tasks/04-flagship-features/TASKS.md
 * docs/tasks/05-ui-ux-polish/TASKS.md
   STRICT ZERO-SKIP & ZERO-SLEEP RULES (SEVERE PENALTY FOR VIOLATION)
   Breaking ANY rule below is a critical contract breach that causes immediate, automatic rejection of the entire PR and invalidation of the session:
 * ZERO SILENT SKIPPING: You MUST complete EVERY task ID assigned to you in the prompt. Quietly dropping a difficult task, leaving a "Coming Soon" stub, shipping a no-op placeholder, or claiming completion without implementing the real logic is strictly forbidden.
 * MANDATORY file:line PROOF ON EVERY [x]: You may ONLY change [ ] to [x] in a TASKS.md file AFTER writing the actual code and appending the exact file:line proof and verification note directly under that task.
 * MANDATORY [NOT DONE] DISCLOSURE: If a task is genuinely impossible under Hard Repository Rules (for example, it strictly requires a forbidden external Gradle dependency or a missing native binary), you MUST explicitly mark it [NOT DONE] in TASKS.md and write the exact technical blocker, file paths inspected, and why it cannot be completed. Leaving a task silently skipped or pretending it is done is a severe violation.
 * ZERO POLLING / CONTINUOUS WORK (30s WORKFLOW SLEEP & ERROR LOG ACCESS):
   NEVER execute timeout, wait, or gh run watch loops—except you may use a 30-second sleep during a GitHub Actions workflow run.
   You may access and inspect the workflow error log; if you cannot access the error log because of missing permissions, report the permission restriction explicitly instead of guessing.
   Work continuously without pausing through every assigned task in sequence.
   Update all relevant TASKS.md checkboxes with file:line proof BEFORE committing.
   Run the complete Static Gate once across all changed files.
   Make ONE clean, atomic commit containing all completed tasks + updated TASKS.md files, push to trigger the GitHub Actions workflow, open/update the PR, print the final ledger summary, and STOP IMMEDIATELY.
   Never push multiple fragmented commits that trigger redundant CI runs.
 * Hard Repository Rules (Non-Negotiable)
   No local Android builds: Never install or invoke a JDK, Android SDK, NDK, CMake, or the Gradle wrapper (./gradlew). Verify Kotlin, XML, and C++ statically and let .github/workflows/build-android-apk.yml act as the compiler.
   No new Gradle dependencies: Use only dependencies already declared in android-app/app/build.gradle.kts plus standard Android/JVM platform APIs.
   Protected paths: Never edit third_party/, scripts/apply-patches.sh, or .github/workflows/build-android-apk.yml unless the user gives an explicit one-time override for a CI-only PR. Never hand-edit the submodule; keep llama.cpp pinned at 6aee508 with both patches applying idempotently.
   Git history safety: Never push v* tags, never force-push, and never rewrite published history.
   Dual-flavor parity: offline MUST have zero INTERNET permission, zero ACCESS_NETWORK_STATE permission, zero networking imports/code, and zero cloud UI. All networking lives strictly under src/standard/. CloudFactory and Search MUST maintain identical public signatures across both flavors so shared code compiles cleanly in both.
   Secrets & storage: Never log, copy, or commit API keys, keystores, local.properties, or .env*. Use the AndroidKeyStore helper under src/standard/; never use EncryptedSharedPreferences.
   SAF discipline: Open user documents strictly via contentResolver.openInputStream(uri) or a ParcelFileDescriptor. Never open /proc/self/fd/<N> by string path from Kotlin.
   Skill folders: Markdown only—no scripts, no .git, and no folders beyond the seven routed below.
 * 2-Strike Anti-Loop Rule
   If the exact same command, static check, or CI job fails in the same way twice, STOP blind retries immediately. Do not repeat the same approach or hand back control without solving it—diagnose and fix the root cause:
 * Inspect the exact command or CI job name and both failure logs/error lines,
 * Identify why the change between Strike 1 and Strike 2 did not resolve the underlying issue,
 * Implement a targeted root-cause fix and verify it before moving on.
 * Mandatory Static Gate (Run Before Every Push)
   Before pushing any commit, verify and report all of the following:
 * Imports & references: Every edited Kotlin file has all required Compose/Android/Kotlin imports and zero unresolved symbols.
 * JNI parity (if JNI touched): Exact 1-to-1 name and signature match between LlamaJni.kt <-> llama_jni.cpp and SdJni.kt <-> sd_jni.cpp.
 * Syntax & formatting: Balanced braces/parentheses across all edited files and git diff --check clean.
 * Offline flavor integrity: src/offline/AndroidManifest.xml and shared manifest contain zero INTERNET or ACCESS_NETWORK_STATE permissions; zero java.net.* / okhttp / network imports in shared or offline source sets.
 * Protected-path & dependency check: git status confirms zero unauthorized edits to third_party/, scripts/apply-patches.sh, .github/workflows/, or build.gradle.kts dependencies.
 * Task ledger sync: Every assigned task ID is updated in docs/tasks//TASKS.md as either [x] (with file:line proof) or [NOT DONE] (with exact blocker).
 * Skill Routing
 * When the task involves Read first
   Kotlin, Compose, ViewModel/Flow, edge-to-edge, JVM tests .agents/skills/kotlin-android-mastery/SKILL.md
   cpp/, JNI, CMake, ggml, llama/sd engines, .so, ABI alignment .agents/skills/cpp-jni-systems/SKILL.md
   Python scripts, repo automation, JSON/file tooling .agents/skills/python-tooling/SKILL.md
   Any screen, theme, colour, chip, motion, Canvas drawing .agents/skills/ui-ux-craft-obsidian/SKILL.md
   Scoping a release, sequencing work, ship decisions .agents/skills/ceo-product-orchestrator/SKILL.md
   Reviewing a diff, CI red, CodeRabbit, flavor parity .agents/skills/code-review-and-shipping/SKILL.md
   Adding or editing a skill .agents/skills/skill-hygiene-audit/SKILL.md
   Precedence: If any skill disagrees with AGENTS.md, AGENTS.md always wins.
   
