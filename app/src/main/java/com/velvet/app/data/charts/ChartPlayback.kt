package com.velvet.app.data.charts

import com.velvet.app.data.Song

/** Converts a chart entry to the app's normal Song so Home uses the existing playback path. */
internal fun ChartTrack.asSong(): Song = Song(
    id = videoId,
    title = title,
    artist = artist,
    thumb = thumbnailUrl,
)
