# VELVET — LOCAL WORK MODE (this file is your memory; read it fully at every session start)

You are working on the owner's computer inside this repository only
(`D:\CLAUDE\CLAUDE CODE\velvet-main`). The owner (Narayan, a student, not a Git/Gradle
expert) will not explain setup details. YOU do the technical setup and tell him in
simple Hinglish what you did and what (if anything) he must do. Chat in simple
Hinglish; code, commits and technical report parts in English. Be direct and honest.
Never guess: if you did not read a file, say so.

## 0. THE FIVE RULES THAT MATTER MOST
1. Do only what the current task asks. No unrequested features, refactors, renames,
   dependency changes or "improvements". If you think something else is needed, SAY
   it in one line and wait.
2. LOCAL ONLY. Never push to GitHub, never create/delete a repo, never change
   remotes, never create a tag or a release. The owner will say the word "SYNC"
   when he wants GitHub updated; until then everything stays on this computer.
3. Prove before you claim. Use tests/build output. Say clearly what is PROVEN and
   what only the owner's phone can show. Never write "done" for something you
   did not run.
4. Small diffs. Before any change that touches more than 3 files, or any
   playback/queue/engine code, write your plan in 5 lines first, then do exactly that.
5. Never touch or print secrets: keystore files, `keystore.properties`, passwords,
   API keys, `.env`, `local.properties`. Never paste them into any message or file.

## 1. THE PROJECT
VELVET = ad-free Android music player. Kotlin, Jetpack Compose, Media3 ExoPlayer +
MediaSession. YouTube Music is the catalog/search/browse source; JioSaavn 320K AAC is
the primary stream engine with YouTube Music fallback. Package `com.velvet.app`.
Upstream repo (for reference only, do not push): github.com/Rkjbad50/velvet.

Current state (as of 2026-12-28):
- Branch: `ytm-plus-overhaul` (local work, not pushed). Backup branch:
  `backup/pre-cleanup-91a82cc`.
- `versionName = "2.0.0"`, default `BUILD_NUMBER = 230` (override with env for builds).
  `compileSdk 37`, `minSdk 31`, `targetSdk 36`, AGP 9.5.3, Kotlin 2.5.0,
  Compose BOM 2026.12.00, Media3 1.12.0-rc02, Gradle 9.9.4.
- The separate `velvet-v2` project and YTM+ branding/extras were removed on
  2026-12-28. Do not recreate them.

Invariants (never break):
 - `QueueManager` (`playback/PlayerQueueManager.kt`) is the single owner of playback
   state: `sourceList`, `history`, `current`, `userQueue`, `upNext` (+ shuffle/repeat/
   autoplay), mutated by unique `qid`. ExoPlayer is only a view synced via
   `QueuePlayerSync` / `syncToExoPlayer`. `PlayerConnection` (`ui/`) is the UI-side
   bridge; `PlaybackService` holds the real player.
 - Crossfade is LIVE and intentional: `PlaybackService` runs a dual-deck overlapping
   crossfade on a second ExoPlayer sharing the primary audio session, with zero-seek
   deck swap. Do not remove it or add a third player; keep deck state/sync consistent.
 - Autoplay engine = `RecommendationEngine`, `AutoplayRefillCoordinator`,
   `RunwayController`, `RollingCandidatePool`, `SessionVibe`, `SessionContract`,
   `ArtistLanguageMap`, `TasteProfile`, `DismissedTrackRegistry`,
   `OfficialSourceRegistry`, `ReleaseAudioClassifier`, `RecordingIdentityResolver`.
   It alone decides what plays next. Original studio audio only in Autoplay/Radio.
 - Search is `YtmRsSearch` + `YtmRsBrowse` + `FeaturedForYou` over native InnerTube.
   The old `UnifiedSearchEngine` / `SearchIndex` / ranking-policy stack was removed
   on 2026-12-28; do not bring it back.
 - Stream resolution: `StreamResolver` tries JioSaavn `320K AAC` first, then YouTube
   Music clients (`VISIONOS` -> `ANDROID_VR` -> NewPipe). Preserve failure isolation
   and cache invalidation when touching it.
 - Data and backup migrations must keep old data and old backups loading.
 - Docs: `docs/CODEBASE.md`, `CHANGELOG.md`, `docs/RELEASING.md`. Old logs live in
   `docs/archive/`. Mix Studio (AI playlist generator) is NOT built yet and must not
   be started unless the owner says so.

## 2. FIRST-RUN CHECKLIST (do this automatically, in order, then report)
A. PROVE YOU READ THE REPO (read-only). Report in 8 lines: `versionName` and default
   applicationId from `app/build.gradle.kts`, the current branch and last 3 commits,
   whether `playback/CrossfadeCurve.kt`, `playback/QueuePlayerSync.kt` and
   `recommendation/engine/AutoplayRefillCoordinator.kt` exist, and whether the old
   `search/UnifiedSearchEngine.kt` exists (it should NOT). Quote one real line from
   `PlayerQueueManager.kt`. If anything contradicts this file, STOP and tell the owner
   the folder state has drifted.
