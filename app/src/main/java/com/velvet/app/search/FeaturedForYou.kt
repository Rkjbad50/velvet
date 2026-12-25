package com.velvet.app.search

import com.velvet.app.data.AlbumRef
import com.velvet.app.data.AppDisplayLocale
import com.velvet.app.data.ArtistRef
import com.velvet.app.data.Song
import com.velvet.app.data.charts.ChartCountries
import com.velvet.app.recommendation.home.TrendingFeedPolicy
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import java.util.Locale
import kotlin.math.abs

/**
 * Dynamic "Featured for you" album recommendation engine inspired by `grapedjuice/ytm-rs`:
 * - Combines `FEmusic_new_releases_albums` (region-scoped official YTM new releases)
 * - Parallel `YtmRsFilter.ALBUMS` searches driven by:
 *   1. User's chosen languages (`musicLanguages`)
 *   2. User's chosen region (`country`)
 *   3. User's listening activity (recent, liked, followed & preferred artists + genres)
 * - Filters unselected foreign scripts using the same guard as Trending Now.
 * - Round-robin interleaves and deduplicates albums so the shelf stays fresh & varied.
 */
object FeaturedForYou {

    private val GENERIC_ARTIST_TOKENS = setOf(
        "unknown",
        "unknown artist",
        "various artists",
        "official",
        "topic",
        "music",
    )

    fun signature(
        region: String,
        languages: List<String>,
        activeArtists: List<String>,
        genres: List<String>,
    ): String {
        val r = ChartCountries.normalize(region)
        val l = languages.map { it.trim().lowercase(Locale.ROOT) }.filter { it.isNotBlank() }.distinct().sorted().joinToString(",")
        val a = activeArtists.take(4).map { it.trim().lowercase(Locale.ROOT) }.filter { it.isNotBlank() }.distinct().joinToString(",")
        val g = genres.take(3).map { it.trim().lowercase(Locale.ROOT) }.filter { it.isNotBlank() }.distinct().sorted().joinToString(",")
        return "$r|$l|$a|$g"
    }

    /**
     * Ranks artists from the user's actual listening activity:
     * - Recent plays carry highest weight (newest first)
     * - Liked songs reinforce repeat favourites
     * - Followed & onboarding preferred artists act as warm priors
     */
    fun rankActiveArtists(
        recent: List<Song>,
        liked: List<Song>,
        followedArtists: List<ArtistRef>,
        preferredArtists: List<String>,
        limit: Int = 4,
    ): List<String> {
        val scores = linkedMapOf<String, Double>()
        val displayNames = linkedMapOf<String, String>()

        fun bump(raw: String, weight: Double) {
            val primary = raw.split(",", "&", "feat.", "ft.", " x ")
                .firstOrNull()
                ?.trim()
                .orEmpty()
            if (primary.length < 2) return
            val key = primary.lowercase(Locale.ROOT)
            if (key in GENERIC_ARTIST_TOKENS) return
            scores[key] = (scores[key] ?: 0.0) + weight
            displayNames.putIfAbsent(key, primary)
        }

        recent.take(20).forEachIndexed { idx, song ->
            val recencyWeight = 3.0 - (idx * 0.1).coerceAtMost(1.8)
            bump(song.artist, recencyWeight)
        }
        liked.take(25).forEach { song ->
            bump(song.artist, 1.4)
        }
        followedArtists.forEach { artist ->
            bump(artist.name, 1.8)
        }
        preferredArtists.forEach { name ->
            bump(name, 1.2)
        }

        return scores.entries
            .sortedByDescending { it.value }
            .take(limit)
            .mapNotNull { displayNames[it.key] }
    }

