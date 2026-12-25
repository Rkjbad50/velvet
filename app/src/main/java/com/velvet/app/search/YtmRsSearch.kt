package com.velvet.app.search

import com.grack.nanojson.JsonArray
import com.grack.nanojson.JsonObject
import com.velvet.app.data.AlbumRef
import com.velvet.app.data.AppDisplayLocale
import com.velvet.app.data.ArtistRef
import com.velvet.app.data.Song
import com.velvet.app.data.YouTube
import com.velvet.app.data.YouTubeMusicInnertube
import com.velvet.app.data.isValidVideoId
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import java.util.Locale

/** Exact InnerTube WEB_REMIX search filter params ported verbatim from ytm-rs (src/ytm.rs). */
enum class YtmRsFilter(val params: String) {
    SONGS("EgWKAQIIAWoQEAMQBBAJEAoQBRAREBAQFQ%3D%3D"),
    ALBUMS("EgWKAQIYAWoQEAMQBBAJEAoQBRAREBAQFQ%3D%3D"),
    ARTISTS("EgWKAQIgAWoQEAMQBBAJEAoQBRAREBAQFQ%3D%3D"),
    PLAYLISTS("EgeKAQQoADgBahIQAxAEEAkQDhAKEAUQERAQEBU%3D"),
    COMMUNITY("EgeKAQQoAEABahIQAxAEEAkQDhAKEAUQERAQEBU%3D"),
    VIDEOS("EgWKAQIQAWoQEAMQBBAJEAoQBRAREBAQFQ%3D%3D"),
}

sealed interface YtmRsSpelling {
    data class ShowingFor(val query: String) : YtmRsSpelling
    data class DidYouMean(val query: String) : YtmRsSpelling
}

sealed interface YtmRsTarget {
    data class SongTarget(val song: Song) : YtmRsTarget
    data class ArtistTarget(val artist: ArtistRef) : YtmRsTarget
    data class AlbumTarget(val album: AlbumRef) : YtmRsTarget
    data class PlaylistTarget(val playlist: AlbumRef) : YtmRsTarget
}

data class YtmRsCard(
    val title: String,
    val subtitle: String,
    val thumb: String?,
    val round: Boolean,
    val target: YtmRsTarget,
) {
    val stableKey: String
        get() = when (val t = target) {
            is YtmRsTarget.SongTarget -> "s:${t.song.id}"
            is YtmRsTarget.ArtistTarget -> "a:${t.artist.url}"
            is YtmRsTarget.AlbumTarget -> "al:${t.album.url}"
            is YtmRsTarget.PlaylistTarget -> "pl:${t.playlist.url}"
        }
}

data class YtmRsTrackPage(
    val tracks: List<Song> = emptyList(),
    val continuation: String? = null,
)

data class YtmRsLead(
    val top: YtmRsCard? = null,
    val spelling: YtmRsSpelling? = null,
    val artists: List<YtmRsCard> = emptyList(),
    val albums: List<YtmRsCard> = emptyList(),
    val playlists: List<YtmRsCard> = emptyList(),
)

data class YtmRsSuggestions(
    val terms: List<String> = emptyList(),
    val hits: List<YtmRsCard> = emptyList(),
)

data class YtmRsSearchResults(
    val query: String,
    val top: YtmRsCard? = null,
    val spelling: YtmRsSpelling? = null,
    val tracks: List<Song> = emptyList(),
    val tracksMore: String? = null,
    val tracksMoreLoading: Boolean = false,
    val videos: List<Song> = emptyList(),
    val videosMore: String? = null,
    val videosMoreLoading: Boolean = false,
    val artists: List<YtmRsCard> = emptyList(),
    val albums: List<YtmRsCard> = emptyList(),
    val playlists: List<YtmRsCard> = emptyList(),
    val community: List<YtmRsCard> = emptyList(),
    val allArtists: List<YtmRsCard> = emptyList(),
    val allAlbums: List<YtmRsCard> = emptyList(),
    val allPlaylists: List<YtmRsCard> = emptyList(),
    val usedFallback: Boolean = false,
) {
    val isEmpty: Boolean
        get() = tracks.isEmpty() &&
            videos.isEmpty() &&
            artists.isEmpty() &&
            albums.isEmpty() &&
            playlists.isEmpty() &&
            community.isEmpty() &&
            top == null
}

