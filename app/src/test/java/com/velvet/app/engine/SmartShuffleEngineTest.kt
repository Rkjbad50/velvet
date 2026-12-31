package com.velvet.app.engine

import com.velvet.app.data.Song
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

class SmartShuffleEngineTest {

    private fun song(id: String, title: String, artist: String) =
        Song(id = id, title = title, artist = artist, durationSec = 200L)

    @Test
    fun ditheredArtistShufflePinsCurrentAndPreventsClumping() {
        val playlist = listOf(
            song("a1", "Song A1", "Arijit Singh"),
            song("a2", "Song A2", "Arijit Singh"),
            song("a3", "Song A3", "Arijit Singh"),
            song("b1", "Song B1", "Pritam"),
            song("b2", "Song B2", "Pritam"),
            song("c1", "Song C1", "Shreya Ghoshal"),
            song("c2", "Song C2", "Shreya Ghoshal"),
            song("d1", "Song D1", "Atif Aslam"),
            song("e1", "Song E1", "Mohit Chauhan"),
        )

        val shuffled = SmartShuffleEngine.ditheredArtistShuffle(
            songs = playlist,
            currentId = "a1",
            rng = Random(42),
        )

        assertEquals("a1", shuffled.first().id)
        assertEquals(playlist.size, shuffled.size)
        for (i in 1 until shuffled.size) {
            val prev = SmartShuffleEngine.primaryArtistKey(shuffled[i - 1].artist)
            val cur = SmartShuffleEngine.primaryArtistKey(shuffled[i].artist)
            assertFalse("Back-to-back artist found at index $i: $prev", prev == cur)
        }
    }

    @Test
    fun weaveRecommendationsFollowsStrictThreeToOneRatioWithoutDroppingPlaylist() {
        val playlist = (1..9).map { i -> song("p$i", "Track $i", "Artist $i") }
        val candidates = (1..5).map { i -> song("r$i", "Rec $i", "RecArtist $i") }

        val woven = SmartShuffleEngine.weaveRecommendations(
            playlistTracks = playlist,
            candidates = candidates,
            ratio = 3,
            maxInject = 10,
        )

        // All 9 playlist tracks preserved in exact order + 3 smart recs inserted at slots 3, 7, 11.
        assertEquals(12, woven.size)
        assertEquals(playlist.map { it.id }, woven.filterNot { it.isSmart }.map { it.song.id })
        assertEquals(listOf(3, 7, 11), woven.mapIndexedNotNull { idx, item -> if (item.isSmart) idx else null })

        // Stripping smart tracks restores the exact original playlist order.
        val stripped = SmartShuffleEngine.stripSmart(woven)
        assertEquals(playlist.map { it.id }, stripped.map { it.song.id })
    }

    @Test
    fun weaveRecommendationsRespectsDuplicatesCooldownAndSpacing() {
        val playlist = listOf(
            song("p1", "Track 1", "Arijit Singh"),
            song("p2", "Track 2", "Pritam"),
            song("p3", "Track 3", "Shreya Ghoshal"),
            song("p4", "Track 4", "Atif Aslam"),
        )
        val candidates = listOf(
            song("p1", "Track 1", "Arijit Singh"), // duplicate id
            song("dup", "Track 2 (Remix)", "Pritam"), // same song key
            song("cool", "Skipped Hit", "Blocked Artist"), // cooldown artist
            song("same", "Adjacent Song", "Shreya Ghoshal"), // same artist as p3 (slot neighbor)
            song("ok", "Fresh Gem", "KK"), // clean valid match
        )

        val woven = SmartShuffleEngine.weaveRecommendations(
            playlistTracks = playlist,
            candidates = candidates,
            ratio = 3,
            maxInject = 3,
            cooldownArtists = setOf(SmartShuffleEngine.primaryArtistKey("Blocked Artist")),
        )

        val smart = woven.filter { it.isSmart }
        assertEquals(1, smart.size)
        assertEquals("ok", smart.first().song.id)
    }

    @Test
    fun pickFreshSeedsAvoidsRecentlyUsedSeedsAndDuplicateArtists() {
        val playlist = listOf(
            song("s1", "One", "Artist A"),
            song("s2", "Two", "Artist A"),
            song("s3", "Three", "Artist B"),
            song("s4", "Four", "Artist C"),
            song("s5", "Five", "Artist D"),
        )

        val seeds = SmartShuffleEngine.pickFreshSeeds(
            playlistTracks = playlist,
            currentSong = playlist[0],
            recentlyUsedSeedIds = setOf("s1", "s3"),
            maxSeeds = 2,
            rng = Random(7),
        )

        assertEquals(2, seeds.size)
        assertTrue(seeds.none { it.id in setOf("s1", "s3") })
        assertEquals(2, seeds.map { SmartShuffleEngine.primaryArtistKey(it.artist) }.distinct().size)
    }
}
