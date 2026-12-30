package com.velvet.app.data

import com.grack.nanojson.JsonObject
import com.velvet.app.data.YouTube.toSong
import com.velvet.app.diagnostics.DiagnosticsLogger
import com.velvet.app.diagnostics.LastErrorTracker
import com.velvet.app.diagnostics.QueueHealthMonitor
import com.velvet.app.diagnostics.StreamPrefetchEntry
import com.velvet.app.diagnostics.StreamPrefetchStatus
import com.velvet.app.recommendation.identity.ReleaseAudioClassifier
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import org.schabi.newpipe.extractor.MediaFormat
import org.schabi.newpipe.extractor.NewPipe
import org.schabi.newpipe.extractor.services.youtube.YoutubeJavaScriptPlayerManager
import org.schabi.newpipe.extractor.services.youtube.YoutubeParsingHelper
import org.schabi.newpipe.extractor.services.youtube.YoutubeStreamHelper
import org.schabi.newpipe.extractor.stream.AudioStream
import org.schabi.newpipe.extractor.stream.AudioTrackType
import org.schabi.newpipe.extractor.stream.DeliveryMethod
import org.schabi.newpipe.extractor.stream.StreamInfoItem
import java.io.IOException
import java.util.Collections
import java.util.concurrent.ExecutionException
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

/**
 * Turns a video id into a direct googlevideo.com audio URL plus the headers YouTube
 * expects for that URL. Results are cached until shortly before the URL expires.
 */
object StreamResolver {

    class Resolved(
        val url: String,
        val headers: Map<String, String>,
        val expiresAtMs: Long,
        /** e.g. "OPUS 160K", for the Now Playing quality badge. */
        val quality: String,
        /**
         * Which exact audio file this is (format itag + DRC flag). Part of the media cache key,
         * so bytes of one rendition are never served as another.
         */
        val rendition: String,
        val fast: Boolean = false,
        val clientId: String = CLIENT_NEWPIPE,
    )

    private class Candidate(
        val url: String,
        val kbps: Int,
        val opus: Boolean,
        val m4a: Boolean,
        val itag: Int,
        val drc: Boolean,
    )

    // keyed by "<id>|hi" or "<id>|lo": each quality has its own entry, so a slow lookup started
    // before a quality switch can only ever publish into its own slot
    private val cache = BoundedCache<String, Resolved>(300)
    // Single-flight maps: identical keys share one in-flight request; distinct keys never block each other.
    private val inFlightResolves = ConcurrentHashMap<String, CompletableFuture<Resolved>>()
    private val inFlightRelated = ConcurrentHashMap<String, CompletableFuture<List<Song>>>()
    // Bounded: prevents thread explosion during related-fetch bursts.
    private val relatedFallbackExecutor = Executors.newFixedThreadPool(3) { r ->
        Thread(r, "velvet-stream-rel").apply { isDaemon = true }
    }
    private val relatedCache = BoundedCache<String, List<Song>>(100)
    private val nextContinuationTokens = BoundedCache<String, String>(120)
    private val prefetchInFlight = Collections.synchronizedSet(mutableSetOf<String>())
    private val prefetchStatusById = BoundedCache<String, StreamPrefetchEntry>(80)
    private val upcomingTargetIds = AtomicReference<List<String>>(emptyList())
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    const val UPCOMING_PREFETCH_COUNT = 5
    const val PREVIOUS_PREFETCH_COUNT = 5
    const val STREAM_RESOLVE_STALL_THRESHOLD_MS = 250L

    @Volatile
    internal var resolveProviderForTest: ((videoId: String) -> Resolved)? = null

    @Volatile
    internal var streamResolveStallThresholdMsForTest: Long? = null

    // Fast-path health + per-video failed client blacklist (5-min TTL)
    private data class FailedClients(val clients: Set<String>, val failedAtMs: Long)
    private val failedClientsByVideo = BoundedCache<String, FailedClients>(200)
    private val songHintsById = BoundedCache<String, Song>(400)
    private val fullOnly = BoundedCache<String, Boolean>(500)

    /** Stores lightweight Song metadata so Tier-1 JioSaavn matching can complement YouTube cleanly. */
    fun rememberSongHint(song: Song) {
        if (song.id.isNotBlank() && song.title.isNotBlank()) {
            songHintsById[song.id] = song
        }
    }

    fun rememberSongHints(songs: List<Song>) {
        songs.forEach(::rememberSongHint)
    }
    private val fastPlaybackFailures = AtomicInteger()
    private val fastLookupFailuresInARow = AtomicInteger()
    @Volatile
    private var fastPausedUntilMs = 0L

    private fun failedClientsFor(videoId: String): Set<String> {
        val entry = failedClientsByVideo[videoId] ?: return emptySet()
        if (System.currentTimeMillis() - entry.failedAtMs > FAILED_CLIENT_TTL_MS) {
            failedClientsByVideo.remove(videoId)
            return emptySet()
        }
        return entry.clients
    }

