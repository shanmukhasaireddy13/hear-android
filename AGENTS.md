# Hear (`hear-android`) — Agent Guide

Android music player forked from `aeri-mobile` (`app.hear.music`, repo `shanmukhasaireddy13/hear-android`).

## UI & Design Rules
- Read [`DESIGN.md`](DESIGN.md) before creating or editing any screen, overlay, button layout, or animation.
- **Main rule:** One action, one control — never put multiple buttons or text elements for the same use case on one screen (for example, no top-right **Later**/**Hide**/**Not now** pill alongside a bottom **Maybe later**/**Continue in background** button).
- Verify visual changes on **`Hear Dev`** with `scripts/preview-screen.ps1` and inspect the real-device screenshots (check duplicate controls, video background hex seams, and `logcat`).

## Environment & Tooling
- **Java 21 is required** for Android SDK 37 and Robolectric tests. Use Android Studio's bundled JDK:
  `C:\Program Files\Android\Android Studio\jbr` (User `JAVA_HOME` is set to this path).
- If Gradle runs over a phone hotspot or tight RAM, set:
  `JAVA_TOOL_OPTIONS="-Djava.net.preferIPv4Stack=true"` and `GRADLE_OPTS="-Djava.net.preferIPv4Stack=true"`,
  and pass `--no-daemon --max-workers=2`.
- Verify connected phone with `adb devices`; install in-place with `adb install -r <apk>`, launch `app.hear.music`, and check `adb logcat -d -t 80 *:E` for startup errors.
- **Side-by-side Dev previews:** `debug` installs as **`Hear Dev`** (`app.hear.music.dev`) with separate data/login/cache (`manifestPlaceholders["appLabel"]` keeps `R.string.app_name` = `"Hear"` so all tests stay intact). Use `scripts/preview-screen.ps1 -Screen <name>` (launches debug-only `ScreenPreviewActivity`, guarded by `android.permission.DUMP`, excluded from release APKs) to visually inspect `update_available`, `update_downloading`, `update_ready`, `update_failed`, `share_prompt`, `get_started`, and `offline_banner` with real `TextureView` video playback.

## Verification Before Pushing
Run these locally under Java 21 before pushing to GitHub:
1. `node .github/scripts/check-labeler.cjs` — every source file must match a glob in `.github/labeler.yml`.
2. `.\gradlew.bat :innertube:test :player:testDebugUnitTest :app:testDebugUnitTest :app:compileReleaseKotlin`
3. When touching Android APIs, manifest, or resources, also run `:app:lintDebug`.
4. Note: `tests.yml` runs `Area label coverage`, `Module unit tests`, `App UI unit tests`, and `Lint and API checks` on push. `Release build` and `advisories.yml` are manual (`workflow_dispatch`) only.

## Hear Invariants (Preserve Across Upstream Syncs)
- **Branding:** App name **Hear**, package `app.hear.music`, icon `R.drawable.ic_launcher_foreground` (`.scale(1.35f)` when standalone), American English copy.
- **Updater (`innertube/.../update/UpdateCheck.kt`):**
  - `REPO = "shanmukhasaireddy13/hear-android"`
  - `ASSET_APP = "hear"` (so `hear-android-*.apk` assets are matched)
  - `User-Agent: Hear/$current`
- **Custom screens & behavior:**
  - `ui/GetStartedScreen.kt` — 2-step first-launch onboarding (`res/raw/hear_get_started.mp4` + native `Get Started` button + Spotify import prompt). Android 13+ notification permission is deferred to playback start.
  - `ui/OfflinePullBanner.kt` — top offline/reconnect video banner (`res/raw/hear_offline.mp4`, `res/raw/hear_reconnect.mp4`). Hear omits the inline `offline_notice` banner/retry inside `LibraryScreen`.
  - `ui/SharePrompt.kt` — occasional full-screen share prompt with looping silent `res/raw/hear_share_graph.mp4` (background `#0B0B08`), bottom buttons, rotating comedy phrases.
  - **Default theme:** Keep `Look.background = LookBackground.Theme` so Material You and Liquid Glass stay intact; set Hear's Soft color default on `aeriSpec.pages` and `aeriSpec.player` (`BackdropKind.Fade`).
  - **Background play:** Low-power toggle with Media3 hardware audio offload and `WAKE_MODE_LOCAL` for local/cached playback.
- **Keep upstream wire protocols intact:** Do not rename `lyrics.aerimusic.app`, `X-Aeri-*`, `jam.aerimusic.app`, `aeri://`, `aeri-link`, or Kotlin package `io.github.grapedjuice.ytmrs`.
- **Skipped upstream features:** Skip Discord Rich Presence (`fa870b7`, `212f36b`) and upstream README badge changes (`db4b7b1`). Keep Hear's `README.md`, `PRIVACY.md`, and `AboutPage.kt`.
- **Known Hear test expectations:**
  - `AboutCounterTest` expects `"Hear"` (not `"Aeri"`).
  - `OfflineLibraryTest` omits inline `offline_notice` / `line` / `retry` assertions inside `LibraryScreen`.
  - `HomeLoadingTest` uses `h + 26f` tolerance for Hear's soft-color top wash.

## Upstream Sync Workflow
1. Fetch upstream into a temp ref: `git fetch https://github.com/grapedjuice/aeri-mobile.git main:refs/remotes/upstream/main`.
2. Delete any fetched upstream version tags (`v0.0.x`) so Hear owns its own release tags.
3. Cherry-pick desired commits onto a temporary branch from the last synced base commit (skipping Discord commits), generate a single `git diff --binary` excluding `README.md` and `PRIVACY.md`, and apply it onto `main` with `git apply --3way` so no hunks are silently dropped.
4. Resolve conflicts preserving the invariants above, add any new files to `.github/labeler.yml`, remove the temp branch, and run the full local verification suite under Java 21.

## Signing, Releases, and Secrets
- `release.jks` and `keystore.properties` are local and gitignored — never commit or print them or any passwords.
- Matching GitHub Actions secrets: `ANDROID_KEYSTORE_BASE64`, `ANDROID_KEYSTORE_PASSWORD`, `ANDROID_KEY_ALIAS`, `ANDROID_KEY_PASSWORD`.
- Verify signed APK cert matches `CN=Hear, O=Hear, C=US` (`SHA-256: 6e15c7df6159717d0734374b2a01295d956abcb04ba74f30295927e86f8232a6`) before publishing so `v0.0.x` updates install cleanly in-place.
- Release assets: `hear-android-<version>-arm64-v8a.apk` and `hear-android-<version>-arm64-v8a.apk.sha256`. Bump `appVersion` in `app/build.gradle.kts` (`versionCode` derives automatically).

## Licensing & Git Hygiene
- Preserve GPL-3.0 / Apache-2.0 / MIT license files and attribution headers.
- Do not commit or delete unrelated untracked files (e.g., draft media in `app/src/main/res/raw/`).
- Only push to `origin` when the user explicitly requests it; respect local-commit-only requests.
