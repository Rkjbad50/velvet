package com.velvet.app.ui.home

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HomePartsTest {

    @Test
    fun buildKeepsPreservedVelvetSectionsAtTopAndDeduplicatesShelfKeys() {
        val parts = HomeParts.build(
            hasTopPlaylists = true,
            showCdCard = true,
            hasDial = true,
            hasQuickPlay = true,
            becauseTitle = "Because you listened to Test",
            communityCount = 4,
            mixesTitle = "Mixed for you",
            followedCount = 5,
            forgottenCount = 6,
            artistsCount = 6,
            topSongsCount = 20,
            shelfEntries = listOf(
                "Trending" to "",
                "New releases" to "",
                "Trending" to "",
                "Hindi Hits" to "",
            ),
        )

        assertEquals(
            listOf(
                PartKind.TopPlaylists,
                PartKind.CdNowPlaying,
                PartKind.QuickPlay,
                PartKind.Dial,
                PartKind.Because,
                PartKind.Mixes,
                PartKind.Community,
                PartKind.Followed,
                PartKind.Forgotten,
                PartKind.Shelf, // Trending
                PartKind.Shelf, // New releases
                PartKind.Artists,
                PartKind.TopSongs,
                PartKind.Shelf, // Trending (2nd)
                PartKind.Shelf, // Hindi Hits
            ),
            parts.map { it.kind },
        )
        assertEquals(parts.size, parts.map { it.key }.toSet().size)
        assertTrue(parts.any { it.key == "Trending\n2" })
    }

    @Test
    fun buildOmitsOwnSectionsBelowThresholdOrOnMoodFeed() {
        val mainLow = HomeParts.build(
            hasTopPlaylists = false,
            showCdCard = false,
            hasDial = true,
            followedCount = 0,
            forgottenCount = 2,
            artistsCount = 3,
            topSongsCount = 2,
            shelfEntries = listOf("Chill" to ""),
            isMoodFeed = false,
        )
        assertEquals(listOf(PartKind.Dial, PartKind.Shelf), mainLow.map { it.kind })

        val mood = HomeParts.build(
            hasTopPlaylists = true,
            showCdCard = true,
            hasDial = true,
            followedCount = 10,
            forgottenCount = 10,
            artistsCount = 10,
            topSongsCount = 20,
            shelfEntries = listOf("Workout Hits" to ""),
            isMoodFeed = true,
        )
        assertEquals(listOf(PartKind.Dial, PartKind.Shelf), mood.map { it.kind })
    }

    @Test
    fun shownAppliesCustomOrderAndHiddenSections() {
        val parts = HomeParts.build(
            hasTopPlaylists = true,
            showCdCard = true,
            hasDial = true,
            mixesTitle = "Mixed for you",
            shelfEntries = listOf("Hindi Hits" to ""),
        )
        val setup = HomeSetup(
            hidden = listOf(HomeParts.CD_NOW_PLAYING to "Now playing"),
            order = listOf("Hindi Hits", HomeParts.TOP_PLAYLISTS, HomeParts.DIAL),
        )
        val visible = HomeParts.shown(parts, setup)
        assertFalse(visible.any { it.kind == PartKind.CdNowPlaying })
        assertEquals(
            listOf("Hindi Hits", HomeParts.TOP_PLAYLISTS, "Mixed for you", HomeParts.DIAL),
            visible.map { it.key },
        )
    }

    @Test
    fun movePreservesHiddenAndAbsentKeys() {
        val keys = listOf("a", "b", "c", "d")
        val shown = listOf("a", "c", "d") // "b" is hidden
        val previousOrder = listOf("z", "a", "b", "c", "d")

        val updated = HomeParts.move(keys, shown, previousOrder, key = "d", to = 0)
        assertEquals(listOf("z", "d", "a", "b", "c"), updated)
    }

    @Test
    fun expectedSkeletonRespectsHiddenAndReturnsAtLeastTwoBlocks() {
        val setup = HomeSetup(
            hidden = listOf(HomeParts.CD_NOW_PLAYING to "Now playing"),
            order = listOf(HomeParts.DIAL, HomeParts.TOP_PLAYLISTS),
        )
        val expected = HomeParts.expected(
            setup = setup,
            showCdCard = true,
            hasOwnHistory = true,
        )
        assertFalse(PartKind.CdNowPlaying in expected)
        assertEquals(PartKind.Dial, expected[0])
        assertEquals(PartKind.TopPlaylists, expected[1])
        assertTrue(expected.size >= 2)
    }
}