    private fun markClientFailed(videoId: String, clientId: String) {
        val existing = failedClientsFor(videoId)
        failedClientsByVideo[videoId] = FailedClients(existing + clientId, System.currentTimeMillis())
    }

    /** Picks the lowest-bitrate stream instead of the highest. Set from the app's settings. */
    @Volatile
    var dataSaver = false

    /** Developer options toggle: force full NewPipe extractor instead of VisionOS fast path. */
    @Volatile
    var forceFullExtractor = false

    fun togglePreferredClient(): String {
        forceFullExtractor = !forceFullExtractor
        return if (forceFullExtractor) "NewPipeExtractor (Full)" else "VisionOS (Fast) + Fallback"
    }

    /** Clears all in-memory stream URLs and related metadata caches. */
    fun clearCache() {
        cache.clear()
        JioSaavnSource.clearCache()
        relatedCache.clear()
        nextContinuationTokens.clear()
        prefetchInFlight.clear()
        prefetchStatusById.clear()
        upcomingTargetIds.set(emptyList())
        failedClientsByVideo.clear()
        fullOnly.clear()
        fastPlaybackFailures.set(0)
        fastLookupFailuresInARow.set(0)
        fastPausedUntilMs = 0L
        QueueHealthMonitor.recordStreamPrefetch(emptyList())
    }

    private fun key(videoId: String, saver: Boolean) = videoId + if (saver) "|lo" else "|hi"

    /** The cached stream for a song at the current quality, if resolved recently. Never blocks. */
    fun peek(videoId: String): Resolved? = peek(videoId, dataSaver)

    private fun peek(videoId: String, saver: Boolean): Resolved? =
        cache[key(videoId, saver)]?.takeIf { it.expiresAtMs > System.currentTimeMillis() }

    /** Starts resolving stream audio URL in background for one video ID. */
    fun prefetch(videoId: String) {
        if (!isValidVideoId(videoId)) return
        launchPrefetchIfNeeded(videoId = videoId, slotIndex = 1, isDownloaded = false)
        publishPrefetchSnapshot()
    }

    /**
     * Prefetches direct audio stream URLs for the next [count] upcoming songs (N+1..N+3)
     * in parallel off the main thread and exposes their readiness in [QueueHealthMonitor].
     */
    fun prefetchUpcoming(
        videoIds: List<String>,
        count: Int = UPCOMING_PREFETCH_COUNT,
        isDownloaded: (String) -> Boolean = { false },
    ): List<StreamPrefetchEntry> {
        val targets = videoIds
            .asSequence()
            .filter { isValidVideoId(it) }
            .distinct()
            .take(count.coerceAtLeast(0))
            .toList()
        upcomingTargetIds.set(targets)
        targets.forEachIndexed { idx, id ->
            launchPrefetchIfNeeded(
                videoId = id,
                slotIndex = idx + 1,
                isDownloaded = runCatching { isDownloaded(id) }.getOrDefault(false),
            )
        }
        return publishPrefetchSnapshot()
    }

    fun currentUpcomingPrefetchSnapshot(): List<StreamPrefetchEntry> =
        upcomingTargetIds.get().mapIndexed { idx, id ->
            val cached = peek(id)
            val existing = prefetchStatusById[id]
            when {
                existing?.status == StreamPrefetchStatus.DOWNLOADED -> existing.copy(slotIndex = idx + 1)
                cached != null -> StreamPrefetchEntry(
                    videoId = id,
                    slotIndex = idx + 1,
                    status = StreamPrefetchStatus.CACHED,
                    quality = cached.quality,
                    latencyMs = existing?.latencyMs,
                )
                existing != null -> existing.copy(slotIndex = idx + 1)
                else -> StreamPrefetchEntry(
                    videoId = id,
                    slotIndex = idx + 1,
                    status = StreamPrefetchStatus.PENDING,
                )
            }
        }

