# Releasing & In-App Update Architecture

This document describes VELVET's release workflow, keystore handling, in-app update mechanism and dependency automation.

---

## 1. Release Keystore

### Local Setup
- **Keystore file:** `keystore/velvet.jks` (gitignored, never committed)
- **Key alias:** `velvet`
- **Credentials:** stored locally in `keystore.properties` (gitignored) with `storePassword`, `keyAlias`, `keyPassword`, or supplied through environment variables:
  - `VELVET_KEYSTORE` (custom path)
  - `VELVET_KEYSTORE_PASSWORD`
  - `VELVET_KEY_ALIAS`
  - `VELVET_KEY_PASSWORD`
- Never print, paste, log or commit keystore files or passwords.
- Release builds fail deliberately if no complete release keystore is configured; they never silently fall back to a debug key.

### Signing Key Immutability
Android requires updates over an installed package to be signed by the same certificate history (`INSTALL_FAILED_UPDATE_INCOMPATIBLE`). If the signing key is lost or replaced:
1. Existing users cannot install updates without uninstalling first.
2. Uninstalling deletes user data, playlists, cached audio and settings.

Keep the release keystore backed up securely outside the repository.

### In-App Certificate Verification
Before launching `PackageInstaller`, `AppUpdater.verifySigningCertificate(context, apkFile)` compares the downloaded APK's certificate signatures with the installed app's certificates. On mismatch the file is deleted and the update is rejected.

---

## 2. Checksum Integrity (SHA-256)

Every release published through GitHub Actions computes the SHA-256 hash of `velvet.apk` and writes it into the release notes:

```markdown
**SHA-256:** `<64-character-hex>`
```

### In-App Verification
1. `ReleaseCheck.extractSha256(releaseNotes)` extracts the hash.
2. `AppUpdater.downloadApk` downloads the APK to cache.
3. `AppUpdater.verifySha256(file, expectedSha256)` verifies the file.
4. On mismatch the APK is deleted and a `Sha256MismatchException` is thrown.

---

## 3. Publishing a Release

1. **Bump version:** update `versionName` in `app/build.gradle.kts` (current: `"2.0.0"`). Version code comes from `BUILD_NUMBER` (CI uses the workflow run number; local builds default to 230 unless overridden).
2. **Commit and push:** commit to the release branch and push when the owner has approved a SYNC.
3. **Tag:** tag with a `v`-prefixed semantic version and push the tag:
   ```bash
   git tag v2.0.0
   git push origin v2.0.0
   ```
4. **Automated pipeline:** `.github/workflows/build.yml` triggers on tags matching `v*`:
   - Checks out the repository.
   - Sets up Java 17 Temurin and Gradle 9.9.4.
   - Runs unit tests and lint (`gradle testDebugUnitTest lintDebug --stacktrace`).
   - Builds and signs the release APK (`assembleRelease`) with R8 optimization; fails if the APK is debug-signed.
   - Computes the SHA-256 checksum.
   - Publishes a GitHub Release with release notes, `velvet.apk` and `update.json`.
   - Uploads `velvet-apk` as an action artifact.

### Local Release Build
```powershell
$env:JAVA_HOME='C:\Program Files\Java\jdk-17'
$env:ANDROID_HOME='C:\Users\naray\AppData\Local\Android\Sdk'
$env:BUILD_NUMBER='341'
& 'D:\open code\tools\gradle-9.9.4\bin\gradle.bat' :app:testDebugUnitTest --console=plain --max-workers=1 --no-daemon
& 'D:\open code\tools\gradle-9.9.4\bin\gradle.bat' :app:assembleRelease --console=plain --max-workers=1 --no-daemon
```
Optionally set `VELVET_APPLICATION_ID=com.velvet.app.test` for a side-by-side test build. Copy the APK from `app/build/outputs/apk/release/` to `D:\CLAUDE\CLAUDE CODE\VELVET_APK\`.

---

## 4. In-App Update Detection

VELVET checks for updates using the unauthenticated GitHub Releases API:
- **Repository API:** `https://api.github.com/repos/Rkjbad50/velvet/releases`
- **Extractor API:** `https://api.github.com/repos/TeamNewPipe/NewPipeExtractor/releases/latest`

### Features
- **1-Hour In-Memory Cache** to stay inside unauthenticated GitHub rate limits.
- **Rate Limit & Offline Grace:** cached results are marked `isRateLimited = true` or `isOffline = true`.
- **Semantic Versioning (`SemVer`)** with pre-release handling.
- **Pre-releases Toggle** in Settings.
- **Dependency Tracking:** tracks both VELVET and upstream `NewPipeExtractor` versions.
- **Background Check:** `UpdateCheckJobService` schedules a 24-hour unmetered job and posts a silent notification when an update exists.

---

## 5. Automated Dependency Updates

- **Dependabot (`.github/dependabot.yml`):** weekly Gradle version catalog scan for `NewPipeExtractor` and `androidx.media3`.
- **Renovate (`.github/renovate.json`):** weekend schedules and grouped streaming dependencies.
