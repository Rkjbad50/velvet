package com.velvet.app.playback

/**
 * Pure policy for Step 2:
 * - First 403/410 refreshes the same source URL without blocking the client.
 * - Cached bytes are preserved when the refreshed rendition matches the previous rendition.
 */
internal fun shouldRefreshSameSource(httpCode: Int?, alreadyRefreshed: Boolean): Boolean =
    !alreadyRefreshed && (httpCode == 403 || httpCode == 410)

internal fun shouldEvictOnRefresh(prevRendition: String?, newRendition: String?): Boolean {
    if (prevRendition.isNullOrBlank() || newRendition.isNullOrBlank()) return false
    return prevRendition != newRendition
}