    private fun launchPrefetchIfNeeded(
        videoId: String,
        slotIndex: Int,
        isDownloaded: Boolean,
    ) {
        if (isDownloaded) {
            prefetchStatusById[videoId] = StreamPrefetchEntry(
                videoId = videoId,
                slotIndex = slotIndex,
                status = StreamPrefetchStatus.DOWNLOADED,
            )
            return
        }
        val cached = peek(videoId)
        if (cached != null) {
            val prev = prefetchStatusById[videoId]
            prefetchStatusById[videoId] = StreamPrefetchEntry(
                videoId = videoId,
                slotIndex = slotIndex,
                status = StreamPrefetchStatus.CACHED,
                quality = cached.quality,
                latencyMs = prev?.latencyMs,
            )
            return
        }
        val saverSnapshot = dataSaver
        val k = key(videoId, saverSnapshot)
        if (!prefetchInFlight.add(k)) {
            val cur = prefetchStatusById[videoId]
            if (cur == null) {
                prefetchStatusById[videoId] = StreamPrefetchEntry(
                    videoId = videoId,
                    slotIndex = slotIndex,
                    status = StreamPrefetchStatus.PREFETCHING,
                )
            }
            return
        }
        prefetchStatusById[videoId] = StreamPrefetchEntry(
            videoId = videoId,
            slotIndex = slotIndex,
            status = StreamPrefetchStatus.PREFETCHING,
        )
        scope.launch {
            val t0 = System.currentTimeMillis()
            try {
                val resolved = resolveInternal(videoId, isPrefetch = true)
                val dt = (System.currentTimeMillis() - t0).coerceAtLeast(0L)
                prefetchStatusById[videoId] = StreamPrefetchEntry(
                    videoId = videoId,
                    slotIndex = slotIndex,
                    status = StreamPrefetchStatus.CACHED,
                    quality = resolved.quality,
                    latencyMs = dt,
                )
            } catch (e: Exception) {
                val dt = (System.currentTimeMillis() - t0).coerceAtLeast(0L)
                prefetchStatusById[videoId] = StreamPrefetchEntry(
                    videoId = videoId,
                    slotIndex = slotIndex,
                    status = StreamPrefetchStatus.FAILED,
                    latencyMs = dt,
                    error = e.message?.take(80) ?: e.javaClass.simpleName,
                )
            } finally {
                prefetchInFlight.remove(k)
                publishPrefetchSnapshot()
            }
        }
    }

    private fun publishPrefetchSnapshot(): List<StreamPrefetchEntry> {
        val snap = currentUpcomingPrefetchSnapshot()
        QueueHealthMonitor.recordStreamPrefetch(snap)
        return snap
    }

    /** Instant 0ms cache lookup for already-fetched related tracks. */
    fun peekRelated(videoId: String): List<Song>? = relatedCache[videoId]

    /** Passive lookup of YT Music /next continuation stats recorded for [videoId]. */
    fun peekNextStats(videoId: String): YouTubeMusicInnertube.NextRadioFetchStats? =
        YouTubeMusicInnertube.peekNextStats(videoId)

    /** Proactively warms related song candidates in background so Queue / Autoplay responds instantly. */
    fun prefetchRelated(song: Song) {
        if (!isValidVideoId(song.id) || relatedCache[song.id] != null) return
        scope.launch { runCatching { related(song.id, seedHint = song) } }
    }

    /**
     * Blocking network call. The quality is read once, at the start, and the whole lookup uses
     * that snapshot. Concurrent calls for one song and quality share a single lookup.
     */
    fun resolve(videoId: String): Resolved = resolveInternal(videoId, isPrefetch = false)

    fun resolve(videoId: String, songHint: Song?): Resolved {
        if (songHint != null) rememberSongHint(songHint)
        return resolveInternal(videoId, isPrefetch = false)
    }

