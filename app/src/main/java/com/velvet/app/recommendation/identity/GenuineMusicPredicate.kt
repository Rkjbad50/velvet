package com.velvet.app.recommendation.identity

import com.velvet.app.data.Song
import com.velvet.app.recommendation.model.ReleaseAudioClass
import com.velvet.app.recommendation.model.VersionKind

/**
 * Single fail-closed gate for genuine music that may enter recommendation or autoplay caches.
 *
 * This deliberately uses the strict [ReleaseAudioClassifier.classify] path. The relaxed
 * `classifyForGeneratedQueue` path allows benign Tier-A words such as "dialogue" and must never
 * be used for generated queues. Search display remains intentionally unaffected.
 */
object GenuineMusicPredicate {

    fun isGenuineMusicSong(song: Song): Boolean {
        if (song.id.isBlank() || song.title.isBlank()) return false
        val maxDurationSec = if (ReleaseAudioClassifier.isDevotionalCandidate(song)) 1_800L else 1_200L
        if (song.durationSec in 1L..44L || song.durationSec > maxDurationSec) return false

        val classification = ReleaseAudioClassifier.classify(song)
        if (!classification.isVerifiedOriginalAudio) return false

        return ReleaseAudioClassifier.detectVersionKind(song) == VersionKind.ORIGINAL_STUDIO
    }

    /**
     * Narrower check for modes that intentionally allow user-requested alternates (for example
     * Remix Radio). Movie, trailer, dialogue and spoken clips are never alternates — they are
     * non-music and must be rejected in every mode.
     */
    fun isRejectedNonMusic(song: Song): Boolean =
        ReleaseAudioClassifier.classify(song).audioClass == ReleaseAudioClass.REJECTED_NON_MUSIC

    /**
     * Collection display check for trusted album/playlist pages. NewPipe album tracks often lack
     * Topic/label proof and resolve to UNVERIFIED, so they must remain visible. Explicitly rejected
     * movie, trailer, dialogue, video, live, cover and spoken uploads are still removed.
     */
    fun isNonMusicCollectionItem(song: Song): Boolean =
        song.id.isBlank() || song.title.isBlank() ||
            ReleaseAudioClassifier.classify(song).audioClass.isExplicitlyRejected
}
