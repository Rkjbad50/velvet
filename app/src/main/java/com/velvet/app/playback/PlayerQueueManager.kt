package com.velvet.app.playback

import com.velvet.app.data.Song
import com.velvet.app.data.isDuplicateOf
import com.velvet.app.data.isSameTrackAs
import com.velvet.app.diagnostics.DiagnosticsLogger
import com.velvet.app.recommendation.features.TrackFeatureRepository
import com.velvet.app.recommendation.filtering.SessionConsistency
import com.velvet.app.recommendation.identity.RecordingIdentityResolver
import com.velvet.app.recommendation.model.SessionContract
import com.velvet.app.recommendation.vibe.ArtistLanguageProfile
import java.util.Random
import java.util.UUID

enum class ShuffleMode {
    OFF,
    STANDARD,
    SMART,
}

enum class RepeatMode {
    OFF,
    ALL,
    ONE,
}

enum class ReconcileOutcome {
    NO_OP,
    ADVANCED_USER_QUEUE,
    ADVANCED_UP_NEXT,
    MOVED_FROM_HISTORY,
    ADOPTED_UNKNOWN,
}

data class ReconcileResult(
    val state: QueueState,
    val outcome: ReconcileOutcome,
    val passedOverItems: List<QueueItem> = emptyList(),
)

enum class QueueSourceType {
    USER_MANUAL,
    AUTO_SUGGESTED,
    CONTEXT,
}

/**
 * A single queue item with a stable unique ID (UUID) so that swipe/move/remove/reorder
 * actions always target the exact item without depending on shifting list indices.
 */
data class QueueItem(
    val song: Song,
    val qid: String = UUID.randomUUID().toString(),
    val isSmartRecommended: Boolean = false,
    val sourceType: QueueSourceType = if (isSmartRecommended) QueueSourceType.AUTO_SUGGESTED else QueueSourceType.CONTEXT,
)

/**
 * Immutable single source of truth for the playback queue.
 *
 * Rules:
 * - Every QueueItem has a unique qid (UUID). The same song may appear twice with different qids.
 *   ALL mutations use qid, NEVER list index.
 * - Play order = current, then userQueue (all), then upNext.
 * - UI shows exactly: "Now Playing" (current), "Next in Queue" (userQueue),
 *   "Next from <source>" (upNext). history is NEVER rendered above Now Playing.
 */
data class QueueState(
    val sourceList: List<QueueItem> = emptyList(),   // original playlist/album order
    val history: List<QueueItem> = emptyList(),      // already played (NEVER shown above Now Playing)
    val current: QueueItem? = null,
    val userQueue: List<QueueItem> = emptyList(),    // manual "Add to queue" / "Play next"
    val upNext: List<QueueItem> = emptyList(),       // context order (shuffled or not), only items AFTER current
    val shuffleMode: ShuffleMode = ShuffleMode.OFF,
    val repeatMode: RepeatMode = RepeatMode.OFF,
    val autoplayOn: Boolean = true,
    val removedSongIds: Set<String> = emptySet(),
    val removedGroupIds: Set<String> = emptySet(),
    val removedRecordingIds: Set<String> = emptySet(),
) {
    /**
     * Visible Queue for UI:
     * Contains current (if present, tagged with qid = "current"), followed by userQueue items, followed by upNext items.
     * History is NEVER included here.
     */
    val visibleQueue: List<QueueItem>
        get() = listOfNotNull(current?.copy(qid = "current")) + userQueue + upNext

    val shuffle: Boolean get() = shuffleMode != ShuffleMode.OFF
    val isSmartShuffle: Boolean get() = shuffleMode == ShuffleMode.SMART

    /** Returns true if [song] (or its canonical composition/recording) was removed in this session. */
    fun isRemoved(song: Song): Boolean {
        if (removedSongIds.isEmpty() && removedGroupIds.isEmpty() && removedRecordingIds.isEmpty()) {
            return false
        }
        if (song.id.isNotBlank() && song.id in removedSongIds) return true
        val gid = SongIdentity.canonicalGroupId(song)
        if (gid.isNotBlank() && gid in removedGroupIds) return true
        val recId = RecordingIdentityResolver.resolve(song).canonicalRecordingId
        if (recId.isNotBlank() && recId in removedRecordingIds) return true
        return false
    }
}

/**
 * Pure-Kotlin QueueManager for VELVET.
 * Exposes pure functions returning a new [QueueState], making it 100% unit-testable
 * without Android framework dependencies.
 */
