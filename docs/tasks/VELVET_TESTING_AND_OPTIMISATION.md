# VELVET: testing, then optimisation
Created: 2026-12-30 01:27 IST. Run only after the playback fix files are done.
Commands come from AGENT.md. No push/tag/release. Never weaken, skip or delete a test.
Stop and report after every phase.

## Phase 1: automated tests
- Run `:app:testDebugUnitTest --console=plain --max-workers=1 --no-daemon` (not testReleaseUnitTest).
- Report files/tests/failures/errors/skipped. Fix causes, not tests.
- Then, in a separate Gradle call, `:app:assembleRelease` as a side-by-side APK
  (VELVET_APPLICATION_ID=com.velvet.app.test, BUILD_NUMBER higher than any installed build).

## Phase 2: phone tests (owner does these; give him a PASS/FAIL table in Hinglish)
| # | Test | Pass |
|---|------|------|
| 1 | 20 songs, mix of JioSaavn and YouTube-only | 0 errors, 0 unwanted pauses |
| 2 | Same with crossfade 6 s | every transition plays |
| 3 | Seek 5 times in a YouTube song | resumes within 3 s |
| 4 | Stop songs midway, force close, replay | no source error |
| 5 | Wi-Fi to mobile data while playing | continues or recovers alone |
| 6 | Airplane mode 30 s, then off | recovers within 15 s |
| 7 | Screen locked 45 min on autoplay | never stops; notification correct |
| 8 | Phone call / another music app | pauses, no overlap |
| 9 | Downloaded song in airplane mode | plays |
| 10 | Queue: drag, remove, shuffle on/off during playback | current song unaffected |
For every FAIL: time, song, crossfade on/off, network, log. Fix and repeat that row plus row 1.

## Phase 3: measure (no code changes)
With USB debugging, on the release test APK, 3 runs each, report the median:
- Cold start: adb shell am force-stop com.velvet.app.test
  then adb shell am start -W -n com.velvet.app.test/com.velvet.app.ui.MainActivity
- Jank while scrolling Home, Search, Queue: adb shell dumpsys gfxinfo com.velvet.app.test reset,
  scroll 30 s, then run it again without reset
- Memory after 1, 30 and 60 min of playback: adb shell dumpsys meminfo com.velvet.app.test
- Tap-to-sound time, JioSaavn and YouTube separately (from app logs)
- Battery over 1 h screen-off playback (start and end percentage)
If adb is not available, say so and report only what was measured. No estimated numbers.

## Phase 4: optimise
- List at most 5 bottlenecks, each backed by a Phase 3 number. Owner picks the order.
- One change, one commit, re-measure the same number. Revert if it does not improve.
- No rewrites, no new libraries, no feature changes.
- After each change repeat Phase 1 and rows 1, 2 and 7 of Phase 2.

## Report format
Hinglish summary first (what happened, what the owner must do), then files changed, commits, test
totals, numbers before/after, and what is still unproven.