    /**
     * Builds targeted album search queries from chosen languages, region, genres, and active artists.
     * Uses [seed] to gently rotate queries across refreshes so the shelf feels alive.
     */
    fun buildAlbumQueries(
        regionCode: String,
        languages: List<String>,
        activeArtists: List<String>,
        genres: List<String>,
        seed: Long = 0L,
    ): List<String> {
        val normalizedRegion = ChartCountries.normalize(regionCode)
        val regionName = ChartCountries.OPTIONS
            .firstOrNull { it.first.equals(normalizedRegion, ignoreCase = true) }
            ?.second
            ?.takeIf { it.isNotBlank() && !it.equals("Global", true) }
            .orEmpty()
        val cleanLangs = languages.map { it.trim() }.filter { it.isNotBlank() }.distinct()
        val cleanGenres = genres.map { it.trim() }.filter { it.isNotBlank() }.distinct()
        val cleanArtists = activeArtists.map { it.trim() }.filter { it.isNotBlank() }.distinct()

        val rotatedLangs = if (cleanLangs.size > 1) {
            val shift = abs((seed % cleanLangs.size).toInt())
            cleanLangs.drop(shift) + cleanLangs.take(shift)
        } else {
            cleanLangs
        }

        val queries = mutableListOf<String>()

        // 1. Listening activity: albums from top active/recent artists
        cleanArtists.take(2).forEach { artist ->
            queries.add("$artist album")
        }

        // 2. Chosen language + region hit/new albums
        val primaryLang = rotatedLangs.firstOrNull()
        val secondaryLang = rotatedLangs.getOrNull(1)
        if (primaryLang != null) {
            if (regionName.isNotBlank()) {
                queries.add("$primaryLang new albums $regionName")
            } else {
                queries.add("$primaryLang new albums")
            }
        } else if (regionName.isNotBlank()) {
            queries.add("top albums $regionName")
        } else {
            queries.add("new release albums")
        }

        if (secondaryLang != null) {
            queries.add("$secondaryLang hit albums")
        } else if (primaryLang != null && cleanGenres.isNotEmpty()) {
            val genreIdx = abs((seed % cleanGenres.size).toInt())
            queries.add("$primaryLang ${cleanGenres[genreIdx]} album")
        } else if (cleanGenres.isNotEmpty()) {
            val genreIdx = abs((seed % cleanGenres.size).toInt())
            queries.add("${cleanGenres[genreIdx]} top albums")
        }

        return queries.distinct().take(4)
    }

    /** Filters albums written in unselected foreign scripts while allowing everything when no language filter is set. */
    fun isAlbumAllowedForLanguages(
        album: AlbumRef,
        normalizedLanguageIds: Set<String>,
    ): Boolean {
        if (normalizedLanguageIds.isEmpty()) return true
        val probe = Song(id = "probe", title = album.title, artist = album.subtitle)
        return TrendingFeedPolicy.isAllowedForPreferredLanguages(probe, normalizedLanguageIds)
    }

    /** Round-robin interleaves multiple album buckets and removes duplicate URLs or normalized title+subtitle pairs. */
    fun mergeAndInterleave(
        buckets: List<List<AlbumRef>>,
        excludeUrls: Set<String> = emptySet(),
        limit: Int = 16,
    ): List<AlbumRef> {
        val seenUrls = mutableSetOf<String>()
        seenUrls.addAll(excludeUrls.map { normalizeUrlKey(it) })
        val seenTitles = mutableSetOf<String>()
        val out = mutableListOf<AlbumRef>()

        val cursors = IntArray(buckets.size)
        var progressed = true
        while (progressed && out.size < limit) {
            progressed = false
            for (bIdx in buckets.indices) {
                val bucket = buckets[bIdx]
                while (cursors[bIdx] < bucket.size) {
                    val item = bucket[cursors[bIdx]++]
                    val urlKey = normalizeUrlKey(item.url)
                    val titleKey = normalizeAlbumTitleKey(item.title, item.subtitle)
                    if (urlKey.isBlank() || urlKey in seenUrls || titleKey in seenTitles) continue
                    seenUrls.add(urlKey)
                    seenTitles.add(titleKey)
                    out.add(item)
                    progressed = true
                    break
                }
                if (out.size >= limit) return out
            }
        }
        return out
    }

