package com.velvet.app.unit

import com.velvet.app.data.AlbumRef
import com.velvet.app.data.ArtistRef
import com.velvet.app.data.Song
import com.velvet.app.data.YouTube
import com.velvet.app.data.YtmCollection
import com.velvet.app.data.YtmSearchBundle
import com.velvet.app.search.SearchSectionKind
import com.velvet.app.search.UnifiedSearchEngine
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class UnifiedSearchEngineTest {

    private val official = Song(
        id = "vid00000001",
        title = "Kesariya",
        artist = "Arijit Singh",
        durationSec = 260,
        isYouTubeMusicCatalog = true,
        thumb = "https://lh3.googleusercontent.com/kesariya",
    )
    private val thirdPartyVideo = Song(
        id = "vid00000002",
        title = "Kesariya (DJ Remix)",
        artist = "Random Remixer",
        durationSec = 38,
        thumb = "https://i.ytimg.com/vi/vid00000002/hqdefault.jpg",
    )
    private val related = Song(
        id = "vid00000003",
        title = "Kesariya Reprise",
        artist = "Arijit Singh",
        durationSec = 240,
        isYouTubeMusicCatalog = true,
    )
    private val album = YtmCollection(
        browseId = "MPREalbum1",
        title = "Kesariya Album",
        subtitle = "Album • Arijit Singh",
        thumb = "https://lh3.googleusercontent.com/album1",
        isAlbum = true,
    )
    private val playlist = YtmCollection(
        browseId = "VLplaylist1",
        title = "Arijit Singh Hits",
        subtitle = "Playlist • 50 songs",
        thumb = "https://lh3.googleusercontent.com/playlist1",
        isAlbum = false,
    )
    private val artist = ArtistRef(url = "https://music.youtube.com/channel/UCartist1", name = "Arijit Singh")

    @Test
    fun searchBuildsEveryDynamicSectionAndKeepsHardRuleItemsDiscoverable() = runBlocking {
        val engine = UnifiedSearchEngine(
            ytmSearch = { query ->
                if (query == "Kesariya Arijit Singh") {
                    YtmSearchBundle(songs = listOf(related), collections = listOf(album, playlist), artists = listOf(artist))
                } else {
                    YtmSearchBundle(
                        songs = listOf(official),
                        collections = listOf(album),
                        artists = listOf(artist),
                        continuationToken = "CONT1",
                    )
                }
            },
            relatedSongs = { _, _ -> listOf(related) },
            fallbackSearch = {
                YouTube.TopResults(
                    songs = listOf(thirdPartyVideo),
                    artists = emptyList(),
                    albums = emptyList(),
                    playlists = emptyList(),
                )
            },
        )

        val response = engine.search("Kesariya")
        val kinds = response.sections.map { it.kind }.toSet()

        assertTrue(kinds.containsAll(
            setOf(
                SearchSectionKind.TOP_RESULT,
                SearchSectionKind.SONGS,
                SearchSectionKind.RELATED_SONGS,
                SearchSectionKind.PLAYLISTS,
                SearchSectionKind.ALBUMS,
                SearchSectionKind.ARTISTS,
                SearchSectionKind.MORE_FROM_YOUTUBE,
            ),
        ))
        assertEquals("vid00000001", response.sections.first { it.kind == SearchSectionKind.TOP_RESULT }.entities.first().song?.id)
        assertTrue(response.sections.first { it.kind == SearchSectionKind.SONGS }.entities.any { it.song?.id == "vid00000001" })
        assertFalse(response.sections.first { it.kind == SearchSectionKind.SONGS }.entities.any { it.song?.id == "vid00000002" })
        assertTrue(response.sections.first { it.kind == SearchSectionKind.ALBUMS }.entities.any { it.album?.title == "Kesariya Album" })
        assertTrue(response.sections.first { it.kind == SearchSectionKind.PLAYLISTS }.entities.any { it.album?.title == "Arijit Singh Hits" })
        assertTrue(response.sections.first { it.kind == SearchSectionKind.MORE_FROM_YOUTUBE }.entities.any { it.song?.id == "vid00000002" })
        assertEquals("CONT1", response.continuationToken)
    }

    @Test
    fun continuationFiltersRowsAlreadyOnScreen() = runBlocking {
        val engine = UnifiedSearchEngine(
            ytmContinue = { _ ->
                YtmSearchBundle(
                    songs = listOf(official, related),
                    collections = listOf(playlist),
                    continuationToken = "CONT2",
                )
            },
            fallbackSearch = { YouTube.TopResults(emptyList(), emptyList(), emptyList(), emptyList()) },
        )

        val page = engine.loadMore(
            token = "CONT1",
            query = "Kesariya",
            existingKeys = setOf("SONG:vid00000001"),
        )
        val newRows = page.entities
        assertFalse(newRows.any { it.song?.id == "vid00000001" })
        assertTrue(newRows.any { it.song?.id == "vid00000003" })
        assertTrue(newRows.any { it.album?.title == "Arijit Singh Hits" })
        assertEquals("CONT2", page.continuationToken)

        val emptyEngine = UnifiedSearchEngine(
            ytmContinue = { _ -> YtmSearchBundle(continuationToken = "CONT3") },
            fallbackSearch = { YouTube.TopResults(emptyList(), emptyList(), emptyList(), emptyList()) },
        )
        val emptyPage = emptyEngine.loadMore(
            token = "CONT2",
            query = "Kesariya",
            existingKeys = emptySet(),
        )
        assertTrue(emptyPage.entities.isEmpty())
        assertEquals(null, emptyPage.continuationToken)
    }

    @Test
    fun songCentricExpansionUsesTheMatchedSongForPlaylistAlbumAndArtistLookup() = runBlocking {
        var expansionQueries = 0
        val engine = UnifiedSearchEngine(
            ytmSearch = { query ->
                when (query) {
                    "Kesariya" -> YtmSearchBundle(songs = listOf(official))
                    "Kesariya Arijit Singh" -> {
                        expansionQueries++
                        YtmSearchBundle(collections = listOf(album, playlist), artists = listOf(artist))
                    }
                    else -> YtmSearchBundle()
                }
            },
            relatedSongs = { _, _ -> listOf(related) },
            fallbackSearch = { YouTube.TopResults(emptyList(), emptyList(), emptyList(), emptyList()) },
        )

        val response = engine.search("Kesariya")
        assertEquals(1, expansionQueries)
        assertEquals(1, response.sections.count { it.kind == SearchSectionKind.ALBUMS })
        assertEquals(1, response.sections.count { it.kind == SearchSectionKind.PLAYLISTS })
        assertEquals(1, response.sections.count { it.kind == SearchSectionKind.ARTISTS })
    }

    @Test
    fun searchUsesTopEntityCategoryOrderWithoutDroppingSections() = runBlocking {
        val engine = UnifiedSearchEngine(
            ytmSearch = { query ->
                if (query == "Kesariya Arijit Singh") {
                    YtmSearchBundle(
                        songs = listOf(related),
                        collections = listOf(album, playlist),
                        artists = listOf(artist),
                    )
                } else {
                    YtmSearchBundle(
                        songs = listOf(official),
                        collections = listOf(album),
                        artists = listOf(artist),
                        continuationToken = "CONT1",
                    )
                }
            },
            relatedSongs = { _, _ -> listOf(related) },
            fallbackSearch = {
                YouTube.TopResults(
                    songs = listOf(thirdPartyVideo),
                    artists = emptyList(),
                    albums = emptyList(),
                    playlists = emptyList(),
                )
            },
        )

        val response = engine.search("Kesariya")

        assertEquals(
            listOf(
                SearchSectionKind.TOP_RESULT,
                SearchSectionKind.SONGS,
                SearchSectionKind.RELATED_SONGS,
                SearchSectionKind.ALBUMS,
                SearchSectionKind.ARTISTS,
                SearchSectionKind.PLAYLISTS,
                SearchSectionKind.MORE_FROM_YOUTUBE,
            ),
            response.sections.map { it.kind },
        )
        assertEquals(7, response.sections.size)
    }

    @Test
    fun searchProgressiveEmitsStageOneImmediatelyBeforeSlowRelatedAndCollateralComplete() = runBlocking {
        var relatedStartedAt = 0L
        var collateralStartedAt = 0L
        val emissions = UnifiedSearchEngine(
            ytmSearch = { query ->
                if (query == "Kesariya Arijit Singh") {
                    collateralStartedAt = System.currentTimeMillis()
                    delay(200)
                    YtmSearchBundle(collections = listOf(album, playlist), artists = listOf(artist))
                } else {
                    YtmSearchBundle(
                        songs = listOf(official),
                        collections = listOf(album),
                        artists = listOf(artist),
                        continuationToken = "CONT_PROGRESSIVE",
                    )
                }
            },
            relatedSongs = { _, _ ->
                relatedStartedAt = System.currentTimeMillis()
                delay(200)
                listOf(related)
            },
            fallbackSearch = {
                delay(700)
                YouTube.TopResults(
                    songs = listOf(thirdPartyVideo),
                    artists = emptyList(),
                    albums = emptyList(),
                    playlists = emptyList(),
                )
            },
        ).searchProgressive("Kesariya").toList()

        assertTrue("Expected initial Stage 1 emission + enriched Stage 2 emission", emissions.size >= 2)
        val stage1 = emissions.first()
        val finalStage = emissions.last()

        assertTrue(stage1.sections.any { it.kind == SearchSectionKind.SONGS })
        assertTrue(stage1.sections.none { it.kind == SearchSectionKind.RELATED_SONGS })
        assertTrue(finalStage.sections.any { it.kind == SearchSectionKind.RELATED_SONGS })
        assertTrue(finalStage.sections.any { it.kind == SearchSectionKind.PLAYLISTS })
        assertTrue(finalStage.sections.any { it.kind == SearchSectionKind.MORE_FROM_YOUTUBE })
        assertTrue(
            "Stage 2 relatedSongs and collateral should start concurrently",
            kotlin.math.abs(relatedStartedAt - collateralStartedAt) < 120L,
        )
    }
}
