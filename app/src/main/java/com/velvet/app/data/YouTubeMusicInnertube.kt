package com.velvet.app.data

import com.grack.nanojson.JsonArray
import com.grack.nanojson.JsonObject
import com.grack.nanojson.JsonParser
import com.grack.nanojson.JsonWriter
import com.velvet.app.VelvetApp
import com.velvet.app.data.charts.ChartCountries
import com.velvet.app.data.charts.ChartParser
import com.velvet.app.diagnostics.DiagnosticsLogger
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.schabi.newpipe.extractor.services.youtube.YoutubeParsingHelper
import java.io.IOException
import java.util.Locale
import java.util.concurrent.TimeUnit
import okhttp3.OkHttpClient

/**
 * Lightweight native YouTube Music InnerTube (WEB_REMIX / ANDROID_VR) client working alongside
 * NewPipeExtractor to provide:
 * 1) Genuine YouTube Music Song Radio / Autoplay ("RDAMVM") & Related Browse recommendations
 *    using authoritative musicVideoType signals (MUSIC_VIDEO_TYPE_ATV accepted; OMV/UGC rejected).
 * 2) Direct YT Music Songs search fallback when NewPipe search fails or rate-limits.
 * 3) Tertiary audio stream player extraction fallback for resilient playback.
 */
object YouTubeMusicInnertube {

    private const val YTM_ORIGIN = "https://music.youtube.com"
    private const val YTM_NEXT_URL = "$YTM_ORIGIN/youtubei/v1/next?prettyPrint=false"
    private const val YTM_SEARCH_URL = "$YTM_ORIGIN/youtubei/v1/search?prettyPrint=false"
    private const val YTM_BROWSE_URL = "$YTM_ORIGIN/youtubei/v1/browse?prettyPrint=false"
    private const val YT_PLAYER_URL = "https://youtubei.googleapis.com/youtubei/v1/player?prettyPrint=false"
    private const val SONGS_SEARCH_PARAMS = "EgWKAQIIAWoKEAMQBBAJEAoQBQ%3D%3D"
    private const val WEB_REMIX_CLIENT_VERSION = "1.20241120.01.00"
    private const val RADIO_CACHE_TTL_MS = 12 * 60 * 1000L
    private const val SEARCH_CACHE_TTL_MS = 10 * 60 * 1000L
    private const val ALL_SEARCH_CACHE_TTL_MS = 8 * 60 * 1000L

    private data class CachedRadioPage(val page: NextRadioPage, val storedAtMs: Long)
    private data class CachedSongSearch(val songs: List<Song>, val storedAtMs: Long)
    private data class CachedAllSearch(val bundle: YtmSearchBundle, val storedAtMs: Long)

    private val radioPageCache = BoundedCache<String, CachedRadioPage>(80)
    private val searchSongsCache = BoundedCache<String, CachedSongSearch>(100)
    private val searchAllCache = BoundedCache<String, CachedAllSearch>(80)

    @JvmStatic
    fun clearSessionCaches() {
        radioPageCache.clear()
        searchSongsCache.clear()
        searchAllCache.clear()
        nextFetchStats.clear()
        com.velvet.app.search.YtmRsBrowse.clearCaches()
        DiagnosticsLogger.i("ALGO-DEBUG", "InnertubeCache cleared session radio/search/browse caches")
    }
    private const val WEB_REMIX_CLIENT_VERSION_FALLBACK = "1.20241120.01.00"
    private const val WEB_SESSION_TTL_MS = 24 * 60 * 60 * 1000L
    private const val SEARCH_COOLDOWN_MS = 30_000L
    private const val CLIENT_COOLDOWN_MS = 60_000L
    private const val WEB_REMIX_CLIENT_ID = "67"
    private const val ANDROID_VR_CLIENT_ID = "28"
    private const val ANDROID_VR_CLIENT_VERSION = "1.60.19"
    private const val ANDROID_VR_USER_AGENT =
        "com.google.android.apps.youtube.vr.oculus/1.60.19 (Linux; U; Android 12L; eureka-user Build/SQ3A.220605.009.A1) gzip"

    private data class WebSession(
        val apiKey: String?,
        val clientVersion: String,
        val visitorData: String?,
        val cookies: Map<String, String>,
        val fetchedAtMs: Long = System.currentTimeMillis(),
    )

    @Volatile
    private var cachedWebSession: WebSession? = null

    @Volatile
    private var capturedVisitorData: String? = null

    private val webSessionLock = Any()
    private val searchCooldownUntilMs = java.util.concurrent.atomic.AtomicLong(0L)
    private val clientCooldownUntilMs = java.util.concurrent.ConcurrentHashMap<String, Long>()
    private val inFlightSearches = java.util.concurrent.ConcurrentHashMap<String, java.util.concurrent.CompletableFuture<YtmSearchBundle>>()

    private fun isClientCoolingDown(clientId: String): Boolean =
        (clientCooldownUntilMs[clientId] ?: 0L) > System.currentTimeMillis()

    private fun markClientCooldown(clientId: String) {
        clientCooldownUntilMs[clientId] = System.currentTimeMillis() + CLIENT_COOLDOWN_MS
    }

