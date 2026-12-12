package com.velvet.app.search

import com.velvet.app.data.AlbumRef
import com.velvet.app.data.ArtistRef
import com.velvet.app.data.Song
import com.velvet.app.recommendation.model.SourceTrustTier

/** What a search result actually is, independent of the backend that returned it. */
enum class SearchEntityKind {
    SONG,
    ALBUM,
    PLAYLIST,
    ARTIST,
}

/** Live source used for a result. Several sources can contribute to one section. */
enum class SearchSource {
    YOUTUBE_MUSIC,
    YOUTUBE,
    SONG_RADIO,
    LOCAL,
}

/** How closely an item matches the query; used for ordering, never for hard rejection. */
enum class SearchMatchStrength {
    EXACT,
    STRONG,
    RELATED,
    WEAK,
}

/**
 * One dynamic result row. All hard rules are ordering signals here: variants, videos and
 * third-party uploads are still shown because Search is a discovery surface, not a queue.
 */
data class SearchEntity(
    val key: String,
    val kind: SearchEntityKind,
    val title: String,
    val subtitle: String,
    val thumb: String?,
    val tier: SourceTrustTier,
    val match: SearchMatchStrength,
    val score: Int,
    val source: SearchSource,
    val song: Song? = null,
    val album: AlbumRef? = null,
    val artist: ArtistRef? = null,
) {
    val isMoreFromYouTube: Boolean get() = tier == SourceTrustTier.THIRD_PARTY
}

enum class SearchSectionKind {
    TOP_RESULT,
    SONGS,
    RELATED_SONGS,
    PLAYLISTS,
    ALBUMS,
    ARTISTS,
    MORE_FROM_YOUTUBE,
}

/** A section appears only when it has content or is actively loading. */
data class SearchSection(
    val kind: SearchSectionKind,
    val title: String,
    val entities: List<SearchEntity> = emptyList(),
    val loading: Boolean = false,
    val error: String? = null,
    val hasMore: Boolean = false,
    val continuationToken: String? = null,
)
