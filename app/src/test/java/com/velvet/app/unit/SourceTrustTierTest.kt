package com.velvet.app.unit

import com.velvet.app.data.Song
import com.velvet.app.data.isPureMusic
import com.velvet.app.recommendation.identity.ReleaseAudioClassifier
import com.velvet.app.recommendation.model.ReleaseAudioClass
import com.velvet.app.recommendation.model.SourceTrustTier
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SourceTrustTierTest {

    private fun officialSong(
        id: String = "off1",
        title: String = "Shree Hanuman Chalisa (Full Audio)",
        durationSec: Long = 580L,
    ) = Song(
        id = id,
        title = title,
        artist = "Hariharan",
        durationSec = durationSec,
        isUploaderVerified = true,
        rawUploaderName = "T-Series Bhakti Sagar",
    )

    @Test
    fun registeredLabelIsTierAAndUnknownChannelStaysTierB() {
        val official = officialSong()

        assertEquals(SourceTrustTier.OFFICIAL, ReleaseAudioClassifier.sourceTier(official))
        val classification = ReleaseAudioClassifier.classifyForGeneratedQueue(official)
        assertEquals(ReleaseAudioClass.VERIFIED_LABEL_STUDIO_AUDIO, classification.audioClass)
        assertEquals(SourceTrustTier.OFFICIAL, classification.sourceTier)
        assertTrue(classification.evidence.contains("official_source_tier"))

        val unknown = official.copy(id = "unknown", rawUploaderName = "Random Devotee Channel")
        assertEquals(SourceTrustTier.THIRD_PARTY, ReleaseAudioClassifier.sourceTier(unknown))
    }

    @Test
    fun tierAAllowsBenignFilmPartAndVersionWordsThatTierBStillRejects() {
        val official = officialSong(
            title = "Kesariya (Official Audio) (Film Version Part 2)",
            durationSec = 600L,
        )
        val unknown = official.copy(id = "unknown", rawUploaderName = "Random Uploader")

        assertFalse(official.isPureMusic())
        assertTrue(ReleaseAudioClassifier.isPureMusicForGeneratedQueue(official))
        assertFalse(ReleaseAudioClassifier.isPureMusicForGeneratedQueue(unknown))
    }

    @Test
    fun tierALongDevotionalGetsThirtyMinuteWindowAndOfficialLongTrackGetsTwentyMinutes() {
        val devotional = officialSong(
            title = "Shree Hanuman Chalisa (Official Audio)",
            durationSec = 1_800L,
        )
        val officialNonDevotional = officialSong(
            title = "Bollywood Party (Official Audio)",
            durationSec = 1_100L,
        )
        val tooLongDevotional = devotional.copy(durationSec = 1_801L)
        val thirdPartyDevotional = devotional.copy(
            id = "unknown",
            rawUploaderName = "Random Devotee Channel",
        )

        assertTrue(ReleaseAudioClassifier.isPureMusicForGeneratedQueue(devotional))
        assertTrue(ReleaseAudioClassifier.isPureMusicForGeneratedQueue(officialNonDevotional))
        assertFalse(ReleaseAudioClassifier.isPureMusicForGeneratedQueue(tooLongDevotional))
        assertFalse(ReleaseAudioClassifier.isPureMusicForGeneratedQueue(thirdPartyDevotional))
    }

    @Test
    fun hardExclusionsStayRejectedForBothTrustTiers() {
        val cases = listOf(
            "Hanuman Chalisa (Official Video)" to ReleaseAudioClass.REJECTED_OFFICIAL_VIDEO,
            "Hanuman Chalisa (Lyrical Video)" to ReleaseAudioClass.REJECTED_LYRIC_VIDEO,
            "Hanuman Chalisa (Live Concert)" to ReleaseAudioClass.REJECTED_LIVE,
            "Hanuman Chalisa (DJ Remix)" to ReleaseAudioClass.REJECTED_ALTERNATE_VERSION,
            "Hanuman Chalisa (Karaoke)" to ReleaseAudioClass.REJECTED_COVER_OR_UGC,
            "Hanuman Chalisa Trailer" to ReleaseAudioClass.REJECTED_NON_MUSIC,
            "Hanuman Chalisa Scene" to ReleaseAudioClass.REJECTED_NON_MUSIC,
        )
        for ((title, expected) in cases) {
            val official = officialSong(title = title)
            val unknown = official.copy(id = "unknown", rawUploaderName = "Random Devotee Channel")
            assertEquals(title, expected, ReleaseAudioClassifier.classifyForGeneratedQueue(official).audioClass)
            assertEquals(title, expected, ReleaseAudioClassifier.classifyForGeneratedQueue(unknown).audioClass)
        }
    }

    @Test
    fun legacyStrictClassifierStillRejectsDialogueWhileGeneratedQueueRelaxesItOnTierA() {
        val dialogueUpload = officialSong(
            title = "Kesariya (Official Audio) Dialogue",
            durationSec = 600L,
        )

        assertEquals(
            ReleaseAudioClass.REJECTED_NON_MUSIC,
            ReleaseAudioClassifier.classify(dialogueUpload).audioClass,
        )
        assertEquals(
            ReleaseAudioClass.VERIFIED_LABEL_STUDIO_AUDIO,
            ReleaseAudioClassifier.classifyForGeneratedQueue(dialogueUpload).audioClass,
        )
    }
}