    private fun getOrBootstrapWebSession(forceRefresh: Boolean = false): WebSession? {
        val now = System.currentTimeMillis()
        val existing = cachedWebSession
        if (!forceRefresh && existing != null && (now - existing.fetchedAtMs) in 0L..WEB_SESSION_TTL_MS) {
            return existing
        }
        synchronized(webSessionLock) {
            val recheck = cachedWebSession
            if (!forceRefresh && recheck != null && (System.currentTimeMillis() - recheck.fetchedAtMs) in 0L..WEB_SESSION_TTL_MS) {
                return recheck
            }
            val client = fastHttpClient() ?: return recheck
            val req = Request.Builder()
                .url("$YTM_ORIGIN/")
                .header("User-Agent", YtDownloader.USER_AGENT)
                .header("Accept-Language", AppDisplayLocale.hl())
                .header("Cookie", "CONSENT=YES+cb; SOCS=CAI")
                .get()
                .build()
            val fetched = runCatching {
                client.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) return@use null
                    val html = resp.body.string()
                    val apiKey = Regex(""""INNERTUBE_API_KEY":"([^"]+)"""")
                        .find(html)?.groupValues?.get(1)?.takeIf { it.isNotBlank() }
                    val clientVersion = Regex(""""INNERTUBE_CLIENT_VERSION":"([^"]+)"""")
                        .find(html)?.groupValues?.get(1)?.takeIf { it.isNotBlank() }
                        ?: WEB_REMIX_CLIENT_VERSION_FALLBACK
                    val visitor = Regex(""""VISITOR_DATA":"([^"]+)"""")
                        .find(html)?.groupValues?.get(1)?.takeIf { it.isNotBlank() }
                    val cookies = resp.headers("Set-Cookie")
                        .mapNotNull { it.substringBefore(';').split('=', limit = 2).takeIf { p -> p.size == 2 } }
                        .associate { it[0].trim() to it[1].trim() }
                    if (visitor != null) {
                        capturedVisitorData = visitor
                        DiagnosticsLogger.i("Innertube", "visitorData captured (${visitor.take(8)}…)")
                    }
                    DiagnosticsLogger.i("Innertube", "webSession bootstrapped ver=$clientVersion key=${apiKey != null} cookies=${cookies.size}")
                    WebSession(
                        apiKey = apiKey,
                        clientVersion = clientVersion,
                        visitorData = visitor ?: capturedVisitorData,
                        cookies = cookies,
                    )
                }
            }.getOrNull()
            if (fetched != null) {
                cachedWebSession = fetched
                return fetched
            }
            return recheck
        }
    }

    private fun buildCookieHeader(session: WebSession?): String = buildString {
        session?.cookies?.forEach { (k, v) ->
            if (k.isNotBlank() && v.isNotBlank()) append("$k=$v; ")
        }
        append("CONSENT=YES+cb; SOCS=CAI")
    }

    private val JSON_MEDIA = "application/json; charset=utf-8".toMediaType()
    private val REJECTED_VIDEO_TYPES = setOf(
        "MUSIC_VIDEO_TYPE_OMV",
        "MUSIC_VIDEO_TYPE_UGC",
        "MUSIC_VIDEO_TYPE_PODCAST_EPISODE",
        "MUSIC_VIDEO_TYPE_PRIVATE_VIDEO",
    )

    internal data class FallbackAudioCandidate(
        val url: String,
        val kbps: Int,
        val opus: Boolean,
        val m4a: Boolean,
        val itag: Int,
        val drc: Boolean,
        val headers: Map<String, String>,
    )

    private fun webRemixContext(
        glOverride: String? = null,
        hlOverride: String? = null,
        clientVersion: String = cachedWebSession?.clientVersion ?: WEB_REMIX_CLIENT_VERSION_FALLBACK,
    ): JsonObject {
        val hl = hlOverride?.takeIf { it.isNotBlank() } ?: AppDisplayLocale.hl()
        val gl = glOverride?.takeIf { it.isNotBlank() } ?: AppDisplayLocale.gl()
        val visitor = capturedVisitorData ?: cachedWebSession?.visitorData
        return JsonObject().apply {
            put(
                "client",
                JsonObject().apply {
                    put("clientName", "WEB_REMIX")
                    put("clientVersion", clientVersion)
                    put("hl", hl)
                    put("gl", gl)
                    put("platform", "DESKTOP")
                    if (!visitor.isNullOrBlank()) put("visitorData", visitor)
                },
            )
            put(
                "user",
                JsonObject().apply {
                    put("lockedSafetyMode", false)
                },
            )
        }
    }

    private fun androidVrContext(): JsonObject {
        val hl = AppDisplayLocale.hl()
        val gl = AppDisplayLocale.gl()
        return JsonObject().apply {
            put(
                "client",
                JsonObject().apply {
                    put("clientName", "ANDROID_VR")
                    put("clientVersion", ANDROID_VR_CLIENT_VERSION)
                    put("hl", hl)
                    put("gl", gl)
                    put("deviceMake", "Oculus")
                    put("deviceModel", "Quest 3")
                    put("androidSdkVersion", 32)
                    put("osName", "Android")
                    put("osVersion", "12L")
                },
            )
        }
    }

    @Volatile
    private var cachedFastHttp: OkHttpClient? = null

    @Volatile
    private var cachedFastBase: OkHttpClient? = null

    @Volatile
    var lastSearchHttpCode: Int = 0
        private set

    @Volatile
    var lastSearchError: String? = null
        private set

    private fun fastHttpClient(): OkHttpClient? {
        val base = runCatching { VelvetApp.http }.getOrNull() ?: return null
        val cached = cachedFastHttp
        if (cached != null && cachedFastBase === base) return cached
        val dedicatedDispatcher = okhttp3.Dispatcher().apply {
            maxRequests = 16
            maxRequestsPerHost = 10
        }
        val built = base.newBuilder()
            .dispatcher(dedicatedDispatcher)
            .connectTimeout(5000, TimeUnit.MILLISECONDS)
            // Search response ~200 KB; 15s avoids premature timeouts on mobile data
            .readTimeout(15000, TimeUnit.MILLISECONDS)
            .writeTimeout(5000, TimeUnit.MILLISECONDS)
            .build()
        cachedFastBase = base
        cachedFastHttp = built
        return built
    }

    internal sealed interface HttpOutcome {
        data class Ok(val body: JsonObject) : HttpOutcome
        data class HttpError(val code: Int, val bodyHead: String?) : HttpOutcome
        data class TransportError(val cause: Throwable) : HttpOutcome
    }

    /** Shared WEB_REMIX caller used by [com.velvet.app.search.YtmRsSearch] (ytm-rs port). */
    internal fun callWebRemixJson(
        endpoint: String,
        bodyBuilder: JsonObject.() -> Unit,
        glOverride: String? = null,
        hlOverride: String? = null,
        recordSearchStatus: Boolean = false,
    ): JsonObject? {
        val url = "$YTM_ORIGIN/youtubei/v1/$endpoint?prettyPrint=false"
        val payload = JsonObject().apply {
            put("context", webRemixContext(glOverride = glOverride, hlOverride = hlOverride))
            bodyBuilder()
        }
        return postJson(url, payload, recordSearchStatus = recordSearchStatus)
    }

    private fun postJson(
        url: String,
        payload: JsonObject,
        userAgent: String = YtDownloader.USER_AGENT,
        clientId: String = WEB_REMIX_CLIENT_ID,
        clientVersion: String = cachedWebSession?.clientVersion ?: WEB_REMIX_CLIENT_VERSION_FALLBACK,
        recordSearchStatus: Boolean = false,
    ): JsonObject? {
        val outcome = postJsonOutcome(url, payload, userAgent, clientId, clientVersion, recordSearchStatus)
        return (outcome as? HttpOutcome.Ok)?.body
    }

    private fun postJsonOutcome(
        url: String,
        payload: JsonObject,
        userAgent: String = YtDownloader.USER_AGENT,
        clientId: String = WEB_REMIX_CLIENT_ID,
        clientVersion: String = cachedWebSession?.clientVersion ?: WEB_REMIX_CLIENT_VERSION_FALLBACK,
        recordSearchStatus: Boolean = false,
    ): HttpOutcome {
        val client = fastHttpClient() ?: return HttpOutcome.TransportError(IllegalStateException("no http client"))
        val isSearch = url.contains("/search")
        val session = if (clientId == WEB_REMIX_CLIENT_ID) getOrBootstrapWebSession() else cachedWebSession
        val effectiveUrl = if (clientId == WEB_REMIX_CLIENT_ID && !session?.apiKey.isNullOrBlank() && !url.contains("key=")) {
            val sep = if (url.contains('?')) '&' else '?'
            "$url${sep}key=${session!!.apiKey}"
        } else {
            url
        }
        val effectiveVersion = if (clientId == WEB_REMIX_CLIENT_ID) {
            session?.clientVersion ?: clientVersion
        } else {
            clientVersion
        }
        val clientHl = payload.getObject("context")
            ?.getObject("client")
            ?.getString("hl")
            ?.takeIf { it.isNotBlank() }
        val visitor = capturedVisitorData ?: session?.visitorData
        val bodyText = JsonWriter.string().`object`(payload).done()
        val reqBuilder = Request.Builder()
            .url(effectiveUrl)
            .post(bodyText.toRequestBody(JSON_MEDIA))
            .header("User-Agent", userAgent)
            .header("Origin", YTM_ORIGIN)
            .header("Referer", "$YTM_ORIGIN/")
            .header("X-YouTube-Client-Name", clientId)
            .header("X-YouTube-Client-Version", effectiveVersion)
            .header("Accept-Language", clientHl ?: Locale.getDefault().toLanguageTag())
            .header("Cookie", buildCookieHeader(session))
        if (!visitor.isNullOrBlank()) {
            reqBuilder.header("X-Goog-Visitor-Id", visitor)
        }
        val req = reqBuilder.build()

        var attempt = 0
        while (true) {
            attempt++
            val result = try {
                client.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) {
                        val head = runCatching { resp.body.string().take(200) }.getOrNull()
                        if (isSearch && recordSearchStatus) {
                            lastSearchHttpCode = resp.code
                            lastSearchError = "HTTP ${resp.code}"
                        }
                        if (isSearch && (resp.code == 403 || resp.code == 429)) {
                            searchCooldownUntilMs.set(System.currentTimeMillis() + SEARCH_COOLDOWN_MS)
                            markClientCooldown(clientId)
                            if (clientId == WEB_REMIX_CLIENT_ID && resp.code == 403) {
                                cachedWebSession = null
                            }
                        }
                        DiagnosticsLogger.w("Innertube", "HTTP ${resp.code} client=$clientId for ${url.substringBefore('?')}")
                        HttpOutcome.HttpError(resp.code, head)
                    } else {
                        val raw = resp.body.string().takeIf { it.isNotBlank() }
                        if (raw == null) {
                            HttpOutcome.HttpError(resp.code, null)
                        } else {
                            val root = JsonParser.`object`().from(raw)
                            root.getObject("responseContext")
                                ?.getString("visitorData")
                                ?.takeIf { it.isNotBlank() }
                                ?.let { newVisitor ->
                                    if (newVisitor != capturedVisitorData) {
                                        capturedVisitorData = newVisitor
                                        DiagnosticsLogger.i("Innertube", "visitorData captured (${newVisitor.take(8)}…)")
                                    }
                                }
                            if (isSearch && recordSearchStatus) {
                                lastSearchHttpCode = resp.code
                                lastSearchError = null
                            }
                            HttpOutcome.Ok(root)
                        }
                    }
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (err: Throwable) {
                val retryable = err is java.net.SocketTimeoutException || err is java.io.InterruptedIOException
                if (retryable && attempt < 2) {
                    DiagnosticsLogger.i("Innertube", "timeout, retry $attempt for ${url.substringBefore('?')}")
                    runCatching { Thread.sleep(300L) }
                    continue
                }
                if (isSearch && recordSearchStatus) {
                    lastSearchHttpCode = -1
                    lastSearchError = "${err.javaClass.simpleName}: ${err.message ?: "error"}"
                }
                DiagnosticsLogger.w("Innertube", "postJson failed client=$clientId for ${url.substringBefore('?')}: ${err.javaClass.simpleName}: ${err.message}")
                HttpOutcome.TransportError(err)
            }
            return result
        }
    }

    data class NextRadioPage(
        val songs: List<Song>,
        val continuationToken: String? = null,
        val relatedBrowseId: String? = null,
        val automixPlaylistId: String? = null,
        val automixVideoId: String? = null,
    )

    data class NextRadioFetchStats(
        val videoId: String,
        val pagesFetched: Int,
        val hasNext: Boolean,
        val lastParsedCount: Int,
        val updatedAtMs: Long = System.currentTimeMillis(),
    )

    private val nextFetchStats = BoundedCache<String, NextRadioFetchStats>(80)
    private val radioPagers = BoundedCache<String, YtRadioPager>(64)

    fun peekNextStats(videoId: String): NextRadioFetchStats? = nextFetchStats[videoId]

    fun clearNextStatsForTest() {
        nextFetchStats.clear()
    }

    /**
     * Fetches YouTube Music's genuine Up-Next Song Radio ("RDAMVM<videoId>") with continuation
     * paging (C4) and Related browse fallback, strictly accepting studio audio tracks only.
     */
    fun fetchNextRadio(videoId: String): List<Song> = fetchNextRadioPage(videoId).songs

    @JvmOverloads
    fun fetchNextRadioPage(
        videoId: String,
        continuationToken: String? = null,
        relaxed: Boolean = false,
    ): NextRadioPage {
        if (!isValidVideoId(videoId)) return NextRadioPage(emptyList())
        val cacheKey = "$videoId|${continuationToken.orEmpty()}|$relaxed"
        val nowMs = System.currentTimeMillis()
        radioPageCache[cacheKey]?.let { entry ->
            if ((nowMs - entry.storedAtMs) in 0L..RADIO_CACHE_TTL_MS && entry.page.songs.isNotEmpty()) {
                DiagnosticsLogger.i(
                    "ALGO-DEBUG",
                    "InnertubeCache HIT radio videoId=$videoId cont=${!continuationToken.isNullOrBlank()} songs=${entry.page.songs.size}",
                )
                return entry.page
            }
        }
        if (!continuationToken.isNullOrBlank()) {
            val pagerKey = "$videoId|$relaxed"
            val pager = radioPagers[pagerKey]
            val contBody = pager?.continuationBody(webRemixContext(), overrideToken = continuationToken)
                ?: JsonObject().apply {
                    put("context", webRemixContext())
                    put("continuation", continuationToken)
                    put("isAudioOnly", true)
                }
            val contRoot = postJson(YTM_NEXT_URL, contBody) ?: return NextRadioPage(emptyList())
            pager?.onResponse(contRoot)
            val page = parseContinuationRadioPageJson(contRoot, excludeVideoId = videoId, relaxed = relaxed)
            val prevPages = nextFetchStats[videoId]?.pagesFetched ?: 1
            nextFetchStats[videoId] = NextRadioFetchStats(
                videoId = videoId,
                pagesFetched = prevPages + 1,
                hasNext = !page.continuationToken.isNullOrBlank(),
                lastParsedCount = page.songs.size,
            )
            if (page.songs.isNotEmpty()) {
                radioPageCache[cacheKey] = CachedRadioPage(page, System.currentTimeMillis())
            }
            com.velvet.app.diagnostics.DiagnosticsLogger.i(
                "InnertubeNext",
                "Continuation rootKeys=${contRoot.keys.joinToString(",")} songs=${page.songs.size} hasNext=${!page.continuationToken.isNullOrBlank()} setId=${pager?.playlistSetVideoId.orEmpty()}",
            )
            return page
        }

        val pagerKey = "$videoId|$relaxed"
        val pager = YtRadioPager(videoId)
        val firstRoot = postJson(YTM_NEXT_URL, pager.firstBody(webRemixContext()))
            ?: return NextRadioPage(emptyList())
        pager.onResponse(firstRoot)
        val firstPage = parseNextRadioPageJson(firstRoot, excludeVideoId = videoId, relaxed = relaxed)

        val resolvedRadioPage = if (pager.playlistId != null) {
            val resolvedRoot = postJson(YTM_NEXT_URL, pager.resolvedBody(webRemixContext()))
            if (resolvedRoot != null) {
                pager.onResponse(resolvedRoot)
                val secondPage = parseNextRadioPageJson(resolvedRoot, excludeVideoId = videoId, relaxed = relaxed)
                firstPage.copy(
                    songs = (firstPage.songs + secondPage.songs).distinctBy { it.id },
                    continuationToken = secondPage.continuationToken ?: pager.continuation ?: firstPage.continuationToken,
                    relatedBrowseId = secondPage.relatedBrowseId ?: firstPage.relatedBrowseId,
                )
            } else {
                firstPage
            }
        } else if (firstPage.songs.size < 8) {
            val fallbackRoot = postJson(YTM_NEXT_URL, pager.fallbackBody(webRemixContext()))
            if (fallbackRoot != null) {
                pager.onResponse(fallbackRoot)
                val fallbackPage = parseNextRadioPageJson(fallbackRoot, excludeVideoId = videoId, relaxed = relaxed)
                firstPage.copy(
                    songs = (firstPage.songs + fallbackPage.songs).distinctBy { it.id },
                    continuationToken = fallbackPage.continuationToken ?: pager.continuation ?: firstPage.continuationToken,
                    relatedBrowseId = fallbackPage.relatedBrowseId ?: firstPage.relatedBrowseId,
                )
            } else {
                firstPage
            }
        } else {
            firstPage
        }
        radioPagers[pagerKey] = pager

        nextFetchStats[videoId] = NextRadioFetchStats(
            videoId = videoId,
            pagesFetched = 1,
            hasNext = !resolvedRadioPage.continuationToken.isNullOrBlank(),
            lastParsedCount = resolvedRadioPage.songs.size,
        )
        com.velvet.app.diagnostics.DiagnosticsLogger.i(
            "InnertubeNext",
            "Initial playlistId=${pager.playlistId.orEmpty()} setId=${pager.playlistSetVideoId.orEmpty()} songs=${resolvedRadioPage.songs.size} hasNext=${!resolvedRadioPage.continuationToken.isNullOrBlank()}",
        )

        val resolvedPage = if (resolvedRadioPage.songs.size >= 8 || resolvedRadioPage.relatedBrowseId.isNullOrBlank()) {
            resolvedRadioPage
        } else {
            // Pull "Related" tab shelf if RDAMVM/automix panel was short
            val browseBody = JsonObject().apply {
                put("context", webRemixContext())
                put("browseId", resolvedRadioPage.relatedBrowseId)
            }
            val browseRoot = postJson(YTM_BROWSE_URL, browseBody)
            val relatedSongs = if (browseRoot != null) {
                parseSearchOrBrowseSongsJson(browseRoot, relaxed).filter { it.id != videoId }
            } else emptyList()
            resolvedRadioPage.copy(songs = (resolvedRadioPage.songs + relatedSongs).distinctBy { it.id })
        }
        if (resolvedPage.songs.isNotEmpty()) {
            radioPageCache[cacheKey] = CachedRadioPage(resolvedPage, System.currentTimeMillis())
        }
        return resolvedPage
    }

    /** Search-mode related songs: no purity/cover/type gate, so the full live shelf can be shown. */
    fun fetchRelatedLoose(videoId: String, limit: Int = 30): List<Song> =
        fetchNextRadioPage(videoId, relaxed = true).songs.distinctBy { it.id }.take(limit)

    /**
     * Clones YouTube Music's own Up-Next Song Radio ("RDAMVM<videoId>") directly as-is,
     * paging up to 2 continuation pages. For YouTube video variants where RDAMVM returns < 10
     * songs, resolves the canonical YTM track via YTM search (using [seedTitle]/[seedArtist])
     * and clones its YTM radio so the queue never stalls at 0 or 2–4 tracks.
     */
    @JvmOverloads
    fun fetchDirectAutoplayClone(
        videoId: String,
        minCount: Int = 20,
        seedTitle: String? = null,
        seedArtist: String? = null,
    ): List<Song> {
        if (!isValidVideoId(videoId)) return emptyList()
        val collected = ArrayList<Song>(28)
        val seenIds = HashSet<String>()
        seenIds.add(videoId)

        fun collectFromSeed(targetId: String) {
            val first = fetchNextRadioPage(targetId, relaxed = true)
            for (s in first.songs) {
                if (seenIds.add(s.id)) collected.add(s)
            }
            var token = first.continuationToken
            var pages = 0
            while (collected.size < minCount && !token.isNullOrBlank() && pages < 2) {
                val next = fetchNextRadioPage(targetId, continuationToken = token, relaxed = true)
                var added = 0
                for (s in next.songs) {
                    if (seenIds.add(s.id)) {
                        collected.add(s)
                        added++
                    }
                }
                if (added == 0) break
                token = next.continuationToken
                pages++
            }
        }

        collectFromSeed(videoId)

        // Video-variant fallback: find the matching YouTube Music track and clone its YTM Radio
        if (collected.size < 10 && !seedTitle.isNullOrBlank()) {
            val query = buildString {
                append(seedTitle.trim())
                if (!seedArtist.isNullOrBlank()) {
                    append(' ')
                    append(seedArtist.trim())
                }
            }
            val ytmMatches = runCatching { searchSongs(query, limit = 3) }.getOrDefault(emptyList())
            val altSeed = ytmMatches.firstOrNull { it.id != videoId && isValidVideoId(it.id) }
            if (altSeed != null) {
                collectFromSeed(altSeed.id)
            }
        }
        return collected
    }

    /**
     * Fetches "Similar artists" channel IDs (`UC...`) from the track's Related browse tab (R6).
     * Adapted from ViMusic's `RelatedPage` (GPL-3).
     */
    fun fetchSimilarArtistsForSong(videoId: String, limit: Int = 12): List<String> {
        if (!isValidVideoId(videoId)) return emptyList()
        val page = fetchNextRadioPage(videoId, relaxed = true)
        val browseId = page.relatedBrowseId ?: return emptyList()
        val browseBody = JsonObject().apply {
            put("context", webRemixContext())
            put("browseId", browseId)
        }
        val browseRoot = postJson(YTM_BROWSE_URL, browseBody) ?: return emptyList()
        return browseRoot.readSimilarArtists(limit)
    }

    fun clearAllSearchCaches() {
        searchAllCache.clear()
        searchSongsCache.clear()
    }

    /**
     * Direct YT Music Songs search with explicit gl/hl localization support.
     */
    @JvmOverloads
    fun searchSongs(
        query: String,
        limit: Int = 20,
        glOverride: String? = null,
        hlOverride: String? = null,
        relaxed: Boolean = false,
    ): List<Song> {
        if (query.isBlank()) return emptyList()
        val cacheKey = "${query.trim().lowercase(Locale.ROOT)}|$limit|${glOverride.orEmpty()}|${hlOverride.orEmpty()}|$relaxed"
        val nowMs = System.currentTimeMillis()
        searchSongsCache[cacheKey]?.let { cached ->
            if ((nowMs - cached.storedAtMs) in 0L..SEARCH_CACHE_TTL_MS && cached.songs.isNotEmpty()) {
                DiagnosticsLogger.i("ALGO-DEBUG", "InnertubeCache HIT searchSongs query='${query.take(36)}' count=${cached.songs.size}")
                return cached.songs
            }
        }
        val root = searchRoot(query, SONGS_SEARCH_PARAMS, glOverride, hlOverride) ?: return emptyList()
        val parsed = parseSearchOrBrowseSongsJson(root, relaxed).take(limit)
        if (parsed.isNotEmpty()) {
            searchSongsCache[cacheKey] = CachedSongSearch(parsed, System.currentTimeMillis())
        }
        return parsed
    }

    /** Search-mode helper: keeps videos, remixes and unknown uploaders so they can be ranked, not hidden. */
    fun searchSongsLoose(
        query: String,
        limit: Int = 40,
        glOverride: String? = null,
        hlOverride: String? = null,
    ): List<Song> = searchSongs(query, limit, glOverride, hlOverride, relaxed = true)

    /**
     * Direct YT Music Artist search with explicit gl/hl localization support.
     */
    @JvmOverloads
    fun searchArtists(
        query: String,
        limit: Int = 20,
        glOverride: String? = null,
        hlOverride: String? = null,
        relaxed: Boolean = false,
    ): List<ArtistRef> {
        if (query.isBlank()) return emptyList()
        val root = searchRoot(query, null, glOverride, hlOverride) ?: return emptyList()
        return parseArtistsSearchJson(root, relaxed)
            .sortedByDescending { artistMatchScore(query, it.name) }
            .take(limit)
    }

    internal fun searchRoot(
        query: String,
        params: String? = null,
        glOverride: String? = null,
        hlOverride: String? = null,
        recordSearchStatus: Boolean = true,
    ): JsonObject? {
        if (query.isBlank()) return null
        if (System.currentTimeMillis() < searchCooldownUntilMs.get()) {
            DiagnosticsLogger.i("Innertube", "search cooling down")
            return null
        }

        // 1) WEB_REMIX with bootstrapped browser session
        if (!isClientCoolingDown(WEB_REMIX_CLIENT_ID)) {
            val session = getOrBootstrapWebSession()
            val body = JsonObject().apply {
                put(
                    "context",
                    webRemixContext(
                        glOverride = glOverride,
                        hlOverride = hlOverride,
                        clientVersion = session?.clientVersion ?: WEB_REMIX_CLIENT_VERSION_FALLBACK,
                    ),
                )
                put("query", query)
                if (!params.isNullOrBlank()) put("params", params)
            }
            val outcome = postJsonOutcome(
                url = YTM_SEARCH_URL,
                payload = body,
                userAgent = YtDownloader.USER_AGENT,
                clientId = WEB_REMIX_CLIENT_ID,
                clientVersion = session?.clientVersion ?: WEB_REMIX_CLIENT_VERSION_FALLBACK,
                recordSearchStatus = recordSearchStatus,
            )
            if (outcome is HttpOutcome.Ok) return outcome.body
        }

        // 2) Single rotation to ANDROID_VR (separate quota bucket, never 3x3 retry storm)
        if (!isClientCoolingDown(ANDROID_VR_CLIENT_ID)) {
            DiagnosticsLogger.w("Innertube", "WEB_REMIX blocked — retry via ANDROID_VR")
            val vrBody = JsonObject().apply {
                put("context", androidVrContext())
                put("query", query)
                if (!params.isNullOrBlank()) put("params", params)
            }
            val vrOutcome = postJsonOutcome(
                url = YTM_SEARCH_URL,
                payload = vrBody,
                userAgent = ANDROID_VR_USER_AGENT,
                clientId = ANDROID_VR_CLIENT_ID,
                clientVersion = ANDROID_VR_CLIENT_VERSION,
                recordSearchStatus = recordSearchStatus,
            )
            if (vrOutcome is HttpOutcome.Ok) return vrOutcome.body
        }

        return null
    }

    /** One live, unfiltered YouTube Music search page for the unified Search surface (session-cached + stale fallback + single-flight). */
    fun searchAllLoose(
        query: String,
        limit: Int = 40,
        glOverride: String? = null,
        hlOverride: String? = null,
        recordSearchStatus: Boolean = true,
    ): YtmSearchBundle {
        if (query.isBlank()) return YtmSearchBundle()
        val cacheKey = "${query.trim().lowercase(Locale.ROOT)}|$limit|${glOverride.orEmpty()}|${hlOverride.orEmpty()}"
        val nowMs = System.currentTimeMillis()
        var staleFallback: YtmSearchBundle? = null
        searchAllCache[cacheKey]?.let { cached ->
            val b = cached.bundle
            val hasData = b.songs.isNotEmpty() || b.artists.isNotEmpty() || b.collections.isNotEmpty()
            if ((nowMs - cached.storedAtMs) in 0L..ALL_SEARCH_CACHE_TTL_MS && hasData) {
                DiagnosticsLogger.i("ALGO-DEBUG", "InnertubeCache HIT searchAllLoose query='${query.take(36)}' songs=${b.songs.size}")
                return b
            }
            if (hasData) staleFallback = b
        }

        // Single-flight deduplication for identical query+params+locale
        val mine = java.util.concurrent.CompletableFuture<YtmSearchBundle>()
        val existing = inFlightSearches.putIfAbsent(cacheKey, mine)
        if (existing != null) {
            return runCatching { existing.get(16_000L, TimeUnit.MILLISECONDS) }
                .getOrDefault(staleFallback ?: YtmSearchBundle())
        }

        return try {
            val root = searchRoot(query, null, glOverride, hlOverride, recordSearchStatus = recordSearchStatus)
            if (root == null) {
                val fallback = staleFallback
                val result = if (fallback != null) {
                    DiagnosticsLogger.i("Innertube", "serving stale cache for '${query.take(24)}'")
                    fallback
                } else {
                    YtmSearchBundle()
                }
                mine.complete(result)
                result
            } else {
                val bundle = parseSearchBundle(root)
                val trimmed = bundle.copy(
                    songs = bundle.songs.take(limit),
                    artists = bundle.artists.take(limit),
                    collections = bundle.collections.take(limit),
                )
                val hasData = trimmed.songs.isNotEmpty() || trimmed.artists.isNotEmpty() || trimmed.collections.isNotEmpty()
                val result = if (hasData) {
                    searchAllCache[cacheKey] = CachedAllSearch(trimmed, System.currentTimeMillis())
                    trimmed
                } else if (staleFallback != null) {
                    DiagnosticsLogger.i("Innertube", "serving stale cache for '${query.take(24)}'")
                    staleFallback!!
                } else {
                    trimmed
                }
                mine.complete(result)
                result
            }
        } catch (e: kotlinx.coroutines.CancellationException) {
            mine.cancel(false)
            throw e
        } catch (t: Throwable) {
            val result = staleFallback ?: YtmSearchBundle()
            mine.complete(result)
            result
        } finally {
            inFlightSearches.remove(cacheKey, mine)
        }
    }

    /** Follows a YouTube Music continuation token without starting a new query. */
    fun searchAllLooseContinuation(
        token: String,
        limit: Int = 40,
        glOverride: String? = null,
        hlOverride: String? = null,
    ): YtmSearchBundle {
        if (token.isBlank()) return YtmSearchBundle()
        val body = JsonObject().apply {
            put("context", webRemixContext(glOverride = glOverride, hlOverride = hlOverride))
            put("continuation", token)
        }
        val root = postJson(YTM_SEARCH_URL, body) ?: return YtmSearchBundle()
        val bundle = parseSearchBundle(root)
        return bundle.copy(
            songs = bundle.songs.take(limit),
            artists = bundle.artists.take(limit),
            collections = bundle.collections.take(limit),
        )
    }

    /**
     * Fetches genuine live YouTube Music Trending / Top Charts (`FEmusic_charts` + `FEmusic_explore`
     * + top regional/global chart `VL` playlists), strictly returning verified studio tracks only.
     */
    fun fetchTrendingCharts(
        preferredLanguages: List<String> = emptyList(),
        limit: Int = 30,
    ): List<Song> {
        val state = LanguageLocaleConfig.fromSelectedLanguages(preferredLanguages)
        val gl = state.gl
        val hl = state.hl
        val ctx = webRemixContext(glOverride = gl, hlOverride = hl)

        val chartsRoot = postJson(
            YTM_BROWSE_URL,
            JsonObject().apply {
                put("context", ctx)
                put("browseId", "FEmusic_charts")
            },
        )
        val collected = mutableListOf<Song>()
        if (chartsRoot != null) {
            collected += parseSearchOrBrowseSongsJson(chartsRoot)
            if (collected.size < limit) {
                val playlistIds = extractChartPlaylistBrowseIds(chartsRoot, preferredLanguages)
                for (browseId in playlistIds.take(2)) {
                    if (collected.size >= limit + 10) break
                    collected += browsePlaylistSongs(browseId, glOverride = gl, limit = limit)
                }
            }
        }

        if (collected.size < limit) {
            val exploreRoot = postJson(
                YTM_BROWSE_URL,
                JsonObject().apply {
                    put("context", ctx)
                    put("browseId", "FEmusic_explore")
                },
            )
            if (exploreRoot != null) {
                collected += parseSearchOrBrowseSongsJson(exploreRoot)
                if (collected.size < limit) {
                    val exploreIds = extractChartPlaylistBrowseIds(exploreRoot, preferredLanguages)
                    exploreIds.firstOrNull()?.let { browseId ->
                        collected += browsePlaylistSongs(browseId, glOverride = gl, limit = limit)
                    }
                }
            }
        }

        return collected.distinctBy { it.id }.take(limit)
    }

    /**
     * Loads the real regional "Trending 20" playlist and returns its raw browse JSON. Parsing is
     * done by [ChartParser]; this keeps the pure parser separate from the network client.
     */
    fun fetchChartPlaylistRaw(country: String): String? {
        val gl = ChartCountries.normalize(country)
        val charts = postJson(
            YTM_BROWSE_URL,
            JsonObject().apply {
                put("context", webRemixContext(glOverride = gl, hlOverride = "en"))
                put("browseId", "FEmusic_charts")
            },
        ) ?: return null
        val chartRaw = JsonWriter.string().`object`(charts).done()
        val playlistId = ChartParser.chartPlaylistId(chartRaw) ?: return null
        val playlist = postJson(
            YTM_BROWSE_URL,
            JsonObject().apply {
                put("context", webRemixContext(glOverride = gl, hlOverride = "en"))
                put("browseId", playlistId)
            },
        ) ?: return null
        return JsonWriter.string().`object`(playlist).done()
    }

    fun browsePlaylistSongs(
        browseId: String,
        glOverride: String? = null,
        hlOverride: String? = null,
        limit: Int = 30,
    ): List<Song> {
        if (browseId.isBlank()) return emptyList()
        val normalizedId = when {
            browseId.startsWith("VL") || browseId.startsWith("FE") || browseId.startsWith("MP") -> browseId
            else -> "VL$browseId"
        }
        val body = JsonObject().apply {
            put("context", webRemixContext(glOverride = glOverride, hlOverride = hlOverride))
            put("browseId", normalizedId)
        }
        val root = postJson(YTM_BROWSE_URL, body) ?: return emptyList()
        return parseSearchOrBrowseSongsJson(root).take(limit)
    }

    /**
     * Extracts a YouTube / YouTube Music playlist or album browseId from a URL or raw ID and fetches
     * track-level metadata (including per-track square artwork when present in InnerTube browse).
     * For MPREb/OLAK album pages that omit tracks in the top-level browse payload, follows any
     * embedded `watchPlaylistEndpoint.playlistId` (Vivi Music pattern).
     */
    fun browseCollectionTracks(
        urlOrBrowseId: String,
        glOverride: String? = null,
        hlOverride: String? = null,
        limit: Int = 100,
    ): List<Song> {
        val browseId = extractBrowseId(urlOrBrowseId) ?: return emptyList()
        val normalizedId = when {
            browseId.startsWith("VL") || browseId.startsWith("FE") || browseId.startsWith("MP") -> browseId
            else -> "VL$browseId"
        }
        val body = JsonObject().apply {
            put("context", webRemixContext(glOverride = glOverride, hlOverride = hlOverride))
            put("browseId", normalizedId)
        }
        val root = postJson(YTM_BROWSE_URL, body) ?: return emptyList()
        val directSongs = parseSearchOrBrowseSongsJson(root, relaxed = true).take(limit)
        if (directSongs.isNotEmpty()) return directSongs

        // Some YouTube Music albums expose only a play-button playlistId (OLAK5uy_...) in their header
        val embeddedPlaylistId = extractEmbeddedPlaylistId(root)
        if (!embeddedPlaylistId.isNullOrBlank() && embeddedPlaylistId != browseId && "VL$embeddedPlaylistId" != normalizedId) {
            val playlistSongs = browsePlaylistSongs(embeddedPlaylistId, glOverride = glOverride, hlOverride = hlOverride, limit = limit)
            if (playlistSongs.isNotEmpty()) return playlistSongs
        }
        return emptyList()
    }

    internal fun extractEmbeddedPlaylistId(root: JsonObject): String? {
        val watchPlaylists = mutableListOf<JsonObject>()
        collectRenderersRecursive(root, "watchPlaylistEndpoint", watchPlaylists)
        for (ep in watchPlaylists) {
            val pid = ep.getString("playlistId")?.trim()?.takeIf { it.isNotBlank() }
            if (pid != null && (pid.startsWith("OLAK") || pid.startsWith("PL") || pid.startsWith("RDCLAK"))) {
                return pid
            }
        }
        val microformatUrl = root.getObject("microformat")
            .getObject("microformatDataRenderer")
            .getString("urlCanonical", "")
        val canonicalList = Regex("""[?&]list=([^&#]+)""").find(microformatUrl)?.groupValues?.getOrNull(1)
        if (!canonicalList.isNullOrBlank()) return canonicalList
        return null
    }

    data class YtmMoodItem(
        val title: String,
        val stripeColorArgb: Long,
        val browseId: String,
        val params: String? = null,
    )

    data class YtmMoodSection(
        val title: String,
        val items: List<YtmMoodItem>,
    )

    data class YtmMoodPage(
        val title: String,
        val songs: List<Song>,
        val playlists: List<YtmCollection>,
    )

    @Volatile
    private var cachedMoodSections: Pair<String, List<YtmMoodSection>>? = null

    /**
     * Fetches live Moods & Genres sections from YouTube Music (`FEmusic_moods_and_genres`),
     * adapted from Vivi Music's MoodAndGenres parser.
     */
    fun fetchMoodAndGenres(
        glOverride: String? = null,
        hlOverride: String? = null,
    ): List<YtmMoodSection> {
        val gl = glOverride ?: AppDisplayLocale.gl()
        val hl = hlOverride ?: AppDisplayLocale.hl()
        val cacheKey = "$gl|$hl"
        cachedMoodSections?.let { (k, v) ->
            if (k == cacheKey && v.isNotEmpty()) return v
        }
        val body = JsonObject().apply {
            put("context", webRemixContext(glOverride = gl, hlOverride = hl))
            put("browseId", "FEmusic_moods_and_genres")
        }
        val root = postJson(YTM_BROWSE_URL, body) ?: return emptyList()
        val parsed = parseMoodAndGenresJson(root)
        if (parsed.isNotEmpty()) cachedMoodSections = cacheKey to parsed
        return parsed
    }

    internal fun parseMoodAndGenresJson(root: JsonObject): List<YtmMoodSection> {
        val grids = mutableListOf<JsonObject>()
        collectRenderersRecursive(root, "gridRenderer", grids)
        val sections = mutableListOf<YtmMoodSection>()
        for (grid in grids) {
            val sectionTitle = extractRunsText(
                grid.getObject("header").getObject("gridHeaderRenderer").getObject("title").getArray("runs"),
            )?.trim()?.takeIf { it.isNotBlank() } ?: continue
            val itemsArr = grid.getArray("items") ?: continue
            val items = mutableListOf<YtmMoodItem>()
            for (i in 0 until itemsArr.size) {
                val btn = itemsArr.getObject(i)?.getObject("musicNavigationButtonRenderer") ?: continue
                val title = extractRunsText(btn.getObject("buttonText").getArray("runs"))?.trim()?.takeIf { it.isNotBlank() }
                    ?: continue
                val ep = btn.getObject("clickCommand").getObject("browseEndpoint")
                val browseId = ep.getString("browseId")?.trim()?.takeIf { it.isNotBlank() } ?: continue
                val params = ep.getString("params")?.trim()?.takeIf { it.isNotBlank() }
                val stripeColor = btn.getObject("solid").getLong("leftStripeColor", 0xFF6366F1L)
                items.add(
                    YtmMoodItem(
                        title = title,
                        stripeColorArgb = stripeColor,
                        browseId = browseId,
                        params = params,
                    ),
                )
            }
            if (items.isNotEmpty()) {
                sections.add(YtmMoodSection(title = sectionTitle, items = items))
            }
        }
        return sections
    }

    /** Browses one live Mood & Genres category (`FEmusic_moods_and_genres_category` + params). */
    fun browseMoodPage(
        browseId: String,
        params: String? = null,
        glOverride: String? = null,
        hlOverride: String? = null,
        limit: Int = 30,
    ): YtmMoodPage? {
        if (browseId.isBlank()) return null
        val body = JsonObject().apply {
            put("context", webRemixContext(glOverride = glOverride, hlOverride = hlOverride))
            put("browseId", browseId)
            if (!params.isNullOrBlank()) put("params", params)
        }
        val root = postJson(YTM_BROWSE_URL, body) ?: return null
        val title = extractRunsText(
            root.getObject("header").getObject("musicHeaderRenderer").getObject("title").getArray("runs"),
        )?.trim().orEmpty()
        return YtmMoodPage(
            title = title,
            songs = parseSearchOrBrowseSongsJson(root, relaxed = true).take(limit),
            playlists = parseSearchCollectionsJson(root).take(limit),
        )
    }

    /**
     * Fetches the individual track's official square cover art and metadata from InnerTube `next`
     * for [videoId], used when an album/compilation playlist returned only parent album artwork.
     */
    fun fetchTrackArtworkUrl(
        videoId: String,
        glOverride: String? = null,
        hlOverride: String? = null,
    ): String? {
        if (!isValidVideoId(videoId)) return null
        val body = JsonObject().apply {
            put("context", webRemixContext(glOverride = glOverride, hlOverride = hlOverride))
            put("videoId", videoId)
            put("isAudioOnly", true)
        }
        val root = postJson(YTM_NEXT_URL, body) ?: return null
        return parseSelectedTrackArtworkJson(root, videoId)
    }

    /**
     * Searches YT Music Songs for the track's own official single/soundtrack artwork,
     * accepting a result ONLY when normalized title and primary artist strictly match
     * and the candidate is not a remix/live/cover variant.
     */
    fun searchStrictSongArtwork(
        title: String,
        artist: String,
        glOverride: String? = null,
        hlOverride: String? = null,
    ): String? {
        val cleanTitle = com.velvet.app.playback.CoverArtResolver.cleanTitleForArtworkLookup(title)
        val primaryArtist = com.velvet.app.playback.CoverArtResolver.extractPrimaryArtistForArtworkLookup(artist)
        val query = listOf(cleanTitle, primaryArtist).filter { it.isNotBlank() }.joinToString(" ").trim()
        if (query.isBlank()) return null
        val body = JsonObject().apply {
            put("context", webRemixContext(glOverride = glOverride, hlOverride = hlOverride))
            put("query", query)
            put("params", SONGS_SEARCH_PARAMS)
        }
        val root = postJson(YTM_SEARCH_URL, body) ?: return null
        return parseStrictSongArtworkSearchJson(root, title, artist)
    }

    internal fun parseStrictSongArtworkSearchJson(
        root: JsonObject,
        sourceTitle: String,
        sourceArtist: String,
    ): String? {
        val candidates = parseSearchOrBrowseSongsJson(root)
        for (candidate in candidates) {
            val thumb = candidate.thumb?.trim()?.takeIf { it.isNotBlank() } ?: continue
            if (com.velvet.app.playback.CoverArtResolver.isGenericVideoFallbackThumb(thumb)) continue
            if (com.velvet.app.playback.CoverArtResolver.isExactStudioSongMatch(
                    sourceTitle = sourceTitle,
                    sourceArtist = sourceArtist,
                    candidateTitle = candidate.title,
                    candidateArtist = candidate.artist,
                )
            ) {
                return thumb
            }
        }
        return null
    }

    internal fun extractBrowseId(urlOrId: String): String? {
        val trimmed = urlOrId.trim()
        if (trimmed.isBlank()) return null
        val listParam = Regex("""[?&]list=([^&#]+)""").find(trimmed)?.groupValues?.getOrNull(1)
        if (!listParam.isNullOrBlank()) {
            return if (listParam.startsWith("VL") || listParam.startsWith("MP")) listParam else "VL$listParam"
        }
        val browseMatch = Regex("""/browse/([^/?#]+)""").find(trimmed)?.groupValues?.getOrNull(1)
        if (!browseMatch.isNullOrBlank()) return browseMatch
        if (!trimmed.contains('/')) {
            return when {
                trimmed.startsWith("VL") || trimmed.startsWith("FE") || trimmed.startsWith("MP") -> trimmed
                trimmed.startsWith("OL") || trimmed.startsWith("PL") || trimmed.startsWith("RD") -> "VL$trimmed"
                else -> trimmed
            }
        }
        return null
    }

    internal fun parseSelectedTrackArtworkJson(root: JsonObject, targetVideoId: String): String? {
        val panelRenderers = mutableListOf<JsonObject>()
        collectRenderersRecursive(root, "playlistPanelVideoRenderer", panelRenderers)
        for (renderer in panelRenderers) {
            if (renderer.getString("videoId") != targetVideoId) continue
            val thumbs = renderer.getObject("thumbnail").getArray("thumbnails")
            val (url, hasSquare) = parseThumbnails(thumbs, targetVideoId)
            if (url.isNotBlank() && (hasSquare || !url.contains("i.ytimg.com/vi/"))) {
                return url
            }
        }
        return null
    }

    /**
     * Tertiary resilient player audio resolution using Android VR client via InnerTube,
     * only invoked if NewPipeExtractor VisionOS & full Watch extractors both fail.
     */
    internal fun fetchPlayerAudioFallback(videoId: String): List<FallbackAudioCandidate> {
        if (!isValidVideoId(videoId)) return emptyList()
        val client = runCatching {
            VelvetApp.http.newBuilder()
                .connectTimeout(6, TimeUnit.SECONDS)
                .readTimeout(10, TimeUnit.SECONDS)
                .build()
        }.getOrNull() ?: return emptyList()

        val cpn = runCatching { YoutubeParsingHelper.generateContentPlaybackNonce() }.getOrElse { "" }
        val payload = JsonObject().apply {
            put("context", androidVrContext())
            put("videoId", videoId)
            if (cpn.isNotBlank()) put("cpn", cpn)
            put("contentCheckOk", true)
            put("racyCheckOk", true)
        }
        val bodyText = JsonWriter.string().`object`(payload).done()
        val req = Request.Builder()
            .url(YT_PLAYER_URL)
            .post(bodyText.toRequestBody(JSON_MEDIA))
            .header("User-Agent", ANDROID_VR_USER_AGENT)
            .header("X-YouTube-Client-Name", "28")
            .header("X-YouTube-Client-Version", ANDROID_VR_CLIENT_VERSION)
            .build()

        val root = runCatching {
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return emptyList()
                val raw = resp.body?.string()?.takeIf { it.isNotBlank() } ?: return emptyList()
                JsonParser.`object`().from(raw)
            }
        }.getOrNull() ?: return emptyList()

        val status = root.getObject("playabilityStatus").getString("status", "")
        if (!status.equals("OK", ignoreCase = true)) return emptyList()
        if (root.getObject("videoDetails").getString("videoId") != videoId) return emptyList()

        val formats = root.getObject("streamingData").getArray("adaptiveFormats") ?: return emptyList()
        val headers = mapOf("User-Agent" to ANDROID_VR_USER_AGENT)
        val out = mutableListOf<FallbackAudioCandidate>()
        for (i in 0 until formats.size) {
            val f = formats.getObject(i) ?: continue
            val mime = f.getString("mimeType", "")
            val url = f.getString("url", "")
            if (!mime.startsWith("audio/") || url.isBlank()) continue
            val audioTrack = f.getObject("audioTrack")
            if (audioTrack != null && !audioTrack.getBoolean("audioIsDefault", true)) continue
            val bitrate = maxOf(f.getInt("averageBitrate", 0), f.getInt("bitrate", 0))
            val isDrc = f.getBoolean("isDrc", false) || url.contains("drc%3D1") || url.contains("drc=1")
            val deobfuscatedUrl = runCatching {
                org.schabi.newpipe.extractor.services.youtube.YoutubeJavaScriptPlayerManager
                    .getUrlWithThrottlingParameterDeobfuscated(videoId, url)
            }.getOrDefault(url)
            out.add(
                FallbackAudioCandidate(
                    url = if (cpn.isNotBlank()) {
                        val sep = if (deobfuscatedUrl.contains('?')) '&' else '?'
                        "$deobfuscatedUrl${sep}cpn=$cpn"
                    } else {
                        deobfuscatedUrl
                    },
                    kbps = bitrate / 1000,
                    opus = mime.contains("opus", ignoreCase = true),
                    m4a = mime.startsWith("audio/mp4", ignoreCase = true),
                    itag = f.getInt("itag", 0),
                    drc = isDrc,
                    headers = headers,
                ),
            )
        }
        return out
    }