enum class YtmRsSection(val title: String) {
    SONGS("Songs"),
    VIDEOS("Videos"),
    ARTISTS("Artists"),
    ALBUMS("Albums"),
    PLAYLISTS("Playlists"),
}

/**
 * Direct Kotlin port of grapedjuice/ytm-rs search engine (src/ytm.rs + src/backend.rs).
 *
 * Design principles:
 * - Zero fake local re-ranking, zero language prefix mangling, zero dropped results.
 * - 7-way parallel WEB_REMIX fan-out: unfiltered lead + Songs + Videos + Albums + Artists +
 *   Playlists + Community playlists.
 * - Exact ytm-rs merge rule: lead's ranked shelves appear on the main page; filtered searches
 *   populate "Show all" (or the main shelf when the lead returned none of that kind).
 * - Automatic NewPipe backup ONLY if YouTube Music returns empty (e.g. HTTP 403/429).
 */
object YtmRsSearch {

    private const val YTM_ORIGIN = "https://music.youtube.com"
    private val REJECTED_EMPTY_DURATION = Regex("""^\d+:\d{2}(:\d{2})?$""")
    private val PLAY_COUNT_REGEX = Regex("""(\d+(?:\.\d+)?)\s*([KMB])?\s*(plays?|views?)""", RegexOption.IGNORE_CASE)
    private val DATE_TEXT_REGEX = Regex("""^(Jan|Feb|Mar|Apr|May|Jun|Jul|Aug|Sep|Oct|Nov|Dec)[a-z]*\s+\d{1,2},?\s+\d{4}$|^\d{4}$""", RegexOption.IGNORE_CASE)

    private inline fun <T> safeCall(fallback: T, block: () -> T): T = try {
        block()
    } catch (e: kotlinx.coroutines.CancellationException) {
        throw e
    } catch (_: Throwable) {
        fallback
    }

