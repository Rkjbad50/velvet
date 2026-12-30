package com.velvet.app.search

import com.grack.nanojson.JsonArray
import com.grack.nanojson.JsonObject
import com.velvet.app.data.AlbumRef
import com.velvet.app.data.AppDisplayLocale
import com.velvet.app.data.ArtistRef
import com.velvet.app.data.BoundedCache
import com.velvet.app.data.Song
import com.velvet.app.data.YouTubeMusicInnertube
import com.velvet.app.data.isValidVideoId
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

data class MoodTile(
    val title: String,
    val params: String,
    val colorArgb: Long,
)

data class MoodGroup(
    val title: String,
    val moods: List<MoodTile>,
)

data class BrowseShelf(
    val title: String,
    val cards: List<BrowseCard>,
)

data class BrowseMoodPage(
    val params: String,
    val title: String,
    val shelves: List<BrowseShelf>,
)

data class BrowseArtistPage(
    val id: String,
    val name: String,
    val banner: String?,
    val subscribers: String?,
    val monthlyAudience: String?,
    val description: String?,
    val mixPlaylistId: String?,
    val topSongs: List<Song>,
    val topPlaylistId: String?,
    val releaseShelves: List<BrowseShelf>,
    val videos: List<BrowseCard>,
    val playlists: List<BrowseCard>,
    val similar: List<BrowseCard>,
)

data class HomePage(
    val shelves: List<BrowseShelf>,
    val continuation: String? = null,
)

/**
 * Native YouTube Music InnerTube browse & radio endpoints:
 * - `moods()`       -> `FEmusic_moods_and_genres`
 * - `moodPage()`    -> `FEmusic_moods_and_genres_category` (+ params)
 * - `artist()`      -> `UC...` channel browseId
 * - `home()`        -> `FEmusic_home` (official featured & recommended shelves)
 * - `radio()`       -> `next` (`RDAMVM{id}` / artist `mix`, unwraps `playlistPanelVideoWrapperRenderer`)
 *
 * Includes lightweight in-memory caches so revisiting Moods, Categories, Artists, or Home feels instant.
 */
object VelvetBrowse {

    private const val YTM_ORIGIN = "https://music.youtube.com"
    private val PLAY_COUNT_REGEX = Regex("""(\d+(?:\.\d+)?)\s*([KMB])?\s*(plays?|views?)""", RegexOption.IGNORE_CASE)
    private val DURATION_REGEX = Regex("""^\d+:\d{2}(:\d{2})?$""")
    private val DATE_TEXT_REGEX = Regex("""^(Jan|Feb|Mar|Apr|May|Jun|Jul|Aug|Sep|Oct|Nov|Dec)[a-z]*\s+\d{1,2},?\s+\d{4}$|^\d{4}$""", RegexOption.IGNORE_CASE)

    private val moodsCache = BoundedCache<String, List<MoodGroup>>(8)
    private val moodPageCache = BoundedCache<String, BrowseMoodPage>(40)
    private val artistCache = BoundedCache<String, BrowseArtistPage>(48)
    private val homeCache = BoundedCache<String, HomePage>(8)
    private val newReleasesCache = BoundedCache<String, List<BrowseCard>>(16)

    fun clearCaches() {
        moodsCache.clear()
        moodPageCache.clear()
        artistCache.clear()
        homeCache.clear()
        newReleasesCache.clear()
    }

    /**
     * Fetches new release albums from YouTube Music browse endpoint:
     * fetches `FEmusic_new_releases_albums` scoped to the user's chosen region (`glOverride`).
     */
    suspend fun newReleasesAlbums(
        glOverride: String? = null,
        forceRefresh: Boolean = false,
    ): List<BrowseCard> = withContext(Dispatchers.IO) {
        val gl = glOverride?.trim()?.uppercase(Locale.ROOT)?.takeIf { it.length == 2 } ?: AppDisplayLocale.gl()
        val hl = AppDisplayLocale.hl()
        val key = "$gl|$hl"
        if (!forceRefresh) newReleasesCache[key]?.let { if (it.isNotEmpty()) return@withContext it }

        val root = YouTubeMusicInnertube.callWebRemixJson(
            endpoint = "browse",
            bodyBuilder = { put("browseId", "FEmusic_new_releases_albums") },
            glOverride = gl,
            hlOverride = hl,
        ) ?: return@withContext newReleasesCache[key].orEmpty()
        val parsed = parseNewReleases(root)
        if (parsed.isNotEmpty()) newReleasesCache[key] = parsed
        parsed
    }