    // ---------------------------------------------------------------- pure JSON parsers (testable offline)

    internal fun parseNextRadioJson(root: JsonObject, excludeVideoId: String = ""): Pair<List<Song>, String?> {
        val page = parseNextRadioPageJson(root, excludeVideoId)
        return page.songs to page.relatedBrowseId
    }

    @JvmOverloads
    internal fun parseNextRadioPageJson(
        root: JsonObject,
        excludeVideoId: String = "",
        relaxed: Boolean = false,
    ): NextRadioPage {
        val watchNext = root.getObject("contents")
            .getObject("singleColumnMusicWatchNextResultsRenderer")
            .getObject("tabbedRenderer")
            .getObject("watchNextTabbedResultsRenderer")

        val tabs = watchNext.getArray("tabs")
        val panelSongs = mutableListOf<Song>()
        var relatedBrowseId: String? = null
        var continuationToken: String? = null
        var automixPlaylistId: String? = null
        var automixVideoId: String? = null

        for (i in 0 until tabs.size) {
            val tabRenderer = tabs.getObject(i)?.getObject("tabRenderer") ?: continue
            val tabTitle = tabRenderer.getString("title", "").lowercase(Locale.ROOT)
            val browseId = tabRenderer.getObject("endpoint").getObject("browseEndpoint").getString("browseId")
            if (!browseId.isNullOrBlank() && tabTitle.contains("related")) {
                relatedBrowseId = browseId
            }
            val panel = tabRenderer.getObject("content")
                .getObject("musicQueueRenderer")
                .getObject("content")
                .getObject("playlistPanelRenderer")
            val contents = panel.getArray("contents")
            collectPlaylistPanelSongs(contents, excludeVideoId, panelSongs, relaxed)
            if (automixPlaylistId == null && contents != null) {
                for (cIdx in 0 until contents.size) {
                    val automix = contents.getObject(cIdx)
                        ?.getObject("automixPreviewVideoRenderer")
                        ?.getObject("content")
                        ?.getObject("automixPlaylistVideoRenderer")
                        ?.getObject("navigationEndpoint")
                        ?: continue
                    val wp = automix.getObject("watchPlaylistEndpoint")
                    val w = automix.getObject("watchEndpoint")
                    val pid = wp.getString("playlistId")?.takeIf { it.isNotBlank() }
                        ?: w.getString("playlistId")?.takeIf { it.isNotBlank() }
                    if (pid != null) {
                        automixPlaylistId = pid
                        automixVideoId = w.getString("videoId")?.takeIf(::isValidVideoId)
                        break
                    }
                }
            }
            if (continuationToken == null) {
                continuationToken = extractPanelContinuationToken(panel)
            }
        }

        return NextRadioPage(
            songs = panelSongs.distinctBy { it.id },
            continuationToken = continuationToken,
            relatedBrowseId = relatedBrowseId,
            automixPlaylistId = automixPlaylistId,
            automixVideoId = automixVideoId,
        )
    }