    /** 7-way parallel search matching ytm-rs `Backend::search`. */
    suspend fun searchAll(query: String): YtmRsSearchResults = coroutineScope {
        val clean = query.trim()
        if (clean.isEmpty()) return@coroutineScope YtmRsSearchResults(query = clean)
        val gl = AppDisplayLocale.gl()
        val hl = AppDisplayLocale.hl()

        val leadDef = async(Dispatchers.IO) { safeCall(YtmRsLead()) { searchLead(clean, gl, hl) } }
        val songsDef = async(Dispatchers.IO) { safeCall(YtmRsTrackPage()) { searchTrackPage(clean, YtmRsFilter.SONGS, gl, hl) } }
        val videosDef = async(Dispatchers.IO) { safeCall(YtmRsTrackPage()) { searchTrackPage(clean, YtmRsFilter.VIDEOS, gl, hl) } }
        val albumsDef = async(Dispatchers.IO) { safeCall(emptyList()) { searchCards(clean, YtmRsFilter.ALBUMS, gl, hl) } }
        val artistsDef = async(Dispatchers.IO) { safeCall(emptyList()) { searchCards(clean, YtmRsFilter.ARTISTS, gl, hl) } }
        val playlistsDef = async(Dispatchers.IO) { safeCall(emptyList()) { searchCards(clean, YtmRsFilter.PLAYLISTS, gl, hl) } }
        val communityDef = async(Dispatchers.IO) { safeCall(emptyList()) { searchCards(clean, YtmRsFilter.COMMUNITY, gl, hl) } }

        val lead = leadDef.await()
        val songs = songsDef.await()
        val videos = videosDef.await()
        val albumsFound = albumsDef.await()
        val artistsFound = artistsDef.await()
        val playlistsFound = playlistsDef.await()
        val communityFound = communityDef.await().filter { it.target is YtmRsTarget.PlaylistTarget }

        // Exact ytm-rs merge rule: lead's picks lead the shelf; filtered results fill Show all.
        val (albums, allAlbums) = ranked(lead.albums, albumsFound)
        val (artists, allArtists) = ranked(lead.artists, artistsFound)
        val (playlists, community, allPlaylists) = if (lead.playlists.isEmpty()) {
            Triple(playlistsFound, communityFound, emptyList<YtmRsCard>())
        } else {
            Triple(lead.playlists, emptyList<YtmRsCard>(), (playlistsFound + communityFound).distinctBy { it.stableKey })
        }

        val combined = YtmRsSearchResults(
            query = clean,
            top = lead.top,
            spelling = lead.spelling,
            tracks = songs.tracks,
            tracksMore = songs.continuation,
            videos = videos.tracks,
            videosMore = videos.continuation,
            artists = artists,
            albums = albums,
            playlists = playlists,
            community = community,
            allArtists = allArtists,
            allAlbums = allAlbums,
            allPlaylists = allPlaylists,
        )

        if (!combined.isEmpty) return@coroutineScope combined

        // Resilient fallback ONLY when YTM returned nothing (e.g. HTTP 403/429 IP limit).
        val fallback = withContext(Dispatchers.IO) {
            runCatching { YouTube.searchAllRelaxed(clean) }.getOrNull()
        } ?: return@coroutineScope combined

        YtmRsSearchResults(
            query = clean,
            tracks = fallback.songs,
            artists = fallback.artists.map {
                YtmRsCard(it.name, "Artist", it.thumb, round = true, target = YtmRsTarget.ArtistTarget(it))
            },
            albums = fallback.albums.map {
                YtmRsCard(it.title, it.subtitle, it.thumb, round = false, target = YtmRsTarget.AlbumTarget(it))
            },
            playlists = fallback.playlists.map {
                YtmRsCard(it.title, it.subtitle, it.thumb, round = false, target = YtmRsTarget.PlaylistTarget(it))
            },
            usedFallback = true,
        )
    }

    suspend fun searchMore(token: String): YtmRsTrackPage = withContext(Dispatchers.IO) {
        if (token.isBlank()) return@withContext YtmRsTrackPage()
        val root = YouTubeMusicInnertube.callWebRemixJson(
            endpoint = "search",
            bodyBuilder = { put("continuation", token) },
            glOverride = AppDisplayLocale.gl(),
            hlOverride = AppDisplayLocale.hl(),
        ) ?: return@withContext YtmRsTrackPage()
        parseTrackPage(root)
    }

    suspend fun suggestions(input: String): YtmRsSuggestions = withContext(Dispatchers.IO) {
        val clean = input.trim()
        if (clean.isEmpty()) return@withContext YtmRsSuggestions()
        val root = YouTubeMusicInnertube.callWebRemixJson(
            endpoint = "music/get_search_suggestions",
            bodyBuilder = { put("input", clean) },
            glOverride = AppDisplayLocale.gl(),
            hlOverride = AppDisplayLocale.hl(),
        ) ?: return@withContext YtmRsSuggestions()
        parseSuggestionsResponse(root)
    }

    private fun searchLead(query: String, gl: String, hl: String): YtmRsLead {
        val root = YouTubeMusicInnertube.callWebRemixJson(
            endpoint = "search",
            bodyBuilder = { put("query", query) },
            glOverride = gl,
            hlOverride = hl,
            recordSearchStatus = true,
        ) ?: return YtmRsLead()
        return parseLead(root)
    }

    private fun searchTrackPage(query: String, filter: YtmRsFilter, gl: String, hl: String): YtmRsTrackPage {
        val root = YouTubeMusicInnertube.callWebRemixJson(
            endpoint = "search",
            bodyBuilder = {
                put("query", query)
                put("params", filter.params)
            },
            glOverride = gl,
            hlOverride = hl,
            recordSearchStatus = filter == YtmRsFilter.SONGS,
        ) ?: return YtmRsTrackPage()
        return parseTrackPage(root)
    }

