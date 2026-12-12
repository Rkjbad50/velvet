package com.velvet.app.playback

import com.velvet.app.data.Song
import com.velvet.app.recommendation.identity.RecordingIdentityResolver

/**
 * Last-line hard gate for every AUTOPLAY-generated song entering the queue.
 *
 * It catches candidates that bypass the engine (prepared fast path, restored checkpoint,
 * stale coordinator decision) using the same recording/composition identity the engine uses.
 * Manual user additions are intentionally not routed through this gate.
 */
object QueueConsistencyGate {

    const val ROLLING_WINDOW = 25

    fun compositionKey(song: Song): String =
        RecordingIdentityResolver.canonicalCompositionTitleKey(song)

    fun isAllowed(song: Song, window: List<Song>): Boolean {
        if (song.id.isBlank() || song.title.isBlank()) return false
        val identity = RecordingIdentityResolver.resolve(song)
        // The engine owns positive original-audio verification. This last-line gate only rejects
        // positively identified video/live/cover/remix/Lo-fi leaks, so pure queue-state tests and
        // restored local tracks are not dropped merely because they lack enrichment metadata.
        if (identity.releaseClassification.audioClass.isExplicitlyRejected) return false

        val rolling = window.takeLast(ROLLING_WINDOW)
        val key = compositionKey(song)
        if (key.isNotBlank() && rolling.any { compositionKey(it) == key }) return false

        if (window.any { RecordingIdentityResolver.resolve(it).canonicalRecordingId == identity.canonicalRecordingId }) {
            return false
        }
        return true
    }

    fun filter(candidates: List<Song>, window: List<Song>): List<Song> {
        val accepted = mutableListOf<Song>()
        val currentWindow = window.toMutableList()
        for (song in candidates) {
            if (isAllowed(song, currentWindow)) {
                accepted += song
                currentWindow += song
            }
        }
        return accepted
    }
}
