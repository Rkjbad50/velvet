package com.velvet.app.unit

import com.velvet.app.data.Song
import com.velvet.app.recommendation.features.GenreOntology
import com.velvet.app.recommendation.features.TrackFeatureRepository
import com.velvet.app.recommendation.vibe.SessionIdentity
import com.velvet.app.recommendation.vibe.SessionVibe
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SessionContextIdentityTest {

    private fun topicSong(
        id: String,
        title: String,
        artist: String,
        album: String? = null,
        durationSec: Long = 260L,
    ) = Song(
        id = id,
        title = title,
        artist = artist,
        durationSec = durationSec,
        album = album,
        isTopicRelease = true,
        isUploaderVerified = true,
        rawUploaderName = artist,
        preferredMusicSource = true,
        isYouTubeMusicCatalog = true,
        hasSquareArtwork = true,
    )

    private val devotionalSeed = topicSong(
        id = "8MGrTEUgBwY",
        title = "Shree Hanuman Chalisa",
        artist = "Hariharan",
        album = "Shree Hanuman Chalisa (Hanuman Ashtak)",
        durationSec = 587L,
    )

    private val romanticSeed = topicSong(
        id = "6BofSu4xedk",
        title = "Tumko Dekha Toh",
        artist = "Alka Yagnik, Kumar Sanu",
        album = "Hamara Dil Aapke Paas Hai (Original Motion Picture Soundtrack)",
        durationSec = 276L,
    )

    @Test
    fun devotionalSeedBuildsConfidentSessionIdentityWithForm() {
        val vibe = SessionVibe.fromSessionTracks(listOf(devotionalSeed))

        assertEquals(GenreOntology.DEVOTIONAL, vibe.identity.category)
        assertTrue(vibe.identity.categoryConfidence >= SessionIdentity.MIN_SESSION_IDENTITY_CONFIDENCE)
        assertEquals("chalisa", vibe.identity.format)
        assertTrue(vibe.identity.formatConfidence >= 0.80)
        assertEquals("devotional_spiritual", vibe.identity.mood)
        assertTrue(vibe.identity.isSessionLocked)
        assertEquals(setOf("hanuman"), vibe.identity.deityIds)
        assertTrue(vibe.identity.deityConfidence >= SessionIdentity.MIN_SESSION_DEITY_CONFIDENCE)
    }

    @Test
    fun explicitDeityTagBuildsConfidentDevotionalDeityIdentity() {
        val repo = TrackFeatureRepository()
        val base = repo.getCachedOrExtract(devotionalSeed)
        val vibe = SessionVibe.fromSessionTracks(
            tracks = listOf(devotionalSeed),
            featureProvider = { song ->
                if (song.id == devotionalSeed.id) {
                    base.copy(tags = base.tags + "deity:hanuman")
                } else base
            },
        )

        assertEquals(setOf("hanuman"), vibe.identity.deityIds)
        assertTrue(vibe.identity.deityConfidence >= SessionIdentity.MIN_SESSION_DEITY_CONFIDENCE)
    }

    @Test
    fun romanticSeedKeepsBollywoodAndSubcategoryWithoutInventingDevotionalForm() {
        val vibe = SessionVibe.fromSessionTracks(listOf(romanticSeed))

        assertEquals(GenreOntology.BOLLYWOOD, vibe.identity.category)
        assertEquals("bollywood_90s", vibe.identity.subcategory)
        assertTrue(vibe.identity.categoryConfidence >= SessionIdentity.MIN_SESSION_IDENTITY_CONFIDENCE)
        assertTrue("hi" in vibe.identity.languageIds)
        assertTrue(vibe.identity.languageConfidence >= 0.65)
        assertNull(vibe.identity.format)
        assertEquals(0.0, vibe.identity.formatConfidence, 0.001)
        assertTrue(vibe.identity.isSessionLocked)
    }

    @Test
    fun missingMetadataLeavesIdentityUnlocked() {
        val unknown = topicSong(id = "unknown", title = "untitled", artist = "")
        val vibe = SessionVibe.fromSessionTracks(listOf(unknown))

        assertNull(vibe.identity.category)
        assertEquals(0.0, vibe.identity.categoryConfidence, 0.001)
        assertFalse(vibe.identity.isSessionLocked)
    }

    @Test
    fun repeatedSkipsCanMoveAwayFromASeedCategory() {
        val repo = TrackFeatureRepository()
        val bollywood = listOf(
            topicSong(id = "b1", title = "Pehla Nasha", artist = "Udit Narayan, Sadhana Sargam"),
            topicSong(id = "b2", title = "Tere Naam", artist = "Udit Narayan, Alka Yagnik"),
            topicSong(id = "b3", title = "Kal Ho Naa Ho", artist = "Sonu Nigam"),
            topicSong(id = "b4", title = "Agar Tum Saath Ho", artist = "Alka Yagnik, Arijit Singh"),
        )
        val vibe = SessionVibe.fromSessionTracks(
            tracks = listOf(devotionalSeed) + bollywood,
            featureRepository = repo,
            skippedGenreCounts = mapOf(GenreOntology.DEVOTIONAL to 3),
        )

        assertEquals(GenreOntology.BOLLYWOOD, vibe.identity.category)
    }
}
