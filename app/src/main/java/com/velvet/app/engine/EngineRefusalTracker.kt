/*
 * Copyright (C) 2026 Aeri Mobile contributors (https://github.com/grapedjuice/aeri-mobile)
 * Adapted for VELVET under GNU General Public License v3.0 (GPL-3.0).
 *
 * Refusal tracking, FailedSongs, and NetworkWait ported from Aeri Mobile's
 * StreamResolver.kt, FailedSongs.kt, and NetworkWait.kt.
 */
package com.velvet.app.engine

import java.util.concurrent.ConcurrentHashMap

/**
 * Tracks HTTP 403/410 refusals per `(songId, source)`:
 * - 1st refusal on a source: allowed one fresh URL retry (returns `false` for blocked, caller refreshes).
 * - 2nd refusal on the same source: remembered for 10 minutes so the next source is picked instead.
 */
internal class EngineRefusalTracker(
    private val clockMs: () -> Long = { System.currentTimeMillis() },
    private val blockDurationMs: Long = REFUSAL_TTL_MS,
) {
    private val firstRefusal = ConcurrentHashMap<String, Boolean>()
    private val blockedUntil = ConcurrentHashMap<String, Long>()

    /**
     * Records a 403/410 refusal for `(songId, source)`.
     * Returns `true` if this source should be **refreshed once** (first refusal),
     * or `false` if it is now **blocked for 10 minutes** (second refusal — switch source).
     */
    fun onRefusal(songId: String, source: String): Boolean {
        val key = "$songId|$source"
        if (firstRefusal.putIfAbsent(key, true) == null) {
            return true
        }
        blockedUntil[key] = clockMs() + blockDurationMs
        firstRefusal.remove(key)
        return false
    }

    fun isBlocked(songId: String, source: String): Boolean {
        val key = "$songId|$source"
        val until = blockedUntil[key] ?: return false
        if (clockMs() < until) return true
        blockedUntil.remove(key)
        firstRefusal.remove(key)
        return false
    }

    fun onSucceeded(songId: String, source: String) {
        val key = "$songId|$source"
        firstRefusal.remove(key)
        blockedUntil.remove(key)
    }

    companion object {
        const val REFUSAL_TTL_MS: Long = 10L * 60L * 1000L // 10 minutes
    }
}

/**
 * Exact retry & consecutive-skip rules adapted from Aeri Mobile's `FailedSongs.kt`.
 */
internal class EngineFailedSongs {
    private val tries = HashMap<String, Int>()
    private var skipped = 0
    private var skipping = false

    /**
     * Returns `true` if the song should be retried.
     * [otherStream]: switching to a different source after a refusal does not count against [maxRetries].
     */
    fun again(id: String, otherStream: Boolean, maxRetries: Int = MAX_STREAM_RETRIES): Boolean {
        if (otherStream) return true
        val n = (tries[id] ?: 0) + 1
        tries[id] = n
        return n <= maxRetries
    }

    fun loaded(id: String) {
        tries.remove(id)
        skipping = false
    }

    /** Returns `true` to skip to the next song, or `false` to pause after [MAX_SKIPS] consecutive failures. */
    fun skip(hasNext: Boolean): Boolean {
        skipped++
        if (skipped >= MAX_SKIPS) {
            stopped()
            return false
        }
        skipping = hasNext
        return true
    }

    fun songChanged() {
        if (!skipping) skipped = 0
    }

    fun stopped() {
        skipped = 0
        skipping = false
    }

    companion object {
        const val MAX_STREAM_RETRIES = 2
        const val MAX_NETWORK_RETRIES = 5
        const val NETWORK_RETRY_DELAY_MS = 2_000L
        const val MAX_SKIPS = 3
    }
}

/**
 * Tracks playback paused for lack of network (adapted from Aeri Mobile's `NetworkWait.kt`).
 * Resumes only if the user was waiting for playback when the network dropped.
 */
internal class EngineNetworkWait {
    @Volatile
    var isWaiting: Boolean = false
        private set

    fun failed(wasPlaying: Boolean) {
        isWaiting = wasPlaying
    }

    fun over() {
        isWaiting = false
    }

    fun onNetworkBack(playRequested: Boolean): Boolean {
        val shouldStart = isWaiting || playRequested
        isWaiting = false
        return shouldStart
    }
}