    internal fun parseNewReleases(v: JsonObject): List<BrowseCard> {
        val sections = v.getObject("contents")
            .getObject("singleColumnBrowseResultsRenderer")
            .getArray("tabs")
            ?.getObject(0)
            ?.getObject("tabRenderer")
            ?.getObject("content")
            ?.getObject("sectionListRenderer")
            ?.getArray("contents")
            ?: return emptyList()

        val gridCards = mutableListOf<BrowseCard>()
        val carouselCards = mutableListOf<BrowseCard>()
        for (i in 0 until sections.size) {
            val sec = sections.getObject(i) ?: continue
            val grid = sec.getObject("gridRenderer")
            if (grid.isNotEmpty()) {
                gridCards.addAll(parseTwoRowCards(grid.getArray("items")))
                continue
            }
            val carousel = sec.getObject("musicCarouselShelfRenderer")
            if (carousel.isNotEmpty()) {
                carouselCards.addAll(parseTwoRowCards(carousel.getArray("contents")))
            }
        }
        // Match Aeri Mobile's FEmusic_new_releases_albums contract: official Album/Single/EP releases only.
        val source = if (gridCards.isNotEmpty()) gridCards else carouselCards
        return source
            .filter { it.target is BrowseTarget.AlbumTarget }
            .distinctBy { it.stableKey }
    }

    /**
     * Official YouTube Music Home shelves (`FEmusic_home`).
     */
    suspend fun home(forceRefresh: Boolean = false): HomePage? = withContext(Dispatchers.IO) {
        val gl = AppDisplayLocale.gl()
        val hl = AppDisplayLocale.hl()
        val key = "$gl|$hl"
        if (!forceRefresh) homeCache[key]?.let { if (it.shelves.isNotEmpty()) return@withContext it }

        val root = YouTubeMusicInnertube.callWebRemixJson(
            endpoint = "browse",
            bodyBuilder = { put("browseId", "FEmusic_home") },
            glOverride = gl,
            hlOverride = hl,
        ) ?: return@withContext homeCache[key]
        val parsed = parseHome(root)
        if (parsed.shelves.isNotEmpty()) homeCache[key] = parsed
        parsed
    }

    /**
     * Song Radio / Artist Mix (`RDAMVM{id}`):
     * - When `mixPlaylistId != null`, plays YouTube Music's official artist/album/playlist mix (`params = "wAEB"`).
     * - Otherwise launches song radio (`RDAMVM{videoId}`, `params = "wAEB8gECeAE%3D"`, `AUTOMIX_SETTING_NORMAL`).
     * - Unwraps `playlistPanelVideoWrapperRenderer`, prefers audio tracks over videos, and pages continuations.
     */
    suspend fun radio(
        videoId: String,
        mixPlaylistId: String? = null,
        limit: Int = 25,
    ): List<Song> = withContext(Dispatchers.IO) {
        val gl = AppDisplayLocale.gl()
        val hl = AppDisplayLocale.hl()
        if (mixPlaylistId.isNullOrBlank() && !isValidVideoId(videoId)) return@withContext emptyList()
        val pid = mixPlaylistId?.takeIf { it.isNotBlank() } ?: "RDAMVM$videoId"
        val params = if (!mixPlaylistId.isNullOrBlank()) "wAEB" else "wAEB8gECeAE%3D"

        val firstRoot = YouTubeMusicInnertube.callWebRemixJson(
            endpoint = "next",
            bodyBuilder = {
                put("playlistId", pid)
                put("params", params)
                put("enablePersistentPlaylistPanel", true)
                put("isAudioOnly", true)
                if (mixPlaylistId.isNullOrBlank()) put("tunerSettingValue", "AUTOMIX_SETTING_NORMAL")
            },
            glOverride = gl,
            hlOverride = hl,
        ) ?: return@withContext emptyList()

        val firstPanel = firstRoot.getObject("contents")
            .getObject("singleColumnMusicWatchNextResultsRenderer")
            .getObject("tabbedRenderer")
            .getObject("watchNextTabbedResultsRenderer")
            .getArray("tabs")
            ?.getObject(0)
            ?.getObject("tabRenderer")
            ?.getObject("content")
            ?.getObject("musicQueueRenderer")
            ?.getObject("content")
            ?.getObject("playlistPanelRenderer")
            ?: return@withContext emptyList()

        val collected = mutableListOf<Pair<Song, Boolean>>()
        var (pageItems, token) = parsePanelPage(firstPanel)
        collected.addAll(pageItems)

        var pages = 0
        while (radioAudioTracks(collected).size < limit && !token.isNullOrBlank() && pages < 3) {
            val nextTok = token
            val contRoot = YouTubeMusicInnertube.callWebRemixJson(
                endpoint = "next",
                bodyBuilder = {
                    put("continuation", nextTok)
                    put("enablePersistentPlaylistPanel", true)
                    put("isAudioOnly", true)
                },
                glOverride = gl,
                hlOverride = hl,
            ) ?: break
            val contPanel = contRoot.getObject("continuationContents").getObject("playlistPanelContinuation")
            val (more, nextToken) = parsePanelPage(contPanel)
            if (more.isEmpty()) break
            collected.addAll(more)
            token = nextToken
            pages++
        }
        radioAudioTracks(collected).distinctBy { it.id }.take(limit)
    }