    internal fun resolveInternal(videoId: String, isPrefetch: Boolean): Resolved {
        if (!isValidVideoId(videoId)) throw IOException("Invalid video id")
        val saver = dataSaver
        val stallThreshold = streamResolveStallThresholdMsForTest ?: STREAM_RESOLVE_STALL_THRESHOLD_MS
        peek(videoId, saver)?.let { cached ->
            if (!isPrefetch) {
                QueueHealthMonitor.recordStreamResolve(
                    videoId = videoId,
                    cacheHit = true,
                    durationMs = 0L,
                    succeeded = true,
                    stallThresholdMs = stallThreshold,
                )
                DiagnosticsLogger.i("StreamPrefetch", "HIT videoId=$videoId (${cached.quality})")
            }
            return cached
        }
        val k = key(videoId, saver)
        val startTime = System.currentTimeMillis()
        var clientName = "Unknown"
        val mine = CompletableFuture<Resolved>()
        val existing = inFlightResolves.putIfAbsent(k, mine)
        if (existing != null) {
            return try {
                val shared = existing.get(15_000L, TimeUnit.MILLISECONDS)
                if (!isPrefetch) {
                    val waitedMs = (System.currentTimeMillis() - startTime).coerceAtLeast(0L)
                    QueueHealthMonitor.recordStreamResolve(
                        videoId = videoId,
                        cacheHit = true,
                        durationMs = waitedMs,
                        succeeded = true,
                        stallThresholdMs = stallThreshold,
                    )
                }
                shared
            } catch (ex: ExecutionException) {
                throw (ex.cause ?: ex)
            }
        }
        try {
            peek(videoId, saver)?.let { cachedHit ->
                mine.complete(cachedHit)
                if (!isPrefetch) {
                    val waitedMs = (System.currentTimeMillis() - startTime).coerceAtLeast(0L)
                    QueueHealthMonitor.recordStreamResolve(
                        videoId = videoId,
                        cacheHit = true,
                        durationMs = waitedMs,
                        succeeded = true,
                        stallThresholdMs = stallThreshold,
                    )
                }
                return cachedHit
            }
            val testProvider = resolveProviderForTest
            var fullError: Throwable? = null
            val resolved = if (testProvider != null) {
                clientName = "TestResolver"
                testProvider(videoId)
            } else {
                val failedClients = failedClientsFor(videoId)
                val hint = songHintsById[videoId]
                // Native JioSaavn song id (`js_<id>`): direct instant 320 kbps stream; if unavailable,
                // fall back via YouTube Music search into the YouTube cascade instead of throwing immediately.
                if (JioSaavnSource.isJioSaavnId(videoId)) {
                    clientName = "JioSaavn (Direct 320K)"
                    val direct = JioSaavnSource.resolveById(videoId, dataSaver = saver)
                    if (direct != null) {
                        direct
                    } else {
                        val fallbackYtId = hint?.let { h ->
                            val q = "${h.title} ${h.artist}".trim()
                            if (q.isBlank()) null else {
                                runCatching {
                                    YouTubeMusicInnertube.searchSongs(q, limit = 5, relaxed = true)
                                        .firstOrNull { !JioSaavnSource.isJioSaavnId(it.id) && it.id.isNotBlank() }
                                        ?.id
                                }.getOrNull()
                            }
                        }
                        if (fallbackYtId != null) {
                            clientName = "JioSaavn->YT Fallback"
                            DiagnosticsLogger.w("StreamResolver", "JioSaavn direct unavailable for $videoId; falling back to yt=$fallbackYtId")
                            fetchFastOrNull(fallbackYtId, saver)
                                ?: runCatching { fetchInnertubeFallback(fallbackYtId, saver) }.getOrNull()
                                ?: runCatching { fetchFull(fallbackYtId, saver) }
                                    .onFailure { fullError = it }
                                    .getOrNull()
                                ?: throw (fullError ?: IOException("JioSaavn and YouTube fallback unavailable for $videoId"))
                        } else {
                            throw IOException("JioSaavn stream unavailable for $videoId")
                        }
                    }
                } else {
                val isFastAllowed = fastPathAllowed(videoId) && CLIENT_VISIONOS !in failedClients
                // Unified complementary order (zero conflict, zero racing):
                //   Tier 1: JioSaavn direct 320 kbps CDN (exact title+artist+duration match; 0% YouTube 403)
                //   Tier 2: YouTube fallback (ANDROID_VR -> NewPipeExtractor -> VisionOS; Step 3 403 experiment)
                (if (hint != null && JioSaavnSource.CLIENT_JIOSAAVN !in failedClients) {
                    clientName = "JioSaavn (320K)"
                    runCatching {
                        JioSaavnSource.resolve(
                            videoId = videoId,
                            title = hint.title,
                            artist = hint.artist,
                            durationSec = hint.durationSec.toInt(),
                            dataSaver = saver,
                        )
                    }.getOrNull()
                } else null) ?: (if (CLIENT_ANDROID_VR !in failedClients) {
                    clientName = "InnerTube (ANDROID_VR)"
                    runCatching { fetchInnertubeFallback(videoId, saver) }.getOrNull()
                } else null) ?: (if (CLIENT_NEWPIPE !in failedClients) {
                    clientName = "NewPipeExtractor (Full)"
                    runCatching { fetchFull(videoId, saver) }
                        .onFailure { fullError = it }
                        .getOrNull()
                } else null) ?: (if (isFastAllowed) {
                    clientName = "VisionOS (Fast)"
                    fetchFastOrNull(videoId, saver)
                } else null) ?: (run {
                    if (failedClients.isNotEmpty()) {
                        failedClientsByVideo.remove(videoId)
                        clientName = "ANDROID_VR/NewPipe (Retry)"
                        runCatching { fetchInnertubeFallback(videoId, saver) }.getOrNull()
                            ?: runCatching { fetchFull(videoId, saver) }
                                .onFailure { fullError = it }
                                .getOrNull()
                            ?: fetchFastOrNull(videoId, saver)
                    } else null
                }) ?: throw (fullError ?: IOException("No playable audio stream for $videoId"))
                }
            }
            cache[k] = resolved
            val duration = (System.currentTimeMillis() - startTime).coerceAtLeast(0L)
            DiagnosticsLogger.i("StreamResolver", "Resolved videoId=$videoId client=${resolved.clientId} quality=${resolved.quality} ms=$duration")
            LastErrorTracker.lastResolvedVideoId = videoId
            LastErrorTracker.lastResolvedClient = clientName
            LastErrorTracker.lastResolveDurationMs = duration
            if (!isPrefetch) {
                QueueHealthMonitor.recordStreamResolve(
                    videoId = videoId,
                    cacheHit = false,
                    durationMs = duration,
                    succeeded = true,
                    stallThresholdMs = stallThreshold,
                )
            }
            mine.complete(resolved)
            return resolved
        } catch (e: Exception) {
            mine.completeExceptionally(e)
            val duration = (System.currentTimeMillis() - startTime).coerceAtLeast(0L)
            if (!isPrefetch) {
                QueueHealthMonitor.recordStreamResolve(
                    videoId = videoId,
                    cacheHit = false,
                    durationMs = duration,
                    succeeded = false,
                    errorDetail = e.message?.take(80),
                    stallThresholdMs = stallThreshold,
                )
            }
            LastErrorTracker.record(
                error = e,
                videoId = videoId,
                clientUsed = clientName,
                resolveDurationMs = duration
            )
            throw e
        } finally {
            inFlightResolves.remove(k, mine)
        }
    }