    internal fun searchCards(query: String, filter: YtmRsFilter, gl: String, hl: String): List<YtmRsCard> {
        val root = YouTubeMusicInnertube.callWebRemixJson(
            endpoint = "search",
            bodyBuilder = {
                put("query", query)
                put("params", filter.params)
            },
            glOverride = gl,
            hlOverride = hl,
        ) ?: return emptyList()
        val (rows, _) = extractSearchPageRows(root)
        return rows.mapNotNull { row ->
            parseListCard(row.getObject("musicResponsiveListItemRenderer"))
        }.distinctBy { it.stableKey }
    }

    private fun ranked(picks: List<YtmRsCard>, found: List<YtmRsCard>): Pair<List<YtmRsCard>, List<YtmRsCard>> =
        if (picks.isEmpty()) found to emptyList() else picks to found

    // ---------------------------------------------------------------- pure JSON parsers (unit-testable)

    internal fun extractSearchPageRows(v: JsonObject): Pair<List<JsonObject>, String?> {
        val rows = mutableListOf<JsonObject>()
        var token: String? = null

        val tabs = v.getObject("contents").getObject("tabbedSearchResultsRenderer").getArray("tabs")
        val sections = tabs?.getObject(0)
            ?.getObject("tabRenderer")
            ?.getObject("content")
            ?.getObject("sectionListRenderer")
            ?.getArray("contents")
        if (sections != null && sections.isNotEmpty()) {
            for (i in 0 until sections.size) {
                val shelf = sections.getObject(i)?.getObject("musicShelfRenderer") ?: continue
                if (shelf.isEmpty()) continue
                val items = shelf.getArray("contents")
                if (items != null) {
                    for (j in 0 until items.size) {
                        items.getObject(j)?.let { rows.add(it) }
                    }
                    token = token ?: extractContinuation(shelf) ?: extractItemToken(items)
                }
            }
            return rows to token
        }

        val appended = v.getArray("onResponseReceivedActions")
            ?.getObject(0)
            ?.getObject("appendContinuationItemsAction")
            ?.getArray("continuationItems")
        if (appended != null && appended.isNotEmpty()) {
            for (i in 0 until appended.size) {
                appended.getObject(i)?.let { rows.add(it) }
            }
            return rows to extractItemToken(appended)
        }

        val shelfCont = v.getObject("continuationContents").getObject("musicShelfContinuation")
        if (shelfCont.isNotEmpty()) {
            val items = shelfCont.getArray("contents")
            if (items != null) {
                for (i in 0 until items.size) {
                    items.getObject(i)?.let { rows.add(it) }
                }
                return rows to (extractContinuation(shelfCont) ?: extractItemToken(items))
            }
        }

        val secCont = v.getObject("continuationContents").getObject("sectionListContinuation")
        if (secCont.isNotEmpty()) {
            val contSections = secCont.getArray("contents")
            if (contSections != null) {
                for (i in 0 until contSections.size) {
                    val shelf = contSections.getObject(i)?.getObject("musicShelfRenderer") ?: continue
                    val items = shelf.getArray("contents") ?: continue
                    for (j in 0 until items.size) {
                        items.getObject(j)?.let { rows.add(it) }
                    }
                    token = token ?: extractContinuation(shelf) ?: extractItemToken(items)
                }
            }
            return rows to (token ?: extractContinuation(secCont))
        }
        return rows to token
    }

    internal fun parseTrackPage(v: JsonObject): YtmRsTrackPage {
        val (rows, cont) = extractSearchPageRows(v)
        val tracks = rows.mapNotNull { row ->
            parseListItemSong(row.getObject("musicResponsiveListItemRenderer"))
        }.distinctBy { it.id }
        return YtmRsTrackPage(tracks = tracks, continuation = cont)
    }