    internal fun radioAudioTracks(items: List<Pair<Song, Boolean>>): List<Song> {
        val hasAudioSongs = items.any { !it.second }
        return items.filter { !hasAudioSongs || !it.second }.map { it.first }
    }

    internal fun parseHome(v: JsonObject): HomePage {
        val sections = v.getObject("contents")
            .getObject("singleColumnBrowseResultsRenderer")
            .getArray("tabs")
            ?.getObject(0)
            ?.getObject("tabRenderer")
            ?.getObject("content")
            ?.getObject("sectionListRenderer")
            ?.getArray("contents")
            ?: return HomePage(emptyList())

        val shelves = mutableListOf<BrowseShelf>()
        for (i in 0 until sections.size) {
            val sec = sections.getObject(i) ?: continue
            val carousel = sec.getObject("musicCarouselShelfRenderer")
            if (carousel.isNotEmpty()) {
                val title = runsText(
                    carousel.getObject("header").getObject("musicCarouselShelfBasicHeaderRenderer").getObject("title").getArray("runs"),
                ).orEmpty()
                val cards = parseTwoRowCards(carousel.getArray("contents"))
                if (cards.isNotEmpty()) shelves.add(BrowseShelf(title = title, cards = cards))
            }
        }
        return HomePage(shelves = shelves)
    }

    internal fun parsePanelPage(panel: JsonObject): Pair<List<Pair<Song, Boolean>>, String?> {
        val items = mutableListOf<Pair<Song, Boolean>>()
        val contents = panel.getArray("contents")
        if (contents != null) {
            for (i in 0 until contents.size) {
                val entry = contents.getObject(i) ?: continue
                // Unwrap Song/Video toggle wrapper
                val wrapped = entry.getObject("playlistPanelVideoWrapperRenderer")
                    .getObject("primaryRenderer")
                    .getObject("playlistPanelVideoRenderer")
                val r = if (wrapped.isNotEmpty()) wrapped else entry.getObject("playlistPanelVideoRenderer")
                if (r.isEmpty()) continue
                val vid = r.getString("videoId")?.takeIf(::isValidVideoId) ?: continue
                val title = runsText(r.getObject("title").getArray("runs")) ?: continue
                val (artist, plays, dur) = parseSimpleMeta(r.getObject("longBylineText").getArray("runs"))
                val thumb = extractBestThumb(r.getObject("thumbnail").getArray("thumbnails"))
                    ?: "https://i.ytimg.com/vi/$vid/hqdefault.jpg"
                val vType = r.getObject("navigationEndpoint")
                    .getObject("watchEndpoint")
                    .getObject("watchEndpointMusicSupportedConfigs")
                    .getObject("watchEndpointMusicConfig")
                    .getString("musicVideoType", "")
                val isVideo = vType == "MUSIC_VIDEO_TYPE_OMV" || vType == "MUSIC_VIDEO_TYPE_UGC"
                val lenDur = parseSimpleMeta(r.getObject("lengthText").getArray("runs")).durationSec
                val song = Song(
                    id = vid,
                    title = title,
                    artist = artist.ifBlank { "Unknown Artist" },
                    durationSec = if (lenDur > 0) lenDur else dur,
                    thumb = thumb,
                    hasSquareArtwork = !isVideo || thumb.contains("googleusercontent.com"),
                    isYouTubeMusicCatalog = true,
                    viewCount = plays,
                )
                items.add(song to isVideo)
            }
        }
        val conts = panel.getArray("continuations")
        var nextToken: String? = null
        if (conts != null) {
            for (i in 0 until conts.size) {
                val tok = conts.getObject(i)?.getObject("nextRadioContinuationData")?.getString("continuation")
                    ?.takeIf { it.isNotBlank() }
                if (tok != null) {
                    nextToken = tok
                    break
                }
            }
        }
        return items to nextToken
    }

