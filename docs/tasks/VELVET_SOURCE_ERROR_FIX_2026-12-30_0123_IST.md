# VELVET: Source error / 403 / unexpected pause
Created: 2026-12-30 01:23 IST. Base commit: 8988242. Replaces VELVET_YT_FALLBACK_FIX_ANTIGRAVITY.md.
Status: from code reading only. The code below has NOT been compiled or run.

## Rules
Do one step, stop, report. Local commits only, no push/tag/release. Never touch keystore/secrets.
No other refactors. If a line number differs, search for the quoted code.
All paths are under app/src/main/java/com/velvet/app/.

## 1. The issue (cache key mismatch)

playback/PlaybackService.kt, player data chain:
    outer wrapper (~L183-191) -> CacheDataSource (L143) -> upstreamResolving (L140) -> network

L187, outer wrapper, runs BEFORE the cache:
    dataSpec.buildUpon().setKey("$CACHE_KEY_VERSION:$id").build()      // "v3:abc123"

L393, resolveUpstream(), runs AFTER the cache has already chosen its key:
    .setKey("$CACHE_KEY_VERSION:$id:$rendition")                       // no effect on the cache key

L380-387 tries to evict on rendition change, but:
- cachedRenditionById (L90) is memory only, while the disk cache survives app restarts;
- eviction happens while cached bytes are already being read by the player.

Failure sequence:
1. Song plays from JioSaavn; the first part is cached under v3:abc123 (AAC, rendition js_..._320).
2. Later JioSaavn fails for the same song; YouTube resolves it (different file, e.g. itag 251).
3. Cache serves bytes 0..N from the Jio file, then requests byte N+ from the YouTube file.
4. The joined data is invalid: buffering, decoder/parser failure, "Source error".

## Step 0: prove it first
In resolveUpstream(), after `rendition` is computed, add temporarily:
    DiagnosticsLogger.i("CacheKey", "id=$id pos=${spec.position} cacheKey=${spec.key} rendition=$rendition")
Run, play YouTube-fallback songs, copy the log.
Confirmed if: cacheKey has no rendition, or the same id shows two renditions, or pos>0 appears with a
rendition different from the one that filled the cache. Report before fixing.

## Step 1: fix
### 1a. New file playback/StreamCacheKeys.kt
```kotlin
package com.velvet.app.playback

import java.util.concurrent.ConcurrentHashMap

object StreamCacheKeys {
    const val VERSION = "v4"
    fun clean(rendition: String) = rendition.replace(Regex("""[^A-Za-z0-9._-]"""), "_")
    fun key(id: String, rendition: String) = "$VERSION:$id:${clean(rendition)}"
    fun renditionOf(key: String?, id: String): String? {
        val prefix = "$VERSION:$id:"
        return if (key != null && key.startsWith(prefix)) key.removePrefix(prefix) else null
    }
}

/** A load that continues past byte 0 must keep the rendition it started with. */
class RenditionPin {
    private val pinned = ConcurrentHashMap<String, String>()
    fun admit(id: String, rendition: String, position: Long): Boolean {
        if (position == 0L) {
            pinned[id] = rendition
            return true
        }
        return pinned.getOrPut(id) { rendition } == rendition
    }
}
```
### 1b. PlaybackService.kt: set CACHE_KEY_VERSION (L1214) to StreamCacheKeys.VERSION
Add fields and helpers:
```kotlin
private val renditionPin = RenditionPin()
private val renditionStore by lazy { getSharedPreferences("stream_renditions", Context.MODE_PRIVATE) }

private fun hintFor(id: String) =
    PlayerConnection.current?.takeIf { it.id == id }
        ?: PlayerConnection.queueManager.upNext.find { it.song.id == id }?.song
        ?: PlayerConnection.queueManager.userQueue.find { it.song.id == id }?.song
        ?: PlayerConnection.queueManager.history.find { it.id == id }

private fun renditionName(s: StreamResolver.Resolved) =
    StreamCacheKeys.clean(s.rendition.ifBlank { "${s.clientId}_${s.quality}" })

/** Loader thread. Chooses the rendition BEFORE CacheDataSource opens. */
private fun cacheRenditionFor(id: String): String {
    val stored = renditionStore.getString(id, null)
    if (stored != null) {
        val c = cache(this)
        val k = StreamCacheKeys.key(id, stored)
        val len = ContentMetadata.getContentLength(c.getContentMetadata(k))
        if (len > 0 && c.isCached(k, 0, len)) return stored   // fully cached: no network
    }
    val fresh = try {
        renditionName(StreamResolver.resolve(id, hintFor(id)))
    } catch (e: IOException) {
        return stored ?: throw e                              // offline: use what we have
    }
    renditionStore.edit().putString(id, fresh).apply()
    return fresh
}
```
(import androidx.media3.datasource.cache.ContentMetadata; check the Resolved class name in StreamResolver.)

