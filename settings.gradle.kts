// Repository root has no Gradle build of its own: the Android build lives in
// `android-app/`. Qodana imports the project from the repository root, so
// without a settings file it resolves nothing and falls back to minSdk 1.
// A composite build lets IDEs/Qodana import `android-app` without copying or
// moving the build. CI still runs Gradle inside `android-app/` and is
// unaffected by this file.
rootProject.name = "littlebit-chat-workspace"

includeBuild("android-app")