    suspend fun moods(forceRefresh: Boolean = false): List<MoodGroup> = withContext(Dispatchers.IO) {
        val gl = AppDisplayLocale.gl()
        val hl = AppDisplayLocale.hl()
        val key = "$gl|$hl"
        if (!forceRefresh) moodsCache[key]?.let { if (it.isNotEmpty()) return@withContext it }

        val root = YouTubeMusicInnertube.callWebRemixJson(
            endpoint = "browse",
            bodyBuilder = { put("browseId", "FEmusic_moods_and_genres") },
            glOverride = gl,
            hlOverride = hl,
        ) ?: return@withContext moodsCache[key].orEmpty()
        val parsed = parseMoods(root)
        if (parsed.isNotEmpty()) moodsCache[key] = parsed
        parsed
    }

    suspend fun moodPage(params: String, forceRefresh: Boolean = false): BrowseMoodPage? = withContext(Dispatchers.IO) {
        if (params.isBlank()) return@withContext null
        val gl = AppDisplayLocale.gl()
        val hl = AppDisplayLocale.hl()
        val key = "$gl|$hl|$params"
        if (!forceRefresh) moodPageCache[key]?.let { return@withContext it }

        val root = YouTubeMusicInnertube.callWebRemixJson(
            endpoint = "browse",
            bodyBuilder = {
                put("browseId", "FEmusic_moods_and_genres_category")
                put("params", params)
            },
            glOverride = gl,
            hlOverride = hl,
        ) ?: return@withContext moodPageCache[key]
        val parsed = parseMoodPage(root, params)
        if (parsed.shelves.isNotEmpty()) moodPageCache[key] = parsed
        parsed
    }

    suspend fun artist(urlOrId: String, forceRefresh: Boolean = false): BrowseArtistPage? = withContext(Dispatchers.IO) {
        val id = extractArtistId(urlOrId) ?: return@withContext null
        val gl = AppDisplayLocale.gl()
        val hl = AppDisplayLocale.hl()
        val key = "$gl|$hl|$id"
        if (!forceRefresh) artistCache[key]?.let { return@withContext it }

        val root = YouTubeMusicInnertube.callWebRemixJson(
            endpoint = "browse",
            bodyBuilder = { put("browseId", id) },
            glOverride = gl,
            hlOverride = hl,
        ) ?: return@withContext artistCache[key]
        val parsed = parseArtist(root, id) ?: return@withContext null
        artistCache[key] = parsed
        parsed
    }

    internal fun extractArtistId(urlOrId: String): String? {
        val trimmed = urlOrId.trim()
        if (trimmed.isBlank()) return null
        Regex("""/channel/([^/?#]+)""").find(trimmed)?.groupValues?.getOrNull(1)?.let { return it }
        Regex("""/browse/([^/?#]+)""").find(trimmed)?.groupValues?.getOrNull(1)?.let { return it }
        return trimmed.takeIf { it.startsWith("UC") && !it.contains('/') }
    }

    // ---------------------------------------------------------------- pure JSON parsers

