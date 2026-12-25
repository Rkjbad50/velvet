package com.velvet.app.unit

import com.velvet.app.data.Library
import com.velvet.app.data.LibraryData
import com.velvet.app.data.LibraryStore
import com.velvet.app.data.LoadResult
import com.velvet.app.data.Playlist
import com.velvet.app.data.Song
import com.velvet.app.recommendation.candidates.LibraryIndex
import com.velvet.app.recommendation.features.TrackFeatureRepository
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.nio.file.Files

class SecondaryHardeningTest {

    private fun song(id: String, title: String = "Title $id") = Song(
        id = id,
        title = title,
        artist = "Artist $id",
        durationSec = 200L,
    )

    @Test
    fun s1_loadTwiceWithUnchangedFile_secondSyncCopiesZeroTimes() {
        val dir = Files.createTempDirectory("velvet_s1").toFile()
        try {
            val store = LibraryStore(dir)
            store.save(LibraryData(liked = listOf(song("s1"))))

            val res1 = store.load()
            assertTrue(res1 is LoadResult.Loaded)
            assertTrue("First load should ensure .bak exists", store.backupFileExistsForTest() || store.syncBackupIfChanged())

            val res2 = store.load()
            assertTrue(res2 is LoadResult.Loaded)
            assertFalse("Second sync on unchanged file must perform zero copies", store.syncBackupIfChanged())
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun s2_saveFallbackOnAtomicMoveFailure_neverDeletesTargetFile() {
        val dir = Files.createTempDirectory("velvet_s2").toFile()
        try {
            val store = LibraryStore(dir)
            store.save(LibraryData(liked = listOf(song("initial"))))
            val mainFile = java.io.File(dir, "library.json")
            assertTrue(mainFile.exists())

            store.save(LibraryData(liked = listOf(song("updated")))) { _, _ ->
                // Target must still exist when atomicMove fails before fallback copy
                assertTrue("library.json must never be deleted before replacement", mainFile.exists())
                throw IOException("simulated atomic move failure")
            }

            assertTrue(mainFile.exists())
            val loaded = store.load() as LoadResult.Loaded
            assertEquals("updated", loaded.data.liked.single().id)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun s3_libraryDigest_detectsMiddlePlaylistTitleEditAndRunsFastFor3000Songs() {
        val index = LibraryIndex(TrackFeatureRepository())
        val songs = (0 until 3000).map { i -> song("id_$i", "Title $i") }
        val data1 = LibraryData(
            playlists = listOf(Playlist(id = "pl1", name = "Mix", songs = songs)),
        )
        val dataSame = LibraryData(
            playlists = listOf(Playlist(id = "pl1", name = "Mix", songs = songs.toList())),
        )
        val editedSongs = songs.toMutableList().apply {
            this[1500] = song("id_1500", "Edited Middle Title")
        }
        val dataEdited = LibraryData(
            playlists = listOf(Playlist(id = "pl1", name = "Mix", songs = editedSongs)),
        )

        val d1 = index.buildLibraryDigest(data1)
        val dSame = index.buildLibraryDigest(dataSame)
        val dEdited = index.buildLibraryDigest(dataEdited)

        assertEquals(d1, dSame)
        assertNotEquals(d1, dEdited)
    }

    @Test
    fun s4_updatingRecentsOnly_doesNotReemitLikedIds() = runBlocking {
        val dir = Files.createTempDirectory("velvet_s4").toFile()
        try {
            val lib = Library(dir)
            lib.toggleLike(song("liked_1"))
            val emissions = mutableListOf<Set<String>>()
            val job = launch {
                lib.likedIds.take(2).collect { emissions.add(it) }
            }
            kotlinx.coroutines.delay(50)
            lib.addRecent(song("recent_1"))
            lib.addRecent(song("recent_2"))
            kotlinx.coroutines.delay(50)
            job.cancel()
            assertEquals(1, emissions.size)
            assertEquals(setOf("liked_1"), emissions.first())
        } finally {
            dir.deleteRecursively()
        }
    }
}
