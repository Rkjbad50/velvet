# VELVET Feature Pack Verification Checklist (Base: v2.0.2 `e6af921`)

Generated for live phone verification after Steps 1–6a (`main` branch, local only).

| # | Step | Feature | How to test on phone | Result |
|---|------|---------|----------------------|--------|
| 1 | Step 1 | Per-page memory free (`EntryStores`) | Open & press Back on 20 Artist / Album / Genre / Mood pages; check logcat tag `EntryStores` shows 20 `*ViewModel cleared` logs and `dumpsys meminfo` drops back near baseline. | PASS / FAIL |
| 2 | Step 1 | Tab switch keeps open detail pages | Open an Artist page on Home tab → switch to Search → switch back to Home. Artist page must still be open and loaded. | PASS / FAIL |
| 3 | Step 1 | Search tab resets on leave | Type a query in Search (no detail page open) → switch to Home/Library → return to Search. Query cleared, fresh landing shown, recents/history kept. | PASS / FAIL |
| 4 | Step 2 | Universal swipe RIGHT → Queue | Swipe right on a song in Album, Playlist, Artist, Liked, Downloads, Library, Mood/Genre, Search Top Result, Search Recents. Song added to queue + `"Added to queue"` snackbar. | PASS / FAIL |
| 5 | Step 2 | Universal swipe LEFT → Like + Change | Swipe left on an unliked song: saves to Liked Songs + snackbar `"Added to Liked Songs"` with **`Change`** button opening playlist picker. | PASS / FAIL |
| 6 | Step 2 | Swipe LEFT on already-liked song | Swipe left on a liked song: must **NOT** unlike it; opens playlist picker directly. | PASS / FAIL |
| 7 | Step 2 | Swipe feel & cancel | Threshold haptic tick fires once; fast flick past `48dp` triggers action; dragging back before release cancels; vertical scroll & tab swipe remain smooth. | PASS / FAIL |
| 8 | Step 2 | Search recents `×` button | Tap `×` on a recent search item to remove it from history. | PASS / FAIL |
| 9 | Step 3 | Home `Quick picks` order | Open Home: **`Quick picks`** appears **above** **`Speed Dial`**. | PASS / FAIL |
| 10 | Step 3 | Home `New releases` & `From the community` | Both shelves load dynamically without duplicates; tapping opens album/playlist; offline mode hides empty shelves without blocking Home. | PASS / FAIL |
| 11 | Step 4 | `Go to artist` fallback | Tap song menu → `Go to artist` on a track with and without `artistUrl`. Opens artist page or shows `"Artist not found"`. | PASS / FAIL |
| 12 | Step 4 | `Go to album` | Tap song menu → `Go to album` on a track with album metadata. Opens matching album (album+artist match) or shows `"Album not found"`. | PASS / FAIL |
| 13 | Step 4 | `Track info` panel | Tap song menu → `Track info`. Shows Title, Artists, Album, Duration, copyable Video ID, Audio source, Quality — `"Unknown"` for missing fields (no guesses). | PASS / FAIL |
| 14 | Step 5a–c | Media3 single & batch downloads | Queue 50 songs with screen locked; check foreground notification progress & Cancel action; swipe away app & reboot → pending downloads resume. | PASS / FAIL |
| 15 | Step 5c | Offline playback (new + old) | Turn on Airplane mode and play both a newly downloaded track (Media3 cache) and an old `filesDir/downloads` track. Both play cleanly. | PASS / FAIL |
| 16 | Step 5c | Clear streaming cache isolation | Run "Clear cache" in Settings → downloads remain playable offline. | PASS / FAIL |
| 17 | Step 6a | Lyrics load & sync | Test 20 songs (Hindi, Bhojpuri, Punjabi, English). Record table of found / synced / wrong. Network errors offer Retry (not cached as miss). | PASS / FAIL |
| 18 | Core | Home CD card & waves | Home Now Playing CD pill card renders cleanly with left-origin slow breathing waves + Play/Pause. | PASS / FAIL |
| 19 | Core | Crossfade & Queue | Crossfade blends cleanly between normal queue & Next in queue without track restart. | PASS / FAIL |
| 20 | Core | Audio focus | Playing YouTube/Spotify pauses VELVET immediately. | PASS / FAIL |
| 21 | Core | Portrait lock & Settings | Rotating phone stays portrait. Settings toggles & themes persist across restart. | PASS / FAIL |

## Step 7a Performance Baseline Commands (fill after test APK install)
- Cold start (3 runs, median): `adb shell am start -W com.velvet.app.test/com.velvet.app.ui.MainActivity`
- Scroll jank: `adb shell dumpsys gfxinfo com.velvet.app.test`
- RAM (1 / 30 / 60 min): `adb shell dumpsys meminfo com.velvet.app.test`
- CPU (screen on Now Playing / screen off): `adb shell top -H -n 1`