    internal fun parseLead(v: JsonObject): YtmRsLead {
        var top: YtmRsCard? = null
        var spelling: YtmRsSpelling? = null
        val artists = mutableListOf<YtmRsCard>()
        val albums = mutableListOf<YtmRsCard>()
        val playlists = mutableListOf<YtmRsCard>()

        val tabs = v.getObject("contents").getObject("tabbedSearchResultsRenderer").getArray("tabs") ?: return YtmRsLead()
        var pickedTab: JsonObject? = null
        for (i in 0 until tabs.size) {
            val tr = tabs.getObject(i)?.getObject("tabRenderer") ?: continue
            if (tr.getBoolean("selected", false)) {
                pickedTab = tr
                break
            }
        }
        val tab = pickedTab ?: tabs.getObject(0)?.getObject("tabRenderer") ?: return YtmRsLead()
        val sections = tab.getObject("content").getObject("sectionListRenderer").getArray("contents") ?: return YtmRsLead()

        for (i in 0 until sections.size) {
            val s = sections.getObject(i) ?: continue
            if (top == null && s.has("musicCardShelfRenderer")) {
                top = parseTopCard(s.getObject("musicCardShelfRenderer"))
            }
            val itemContents = s.getObject("itemSectionRenderer").getArray("contents") ?: continue
            for (j in 0 until itemContents.size) {
                val item = itemContents.getObject(j) ?: continue
                if (item.has("showingResultsForRenderer")) {
                    runsText(item.getObject("showingResultsForRenderer").getObject("correctedQuery").getArray("runs"))
                        ?.let { spelling = YtmRsSpelling.ShowingFor(it) }
                } else if (item.has("didYouMeanRenderer")) {
                    runsText(item.getObject("didYouMeanRenderer").getObject("correctedQuery").getArray("runs"))
                        ?.let { spelling = YtmRsSpelling.DidYouMean(it) }
                }
                val row = item.getObject("musicResponsiveListItemRenderer")
                if (row.isEmpty()) continue
                val card = parseListCard(row) ?: continue
                when (pageType(row)) {
                    "MUSIC_PAGE_TYPE_ARTIST" -> artists.add(card)
                    "MUSIC_PAGE_TYPE_ALBUM", "MUSIC_PAGE_TYPE_AUDIOBOOK" -> albums.add(card)
                    "MUSIC_PAGE_TYPE_PLAYLIST" -> playlists.add(card)
                }
            }
        }
        return YtmRsLead(
            top = top,
            spelling = spelling,
            artists = artists.distinctBy { it.stableKey },
            albums = albums.distinctBy { it.stableKey },
            playlists = playlists.distinctBy { it.stableKey },
        )
    }

    internal fun parseTopCard(r: JsonObject): YtmRsCard? {
        if (r.isEmpty()) return null
        val title = runsText(r.getObject("title").getArray("runs")) ?: return null
        val titleRuns = r.getObject("title").getArray("runs")
        val nav = titleRuns?.getObject(0)?.getObject("navigationEndpoint")?.takeIf { it.isNotEmpty() }
            ?: r.getObject("onTap")
        val subRuns = r.getObject("subtitle").getArray("runs")
        val subtitle = runsText(subRuns).orEmpty()
        val thumb = extractBestThumb(r.getObject("thumbnail").getObject("musicThumbnailRenderer").getObject("thumbnail").getArray("thumbnails"))

        val videoId = nav.getObject("watchEndpoint").getString("videoId")?.takeIf(::isValidVideoId)
        val target: YtmRsTarget = if (videoId != null) {
            val (artist, artistUrl, album, dur, plays) = parseMetaRuns(subRuns)
            val song = Song(
                id = videoId,
                title = title,
                artist = artist,
                durationSec = dur,
                thumb = thumb ?: "https://i.ytimg.com/vi/$videoId/hqdefault.jpg",
                artistUrl = artistUrl,
                album = album,
                hasSquareArtwork = thumb?.contains("googleusercontent.com") == true,
                isYouTubeMusicCatalog = true,
                viewCount = plays,
            )
            YtmRsTarget.SongTarget(song)
        } else {
            parseTarget(nav, title, subtitle, thumb) ?: return null
        }

        val isRound = target is YtmRsTarget.ArtistTarget
        return YtmRsCard(
            title = title,
            subtitle = subtitle,
            thumb = thumb,
            round = isRound,
            target = target,
        )
    }