class QueueManager(
    initialState: QueueState = QueueState(),
    private val syncWithDismissedRegistry: Boolean = false,
) {
    @Volatile
    var state: QueueState = initialState
        private set

    @Volatile
    var queueVersion: Long = 0L
        private set

    @Volatile
    private var sessionContractGate: ((Song) -> Boolean)? = null

    /**
     * Fired once per real track change with the outgoing and incoming song ids. Used to learn
     * which tracks users actually let follow each other. Null until something subscribes.
     */
    var onTrackTransition: ((fromId: String, toId: String, playedMs: Long, durationMs: Long) -> Unit)? = null

    /** Optional provider for the outgoing track's playback position in milliseconds. */
    var lastKnownPositionProvider: (() -> Long)? = null

    private val dismissedObserver: ((Song) -> Unit)? = if (syncWithDismissedRegistry) {
        { song -> markRemoved(song) }
    } else {
        null
    }

    init {
        dismissedObserver?.let { DismissedTrackRegistry.addObserver(it) }
    }

    private val stateLock = Any()

    /** Update current state atomically via a pure transformation function. */
    fun update(transform: (QueueState) -> QueueState): QueueState {
        var transitionFrom: Song? = null
        var transitionTo: Song? = null
        val resultingState = synchronized(stateLock) {
            val before = state
            val nextState = transform(before)
            if (nextState != before) {
                state = nextState
                queueVersion++
                val from = before.current?.song
                val to = nextState.current?.song
                if (from != null && to != null && from.id != to.id) {
                    transitionFrom = from
                    transitionTo = to
                }
            }
            state
        }
        val from = transitionFrom
        val to = transitionTo
        if (from != null && to != null) {
            val playedMs = (lastKnownPositionProvider?.invoke() ?: 0L).coerceAtLeast(0L)
            onTrackTransition?.invoke(
                from.id,
                to.id,
                playedMs,
                from.durationSec.toLong().coerceAtLeast(0L) * 1000L,
            )
        }
        return resultingState
    }

    // Instance convenience delegates
    fun start(songs: List<Song>, startIndex: Int = 0, shuffled: Boolean = false, rng: Random = Random()) {
        if (songs.isNotEmpty() && syncWithDismissedRegistry) DismissedTrackRegistry.clear()
        update { Companion.start(it, songs, startIndex, shuffled, rng = rng) }
    }

    fun advance(manual: Boolean = false, rng: Random = Random()): Song? {
        var nextSong: Song? = null
        update {
            val newState = Companion.advance(it, manual, rng)
            nextSong = newState.current?.song
            newState
        }
        return nextSong
    }

    fun previous(positionMs: Long = 0L): Song? {
        var prevSong: Song? = null
        update {
            val (newState, restarted) = Companion.previous(it, positionMs)
            prevSong = if (restarted) null else newState.current?.song
            newState
        }
        return prevSong
    }

    fun playNext(song: Song) {
        update { Companion.playNext(it, song) }
    }

    fun playNext(item: QueueItem) {
        update { Companion.playNext(it, item) }
    }

    fun playNext(qid: String): Boolean {
        var found = false
        update {
            val newState = Companion.moveToTop(it, qid)
            found = newState.userQueue.firstOrNull()?.qid == qid
            newState
        }
        return found
    }

    fun enqueue(song: Song): Boolean {
        var added = false
        update {
            val (newState, success) = Companion.enqueue(it, song)
            added = success
            newState
        }
        return added
    }

    fun addToQueue(song: Song) {
        update { Companion.addToQueue(it, song) }
    }

    fun addToQueue(item: QueueItem) {
        update { Companion.addToQueue(it, item) }
    }

    fun moveToTop(qid: String): Boolean {
        var moved = false
        update {
            val (newState, success) = Companion.moveToTopWithResult(it, qid)
            moved = success
            newState
        }
        return moved
    }

    fun clearUserQueue(): Boolean {
        var cleared = false
        update {
            val (newState, didClear) = Companion.clearUserQueue(it)
            cleared = didClear
            newState
        }
        return cleared
    }

    fun removeItems(qids: Collection<String>): List<QueueItem> {
        if (qids.isEmpty()) return emptyList()
        var removedItems: List<QueueItem> = emptyList()
        update {
            val (newState, removed) = Companion.removeItemsWithResult(it, qids.toSet())
            removedItems = removed
            newState
        }
        if (syncWithDismissedRegistry) {
            for (item in removedItems) {
                if (!DismissedTrackRegistry.isDismissed(item.song)) {
                    DismissedTrackRegistry.recordDismissal(item)
                }
            }
        }
        return removedItems
    }

    fun moveToUserQueue(qids: Collection<String>): Int {
        if (qids.isEmpty()) return 0
        var movedCount = 0
        update {
            val (newState, count) = Companion.moveToUserQueueWithResult(it, qids.toSet())
            movedCount = count
            newState
        }
        return movedCount
    }

    fun removeItem(qid: String): Boolean {
        var removed = false
        var removedUpcomingSong: Song? = null
        update {
            if (qid != "current" && qid != it.current?.qid) {
                removedUpcomingSong = (
                    it.userQueue.find { item -> item.qid == qid }
                        ?: it.upNext.find { item -> item.qid == qid }
                    )?.song
            }
            val (newState, success) = Companion.removeWithResult(it, qid)
            removed = success
            newState
        }
        val songToRecord = removedUpcomingSong
        if (removed && syncWithDismissedRegistry && songToRecord != null && !DismissedTrackRegistry.isDismissed(songToRecord)) {
            DismissedTrackRegistry.recordDismissal(songToRecord)
        }
        return removed
    }

    fun markRemoved(song: Song) {
        update { Companion.markRemoved(it, song) }
    }

    fun remove(qid: String): Boolean = removeItem(qid)

    @Deprecated("Index-based queue mutations are deprecated. Use removeItem(qid).", ReplaceWith("removeItem(qid)"))
    fun removeAt(index: Int): Boolean {
        val qid = state.upNext.getOrNull(index)?.qid ?: state.userQueue.getOrNull(index)?.qid ?: return false
        return removeItem(qid)
    }

    @Deprecated("Index-based queue mutations are deprecated. Use moveToTop(qid) or reorder methods.", ReplaceWith("reorderUpNext(fromIndex, toIndex)"))
    fun move(fromIndex: Int, toIndex: Int) {
        reorderUpNext(fromIndex, toIndex)
    }

    @Deprecated("Index-based queue jumps are deprecated. Use jumpToQid(qid).", ReplaceWith("jumpToQid(qid)"))
    fun playAtIndex(index: Int): Song? {
        val qid = state.upNext.getOrNull(index)?.qid ?: return null
        return jumpToQid(qid)
    }

    fun reorderUserQueue(fromIndex: Int, toIndex: Int) {
        update { Companion.reorderUserQueue(it, fromIndex, toIndex) }
    }

    fun reorderUpNext(fromIndex: Int, toIndex: Int) {
        update { Companion.reorderUpNext(it, fromIndex, toIndex) }
    }

    /**
     * Reorders an item identified by [qid] to [newPosition] within its own section (userQueue or upNext).
     * Rejects moves if [isLocked] is true or [qid] is current/invalid or position is unchanged.
     */
    fun reorder(qid: String, newPosition: Int, isLocked: Boolean = false): Boolean {
        if (isLocked) return false
        var moved = false
        update {
            val (newState, success) = Companion.reorder(it, qid, newPosition)
            moved = success
            newState
        }
        return moved
    }

    fun enableShuffle(mode: ShuffleMode = ShuffleMode.STANDARD, allowSmartShuffle: Boolean = true, rng: Random = Random()): ShuffleMode {
        update { Companion.enableShuffle(it, mode, allowSmartShuffle, rng) }
        return state.shuffleMode
    }

    fun disableShuffle(): ShuffleMode {
        update { Companion.disableShuffle(it) }
        return state.shuffleMode
    }

    fun setShuffleMode(mode: ShuffleMode, allowSmartShuffle: Boolean = true, rng: Random = Random()): ShuffleMode {
        update { Companion.setShuffleMode(it, mode, allowSmartShuffle, rng) }
        return state.shuffleMode
    }

    fun toggleShuffle(allowSmartShuffle: Boolean = true, rng: Random = Random()): Boolean {
        update { Companion.toggleShuffle(it, allowSmartShuffle, rng) }
        return state.shuffle
    }

    fun cycleShuffleMode(allowSmartShuffle: Boolean = true, rng: Random = Random()): ShuffleMode {
        update { Companion.cycleShuffleMode(it, allowSmartShuffle, rng) }
        return state.shuffleMode
    }

    fun setRepeatMode(mode: RepeatMode): RepeatMode {
        update { Companion.setRepeatMode(it, mode) }
        return state.repeatMode
    }

    fun cycleRepeatMode(): RepeatMode {
        update { Companion.cycleRepeatMode(it) }
        return state.repeatMode
    }

    fun setAutoplay(enabled: Boolean) {
        update { Companion.setAutoplay(it, enabled) }
    }

    /** Removes pre-populated unplayed AUTO_SUGGESTED items while keeping manual & context queue items intact. */
    fun clearAutoSuggestedUpcoming(): Int {
        var removedCount = 0
        update { current ->
            val (nextState, removed) = Companion.clearAutoSuggestedUpcoming(current)
            removedCount = removed
            nextState
        }
        return removedCount
    }

    /**
     * Freezes the admission policy for all generated additions. Passing null clears the lock;
     * manual user queue actions are never routed through this gate.
     */
    fun setSessionContract(
        contract: SessionContract?,
        featureRepository: TrackFeatureRepository,
        artistLanguageMap: Map<String, ArtistLanguageProfile> = emptyMap(),
    ) {
        sessionContractGate = if (contract == null) {
            null
        } else {
            { song -> SessionConsistency.matchesContract(song, contract, featureRepository, artistLanguageMap) }
        }
    }

    fun appendRadioSongs(songs: List<Song>) {
        update { Companion.appendAutoplay(it, songs, gate = sessionContractGate) }
    }

    fun appendAutoplay(songs: List<Song>) {
        update { Companion.appendAutoplay(it, songs, gate = sessionContractGate) }
    }

    /**
     * Mirrors upcoming songs directly from the authoritative ExoPlayer timeline into UI state
     * so `userQueue` and `upNext` match `[curIdx + 1 until count]` 1-to-1 (no stale carry-over
     * across song changes, no `sessionContractGate` rejection).
     */
    fun mirrorUpcomingFromEngine(items: List<Pair<Song, QueueSourceType>>, smartIds: Set<String> = emptySet()): Boolean {
        var changed = false
        update { current ->
            val (next, didChange) = Companion.mirrorUpcomingFromEngine(current, items, smartIds)
            changed = didChange
            next
        }
        return changed
    }

    /** Atomically replaces `upNext` with woven Smart Shuffle tracks (`EngineOrigin.Smart`). */
    fun replaceUpNextFromSmartShuffle(woven: List<com.velvet.app.engine.SmartShuffleEngine.WovenTrack>) {
        update { state ->
            val nextUpNext = woven.map { entry ->
                QueueItem(
                    song = entry.song,
                    isSmartRecommended = entry.isSmart,
                    sourceType = if (entry.isSmart) QueueSourceType.AUTO_SUGGESTED else QueueSourceType.CONTEXT,
                )
            }
            state.copy(upNext = nextUpNext)
        }
    }

    /** Removes all Smart Shuffle injected tracks while keeping original playlist & user queue intact. */
    fun stripSmartItems(): Int {
        var removed = 0
        update { state ->
            val kept = state.upNext.filterNot { it.isSmartRecommended }
            removed = state.upNext.size - kept.size
            if (removed == 0) state else state.copy(upNext = kept)
        }
        return removed
    }

    /** Removes upcoming `AUTO_SUGGESTED` items matching a skipped track's artist/vibe while keeping `USER_MANUAL` & `CONTEXT` items intact. */
    fun pruneAutoSuggestedOnEarlySkip(skippedSong: Song): Int {
        var prunedCount = 0
        update { current ->
            val (nextState, removed) = Companion.pruneAutoSuggestedOnEarlySkip(current, skippedSong)
            prunedCount = removed
            nextState
        }
        return prunedCount
    }

    /**
     * Reconciles this queue state to [playerSongId] as the authoritative playing track reported by ExoPlayer.
     * Moves any skipped-over tracks cleanly into history without duplicating or dropping upcoming tracks.
     */
    fun reconcileTo(playerSongId: String, playerSong: Song? = null): ReconcileResult {
        var captured: ReconcileResult? = null
        update { currentState ->
            val res = Companion.reconcileTo(currentState, playerSongId, playerSong)
            captured = res
            res.state
        }
        return captured ?: ReconcileResult(state, ReconcileOutcome.NO_OP)
    }

    fun injectSmartRecommendations(recommendations: List<Song>, rng: Random = Random()) {
        update { Companion.injectSmartRecommendations(it, recommendations, rng, gate = sessionContractGate) }
    }

    fun jumpToQid(qid: String): Song? {
        var targetSong: Song? = null
        update {
            val newState = Companion.jumpToQid(it, qid)
            if (newState.current?.qid == qid || newState.current?.song?.id == it.upNext.find { item -> item.qid == qid }?.song?.id) {
                targetSong = newState.current?.song
            }
            newState
        }
        return targetSong
    }

    fun clearUpcoming(clearRemoved: Boolean = false) {
        if (clearRemoved && syncWithDismissedRegistry) DismissedTrackRegistry.clear()
        update { Companion.clearUpcoming(it, clearRemoved = clearRemoved) }
    }

    fun clearRemoved() {
        if (syncWithDismissedRegistry) DismissedTrackRegistry.clear()
        update { Companion.clearRemoved(it) }
    }

    fun clear() {
        if (syncWithDismissedRegistry) DismissedTrackRegistry.clear()
        update { Companion.clear(it) }
    }

    fun restore(saved: PersistedPlaybackState, allowSmartShuffle: Boolean = false) {
        update { Companion.restore(it, saved, allowSmartShuffle) }
    }

    /**
     * Updates cached artwork for [songId] across current, upcoming, userQueue, sourceList, and
     * history without altering playback indices, queue IDs, or active playback.
     */
    fun updateSongArtwork(
        songId: String,
        thumbUrl: String,
        albumArtFallback: String? = null,
        markSquareArtwork: Boolean = false,
    ): Boolean {
        if (songId.isBlank() || thumbUrl.isBlank()) return false
        var changed = false
        update { st ->
            fun patchItem(item: QueueItem): QueueItem {
                if (item.song.id != songId) return item
                val merged = CoverArtResolver.mergeTrackArtwork(
                    existingTrackThumb = item.song.thumb,
                    candidateTrackThumb = thumbUrl,
                    albumThumb = albumArtFallback,
                    videoId = songId,
                )
                if (merged == null || merged == item.song.thumb) return item
                changed = true
                return item.copy(
                    song = item.song.copy(
                        thumb = merged,
                        hasSquareArtwork = item.song.hasSquareArtwork || markSquareArtwork || CoverArtResolver.isSquareHostedThumb(merged),
                    ),
                )
            }
            val newCurrent = st.current?.let(::patchItem)
            val newUserQueue = st.userQueue.map(::patchItem)
            val newUpNext = st.upNext.map(::patchItem)
            val newSource = st.sourceList.map(::patchItem)
            val newHistory = st.history.map(::patchItem)
            if (!changed) st else st.copy(
                current = newCurrent,
                userQueue = newUserQueue,
                upNext = newUpNext,
                sourceList = newSource,
                history = newHistory,
            )
        }
        return changed
    }

    // Properties for UI and test callers
    val current: Song? get() = state.current?.song
    val history: List<Song> get() = state.history.map { it.song }
    val userQueue: List<QueueItem> get() = state.userQueue
    val upNext: List<QueueItem> get() = state.upNext
    val sourceList: List<Song> get() = state.sourceList.map { it.song }
    val shuffleMode: ShuffleMode get() = state.shuffleMode
    val repeatMode: RepeatMode get() = state.repeatMode
    val shuffle: Boolean get() = state.shuffle
    val isSmartShuffle: Boolean get() = state.isSmartShuffle
    val visibleQueue: List<QueueItem> get() = state.visibleQueue

    companion object {
        /**
         * Initialize playback with a list of songs from a playlist or album context.
         * If [shuffled] is true:
         * - current becomes the tapped song at [startIndex]
         * - history is empty
         * - upNext is a shuffled rest of the songs (excluding current)
         * - NOTHING appears above Now Playing!
         */
        fun start(
            state: QueueState,
            songs: List<Song>,
            startIndex: Int = 0,
            shuffled: Boolean = false,
            autoplayOn: Boolean = state.autoplayOn,
            repeatMode: RepeatMode = state.repeatMode,
            rng: Random = Random(),
        ): QueueState {
            if (songs.isEmpty()) return state
            val items = songs.map { QueueItem(it) }
            val safeIndex = startIndex.coerceIn(0, items.size - 1)
            val currentItem = items[safeIndex]

            val targetShuffleMode = if (shuffled) ShuffleMode.STANDARD else ShuffleMode.OFF
            val upNextItems = if (shuffled) {
                val rest = items.filter { it.qid != currentItem.qid }
                fisherYatesShuffle(rest, rng)
            } else {
                items.drop(safeIndex + 1)
            }

            return QueueState(
                sourceList = items,
                history = emptyList(),
                current = currentItem,
                userQueue = emptyList(),
                upNext = upNextItems,
                shuffleMode = targetShuffleMode,
                repeatMode = repeatMode,
                autoplayOn = autoplayOn,
            )
        }

        /**
         * Advance to the next song in playback order:
         * Order: current -> userQueue (in order) -> upNext (in order).
         * Old current moves to history.
         * If repeat ALL and queue ends: rebuild upNext from sourceList (reshuffled if shuffle on).
         * If repeat ONE: auto-advance replays current; manual Next advances to next song.
         */
        fun advance(state: QueueState, manual: Boolean = false, rng: Random = Random()): QueueState {
            val oldCurrent = state.current ?: return state

            // Repeat ONE: auto-advance replays current; manual Next still advances
            if (state.repeatMode == RepeatMode.ONE && !manual) {
                return state
            }

            val newHistory = state.history + oldCurrent

            // 1. Check userQueue first
            if (state.userQueue.isNotEmpty()) {
                val next = state.userQueue.first()
                return state.copy(
                    history = newHistory,
                    current = next,
                    userQueue = state.userQueue.drop(1),
                )
            }

            // 2. Check upNext next
            if (state.upNext.isNotEmpty()) {
                val next = state.upNext.first()
                return state.copy(
                    history = newHistory,
                    current = next,
                    upNext = state.upNext.drop(1),
                )
            }

            // 3. Queue is exhausted
            if (state.repeatMode == RepeatMode.ALL && state.sourceList.isNotEmpty()) {
                val items = state.sourceList
                    .filterNot { state.isRemoved(it.song) }
                    .map { QueueItem(it.song) }
                if (items.isNotEmpty()) {
                    return if (state.shuffleMode != ShuffleMode.OFF) {
                        val shuffled = fisherYatesShuffle(items, rng)
                        val next = shuffled.first()
                        state.copy(
                            history = emptyList(),
                            current = next,
                            userQueue = emptyList(),
                            upNext = shuffled.drop(1),
                        )
                    } else {
                        val next = items.first()
                        state.copy(
                            history = emptyList(),
                            current = next,
                            userQueue = emptyList(),
                            upNext = items.drop(1),
                        )
                    }
                }
            }

            // Ended, no more tracks in queue
            return state.copy(
                history = newHistory,
                current = null,
                userQueue = emptyList(),
                upNext = emptyList(),
            )
        }

        /**
         * Previous song action:
         * If position > 3 seconds: restart current song (returned as Pair(state, restarted = true)).
         * If history is empty: restart current song.
         * Else: pop last from history as new current, and push old current to front of upNext.
         */
        fun previous(state: QueueState, positionMs: Long = 0L): Pair<QueueState, Boolean> {
            val currentItem = state.current
            if (positionMs > 3000L || state.history.isEmpty() || currentItem == null) {
                return Pair(state, true) // Restart current track
            }

            val previousIndex = state.history.indexOfLast { !state.isRemoved(it.song) }
            if (previousIndex < 0) {
                return Pair(state, true) // Only removed history remains; restart current track
            }
            val newCurrent = state.history[previousIndex]
            val newHistory = state.history.take(previousIndex)
            val newUpNext = listOf(currentItem) + state.upNext

            val newState = state.copy(
                history = newHistory,
                current = newCurrent,
                upNext = newUpNext,
            )
            return Pair(newState, false)
        }

        /**
         * Reconciles [state] to the authoritative [playerSongId] currently playing in ExoPlayer:
         * - Same as current -> NO_OP (idempotent).
         * - Present anywhere in userQueue/upNext -> advances to that item and records skipped-over
         *   items cleanly into history in chronological order without duplication.
         * - Present in history -> restores playback position back to that history item.
         * - Unknown -> appends old current to history and adopts [playerSong] as current without
         *   discarding remaining upcoming queues.
         */
        fun reconcileTo(
            state: QueueState,
            playerSongId: String,
            playerSong: Song? = null,
        ): ReconcileResult {
            if (playerSongId.isBlank()) return ReconcileResult(state, ReconcileOutcome.NO_OP)
            if (state.current?.song?.id == playerSongId) {
                return ReconcileResult(state, ReconcileOutcome.NO_OP)
            }

            val userIdx = state.userQueue.indexOfFirst { it.song.id == playerSongId }
            if (userIdx >= 0) {
                val passedUser = state.userQueue.take(userIdx)
                val targetItem = state.userQueue[userIdx]
                val newState = state.copy(
                    history = state.history + listOfNotNull(state.current) + passedUser,
                    current = targetItem,
                    userQueue = state.userQueue.drop(userIdx + 1),
                )
                return ReconcileResult(newState, ReconcileOutcome.ADVANCED_USER_QUEUE, passedUser)
            }

            val upNextIdx = state.upNext.indexOfFirst { it.song.id == playerSongId }
            if (upNextIdx >= 0) {
                val passedUpcoming = state.userQueue + state.upNext.take(upNextIdx)
                val targetItem = state.upNext[upNextIdx]
                val newState = state.copy(
                    history = state.history + listOfNotNull(state.current) + passedUpcoming,
                    current = targetItem,
                    userQueue = emptyList(),
                    upNext = state.upNext.drop(upNextIdx + 1),
                )
                return ReconcileResult(newState, ReconcileOutcome.ADVANCED_UP_NEXT, passedUpcoming)
            }

            val historyIdx = state.history.indexOfLast { it.song.id == playerSongId }
            if (historyIdx >= 0) {
                val targetItem = state.history[historyIdx]
                val restoredUpcoming = (state.history.drop(historyIdx + 1) + listOfNotNull(state.current))
                    .filterNot { it.song.id == playerSongId }
                val newState = state.copy(
                    history = state.history.take(historyIdx),
                    current = targetItem,
                    userQueue = state.userQueue.filterNot { it.song.id == playerSongId },
                    upNext = restoredUpcoming + state.upNext.filterNot { it.song.id == playerSongId },
                )
                return ReconcileResult(newState, ReconcileOutcome.MOVED_FROM_HISTORY, emptyList())
            }

            val adoptedSong = playerSong ?: Song(id = playerSongId, title = "Unknown", artist = "")
            val adoptedItem = QueueItem(adoptedSong)
            val newState = state.copy(
                history = state.history + listOfNotNull(state.current),
                current = adoptedItem,
                userQueue = state.userQueue.filterNot { it.song.id == playerSongId },
                upNext = state.upNext.filterNot { it.song.id == playerSongId },
            )
            return ReconcileResult(newState, ReconcileOutcome.ADOPTED_UNKNOWN, emptyList())
        }

        /**
         * Add an item to play immediately after current ("Play next").
         * Inserted at userQueue index 0. User queue is NEVER shuffled.
         */
        fun playNext(state: QueueState, item: QueueItem): QueueState =
            state.copy(userQueue = listOf(item) + state.userQueue)

        fun playNext(state: QueueState, song: Song): QueueState =
            playNext(state, QueueItem(song))

        /**
         * Append an item to the end of userQueue ("Add to queue").
         */
        fun addToQueue(state: QueueState, item: QueueItem): QueueState =
            state.copy(userQueue = state.userQueue + item)

        fun addToQueue(state: QueueState, song: Song): QueueState =
            addToQueue(state, QueueItem(song, sourceType = QueueSourceType.USER_MANUAL))

        /**
         * Move item by qid to the top of userQueue (index 0).
         */
        fun moveToTop(state: QueueState, qid: String): QueueState = moveToTopWithResult(state, qid).first

        fun moveToTopWithResult(state: QueueState, qid: String): Pair<QueueState, Boolean> {
            if (qid == "current" || qid == state.current?.qid) return Pair(state, false)

            val inUserQueue = state.userQueue.find { it.qid == qid }
            if (inUserQueue != null) {
                val remaining = state.userQueue.filter { it.qid != qid }
                return Pair(state.copy(userQueue = listOf(inUserQueue.copy(sourceType = QueueSourceType.USER_MANUAL)) + remaining), true)
            }

            val inUpNext = state.upNext.find { it.qid == qid }
            if (inUpNext != null) {
                val remainingUpNext = state.upNext.filter { it.qid != qid }
                return Pair(
                    state.copy(
                        userQueue = listOf(inUpNext.copy(sourceType = QueueSourceType.USER_MANUAL, isSmartRecommended = false)) + state.userQueue,
                        upNext = remainingUpNext,
                    ),
                    true,
                )
            }

            return Pair(state, false)
        }

        /**
         * Enqueue a song to userQueue, rejecting duplicates of current or existing upcoming items.
         */
        fun enqueue(state: QueueState, song: Song): Pair<QueueState, Boolean> {
            if (state.current?.song?.isDuplicateOf(song) == true) return Pair(state, false)
            if (state.userQueue.any { it.song.isDuplicateOf(song) }) return Pair(state, false)
            if (state.upNext.any { it.song.isDuplicateOf(song) }) return Pair(state, false)

            val newItem = QueueItem(song, sourceType = QueueSourceType.USER_MANUAL)
            return Pair(state.copy(userQueue = state.userQueue + newItem), true)
        }

        /**
         * Remove an item by qid.
         * Spec: removing current = skip to next track.
         */
        fun remove(state: QueueState, qid: String): QueueState = removeWithResult(state, qid).first

        private fun withRemovedIdentifiers(state: QueueState, song: Song): QueueState {
            val nextSongIds = if (song.id.isNotBlank()) state.removedSongIds + song.id else state.removedSongIds
            val gid = SongIdentity.canonicalGroupId(song)
            val nextGroupIds = if (gid.isNotBlank()) state.removedGroupIds + gid else state.removedGroupIds
            val recId = RecordingIdentityResolver.resolve(song).canonicalRecordingId
            val nextRecIds = if (recId.isNotBlank()) state.removedRecordingIds + recId else state.removedRecordingIds
            return state.copy(
                removedSongIds = nextSongIds,
                removedGroupIds = nextGroupIds,
                removedRecordingIds = nextRecIds,
            )
        }

        fun markRemoved(state: QueueState, song: Song): QueueState {
            val withIds = withRemovedIdentifiers(state, song)
            return withIds.copy(
                sourceList = withIds.sourceList.filterNot { withIds.isRemoved(it.song) },
                upNext = withIds.upNext.filterNot { withIds.isRemoved(it.song) },
            )
        }

        fun removeWithResult(state: QueueState, qid: String): Pair<QueueState, Boolean> {
            if (qid == "current" || qid == state.current?.qid) {
                val removedCurrent = state.current?.song
                val marked = if (removedCurrent != null) markRemoved(state, removedCurrent) else state
                return Pair(advance(marked), true)
            }
            val targetItem = state.userQueue.find { it.qid == qid } ?: state.upNext.find { it.qid == qid }
                ?: return Pair(state, false)
            val withIds = withRemovedIdentifiers(state, targetItem.song)
            val newState = withIds.copy(
                sourceList = withIds.sourceList.filterNot { withIds.isRemoved(it.song) },
                userQueue = withIds.userQueue.filter { it.qid != qid },
                upNext = withIds.upNext.filter { it.qid != qid && !withIds.isRemoved(it.song) },
            )
            return Pair(newState, true)
        }

        fun clearUserQueue(state: QueueState): Pair<QueueState, Boolean> {
            if (state.userQueue.isEmpty()) return Pair(state, false)
            return Pair(state.copy(userQueue = emptyList()), true)
        }

        fun removeItemsWithResult(state: QueueState, qids: Set<String>): Pair<QueueState, List<QueueItem>> {
            val currentQid = state.current?.qid
            val targetQids = qids.filterTo(HashSet()) { it != "current" && it != currentQid }
            if (targetQids.isEmpty()) return Pair(state, emptyList())
            val matchedItems = (state.userQueue + state.upNext).filter { it.qid in targetQids }
            if (matchedItems.isEmpty()) return Pair(state, emptyList())
            var withIds = state
            for (item in matchedItems) {
                withIds = withRemovedIdentifiers(withIds, item.song)
            }
            val newState = withIds.copy(
                sourceList = withIds.sourceList.filterNot { withIds.isRemoved(it.song) },
                userQueue = withIds.userQueue.filter { it.qid !in targetQids },
                upNext = withIds.upNext.filter { it.qid !in targetQids && !withIds.isRemoved(it.song) },
            )
            return Pair(newState, matchedItems)
        }

        fun moveToUserQueueWithResult(state: QueueState, qids: Set<String>): Pair<QueueState, Int> {
            val currentQid = state.current?.qid
            val targetQids = qids.filterTo(HashSet()) { it != "current" && it != currentQid }
            if (targetQids.isEmpty()) return Pair(state, 0)
            val toMove = state.upNext.filter { it.qid in targetQids }
            if (toMove.isEmpty()) return Pair(state, 0)
            val remainingUpNext = state.upNext.filterNot { it.qid in targetQids }
            val newState = state.copy(
                userQueue = state.userQueue + toMove,
                upNext = remainingUpNext,
            )
            return Pair(newState, toMove.size)
        }

        /**
         * Reorder items within userQueue.
         */
        fun reorderUserQueue(state: QueueState, fromIndex: Int, toIndex: Int): QueueState {
            if (fromIndex !in state.userQueue.indices || toIndex !in state.userQueue.indices || fromIndex == toIndex) {
                return state
            }
            val list = state.userQueue.toMutableList()
            val item = list.removeAt(fromIndex)
            list.add(toIndex, item)
            return state.copy(userQueue = list)
        }

        /**
         * Reorder items within upNext.
         */
        fun reorderUpNext(state: QueueState, fromIndex: Int, toIndex: Int): QueueState {
            if (fromIndex !in state.upNext.indices || toIndex !in state.upNext.indices || fromIndex == toIndex) {
                return state
            }
            val list = state.upNext.toMutableList()
            val item = list.removeAt(fromIndex)
            list.add(toIndex, item)
            return state.copy(upNext = list)
        }

        /**
         * Reorder item by [qid] within its own section (userQueue or upNext) to [newPosition].
         * Bounds are clamped to the section's indices.
         * Returns (newState, true) if moved, or (state, false) if no-op or invalid qid.
         */
        fun reorder(state: QueueState, qid: String, newPosition: Int): Pair<QueueState, Boolean> {
            if (qid == "current" || qid == state.current?.qid) {
                return Pair(state, false)
            }
            val userIdx = state.userQueue.indexOfFirst { it.qid == qid }
            if (userIdx >= 0) {
                val target = newPosition.coerceIn(0, state.userQueue.size - 1)
                if (userIdx == target) return Pair(state, false)
                val list = state.userQueue.toMutableList()
                val item = list.removeAt(userIdx).copy(sourceType = QueueSourceType.USER_MANUAL)
                list.add(target, item)
                return Pair(state.copy(userQueue = list), true)
            }
            val upNextIdx = state.upNext.indexOfFirst { it.qid == qid }
            if (upNextIdx >= 0) {
                val target = newPosition.coerceIn(0, state.upNext.size - 1)
                if (upNextIdx == target) return Pair(state, false)
                val list = state.upNext.toMutableList()
                val item = list.removeAt(upNextIdx).copy(sourceType = QueueSourceType.USER_MANUAL, isSmartRecommended = false)
                list.add(target, item)
                return Pair(state.copy(upNext = list), true)
            }
            return Pair(state, false)
        }

        /**
         * Enable shuffle mode according to Spotify behavior:
         * - Current song is NEVER interrupted (pinned and keeps playing).
         * - userQueue is untouched.
         * - upNext = Fisher-Yates(sourceList minus current minus history minus userQueue).
         * - In standalone/autoplay playback: complete sourceList is guaranteed to track all upcoming items,
         *   preventing queue wipeout and ensuring upcoming songs are preserved and shuffled.
         * - Re-tap (OFF->ON): If pool.size >= 2 and result equals previous order, re-roll up to 5 times.
         * - In SMART mode: after Fisher-Yates, spread same-artist tracks apart.
         */
        fun enableShuffle(
            state: QueueState,
            mode: ShuffleMode = ShuffleMode.STANDARD,
            allowSmartShuffle: Boolean = true,
            rng: Random = Random(),
            skipNearDuplicates: Boolean = true,
        ): QueueState {
            val targetMode = if (mode == ShuffleMode.SMART && !allowSmartShuffle) ShuffleMode.STANDARD else mode
            val currentItem = state.current ?: return state.copy(shuffleMode = targetMode)
            val userQueueSongIds = state.userQueue.map { it.song.id }.toSet()
            val historySongIds = state.history.map { it.song.id }.toSet()

            // Backfill any items currently in upNext that are missing from sourceList (e.g. standalone/autoplay sessions)
            val knownSourceIds = state.sourceList.map { it.song.id }.toSet()
            val missingFromSource = state.upNext.filter { it.song.id !in knownSourceIds && !state.isRemoved(it.song) }
            val completeSourceList = (if (missingFromSource.isNotEmpty()) {
                state.sourceList + missingFromSource
            } else {
                state.sourceList
            }).filterNot { state.isRemoved(it.song) }

            val rawPool = completeSourceList.filter {
                it.song.id != currentItem.song.id &&
                    it.song.id !in historySongIds &&
                    it.song.id !in userQueueSongIds &&
                    !state.isRemoved(it.song)
            }

            // Fallback: If rawPool is empty but upNext has items, use upNext items to avoid queue wipeout
            val candidatePool = if (rawPool.isEmpty() && state.upNext.isNotEmpty()) {
                state.upNext.filter {
                    it.song.id != currentItem.song.id &&
                        it.song.id !in historySongIds &&
                        it.song.id !in userQueueSongIds &&
                        !state.isRemoved(it.song)
                }
            } else {
                rawPool
            }

            // Treat duplicate group as one slot per shuffle cycle if skipNearDuplicates is enabled
            val pool = if (skipNearDuplicates && candidatePool.size > 1) {
                val groupMap = SongIdentity.canonicalGroupId(candidatePool.map { it.song })
                val seenGroups = mutableSetOf<String>()
                val filteredPool = mutableListOf<QueueItem>()
                for (item in candidatePool) {
                    val gid = groupMap[item.song.id] ?: item.song.id
                    if (seenGroups.add(gid)) {
                        filteredPool.add(item)
                    }
                }
                filteredPool
            } else {
                candidatePool
            }

            val previousIds = state.upNext.map { it.song.id }
            var reshuffled = fisherYatesShuffle(pool, rng)

            // Guarantee the new order differs from previous when size >= 2
            if (pool.size >= 2) {
                var attempts = 0
                while (attempts < 5 && reshuffled.map { it.song.id } == previousIds) {
                    reshuffled = fisherYatesShuffle(pool, rng)
                    attempts++
                }
                if (reshuffled.map { it.song.id } == previousIds && pool.size == 2) {
                    reshuffled = reshuffled.reversed()
                }
            }

            val finalUpNext = if (targetMode == ShuffleMode.SMART) {
                spreadSameArtistTracks(reshuffled)
            } else {
                reshuffled
            }

            return state.copy(
                sourceList = completeSourceList,
                shuffleMode = targetMode,
                upNext = finalUpNext.map { QueueItem(it.song) },
            )
        }

        /**
         * Disable shuffle mode according to Spotify behavior:
         * - Current song keeps playing uninterrupted.
         * - userQueue is untouched.
         * - upNext = sourceList items positioned AFTER current's position in sourceList.
         * - In standalone/autoplay playback: complete sourceList preserves discovery order,
         *   preventing queue wipeout and ensuring upcoming songs are restored in chronological order.
         */
        fun disableShuffle(state: QueueState): QueueState {
            val currentItem = state.current ?: return state.copy(shuffleMode = ShuffleMode.OFF)
            val userQueueSongIds = state.userQueue.map { it.song.id }.toSet()
            val historySongIds = state.history.map { it.song.id }.toSet()

            // Backfill any items currently in upNext that are missing from sourceList
            val knownSourceIds = state.sourceList.map { it.song.id }.toSet()
            val missingFromSource = state.upNext.filter { it.song.id !in knownSourceIds && !state.isRemoved(it.song) }
            val completeSourceList = (if (missingFromSource.isNotEmpty()) {
                state.sourceList + missingFromSource
            } else {
                state.sourceList
            }).filterNot { state.isRemoved(it.song) }

            val currentPos = completeSourceList.indexOfFirst { it.song.id == currentItem.song.id }
            val remaining = if (currentPos >= 0) {
                completeSourceList.drop(currentPos + 1).filter {
                    it.song.id !in userQueueSongIds &&
                        it.song.id !in historySongIds &&
                        !state.isRemoved(it.song)
                }
            } else {
                completeSourceList.filter {
                    it.song.id != currentItem.song.id &&
                        it.song.id !in userQueueSongIds &&
                        it.song.id !in historySongIds &&
                        !state.isRemoved(it.song)
                }
            }

            // Defensive safeguard: never drop existing upNext into an empty list if sourceList was deficient
            val fallbackUpNext = state.upNext.filterNot { state.isRemoved(it.song) }
            val finalUpNext = if (remaining.isEmpty() && fallbackUpNext.isNotEmpty()) {
                fallbackUpNext
            } else {
                remaining.map { QueueItem(it.song) }
            }

            return state.copy(
                sourceList = completeSourceList,
                shuffleMode = ShuffleMode.OFF,
                upNext = finalUpNext,
            )
        }

        fun setShuffleMode(
            state: QueueState,
            mode: ShuffleMode,
            allowSmartShuffle: Boolean = true,
            rng: Random = Random(),
        ): QueueState = when (mode) {
            ShuffleMode.OFF -> disableShuffle(state)
            ShuffleMode.STANDARD -> enableShuffle(state, ShuffleMode.STANDARD, allowSmartShuffle, rng)
            ShuffleMode.SMART -> enableShuffle(state, ShuffleMode.SMART, allowSmartShuffle, rng)
        }

        fun toggleShuffle(state: QueueState, allowSmartShuffle: Boolean = true, rng: Random = Random()): QueueState {
            val nextMode = if (state.shuffleMode == ShuffleMode.OFF) ShuffleMode.STANDARD else ShuffleMode.OFF
            return setShuffleMode(state, nextMode, allowSmartShuffle, rng)
        }

        fun cycleShuffleMode(state: QueueState, allowSmartShuffle: Boolean = true, rng: Random = Random()): QueueState {
            val nextMode = when (state.shuffleMode) {
                ShuffleMode.OFF -> ShuffleMode.STANDARD
                ShuffleMode.STANDARD -> if (allowSmartShuffle) ShuffleMode.SMART else ShuffleMode.OFF
                ShuffleMode.SMART -> ShuffleMode.OFF
            }
            return setShuffleMode(state, nextMode, allowSmartShuffle, rng)
        }

        fun setRepeatMode(state: QueueState, mode: RepeatMode): QueueState =
            state.copy(repeatMode = mode)

        fun cycleRepeatMode(state: QueueState): QueueState {
            val next = when (state.repeatMode) {
                RepeatMode.OFF -> RepeatMode.ALL
                RepeatMode.ALL -> RepeatMode.ONE
                RepeatMode.ONE -> RepeatMode.OFF
            }
            return state.copy(repeatMode = next)
        }

        fun setAutoplay(state: QueueState, enabled: Boolean): QueueState =
            state.copy(autoplayOn = enabled)

        fun clearAutoSuggestedUpcoming(state: QueueState): Pair<QueueState, Int> {
            val autoQids = state.upNext
                .filter { it.sourceType == QueueSourceType.AUTO_SUGGESTED || it.isSmartRecommended }
                .mapTo(HashSet()) { it.qid }
            if (autoQids.isEmpty()) return Pair(state, 0)
            val autoSongIds = state.upNext
                .filter { it.qid in autoQids }
                .mapTo(HashSet()) { it.song.id }
            return Pair(
                state.copy(
                    upNext = state.upNext.filterNot { it.qid in autoQids },
                    sourceList = state.sourceList.filterNot {
                        it.qid in autoQids ||
                            ((it.sourceType == QueueSourceType.AUTO_SUGGESTED || it.isSmartRecommended) && it.song.id in autoSongIds)
                    },
                ),
                autoQids.size,
            )
        }

        /**
         * Append verified autoplay songs to the END of upNext.
         * Appended items get QueueItem(isSmartRecommended = false) and NEVER go into userQueue.
         */
        fun appendAutoplay(
            state: QueueState,
            songs: List<Song>,
            gate: ((Song) -> Boolean)? = null,
        ): QueueState {
            val allExisting = (
                state.sourceList.map { it.song } +
                    state.history.map { it.song } +
                    listOfNotNull(state.current?.song) +
                    state.userQueue.map { it.song } +
                    state.upNext.map { it.song }
            )

            // Last-line hard gate: same composition family, recording and rejected audio are
            // enforced even if a candidate bypassed the recommendation engine. Artist spacing
            // stays with the engine because it depends on the active session mode.
            val eligible = songs.filterNot { state.isRemoved(it) }
            val consistent = QueueConsistencyGate.filter(eligible, allExisting)
            val fresh = gate?.let { consistent.filter(it) } ?: consistent
            if (fresh.isEmpty()) return state

            val newItems = fresh.map { QueueItem(it, isSmartRecommended = false, sourceType = QueueSourceType.AUTO_SUGGESTED) }
            val updatedSourceList = state.sourceList.filterNot { state.isRemoved(it.song) } + newItems
            return state.copy(
                sourceList = updatedSourceList,
                upNext = state.upNext.filterNot { state.isRemoved(it.song) } + newItems,
            )
        }

        /**
         * Replaces `userQueue` and `upNext` with the exact upcoming items on the authoritative
         * ExoPlayer timeline (deduplicated by `song.id`, honoring `isRemoved`).
         * Returns `(newState, changed)`.
         */
        fun mirrorUpcomingFromEngine(
            state: QueueState,
            items: List<Pair<Song, QueueSourceType>>,
            smartIds: Set<String> = emptySet(),
        ): Pair<QueueState, Boolean> {
            val seenIds = HashSet<String>(1 + items.size)
            state.current?.song?.id?.let { seenIds += it }

            val existingById = HashMap<String, QueueItem>(state.userQueue.size + state.upNext.size)
            state.userQueue.forEach { existingById.putIfAbsent(it.song.id, it) }
            state.upNext.forEach { existingById.putIfAbsent(it.song.id, it) }

            val nextUser = ArrayList<QueueItem>()
            val nextUpNext = ArrayList<QueueItem>()
            for ((song, sourceType) in items) {
                if (song.id.isBlank() || state.isRemoved(song)) continue
                if (!seenIds.add(song.id)) continue
                val isSmart = song.id in smartIds && sourceType != QueueSourceType.USER_MANUAL
                val reused = existingById[song.id]?.takeIf {
                    it.sourceType == sourceType && it.isSmartRecommended == isSmart
                } ?: QueueItem(song, isSmartRecommended = isSmart, sourceType = sourceType)
                if (sourceType == QueueSourceType.USER_MANUAL) {
                    nextUser += reused
                } else {
                    nextUpNext += reused
                }
            }

            val sameUser = nextUser.size == state.userQueue.size &&
                nextUser.indices.all {
                    nextUser[it].song.id == state.userQueue[it].song.id &&
                        nextUser[it].sourceType == state.userQueue[it].sourceType
                }
            val sameUpNext = nextUpNext.size == state.upNext.size &&
                nextUpNext.indices.all {
                    nextUpNext[it].song.id == state.upNext[it].song.id &&
                        nextUpNext[it].sourceType == state.upNext[it].sourceType &&
                        nextUpNext[it].isSmartRecommended == state.upNext[it].isSmartRecommended
                }
            if (sameUser && sameUpNext) return state to false

            val updatedSourceList = listOfNotNull(state.current) + nextUpNext
            return state.copy(
                userQueue = nextUser,
                sourceList = updatedSourceList,
                upNext = nextUpNext,
            ) to true
        }

        /**
         * Removes upcoming `AUTO_SUGGESTED` items matching a skipped track's primary artist or vibe
         * so an early skip immediately adapts the upcoming queue without disturbing `USER_MANUAL` items.
         */
        fun pruneAutoSuggestedOnEarlySkip(state: QueueState, skippedSong: Song): Pair<QueueState, Int> {
            if (state.upNext.isEmpty()) return Pair(state, 0)
            val skippedProfile = SongIdentity.extractTrackProfile(skippedSong)
            val skippedArtists = (SongIdentity.normalizeArtists(skippedSong.artist) + skippedProfile.primaryArtist)
                .filter { it.isNotBlank() }.toSet()
            val skippedVibes = skippedProfile.vibeTags

            var pruned = 0
            val survivingUpNext = state.upNext.filter { item ->
                val isAutoSuggested = item.sourceType == QueueSourceType.AUTO_SUGGESTED || item.isSmartRecommended
                if (!isAutoSuggested) return@filter true
                val p = SongIdentity.extractTrackProfile(item.song)
                val itemArtists = (SongIdentity.normalizeArtists(item.song.artist) + p.primaryArtist)
                    .filter { it.isNotBlank() }.toSet()
                val sameArtist = skippedArtists.isNotEmpty() && itemArtists.any { it in skippedArtists }
                val sameDominantVibe = skippedVibes.isNotEmpty() && p.vibeTags.any { it in skippedVibes } &&
                    (skippedVibes.contains(SongIdentity.TrackVibeTag.DEVOTIONAL) ||
                        skippedVibes.contains(SongIdentity.TrackVibeTag.PARTY) ||
                        skippedVibes.contains(SongIdentity.TrackVibeTag.SAD) ||
                        skippedVibes.contains(SongIdentity.TrackVibeTag.LOFI))
                val sameSong = SongIdentity.isSameSong(item.song, skippedSong, ignoreVariantMismatch = true)
                val shouldPrune = sameArtist || sameDominantVibe || sameSong
                if (shouldPrune) pruned++
                !shouldPrune
            }
            if (pruned == 0) return Pair(state, 0)
            val prunedQids = state.upNext.map { it.qid }.toSet() - survivingUpNext.map { it.qid }.toSet()
            DiagnosticsLogger.i(
                "ALGO-DEBUG",
                "QueueAdapt earlySkip='${skippedSong.title}' artist='${skippedProfile.primaryArtist}' prunedAuto=$pruned remainingUpNext=${survivingUpNext.size}",
            )
            return Pair(
                state.copy(
                    upNext = survivingUpNext,
                    sourceList = state.sourceList.filterNot { it.qid in prunedQids },
                ),
                pruned,
            )
        }

        /**
         * Injects algorithmic smart recommendations matching genre/tempo/style.
         * Enforces:
         * - Zero duplicates with playlist, queue, or history.
         * - 2-4 recommended songs per 5-10 playlist songs ratio.
         * - Disperses recommendations across randomized positions between playlist songs.
         */
        fun injectSmartRecommendations(
            state: QueueState,
            recommendations: List<Song>,
            rng: Random = Random(),
            gate: ((Song) -> Boolean)? = null,
        ): QueueState {
            if (state.shuffleMode != ShuffleMode.SMART || recommendations.isEmpty()) return state

            val existingSongs = (
                state.sourceList.map { it.song } +
                    state.history.map { it.song } +
                    listOfNotNull(state.current?.song) +
                    state.userQueue.map { it.song }
            )

            val fresh = mutableListOf<Song>()
            for (candidate in recommendations) {
                val existsInPlaylistOrQueue = existingSongs.any { it.isSameTrackAs(candidate) }
                val alreadyInFresh = fresh.any { it.isSameTrackAs(candidate) }
                if (!existsInPlaylistOrQueue && !alreadyInFresh && !state.isRemoved(candidate) &&
                    gate?.invoke(candidate) != false
                ) {
                    fresh.add(candidate)
                }
            }
            if (fresh.isEmpty()) return state

            val baseItems = state.upNext.filter {
                !it.isSmartRecommended &&
                    it.sourceType != QueueSourceType.AUTO_SUGGESTED &&
                    !state.isRemoved(it.song)
            }
            if (baseItems.isEmpty()) {
                val injected = fresh.take(3).map {
                    QueueItem(it, isSmartRecommended = true, sourceType = QueueSourceType.AUTO_SUGGESTED)
                }
                return state.copy(upNext = injected)
            }

            val n = baseItems.size
            val targetCount = when {
                n <= 2 -> minOf(1, fresh.size)
                n in 3..5 -> minOf(2, fresh.size)
                n in 6..8 -> minOf(3, fresh.size)
                n in 9..12 -> minOf(4, fresh.size)
                else -> minOf(((n * 35) / 100).coerceAtLeast(2), fresh.size)
            }

            val toInject = fresh.take(targetCount)
            if (toInject.isEmpty()) return state

            val result = baseItems.toMutableList()
            val step = result.size.toFloat() / toInject.size.toFloat()
            val insertPositions = mutableListOf<Int>()
            for (i in toInject.indices) {
                val minPos = (i * step).toInt() + 1
                val maxPos = minOf(((i + 1) * step).toInt(), result.size)
                val pos = if (maxPos > minPos) {
                    minPos + rng.nextInt(maxPos - minPos + 1)
                } else {
                    minOf(minPos, result.size)
                }
                insertPositions.add(pos)
            }

            val sortedDesc = insertPositions.sortedDescending()
            for (i in sortedDesc.indices) {
                val targetPos = sortedDesc[i].coerceIn(0, result.size)
                val song = toInject[toInject.size - 1 - i]
                result.add(
                    targetPos,
                    QueueItem(
                        song = song,
                        isSmartRecommended = true,
                        sourceType = QueueSourceType.AUTO_SUGGESTED,
                    ),
                )
            }

            return state.copy(upNext = result)
        }

        /**
         * Jump directly to a track with qid.
         * Old current moves to history. Target becomes current.
         */
        fun jumpToQid(state: QueueState, qid: String): QueueState {
            if (qid == "current" || qid == state.current?.qid) return state
            val oldCurrent = state.current
            val newHistory = if (oldCurrent != null) state.history + oldCurrent else state.history

            val userIdx = state.userQueue.indexOfFirst { it.qid == qid }
            if (userIdx >= 0) {
                val target = state.userQueue[userIdx]
                return state.copy(
                    history = newHistory,
                    current = target,
                    userQueue = state.userQueue.filter { it.qid != qid },
                )
            }

            val upNextIdx = state.upNext.indexOfFirst { it.qid == qid }
            if (upNextIdx >= 0) {
                val target = state.upNext[upNextIdx]
                return state.copy(
                    history = newHistory,
                    current = target,
                    upNext = state.upNext.filter { it.qid != qid },
                )
            }

            return state
        }

        fun clearUpcoming(state: QueueState, clearRemoved: Boolean = false): QueueState = state.copy(
            userQueue = emptyList(),
            upNext = emptyList(),
            removedSongIds = if (clearRemoved) emptySet() else state.removedSongIds,
            removedGroupIds = if (clearRemoved) emptySet() else state.removedGroupIds,
            removedRecordingIds = if (clearRemoved) emptySet() else state.removedRecordingIds,
        )

        fun clearRemoved(state: QueueState): QueueState = state.copy(
            removedSongIds = emptySet(),
            removedGroupIds = emptySet(),
            removedRecordingIds = emptySet(),
        )

        fun clear(state: QueueState): QueueState = QueueState(
            autoplayOn = state.autoplayOn,
        )

        /**
         * Restores the exact track, position-associated runway [upNext], [userQueue], [history],
         * original [sourceList] context, shuffle mode, repeat mode, and removed track sets
         * from a persisted checkpoint.
         */
        fun restore(
            state: QueueState,
            saved: PersistedPlaybackState,
            allowSmartShuffle: Boolean = false,
        ): QueueState {
            val removedFilterState = QueueState(
                removedSongIds = saved.removedSongIds,
                removedGroupIds = saved.removedGroupIds,
                removedRecordingIds = saved.removedRecordingIds,
            )
            val rawSourceSongs = saved.sourceList.ifEmpty {
                (saved.history + listOf(saved.song) + saved.upNext).distinctBy { it.id }
            }
            val sourceSongs = rawSourceSongs.filterNot {
                it.id != saved.song.id && removedFilterState.isRemoved(it)
            }
            val upNextSongs = saved.upNext.filterNot { removedFilterState.isRemoved(it) }
            val userQueueSongs = saved.userQueue.filterNot { removedFilterState.isRemoved(it) }
            val effectiveShuffle = if (saved.shuffleMode == ShuffleMode.SMART && !allowSmartShuffle) {
                ShuffleMode.STANDARD
            } else {
                saved.shuffleMode
            }
            return QueueState(
                sourceList = sourceSongs.map { QueueItem(it) },
                history = saved.history.filterNot { removedFilterState.isRemoved(it) }.map { QueueItem(it) },
                current = QueueItem(saved.song),
                userQueue = userQueueSongs.map { QueueItem(it) },
                upNext = upNextSongs.map { QueueItem(it) },
                shuffleMode = effectiveShuffle,
                repeatMode = saved.repeatMode,
                autoplayOn = state.autoplayOn,
                removedSongIds = saved.removedSongIds,
                removedGroupIds = saved.removedGroupIds,
                removedRecordingIds = saved.removedRecordingIds,
            )
        }

        /**
         * Fisher-Yates random shuffle algorithm.
         */
        private fun <T> fisherYatesShuffle(list: List<T>, rng: Random): List<T> {
            val result = list.toMutableList()
            for (i in result.size - 1 downTo 1) {
                val j = rng.nextInt(i + 1)
                val temp = result[i]
                result[i] = result[j]
                result[j] = temp
            }
            return result
        }

        /**
         * Spreads same-artist tracks apart so no two consecutive songs have the same primary artist
         * whenever mathematically possible.
         */
        private fun spreadSameArtistTracks(items: List<QueueItem>): List<QueueItem> {
            if (items.size <= 2) return items
            val pool = items.toMutableList()
            val result = mutableListOf<QueueItem>()

            while (pool.isNotEmpty()) {
                val lastArtist = result.lastOrNull()?.song?.primaryArtistKey()
                val candidateIdx = if (lastArtist == null) {
                    0
                } else {
                    val diffArtistIdx = pool.indexOfFirst { it.song.primaryArtistKey() != lastArtist }
                    if (diffArtistIdx >= 0) diffArtistIdx else 0
                }
                result.add(pool.removeAt(candidateIdx))
            }
            return result
        }

        private val ARTIST_SPLIT_REGEX = Regex("""(?i)\s*(?:,|&|\b(?:x|feat\.?|ft\.?)\b)\s*""")

        private fun Song.primaryArtistKey(): String =
            this.artist.split(ARTIST_SPLIT_REGEX)
                .firstOrNull()?.trim()?.lowercase() ?: ""
    }
}

/** Typealias for backward compatibility with existing code calling PlayerQueueManager. */
typealias PlayerQueueManager = QueueManager
