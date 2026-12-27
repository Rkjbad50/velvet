package com.velvet.app.playback

import com.velvet.app.data.Song

/**
 * Clean, deterministic single-source queue engine modeled on ytm-rs (Aeri) / Vivi Music.
 *
 * Pure Kotlin (no Android framework dependencies) so every invariant is unit-testable on JVM.
 */
data class YtQueueSnapshot(
    val current: Song? = null,
    val userQueue: List<Song> = emptyList(),
    val upNext: List<Song> = emptyList(),
    val history: List<Song> = emptyList(),
    val repeatMode: RepeatMode = RepeatMode.OFF,
    val shuffleMode: ShuffleMode = ShuffleMode.OFF,
    val seedId: String? = null,
    val continuationToken: String? = null,
) {
    val upcoming: List<Song> get() = userQueue + upNext
    val totalUpcomingCount: Int get() = userQueue.size + upNext.size
}

object YtQueueEngine {
    const val DEFAULT_MIN_UPCOMING = 15
    const val DEFAULT_MIN_FRESH_BEFORE_ROTATE = 5
    const val MAX_HISTORY = 50
    const val RECENT_HISTORY_DEDUPE = 12

    fun start(
        songs: List<Song>,
        startIndex: Int = 0,
        shuffled: Boolean = false,
        repeatMode: RepeatMode = RepeatMode.OFF,
    ): YtQueueSnapshot {
        if (songs.isEmpty()) return YtQueueSnapshot(repeatMode = repeatMode)
        val safeIdx = startIndex.coerceIn(songs.indices)
        val current = songs[safeIdx]
        val before = songs.subList(0, safeIdx).takeLast(MAX_HISTORY)
        val after = songs.subList(safeIdx + 1, songs.size)
        val upNext = if (shuffled) after.shuffled() else after
        return YtQueueSnapshot(
            current = current,
            userQueue = emptyList(),
            upNext = upNext,
            history = before,
            repeatMode = repeatMode,
            shuffleMode = if (shuffled) ShuffleMode.STANDARD else ShuffleMode.OFF,
            seedId = current.id,
            continuationToken = null,
        )
    }

    fun needsRefill(
        snapshot: YtQueueSnapshot,
        autoplayEnabled: Boolean,
        minUpcoming: Int = DEFAULT_MIN_UPCOMING,
    ): Boolean = autoplayEnabled && snapshot.current != null && snapshot.upNext.size < minUpcoming

    fun shouldRotateSeed(
        freshCount: Int,
        tailSeedId: String?,
        currentSeedId: String?,
        minFreshThreshold: Int = DEFAULT_MIN_FRESH_BEFORE_ROTATE,
    ): Boolean =
        freshCount < minFreshThreshold &&
            !tailSeedId.isNullOrBlank() &&
            tailSeedId != currentSeedId

    fun appendAutoplay(
        snapshot: YtQueueSnapshot,
        candidates: List<Song>,
        maxAppend: Int = 25,
        dismissedIds: Set<String> = emptySet(),
    ): YtQueueSnapshot {
        if (candidates.isEmpty() || maxAppend <= 0) return snapshot
        val existing = buildSet {
            snapshot.current?.id?.let(::add)
            snapshot.userQueue.forEach { add(it.id) }
            snapshot.upNext.forEach { add(it.id) }
            snapshot.history.takeLast(RECENT_HISTORY_DEDUPE).forEach { add(it.id) }
            addAll(dismissedIds)
        }
        val fresh = candidates
            .asSequence()
            .filter { it.id.isNotBlank() && it.id !in existing }
            .distinctBy { it.id }
            .take(maxAppend)
            .toList()
        if (fresh.isEmpty()) return snapshot
        return snapshot.copy(upNext = snapshot.upNext + fresh)
    }

    fun advance(snapshot: YtQueueSnapshot, manual: Boolean = false): YtQueueSnapshot {
        val cur = snapshot.current ?: return snapshot
        if (!manual && snapshot.repeatMode == RepeatMode.ONE) {
            return snapshot
        }
        val newHistory = (snapshot.history + cur).takeLast(MAX_HISTORY)
        return when {
            snapshot.userQueue.isNotEmpty() -> snapshot.copy(
                current = snapshot.userQueue.first(),
                userQueue = snapshot.userQueue.drop(1),
                history = newHistory,
            )
            snapshot.upNext.isNotEmpty() -> snapshot.copy(
                current = snapshot.upNext.first(),
                upNext = snapshot.upNext.drop(1),
                history = newHistory,
            )
            snapshot.repeatMode == RepeatMode.ALL && newHistory.isNotEmpty() -> snapshot.copy(
                current = newHistory.first(),
                upNext = newHistory.drop(1),
                history = emptyList(),
            )
            else -> snapshot
        }
    }

    fun previous(snapshot: YtQueueSnapshot, positionMs: Long = 0L, restartThresholdMs: Long = 3_000L): Pair<YtQueueSnapshot, Boolean> {
        val cur = snapshot.current ?: return snapshot to false
        if (positionMs > restartThresholdMs || snapshot.history.isEmpty()) {
            return snapshot to true
        }
        val prev = snapshot.history.last()
        return snapshot.copy(
            current = prev,
            upNext = listOf(cur) + snapshot.upNext,
            history = snapshot.history.dropLast(1),
        ) to false
    }

    fun enqueueUser(snapshot: YtQueueSnapshot, song: Song): YtQueueSnapshot {
        if (song.id.isBlank()) return snapshot
        return snapshot.copy(userQueue = snapshot.userQueue + song)
    }

    fun playNextUser(snapshot: YtQueueSnapshot, song: Song): YtQueueSnapshot {
        if (song.id.isBlank()) return snapshot
        return snapshot.copy(userQueue = listOf(song) + snapshot.userQueue)
    }
}
