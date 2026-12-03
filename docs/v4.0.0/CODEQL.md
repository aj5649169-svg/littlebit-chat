# CodeQL: advanced setup with manual Kotlin build

## Why

CodeQL default setup used autobuild for `java-kotlin`. Autobuild runs a Gradle
build without the Android SDK/NDK, so the Android application module failed with:

```
NDK not configured. Download it with SDK manager.
```

Job `141833248615` on `03bdfa7d` failed with that error. GitHub's follow-up
"Adjust Configuration" job then removed `java-kotlin` from the configuration, so
the remaining green CodeQL checks covered only C/C++, Python and Actions — not
the language the app is written in.

## What is in place

`.github/workflows/codeql.yml` — advanced setup, one matrix job per language:

| language | build mode | build |
|---|---|---|
| `java-kotlin` | manual | `:app:compileOfflineDebugKotlin :app:compileStandardDebugKotlin` |
| `c-cpp` | manual | `:app:assembleOfflineDebug -x lint` |
| `python` | none | — |
| `actions` | none | — |

The compiled-language jobs reuse the pinned toolchain from
`build-android-apk.yml`: NDK `28.2.13676358`, platform `android-35`,
build-tools `35.0.0`, CMake `3.22.1`, JDK 17, Gradle `8.10` with the same
distribution checksum, Vulkan SDK `1.4.363.0` with checksum verification, the
`llama.cpp`/`MNN` submodule pins and `scripts/apply-patches.sh`. Both editions
are compiled, so Kotlin extraction is not limited to one flavour.

No `paths-ignore`, no query filters: findings are not suppressed and Kotlin is
not excluded. `queries: security-and-quality` is broader than the default
`security-extended` pack.

## Administrator action (required once)

Default setup and advanced setup cannot both be active. A repository
administrator must switch the repository over:

1. Repository → **Settings** → **Security** → **Code security and analysis**.
2. **Code scanning** → **CodeQL analysis** → **Default setup** → **Disable**
   (or use **Switch to advanced**, which disables default setup).
3. Confirm the new `CodeQL` workflow appears under **Actions** and that the
   first run uploads four SARIF results (`/language:java-kotlin`, `c-cpp`,
   `python`, `actions`) visible in **Security → Code scanning**.

Without step 2 the workflow's analysis step is rejected because default setup
owns the code-scanning configuration.

## Verification

Success is only claimed when the workflow run on the pushed head shows, for the
`java-kotlin` job: "Build Kotlin for both editions" succeeded, "Perform CodeQL
analysis" succeeded, and the Security tab lists extracted Kotlin results for
`/language:java-kotlin`.
