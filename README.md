# Nook

> **Sunset (2026-12-06).** Nook is no longer developed. No new releases will be published (the release job is removed from CI). The code stays here for reference only.

A personal Android app to control every smart device at home from one place: WiZ bulb, Tapo plug, TCL Google TV, and IR devices through a HomeMate blaster. Kotlin + Jetpack Compose, "Warm dark" look.

Plan and decisions: [docs/TASKS.md](docs/TASKS.md). Current state: step 1 (foundations) with simulated devices.

## Build

```
./gradlew testDebugUnitTest assembleDebug lintDebug
```

Needs JDK 21 and the Android SDK (set `sdk.dir` in `local.properties`).

## Releases and updates

Every push to `main` builds a signed APK in GitHub Actions and publishes a GitHub Release tagged `v0.1.<n>` (`n` = run number + 100, also the app's `versionCode`) with the APK attached as `nook-0.1.<n>.apk`. Release notes are the commit subjects since the previous release.

Nook checks `releases/latest` of this repository when opened (at most every 6 hours) and from Settings → Check for updates. If a newer version exists, Home shows an update card; tapping Update downloads the APK and hands it to Android's installer. The first install is manual; after that updates go through the app. If the repository is renamed, change `UPDATE_REPO` in `app/build.gradle.kts` (GitHub redirects the old name).

The release job needs these repository secrets (names only, never commit values):

- `NOOK_KEYSTORE_BASE64`
- `NOOK_KEYSTORE_PASSWORD`
- `NOOK_KEY_ALIAS`
- `NOOK_KEY_PASSWORD`

Keep a backup of the keystore: if it is lost, installed copies can no longer be updated.

Local signed release: set `NOOK_KEYSTORE_FILE` (path), `NOOK_KEYSTORE_PASSWORD`, `NOOK_KEY_ALIAS`, `NOOK_KEY_PASSWORD`, then `./gradlew assembleRelease`. Release builds without a keystore fail on purpose.
