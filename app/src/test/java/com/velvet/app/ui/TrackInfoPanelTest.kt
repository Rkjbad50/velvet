package com.velvet.app.ui

import com.velvet.app.data.AlbumRef
import com.velvet.app.data.ArtistRef
import com.velvet.app.data.Song
import com.velvet.app.data.StreamResolver
import com.velvet.app.search.BrowseCard
import com.velvet.app.search.BrowseTarget
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TrackInfoPanelTest {

    @Test
    fun `buildTrackInfoRows shows Unknown instead of guessing missing fields`() {
        val song = Song(id = "vid1", title = "Song", artist = "")
        val rows = buildTrackInfoRows(song, resolved = null).associateBy { it.label }
        assertEquals("Unknown", rows["Artists"]?.value)
        assertEquals("Unknown", rows["Album"]?.value)
        assertEquals("Unknown", rows["Duration"]?.value)
        assertEquals("Unknown", rows["Audio source"]?.value)
        assertEquals("Unknown", rows["Quality"]?.value)
        assertEquals("vid1", rows["Video ID"]?.value)
        assertTrue(rows["Video ID"]?.copyable == true)
    }

    @Test
    fun `buildTrackInfoRows reports resolved source and quality accurately`() {
        val song = Song(id = "js_99", title = "Track", artist = "Arijit Singh", album = "Brahmastra", durationSec = 268L)
        val resolved = StreamResolver.Resolved(
            url = "https://cdn.example.com/a.mp4",
            headers = emptyMap(),
            expiresAtMs = 999_999L,
            quality = "AAC 320K",
            rendition = "js_99_320",
            fast = true,
            clientId = "JIOSAAVN",
        )
        val rows = buildTrackInfoRows(song, resolved).associateBy { it.label }
        assertEquals("Brahmastra", rows["Album"]?.value)
        assertEquals("4:28", rows["Duration"]?.value)
        assertEquals("JioSaavn", rows["Audio source"]?.value)
        assertEquals("AAC 320K", rows["Quality"]?.value)
    }

    @Test
    fun `matchAlbumFromCards requires both album and artist match`() {
        val song = Song(id = "s1", title = "T", artist = "Arijit Singh", album = "Aashiqui 2")
        val wrongArtist = BrowseCard("Aashiqui 2", "Someone Else", null, false, BrowseTarget.AlbumTarget(AlbumRef("u1", "Aashiqui 2", "Someone Else", null, true)))
        val rightAlbum = BrowseCard("Aashiqui 2", "Arijit Singh", null, false, BrowseTarget.AlbumTarget(AlbumRef("u2", "Aashiqui 2", "Album • Arijit Singh", null, true)))

        assertNull(matchAlbumFromCards(song, listOf(wrongArtist)))
        assertEquals("u2", matchAlbumFromCards(song, listOf(wrongArtist, rightAlbum))?.url)
    }

    @Test
    fun `matchArtistFromCards resolves exact or contained primary artist`() {
        val song = Song(id = "s1", title = "T", artist = "Shreya Ghoshal, Arijit Singh")
        val card = BrowseCard("Shreya Ghoshal", "Artist", null, true, BrowseTarget.ArtistTarget(ArtistRef("a1", "Shreya Ghoshal")))
        assertEquals("a1", matchArtistFromCards(song, listOf(card))?.url)
    }
}