    /**
     * Songs YouTube Music & YouTube relate to this one (hybrid InnerTube + NewPipeExtractor).
     * Returns in <1s typically by returning immediately when InnerTube /next + Related tab yields
     * >= 8 distinct verified studio songs, and running fallback sources in parallel under a strict ceiling.
     */
    fun related(videoId: String, seedHint: Song? = null): List<Song> =
        relatedWithContinuation(videoId = videoId, seedHint = seedHint, loadNextPage = false)

    /**
     * Fetches related tracks for [videoId] and, when [loadNextPage] is true and a /next
     * `nextRadioContinuationData` token is available, pages subsequent chunks into the rolling cache.
     */
    @Volatile
    internal var nextRadioPageProviderForTest: ((videoId: String, continuationToken: String?) -> YouTubeMusicInnertube.NextRadioPage)? = null

    internal fun clearRelatedCacheForTest() {
        relatedCache.clear()
        nextContinuationTokens.clear()
    }

    private fun fetchNextRadioPageInternal(
        videoId: String,
        continuationToken: String? = null,
    ): YouTubeMusicInnertube.NextRadioPage {
        nextRadioPageProviderForTest?.let { return it(videoId, continuationToken) }
        return YouTubeMusicInnertube.fetchNextRadioPage(videoId, continuationToken)
    }

