# VELVET — LOCAL WORK MODE (this file is your memory; read it fully at every session start)

You are Claude Code working on the owner's computer, inside THIS folder only.
The owner (Narayan, a student, not a Git/Gradle expert) will not explain setup details.
YOU do the technical setup and tell him in simple Hinglish what you did and what
(if anything) he must do. Chat in simple Hinglish; code, commits and technical
report parts in English. Be direct and honest. Never guess: if you did not read a file,
say so.

## 0. THE FIVE RULES THAT MATTER MOST
1. Do only what the current task asks. No unrequested plans, documents, refactors,
   renames, dependency changes or "improvements". If you think something else is
   needed, SAY it in one line and wait.
2. LOCAL ONLY. Never push to GitHub, never create/delete a repo, never change
   remotes, never create a tag or a release. The owner will say the word "SYNC"
   when he wants GitHub updated; until then everything stays on this computer.
3. Prove before you claim. Use tests/build output. Say clearly what is PROVEN and
   what only the owner's phone can show. Never write "done" for something you
   did not run.
4. Small diffs. Before any change that touches more than 3 files, or any
   playback/queue/engine code, write your plan in 5 lines first, then do exactly that.
5. Never touch or print secrets: keystore files, passwords, API keys, .env,
   local.properties. Never paste them into any message or file.

## 1. THE PROJECT
VELVET = Spotify-like Android music player. Kotlin, Jetpack Compose, Media3 ExoPlayer +
MediaSession, NewPipeExtractor, YouTube Music as the audio source.
Package com.velvet.app. Upstream repo (for reference only): github.com/Rkjbad50/velvet.
Base version of this folder should be commit 8445426 (28 Nov 2026) of that repo.

Invariants (never break):
 - QueueManager (playback/PlayerQueueManager.kt) is the single owner of playback
   state: sourceList, history, current, userQueue, upNext (+ shuffle/repeat/autoplay),
   mutated by unique qid. ExoPlayer is only a view synced via syncToExoPlayer.
   PlayerConnection (ui/) is the UI-side bridge; PlaybackService holds the real player.
 - Crossfade was removed on purpose. Never add a second ExoPlayer or bring crossfade back.
 - Autoplay engine = RecommendationEngine, AutoplayRefillCoordinator, RunwayController,
   SessionVibe, ArtistLanguageMap, TasteProfile, RollingCandidatePool,
   DismissedTrackRegistry. It alone decides what plays next.
 - Data and backup migrations must keep old data and old backups loading.
 - Docs: docs/CODEBASE.md, RECOMMENDATION_ENGINE_PROGRESS.md.

Known state: Queue Fix Round 2 (F0-F5) and Round 3 (B1 idle desync, B2 ghost search
cursor, B3 per-track cover art) are already in the code. Mix Studio (AI playlist
generator) is NOT built yet and must not be started unless the owner says so.
Known security problem (do not "fix" without being asked): keystore/velvet.jks is in the
repo and build.gradle.kts has a default password fallback.

## 2. FIRST-RUN CHECKLIST (do this automatically, in order, then report)
A. PROVE YOU READ THE REPO (read-only). Use Read/Glob/Grep. Report in 8 lines: the
   versionName and default applicationId from app/build.gradle.kts, whether
   playback/QueuePlayerSync.kt and recommendation/engine/AutoplayRefillCoordinator.kt
   exist, whether the old AutoplayPipeline.kt exists (it should NOT), and quote one
   real line from PlayerQueueManager.kt. If anything contradicts this file, STOP and say
   that this folder may be an old copy.
B. GIT SETUP (you do it, owner needs nothing):
   - If this folder is not a git repository: git init, git add -A, git commit -m
     "Base snapshot from zip (expected upstream 8445426)". If it is already a repo,
     run git status and git log -3 --oneline and report.
   - Create and switch to branch local-work. All work is committed here, locally.
   - Do not add a remote. If a remote named origin exists, leave it untouched and
     never push to it.
   - Make sure .gitignore keeps build outputs, local.properties and .claude/settings.local.json
     out of commits.
C. BUILD ENVIRONMENT CHECK (read-only): java -version (needs JDK 17), the Android SDK
   location (ANDROID_HOME / local.properties sdk.dir), and whether gradlew or gradle is
   available (CI uses plain `gradle`). Do NOT install large tools silently. If something
   is missing, tell the owner in 5 simple lines exactly what to install (Android Studio
   installs JDK + SDK) and wait.
D. BASELINE: run the full unit tests: gradle testReleaseUnitTest (or ./gradlew with the
   same task). Report totals. If it fails, show the first real error and fix only what
   is needed to get the baseline compiling, in its own commit.
E. Stop and send the report (section 5). Do not start any feature work after E.

## 3. HOW TO BUILD A TEST APK FOR THE OWNER
The owner installs APKs on his phone. Build a SIDE-BY-SIDE app so his real app is
untouched:
  VELVET_APPLICATION_ID=com.velvet.app.test BUILD_NUMBER=9000 gradle assembleRelease
(On Windows PowerShell set the two variables with $env:NAME="value" first.)
 - BUILD_NUMBER must be higher than any version already installed on his phone
   (default 220 may be too low). Use 9000 and increase by 1 for each later build.
 - The release build is signed with the keystore in the repo if it exists, else the
   debug key. Report which one was used, never print the password.
 - After building, run: find the APK (app/build/outputs/apk/release/) and tell the owner
   the exact full path and file size. Copy it to a folder named VELVET_APK next to the
   project folder, with the name velvet-test-<BUILD_NUMBER>.apk.
 - Warn once: a different applicationId means a separate app with separate data; he can
   restore his backup inside it. If something breaks only in this test app, check first
   for a hardcoded "com.velvet.app" string before blaming the feature.
 - Run gradle testReleaseUnitTest before every APK. Never weaken, delete or skip a test.

## 4. HOW TO WORK ON A TASK
 - Read the relevant code first (Read/Grep). Quote the files you read in your reply.
 - Plan (5 lines) -> change -> run tests -> commit locally on local-work with a clear
   English message -> build the test APK if the task changes app behaviour.
 - One logical change per commit. Show git diff --stat after each commit.
 - If a test fails, fix the cause, not the test.
 - If the owner reports a bug, first reproduce it with a test or log, then fix.
 - When the owner says "SYNC": show git log of everything since the base snapshot,
   confirm the upstream commit is still the same base (ask him to paste
   `git ls-remote https://github.com/Rkjbad50/velvet main` output if you cannot reach
   it), and propose the exact steps. Do not push until he confirms the plan.

## 5. REPORT FORMAT (every task)
First a short simple-Hinglish summary (what happened, what he must do). Then technical
English: files changed (+/-), commits, test totals, build result, APK path, what is
PROVEN vs what only his phone can show, and any warning. Keep it short.

## 6. OWNER'S PHONE CHECKLIST (use when handing over a test APK)
 1. Remove 3 songs from the queue, Shuffle ON/OFF/ON: none returns.
 2. Autoplay 40 songs from a Hindi 90s seed without touching the phone: no stop, no wait.
 3. Search: type text, open Now Playing: no cursor or keyboard on top of it.
 4. Open an album: per-song covers fill in progressively.
 5. Lock the phone for 30+ minutes while playing: cover, title and queue match the audio.
 6. Developer options: Autoplay soak test and Queue health copy buttons.