    internal fun parseMoods(v: JsonObject): List<MoodGroup> {
        val sections = v.getObject("contents")
            .getObject("singleColumnBrowseResultsRenderer")
            .getArray("tabs")
            ?.getObject(0)
            ?.getObject("tabRenderer")
            ?.getObject("content")
            ?.getObject("sectionListRenderer")
            ?.getArray("contents")
            ?: return emptyList()

        val groups = mutableListOf<MoodGroup>()
        for (i in 0 until sections.size) {
            val grid = sections.getObject(i)?.getObject("gridRenderer") ?: continue
            if (grid.isEmpty()) continue
            val title = runsText(grid.getObject("header").getObject("gridHeaderRenderer").getObject("title").getArray("runs"))
                ?: continue
            val items = grid.getArray("items") ?: continue
            val moods = mutableListOf<MoodTile>()
            for (j in 0 until items.size) {
                val b = items.getObject(j)?.getObject("musicNavigationButtonRenderer") ?: continue
                if (b.isEmpty()) continue
                val label = runsText(b.getObject("buttonText").getArray("runs")) ?: continue
                val params = b.getObject("clickCommand").getObject("browseEndpoint").getString("params")
                    ?.takeIf { it.isNotBlank() } ?: continue
                val color = b.getObject("solid").getLong("leftStripeColor", 0xFF6366F1L)
                moods.add(MoodTile(title = label, params = params, colorArgb = color))
            }
            if (moods.isNotEmpty()) {
                groups.add(MoodGroup(title = title, moods = moods.distinctBy { it.params }))
            }
        }
        return groups
    }

    internal fun parseMoodPage(v: JsonObject, params: String): BrowseMoodPage {
        val title = runsText(v.getObject("header").getObject("musicHeaderRenderer").getObject("title").getArray("runs")).orEmpty()
        val sections = v.getObject("contents")
            .getObject("singleColumnBrowseResultsRenderer")
            .getArray("tabs")
            ?.getObject(0)
            ?.getObject("tabRenderer")
            ?.getObject("content")
            ?.getObject("sectionListRenderer")
            ?.getArray("contents")
            ?: return BrowseMoodPage(params = params, title = title, shelves = emptyList())

        val shelves = mutableListOf<BrowseShelf>()
        for (i in 0 until sections.size) {
            val sec = sections.getObject(i) ?: continue
            val carousel = sec.getObject("musicCarouselShelfRenderer")
            if (carousel.isNotEmpty()) {
                val st = runsText(
                    carousel.getObject("header").getObject("musicCarouselShelfBasicHeaderRenderer").getObject("title").getArray("runs"),
                ).orEmpty()
                val contents = carousel.getArray("contents")
                val cards = (parseTwoRowCards(contents) + parseMoodListItemCards(contents)).distinctBy { it.stableKey }
                if (cards.isNotEmpty()) shelves.add(BrowseShelf(title = st, cards = cards))
                continue
            }
            val listShelf = sec.getObject("musicShelfRenderer")
            if (listShelf.isNotEmpty()) {
                val st = runsText(listShelf.getObject("title").getArray("runs")).orEmpty()
                val contents = listShelf.getArray("contents")
                val cards = (parseMoodListItemCards(contents) + parseTwoRowCards(contents)).distinctBy { it.stableKey }
                if (cards.isNotEmpty()) shelves.add(BrowseShelf(title = st, cards = cards))
                continue
            }
            val grid = sec.getObject("gridRenderer")
            if (grid.isNotEmpty()) {
                val st = runsText(grid.getObject("header").getObject("gridHeaderRenderer").getObject("title").getArray("runs")).orEmpty()
                val cards = parseTwoRowCards(grid.getArray("items")).distinctBy { it.stableKey }
                if (cards.isNotEmpty()) shelves.add(BrowseShelf(title = st, cards = cards))
            }
        }
        return BrowseMoodPage(params = params, title = title, shelves = shelves)
    }

