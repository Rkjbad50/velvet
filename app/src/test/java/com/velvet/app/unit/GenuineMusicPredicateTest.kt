package com.velvet.app.unit

import com.velvet.app.data.Song
import com.velvet.app.recommendation.candidates.InstantTrackCatalog
import com.velvet.app.recommendation.candidates.RollingCandidatePool
import com.velvet.app.recommendation.identity.GenuineMusicPredicate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GenuineMusicPredicateTest {

    private fun topicSong(
        id: String = "topic1",
        title: String = "Kesariya",
        durationSec: Long = 268L,
    ) = Song(
        id = id,
        title = title,
        artist = "Arijit Singh",
        durationSec = durationSec,
        isTopicRelease = true,
        rawUploaderName = "Arijit Singh - Topic",
    )

    private fun officialSong(
        id: String = "off1",
        title: String,
        durationSec: Long = 600L,
    ) = Song(
        id = id,
        title = title,
        artist = "Arijit Singh",
        durationSec = durationSec,
        isUploaderVerified = true,
        rawUploaderName = "T-Series",
    )

    @Test
    fun strictPredicateRejectsTheRelaxedOfficialDialogueLeak() {
        val leak = officialSong(title = "Kesariya (Official Audio) Dialogue")

        // The relaxed classifier still documents the old leak; the generated-queue gate must not use it.
        assertFalse(GenuineMusicPredicate.isGenuineMusicSong(leak))
    }

    @Test
    fun strictPredicateRejectsMoviesTrailersAndSpokenUploads() {
        val rejected = listOf(
            officialSong(id = "trailer", title = "Kesariya Trailer"),
            officialSong(id = "movie", title = "Kesariya Full Movie"),
            officialSong(id = "scene", title = "Kesariya Movie Scene"),
            officialSong(id = "podcast", title = "Kesariya Podcast Episode 4"),
            officialSong(id = "interview", title = "Arijit Singh Interview"),
        )
        rejected.forEach { assertFalse(it.title, GenuineMusicPredicate.isGenuineMusicSong(it)) }
    }

    @Test
    fun strictPredicateKeepsGenuineTopicStudioAudioEvenWithFilmWordInTitle() {
        assertTrue(GenuineMusicPredicate.isGenuineMusicSong(topicSong()))
        assertTrue(GenuineMusicPredicate.isGenuineMusicSong(topicSong(id = "movie-hits", title = "Movie Hits")))
        assertFalse(GenuineMusicPredicate.isGenuineMusicSong(topicSong(id = "remix", title = "Kesariya (DJ Remix)")))
    }

    @Test
    fun strictPredicateRejectsDurationEdges() {
        assertFalse(GenuineMusicPredicate.isGenuineMusicSong(topicSong(id = "short", durationSec = 20L)))
        assertFalse(GenuineMusicPredicate.isGenuineMusicSong(topicSong(id = "long", durationSec = 1_300L)))
    }

    @Test
    fun collectionPagesKeepUnverifiedAlbumTracksButDropDialogueUploads() {
        val albumTrack = Song(
            id = "album-track",
            title = "Yellow",
            artist = "Coldplay",
            durationSec = 252L,
            rawUploaderName = "Coldplay",
        )
        val leak = officialSong(title = "Kesariya (Official Audio) Dialogue")

        assertFalse(GenuineMusicPredicate.isNonMusicCollectionItem(albumTrack))
        assertTrue(GenuineMusicPredicate.isNonMusicCollectionItem(leak))
    }

    @Test
    fun generatedQueuesDropDialogueUploads() {
        val genuine = topicSong()
        val leak = officialSong(title = "Kesariya (Official Audio) Dialogue")

        val pool = RollingCandidatePool()
        assertEquals(1, pool.merge(listOf(leak, genuine)))
        val drained = pool.drainEligible(
            maxCount = 5,
            excludedIds = emptySet(),
            excludedRecIds = emptySet(),
            excludedCompositionKeys = emptySet(),
        )
        assertTrue(drained.none { it.id == leak.id })
        assertTrue(drained.any { it.id == genuine.id })

        InstantTrackCatalog.clear()
        InstantTrackCatalog.seed(listOf(leak, genuine))
        assertTrue(InstantTrackCatalog.snapshot().none { it.id == leak.id })
        assertTrue(InstantTrackCatalog.snapshot().any { it.id == genuine.id })
        InstantTrackCatalog.clear()
    }
}