### 1c. Replace L185-190 in the outer wrapper
```kotlin
if (dataSpec.uri.scheme == SONG_SCHEME) {
    val id = dataSpec.uri.lastPathSegment?.takeIf(::isValidVideoId)
    if (id != null) {
        val rendition = cacheRenditionFor(id)
        if (!renditionPin.admit(id, rendition, dataSpec.position)) {
            throw IOException("Rendition changed mid-stream for $id")
        }
        dataSpec.buildUpon().setKey(StreamCacheKeys.key(id, rendition)).build()
    } else dataSpec
} else dataSpec
```
### 1d. resolveUpstream()
- Delete L380-387 (eviction block) and cachedRenditionById (L90).
- Delete `.setKey(...)` at L393.
- After `stream` is resolved:
```kotlin
val expected = StreamCacheKeys.renditionOf(spec.key, id)
if (expected != null && expected != renditionName(stream)) {
    throw IOException("Rendition changed mid-stream for $id")
}
```
### 1e. Cleanup
- Once at startup, on Dispatchers.IO, remove cache keys starting with "v3:".
- Check evictCacheForVideoBlocking() and clearStreamCache() still match "v4:id:rendition".
- Check the spec.key fallback in setCacheKeyFactory (L146-151) is not used for song URIs.
- VERIFY: after a mismatch error, reloadQueue() must create a NEW media source. If
  replaceMediaItem() with the identical item only updates it, use removeMediaItem + addMediaItem.

### 1f. New test app/src/test/java/com/velvet/app/unit/StreamCacheKeysTest.kt
```kotlin
package com.velvet.app.unit

import com.velvet.app.playback.RenditionPin
import com.velvet.app.playback.StreamCacheKeys
import org.junit.Assert.*
import org.junit.Test

class StreamCacheKeysTest {
    @Test fun differentRenditionsGetDifferentKeys() =
        assertNotEquals(StreamCacheKeys.key("abc", "js_x_320"), StreamCacheKeys.key("abc", "251"))

    @Test fun midStreamSwitchIsRejectedUntilRestart() {
        val pin = RenditionPin()
        assertTrue(pin.admit("abc", "js_x_320", 0))
        assertFalse(pin.admit("abc", "251", 65_536))
        assertFalse(pin.admit("abc", "251", 65_536))
        assertTrue(pin.admit("abc", "251", 0))
        assertTrue(pin.admit("abc", "251", 65_536))
    }
}
```
These test the rules only, not Media3. The phone test below proves the behaviour.

## Step 2: 403 (experiment, measure it)
data/StreamResolver.kt L430-440 tries VisionOS first after JioSaavn. NewPipe issue
TeamNewPipe/NewPipe#13824 (open) reports VisionOS 403 about 59 s into playback.
Swap the order to ANDROID_VR -> NewPipe -> VisionOS (move the L430-432 block below L440), and add
playback position + HTTP code + client to the onPlayerError log. Never log full URLs.
Also check the official NewPipeExtractor releases for a newer 403 fix. No unofficial forks.
Keep the change only if 403 count goes down on the phone.

## Step 3: unexpected pause
a) playback/PlaybackHealingLadder.kt: `skipped` never expires. Add `var skippedAtMs: Long = 0L` to
   SongLadderState; set it next to `state.skipped = true` (L196); and in handleFailure use:
```kotlin
var state = getSongState(videoId)
if (state.skipped && clock.currentTimeMillis() - state.skippedAtMs > 5 * 60_000L) {
    songStates.remove(videoId)
    state = getSongState(videoId)
}
```
b) PlaybackService.kt L849-850: the circuit breaker calls exo.pause() after 3 failed songs.
   Keep it, but add DiagnosticsLogger.w("PauseReason", "circuit_breaker") before it, and log
   playWhenReady=false with its reason in onPlayWhenReadyChanged. Fix other pause paths only after
   the log shows which one fires.

## Phone acceptance
1. Play 20 songs alternating JioSaavn and YouTube-only.
2. Stop half of them midway, force-close the app, play them again.
3. Seek inside 5 YouTube songs.
4. Airplane mode: a fully played song still plays.
Pass: 0 source errors, 0 pauses you did not cause. Report every failure with client, HTTP code, log.

## Report format
Files changed, git diff --stat, test output, build result, what only the phone can show.