    @JvmOverloads
    internal fun parseContinuationRadioPageJson(
        root: JsonObject,
        excludeVideoId: String = "",
        relaxed: Boolean = false,
    ): NextRadioPage {
        val panel = root.getObject("continuationContents")
            .getObject("playlistPanelContinuation")
        val panelSongs = mutableListOf<Song>()
        collectPlaylistPanelSongs(panel.getArray("contents"), excludeVideoId, panelSongs, relaxed)
        val nextToken = extractPanelContinuationToken(panel)
        return NextRadioPage(
            songs = panelSongs.distinctBy { it.id },
            continuationToken = nextToken,
            relatedBrowseId = null,
        )
    }

    private fun extractPanelContinuationToken(panelObj: JsonObject?): String? {
        val conts = panelObj?.getArray("continuations") ?: return null
        for (i in 0 until conts.size) {
            val entry = conts.getObject(i) ?: continue
            val token = entry.getObject("nextRadioContinuationData").getString("continuation")
                ?.takeIf { it.isNotBlank() }
                ?: entry.getObject("nextContinuationData").getString("continuation")
                    ?.takeIf { it.isNotBlank() }
            if (token != null) return token
        }
        return null
    }

    @JvmOverloads
    internal fun parseSearchOrBrowseSongsJson(root: JsonObject, relaxed: Boolean = false): List<Song> {
        val songs = mutableListOf<Song>()
        val cardShelves = mutableListOf<JsonObject>()
        collectRenderersRecursive(root, "musicCardShelfRenderer", cardShelves)
        for (card in cardShelves) {
            parseCardShelfSong(card, relaxed)?.let { songs.add(it) }
        }
        val responsiveItems = mutableListOf<JsonObject>()
        collectRenderersRecursive(root, "musicResponsiveListItemRenderer", responsiveItems)
        for (renderer in responsiveItems) {
            parseResponsiveListItem(renderer, relaxed)?.let { songs.add(it) }
        }
        val twoRowItems = mutableListOf<JsonObject>()
        collectRenderersRecursive(root, "musicTwoRowItemRenderer", twoRowItems)
        for (renderer in twoRowItems) {
            parseTwoRowItemSong(renderer, relaxed)?.let { songs.add(it) }
        }
        val panelItems = mutableListOf<JsonObject>()
        collectRenderersRecursive(root, "playlistPanelVideoRenderer", panelItems)
        for (renderer in panelItems) {
            parsePlaylistPanelVideo(renderer, excludeVideoId = "", relaxed = relaxed)?.let { songs.add(it) }
        }
        return songs.distinctBy { it.id }
    }

