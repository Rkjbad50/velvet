# VELVET: playback fixes, part 2
Created: 2026-12-30 01:27 IST. Base commit: 8988242.
Do this AFTER VELVET_SOURCE_ERROR_FIX_2026-12-30_0123_IST.md is done and passes on the phone.
Status: from code reading only; code below is NOT compiled or run. Line numbers are from the base
commit and will shift after part 1, so search for the quoted code.
Paths are under app/src/main/java/com/velvet/app/.

## Rules
One fix = one local commit. Stop and report after each. No push/tag/release, no unrelated changes.

## Fix A: crossfade swaps to a broken or unready deck
File: playback/PlaybackService.kt, beginCrossfade().
Problem: it waits up to 2 s only while the deck is BUFFERING (L1028-1032), then blends and swaps even
if the deck is still buffering or has failed (IDLE). The deck has no listener, so its error is never
handled and playback can stop until the user presses play.

A1. Directly after the wait loop and the existing two `return@launch` checks:
```kotlin
if (deck.playbackState != Player.STATE_READY || deck.playerError != null) {
    DiagnosticsLogger.w("Crossfade", "Deck not ready for ${incomingItem.mediaId}: state=${deck.playbackState} error=${deck.playerError?.errorCodeName}")
    return@launch   // finally{} restores volume and releases the deck
}
```
A2. First line inside the blend loop `while (isActive && crossfadeActive)`:
```kotlin
if (deck.playerError != null) return@launch
```
A3. Just before `crossfadeHandingOff = true`:
```kotlin
if (deck.playerError != null || deck.playbackState != Player.STATE_READY) return@launch
```
Expected: on failure there is no crossfade; the primary player moves to the next song normally and
its own error handling applies. Check the outgoing volume is back to 1.0 after every abort.
Phone test: crossfade 6 s, skip-free through 20 songs including YouTube-only ones, once on weak network.

## Fix B: smaller buffer after a crossfade
Same file. The primary deck uses setBufferDurationsMs(45_000, 120_000, 1_500, 3_500) and 16 MB
(~L437). The crossfade deck uses (15_000, 90_000, 800, 2_000) and 12 MB (~L898), and it becomes the
primary after a swap. Make the crossfade deck builder use the same values as the primary (put them in
one shared function). Phone test: memory and rebuffer count before and after.

## Fix C: one retry for JioSaavn
File: data/JioSaavnSource.kt, resolve(). Today any network error returns null at once and the song
goes to YouTube. Replace the `val body = runCatching { ... }.getOrNull() ?: return null` block with:
```kotlin
var fetched: String? = null
for (attempt in 1..2) {
    fetched = runCatching {
        httpClient.newCall(req).execute().use { resp ->
            if (resp.isSuccessful) resp.body.string() else null
        }
    }.getOrNull()
    if (fetched != null) break
    if (attempt == 1) Thread.sleep(400)
}
val body = fetched ?: return null
```
Test first (must fail before the fix): an OkHttpClient with an interceptor that throws IOException on
the first call and returns {"results":[]} on the second; call resolve() with a unique videoId and a
non-blank title; assert the interceptor ran 2 times.
Note the client has a 6 s call timeout, so report how long an offline resolve now takes.

## Fix D: double refill at end of queue (log first)
PlaybackService (STATE_ENDED -> PlayerConnection.onQueueExhaustedAutoplay) and
ui/PlayerConnection.onPlaybackStateChanged(STATE_ENDED) can both request a forced refill; a forced
refill cancels the running one (RunwayController ~L256-267). This is NOT proven to cause a bug.
D1. Log both call sites with seed id and time. Report whether both fire.
D2. Only if both fire: let one place own "queue ended" and keep autoPlayNext=true. Add a test.

## Not to change without the owner's answer
onTaskRemoved() stops the music when the app is swiped from recents. Ask him which behaviour he wants.
