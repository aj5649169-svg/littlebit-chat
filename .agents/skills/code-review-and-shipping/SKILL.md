---
name: code-review-and-shipping
description: Triage, self-review and shipping discipline for LittleBit Chat. Use when a diff is ready for review, CI or CodeRabbit reports findings, a build job fails, flavor parity must be proven, or a commit/PR/merge needs a go or no-go decision.
---

# Code review and shipping

Review your own diff the way a strict senior reviewer would, before anyone else sees it.
Everything here is a single pass with a bounded output — never an open-ended hunt.

## 1. Root-cause triage (fast, one pass)

1. Read the **first** error, not the last. CI logs: find the first `e:`/`error:`/`FAILED`.
2. Classify: compile, signature/ABI, missing resource, behavior, or environment.
3. Map the error to the exact line in the diff. If it is not in the diff, say so and check
   whether the baseline was already broken.
4. Fix the cause, not the warning. Never silence with `@Suppress`, `!!`, `//noinspection`
   or an excluded test to get green.
5. **2-strike cap:** if the same failure survives two attempts, stop, quote the failing
   command and both error blocks, and ask. No third guess, no speculative refactor.

## 2. Two-axis self-review

Review the diff twice, separately — one axis must not mask the other.

**Standards axis** (repo rules): surgical scope, style match, no new dependency, no
`third_party/` or workflow edit, no secrets, offline flavor untouched by networking,
`AGENTS.md` honored, skill rules followed for the touched area.

**Spec axis**: does the diff do exactly what was asked — no missing part, no extra
"while I'm here" change? Quote the request line each finding relates to.

Report both, label each finding Critical / Major / Minor, and fix Critical and Major
before shipping.

## 3. CodeRabbit / review findings

- **Critical** (crash, security, data loss, ABI break): fix or explain why it is a false
  positive. Never leave unaddressed.
- **Major** (wrong behavior, leak, perf regression, accessibility): fix in this diff.
- **Minor** (naming, formatting, style): fix only if it is in code you already changed;
  otherwise reply that it is out of scope for this PR.
- Answer every finding on the thread it came from — one reply that says what changed, or
  why not. Do not resolve a thread you did not address.

## 4. Dual-flavor gate

Before shipping anything shared:

- `offline` manifest merged result has no `INTERNET` and no `ACCESS_NETWORK_STATE`.
- All networking code stays under `src/standard/`.
- `CloudFactory` and `Search` signatures are identical in both source sets.
- Both `testOfflineReleaseUnitTest` and `testStandardReleaseUnitTest` are expected to
  compile and pass — CI proves it; never claim it from a local run we cannot do.
- JNI/CMake changes: names, exports and patch idempotency checked statically.

## 5. Commit and PR hygiene

- One logical change per commit; message says **why** it changed, imperative subject.
- Stage only files the change touches — never `.jks`, `local.properties`, `.env*`,
  build output or `ci_log.txt`.
- Never push `v*` tags, never force-push, never rewrite history that is already pushed.
- Never edit `.github/workflows/build-android-apk.yml` to make a run pass.
- Wait for the active CI run to finish before pushing the next commit; do not cancel runs
  with a new push.

## 6. Go / no-go

Ship only with: symptom fixed at root cause, both flavors green in CI, review findings
handled, no secret or dependency drift, and the verification list written out. Otherwise
report the blocker plainly and stop — a clear no-go is a valid outcome.
