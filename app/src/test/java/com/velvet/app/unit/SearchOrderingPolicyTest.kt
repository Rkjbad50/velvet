package com.velvet.app.unit

import com.velvet.app.recommendation.model.SourceTrustTier
import com.velvet.app.search.SearchEntity
import com.velvet.app.search.SearchEntityKind
import com.velvet.app.search.SearchMatchStrength
import com.velvet.app.search.SearchOrderingPolicy
import com.velvet.app.search.SearchSection
import com.velvet.app.search.SearchSectionKind
import com.velvet.app.search.SearchSource
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SearchOrderingPolicyTest {

    private fun entity(
        key: String,
        kind: SearchEntityKind,
        title: String = key,
        score: Int = 50,
    ) = SearchEntity(
        key = key,
        kind = kind,
        title = title,
        subtitle = "",
        thumb = null,
        tier = SourceTrustTier.OFFICIAL,
        match = SearchMatchStrength.EXACT,
        score = score,
        source = SearchSource.YOUTUBE_MUSIC,
    )

    private fun section(kind: SearchSectionKind, vararg entities: SearchEntity) = SearchSection(
        kind = kind,
        title = kind.name,
        entities = entities.toList(),
    )

    private fun baseSections(top: SearchEntity? = null): List<SearchSection> = buildList {
        if (top != null) add(section(SearchSectionKind.TOP_RESULT, top))
        add(section(SearchSectionKind.SONGS, entity("song-1", SearchEntityKind.SONG)))
        add(section(SearchSectionKind.RELATED_SONGS, entity("related-1", SearchEntityKind.SONG)))
        add(section(SearchSectionKind.PLAYLISTS, entity("playlist-1", SearchEntityKind.PLAYLIST)))
        add(section(SearchSectionKind.ALBUMS, entity("album-1", SearchEntityKind.ALBUM)))
        add(section(SearchSectionKind.ARTISTS, entity("artist-1", SearchEntityKind.ARTIST)))
        add(section(SearchSectionKind.MORE_FROM_YOUTUBE, entity("video-1", SearchEntityKind.SONG)))
    }

    @Test
    fun artistTopEntityMovesArtistsFirstWithoutDroppingAnySection() {
        val sections = baseSections(entity("artist-top", SearchEntityKind.ARTIST))

        val ordered = SearchOrderingPolicy.orderSectionsByTopEntity(
            sections,
            entity("artist-top", SearchEntityKind.ARTIST),
        )

        assertEquals(
            listOf(
                SearchSectionKind.TOP_RESULT,
                SearchSectionKind.ARTISTS,
                SearchSectionKind.SONGS,
                SearchSectionKind.RELATED_SONGS,
                SearchSectionKind.ALBUMS,
                SearchSectionKind.PLAYLISTS,
                SearchSectionKind.MORE_FROM_YOUTUBE,
            ),
            ordered.map { it.kind },
        )
        assertEquals(sections.size, ordered.size)
        assertEquals(sections.map { it.entities }.toSet(), ordered.map { it.entities }.toSet())
    }

    @Test
    fun albumAndPlaylistTopEntitiesUseTheirOwnCategoryOrder() {
        val sections = baseSections()

        val albumFirst = SearchOrderingPolicy.orderSectionsByTopEntity(
            sections,
            entity("album-top", SearchEntityKind.ALBUM),
        )
        val playlistFirst = SearchOrderingPolicy.orderSectionsByTopEntity(
            sections,
            entity("playlist-top", SearchEntityKind.PLAYLIST),
        )

        assertEquals(
            listOf(
                SearchSectionKind.ALBUMS,
                SearchSectionKind.SONGS,
                SearchSectionKind.RELATED_SONGS,
                SearchSectionKind.ARTISTS,
                SearchSectionKind.PLAYLISTS,
                SearchSectionKind.MORE_FROM_YOUTUBE,
            ),
            albumFirst.map { it.kind },
        )
        assertEquals(
            listOf(
                SearchSectionKind.PLAYLISTS,
                SearchSectionKind.SONGS,
                SearchSectionKind.RELATED_SONGS,
                SearchSectionKind.ALBUMS,
                SearchSectionKind.ARTISTS,
                SearchSectionKind.MORE_FROM_YOUTUBE,
            ),
            playlistFirst.map { it.kind },
        )
    }

    @Test
    fun nullTopEntityKeepsSongFirstDefault() {
        val ordered = SearchOrderingPolicy.orderSectionsByTopEntity(baseSections(), null)

        assertEquals(
            listOf(
                SearchSectionKind.SONGS,
                SearchSectionKind.RELATED_SONGS,
                SearchSectionKind.ALBUMS,
                SearchSectionKind.ARTISTS,
                SearchSectionKind.PLAYLISTS,
                SearchSectionKind.MORE_FROM_YOUTUBE,
            ),
            ordered.map { it.kind },
        )
    }

    @Test
    fun stableDedupKeepsTheFirstOccurrenceOnly() {
        val first = entity("duplicate", SearchEntityKind.SONG, title = "Original", score = 10)
        val later = entity("duplicate", SearchEntityKind.SONG, title = "Later upload", score = 99)

        assertEquals(listOf(first), SearchOrderingPolicy.dedupByIdStable(listOf(first, later)))
    }

    @Test
    fun continuationMergeDropsSeenRowsAndStopsOnAnEmptyPage() {
        val first = entity("song-1", SearchEntityKind.SONG)
        val second = entity("song-2", SearchEntityKind.SONG)
        val third = entity("song-3", SearchEntityKind.SONG)

        val merged = SearchOrderingPolicy.mergeContinuationPage(
            existing = listOf(first, second),
            next = listOf(second, third),
            nextContinuation = "CONT2",
        )

        assertEquals(listOf(first, second, third), merged.entities)
        assertEquals("CONT2", merged.continuationToken)

        val stopped = SearchOrderingPolicy.mergeContinuationPage(
            existing = merged.entities,
            next = emptyList(),
            nextContinuation = null,
        )

        assertEquals(merged.entities, stopped.entities)
        assertNull(stopped.continuationToken)
    }

    @Test
    fun suggestionsAlreadyInHistoryAreRemovedCaseInsensitively() {
        val suggestions = listOf(
            "Daft Punk",
            "Daft Punk live",
            "phoenix",
            "phoenix",
        )

        assertEquals(
            listOf("Daft Punk live", "phoenix"),
            SearchOrderingPolicy.dedupeSuggestionsAgainstHistory(
                suggestions = suggestions,
                historyQueries = listOf("daft punk"),
                maxSuggestions = 2,
            ),
        )
    }

    @Test
    fun suggestionsAreTrimmedAndUnrelatedRowsSurvive() {
        assertEquals(
            listOf("phoenix", "nirvana"),
            SearchOrderingPolicy.dedupeSuggestionsAgainstHistory(
                suggestions = listOf("  phoenix ", "", "Phoenix", "nirvana"),
                historyQueries = listOf("radiohead"),
            ),
        )
    }
}
