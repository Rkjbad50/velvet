package com.velvet.app.playback

enum class QueueSourceKind { ALBUM, PLAYLIST, ARTIST_RADIO, SONG_RADIO, SEARCH, AUTOPLAY, LIKED }

data class QueueSource(val kind: QueueSourceKind, val label: String)

/**
 * Header text for the queue sheet.
 *
 * The label must come from the source the queue was started from — an album name for an album, an
 * artist name for artist radio — and must never fall back to the seed's artist when the source is
 * Autoplay.
 */
object QueueSourceLabel {
    fun render(source: QueueSource): String = when (source.kind) {
        QueueSourceKind.ALBUM -> "Playing from album\n${source.label}"
        QueueSourceKind.PLAYLIST -> "Playing from playlist\n${source.label}"
        QueueSourceKind.ARTIST_RADIO -> "Artist radio\n${source.label}"
        QueueSourceKind.SONG_RADIO -> "Song radio\n${source.label}"
        QueueSourceKind.SEARCH -> "Playing from search"
        QueueSourceKind.LIKED -> "Playing from liked songs"
        QueueSourceKind.AUTOPLAY -> "Autoplay"
    }
}
