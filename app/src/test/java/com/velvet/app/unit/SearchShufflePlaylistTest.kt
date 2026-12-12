package com.velvet.app.unit

import com.velvet.app.data.Song
import com.velvet.app.ui.searchShuffledPlaylist
import org.junit.Assert.assertEquals
import org.junit.Test
import kotlin.random.Random

class SearchShufflePlaylistTest {

    private val songs = (0 until 6).map { i ->
        Song(id = "s$i", title = "Title $i", artist = "Artist")
    }

    @Test
    fun tappedSongStaysFirstAndOtherResultsAreReshuffledThreeTimes() {
        val rng = Random(11)
        var expectedRest = songs.filterIndexed { index, _ -> index != 2 }
        repeat(3) { expectedRest = expectedRest.shuffled(rng) }

        val actual = searchShuffledPlaylist(songs, tappedIndex = 2, rounds = 3, rng = Random(11))

        assertEquals("s2", actual.first().id)
        assertEquals(expectedRest.map { it.id }, actual.drop(1).map { it.id })
        assertEquals(songs.map { it.id }.toSet(), actual.map { it.id }.toSet())
    }

    @Test
    fun shortResultListsKeepTheirOriginalOrder() {
        val two = songs.take(2)
        assertEquals(two, searchShuffledPlaylist(two, tappedIndex = 1))
    }
}