    private fun normalizeUrlKey(raw: String): String {
        val trimmed = raw.trim()
        val listParam = Regex("""[?&]list=([^&#]+)""").find(trimmed)?.groupValues?.getOrNull(1)
        if (!listParam.isNullOrBlank()) return listParam.removePrefix("VL").lowercase(Locale.ROOT)
        return trimmed.substringAfter("/browse/").substringBefore('?').substringBefore('#')
            .removePrefix("VL").lowercase(Locale.ROOT)
    }

    private fun normalizeAlbumTitleKey(title: String, subtitle: String): String {
        val cleanTitle = title.trim().lowercase(Locale.ROOT)
        val cleanArtist = subtitle.split("•", "·")
            .map { it.trim() }
            .firstOrNull { token ->
                val low = token.lowercase(Locale.ROOT)
                low.isNotEmpty() &&
                    low != "album" && low != "ep" && low != "single" && low != "playlist" &&
                    !low.all { it.isDigit() }
            }
            ?.lowercase(Locale.ROOT)
            .orEmpty()
        return "$cleanTitle|$cleanArtist"
    }

    private fun YtmRsCard.toAlbumRefOrNull(): AlbumRef? = when (val t = target) {
        is YtmRsTarget.AlbumTarget -> t.album.copy(isAlbum = true)
        else -> null
    }

    suspend fun load(
        regionCode: String,
        languages: List<String>,
        languageIsoIds: Set<String>,
        recent: List<Song>,
        liked: List<Song>,
        followedArtists: List<ArtistRef>,
        preferredArtists: List<String>,
        preferredGenres: List<String>,
        excludeUrls: Set<String> = emptySet(),
        seed: Long = 0L,
        forceRefresh: Boolean = false,
        limit: Int = 16,
    ): List<AlbumRef> = withContext(Dispatchers.IO) {
        val gl = ChartCountries.normalize(regionCode)
        val hl = AppDisplayLocale.hl()
        val normalizedLangIds = languageIsoIds.mapTo(mutableSetOf()) { it.trim().lowercase(Locale.ROOT) }
        val activeArtists = rankActiveArtists(recent, liked, followedArtists, preferredArtists)
        val queries = buildAlbumQueries(
            regionCode = gl,
            languages = languages,
            activeArtists = activeArtists,
            genres = preferredGenres,
            seed = seed,
        )

        coroutineScope {
            val officialDef = async {
                try {
                    YtmRsBrowse.newReleasesAlbums(glOverride = gl, forceRefresh = forceRefresh)
                        .mapNotNull { it.toAlbumRefOrNull() }
                        .filter { isAlbumAllowedForLanguages(it, normalizedLangIds) }
                        .take(8)
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (_: Throwable) {
                    emptyList()
                }
            }
            val queryDefs = queries.map { q ->
                async {
                    try {
                        YtmRsSearch.searchCards(q, YtmRsFilter.ALBUMS, gl = gl, hl = hl)
                            .mapNotNull { it.toAlbumRefOrNull() }
                            .filter { isAlbumAllowedForLanguages(it, normalizedLangIds) }
                            .take(6)
                    } catch (e: kotlinx.coroutines.CancellationException) {
                        throw e
                    } catch (_: Throwable) {
                        emptyList()
                    }
                }
            }

            val officialBucket = officialDef.await()
            val queryBuckets = queryDefs.awaitAll()
            val allBuckets = buildList {
                // Prioritize personalized activity + language/region buckets, woven with official new releases
                queryBuckets.forEach { if (it.isNotEmpty()) add(it) }
                if (officialBucket.isNotEmpty()) add(officialBucket)
            }
            mergeAndInterleave(allBuckets, excludeUrls = excludeUrls, limit = limit)
        }
    }
}