    internal fun parseArtist(v: JsonObject, id: String): BrowseArtistPage? {
        val headerObj = v.getObject("header")
        val h = listOf("musicImmersiveHeaderRenderer", "musicVisualHeaderRenderer")
            .map { headerObj.getObject(it) }
            .firstOrNull { it.isNotEmpty() }
            ?: return null

        val name = runsText(h.getObject("title").getArray("runs")) ?: return null
        val banner = extractBestThumb(
            h.getObject("thumbnail").getObject("musicThumbnailRenderer").getObject("thumbnail").getArray("thumbnails"),
            upscaleSquare = false,
        )
        val sub = h.getObject("subscriptionButton").getObject("subscribeButtonRenderer")
        val subscribers = runsText(sub.getObject("subscriberCountText").getArray("runs"))
            ?: runsText(sub.getObject("shortSubscriberCountText").getArray("runs"))
        val monthlyAudience = runsText(h.getObject("monthlyListenerCount").getArray("runs"))
        val mixPlaylistId = h.getObject("startRadioButton")
            .getObject("buttonRenderer")
            .getObject("navigationEndpoint")
            .getObject("watchEndpoint")
            .getString("playlistId")
            ?.takeIf { it.isNotBlank() }
        var description = runsText(h.getObject("description").getArray("runs"))

        val sections = v.getObject("contents")
            .getObject("singleColumnBrowseResultsRenderer")
            .getArray("tabs")
            ?.getObject(0)
            ?.getObject("tabRenderer")
            ?.getObject("content")
            ?.getObject("sectionListRenderer")
            ?.getArray("contents")

        val topSongs = mutableListOf<Song>()
        var topPlaylistId: String? = null
        val releaseShelves = mutableListOf<BrowseShelf>()
        val videos = mutableListOf<BrowseCard>()
        val playlists = mutableListOf<BrowseCard>()
        val similar = mutableListOf<BrowseCard>()

        if (sections != null) {
            for (i in 0 until sections.size) {
                val s = sections.getObject(i) ?: continue
                val shelf = s.getObject("musicShelfRenderer")
                if (shelf.isNotEmpty() && topSongs.isEmpty()) {
                    val items = shelf.getArray("contents")
                    if (items != null) {
                        for (j in 0 until items.size) {
                            parseArtistSongRow(items.getObject(j)?.getObject("musicResponsiveListItemRenderer"), name, id)
                                ?.let { topSongs.add(it) }
                        }
                    }
                    val ep = shelf.getObject("bottomEndpoint").takeIf { it.isNotEmpty() }
                        ?: shelf.getObject("title").getArray("runs")?.getObject(0)?.getObject("navigationEndpoint")
                    topPlaylistId = ep?.getObject("browseEndpoint")?.getString("browseId")
                        ?.removePrefix("VL")
                        ?.takeIf { it.isNotBlank() }
                    continue
                }
                if (description == null) {
                    description = runsText(s.getObject("musicDescriptionShelfRenderer").getObject("description").getArray("runs"))
                }
                val carousel = s.getObject("musicCarouselShelfRenderer")
                if (carousel.isEmpty()) continue
                val ch = carousel.getObject("header").getObject("musicCarouselShelfBasicHeaderRenderer")
                val cTitle = runsText(ch.getObject("title").getArray("runs")).orEmpty()
                val cards = parseTwoRowCards(carousel.getArray("contents"))
                val shelfReleases = mutableListOf<BrowseCard>()
                for (card in cards) {
                    when (card.target) {
                        is BrowseTarget.AlbumTarget -> shelfReleases.add(card)
                        is BrowseTarget.PlaylistTarget -> playlists.add(card)
                        is BrowseTarget.ArtistTarget -> similar.add(card)
                        is BrowseTarget.SongTarget -> videos.add(card)
                    }
                }
                if (shelfReleases.isNotEmpty()) {
                    releaseShelves.add(BrowseShelf(title = cTitle.ifBlank { "Albums & Singles" }, cards = shelfReleases))
                }
            }
        }

        return BrowseArtistPage(
            id = id,
            name = name,
            banner = banner,
            subscribers = subscribers,
            monthlyAudience = monthlyAudience,
            description = description,
            mixPlaylistId = mixPlaylistId,
            topSongs = topSongs.distinctBy { it.id },
            topPlaylistId = topPlaylistId,
            releaseShelves = releaseShelves,
            videos = videos.distinctBy { it.stableKey },
            playlists = playlists.distinctBy { it.stableKey },
            similar = similar.distinctBy { it.stableKey },
        )
    }

