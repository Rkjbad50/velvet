package com.velvet.app.unit

import com.velvet.app.data.ArtistCredit
import com.velvet.app.data.ArtistRef
import com.velvet.app.data.Song
import com.velvet.app.data.YouTube
import com.velvet.app.ui.artistFeaturingSongs
import com.velvet.app.ui.artistPopularCount
import com.velvet.app.ui.artistReleaseCount
import org.junit.Assert.assertEquals
import org.junit.Test

class ArtistPageSectionsTest {

    private val artist = ArtistRef("https://music.youtube.com/channel/UCowner", "Artist")

    @Test
    fun sectionLimitsCollapseAndExpandAsReferenceLayoutExpects() {
        assertEquals(5, artistPopularCount(false))
        assertEquals(10, artistPopularCount(true))
        assertEquals(6, artistReleaseCount(false))
        assertEquals(Int.MAX_VALUE, artistReleaseCount(true))
    }

    @Test
    fun featuringSectionOnlyUsesTracksWithMoreThanOneCredit() {
        val collab = Song(
            id = "collab",
            title = "Collab",
            artist = "Artist One, Artist Two",
            artistCredits = listOf(
                ArtistCredit("Artist One", "https://music.youtube.com/channel/UCone"),
                ArtistCredit("Artist Two", "https://music.youtube.com/channel/UCtwo"),
            ),
        )
        val solo = Song(
            id = "solo",
            title = "Solo",
            artist = "Artist",
            artistCredits = listOf(ArtistCredit("Artist", artist.url)),
        )
        val page = YouTube.ArtistPage(
            artist = artist,
            banner = null,
            popular = listOf(collab, solo),
            albums = emptyList(),
            videos = emptyList(),
            related = emptyList(),
        )

        assertEquals(listOf(collab), artistFeaturingSongs(page))
    }
}