    private fun parseCardShelfSong(card: JsonObject, relaxed: Boolean = false): Song? {
        val watchEndpoint = card.getObject("onTap").getObject("watchEndpoint")
        val videoId = watchEndpoint.getString("videoId")?.takeIf(::isValidVideoId) ?: return null
        val musicVideoType = watchEndpoint.getObject("watchEndpointMusicSupportedConfigs")
            .getObject("watchEndpointMusicConfig")
            .getString("musicVideoType", "")
        if (!relaxed && musicVideoType in REJECTED_VIDEO_TYPES) return null

        val title = extractRunsText(card.getObject("title").getArray("runs")) ?: return null
        val subRuns = card.getObject("subtitle").getArray("runs")
        val subMeta = parseResponsiveSubRuns(subRuns)
        val (artist, artistUrl, parsedAlbum, parsedDuration) = subMeta

        val thumbs = card.getObject("thumbnail")
            .getObject("musicThumbnailRenderer")
            .getObject("thumbnail")
            .getArray("thumbnails")
        val (thumbUrl, hasSquareArt) = parseThumbnails(thumbs, videoId)
        val isAtv = musicVideoType == "MUSIC_VIDEO_TYPE_ATV"
        val isCatalogThumb = hasSquareArt || thumbUrl.contains("googleusercontent.com")
        if (!relaxed && !isAtv && !isCatalogThumb) return null

        val song = Song(
            id = videoId,
            title = title,
            artist = artist,
            durationSec = parsedDuration,
            thumb = thumbUrl,
            artistUrl = artistUrl,
            preferredMusicSource = isCatalogThumb || isAtv,
            album = parsedAlbum,
            isTopicRelease = isAtv,
            isUploaderVerified = isAtv,
            rawUploaderName = artist,
            hasSquareArtwork = isCatalogThumb || isAtv,
            isYouTubeMusicCatalog = isAtv || isCatalogThumb || (relaxed && musicVideoType !in REJECTED_VIDEO_TYPES),
            viewCount = subMeta.viewCount,
            artistCredits = subMeta.credits,
        )
        return if (relaxed || (song.isPureMusic() && song.isOriginalMusicAudio())) song else null
    }

