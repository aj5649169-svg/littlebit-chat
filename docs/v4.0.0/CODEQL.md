# CodeQL advanced setup

The repository has one workflow at `.github/workflows/codeql.yml`. It runs on
pushes to `main`, pull requests targeting `main`, a weekly schedule and manual
dispatch. Each job uploads its own SARIF category and waits for GitHub to process it.

| Language | Mode | Extraction |
| --- | --- | --- |
| Java/Kotlin | Manual | Kotlin and Java compile tasks for Offline and Standard |
| C/C++ | Manual | Native compilation through the Android Offline APK task, including both native libraries |
| Python | None | Repository source extraction |
| GitHub Actions | None | Repository workflow and action extraction |

The compiled jobs use JDK 17, Gradle 8.10, Android API 35, NDK 28.2.13676358,
CMake 3.22.1 and the checksum-verified Vulkan SDK from the APK build. They use
the existing inference-engine pins and patches. Compiled extraction forces Gradle
tasks to run without its build cache. All four jobs use the security-and-quality
queries without path or query exclusions.

## Historical failures

- Default setup on `03bdfa7d` could not configure the Android NDK and GitHub
  removed Java/Kotlin from that configuration.
- PR #38 run #2 failed Android setup in both compiled jobs because the setup
  action requested the obsolete `tools` package. Python and Actions reached
  SARIF upload, where GitHub rejected advanced analyses while default setup was active.
- Main run #3 on `cecd6e8` processed SARIF for Actions, C/C++ and Python.
  Java/Kotlin autobuild selected the repository-root Gradle project, where
  the `clean` task was unavailable. The Android project is in `android-app`.

## Repository settings

In **Settings → Code security and analysis → Code scanning**, use advanced
setup for this repository. If CodeQL default setup is enabled, switch to
advanced setup so GitHub accepts SARIF from all four jobs.

Keep secret scanning and push protection enabled. Enable the dependency graph,
Dependabot alerts and Dependabot security updates, then review the alerts on the
default branch. Use a resolved Gradle dependency snapshot from authorized CI if
the dependency graph does not cover transitive dependencies.
