package com.velvet.app.unit

import com.velvet.app.data.LibraryData
import com.velvet.app.data.Song
import com.velvet.app.playback.PersistedPlaybackState
import com.velvet.app.playback.QueueConsistencyGate
import com.velvet.app.playback.QueueManager
import com.velvet.app.recommendation.candidates.InstantTrackCatalog
import com.velvet.app.recommendation.features.MetadataFeatureExtractor
import com.velvet.app.recommendation.features.TrackFeatureRepository
import com.velvet.app.recommendation.identity.RecordingIdentityResolver
import com.velvet.app.recommendation.model.RecommendationMode
import com.velvet.app.recommendation.filtering.SessionConsistency
import com.velvet.app.ui.PlayerConnection
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class SessionContractConsistencyTest {

    @Before
    fun resetCatalog() {
        InstantTrackCatalog.clear()
    }

    private fun featuresByArtist(vararg pairs: Pair<String, String>): TrackFeatureRepository {
        val lookup = pairs.toMap().mapKeys { it.key.lowercase() }
        return TrackFeatureRepository(
            MetadataFeatureExtractor(
                artistLanguageLookup = { artist ->
                    lookup[artist.trim().lowercase()]?.let { it to 0.92 }
                },
            ),
        )
    }

    private fun song(
        id: String,
        title: String,
        artist: String,
    ) = Song(
        id = id,
        title = title,
        artist = artist,
        durationSec = 210L,
        isTopicRelease = true,
        isUploaderVerified = true,
        rawUploaderName = "$artist - Topic",
    )

    private val bhojpuriSeed = song("bseed", "Lollipop Lagelu", "Pawan Singh")
    private val bhojpuriMatch = song("bmatch", "Raja Ji", "Khesari Lal Yadav")
    private val hindiDrift = song("hdrift", "Tum Hi Ho", "Arijit Singh")
    private val repo = featuresByArtist(
        "Pawan Singh" to "bho",
        "Khesari Lal Yadav" to "bho",
        "Arijit Singh" to "hi",
    )

    @Test
    fun songRadioContractLocksBhojpuriAndRejectsHindiDrift() {
        val contract = SessionConsistency.buildContract(
            seed = bhojpuriSeed,
            mode = RecommendationMode.SONG_RADIO,
            featureRepository = repo,
        )

        assertEquals(setOf("bho"), contract.languageIds)
        assertTrue(SessionConsistency.matchesContract(bhojpuriMatch, contract, repo))
        assertFalse("Hindi song must not enter a Bhojpuri Radio queue", SessionConsistency.matchesContract(hindiDrift, contract, repo))
    }

    @Test
    fun restoringOldRadioCheckpointPurgesDriftedGeneratedUpNext() {
        val contract = SessionConsistency.buildContract(
            seed = bhojpuriSeed,
            mode = RecommendationMode.SONG_RADIO,
            featureRepository = repo,
        )
        val saved = PersistedPlaybackState(
            song = bhojpuriSeed,
            isRadio = true,
            radioSeedSong = bhojpuriSeed,
            upNext = listOf(hindiDrift, bhojpuriMatch),
            history = listOf(hindiDrift.copy(id = "h_old")),
        )

        val clean = SessionConsistency.sanitizeRestored(saved, contract, repo)

        assertEquals(listOf("bmatch"), clean.upNext.map { it.id })
        assertTrue("drifted history must not seed a fresh recommendation", clean.history.isEmpty())
        assertEquals(contract.schemaVersion, clean.sessionContract?.schemaVersion)
    }

    @Test
    fun restoringRadioCheckpointPurgesLanguageDriftEvenWhenItIsNotInHistory() {
        val contract = SessionConsistency.buildContract(
            seed = bhojpuriSeed,
            mode = RecommendationMode.SONG_RADIO,
            featureRepository = repo,
        )
        val saved = PersistedPlaybackState(
            song = bhojpuriSeed,
            isRadio = true,
            radioSeedSong = bhojpuriSeed,
            upNext = listOf(hindiDrift, bhojpuriMatch),
            history = emptyList(),
        )

        val clean = SessionConsistency.sanitizeRestored(saved, contract, repo)

        assertEquals(listOf("bmatch"), clean.upNext.map { it.id })
    }

    @Test
    fun restoringAutoplayCheckpointPurgesGeneratedDriftButKeepsManualPlaylistSongs() {
        val manualPlaylistSong = song("playlist_hi", "Tum Hi Ho", "Arijit Singh")
        val contract = SessionConsistency.buildContract(
            seed = bhojpuriSeed,
            mode = RecommendationMode.AUTOPLAY_REFILL,
            featureRepository = repo,
        )
        val saved = PersistedPlaybackState(
            song = bhojpuriSeed,
            isRadio = false,
            upNext = listOf(hindiDrift, bhojpuriMatch, manualPlaylistSong),
            sourceList = listOf(bhojpuriSeed, manualPlaylistSong),
            sessionContract = contract,
        )

        val clean = SessionConsistency.sanitizeRestored(saved, contract, repo)

        assertEquals(
            "generated drift is removed while a manually chosen playlist song survives",
            listOf("bmatch", "playlist_hi"),
            clean.upNext.map { it.id },
        )
    }

    @Test
    fun rollingTwentyFiveSongWindowAllowsOnlyOneDevotionalCompositionFamily() {
        val seed = song("hc_seed", "Shree Hanuman Chalisa", "Hariharan")
        val window = (1 until 25).map { song("other_$it", "Unrelated Work $it", "Artist $it") } + seed
        val sameFamily = song("hc_live", "Hanuman Chalisa LIVE", "Brijesh Shandilya")
        val anotherWork = song("bajrang", "Bajrang Baan", "Hariharan")

        val accepted = QueueConsistencyGate.filter(listOf(sameFamily, anotherWork), window)

        assertFalse(
            "a second Hanuman Chalisa rendition is blocked inside the rolling 25-song window",
            accepted.any {
                RecordingIdentityResolver.canonicalCompositionTitleKey(it) ==
                    RecordingIdentityResolver.canonicalCompositionTitleKey(seed)
            },
        )
        assertTrue("a different devotional work may still be queued", accepted.any { it.id == anotherWork.id })
    }

    @Test
    fun queueManagerAppliesFrozenContractToGeneratedAppends() {
        val contract = SessionConsistency.buildContract(
            seed = bhojpuriSeed,
            mode = RecommendationMode.SONG_RADIO,
            featureRepository = repo,
        )
        val queue = QueueManager()
        queue.start(listOf(bhojpuriSeed), startIndex = 0)
        queue.setSessionContract(contract, repo)

        queue.appendAutoplay(listOf(hindiDrift, bhojpuriMatch))

        assertEquals(listOf("bmatch"), queue.upNext.map { it.song.id })
    }

    @Test
    fun preparedInstantPathUsesFrozenLanguageInsteadOfLiveSettings() {
        val libData = LibraryData(
            liked = listOf(bhojpuriMatch, hindiDrift),
            musicLanguages = listOf("Hindi", "English"),
        )
        val contract = SessionConsistency.buildContract(
            seed = bhojpuriSeed,
            mode = RecommendationMode.SONG_RADIO,
            featureRepository = repo,
        )

        val matches = PlayerConnection.computeInstantAutoplayMatches(
            seed = bhojpuriSeed,
            libData = libData,
            activeSongs = listOf(bhojpuriSeed),
            featureRepository = repo,
            allowArtistHeavy = false,
            sessionContract = contract,
            limit = 6,
        )

        assertFalse("Hindi must not be prepared for a locked Bhojpuri session", matches.any { it.id == hindiDrift.id })
    }
}