    private fun parseTwoRowCards(arr: JsonArray?): List<BrowseCard> {
        if (arr == null || arr.isEmpty()) return emptyList()
        val out = mutableListOf<BrowseCard>()
        for (i in 0 until arr.size) {
            val r = arr.getObject(i)?.getObject("musicTwoRowItemRenderer") ?: continue
            if (r.isEmpty()) continue
            val title = runsText(r.getObject("title").getArray("runs")) ?: continue
            val subtitle = runsText(r.getObject("subtitle").getArray("runs")).orEmpty()
            val thumb = extractBestThumb(
                r.getObject("thumbnailRenderer").getObject("musicThumbnailRenderer").getObject("thumbnail").getArray("thumbnails"),
            )
            val nav = r.getObject("navigationEndpoint")
            val watchVid = nav.getObject("watchEndpoint").getString("videoId")?.takeIf(::isValidVideoId)
            if (watchVid != null) {
                val (artist, plays, dur) = parseSimpleMeta(r.getObject("subtitle").getArray("runs"))
                out.add(
                    BrowseCard(
                        title = title,
                        subtitle = subtitle,
                        thumb = thumb ?: "https://i.ytimg.com/vi/$watchVid/hqdefault.jpg",
                        round = false,
                        target = BrowseTarget.SongTarget(
                            Song(
                                id = watchVid,
                                title = title,
                                artist = artist,
                                durationSec = dur,
                                thumb = thumb ?: "https://i.ytimg.com/vi/$watchVid/hqdefault.jpg",
                                hasSquareArtwork = thumb?.contains("googleusercontent.com") == true,
                                isYouTubeMusicCatalog = true,
                                viewCount = plays,
                            ),
                        ),
                    ),
                )
                continue
            }
            val browse = nav.getObject("browseEndpoint")
            val browseId = browse.getString("browseId")?.trim()?.takeIf { it.isNotBlank() } ?: continue
            val pType = browse.getObject("browseEndpointContextSupportedConfigs")
                .getObject("browseEndpointContextMusicConfig")
                .getString("pageType", "")
            val target = when {
                pType == "MUSIC_PAGE_TYPE_ARTIST" || browseId.startsWith("UC") ->
                    BrowseTarget.ArtistTarget(ArtistRef(url = "$YTM_ORIGIN/channel/$browseId", name = title, thumb = thumb))
                pType == "MUSIC_PAGE_TYPE_ALBUM" || pType == "MUSIC_PAGE_TYPE_AUDIOBOOK" || browseId.startsWith("MPRE") || browseId.startsWith("OLAK") ->
                    BrowseTarget.AlbumTarget(AlbumRef(url = "$YTM_ORIGIN/browse/$browseId", title = title, subtitle = subtitle, thumb = thumb, isAlbum = true))
                pType == "MUSIC_PAGE_TYPE_PLAYLIST" || browseId.startsWith("VL") || browseId.startsWith("PL") || browseId.startsWith("RDCLAK") ->
                    BrowseTarget.PlaylistTarget(AlbumRef(url = "$YTM_ORIGIN/browse/$browseId", title = title, subtitle = subtitle, thumb = thumb, isAlbum = false))
                else -> continue
            }
            out.add(BrowseCard(title = title, subtitle = subtitle, thumb = thumb, round = target is BrowseTarget.ArtistTarget, target = target))
        }
        return out
    }

    private fun parseMoodListItemCards(arr: JsonArray?): List<BrowseCard> {
        if (arr == null || arr.isEmpty()) return emptyList()
        val out = mutableListOf<BrowseCard>()
        for (i in 0 until arr.size) {
            val r = arr.getObject(i)?.getObject("musicResponsiveListItemRenderer") ?: continue
            if (r.isEmpty()) continue
            val videoId = r.getObject("playlistItemData").getString("videoId")?.takeIf(::isValidVideoId)
                ?: flexRuns(r, 0)?.getObject(0)?.getObject("navigationEndpoint")?.getObject("watchEndpoint")?.getString("videoId")?.takeIf(::isValidVideoId)
                ?: r.getObject("navigationEndpoint").getObject("watchEndpoint").getString("videoId")?.takeIf(::isValidVideoId)
                ?: continue
            val title = runsText(flexRuns(r, 0)) ?: continue
            val subRuns = flexRuns(r, 1)
            val subtitle = runsText(subRuns).orEmpty()
            val (parsedArtist, plays, dur) = parseSimpleMeta(subRuns)
            val thumb = extractBestThumb(
                r.getObject("thumbnail").getObject("musicThumbnailRenderer").getObject("thumbnail").getArray("thumbnails"),
            ) ?: "https://i.ytimg.com/vi/$videoId/hqdefault.jpg"
            val song = Song(
                id = videoId,
                title = title,
                artist = parsedArtist.ifBlank { "YouTube Music" },
                durationSec = dur,
                thumb = thumb,
                hasSquareArtwork = thumb.contains("googleusercontent.com"),
                isYouTubeMusicCatalog = true,
                viewCount = plays,
            )
            out.add(
                BrowseCard(
                    title = title,
                    subtitle = subtitle.ifBlank { song.artist },
                    thumb = thumb,
                    round = false,
                    target = BrowseTarget.SongTarget(song),
                ),
            )
        }
        return out
    }

