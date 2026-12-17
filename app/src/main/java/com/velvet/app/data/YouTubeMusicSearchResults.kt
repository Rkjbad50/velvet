package com.velvet.app.data

/** One album or playlist discovered from a live YouTube Music search response. */
data class YtmCollection(
    val browseId: String,
    val title: String,
    val subtitle: String,
    val thumb: String?,
    val isAlbum: Boolean,
)

/** A complete, unfiltered YouTube Music search page. */
data class YtmSearchBundle(
    val songs: List<Song> = emptyList(),
    val artists: List<ArtistRef> = emptyList(),
    val collections: List<YtmCollection> = emptyList(),
    val continuationToken: String? = null,
    val preserveProviderOrder: Boolean = false,
)
