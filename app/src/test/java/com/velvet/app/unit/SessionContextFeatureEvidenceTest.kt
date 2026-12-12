package com.velvet.app.unit

import com.velvet.app.data.Song
import com.velvet.app.recommendation.features.GenreOntology
import com.velvet.app.recommendation.features.MetadataFeatureExtractor
import com.velvet.app.recommendation.model.TrackFeatureRecord
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SessionContextFeatureEvidenceTest {

    private val extractor = MetadataFeatureExtractor { 1_000_000L }

    private fun song(
        id: String,
        title: String,
        artist: String = "Hariharan",
        album: String? = null,
        description: String? = null,
    ) = Song(
        id = id,
        title = title,
        artist = artist,
        album = album,
        durationSec = 300L,
        releaseDescriptionHint = description,
        isTopicRelease = true,
        isUploaderVerified = true,
        rawUploaderName = artist,
    )

    @Test
    fun devotionalFormatAndDeityNeedIndependentEvidence() {
        val features = extractor.extract(
            song(
                id = "han1",
                title = "Shree Hanuman Chalisa",
                album = "Shree Hanuman Chalisa (Hanuman Ashtak)",
            ),
        )

        assertEquals(0.80, features.deityIds["hanuman"] ?: 0.0, 0.001)
        assertEquals(0.85, features.devotionalFormatIds["chalisa"] ?: 0.0, 0.001)
        assertNull(features.deityIds["krishna"])
        assertTrue(GenreOntology.DEVOTIONAL in features.genreIds)
    }

    @Test
    fun singleWeakTokenStaysUnverifiedAndNeverInventsADeity() {
        val weak = extractor.extract(song(id = "weak", title = "Krishna"))
        val krishnaConfidence = weak.deityIds["krishna"] ?: 0.0
        assertTrue(krishnaConfidence > 0.0)
        assertTrue(krishnaConfidence < 0.60)

        val generic = extractor.extract(song(id = "generic", title = "Bhajan"))
        assertTrue(generic.deityIds.isEmpty())
        assertEquals("bhajan", generic.devotionalFormatIds.keys.firstOrNull())
    }

    @Test
    fun stotraAndDevanagariAliasesAreCanonicalisedWithoutGuessing() {
        val stotra = extractor.extract(song(id = "stotra1", title = "Shiva Stotram"))
        assertEquals("stotra", stotra.devotionalFormatIds.keys.firstOrNull())
        assertEquals(0.45, stotra.deityIds["shiva"] ?: 0.0, 0.001)

        val devanagari = extractor.extract(song(id = "deva1", title = "श्री हनुमान चालीसा"))
        assertEquals("hanuman", devanagari.deityIds.keys.firstOrNull())
        assertEquals("chalisa", devanagari.devotionalFormatIds.keys.firstOrNull())
        assertEquals("hanuman", GenreOntology.deityIdForToken("हनुमान"))
        assertEquals(GenreOntology.FORMAT_STOTRA, GenreOntology.canonicalize("stotram"))
    }

    @Test
    fun albumYearIsRealEraEvidenceAndOldStoredRecordsStillLoad() {
        val retro = extractor.extract(
            song(
                id = "retro1",
                title = "Pyar ka Safar",
                artist = "Kishore Kumar",
                album = "Bollywood Retro 1988 Collection",
            ),
        )
        assertEquals(1988, retro.eraStartYear)
        assertEquals("1980_1999", retro.eraBucket)
        assertTrue(retro.eraConfidence >= 0.70)

        val oldRecord = Json.decodeFromString<TrackFeatureRecord>(
            """{"canonicalRecordingId":"rec:old","providerItemId":"old","title":"Old","durationMs":null}""",
        )
        assertTrue(oldRecord.deityIds.isEmpty())
        assertTrue(oldRecord.devotionalFormatIds.isEmpty())
        assertFalse(oldRecord.deityIds.containsKey("hanuman"))
    }
}