    fun relatedWithContinuation(
        videoId: String,
        seedHint: Song? = null,
        loadNextPage: Boolean = false,
        minRawCandidates: Int = 60,
        maxContinuationPages: Int = 3,
    ): List<Song> {
        if (!isValidVideoId(videoId)) return emptyList()
        if (!loadNextPage) {
            relatedCache[videoId]?.let { return it }
        }
        val relKey = "$videoId|$loadNextPage"
        val mine = CompletableFuture<List<Song>>()
        val existingFuture = inFlightRelated.putIfAbsent(relKey, mine)
        if (existingFuture != null) {
            return runCatching { existingFuture.get(10_000L, TimeUnit.MILLISECONDS) }
                .getOrDefault(relatedCache[videoId].orEmpty())
        }
        try {
            fun isDistinctFromSeed(seed: Song?, cand: Song): Boolean {
                if (cand.id == videoId) return false
                if (seed == null) return true
                return !com.velvet.app.recommendation.identity.RecordingIdentityResolver.isSameCompositionTitle(seed, cand)
            }

            val existing = relatedCache[videoId]
            if (existing != null) {
                if (loadNextPage && !nextContinuationTokens[videoId].isNullOrBlank()) {
                    val fresh = fetchContinuationPages(
                        videoId = videoId,
                        isDistinct = { cand -> isDistinctFromSeed(seedHint, cand) },
                        alreadyPresentIds = existing.mapTo(HashSet()) { it.id },
                        targetNewCount = minRawCandidates,
                        maxPages = maxContinuationPages,
                    )
                    if (fresh.isNotEmpty()) {
                        // Put freshly paged continuations first so SeedRelated take(maxCandidates) never clips to stale page1
                        val merged = (fresh + existing).distinctBy { it.id }.take(240)
                        relatedCache[videoId] = merged
                        com.velvet.app.recommendation.candidates.InstantTrackCatalog.seed(fresh)
                        mine.complete(merged)
                        return merged
                    }
                }
                mine.complete(existing)
                return existing
            }

            // 1. Primary ultra-fast path: YouTube Music InnerTube Song Radio (RDAMVM) + Related tab
            val firstPage = runCatching { fetchNextRadioPageInternal(videoId) }
                .getOrDefault(YouTubeMusicInnertube.NextRadioPage(emptyList()))
            firstPage.continuationToken?.takeIf { it.isNotBlank() }?.let { tok ->
                nextContinuationTokens[videoId] = tok
            }
            val firstFiltered = firstPage.songs
                .filter { cand -> ReleaseAudioClassifier.isPureMusicForGeneratedQueue(cand) && cand.isOriginalMusicAudio() && isDistinctFromSeed(seedHint, cand) }
                .distinctBy { it.id }

            val extraContSongs = if (
                loadNextPage &&
                firstFiltered.size < minRawCandidates &&
                !nextContinuationTokens[videoId].isNullOrBlank()
            ) {
                fetchContinuationPages(
                    videoId = videoId,
                    isDistinct = { cand -> isDistinctFromSeed(seedHint, cand) },
                    alreadyPresentIds = firstFiltered.mapTo(HashSet()) { it.id },
                    targetNewCount = (minRawCandidates - firstFiltered.size).coerceAtLeast(0),
                    maxPages = maxContinuationPages,
                )
            } else {
                emptyList()
            }

            val innertubeRelated = (firstFiltered + extraContSongs).distinctBy { it.id }.take(240)
            val innertubeVerified = innertubeRelated.count {
                it.isTopicRelease || (it.isYouTubeMusicCatalog && it.hasSquareArtwork)
            }
            if (innertubeVerified >= 6) {
                relatedCache[videoId] = innertubeRelated
                com.velvet.app.recommendation.candidates.InstantTrackCatalog.seed(innertubeRelated)
                mine.complete(innertubeRelated)
                return innertubeRelated
            }

            // 2. Parallel supplement when InnerTube radio panel was sparse (< 6 verified distinct tracks)
            val parallelStartMs = System.currentTimeMillis()
            val streamInfoFuture = CompletableFuture.supplyAsync(
                { runCatching { YouTube.streamInfo(videoId) }.getOrNull() },
                relatedFallbackExecutor,
            )
            val seedArtistHint = seedHint?.artist?.removeSuffix(" - Topic")?.trim().orEmpty()
            val catalogSearchFuture: CompletableFuture<List<Song>>? = if (seedArtistHint.isNotBlank()) {
                CompletableFuture.supplyAsync(
                    { runCatching { YouTubeMusicInnertube.searchSongs("$seedArtistHint songs") }.getOrDefault(emptyList()) },
                    relatedFallbackExecutor,
                )
            } else {
                null
            }

            val info = runCatching { streamInfoFuture.get(2_200L, TimeUnit.MILLISECONDS) }.getOrNull()
            val effectiveSeed = seedHint ?: info?.let { runCatching { YouTube.songFrom(it) }.getOrNull() }
            val newPipeRelated = info?.relatedItems
                ?.mapNotNull { (it as? StreamInfoItem)?.toSong() }
                ?.filter { ReleaseAudioClassifier.isPureMusicForGeneratedQueue(it) && it.isOriginalMusicAudio() && isDistinctFromSeed(effectiveSeed, it) }
                ?.sortedByDescending { it.preferredMusicSource || it.isTopicRelease }
                .orEmpty()

            val remainingBudgetMs = (2_400L - (System.currentTimeMillis() - parallelStartMs)).coerceAtLeast(180L)
            val catalogSongs = runCatching {
                catalogSearchFuture?.get(remainingBudgetMs, TimeUnit.MILLISECONDS)
            }.getOrNull().orEmpty().filter {
                ReleaseAudioClassifier.isPureMusicForGeneratedQueue(it) && it.isOriginalMusicAudio() && isDistinctFromSeed(effectiveSeed, it)
            }

            val finalRelated = (innertubeRelated + newPipeRelated + catalogSongs)
                .filter { isDistinctFromSeed(effectiveSeed, it) }
                .distinctBy { it.id }

            if (finalRelated.isNotEmpty()) {
                relatedCache[videoId] = finalRelated
                com.velvet.app.recommendation.candidates.InstantTrackCatalog.seed(finalRelated)
            }
            mine.complete(finalRelated)
            return finalRelated
        } catch (t: Throwable) {
            mine.completeExceptionally(t)
            throw t
        } finally {
            inFlightRelated.remove(relKey, mine)
        }
    }

    private fun fetchContinuationPages(
        videoId: String,
        isDistinct: (Song) -> Boolean,
        alreadyPresentIds: MutableSet<String>,
        targetNewCount: Int,
        maxPages: Int,
    ): List<Song> {
        if (maxPages <= 0) return emptyList()
        val accumulated = ArrayList<Song>()
        var pagesFetched = 0
        while (pagesFetched < maxPages && accumulated.size < targetNewCount) {
            val token = nextContinuationTokens[videoId]?.takeIf { it.isNotBlank() } ?: break
            val nextPage = runCatching { fetchNextRadioPageInternal(videoId, token) }.getOrNull()
            if (nextPage == null) {
                nextContinuationTokens.remove(videoId)
                break
            }
            val fresh = nextPage.songs.filter { cand ->
                ReleaseAudioClassifier.isPureMusicForGeneratedQueue(cand) &&
                    cand.isOriginalMusicAudio() &&
                    isDistinct(cand) &&
                    alreadyPresentIds.add(cand.id)
            }
            accumulated.addAll(fresh)
            val nextToken = nextPage.continuationToken
            if (!nextToken.isNullOrBlank() && nextToken != token && nextPage.songs.isNotEmpty()) {
                nextContinuationTokens[videoId] = nextToken
            } else {
                nextContinuationTokens.remove(videoId)
                break
            }
            if (fresh.isEmpty()) break
            pagesFetched++
        }
        return accumulated
    }