    internal fun parseSuggestionsResponse(v: JsonObject): YtmRsSuggestions {
        val terms = mutableListOf<String>()
        val hits = mutableListOf<YtmRsCard>()
        val contents = v.getArray("contents") ?: return YtmRsSuggestions()
        val items = mutableListOf<JsonObject>()
        for (i in 0 until contents.size) {
            val sec = contents.getObject(i) ?: continue
            sec.getObject("searchSuggestionsSectionRenderer").getArray("contents")?.let { arr ->
                for (j in 0 until arr.size) arr.getObject(j)?.let { items.add(it) }
            }
            sec.getObject("sectionListRenderer").getArray("contents")?.let { children ->
                for (j in 0 until children.size) {
                    children.getObject(j)?.getObject("musicShelfRenderer")?.getArray("contents")?.let { arr ->
                        for (k in 0 until arr.size) arr.getObject(k)?.let { items.add(it) }
                    }
                }
            }
        }
        for (item in items) {
            val past = item.getObject("historySuggestionRenderer")
            val sr = if (past.isNotEmpty()) past else item.getObject("searchSuggestionRenderer")
            if (sr.isNotEmpty()) {
                runsText(sr.getObject("suggestion").getArray("runs"))?.let { terms.add(it) }
                continue
            }
            val row = item.getObject("musicResponsiveListItemRenderer")
            if (row.isNotEmpty()) {
                parseSuggestedHit(row)?.let { hits.add(it) }
            }
        }
        return YtmRsSuggestions(
            terms = terms.distinct(),
            hits = hits.distinctBy { it.stableKey },
        )
    }

    private fun parseSuggestedHit(r: JsonObject): YtmRsCard? {
        parseListCard(r)?.let { return it }
        val song = parseListItemSong(r) ?: return null
        val subText = runsText(flexColumnRuns(r, 1)).orEmpty()
        return YtmRsCard(
            title = song.title,
            subtitle = subText.ifBlank { song.artist },
            thumb = song.thumb,
            round = false,
            target = YtmRsTarget.SongTarget(song),
        )
    }

    private fun parseListCard(r: JsonObject): YtmRsCard? {
        if (r.isEmpty()) return null
        val nav = r.getObject("navigationEndpoint")
        if (nav.isEmpty()) return null
        val title = runsText(flexColumnRuns(r, 0)) ?: return null
        val subtitle = runsText(flexColumnRuns(r, 1)).orEmpty()
        val thumb = extractBestThumb(
            r.getObject("thumbnail").getObject("musicThumbnailRenderer").getObject("thumbnail").getArray("thumbnails"),
        )
        val target = parseTarget(nav, title, subtitle, thumb) ?: return null
        return YtmRsCard(
            title = title,
            subtitle = subtitle,
            thumb = thumb,
            round = target is YtmRsTarget.ArtistTarget,
            target = target,
        )
    }

    private fun parseListItemSong(r: JsonObject): Song? {
        if (r.isEmpty()) return null
        val videoId = r.getObject("playlistItemData").getString("videoId")?.takeIf(::isValidVideoId)
            ?: flexColumnRuns(r, 0)?.getObject(0)?.getObject("navigationEndpoint")?.getObject("watchEndpoint")?.getString("videoId")?.takeIf(::isValidVideoId)
            ?: r.getObject("overlay").getObject("musicItemThumbnailOverlayRenderer").getObject("content")
                .getObject("musicPlayButtonRenderer").getObject("playNavigationEndpoint").getObject("watchEndpoint")
                .getString("videoId")?.takeIf(::isValidVideoId)
            ?: return null

        val title = runsText(flexColumnRuns(r, 0)) ?: return null
        val subRuns = flexColumnRuns(r, 1)
        val (artist, artistUrl, album, duration, plays) = parseMetaRuns(subRuns)
        val thumb = extractBestThumb(
            r.getObject("thumbnail").getObject("musicThumbnailRenderer").getObject("thumbnail").getArray("thumbnails"),
        ) ?: "https://i.ytimg.com/vi/$videoId/hqdefault.jpg"

        return Song(
            id = videoId,
            title = title,
            artist = artist,
            durationSec = duration,
            thumb = thumb,
            artistUrl = artistUrl,
            album = album,
            hasSquareArtwork = thumb.contains("googleusercontent.com"),
            isYouTubeMusicCatalog = true,
            viewCount = plays,
        )
    }