    private fun parseArtistSongRow(r: JsonObject?, fallbackArtist: String, artistId: String): Song? {
        if (r == null || r.isEmpty()) return null
        val videoId = r.getObject("playlistItemData").getString("videoId")?.takeIf(::isValidVideoId)
            ?: flexRuns(r, 0)?.getObject(0)?.getObject("navigationEndpoint")?.getObject("watchEndpoint")?.getString("videoId")?.takeIf(::isValidVideoId)
            ?: return null
        val title = runsText(flexRuns(r, 0)) ?: return null
        val subRuns = flexRuns(r, 1)
        val (parsedArtist, plays, dur) = parseSimpleMeta(subRuns)
        val thumb = extractBestThumb(
            r.getObject("thumbnail").getObject("musicThumbnailRenderer").getObject("thumbnail").getArray("thumbnails"),
        ) ?: "https://i.ytimg.com/vi/$videoId/hqdefault.jpg"
        return Song(
            id = videoId,
            title = title,
            artist = parsedArtist.ifBlank { fallbackArtist },
            durationSec = dur,
            thumb = thumb,
            artistUrl = "$YTM_ORIGIN/channel/$artistId",
            hasSquareArtwork = thumb.contains("googleusercontent.com"),
            isYouTubeMusicCatalog = true,
            viewCount = plays,
        )
    }

    private data class SimpleMeta(val artist: String, val plays: Long, val durationSec: Long)

    private fun parseSimpleMeta(runs: JsonArray?): SimpleMeta {
        if (runs == null || runs.isEmpty()) return SimpleMeta("", 0L, -1L)
        var artist = ""
        var plays = 0L
        var dur = -1L
        for (i in 0 until runs.size) {
            val t = runs.getObject(i)?.getString("text", "")?.trim().orEmpty()
            if (t.isEmpty() || t == "•" || t == "·") continue
            when {
                DURATION_REGEX.matches(t) -> {
                    val p = t.split(':').mapNotNull { it.toLongOrNull() }
                    if (p.size == 2) dur = p[0] * 60 + p[1]
                    else if (p.size == 3) dur = p[0] * 3600 + p[1] * 60 + p[2]
                }
                PLAY_COUNT_REGEX.containsMatchIn(t) -> {
                    val m = PLAY_COUNT_REGEX.find(t)
                    val n = m?.groupValues?.get(1)?.toDoubleOrNull() ?: 0.0
                    val mul = when (m?.groupValues?.get(2)?.uppercase(Locale.ROOT)) {
                        "K" -> 1_000.0
                        "M" -> 1_000_000.0
                        "B" -> 1_000_000_000.0
                        else -> 1.0
                    }
                    plays = maxOf(plays, (n * mul).toLong())
                }
                DATE_TEXT_REGEX.matches(t) -> Unit
                artist.isEmpty() && !t.all { it.isDigit() } && !t.equals("song", true) && !t.equals("video", true) -> {
                    artist = t
                }
            }
        }
        return SimpleMeta(artist, plays, dur)
    }

    private fun flexRuns(r: JsonObject, idx: Int): JsonArray? =
        r.getArray("flexColumns")
            ?.getObject(idx)
            ?.getObject("musicResponsiveListItemFlexColumnRenderer")
            ?.getObject("text")
            ?.getArray("runs")

    private fun runsText(runs: JsonArray?): String? {
        if (runs == null || runs.isEmpty()) return null
        val sb = StringBuilder()
        for (i in 0 until runs.size) {
            sb.append(runs.getObject(i)?.getString("text", "").orEmpty())
        }
        return sb.toString().trim().takeIf { it.isNotEmpty() }
    }

    private fun extractBestThumb(arr: JsonArray?, upscaleSquare: Boolean = true): String? {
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
        return if (upscaleSquare) {
            bestUrl?.replace(Regex("""=w\d+-h\d+[^/]*$"""), "=w544-h544-l90-rj")
                ?.replace(Regex("""=s\d+[^/]*$"""), "=s544")
        } else {
            bestUrl
        }
    }
}