    /** Parses every supported item type from a live YouTube Music search page, without pruning. */
    internal fun parseSearchBundle(root: JsonObject): YtmSearchBundle = YtmSearchBundle(
        songs = parseSearchOrBrowseSongsJson(root, relaxed = true),
        artists = parseArtistsSearchJson(root, relaxed = true),
        collections = parseSearchCollectionsJson(root),
        continuationToken = extractSearchContinuationToken(root),
        preserveProviderOrder = true,
    )

    private fun extractCollectionThumbUrl(node: JsonObject): String? {
        val candidates = listOfNotNull(
            node.getObject("thumbnail").getObject("musicThumbnailRenderer").getObject("thumbnail").getArray("thumbnails"),
            node.getObject("thumbnailRenderer").getObject("musicThumbnailRenderer").getObject("thumbnail").getArray("thumbnails"),
            node.getObject("thumbnail").getObject("croppedSquareThumbnailRenderer").getObject("thumbnail").getArray("thumbnails"),
            node.getObject("thumbnailRenderer").getObject("croppedSquareThumbnailRenderer").getObject("thumbnail").getArray("thumbnails"),
            node.getObject("thumbnail").getArray("thumbnails"),
        )
        for (arr in candidates) {
            if (arr.isEmpty()) continue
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
            if (!bestUrl.isNullOrBlank()) {
                return bestUrl
                    .replace(Regex("""=w\d+-h\d+[^/]*$"""), "=w544-h544-l90-rj")
                    .replace(Regex("""=s\d+[^/]*$"""), "=s544")
            }
        }
        return null
    }

    /**
     * Albums and playlists live in two-row and responsive renderers with a browse endpoint.
     * Classification uses YTM pageType first, then browse-id shape and subtitle as fallbacks.
     */
    internal fun parseSearchCollectionsJson(root: JsonObject): List<YtmCollection> {
        val renderers = mutableListOf<JsonObject>()
        collectRenderersRecursive(root, "musicTwoRowItemRenderer", renderers)
        collectRenderersRecursive(root, "musicResponsiveListItemRenderer", renderers)

        val collections = mutableListOf<YtmCollection>()
        val cardShelves = mutableListOf<JsonObject>()
        collectRenderersRecursive(root, "musicCardShelfRenderer", cardShelves)
        for (card in cardShelves) {
            val browse = card.getObject("onTap").getObject("browseEndpoint")
            val browseId = browse.getString("browseId")?.takeIf { it.isNotBlank() } ?: continue
            if (browseId.startsWith("UC")) continue
            val pageType = browse.getObject("browseEndpointContextSupportedConfigs")
                .getObject("browseEndpointContextMusicConfig")
                .getString("pageType", "")
            val title = extractRunsText(card.getObject("title").getArray("runs")) ?: continue
            val subtitle = extractRunsText(card.getObject("subtitle").getArray("runs")) ?: ""
            val isAlbum = pageType == "MUSIC_PAGE_TYPE_ALBUM" ||
                browseId.startsWith("MPRE") || browseId.startsWith("OLAK") ||
                subtitle.contains("album", ignoreCase = true)
            val isPlaylist = pageType == "MUSIC_PAGE_TYPE_PLAYLIST" ||
                browseId.startsWith("VL") || browseId.startsWith("PL") || browseId.startsWith("RDCLAK")
            if (!isAlbum && !isPlaylist) continue
            collections.add(
                YtmCollection(
                    browseId = browseId,
                    title = title,
                    subtitle = subtitle,
                    thumb = extractCollectionThumbUrl(card),
                    isAlbum = isAlbum && !isPlaylist,
                ),
            )
        }
        for (renderer in renderers) {
            val browse = renderer.getObject("navigationEndpoint").getObject("browseEndpoint")
            val browseId = browse.getString("browseId")?.takeIf { it.isNotBlank() } ?: continue
            if (browseId.startsWith("UC")) continue

            val pageType = browse.getObject("browseEndpointContextSupportedConfigs")
                .getObject("browseEndpointContextMusicConfig")
                .getString("pageType", "")
            val title = firstJsonText(renderer.getObject("title"))
                ?: flexJsonText(renderer, 0)
                ?: continue
            val subtitle = firstJsonText(renderer.getObject("subtitle"))
                ?: flexJsonText(renderer, 1)
                ?: ""
            val isAlbum = pageType == "MUSIC_PAGE_TYPE_ALBUM" ||
                browseId.startsWith("MPRE") || browseId.startsWith("OLAK") ||
                subtitle.contains("album", ignoreCase = true)
            val isPlaylist = pageType == "MUSIC_PAGE_TYPE_PLAYLIST" ||
                browseId.startsWith("VL") || browseId.startsWith("PL") || browseId.startsWith("RDCLAK")
            if (!isAlbum && !isPlaylist) continue

            collections.add(
                YtmCollection(
                    browseId = browseId,
                    title = title,
                    subtitle = subtitle,
                    thumb = extractCollectionThumbUrl(renderer),
                    isAlbum = isAlbum && !isPlaylist,
                ),
            )
        }
        return collections.distinctBy { it.browseId }
    }

    internal fun extractSearchContinuationToken(root: JsonObject): String? {
        val commands = mutableListOf<JsonObject>()
        collectRenderersRecursive(root, "continuationCommand", commands)
        return commands.firstNotNullOfOrNull { command ->
            command.getString("token")?.takeIf { it.isNotBlank() }
        }
    }

    private fun firstJsonText(node: JsonObject?): String? {
        if (node == null) return null
        return extractRunsText(node.getArray("runs"))
            ?: node.getString("simpleText")?.takeIf { it.isNotBlank() }
    }

    private fun flexJsonText(renderer: JsonObject, index: Int): String? {
        val flexColumns = renderer.getArray("flexColumns") ?: return null
        if (index >= flexColumns.size) return null
        val column = flexColumns.getObject(index) ?: return null
        if (!column.has("musicResponsiveListItemFlexColumnRenderer")) return null
        val textNode = column.getObject("musicResponsiveListItemFlexColumnRenderer")
        if (!textNode.has("text")) return null
        return firstJsonText(textNode.getObject("text"))
    }

    internal fun extractChartPlaylistBrowseIds(
        root: JsonObject,
        preferredLanguages: List<String> = emptyList(),
    ): List<String> {
        val langHints = preferredLanguages.map { it.trim().lowercase(Locale.ROOT) }.filter { it.isNotBlank() }
        val indianSelected = langHints.any {
            it in setOf("hindi", "punjabi", "bhojpuri", "haryanvi", "bengali", "tamil", "telugu", "malayalam", "marathi", "gujarati", "kannada")
        }
        val candidates = mutableListOf<Pair<String, Int>>()
        val twoRowItems = mutableListOf<JsonObject>()
        collectRenderersRecursive(root, "musicTwoRowItemRenderer", twoRowItems)
        for (renderer in twoRowItems) {
            val browseId = renderer.getObject("navigationEndpoint")
                .getObject("browseEndpoint")
                .getString("browseId")
                ?.takeIf { it.startsWith("VL") || it.startsWith("RDCLAK") }
                ?: continue
            val title = extractRunsText(renderer.getObject("title").getArray("runs"))?.lowercase(Locale.ROOT).orEmpty()
            var score = 0
            if (langHints.any { title.contains(it) }) score += 5
            if (indianSelected && title.contains("india")) score += 4
            if (title.contains("top songs") || title.contains("top 100") || title.contains("trending") || title.contains("chart")) score += 3
            if (title.contains("viral") || title.contains("daily") || title.contains("hits")) score += 1
            if (title.contains("music videos") || title.endsWith("videos")) score -= 4
            candidates.add(browseId to score)
        }
        return candidates
            .sortedByDescending { it.second }
            .map { it.first }
            .distinct()
    }

    internal fun artistNamesMatch(expected: String, actual: String): Boolean {
        return artistMatchScore(expected, actual) >= 60
    }

    internal fun artistMatchScore(query: String, candidate: String): Int {
        fun clean(s: String): String = s.lowercase(Locale.ROOT)
            .replace(Regex("""[^\p{L}\p{Nd}\s]"""), " ")
            .replace(Regex("""\s+"""), " ")
            .trim()
        val q = clean(query)
        val c = clean(candidate)
        if (q.isBlank() || c.isBlank()) return 0
        if (q == c) return 100
        val qCompact = q.replace(" ", "")
        val cCompact = c.replace(" ", "")
        if (qCompact == cCompact) return 96
        val qTokens = q.split(' ').filter { it.isNotBlank() }
        val cTokens = c.split(' ').filter { it.isNotBlank() }
        if (qTokens.isEmpty() || cTokens.isEmpty()) return 0
        if (qTokens.all { qt -> cTokens.any { it == qt } }) return 85
        val overlap = qTokens.count { qt -> cTokens.any { it == qt } }
        val maxTokens = maxOf(qTokens.size, cTokens.size)
        return if (overlap > 0 && overlap * 2 >= maxTokens) 65 + overlap * 5 else 0
    }

