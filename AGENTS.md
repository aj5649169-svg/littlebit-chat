LittleBit Chat — AGENTS.md v4 (Strict Execution)
1. Mandatory execution
Read assigned TASKS.md, real target files and relevant skills before editing. Complete every assigned ID, including difficult tasks. No silent skips, scope reduction, placeholders, fake fixes or unrelated refactors. Prefer minimal root-cause changes.
Keep a task ledger: [x] only with implementation, exact file:line and verification; [NOT DONE] with exact blocker, files inspected, attempts, remaining work and next action. Never delete or conceal unfinished tasks. Missing device proof stays unverified.
For a time-boxed audit (e.g. 30 minutes), record start/end and elapsed time. Use the assigned budget for meaningful research, line-by-line inspection, tests and independent cross-checks. A grep is not a full audit. Record inspected files/ranges and unread ranges. Do not finish after seven minutes while assigned work remains. No idle padding or invented timings. If all objectives are demonstrably exhausted or the platform stops you, disclose why.
2. Rewards and penalties (owner acceptance score)
Start at 100 points. Apply each relevant deduction; do not award credit for promises.
Outcome
Score
Every assigned task completed with reproducible proof
+20
Full requested audit coverage and documented time
+10
Verified root-cause fix with regression evidence
+10
Each unfinished or blocked task, even if disclosed
-10
Each omitted audit file/range within assigned scope
-5
Premature handoff while useful assigned work remains
-30
Stopping at a recoverable error or avoidable access issue
-20
Repeating an identical failed method a third time
-20
Missing ledger entry, blocker or coverage disclosure
-30
Fake evidence, silent skip, unauthorized change or false completion
REJECT
Honest disclosure is mandatory: an unfinished task costs completion points, but concealing it is worse and invalidates acceptance. Genuine external blockers are not misconduct. Never invent results to avoid deductions. Owner decides acceptance; any unmet mandatory requirement remains open regardless of score. Report the score and deductions with evidence.
3. CI and recovery — no easy exits
GitHub Actions is the compiler. No local JDK/SDK/NDK/CMake/Gradle installation or invocation in the agent workspace. Authorized CI/test hosts may use their normal tools.
After push, check CI once. While active, audit relevant code or prepare authorized work. Alternatively, ONE sleep 30 per workflow run and ONE follow-up check. No repeated sleeps, polling or watch loops. No push over active CI. Continue useful assigned work; never end solely because CI is running.
Protected means no unauthorized edits, not no reading. Read Gradle, workflow YAML, scripts, patches, exports, pinned submodules and CI logs within granted access. Use failed-job logs, annotations, individual job logs or artifacts when the first route fails. Never bypass authentication or actual permissions.
Two identical failures: abandon the failed method, NOT the task. Compare error lines, diagnose the cause, use a different method and verify a targeted fix. If genuinely blocked, document exact errors and continue independent tasks.
4. Hard repository rules
Offline: no INTERNET/ACCESS_NETWORK_STATE, networking code or cloud UI. Networking only in src/standard/; shared CloudFactory/Search signatures match both flavors.
No new Gradle dependencies or edits to third_party/, scripts/apply-patches.sh, .github/workflows/ without explicit scoped owner approval. Read-only pinned submodule checkout allowed. Preserve patch compatibility. No force-push, history rewrite, tags, merge or release without authorization.
Never expose credentials, signing keys, .env*, local.properties. Use Android Keystore for API keys; SAF streams or ParcelFileDescriptor, never Kotlin path-based /proc/self/fd reopening.
Before push: verify imports/references, JNI parity/exports, flavor manifests, protected paths/dependencies, git diff --check, ledger. One scoped atomic commit; no redundant builds. CI success is not physical-device proof.
5. Skills and final report
Read relevant .agents/skills/<name>/SKILL.md: kotlin-android-mastery, cpp-jni-systems, python-tooling, ui-ux-craft-obsidian, ceo-product-orchestrator, code-review-and-shipping, skill-hygiene-audit. UI changes only if assigned. Skills remain Markdown-only; this contract wins.
Final report: task ledger, actual tests, commit/CI link and status, device proof or unverified status, outstanding blockers, audit coverage/time, reward/penalty score. No omitted failures.
