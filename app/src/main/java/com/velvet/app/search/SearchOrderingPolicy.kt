package com.velvet.app.search

import java.util.Locale

/**
 * Pure ordering helpers adapted from Vivi Music's observed Search behaviour.
 *
 * These functions only reorder or merge rows that VELVET already has. They never drop a row
 * because of source, language, match strength or tier; the engine and UI decide when to call them.
 */
object SearchOrderingPolicy {

    private val DYNAMIC_CATEGORY_ORDER = listOf(
        SearchSectionKind.SONGS,
        SearchSectionKind.RELATED_SONGS,
        SearchSectionKind.ALBUMS,
        SearchSectionKind.ARTISTS,
        SearchSectionKind.PLAYLISTS,
    )

    /**
     * Keeps the editorial top result first and the third-party bucket last. Every other section is
     * sorted by the category of the top result, with a song-first default.
     */
    fun orderSectionsByTopEntity(
        sections: List<SearchSection>,
        topEntity: SearchEntity?,
    ): List<SearchSection> {
        val pinnedFirst = sections.filter { it.kind == SearchSectionKind.TOP_RESULT }
        val pinnedLast = sections.filter { it.kind == SearchSectionKind.MORE_FROM_YOUTUBE }
        val rest = sections.filter {
            it.kind != SearchSectionKind.TOP_RESULT && it.kind != SearchSectionKind.MORE_FROM_YOUTUBE
        }
        val rank = categoryOrder(topEntity?.kind)
            .mapIndexed { index, kind -> kind to index }
            .toMap()
        return pinnedFirst + rest.sortedWith(compareBy { rank[it.kind] ?: Int.MAX_VALUE }) + pinnedLast
    }

    /** First occurrence wins, deduplicating by both entity key and song videoId cleanly. */
    fun dedupByIdStable(entities: List<SearchEntity>): List<SearchEntity> {
        val seenKeys = HashSet<String>(entities.size)
        val seenSongIds = HashSet<String>(entities.size)
        val out = ArrayList<SearchEntity>(entities.size)
        for (entity in entities) {
            if (!seenKeys.add(entity.key)) continue
            val songId = entity.song?.id
            if (!songId.isNullOrBlank() && !seenSongIds.add(songId)) continue
            out.add(entity)
        }
        return out.toList()
    }

    /** Appends a continuation page and clears paging only when the page is empty. */
    fun mergeContinuationPage(
        existing: List<SearchEntity>,
        next: List<SearchEntity>,
        nextContinuation: String?,
    ): SearchPageMerge = SearchPageMerge(
        entities = dedupByIdStable(existing + next),
        continuationToken = nextContinuation.takeIf { next.isNotEmpty() },
    )

    /**
     * Safe Page 2+ append for unified search:
     * - Deduplicates incoming items against all already-loaded entities (keys + videoIds).
     * - Never modifies or re-sorts already-rendered sections above "More from YouTube".
     * - Appends newly fetched song results strictly to the end of "More from YouTube" (creating it at the bottom if absent).
     * - Emits immutable list copies so scrolling UI never races with background mutations.
     */
    fun appendUnifiedContinuationPage(
        current: UnifiedSearchResponse,
        page: SearchPageMerge,
    ): UnifiedSearchResponse {
        val existingKeys = HashSet<String>()
        val existingSongIds = HashSet<String>()
        for (section in current.sections) {
            for (entity in section.entities) {
                existingKeys.add(entity.key)
                val sid = entity.song?.id
                if (!sid.isNullOrBlank()) existingSongIds.add(sid)
            }
        }

        val freshSongs = dedupByIdStable(
            page.entities.filter { entity ->
                entity.kind == SearchEntityKind.SONG &&
                    entity.key !in existingKeys &&
                    (entity.song == null || entity.song.id.isBlank() || entity.song.id !in existingSongIds)
            },
        )
        val nextToken = page.continuationToken.takeIf { freshSongs.isNotEmpty() }
        if (freshSongs.isEmpty()) {
            return current.copy(
                sections = current.sections.map { sec ->
                    if (sec.kind == SearchSectionKind.SONGS || sec.kind == SearchSectionKind.MORE_FROM_YOUTUBE) {
                        sec.copy(hasMore = false, continuationToken = null)
                    } else {
                        sec
                    }
                }.toList(),
                continuationToken = null,
            )
        }

        val hasMoreFromYt = current.sections.any { it.kind == SearchSectionKind.MORE_FROM_YOUTUBE }
        val updatedSections = buildList {
            for (section in current.sections) {
                when (section.kind) {
                    SearchSectionKind.MORE_FROM_YOUTUBE -> add(
                        section.copy(
                            entities = dedupByIdStable(section.entities + freshSongs),
                            hasMore = nextToken != null,
                            continuationToken = nextToken,
                        ),
                    )
                    SearchSectionKind.SONGS -> add(
                        section.copy(
                            hasMore = nextToken != null,
                            continuationToken = nextToken,
                        ),
                    )
                    else -> add(section)
                }
            }
            if (!hasMoreFromYt) {
                add(
                    SearchSection(
                        kind = SearchSectionKind.MORE_FROM_YOUTUBE,
                        title = "More from YouTube",
                        entities = freshSongs,
                        hasMore = nextToken != null,
                        continuationToken = nextToken,
                    ),
                )
            }
        }

        return current.copy(
            sections = updatedSections.toList(),
            continuationToken = nextToken,
        )
    }

    /**
     * Removes suggestions already present in history, case-insensitively. Unrelated suggestions
     * are preserved in source order.
     */
    fun dedupeSuggestionsAgainstHistory(
        suggestions: List<String>,
        historyQueries: List<String>,
        maxSuggestions: Int = Int.MAX_VALUE,
    ): List<String> {
        if (maxSuggestions <= 0) return emptyList()
        val historyKeys = historyQueries.map(::normalize).toSet()
        val seen = HashSet<String>()
        return suggestions.map { it.trim() }
            .filter { it.isNotBlank() }
            .filter { seen.add(normalize(it)) }
            .filterNot { normalize(it) in historyKeys }
            .take(maxSuggestions)
    }

    private fun categoryOrder(kind: SearchEntityKind?): List<SearchSectionKind> = when (kind) {
        SearchEntityKind.ARTIST -> listOf(
            SearchSectionKind.ARTISTS,
            SearchSectionKind.SONGS,
            SearchSectionKind.RELATED_SONGS,
            SearchSectionKind.ALBUMS,
            SearchSectionKind.PLAYLISTS,
        )
        SearchEntityKind.ALBUM -> listOf(
            SearchSectionKind.ALBUMS,
            SearchSectionKind.SONGS,
            SearchSectionKind.RELATED_SONGS,
            SearchSectionKind.ARTISTS,
            SearchSectionKind.PLAYLISTS,
        )
        SearchEntityKind.PLAYLIST -> listOf(
            SearchSectionKind.PLAYLISTS,
            SearchSectionKind.SONGS,
            SearchSectionKind.RELATED_SONGS,
            SearchSectionKind.ALBUMS,
            SearchSectionKind.ARTISTS,
        )
        else -> DYNAMIC_CATEGORY_ORDER
    }

    private fun normalize(value: String): String = value.trim().lowercase(Locale.ROOT)
}

data class SearchPageMerge(
    val entities: List<SearchEntity>,
    val continuationToken: String?,
)