    @JvmOverloads
    internal fun parseArtistsSearchJson(root: JsonObject, relaxed: Boolean = false): List<ArtistRef> {
        val artists = mutableListOf<ArtistRef>()
        val cardShelves = mutableListOf<JsonObject>()
        collectRenderersRecursive(root, "musicCardShelfRenderer", cardShelves)
        for (card in cardShelves) {
            val navBrowse = card.getObject("onTap").getObject("browseEndpoint")
            val browseId = navBrowse.getString("browseId")?.takeIf { it.startsWith("UC") } ?: continue
            val pageType = navBrowse.getObject("browseEndpointContextSupportedConfigs")
                .getObject("browseEndpointContextMusicConfig")
                .getString("pageType", "")
            if (!relaxed && pageType != "MUSIC_PAGE_TYPE_ARTIST") continue
            val name = extractRunsText(card.getObject("title").getArray("runs")) ?: continue
            val thumbs = card.getObject("thumbnail")
                .getObject("musicThumbnailRenderer")
                .getObject("thumbnail")
                .getArray("thumbnails")
            val (thumbUrl, _) = parseThumbnails(thumbs, browseId)
            artists.add(
                ArtistRef(
                    url = "$YTM_ORIGIN/channel/$browseId",
                    name = name,
                    thumb = thumbUrl.takeIf { !it.contains("ytimg.com") },
                ),
            )
        }
        // Walk shelf renderers first to exclude "Songs", "Videos", "Albums", "Playlists" shelves cleanly
        val shelves = mutableListOf<JsonObject>()
        collectRenderersRecursive(root, "musicShelfRenderer", shelves)
        val candidateRenderers = mutableListOf<JsonObject>()
        if (shelves.isNotEmpty()) {
            for (shelf in shelves) {
                val shelfTitle = extractRunsText(
                    shelf.getObject("title").getArray("runs"),
                )?.lowercase(Locale.ROOT).orEmpty()
                if (!relaxed && shelfTitle.isNotBlank() &&
                    !shelfTitle.contains("artist") &&
                    !shelfTitle.contains("top result")
                ) {
                    continue
                }
                collectRenderersRecursive(shelf, "musicResponsiveListItemRenderer", candidateRenderers)
                if (relaxed) collectRenderersRecursive(shelf, "musicTwoRowItemRenderer", candidateRenderers)
            }
        }
        if (candidateRenderers.isEmpty()) {
            collectRenderersRecursive(root, "musicResponsiveListItemRenderer", candidateRenderers)
            if (relaxed) collectRenderersRecursive(root, "musicTwoRowItemRenderer", candidateRenderers)
        }

        for (renderer in candidateRenderers) {
            val navBrowse = renderer.getObject("navigationEndpoint").getObject("browseEndpoint")
            val browseId = navBrowse.getString("browseId")?.takeIf { it.startsWith("UC") } ?: continue
            val pageType = navBrowse.getObject("browseEndpointContextSupportedConfigs")
                .getObject("browseEndpointContextMusicConfig")
                .getString("pageType", "")
            val name = firstJsonText(renderer.getObject("title")) ?: flexJsonText(renderer, 0) ?: continue
            val subText = flexJsonText(renderer, 1).orEmpty()
            val subLower = subText.lowercase(Locale.ROOT)
            // Strictly require explicit MUSIC_PAGE_TYPE_ARTIST OR explicit "Artist" subtitle label (never song/video/album)
            val isExplicitArtistPage = pageType == "MUSIC_PAGE_TYPE_ARTIST"
            val isArtistLabelOnly = pageType.isBlank() &&
                subLower.contains("artist") &&
                !subLower.contains("song") &&
                !subLower.contains("video") &&
                !subLower.contains("album") &&
                !subLower.contains("single")
            if (!relaxed && !isExplicitArtistPage && !isArtistLabelOnly) continue

            val thumbs = renderer.getObject("thumbnail")
                .getObject("musicThumbnailRenderer")
                .getObject("thumbnail")
                .getArray("thumbnails")
                ?: renderer.getObject("thumbnailRenderer")
                    .getObject("musicThumbnailRenderer")
                    .getObject("thumbnail")
                    .getArray("thumbnails")
            val (thumbUrl, _) = parseThumbnails(thumbs, browseId)
            artists.add(
                ArtistRef(
                    url = "$YTM_ORIGIN/channel/$browseId",
                    name = name,
                    thumb = thumbUrl.takeIf { !it.contains("ytimg.com") },
                ),
            )
        }
        return artists.distinctBy { it.url }
    }

    private fun parseTwoRowItemSong(renderer: JsonObject, relaxed: Boolean = false): Song? {
        val navWatch = renderer.getObject("navigationEndpoint").getObject("watchEndpoint")
        val overlayWatch = renderer.getObject("thumbnailOverlay")
            .getObject("musicItemThumbnailOverlayRenderer")
            .getObject("content")
            .getObject("musicPlayButtonRenderer")
            .getObject("playNavigationEndpoint")
            .getObject("watchEndpoint")
        val watchEndpoint = if (navWatch.has("videoId")) navWatch else overlayWatch
        val videoId = watchEndpoint.getString("videoId")?.takeIf(::isValidVideoId) ?: return null

        val musicVideoType = watchEndpoint.getObject("watchEndpointMusicSupportedConfigs")
            .getObject("watchEndpointMusicConfig")
            .getString("musicVideoType", "")
        if (!relaxed && musicVideoType in REJECTED_VIDEO_TYPES) return null

        val title = extractRunsText(renderer.getObject("title").getArray("runs")) ?: return null
        val subRuns = renderer.getObject("subtitle").getArray("runs")
        val subMeta = parseResponsiveSubRuns(subRuns)
        val (artist, artistUrl, parsedAlbum, parsedDuration) = subMeta

        val thumbs = renderer.getObject("thumbnailRenderer")
            .getObject("musicThumbnailRenderer")
            .getObject("thumbnail")
            .getArray("thumbnails")
        val (thumbUrl, hasSquareArt) = parseThumbnails(thumbs, videoId)

        val isAtv = musicVideoType == "MUSIC_VIDEO_TYPE_ATV"
        if (!relaxed && !isAtv && !hasSquareArt) return null

        val song = Song(
            id = videoId,
            title = title,
            artist = artist,
            durationSec = parsedDuration,
            thumb = thumbUrl,
            artistUrl = artistUrl,
            preferredMusicSource = hasSquareArt || isAtv,
            album = parsedAlbum,
            isTopicRelease = isAtv,
            isUploaderVerified = isAtv,
            rawUploaderName = artist,
            hasSquareArtwork = hasSquareArt || isAtv,
            isYouTubeMusicCatalog = isAtv || hasSquareArt,
            viewCount = subMeta.viewCount,
            artistCredits = subMeta.credits,
        )
        return if (relaxed || (song.isPureMusic() && song.isOriginalMusicAudio())) song else null
    }

    private fun collectPlaylistPanelSongs(
        contents: JsonArray?,
        excludeVideoId: String,
        out: MutableList<Song>,
        relaxed: Boolean = false,
    ) {
        if (contents == null) return
        for (i in 0 until contents.size) {
            val wrapper = contents.getObject(i) ?: continue
            val renderer = wrapper.getObject("playlistPanelVideoRenderer") ?: continue
            parsePlaylistPanelVideo(renderer, excludeVideoId, relaxed)?.let { out.add(it) }
        }
    }

    private fun parsePlaylistPanelVideo(
        renderer: JsonObject,
        excludeVideoId: String,
        relaxed: Boolean = false,
    ): Song? {
        val videoId = renderer.getString("videoId")?.takeIf(::isValidVideoId) ?: return null
        if (videoId == excludeVideoId) return null

        val musicVideoType = renderer.getObject("navigationEndpoint")
            .getObject("watchEndpoint")
            .getObject("watchEndpointMusicSupportedConfigs")
            .getObject("watchEndpointMusicConfig")
            .getString("musicVideoType", "")
        if (!relaxed && musicVideoType in REJECTED_VIDEO_TYPES) return null

        val title = extractRunsText(renderer.getObject("title").getArray("runs")) ?: return null
        val bylineRuns = renderer.getObject("longBylineText").getArray("runs")
        val bylineMeta = parseBylineRuns(bylineRuns)
        val (artist, artistUrl, albumTitle) = bylineMeta
        val durationSec = parseLengthText(extractRunsText(renderer.getObject("lengthText").getArray("runs")))
        val thumbs = renderer.getObject("thumbnail").getArray("thumbnails")
        val (thumbUrl, hasSquareArt) = parseThumbnails(thumbs, videoId)

        // Require either explicit MUSIC_VIDEO_TYPE_ATV OR verified square YT Music cover art
        val isAtv = musicVideoType == "MUSIC_VIDEO_TYPE_ATV"
        if (!relaxed && !isAtv && !hasSquareArt) return null

        val song = Song(
            id = videoId,
            title = title,
            artist = artist,
            durationSec = durationSec,
            thumb = thumbUrl,
            artistUrl = artistUrl,
            preferredMusicSource = hasSquareArt || isAtv,
            album = albumTitle,
            isTopicRelease = isAtv,
            isUploaderVerified = isAtv,
            rawUploaderName = artist,
            hasSquareArtwork = hasSquareArt || isAtv,
            isYouTubeMusicCatalog = isAtv || hasSquareArt,
            artistCredits = bylineMeta.credits,
        )
        return if (relaxed || (song.isPureMusic() && song.isOriginalMusicAudio())) song else null
    }

    private fun parseResponsiveListItem(renderer: JsonObject, relaxed: Boolean = false): Song? {
        val playlistItemData = renderer.getObject("playlistItemData")
        val videoId = playlistItemData.getString("videoId")?.takeIf(::isValidVideoId)
            ?: renderer.getObject("overlay")
                .getObject("musicItemThumbnailOverlayRenderer")
                .getObject("content")
                .getObject("musicPlayButtonRenderer")
                .getObject("playNavigationEndpoint")
                .getObject("watchEndpoint")
                .getString("videoId")?.takeIf(::isValidVideoId)
            ?: return null

        val musicVideoType = renderer.getObject("overlay")
            .getObject("musicItemThumbnailOverlayRenderer")
            .getObject("content")
            .getObject("musicPlayButtonRenderer")
            .getObject("playNavigationEndpoint")
            .getObject("watchEndpoint")
            .getObject("watchEndpointMusicSupportedConfigs")
            .getObject("watchEndpointMusicConfig")
            .getString("musicVideoType", "")
        if (!relaxed && musicVideoType in REJECTED_VIDEO_TYPES) return null

        val flexColumns = renderer.getArray("flexColumns") ?: return null
        if (flexColumns.size < 2) return null

        val titleRuns = flexColumns.getObject(0)
            ?.getObject("musicResponsiveListItemFlexColumnRenderer")
            ?.getObject("text")
            ?.getArray("runs")
        val title = extractRunsText(titleRuns) ?: return null

        val subRuns = flexColumns.getObject(1)
            ?.getObject("musicResponsiveListItemFlexColumnRenderer")
            ?.getObject("text")
            ?.getArray("runs")
        val subMeta = parseResponsiveSubRuns(subRuns)
        val (artist, artistUrl, parsedAlbum, parsedDuration) = subMeta

        val thumbs = renderer.getObject("thumbnail")
            .getObject("musicThumbnailRenderer")
            .getObject("thumbnail")
            .getArray("thumbnails")
        val (thumbUrl, hasSquareArt) = parseThumbnails(thumbs, videoId)

        val isAtv = musicVideoType == "MUSIC_VIDEO_TYPE_ATV"
        if (!relaxed && !isAtv && !hasSquareArt) return null

        val song = Song(
            id = videoId,
            title = title,
            artist = artist,
            durationSec = parsedDuration,
            thumb = thumbUrl,
            artistUrl = artistUrl,
            preferredMusicSource = hasSquareArt || isAtv,
            album = parsedAlbum,
            isTopicRelease = isAtv,
            isUploaderVerified = isAtv,
            rawUploaderName = artist,
            hasSquareArtwork = hasSquareArt || isAtv,
            isYouTubeMusicCatalog = isAtv || hasSquareArt,
            viewCount = subMeta.viewCount,
            artistCredits = subMeta.credits,
        )
        return if (relaxed || (song.isPureMusic() && song.isOriginalMusicAudio())) song else null
    }