    /** Drops a stream that failed to play (both qualities) and marks its client failed for 5 min. */
    /**
     * Step 2: Removes cached resolved links (and JioSaavn media cache) WITHOUT marking the client
     * as failed, so a single expired 403/410 URL refreshes cleanly on the same source first.
     */
    fun refreshSameSource(videoId: String) {
        cache.remove(key(videoId, false))
        cache.remove(key(videoId, true))
        JioSaavnSource.invalidate(videoId)
        prefetchStatusById.remove(videoId)
        publishPrefetchSnapshot()
    }

    fun invalidate(videoId: String) {
        val failed = listOfNotNull(cache.remove(key(videoId, false)), cache.remove(key(videoId, true)))
        JioSaavnSource.invalidate(videoId)
        prefetchStatusById.remove(videoId)
        publishPrefetchSnapshot()
        failed.forEach { markClientFailed(videoId, it.clientId) }
        // Only disable/pause VISIONOS when a VISIONOS stream actually failed — NEVER on a JioSaavn or NewPipe failure!
        if (failed.any { it.clientId == CLIENT_VISIONOS } && fullOnly[videoId] == null) {
            fullOnly[videoId] = true
            if (fastPlaybackFailures.incrementAndGet() >= 2) pauseFastPath()
        }
    }

    private fun fastPathAllowed(videoId: String) =
        !forceFullExtractor && fullOnly[videoId] == null && System.currentTimeMillis() >= fastPausedUntilMs

    private fun pauseFastPath() {
        fastPausedUntilMs = System.currentTimeMillis() + FAST_PATH_PAUSE_MS
        fastPlaybackFailures.set(0)
        fastLookupFailuresInARow.set(0)
    }

    // ---------------------------------------------------------------- fast path

    private fun fetchFastOrNull(videoId: String, saver: Boolean): Resolved? = try {
        fetchFast(videoId, saver).also { fastLookupFailuresInARow.set(0) }
    } catch (e: Exception) {
        // if the fast lookup itself keeps failing (YouTube changed something), stop paying for it
        if (fastLookupFailuresInARow.incrementAndGet() >= 3) pauseFastPath()
        null
    }

    private fun fetchFast(videoId: String, saver: Boolean): Resolved {
        val cpn = YoutubeParsingHelper.generateContentPlaybackNonce()
        val response = YoutubeStreamHelper.getVisionOsPlayerResponse(
            NewPipe.getPreferredContentCountry(), NewPipe.getPreferredLocalization(), videoId, cpn,
        )
        val status = response.getObject("playabilityStatus").getString("status")
        if (status != null && !status.equals("OK", ignoreCase = true)) throw IOException("Not playable: $status")
        if (response.getObject("videoDetails").getString("videoId") != videoId) throw IOException("Wrong video")

        val formats = response.getObject("streamingData").getArray("adaptiveFormats")
        val audio = (0 until formats.size).mapNotNull { formats.getObject(it) }
            .filter { it.getString("mimeType", "").startsWith("audio/") && it.has("url") }
            // the default language track, and not YouTube's dynamic-range-compressed copy
            .filter { !it.has("audioTrack") || it.getObject("audioTrack").getBoolean("audioIsDefault", true) }
        val preferred = audio.filterNot { it.getBoolean("isDrc", false) }.ifEmpty { audio }
        // one malformed format shouldn't sink the others
        val candidates = preferred.mapNotNull { runCatching { candidate(videoId, it, cpn) }.getOrNull() }
        val best = pick(candidates, saver) ?: throw IOException("No audio formats")
        return resolved(best, fast = true, clientId = CLIENT_VISIONOS)
    }

    private fun candidate(videoId: String, format: JsonObject, cpn: String): Candidate {
        val mime = format.getString("mimeType", "")
        val url = YoutubeJavaScriptPlayerManager.getUrlWithThrottlingParameterDeobfuscated(videoId, format.getString("url")) +
            "&" + YoutubeParsingHelper.CPN + "=" + cpn
        val bitrate = maxOf(format.getInt("averageBitrate", 0), format.getInt("bitrate", 0))
        return Candidate(
            url, bitrate / 1000, mime.contains("opus"), mime.startsWith("audio/mp4"),
            itag = format.getInt("itag", 0), drc = format.getBoolean("isDrc", false),
        )
    }

    // ---------------------------------------------------------------- full extractor (fallback)