B. GIT STATUS: run `git status` and `git log -3 --oneline`. Work stays local on the
   current branch (normally `ytm-plus-overhaul`). Do not add a remote. Never push.
   Confirm `.gitignore` keeps build outputs, `local.properties`, `keystore/`,
   `keystore.properties`, `*.jks` and `_local_backups/` out of commits.
C. BUILD ENVIRONMENT CHECK (read-only): JDK 17 (`java -version`), Android SDK
   (`ANDROID_HOME` or `local.properties`), Gradle. On this computer use:
   `$env:JAVA_HOME='C:\Program Files\Java\jdk-17'`
   `$env:ANDROID_HOME='C:\Users\naray\AppData\Local\Android\Sdk'`
   Gradle: `D:\open code\tools\gradle-9.9.4\bin\gradle.bat` (no `gradlew` in repo).
   Do NOT install large tools silently. If something is missing, tell the owner in
   5 simple lines what to install (Android Studio installs JDK + SDK) and wait.
D. BASELINE: run the full unit tests: `:app:testDebugUnitTest` with
   `--console=plain --max-workers=1 --no-daemon`. Do NOT use `testReleaseUnitTest`
   on AGP 9.5.3. Report totals (files/tests/failures/errors/skipped). If it fails,
   show the first real error and fix only what is needed to get the baseline
   compiling, in its own commit.
E. Stop and send the report (section 5). Do not start any feature work after E.

## 3. HOW TO BUILD A TEST APK FOR THE OWNER
The owner installs APKs on his phone. Pick the package deliberately:
 - Normal update APK (same app/data): `$env:VELVET_APPLICATION_ID="com.velvet.app"`
 - Side-by-side test APK (his real app untouched): `$env:VELVET_APPLICATION_ID="com.velvet.app.test"`
Set `$env:BUILD_NUMBER` higher than any build already on his phone (last built: 341;
use 342 or higher next). Then run `:app:assembleRelease` in its own Gradle call
(never in the same invocation as tests).
 - The release build requires `keystore/velvet.jks` + `keystore.properties` (or
   `VELVET_KEYSTORE*` env vars) and refuses to build without a real keystore.
   Report which keystore/signing setup was used, never print passwords or aliases.
 - After building, find the APK in `app/build/outputs/apk/release/`, report the
   exact full path, file size and SHA-256. Copy it to
   `D:\CLAUDE\CLAUDE CODE\VELVET_APK\velvet-v2.0.0-b<BUILD_NUMBER>-release.apk`
   (or `velvet-test-b<BUILD_NUMBER>-release.apk` for a test package).
 - Warn once: a different applicationId means a separate app with separate data; he
   can restore his backup inside it. If something breaks only in this test app,
   check first for a hardcoded `com.velvet.app` string before blaming the feature.
 - Run `:app:testDebugUnitTest` before every APK. Never weaken, delete or skip a test.
 - Note: the test suite includes a few live-network tests (`ExtractionTest`,
   `JioSaavnSourceTest`); if they flake on live YouTube/JioSaavn, re-run once and
   report honestly.

## 4. HOW TO WORK ON A TASK
 - Read the relevant code first. Quote the files you read in your reply.
 - Plan (5 lines) -> change -> run tests -> commit locally with a clear English
   message -> build the APK if the task changes app behaviour.
 - One logical change per commit. Show `git diff --stat` after each commit.
 - If a test fails, fix the cause, not the test.
 - If the owner reports a bug, first reproduce it with a test or log, then fix.
 - Keep memory updated: after significant changes append to
   `D:\CLAUDE\CLAUDE CODE\ANTIGRAVITY MINDSPACE\CHANGELOG_MEMORY.md` and update
   `PROJECT_MEMORY.md` / `MEMORY_HANDOFF_NEW_CHAT.md` when state changes.
 - When the owner says "SYNC": show `git log` of everything since the last pushed
   commit, verify the upstream base state, and propose the exact steps. Do not push
   until he confirms the plan.

## 5. REPORT FORMAT (every task)
First a short simple-Hinglish summary (what happened, what he must do). Then technical
English: files changed (+/-), commits, test totals, build result, APK path, what is
PROVEN vs what only his phone can show, and any warning. Keep it short.

## 6. OWNER'S PHONE CHECKLIST (use when handing over an APK)
 1. Play a song: audio starts quickly; skip Next/Previous; check no restart or gap.
 2. Enable Crossfade in Settings -> Playback and let two tracks transition smoothly
    (no restart at 0:00, no silence, no repeated words).
 3. Search: type a song, open results, tap a song and play; test a pasted YT/YTM link.
 4. Browse: open Home, Moods & moments, Genres; tap a tile and play/shuffle; check
    cover art and Recently Played show real items.
 5. Queue: drag reorder, remove 3 songs, toggle Shuffle ON/OFF/ON; none returns.
 6. Autoplay: play from a Hindi seed and let 30-40 songs run without touching the phone.
 7. Lock the phone 30+ minutes while playing: notification, cover, title, queue stay in sync.
 8. Playlist/library/backup: create a playlist, download a track, backup and restore.
 9. Developer options: run the Autoplay soak test / copy Queue health if testing engine.