    private fun collectRenderersRecursive(node: Any?, targetKey: String, out: MutableList<JsonObject>) {
        when (node) {
            is JsonObject -> {
                if (node.has(targetKey)) {
                    out.add(node.getObject(targetKey))
                }
                for (v in node.values) {
                    collectRenderersRecursive(v, targetKey, out)
                }
            }
            is JsonArray -> {
                for (v in node) collectRenderersRecursive(v, targetKey, out)
            }
        }
    }

    private fun extractRunsText(runs: JsonArray?): String? {
        if (runs == null || runs.size == 0) return null
        val sb = StringBuilder()
        for (i in 0 until runs.size) {
            sb.append(runs.getObject(i)?.getString("text", "").orEmpty())
        }
        return sb.toString().trim().takeIf { it.isNotBlank() }
    }

    private val subtitleTypeLabels = setOf(
        "song", "video", "single", "ep", "album", "music video", "official audio",
        // YouTube Music localises this UI label into the request's hl. It must never be used
        // as an artist name, in any language.
        "गाना", "गीत", "गान", "वीडियो", "एल्बम", "सिंगल", "ऑफिशियल ऑडियो",
    )

    private data class SubtitleSegment(
        val text: String,
        val artistBrowseId: String?,
        val hasNavigation: Boolean,
        val durationSec: Long,
        val isTypeLabel: Boolean,
    )

    private fun parseSubtitleSegments(runs: JsonArray?): List<SubtitleSegment> {
        if (runs == null || runs.size == 0) return emptyList()
        val segments = mutableListOf<SubtitleSegment>()
        val textBuilder = StringBuilder()
        var artistBrowseId: String? = null
        var hasNavigation = false

        fun flushSegment() {
            var text = textBuilder.toString().trim().replace(Regex("\\s*[,]\\s*"), ", ")
            // Some responses concatenate a localised UI label with the artist run. Strip it so
            // the label can never become part of the artist name when there is no channel link.
            if (text.lowercase(Locale.ROOT) !in subtitleTypeLabels) {
                subtitleTypeLabels
                    .filter { label -> text.length > label.length && text.startsWith(label, ignoreCase = true) }
                    .maxByOrNull { it.length }
                    ?.let { label -> text = text.substring(label.length).trim() }
            }
            if (text.isNotEmpty()) {
                segments.add(
                    SubtitleSegment(
                        text = text,
                        artistBrowseId = artistBrowseId,
                        hasNavigation = hasNavigation,
                        durationSec = parseLengthText(text),
                        isTypeLabel = text.lowercase(Locale.ROOT) in subtitleTypeLabels,
                    ),
                )
            }
            textBuilder.setLength(0)
            artistBrowseId = null
            hasNavigation = false
        }

        for (i in 0 until runs.size) {
            val run = runs.getObject(i) ?: continue
            val raw = run.getString("text", "")
            val trimmed = raw.trim()
            if (trimmed == "•" || trimmed == "·") {
                flushSegment()
                continue
            }
            if (trimmed.isEmpty()) continue
            if (trimmed == "," || trimmed == "&" || trimmed.equals("and", ignoreCase = true)) {
                // A separator ends the current credit. Keeping it inside the segment made a
                // "A, B & C" subtitle one clickable blob that always opened the first artist.
                flushSegment()
                continue
            }
            val runHasNavigation = run.has("navigationEndpoint")
            if (textBuilder.isNotEmpty() && hasNavigation != runHasNavigation) flushSegment()
            textBuilder.append(raw)
            val browseId = run.getObject("navigationEndpoint")
                .getObject("browseEndpoint")
                .getString("browseId")
                ?.takeIf { it.startsWith("UC") }
            if (artistBrowseId == null && !browseId.isNullOrBlank()) artistBrowseId = browseId
            if (runHasNavigation) hasNavigation = true
        }
        flushSegment()
        return segments
    }

    /**
     * The artist is identified by its channel link first, never by its text position. This keeps
     * the artist correct when YouTube localises the leading type label ("Song", "गाना", ...).
     */
    private fun selectArtistSegment(segments: List<SubtitleSegment>): SubtitleSegment? =
        segments.firstOrNull { it.artistBrowseId != null }
            ?: segments.firstOrNull { it.hasNavigation && !it.isTypeLabel && it.durationSec <= 0 }
            ?: segments.firstOrNull { !it.isTypeLabel && it.durationSec <= 0 }

    private val artistNameDelimiters = Regex(
        """\s*(?:,|&|\band\b|\bfeat\.?\b|\bft\.?\b)\s*""",
        RegexOption.IGNORE_CASE,
    )

    private fun splitArtistNames(raw: String): List<String> = raw
        .split(artistNameDelimiters)
        .map { it.trim().trim(',', '&', '.') }
        .filter {
            it.isNotBlank() && it.lowercase(Locale.ROOT) !in subtitleTypeLabels &&
                !it.contains("plays", ignoreCase = true) && !it.contains("views", ignoreCase = true)
        }
        .distinct()

    /** Keeps each credited artist and its own channel link instead of collapsing them into one name. */
    private fun parseArtistCredits(
        segments: List<SubtitleSegment>,
        primary: SubtitleSegment?,
    ): List<ArtistCredit> {
        val linked = segments
            .filter { it.artistBrowseId != null && !it.isTypeLabel && it.durationSec <= 0 }
            .map { ArtistCredit(it.text, "$YTM_ORIGIN/channel/${it.artistBrowseId}") }
        if (linked.isNotEmpty()) return linked.distinctBy { it.name }
        val names = splitArtistNames(primary?.text.orEmpty())
        if (names.isEmpty()) return emptyList()
        val url = primary?.artistBrowseId?.let { "$YTM_ORIGIN/channel/$it" }
        // With one ambiguous link and several names, only the first name has a trustworthy target.
        return names.mapIndexed { i, name -> ArtistCredit(name, if (i == 0) url else null) }
    }

    private data class SubtitleMeta(
        val artist: String,
        val artistUrl: String?,
        val album: String?,
        val durationSec: Long,
        val credits: List<ArtistCredit>,
        val viewCount: Long = 0L,
    )

    private val PLAY_COUNT_REGEX = Regex("""(\d+(?:[.,]\d+)?)\s*([KMB])?\s*(?:plays?|views?)""", RegexOption.IGNORE_CASE)

    internal fun parsePlayCountText(raw: String?): Long {
        if (raw.isNullOrBlank()) return 0L
        val match = PLAY_COUNT_REGEX.find(raw.trim()) ?: return 0L
        val rawNum = match.groupValues[1]
        val suffix = match.groupValues[2].uppercase(Locale.ROOT)
        val numText = if (suffix.isNotEmpty() && rawNum.contains(',') && !rawNum.contains('.')) {
            // European decimal comma with magnitude suffix (e.g. "1,2M views")
            rawNum.replace(',', '.')
        } else {
            rawNum.replace(",", "")
        }
        val base = numText.toDoubleOrNull() ?: return 0L
        val mult = when (suffix) {
            "K" -> 1_000.0
            "M" -> 1_000_000.0
            "B" -> 1_000_000_000.0
            else -> 1.0
        }
        return (base * mult).toLong().coerceAtLeast(0L)
    }

    private fun selectAlbum(segments: List<SubtitleSegment>, artistSeg: SubtitleSegment?): String? =
        segments.firstOrNull { seg ->
            seg !== artistSeg && seg.durationSec <= 0 && !seg.isTypeLabel &&
                !seg.text.contains("plays", ignoreCase = true) && !seg.text.contains("views", ignoreCase = true)
        }?.text

    private fun parseBylineRuns(runs: JsonArray?): SubtitleMeta {
        val segments = parseSubtitleSegments(runs)
        if (segments.isEmpty()) return SubtitleMeta("Unknown Artist", null, null, -1L, emptyList(), 0L)
        val artistSeg = selectArtistSegment(segments)
        val views = segments.maxOfOrNull { parsePlayCountText(it.text) } ?: 0L
        return SubtitleMeta(
            artist = artistSeg?.text?.ifBlank { "Unknown Artist" } ?: "Unknown Artist",
            artistUrl = artistSeg?.artistBrowseId?.let { "$YTM_ORIGIN/channel/$it" },
            album = selectAlbum(segments, artistSeg),
            durationSec = -1L,
            credits = parseArtistCredits(segments, artistSeg),
            viewCount = views,
        )
    }

    private fun parseResponsiveSubRuns(runs: JsonArray?): SubtitleMeta {
        val segments = parseSubtitleSegments(runs)
        if (segments.isEmpty()) return SubtitleMeta("Unknown Artist", null, null, -1L, emptyList(), 0L)
        val artistSeg = selectArtistSegment(segments)
        val views = segments.maxOfOrNull { parsePlayCountText(it.text) } ?: 0L
        return SubtitleMeta(
            artist = artistSeg?.text?.ifBlank { "Unknown Artist" } ?: "Unknown Artist",
            artistUrl = artistSeg?.artistBrowseId?.let { "$YTM_ORIGIN/channel/$it" },
            album = selectAlbum(segments, artistSeg),
            durationSec = segments.firstOrNull { it.durationSec > 0 }?.durationSec ?: -1L,
            credits = parseArtistCredits(segments, artistSeg),
            viewCount = views,
        )
    }

    private fun parseLengthText(raw: String?): Long {
        if (raw.isNullOrBlank()) return -1L
        val parts = raw.trim().split(':').mapNotNull { it.toLongOrNull() }
        return when (parts.size) {
            2 -> parts[0] * 60 + parts[1]
            3 -> parts[0] * 3600 + parts[1] * 60 + parts[2]
            else -> -1L
        }
    }

    private fun parseThumbnails(thumbs: JsonArray?, videoId: String): Pair<String, Boolean> {
        var bestUrl: String? = null
        var bestHeight = -1
        var hasSquare = false
        if (thumbs != null) {
            for (i in 0 until thumbs.size) {
                val obj = thumbs.getObject(i) ?: continue
                val url = obj.getString("url", "")
                if (url.isBlank()) continue
                val w = obj.getInt("width", 0)
                val h = obj.getInt("height", 0)
                val isGoogleCoverHost = url.contains("lh3.googleusercontent.com", ignoreCase = true) ||
                    url.contains("yt3.googleusercontent.com", ignoreCase = true)
                if ((w > 0 && h > 0 && w == h) || isGoogleCoverHost) {
                    hasSquare = true
                }
                if (h >= bestHeight) {
                    bestHeight = h
                    bestUrl = url
                }
            }
        }
        val upscaled = bestUrl?.let {
            it.replace(Regex("""=w\d+-h\d+[^/]*$"""), "=w544-h544-l90-rj")
                .replace(Regex("""=s\d+[^/]*$"""), "=s544")
        } ?: "https://i.ytimg.com/vi/$videoId/hqdefault.jpg"
        return upscaled to hasSquare
    }
}
