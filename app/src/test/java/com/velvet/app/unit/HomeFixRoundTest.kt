package com.velvet.app.unit

import com.velvet.app.data.AlbumRef
import com.velvet.app.data.BrowseItem
import com.velvet.app.data.LanguageLocaleConfig
import com.velvet.app.data.Song
import com.velvet.app.data.YouTube
import com.velvet.app.recommendation.home.HomeRecommendationComposer
import com.velvet.app.recommendation.home.buildMoreForYouQueryPool
import com.velvet.app.recommendation.home.buildMoreForYouSignature
import com.velvet.app.recommendation.home.filterMadeForYouSeeds
import com.velvet.app.recommendation.home.filterMoreForYouAlbums
import com.velvet.app.recommendation.home.selectMoreForYouQueries
import com.velvet.app.recommendation.profile.ExplicitPreferenceSet
import com.velvet.app.recommendation.profile.FatigueSnapshot
import com.velvet.app.recommendation.profile.UserTasteSnapshot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class HomeFixRoundTest {

    private fun topicSong(id: String, title: String, artist: String) = Song(
        id = id,
        title = title,
        artist = artist,
        durationSec = 240L,
        album = null,
        isTopicRelease = true,
        rawUploaderName = "$artist - Topic",
        preferredMusicSource = true,
    )

    @Test
    fun moreForYouQueriesKeepEveryChosenLanguageInPoolAndSelection() {
        val languages = listOf("Tamil", "Telugu", "English")
        val pool = buildMoreForYouQueryPool(
            languages = languages,
            genres = listOf("Romance"),
            artists = listOf("Anirudh Ravichander"),
            seed = 7L,
        )

        languages.forEach { lang ->
            assertTrue("query pool missing $lang", pool.any { it.query.startsWith("$lang ", ignoreCase = true) })
        }

        val selected = selectMoreForYouQueries(pool, languages, seed = 7L, maxQueries = 6)
        assertEquals(6, selected.size)
        languages.forEach { lang ->
            assertTrue("selected queries missing $lang", selected.any { it.query.startsWith("$lang ", ignoreCase = true) })
        }
        assertEquals(
            setOf(YouTube.FILTER_PLAYLISTS, YouTube.FILTER_ALBUMS),
            selected.map { it.filter }.toSet(),
        )
    }

    @Test
    fun moreForYouSignatureChangesWhenAHabitArtistBeyondFirstFourChanges() {
        val base = buildMoreForYouSignature(
            languages = listOf("Hindi", "English"),
            artists = listOf("Artist A", "Artist B", "Artist C", "Artist D", "Artist E"),
            genres = listOf("Romance"),
        )
        val changed = buildMoreForYouSignature(
            languages = listOf("Hindi", "English"),
            artists = listOf("Artist A", "Artist B", "Artist C", "Artist D", "Artist F"),
            genres = listOf("Romance"),
        )

        assertTrue("signature must change when the 5th habit artist changes", base != changed)
    }

    @Test
    fun moreForYouLanguageFilterDropsAlbumsOutsideChosenLanguages() {
        val state = LanguageLocaleConfig.fromSelectedLanguages(listOf("Tamil"))
        val tamilAlbum = AlbumRef(url = "ta", title = "தமிழ் பாட்டு", subtitle = "Tamil Hits")
        val teluguAlbum = AlbumRef(url = "te", title = "తెలుగు పాట", subtitle = "Telugu Hits")
        val items = listOf(
            BrowseItem.AlbumItem(tamilAlbum),
            BrowseItem.AlbumItem(teluguAlbum),
            BrowseItem.SongItem(topicSong("song", "Telugu Song", "Singer")),
        )

        val filtered = filterMoreForYouAlbums(items, state, explicitQuery = "Tamil Hits")

        assertEquals(listOf("ta"), filtered.map { it.url })
    }

    @Test
    fun madeForYouMixSeedsExcludeDislikedAndSessionRemovedSongs() {
        val good = topicSong("good", "Kesariya", "Arijit Singh")
        val disliked = topicSong("disliked", "Tum Hi Ho", "Arijit Singh")
        val removed = topicSong("removed", "Channa Mereya", "Arijit Singh")
        val fatigued = topicSong("fatigued", "Agar Tum Saath Ho", "Alka Yagnik")
        val profile = UserTasteSnapshot(
            explicit = ExplicitPreferenceSet(dislikedProviderIds = setOf(disliked.id)),
            fatigue = FatigueSnapshot(
                sessionRemovedProviderIds = setOf(removed.id),
                fatiguedProviderIds = setOf(fatigued.id),
            ),
        )
        val candidates = listOf(good, disliked, removed, fatigued)

        assertEquals(listOf("good"), filterMadeForYouSeeds(candidates, profile).map { it.id })

        val composer = HomeRecommendationComposer()
        val seeds = composer.composeMadeForYouMixSeeds(
            recent = candidates,
            liked = emptyList(),
            tasteProfile = profile,
        )
        assertEquals(listOf("good"), seeds.map { it.id })
    }
}
