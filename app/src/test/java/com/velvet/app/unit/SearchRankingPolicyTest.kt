package com.velvet.app.unit

import com.velvet.app.data.Song
import com.velvet.app.search.SearchIndex
import com.velvet.app.search.SearchRankingPolicy
import com.velvet.app.search.SearchSource
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SearchRankingPolicyTest {

    private val now = 1_800_000_000_000L

    private fun song(
        id: String,
        viewCount: Long = 0L,
        uploadedAtMillis: Long = 0L,
        durationSec: Long = 260L,
        title: String = "Kesariya",
        thirdParty: Boolean = false,
    ) = Song(
        id = id,
        title = title,
        artist = "Arijit Singh",
        durationSec = durationSec,
        isYouTubeMusicCatalog = !thirdParty,
        isTopicRelease = !thirdParty,
        viewCount = viewCount,
        uploadedAtMillis = uploadedAtMillis,
    )

    private fun ranked(vararg songs: Song) = SearchIndex.rank(
        songs.map { SearchIndex.fromSong(it, "Kesariya", SearchSource.YOUTUBE_MUSIC) },
        "Kesariya",
        nowMillis = now,
    )

    @Test
    fun topResultPrefersHighlyViewedSongAtTheSameMatchStrength() {
        val obscure = song("obscure", viewCount = 240L)
        val famous = song("famous", viewCount = 5_000_000L)

        assertEquals("famous", ranked(obscure, famous).first().song?.id)
    }

    @Test
    fun freshUploadGetsAttentionWithoutRemovingOlderHits() {
        val fresh = song("fresh", viewCount = 1_000L, uploadedAtMillis = now - 10L * 86_400_000L)
        val older = song("older", viewCount = 1_000L, uploadedAtMillis = now - 400L * 86_400_000L)

        val result = ranked(older, fresh)
        assertEquals("fresh", result.first().song?.id)
        assertTrue(result.any { it.song?.id == "older" })
    }

    @Test
    fun playableFullLengthTracksOutrankShortClips() {
        val full = song("full", durationSec = 268L)
        val clip = song("clip", durationSec = 18L)

        assertEquals("full", ranked(clip, full).first().song?.id)
    }

    @Test
    fun OfficialAvailabilityStillBeatsThirdPartyPopularityAtEqualTextMatch() {
        val official = song("official", viewCount = 0L)
        val viralThirdParty = song("viral", viewCount = 100_000_000L, thirdParty = true)

        assertEquals("official", ranked(viralThirdParty, official).first().song?.id)
    }

    @Test
    fun variantPenaltyKeepsAlternateVersionsBehindOriginals() {
        val original = song("original")
        val remix = song(
            id = "remix",
            title = "Kesariya (DJ Remix)",
            viewCount = 2_000_000L,
            thirdParty = true,
        )

        assertEquals("original", SearchIndex.rank(
            listOf(remix, original).map { SearchIndex.fromSong(it, "Kesariya", SearchSource.YOUTUBE_MUSIC) },
            "Kesariya",
            nowMillis = now,
        ).first().song?.id)
        assertTrue(SearchRankingPolicy.songQualityScore(original, now) > SearchRankingPolicy.songQualityScore(remix, now))
    }
}