    private fun parseTarget(nav: JsonObject, title: String, subtitle: String, thumb: String?): YtmRsTarget? {
        val browse = nav.getObject("browseEndpoint")
        val browseId = browse.getString("browseId")?.trim()?.takeIf { it.isNotBlank() } ?: return null
        val pType = browse.getObject("browseEndpointContextSupportedConfigs")
            .getObject("browseEndpointContextMusicConfig")
            .getString("pageType", "")
        return when {
            pType == "MUSIC_PAGE_TYPE_ARTIST" || browseId.startsWith("UC") -> {
                YtmRsTarget.ArtistTarget(ArtistRef(url = "$YTM_ORIGIN/channel/$browseId", name = title, thumb = thumb))
            }
            pType == "MUSIC_PAGE_TYPE_ALBUM" || pType == "MUSIC_PAGE_TYPE_AUDIOBOOK" || browseId.startsWith("MPRE") || browseId.startsWith("OLAK") -> {
                YtmRsTarget.AlbumTarget(
                    AlbumRef(url = "$YTM_ORIGIN/browse/$browseId", title = title, subtitle = subtitle, thumb = thumb, isAlbum = true),
                )
            }
            pType == "MUSIC_PAGE_TYPE_PLAYLIST" || browseId.startsWith("VL") || browseId.startsWith("PL") || browseId.startsWith("RDCLAK") -> {
                YtmRsTarget.PlaylistTarget(
                    AlbumRef(url = "$YTM_ORIGIN/browse/$browseId", title = title, subtitle = subtitle, thumb = thumb, isAlbum = false),
                )
            }
            else -> null
        }
    }

    private data class ParsedMeta(
        val artist: String,
        val artistUrl: String?,
        val album: String?,
        val durationSec: Long,
        val plays: Long,
    )

    private fun parseMetaRuns(runs: JsonArray?): ParsedMeta {
        if (runs == null || runs.isEmpty()) return ParsedMeta("Unknown Artist", null, null, -1L, 0L)
        var artist = ""
        var artistUrl: String? = null
        var album: String? = null
        var duration = -1L
        var plays = 0L

        val segments = mutableListOf<JsonObject>()
        for (i in 0 until runs.size) {
            val run = runs.getObject(i) ?: continue
            val text = run.getString("text", "").trim()
            if (text.isEmpty() || text == "•" || text == "·" || text == "|") continue
            segments.add(run)
        }

        // Skip leading type labels like "Song", "Video", "Single", "EP", "Album"
        val typeLabels = setOf("song", "video", "single", "ep", "album", "episode", "podcast", "playlist", "artist")
        val filtered = segments.filterIndexed { idx, run ->
            val t = run.getString("text", "").trim().lowercase(Locale.ROOT)
            val hasNav = run.getObject("navigationEndpoint").isNotEmpty()
            !(idx == 0 && !hasNav && t in typeLabels)
        }

        for (run in filtered) {
            val text = run.getString("text", "").trim()
            val browse = run.getObject("navigationEndpoint").getObject("browseEndpoint")
            val browseId = browse.getString("browseId", "")
            val pType = browse.getObject("browseEndpointContextSupportedConfigs")
                .getObject("browseEndpointContextMusicConfig")
                .getString("pageType", "")
            when {
                REJECTED_EMPTY_DURATION.matches(text) -> {
                    val parsed = parseDuration(text)
                    if (parsed > 0) duration = parsed
                }
                PLAY_COUNT_REGEX.containsMatchIn(text) -> {
                    plays = maxOf(plays, parsePlayCount(text))
                }
                pType == "MUSIC_PAGE_TYPE_ARTIST" || browseId.startsWith("UC") -> {
                    if (artist.isEmpty()) {
                        artist = text
                        artistUrl = "$YTM_ORIGIN/channel/$browseId"
                    }
                }
                pType == "MUSIC_PAGE_TYPE_ALBUM" || browseId.startsWith("MPRE") -> {
                    if (album == null) album = text
                }
                DATE_TEXT_REGEX.matches(text) -> {
                    // Release/upload dates belong in metadata, never as the artist name
                }
                artist.isEmpty() && !text.all { it.isDigit() } && !text.equals("explicit", ignoreCase = true) -> {
                    artist = text
                }
            }
        }
        return ParsedMeta(
            artist = artist.ifBlank { "Unknown Artist" },
            artistUrl = artistUrl,
            album = album,
            durationSec = duration,
            plays = plays,
        )
    }

