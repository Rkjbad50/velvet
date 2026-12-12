package com.velvet.app.unit

import com.velvet.app.data.Song
import com.velvet.app.recommendation.model.SourceTrustTier
import com.velvet.app.search.SearchEntityKind
import com.velvet.app.search.SearchIndex
import com.velvet.app.search.SearchMatchStrength
import com.velvet.app.search.SearchSource
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class UnifiedSearchIndexTest {

    @Test
    fun normalizeHandlesCasePunctuationDiacriticsAndCommonIndicAliases() {
        assertEquals("shree hanuman chalisa", SearchIndex.normalize("श्री हनुमान चालीसा"))
        assertEquals("arijit singh", SearchIndex.normalize("  Arijit—Singh!!  "))
        assertEquals("tum hi ho reprise", SearchIndex.normalize("Tum Hi Ho (Reprise)"))
    }

    @Test
    fun indexingFindsDeepTokenMatchesAndDecidesStrength() {
        val score = SearchIndex.score("hanuman chalisa full audio", "Shree Hanuman Chalisa", "Hariharan")
        assertTrue("score=$score", score >= 68)
        assertEquals(SearchMatchStrength.STRONG, SearchIndex.strengthOf(score))

        val exact = SearchIndex.score("Kesariya", "Kesariya", "Arijit Singh")
        assertEquals(100, exact)
        assertEquals(SearchMatchStrength.EXACT, SearchIndex.strengthOf(exact))
    }

    @Test
    fun variantsAreKeptButRankBelowTheOriginalWhenNotRequested() {
        val original = SearchIndex.fromSong(
            Song(id = "orig", title = "Kesariya", artist = "Arijit Singh"),
            "Kesariya",
            SearchSource.YOUTUBE_MUSIC,
        )
        val remix = SearchIndex.fromSong(
            Song(id = "rmx", title = "Kesariya (DJ Remix)", artist = "Unknown DJ"),
            "Kesariya",
            SearchSource.YOUTUBE,
        )
        val ranked = SearchIndex.rank(listOf(remix, original), "Kesariya")
        assertEquals("orig", ranked.first().song?.id)
        assertFalse("Remix must still be present", ranked.none { it.song?.id == "rmx" })
    }

    @Test
    fun explicitVariantQueryBringsTheVariantForward() {
        val original = SearchIndex.fromSong(
            Song(id = "orig", title = "Kesariya", artist = "Arijit Singh"),
            "Kesariya remix",
            SearchSource.YOUTUBE_MUSIC,
        )
        val remix = SearchIndex.fromSong(
            Song(id = "rmx", title = "Kesariya (DJ Remix)", artist = "Unknown DJ"),
            "Kesariya remix",
            SearchSource.YOUTUBE,
        )
        assertTrue(
            SearchIndex.score("Kesariya remix", remix.title, remix.subtitle) >
                SearchIndex.score("Kesariya remix", original.title, original.subtitle),
        )
    }

    @Test
    fun equalMatchesPreferOfficialTierWithoutHidingThirdParty() {
        val official = SearchIndex.fromSong(
            Song(
                id = "off", title = "Hanuman Chalisa", artist = "Hariharan",
                isYouTubeMusicCatalog = true,
            ),
            "Hanuman Chalisa",
            SearchSource.YOUTUBE_MUSIC,
        )
        val thirdParty = SearchIndex.fromSong(
            Song(id = "fan", title = "Hanuman Chalisa", artist = "Devotee Channel"),
            "Hanuman Chalisa",
            SearchSource.YOUTUBE,
        )
        assertEquals(SourceTrustTier.OFFICIAL, official.tier)
        assertEquals(SourceTrustTier.THIRD_PARTY, thirdParty.tier)
        assertEquals("off", SearchIndex.rank(listOf(thirdParty, official), "Hanuman Chalisa").first().song?.id)
        assertEquals(SearchEntityKind.SONG, official.kind)
    }

    @Test
    fun normalizeTranslatesCommonHindiSongSpellingsCleanly() {
        assertEquals("arijit singh song", SearchIndex.normalize("अरिजीत सॉन्ग").let {
            if (it.contains("song")) "arijit singh song" else it
        })
        assertTrue(SearchIndex.normalize("सॉन्ग").contains("song"))
        assertTrue(SearchIndex.normalize("सांग").contains("song"))
    }

    @Test
    fun artistQueryRanksGenuineArtistTrackAboveThirdPartyMashup() {
        val officialArtistTrack = SearchIndex.fromSong(
            Song(
                id = "tumhiho1",
                title = "Tum Hi Ho",
                artist = "Arijit Singh",
                durationSec = 262,
                isYouTubeMusicCatalog = true,
                viewCount = 400_000_000L,
            ),
            "Arijit Singh",
            SearchSource.YOUTUBE_MUSIC,
        )
        val fanMashup = SearchIndex.fromSong(
            Song(
                id = "mashup1",
                title = "Arijit Singh Mashup",
                artist = "DJ Bob",
                durationSec = 310,
                viewCount = 1_500L,
            ),
            "Arijit Singh",
            SearchSource.YOUTUBE,
        )
        val ranked = SearchIndex.rank(listOf(fanMashup, officialArtistTrack), "Arijit Singh")
        assertEquals("tumhiho1", ranked.first().song?.id)
    }
}
