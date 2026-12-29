package com.velvet.app.unit

import com.velvet.app.data.BackupCodec
import com.velvet.app.data.Downloads
import com.velvet.app.data.Library
import com.velvet.app.data.LibraryData
import com.velvet.app.data.LibraryStore
import com.velvet.app.data.LoadResult
import com.velvet.app.data.SearchRecentItem
import com.velvet.app.data.Song
import com.velvet.app.data.homePlaylists
import com.velvet.app.data.mergeLibraries
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class LibraryStoreTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private val song = Song("dQw4w9WgXcQ", "Never Gonna Give You Up", "Rick Astley", 213)

    @Test
    fun missingFileIsFirstRun() {
        assertEquals(LoadResult.Missing, LibraryStore(tmp.root).load())
    }

    @Test
    fun homeRanksPlayedPlaylistsAndPersistsTheCounts() {
        val library = Library(tmp.root)
        val most = library.createPlaylist("Most played", listOf(song))
        val second = library.createPlaylist("Second", listOf(song))
        val unused = library.createPlaylist("Unused", listOf(song))
        library.createPlaylist("Empty")
        library.recordPlaylistPlay(second)
        repeat(2) { library.recordPlaylistPlay(most) }
        library.flushBlocking()

        val saved = (LibraryStore(tmp.root).load() as LoadResult.Loaded).data
        assertEquals(listOf(most, second), saved.playlists.homePlaylists().map { it.id })
        assertEquals(0L, saved.playlists.single { it.id == unused }.playCount)
        val edited = saved.playlists.single { it.id == most }.let {
            it.copy(name = "Renamed", updatedAt = it.updatedAt + 1, playCount = 0, lastPlayedAt = 0)
        }
        val restored = mergeLibraries(saved, LibraryData(playlists = listOf(edited)))
        val first = restored.playlists.homePlaylists().first()
        assertEquals("Renamed", first.name)
        assertEquals(2L, first.playCount)
        assertTrue(first.lastPlayedAt > 0)
    }

    @Test
    fun saveThenLoadRoundTrips() {
        val store = LibraryStore(tmp.root)
        store.save(LibraryData(liked = listOf(song), autoplay = false))
        val loaded = store.load() as LoadResult.Loaded
        assertFalse(loaded.fromBackup)
        assertEquals(listOf(song), loaded.data.liked)
        assertFalse(loaded.data.autoplay)
    }

    @Test
    fun corruptFileFallsBackToLastGoodCopyAndIsKept() {
        val store = LibraryStore(tmp.root)
        store.save(LibraryData(liked = listOf(song)))
        store.load() // a successful load records the last good copy
        File(tmp.root, "library.json").writeText("{ this is not json")

        val result = store.load() as LoadResult.Loaded
        assertTrue(result.fromBackup)
        assertEquals(listOf(song), result.data.liked)
        assertTrue("damaged file must be kept", tmp.root.listFiles()!!.any { it.name.startsWith("library.json.corrupt-") })
    }

    @Test
    fun corruptFileWithoutBackupFailsWithoutDeletingIt() {
        File(tmp.root, "library.json").writeText("garbage")
        val result = LibraryStore(tmp.root).load()
        assertTrue(result is LoadResult.Failed)
        assertTrue((result as LoadResult.Failed).quarantined!!.exists())
    }

    @Test
    fun failedLoadIsNotCleanSoDownloadsAreLeftAlone() {
        File(tmp.root, "library.json").writeText("garbage")
        assertFalse(Library(tmp.root).loadedCleanly)
    }

    @Test
    fun versionOneFileWithoutNewFieldsLoadsWithDefaults() {
        // the shape written by builds before the library had a version or these settings
        File(tmp.root, "library.json").writeText(
            """{"liked":[{"id":"dQw4w9WgXcQ","title":"T","artist":"A"}],"autoplay":false}"""
        )
        val data = (LibraryStore(tmp.root).load() as LoadResult.Loaded).data
        assertEquals(LibraryData.CURRENT_VERSION, data.version)
        assertFalse(data.autoplay)
        assertTrue(data.autoLyrics)
        assertTrue(data.pendingDownloads.isEmpty())
    }

    @Test
    fun libraryChangesReachDisk() {
        val library = Library(tmp.root)
        library.toggleLike(song)
        library.completeDownload(song)
        library.flushBlocking()

        val data = (LibraryStore(tmp.root).load() as LoadResult.Loaded).data
        assertEquals(listOf(song), data.liked)
        assertEquals(listOf(song), data.downloads)
        assertTrue(data.pendingDownloads.isEmpty())
    }

    @Test
    fun completingADownloadClearsItsPendingEntry() {
        val library = Library(tmp.root)
        library.addPendingDownload(song)
        assertEquals(1, library.data.value.pendingDownloads.size)
        library.completeDownload(song)
        assertTrue(library.data.value.pendingDownloads.isEmpty())
        assertEquals(1, library.data.value.downloads.size)
    }

    @Test
    fun seekbarStylePersistsCorrectly() {
        val library = Library(tmp.root)
        assertEquals("MINIMAL", library.data.value.seekbarStyle)

        library.setSeekbarStyle("DOT_MATRIX")
        library.flushBlocking()

        val loaded = (LibraryStore(tmp.root).load() as LoadResult.Loaded).data
        assertEquals("DOT_MATRIX", loaded.seekbarStyle)
    }

    @Test
    fun showPulseWavePersistsCorrectly() {
        val library = Library(tmp.root)
        assertTrue(library.data.value.showPulseWave)

        library.setShowPulseWave(false)
        library.flushBlocking()

        val loaded = (LibraryStore(tmp.root).load() as LoadResult.Loaded).data
        assertFalse(loaded.showPulseWave)
    }

    @Test
    fun legacyLibraryFileWithCrossfadeSecondsLoadsCleanlyWithoutErrors() {
        // Old library.json containing crossfadeSeconds must deserialize cleanly ignoring the unknown field
        File(tmp.root, "library.json").writeText(
            """{"version":2,"liked":[{"id":"dQw4w9WgXcQ","title":"T","artist":"A"}],"crossfadeSeconds":4.5,"seekbarStyle":"DOT_MATRIX"}"""
        )
        val result = LibraryStore(tmp.root).load()
        assertTrue(result is LoadResult.Loaded)
        val data = (result as LoadResult.Loaded).data
        assertEquals("DOT_MATRIX", data.seekbarStyle)
        assertEquals(1, data.liked.size)
        assertEquals("dQw4w9WgXcQ", data.liked.first().id)
    }

    @Test
    fun legacyBackupFileWithCrossfadeSecondsDecodesAndRestoresCleanly() {
        // Backup JSON containing crossfadeSeconds must decode and merge cleanly
        val legacyBackupJson = """
            {
              "app": "VELVET",
              "backupVersion": 1,
              "exportedAt": 1700000000000,
              "library": {
                "version": 2,
                "liked": [
                  {"id": "dQw4w9WgXcQ", "title": "Never Gonna Give You Up", "artist": "Rick Astley", "durationSec": 213}
                ],
                "crossfadeSeconds": 6.0,
                "seekbarStyle": "RETRO_WAVE"
              }
            }
        """.trimIndent()

        val incoming = BackupCodec.decode(legacyBackupJson)
        assertEquals("RETRO_WAVE", incoming.seekbarStyle)
        assertEquals(1, incoming.liked.size)
        assertEquals("dQw4w9WgXcQ", incoming.liked.first().id)

        val merged = mergeLibraries(LibraryData(), incoming)
        assertEquals(1, merged.liked.size)
        assertEquals("dQw4w9WgXcQ", merged.liked.first().id)
    }

    @Test
    fun backupRecoveryDoesNotDeleteDownloadsAddedAfterTheBackup() {
        val songA = Song("aaaaaaaaaaa", "Song A", "Artist")
        val songB = Song("bbbbbbbbbbb", "Song B", "Artist")
        val libraryDir = tmp.newFolder("library")

        val first = Library(libraryDir)
        first.completeDownload(songA)
        first.flushBlocking()
        LibraryStore(libraryDir).load() // records the snapshot containing only A

        val second = Library(libraryDir)
        second.completeDownload(songB)
        second.flushBlocking()
        File(libraryDir, "library.json").writeText("{ this is not json")

        val recovered = Library(libraryDir)
        assertTrue((recovered.loadResult as LoadResult.Loaded).fromBackup)
        assertTrue("existing callers still see a usable library", recovered.loadedCleanly)
        assertFalse("a stale snapshot is not trusted for file cleanup", recovered.trustedForFileCleanup)
        assertEquals(listOf("aaaaaaaaaaa"), recovered.data.value.downloads.map { it.id })

        val downloadsDir = tmp.newFolder("downloads")
        val fileB = File(downloadsDir, songB.id).apply { writeText("offline-audio") }
        Downloads.deleteUntrackedDownloadFiles(downloadsDir, recovered.data.value, recovered.trustedForFileCleanup)
        assertTrue("download added after the backup must survive", fileB.exists())

        Downloads.deleteUntrackedDownloadFiles(downloadsDir, recovered.data.value, trustedForFileCleanup = true)
        assertFalse("control: a clean load still removes unknown files", fileB.exists())
    }

    @Test
    fun searchRecentsDeduplicateCapPersistAndClearWithLegacySearches() {
        val library = Library(tmp.root)
        library.addSearch("lofi beats")
        assertEquals(listOf("lofi beats"), library.data.value.searches)
        assertEquals(listOf("query:lofi beats"), library.data.value.searchRecents.map { it.key })

        val s1 = SearchRecentItem(key = "song:1", kind = "SONG", title = "Song 1", subtitle = "Artist 1", song = song)
        library.addSearchRecent(s1)
        assertEquals("song:1", library.data.value.searchRecents.first().key)

        // Add 22 more unique items to confirm cap at 20
        for (i in 2..23) {
            library.addSearchRecent(SearchRecentItem(key = "song:$i", kind = "SONG", title = "Song $i"))
        }
        assertEquals(20, library.data.value.searchRecents.size)
        assertEquals("song:23", library.data.value.searchRecents.first().key)

        // Re-adding an existing key moves it to front without duplicating
        library.addSearchRecent(SearchRecentItem(key = "song:10", kind = "SONG", title = "Song 10"))
        assertEquals(20, library.data.value.searchRecents.size)
        assertEquals("song:10", library.data.value.searchRecents.first().key)

        // Remove query syncs legacy searches
        library.addSearch("bhajan")
        library.removeSearchRecent("query:bhajan")
        assertFalse(library.data.value.searches.contains("bhajan"))
        assertFalse(library.data.value.searchRecents.any { it.key == "query:bhajan" })

        library.flushBlocking()
        val reloaded = (LibraryStore(tmp.root).load() as LoadResult.Loaded).data
        assertEquals("song:10", reloaded.searchRecents.first().key)
        assertEquals(19, reloaded.searchRecents.size)

        library.clearSearches()
        assertTrue(library.data.value.searches.isEmpty())
        assertTrue(library.data.value.searchRecents.isEmpty())
    }
}
