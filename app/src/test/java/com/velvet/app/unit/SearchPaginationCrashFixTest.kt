package com.velvet.app.unit

import com.velvet.app.data.ArtistRef
import com.velvet.app.data.Song
import com.velvet.app.data.YouTube
import com.velvet.app.data.YtmCollection
import com.velvet.app.data.YtmSearchBundle
import com.velvet.app.search.SearchEntityKind
import com.velvet.app.search.SearchIndex
import com.velvet.app.search.SearchOrderingPolicy
import com.velvet.app.search.SearchRankingPolicy
import com.velvet.app.search.SearchSectionKind
import com.velvet.app.search.SearchSource
import com.velvet.app.search.UnifiedSearchEngine
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SearchPaginationCrashFixTest {

    @Test
    fun multiPageSearchHandlesDuplicateVideoIdsNegativeDurationEmojisAndBlankArtistWithoutCrashing() = runBlocking {
        val page1Official = Song(
            id = "vid_jawani_1",
            title = "Jawani Janeman",
            artist = "Asha Bhosle",
            durationSec = 240,
            isYouTubeMusicCatalog = true,
        )
        val page1ThirdParty = Song(
            id = "vid_yt_1",
            title = "Jawani Pa 🔥🎧",
            artist = "", // missing artist
            durationSec = -1L, // live / short sentinel
            thumb = null,
        )
        val page1EmojiOnly = Song(
            id = "vid_emoji_1",
            title = "💃🕺🎵",
            artist = "",
            durationSec = -1L,
        )
        val page1Duplicate = page1ThirdParty.copy(title = "Jawani Pa 🔥🎧 (Duplicate)")

        val page2Fresh = Song(
            id = "vid_yt_2",
            title = "Jawani Diwani Mix 🎶",
            artist = "",
            durationSec = -1L,
        )
        val page2FreshOfficial = Song(
            id = "vid_yt_3",
            title = "Jawani Teri",
            artist = "Unknown Uploader",
            durationSec = 195,
        )
        val page2DuplicateFromPage1 = page1Official.copy()
        val page2DuplicateWithinPage2 = page2Fresh.copy()

        val engine = UnifiedSearchEngine(
            ytmSearch = { q ->
                if (q == "jawani pa") {
                    YtmSearchBundle(
                        songs = listOf(page1Official, page1ThirdParty, page1EmojiOnly, page1Duplicate),
                        artists = listOf(ArtistRef(url = "", name = "")), // blank artist fallback
                        collections = listOf(
                            YtmCollection(browseId = "MPRE1", title = "Jawani Album", subtitle = "Album", thumb = null, isAlbum = true),
                            YtmCollection(browseId = "VL1", title = "Podcast & Mix", subtitle = "Playlist", thumb = null, isAlbum = false),
                        ),
                        continuationToken = "PAGE_2",
                    )
                } else {
                    YtmSearchBundle()
                }
            },
            ytmContinue = { token ->
                assertEquals("PAGE_2", token)
                YtmSearchBundle(
                    songs = listOf(
                        page2DuplicateFromPage1,
                        page2Fresh,
                        page2DuplicateWithinPage2,
                        page2FreshOfficial,
                    ),
                    artists = listOf(ArtistRef(url = "https://music.youtube.com/channel/UC2", name = "DJ 🎧")),
                    collections = listOf(
                        YtmCollection(browseId = "VL2", title = "90s Playlist", subtitle = "Playlist", thumb = null, isAlbum = false),
                    ),
                    continuationToken = "PAGE_3",
                )
            },
            relatedSongs = { _, _ -> emptyList() },
            fallbackSearch = { YouTube.TopResults(emptyList(), emptyList(), emptyList(), emptyList()) },
        )

        val page1Response = engine.search("jawani pa")
        val existingKeys = page1Response.allEntities.map { it.key }.toSet()
        val songsBefore = page1Response.sections.first { it.kind == SearchSectionKind.SONGS }.entities
        val albumsBefore = page1Response.sections.first { it.kind == SearchSectionKind.ALBUMS }.entities

        val page2Merge = engine.loadMore(
            token = page1Response.continuationToken!!,
            query = "jawani pa",
            existingKeys = existingKeys,
        )
        val combined = SearchOrderingPolicy.appendUnifiedContinuationPage(page1Response, page2Merge)

        // 1. Sections above More from YouTube remain untouched (zero mid-scroll re-sort or mutation)
        assertEquals(songsBefore, combined.sections.first { it.kind == SearchSectionKind.SONGS }.entities)
        assertEquals(albumsBefore, combined.sections.first { it.kind == SearchSectionKind.ALBUMS }.entities)

        // 2. Newly fetched songs are appended strictly to More from YouTube with zero duplicates
        val moreFromYt = combined.sections.first { it.kind == SearchSectionKind.MORE_FROM_YOUTUBE }.entities
        val moreSongIds = moreFromYt.mapNotNull { it.song?.id }
        assertTrue(moreSongIds.contains("vid_yt_2"))
        assertTrue(moreSongIds.contains("vid_yt_3"))
        assertFalse(moreSongIds.contains("vid_jawani_1")) // already in Page 1
        assertEquals(moreSongIds.size, moreSongIds.distinct().size)

        // 3. Every section has strictly unique keys
        combined.sections.forEach { section ->
            val keys = section.entities.map { it.key }
            assertEquals("Duplicate keys in ${section.kind}", keys.size, keys.distinct().size)
        }
        assertEquals("PAGE_3", combined.continuationToken)
    }

    @Test
    fun appendUnifiedContinuationPageCreatesMoreFromYouTubeAtBottomWhenAbsent() {
        val official = Song("s1", "Jawani", "Artist", 200, isYouTubeMusicCatalog = true)
        val initialEngine = UnifiedSearchEngine(
            ytmSearch = {
                YtmSearchBundle(songs = listOf(official), continuationToken = "NEXT")
            },
            ytmContinue = {
                YtmSearchBundle(
                    songs = listOf(Song("s2", "Jawani Live 🔥", "", -1L)),
                    continuationToken = null,
                )
            },
            relatedSongs = { _, _ -> emptyList() },
            fallbackSearch = { YouTube.TopResults(emptyList(), emptyList(), emptyList(), emptyList()) },
        )

        runBlocking {
            val p1 = initialEngine.search("jawani")
            assertFalse(p1.sections.any { it.kind == SearchSectionKind.MORE_FROM_YOUTUBE })

            val p2 = initialEngine.loadMore("NEXT", "jawani", p1.allEntities.map { it.key }.toSet())
            val merged = SearchOrderingPolicy.appendUnifiedContinuationPage(p1, p2)

            assertEquals(SearchSectionKind.MORE_FROM_YOUTUBE, merged.sections.last().kind)
            assertEquals(listOf("s2"), merged.sections.last().entities.mapNotNull { it.song?.id })
        }
    }

    @Test
    fun searchRankerAndNormalizerNeverThrowOnMalformedOrNegativeDurationItems() {
        val weirdSong = Song(
            id = "",
            title = "🔥🔥🔥 \uD83C\uDFB5",
            artist = "",
            durationSec = -1L,
            viewCount = -5L,
            uploadedAtMillis = -100L,
        )
        val entity = SearchIndex.fromSong(weirdSong, "jawani pa", SearchSource.YOUTUBE)
        val quality = SearchRankingPolicy.entityQualityScore(entity)
        val ranked = SearchIndex.rank(listOf(entity), "jawani pa")

        assertTrue(entity.key.isNotBlank())
        assertTrue(quality in -200..200)
        assertEquals(1, ranked.size)
    }
}