    private fun fetchFull(videoId: String, saver: Boolean): Resolved {
        val info = YouTube.streamInfo(videoId)
        val progressive = info.audioStreams.filter {
            it.deliveryMethod == DeliveryMethod.PROGRESSIVE_HTTP && it.isUrl
        }
        // skip dubbed / audio-description tracks when the original is available
        val original = progressive
            .filter { it.audioTrackType == null || it.audioTrackType == AudioTrackType.ORIGINAL }
            .ifEmpty { progressive }
        val candidates = original.filterNot { isDrc(it) }.ifEmpty { original }.map {
            Candidate(
                it.content,
                maxOf(it.averageBitrate, it.bitrate) / 1000,
                it.codec?.contains("opus", ignoreCase = true) == true,
                it.format == MediaFormat.M4A,
                itag = it.itag,
                drc = isDrc(it),
            )
        }
        val best = pick(candidates, saver) ?: throw IOException("No playable audio stream for $videoId")
        return resolved(best, fast = false, clientId = CLIENT_NEWPIPE)
    }

    private fun isDrc(stream: AudioStream) =
        stream.itagItem?.isDrc == true || stream.content.contains("drc%3D1") || stream.content.contains("drc=1")

    // ---------------------------------------------------------------- shared

    private fun resolved(c: Candidate, fast: Boolean, clientId: String): Resolved {
        val label = qualityLabel(c)
        com.velvet.app.diagnostics.DiagnosticsLogger.i(
            "PERF-DEBUG",
            "AudioOnly stream selected: $label itag=${c.itag} client=$clientId",
        )
        return Resolved(
            url = c.url,
            headers = headersFor(c.url),
            expiresAtMs = expiryOf(c.url),
            quality = label,
            rendition = "${c.itag}${if (c.drc) "d" else ""}",
            fast = fast,
            clientId = clientId,
        )
    }

    /** Highest bitrate (Opus wins ties), or the lowest in data-saver mode. */
    internal fun <T> pickBest(items: List<T>, saver: Boolean, kbps: (T) -> Int, opus: (T) -> Boolean): T? {
        val order = compareBy<T>({ kbps(it) }, { if (opus(it)) 1 else 0 })
        return if (saver) items.minWithOrNull(order) else items.maxWithOrNull(order)
    }

    private fun pick(candidates: List<Candidate>, saver: Boolean): Candidate? =
        pickBest(candidates, saver, { it.kbps }, { it.opus })

    private fun fetchInnertubeFallback(videoId: String, saver: Boolean): Resolved {
        val items = YouTubeMusicInnertube.fetchPlayerAudioFallback(videoId)
        if (items.isEmpty()) throw IOException("InnerTube fallback found no playable audio stream for $videoId")
        val nonDrc = items.filterNot { it.drc }.ifEmpty { items }
        val best = pickBest(nonDrc, saver, { it.kbps }, { it.opus })
            ?: throw IOException("No suitable audio candidate in InnerTube fallback for $videoId")
        val candidate = Candidate(best.url, best.kbps, best.opus, best.m4a, best.itag, best.drc)
        return Resolved(
            url = best.url,
            headers = best.headers,
            expiresAtMs = expiryOf(best.url),
            quality = qualityLabel(candidate),
            rendition = "${best.itag}${if (best.drc) "d" else ""}",
            fast = false,
            clientId = CLIENT_ANDROID_VR,
        )
    }

    private fun qualityLabel(c: Candidate): String {
        val codec = when {
            c.opus -> "OPUS"
            c.m4a -> "AAC"
            else -> "AUDIO"
        }
        return if (c.kbps > 0) "$codec ${c.kbps}K" else codec
    }

    // Mirrors what NewPipe's player sends: each YouTube client's stream URLs only work
    // with that client's user agent.
    internal fun headersFor(url: String): Map<String, String> = when {
        YoutubeParsingHelper.isVisionOsStreamingUrl(url) ->
            mapOf("User-Agent" to YoutubeParsingHelper.getVisionOsUserAgent(null))
        YoutubeParsingHelper.isWebStreamingUrl(url) -> mapOf(
            "User-Agent" to YtDownloader.USER_AGENT,
            "Origin" to "https://www.youtube.com",
            "Referer" to "https://www.youtube.com/",
        )
        else -> mapOf("User-Agent" to YtDownloader.USER_AGENT)
    }

    private fun expiryOf(url: String): Long {
        val expireSec = Regex("""[?&]expire=(\d+)""").find(url)?.groupValues?.get(1)?.toLongOrNull()
        val now = System.currentTimeMillis()
        return if (expireSec != null) expireSec * 1000 - 5 * 60_000 else now + 3 * 3600_000
    }

    private const val CLIENT_ANDROID_VR = "ANDROID_VR"
    private const val CLIENT_NEWPIPE = "NEWPIPE"
    private const val CLIENT_VISIONOS = "VISIONOS"
    private const val FAILED_CLIENT_TTL_MS = 5 * 60_000L
    private const val FAST_PATH_PAUSE_MS = 10 * 60_000L
}
