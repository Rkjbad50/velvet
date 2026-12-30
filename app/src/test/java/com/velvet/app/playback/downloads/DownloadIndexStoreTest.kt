package com.velvet.app.playback.downloads

import com.velvet.app.data.Song
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class DownloadIndexStoreTest {

    @get:Rule
    val tmp = TemporaryFolder()

    @Test
    fun `shouldResetPartialDownload detects rendition and size mismatches`() {
        assertFalse(shouldResetPartialDownload(null, "js_abc_320", -1L, -1L))
        assertFalse(shouldResetPartialDownload("js_abc_320", "js_abc_320", 1000L, 1000L))
        assertTrue(shouldResetPartialDownload("js_abc_320", "itag_251", 1000L, -1L))
        assertTrue(shouldResetPartialDownload("js_abc_320", "js_abc_320", 1000L, 2000L))
    }

    @Test
    fun `index store round-trips entries and updates rendition`() {
        val file = tmp.newFile("downloads.json")
        val song = Song(id = "vid1", title = "Song", artist = "Artist")
        val store = DownloadIndexStore(file)
        store.put(DownloadEntry(song = song, addedAt = 123L, listId = "pl1"))
        store.updateRendition("vid1", rendition = "js_1_320", mime = "audio/mp4", size = 5000L)

        val reloaded = DownloadIndexStore(file).also { it.load() }
        val entry = reloaded.get("vid1")!!
        assertEquals("Song", entry.song.title)
        assertEquals("pl1", entry.listId)
        assertEquals("js_1_320", entry.rendition)
        assertEquals("audio/mp4", entry.mime)
        assertEquals(5000L, entry.size)

        reloaded.remove("vid1")
        assertTrue(reloaded.all().isEmpty())
    }
}
