package com.velvet.app.data.charts

/** One entry from a regional YouTube Music chart, in YouTube's own order. */
data class ChartTrack(
    val rank: Int,
    val videoId: String,
    val title: String,
    val artist: String,
    val thumbnailUrl: String?,
)

/** Outcome of a chart load. Stale means tracks came from the last successful offline copy. */
sealed interface ChartResult {
    data object Loading : ChartResult
    data class Ready(val tracks: List<ChartTrack>, val isStale: Boolean = false) : ChartResult
    data class Error(val message: String) : ChartResult
}
