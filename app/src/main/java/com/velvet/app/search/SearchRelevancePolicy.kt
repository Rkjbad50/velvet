package com.velvet.app.search

import kotlin.math.log10

/**
 * YouTube Music search filter params. Verified against ViMusic `Innertube.kt:75-80` (GPL-3).
 *
 * Each chip must issue its own search with its own params when filtered, rather than splitting one
 * mixed response client-side.
 */
object YtmSearchParams {
    /** No filter — the mixed "All" page. */
    const val ALL = ""

    const val SONGS = "EgWKAQIIAWoKEAkQBRAKEAMQBA%3D%3D"
    const val VIDEOS = "EgWKAQIQAWoKEAkQChAFEAMQBA%3D%3D"
    const val ALBUMS = "EgWKAQIYAWoKEAkQChAFEAMQBA%3D%3D"
    const val ARTISTS = "EgWKAQIgAWoKEAkQChAFEAMQBA%3D%3D"

    /** Playlists have no dedicated filter param; the All page's playlist shelf is the source. */
    fun forChip(chip: SearchChip): String = when (chip) {
        SearchChip.ALL -> ALL
        SearchChip.SONGS -> SONGS
        SearchChip.VIDEOS -> VIDEOS
        SearchChip.ALBUMS -> ALBUMS
        SearchChip.ARTISTS -> ARTISTS
        SearchChip.PLAYLISTS -> ALL
    }
}

enum class SearchChip { ALL, SONGS, VIDEOS, ALBUMS, ARTISTS, PLAYLISTS }

/**
 * One rendered section. Order is fixed, not source-driven — `cap` is what a section shows before
 * "See all"; `token` is that section's own continuation.
 */
data class SearchSectionState(
    val kind: SearchSectionKind,
    val title: String,
    val items: List<String> = emptyList(),
    val cap: Int = 5,
    val token: String? = null,
    val expanded: Boolean = false,
) {
    val visible: List<String> get() = if (expanded) items else items.take(cap)
    val hasMore: Boolean get() = items.size > visible.size || token != null
}

/**
 * Fixed order for the "All" chip. Artists sit above Albums because an artist query is the single
 * most common two-word search, and the artist card answers it in one row.
 */
val ALL_CHIP_ORDER = listOf(
    SearchSectionKind.TOP_RESULT,
    SearchSectionKind.SONGS,
    SearchSectionKind.ARTISTS,
    SearchSectionKind.ALBUMS,
    SearchSectionKind.PLAYLISTS,
    SearchSectionKind.MORE_FROM_YOUTUBE,
)

data class TopCandidate(
    val id: String,
    val title: String,
    val isOriginalAudio: Boolean,
    val isOfficial: Boolean,
    val viewCount: Long,
    val providerRank: Int,
)

/**
 * Chooses the Top result card.
 *
 * Rule order matters and is not tunable:
 *  1. Never a cover when an original is present.
 *  2. Exact normalised title match beats everything else.
 *  3. Official (topic / label) beats third party.
 *  4. Popularity breaks the remaining tie.
 *  5. Provider position breaks the last tie.
 */
object TopResultPolicy {

    fun choose(query: String, candidates: List<TopCandidate>): TopCandidate? {
        if (candidates.isEmpty()) return null
        val originals = candidates.filter { it.isOriginalAudio }
        val pool = if (originals.isNotEmpty()) originals else candidates
        val normalisedQuery = normalize(query)
        return pool.maxWithOrNull(
            compareBy<TopCandidate> { if (normalize(it.title) == normalisedQuery) 1 else 0 }
                .thenBy { if (it.isOfficial) 1 else 0 }
                .thenBy { log10(it.viewCount.toDouble() + 1.0) }
                .thenBy { -it.providerRank },
        )
    }

    fun normalize(text: String): String = text
        .lowercase()
        .replace(Regex("[^\\p{L}\\p{N} ]"), " ")
        .replace(Regex("\\s+"), " ")
        .trim()
}

/**
 * Decides whether a row belongs in "More from YouTube".
 *
 * That section is the only place third-party uploads are allowed, which is why it must be pruned:
 * on an unfiltered response the tail is "anything that shares a word with the query" (podcasts,
 * interviews, unrelated songs).
 */
object MoreFromYouTubeFilter {

    private val nonMusicMarkers = listOf(
        "in conversation", "interview", "podcast", "reaction", "trailer", "teaser",
        "behind the scenes", "making of", "press meet", "vlog",
    )

    private val stopWords = setOf(
        "the", "a", "an", "of", "and", "ka", "ki", "ke", "me", "mein", "se", "ko", "hai", "ho",
    )

    fun keep(query: String, title: String, subtitle: String, minCoverage: Double = 1.0): Boolean {
        val haystack = "${title.lowercase()} ${subtitle.lowercase()}"
        if (nonMusicMarkers.any { haystack.contains(it) }) return false

        val queryTokens = tokenize(query).filterNot { it in stopWords }.distinct()
        if (queryTokens.isEmpty()) return false

        val hits = queryTokens.count { haystack.contains(it) }
        val coverage = hits.toDouble() / queryTokens.size.toDouble()
        // A one-or-two-word query must match all tokens; a longer query may miss one token at most.
        val required = if (queryTokens.size <= 2) 1.0 else maxOf(minCoverage, 1.0 - 1.0 / queryTokens.size)
        return coverage >= required
    }

    private fun tokenize(text: String): List<String> =
        text.lowercase().split(Regex("[^\\p{L}\\p{N}]+")).filter { it.isNotBlank() }
}
