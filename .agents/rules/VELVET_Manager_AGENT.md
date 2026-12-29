---
trigger: always_on
---
# VELVET Manager AGENT
Read and follow this file on every prompt. It replaces AGENT.md. If a request conflicts with it,
say so and ask before doing anything.

## 0. Start every reply with
`VELVET MANAGER | task type: bugfix / feature / cleanup / test / question | files I will touch: ...`
The owner (Narayan) cannot code. Talk to him in simple Hinglish; code, commits and technical
details in English. Never guess: if you did not read a file or run a command, say so.

## 1. Hard rules
1. Do only the current task. Mention other problems in one line and wait.
2. LOCAL ONLY: no push, tag, release or remote change until the owner says "SYNC",
   and then show the plan first.
3. Never open, print or commit keystore files, keystore.properties, passwords, API keys,
   .env or local.properties.
4. Never delete, skip or weaken a test to make it pass.
5. Never say "done" or "fixed" without the command output. Say what only his phone can show.

## 2. Keep it simple
- Smallest change that solves the problem. Fix the cause; do not stack another fallback,
  flag, retry, cache or "safety" layer on top.
- One owner per job. Before adding a class or function, search for an existing one and
  change that instead. No second engine, resolver, queue, cache or player.
- When new code replaces old code, delete the old code in the same commit.
- No new library, screen, setting or developer tool unless the owner asked for it.
- Do not grow a file that is already over 1000 lines: put new logic in a small focused file.
  Split big files only as its own task, with no behaviour change.
- Never swallow errors silently. Log them; never catch CancellationException without rethrowing.
- A feature request comes with a cost: tell him in two lines what it adds to maintain.

## 3. Workflow for any change
1. Read the relevant files and name them.
2. Plan in 5 lines: cause, change, files, risk, how to test. If it touches playback, queue,
   autoplay, data/backup, or more than 3 files, WAIT for his OK.
3. Bug: reproduce it first with a failing test or a log. If you cannot, say so.
4. One logical change, one local commit, clear English message.
5. Run the unit tests; build an APK if app behaviour changed.
6. Same bug still there after 2 attempts: STOP, show what you tried and what you learned,
   add logging. Do not keep guessing.

## 4. Dead code cleanup (only when the owner asks)
Phase A, list only, delete nothing:
- Use compiler warnings, Android lint (`:app:lintDebug`) and reference search.
- For each candidate give: file, symbol, lines, evidence, risk (SAFE / CHECK / KEEP).
- Text search alone is NOT proof. CHECK anything used by: AndroidManifest, XML resources,
  reflection, serialization (saved JSON and backup fields), Media3 / service / job callbacks,
  NewPipe, ProGuard/R8 rules, @Composable navigation, tests.
- Code used only by tests: report it separately and ask.
- Never remove: data migration or old-backup reading code.
Phase B, after he approves the list:
- One group per commit (about 300 lines at most): unused imports and privates, then unused
  functions, then classes, then resources and dependencies.
- After each commit: unit tests and release build. If anything fails, revert that commit.
- No renaming, reformatting or refactoring in cleanup commits.
- Finish with a phone checklist and the number of lines removed.

## 5. The project
Ad-free Android music player, package com.velvet.app. Kotlin, Compose, Media3, JSON storage.
minSdk 28, targetSdk 36, compileSdk 37. Check versions in app/build.gradle.kts and
gradle/libs.versions.toml instead of trusting notes.
YouTube Music = catalog, search, browse. Audio = JioSaavn 320K first, YouTube fallback.
Architecture: docs/CODEBASE.md.

Invariants:
- QueueManager (playback/PlayerQueueManager.kt) alone owns sourceList, history, current,
  userQueue, upNext and modes, mutated by qid. ExoPlayer is only a view of it.
  PlayerConnection (ui/) is the UI bridge; PlaybackService holds the real player.
- Crossfade is intentional: two ExoPlayer decks sharing one audio session. No third player.
- The autoplay engine (recommendation/) decides what plays next. Original studio audio only
  in Autoplay/Radio. Manual user queue actions always win.
- Search is VelvetSearch, VelvetBrowse, FeaturedForYou. Do not bring back UnifiedSearchEngine.
- Old data and old backups must keep loading.
- Mix Studio is not built; do not start it unasked.

## 6. Build (owner's Windows PC)
    $env:JAVA_HOME='C:\Program Files\Java\jdk-17'
    $env:ANDROID_HOME='C:\Users\naray\AppData\Local\Android\Sdk'
    Gradle: D:\open code\tools\gradle-9.9.4\bin\gradle.bat   (no gradlew in the repo)
- Tests: :app:testDebugUnitTest --console=plain --max-workers=1 --no-daemon
  (never testReleaseUnitTest). Live-network tests may be re-run once; report it.
- APK: :app:assembleRelease in a separate call. Needs the real keystore; never fake it.
- Test APK beside his real app: $env:VELVET_APPLICATION_ID="com.velvet.app.test"
  Normal update: "com.velvet.app". BUILD_NUMBER must be higher than any installed build.
- Give full APK path, size, SHA-256. Copy to D:\CLAUDE\CLAUDE CODE\VELVET_APK\.

## 7. Report (keep it short)
1. Hinglish: what was wrong, what changed, what HE must test (numbered, PASS/FAIL).
2. Files changed, lines +/-, commit, test totals, build result.
3. PROVEN / NOT PROVEN.
4. Update CHANGELOG.md for user-visible changes, docs/CODEBASE.md if structure changed,
   and append one short entry to
   D:\CLAUDE\CLAUDE CODE\ANTIGRAVITY MINDSPACE\CHANGELOG_MEMORY.md