    private fun parseDuration(text: String): Long {
        val parts = text.split(':').mapNotNull { it.toLongOrNull() }
        return when (parts.size) {
            2 -> parts[0] * 60 + parts[1]
            3 -> parts[0] * 3600 + parts[1] * 60 + parts[2]
            else -> -1L
        }
    }

    private fun parsePlayCount(text: String): Long {
        val m = PLAY_COUNT_REGEX.find(text) ?: return 0L
        val num = m.groupValues[1].toDoubleOrNull() ?: return 0L
        val mul = when (m.groupValues[2].uppercase(Locale.ROOT)) {
            "K" -> 1_000.0
            "M" -> 1_000_000.0
            "B" -> 1_000_000_000.0
            else -> 1.0
        }
        return (num * mul).toLong()
    }

    private fun pageType(row: JsonObject): String =
        row.getObject("navigationEndpoint")
            .getObject("browseEndpoint")
            .getObject("browseEndpointContextSupportedConfigs")
            .getObject("browseEndpointContextMusicConfig")
            .getString("pageType", "")

    private fun flexColumnRuns(r: JsonObject, index: Int): JsonArray? =
        r.getArray("flexColumns")
            ?.getObject(index)
            ?.getObject("musicResponsiveListItemFlexColumnRenderer")
            ?.getObject("text")
            ?.getArray("runs")

    private fun runsText(runs: JsonArray?): String? {
        if (runs == null || runs.isEmpty()) return null
        val sb = StringBuilder()
        for (i in 0 until runs.size) {
            val t = runs.getObject(i)?.getString("text", "").orEmpty()
            sb.append(t)
        }
        return sb.toString().trim().takeIf { it.isNotEmpty() }
    }

    private fun extractContinuation(obj: JsonObject): String? {
        val conts = obj.getArray("continuations") ?: return null
        for (i in 0 until conts.size) {
            val entry = conts.getObject(i) ?: continue
            val tok = entry.getObject("nextContinuationData").getString("continuation")?.takeIf { it.isNotBlank() }
                ?: entry.getObject("nextRadioContinuationData").getString("continuation")?.takeIf { it.isNotBlank() }
            if (tok != null) return tok
        }
        return null
    }

    private fun extractItemToken(items: JsonArray): String? {
        for (i in items.size - 1 downTo 0) {
            val tok = items.getObject(i)
                ?.getObject("continuationItemRenderer")
                ?.getObject("continuationEndpoint")
                ?.getObject("continuationCommand")
                ?.getString("token")
                ?.takeIf { it.isNotBlank() }
            if (tok != null) return tok
        }
        return null
    }

    private fun extractBestThumb(arr: JsonArray?): String? {
        if (arr == null || arr.isEmpty()) return null
        var bestUrl: String? = null
        var bestHeight = -1
        for (i in 0 until arr.size) {
            val obj = arr.getObject(i) ?: continue
            val url = obj.getString("url", "").trim()
            if (url.isBlank()) continue
            val h = obj.getInt("height", 0)
            if (h >= bestHeight) {
                bestHeight = h
                bestUrl = url
            }
        }
        return bestUrl
            ?.replace(Regex("""=w\d+-h\d+[^/]*$"""), "=w544-h544-l90-rj")
            ?.replace(Regex("""=s\d+[^/]*$"""), "=s544")
    }
}
