package com.velvet.app

import android.app.Application
import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.os.Handler
import android.os.Looper
import coil3.ImageLoader
import coil3.PlatformContext
import coil3.SingletonImageLoader
import coil3.disk.DiskCache
import coil3.disk.directory
import coil3.memory.MemoryCache
import coil3.network.okhttp.OkHttpNetworkFetcherFactory
import coil3.request.crossfade
import com.velvet.app.data.Backups
import com.velvet.app.data.Downloads
import com.velvet.app.data.Library
import com.velvet.app.data.StreamResolver
import com.velvet.app.data.YtDownloader
import com.velvet.app.data.isOriginalMusicAudio
import com.velvet.app.data.isPureMusic
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import org.schabi.newpipe.extractor.NewPipe
import org.schabi.newpipe.extractor.localization.ContentCountry
import org.schabi.newpipe.extractor.localization.Localization
import java.util.Locale
import java.util.concurrent.TimeUnit

class VelvetApp : Application(), SingletonImageLoader.Factory {
    lateinit var library: Library
        private set
    lateinit var downloads: Downloads
        private set
    lateinit var backups: Backups
        private set
    lateinit var http: OkHttpClient
        private set
    lateinit var httpImages: OkHttpClient
        private set

    val sessionHistory = com.velvet.app.playback.SessionHistory(200)
    val recommendationEventRepo by lazy {
        com.velvet.app.recommendation.events.RecommendationEventRepository(
            backend = com.velvet.app.recommendation.events.AndroidSqliteEventBackend(this),
        )
    }
    val eventRecorder by lazy {
        com.velvet.app.recommendation.events.EventRecorder(recommendationEventRepo)
    }
    val trackFeatureRepository by lazy {
        com.velvet.app.recommendation.features.TrackFeatureRepository()
    }
    val userProfileRepository by lazy {
        com.velvet.app.recommendation.profile.DefaultUserProfileRepository(
            eventRepository = recommendationEventRepo,
            libraryDataProvider = { library.data.value },
            builder = com.velvet.app.recommendation.profile.TasteProfileBuilder(trackFeatureRepository),
        )
    }

    val libraryIndex by lazy {
        com.velvet.app.recommendation.candidates.LibraryIndex(trackFeatureRepository)
    }

    /** Learned similarity graph. See recommendation/graph/CoPlayGraph.kt. */
    val coPlayGraph: com.velvet.app.recommendation.graph.CoPlayGraph by lazy {
        com.velvet.app.recommendation.graph.CoPlayGraph()
    }

    private val coPlayGraphScope = CoroutineScope(SupervisorJob() + Dispatchers.IO.limitedParallelism(1))
    private val coPlayGraphJson = kotlinx.serialization.json.Json { ignoreUnknownKeys = true }
    private val coPlayGraphMutations = java.util.concurrent.atomic.AtomicInteger(0)
    private val graphFile get() = java.io.File(filesDir, "co_play_graph.json")

    private val coPlayGraphSerializer =
        kotlinx.serialization.builtins.ListSerializer(com.velvet.app.recommendation.graph.GraphEdge.serializer())

    fun loadCoPlayGraph() {
        runCatching {
            if (!graphFile.exists()) return
            val edges = coPlayGraphJson.decodeFromString(coPlayGraphSerializer, graphFile.readText())
            coPlayGraph.import(edges)
        }
    }

    fun saveCoPlayGraph() {
        runCatching {
            val tmp = java.io.File(filesDir, "co_play_graph.json.tmp")
            val bytes = coPlayGraphJson.encodeToString(coPlayGraphSerializer, coPlayGraph.export())
                .toByteArray(Charsets.UTF_8)
            java.io.FileOutputStream(tmp).use { out ->
                out.write(bytes)
                out.flush()
                runCatching { out.fd.sync() }
            }
            try {
                java.nio.file.Files.move(
                    tmp.toPath(),
                    graphFile.toPath(),
                    java.nio.file.StandardCopyOption.REPLACE_EXISTING,
                    java.nio.file.StandardCopyOption.ATOMIC_MOVE,
                )
            } catch (_: Exception) {
                tmp.copyTo(graphFile, overwrite = true)
                tmp.delete()
            }
        }
    }

    fun saveCoPlayGraphAsync() {
        coPlayGraphScope.launch { saveCoPlayGraph() }
    }

    private fun maybeSaveCoPlayGraphAsync() {
        if (coPlayGraphMutations.incrementAndGet() % 50 == 0) {
            saveCoPlayGraphAsync()
        }
    }

    private fun wireCoPlayLearning(queueManager: com.velvet.app.playback.PlayerQueueManager) {
        queueManager.lastKnownPositionProvider = {
            com.velvet.app.ui.PlayerConnection.currentPositionMs()
        }
        queueManager.onTrackTransition = { fromId, toId, playedMs, durationMs ->
            coPlayGraph.recordPlayback(
                fromId = fromId,
                toId = toId,
                completionRatio = if (durationMs > 0L) playedMs.toDouble() / durationMs else 0.0,
                skipped = playedMs < 30_000L,
            )
            maybeSaveCoPlayGraphAsync()
        }
    }

    val recommendationEngine: com.velvet.app.recommendation.engine.DefaultRecommendationEngine by lazy {
        // Fast native YT Music InnerTube first (~200-350ms), bounded NewPipe supplement only when sparse.
        val searchSongsProvider: suspend (String) -> List<com.velvet.app.data.Song> = { query ->
            val itSongs = runCatching { com.velvet.app.data.YouTubeMusicInnertube.searchSongs(query) }
                .getOrDefault(emptyList())
            val npSongs = if (itSongs.size < 4) {
                kotlinx.coroutines.withTimeoutOrNull(750L) {
                    runCatching {
                        com.velvet.app.data.YouTube.Search(query, com.velvet.app.data.YouTube.FILTER_SONGS)
                            .loadNext()
                            .filterIsInstance<com.velvet.app.data.BrowseItem.SongItem>()
                            .map { it.song }
                    }.getOrDefault(emptyList())
                }.orEmpty()
            } else emptyList()
            (itSongs + npSongs).distinctBy { it.id }
        }
        val sources = listOf(
            com.velvet.app.recommendation.candidates.InstantTrackCatalogCandidateSource(
                extraSongsProvider = { libraryIndex.snapshot.allVerifiedSongs },
                featureRepository = trackFeatureRepository,
            ),
            com.velvet.app.recommendation.candidates.SeedRelatedCandidateSource(
                relatedProvider = { seed ->
                    runCatching {
                        StreamResolver.relatedWithContinuation(
                            videoId = seed.id,
                            seedHint = seed,
                            loadNextPage = true,
                            minRawCandidates = 24,
                            maxContinuationPages = 1,
                        )
                    }.getOrDefault(emptyList()).also { related ->
                        // Every YouTube Music radio panel is a free "these belong together" label.
                        // Record the panel the extractor already returned, in its own order.
                        if (related.isNotEmpty()) {
                            coPlayGraph.recordRadioPanel(
                                seedId = seed.id,
                                orderedTargets = related.map { it.id },
                            )
                            maybeSaveCoPlayGraphAsync()
                        }
                    }
                },
            ),
            com.velvet.app.recommendation.candidates.SameReleaseCandidateSource(
                releaseTracksProvider = searchSongsProvider,
            ),
            com.velvet.app.recommendation.candidates.ArtistCatalogueCandidateSource(
                artistTracksProvider = { artist ->
                    val queryArtist = if (
                        artist.contains(',') ||
                        artist.contains('&') ||
                        artist.contains("feat", ignoreCase = true)
                    ) {
                        com.velvet.app.playback.normalizePrimaryArtist(artist).ifBlank { artist }
                    } else {
                        artist
                    }
                    searchSongsProvider("$queryArtist songs")
                },
            ),
            com.velvet.app.recommendation.candidates.CollaboratorCandidateSource(
                artistTracksProvider = { artist -> searchSongsProvider("$artist songs") },
            ),
            com.velvet.app.recommendation.candidates.GenreLanguageNeighbourSource(
                querySearchProvider = searchSongsProvider,
            ),
            com.velvet.app.recommendation.candidates.LibraryTrackCandidateSource(
                libraryTracksProvider = {
                    val data = library.data.value
                    data.liked + data.playlists.flatMap { it.songs }
                },
                featureRepository = trackFeatureRepository,
            ),
            com.velvet.app.recommendation.candidates.SessionMomentumCandidateSource(
                recentSessionSongsProvider = { library.data.value.recent.take(50) },
                featureRepository = trackFeatureRepository,
            ),
            com.velvet.app.recommendation.candidates.AudioNeighbourCandidateSource(enabled = false),
            com.velvet.app.recommendation.candidates.SearchIntentCandidateSource(
                querySearchProvider = searchSongsProvider,
            ),
        )
        com.velvet.app.recommendation.engine.DefaultRecommendationEngine(
            candidatePoolBuilder = com.velvet.app.recommendation.candidates.CandidatePoolBuilder(
                sources = sources,
                featureRepository = trackFeatureRepository,
                perSourceTimeoutMs = 2_200L,
                overallDeadlineMs = 2_500L,
                enableEarlyQuorum = true,
                earlyQuorumMinCandidates = 18,
                earlyQuorumGraceMs = 180L,
            ),
            userProfileRepository = userProfileRepository,
            featureRepository = trackFeatureRepository,
            coPlayGraphProvider = { coPlayGraph },
        )
    }

    val radioSessionManager by lazy {
        com.velvet.app.recommendation.modes.RadioSessionManager()
    }

    val homeRecommendationComposer by lazy {
        com.velvet.app.recommendation.home.HomeRecommendationComposer(
            engine = recommendationEngine,
            featureRepository = trackFeatureRepository,
            profileRepository = userProfileRepository,
        )
    }

    val rollingCandidatePool by lazy {
        com.velvet.app.recommendation.candidates.RollingCandidatePool()
    }

    val autoplayRefillCoordinator by lazy {
        com.velvet.app.recommendation.engine.AutoplayRefillCoordinator(
            engine = recommendationEngine,
            policy = com.velvet.app.recommendation.engine.RefillPolicy(
                targetUpcomingBuffer = com.velvet.app.recommendation.engine.RunwayPolicy.TARGET_AHEAD,
                lowWatermarkTrigger = com.velvet.app.recommendation.engine.RunwayPolicy.REFILL_BELOW,
                refillBatchSize = com.velvet.app.recommendation.engine.RunwayPolicy.MAX_BATCH,
                minCooldownMs = 300L,
            ),
            featureRepository = trackFeatureRepository,
            rollingPool = rollingCandidatePool,
            userProfileRepository = userProfileRepository,
            urgentFallbackProvider = { anchor, snap, excludedIds ->
                val profile = kotlinx.coroutines.withTimeoutOrNull(180L) {
                    runCatching { userProfileRepository.getSnapshot(sessionId = snap.radioSessionId) }.getOrNull()
                }
                val seedPool = (
                    StreamResolver.peekRelated(anchor.id).orEmpty() +
                        com.velvet.app.recommendation.candidates.InstantTrackCatalog.snapshot()
                    ).distinctBy { it.id }
                libraryIndex.findSimilarFromIndex(
                    seed = anchor,
                    excludedIds = excludedIds,
                    excludedRecIds = excludedIds,
                    preferredLanguageIds = snap.preferredLanguageIds,
                    allowArtistHeavy = snap.isArtistRadioActive,
                    extraPool = seedPool,
                    limit = com.velvet.app.recommendation.engine.RunwayPolicy.MIN_BATCH,
                    allowMixedLanguages = snap.allowMixedLanguages,
                    artistLanguageMap = snap.artistLanguageMap,
                    tasteSnapshot = profile,
                    recentSessionSongs = snap.historySongs.takeLast(50),
                )
            },
        )
    }

    val runwayController by lazy {
        com.velvet.app.recommendation.engine.RunwayController(
            coordinator = autoplayRefillCoordinator,
            libraryIndex = libraryIndex,
            featureRepository = trackFeatureRepository,
            directYtmRadioProvider = { seed ->
                // Direct Song Radio (RDAMVM{id}, params="wAEB8gECeAE%3D",
                // AUTOMIX_SETTING_NORMAL, playlistPanelVideoWrapperRenderer unwrap, audio-only preference)
                val radioTracks = runCatching {
                    com.velvet.app.search.VelvetBrowse.radio(
                        videoId = seed.id,
                        limit = 28,
                    )
                }.getOrDefault(emptyList())
                if (radioTracks.size >= 10) {
                    radioTracks
                } else {
                    val directClone = runCatching {
                        com.velvet.app.data.YouTubeMusicInnertube.fetchDirectAutoplayClone(
                            videoId = seed.id,
                            minCount = 22,
                            seedTitle = seed.title,
                            seedArtist = seed.artist,
                        )
                    }.getOrDefault(emptyList())
                    val merged = (radioTracks + directClone).distinctBy { it.id }
                    if (merged.size >= 10) {
                        merged
                    } else {
                        val related = runCatching {
                            StreamResolver.relatedWithContinuation(
                                videoId = seed.id,
                                seedHint = seed,
                                loadNextPage = true,
                                minRawCandidates = 20,
                                maxContinuationPages = 1,
                            )
                        }.getOrDefault(emptyList())
                        (merged + related).distinctBy { it.id }
                    }
                }
            },
        )
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    override fun onCreate() {
        super.onCreate()
        instance = this
        com.velvet.app.diagnostics.DiagnosticsLogger.attachLogDirectory(java.io.File(filesDir, "diagnostics"))
        com.velvet.app.diagnostics.CrashHandler.install(java.io.File(filesDir, "crash"))
        com.velvet.app.playback.CoverArtCache.attachDirectory(filesDir)
        com.velvet.app.data.Lyrics.attachCacheDir(cacheDir)
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            com.velvet.app.engine.EngineSongCache.deleteLegacyMedia2Once(this@VelvetApp)
        }

        val sharedPool = okhttp3.ConnectionPool(12, 5, TimeUnit.MINUTES)
        http = OkHttpClient.Builder()
            .connectionPool(sharedPool)
            .dispatcher(okhttp3.Dispatcher().apply {
                maxRequests = 32
                maxRequestsPerHost = 10
            })
            .connectTimeout(12, TimeUnit.SECONDS)
            .readTimeout(20, TimeUnit.SECONDS)
            .writeTimeout(20, TimeUnit.SECONDS)
            .callTimeout(45, TimeUnit.SECONDS)
            .retryOnConnectionFailure(true)
            .build()
        httpImages = http.newBuilder()
            .dispatcher(okhttp3.Dispatcher().apply {
                maxRequests = 24
                maxRequestsPerHost = 8
            })
            .callTimeout(25, TimeUnit.SECONDS)
            .build()
        library = Library(filesDir)
        // Interface/display metadata follows the device system locale. Music listening languages
        // are CONTENT preferences and must never change the language of the app or its metadata.
        NewPipe.init(
            YtDownloader(http),
            com.velvet.app.data.AppDisplayLocale.newPipeLocalization,
            com.velvet.app.data.AppDisplayLocale.newPipeContentCountry,
        )
        library.onRecommendationAction = { hook ->
            when (hook) {
                is com.velvet.app.data.LibraryActionHook.LikeToggled ->
                    eventRecorder.recordLikeChanged(hook.song, hook.isNowLiked)
                is com.velvet.app.data.LibraryActionHook.PlaylistSongChanged ->
                    eventRecorder.recordPlaylistMembershipChanged(hook.playlistId, hook.song, hook.added)
                com.velvet.app.data.LibraryActionHook.SearchesCleared ->
                    eventRecorder.clearSearchIntentHistory()
                com.velvet.app.data.LibraryActionHook.ListenEventsCleared ->
                    eventRecorder.clearAllEvents()
            }
        }
        downloads = Downloads(this, http, library)
        backups = Backups(this, library)

        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            loadCoPlayGraph()
            if (library.loadedCleanly) {
                runCatching {
                    recommendationEventRepo.migrateLegacyListenEventsIfNeeded(library.data.value.listenEvents)
                    recommendationEventRepo.pruneOldEvents()
                }
            }
            // Keep in-memory & on-disk event stores bounded during long sessions (Chunk B — B1)
            while (isActive) {
                delay(30 * 60 * 1000L)
                runCatching { recommendationEventRepo.pruneOldEvents() }
            }
        }

        CoroutineScope(SupervisorJob() + Dispatchers.Main).launch {
            library.data.map { it.dataSaver }.distinctUntilChanged().collect { StreamResolver.dataSaver = it }
        }
        var lastLangLearningDigest = ""
        @OptIn(kotlinx.coroutines.FlowPreview::class)
        CoroutineScope(SupervisorJob() + Dispatchers.IO.limitedParallelism(1)).launch {
            library.data.debounce(500L).collect { data ->
                runCatching {
                    libraryIndex.updateIncremental(data)
                    val langDigest = "${data.liked.size}:${data.playlists.sumOf { it.resolvedSongs.size }}:${data.listenEvents.size}"
                    if (langDigest != lastLangLearningDigest) {
                        lastLangLearningDigest = langDigest
                        val updatedMap = com.velvet.app.recommendation.vibe.ArtistLanguageMap.learnFromLibrary(data)
                        library.updateArtistLanguageMap(updatedMap)
                    }
                }
            }
        }

        CoroutineScope(SupervisorJob() + Dispatchers.Main).launch {
            library.data.map { it.autoplay }.distinctUntilChanged().drop(1).collect { enabled ->
                if (enabled) {
                    com.velvet.app.ui.PlayerConnection.onAutoplayToggledOn()
                } else {
                    com.velvet.app.ui.PlayerConnection.onAutoplayToggledOff()
                }
            }
        }

        runCatching {
            val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            if (cm != null) {
                val lostSinceLastAvailable = java.util.concurrent.atomic.AtomicBoolean(false)
                val mainHandler = Handler(Looper.getMainLooper())
                val req = NetworkRequest.Builder()
                    .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                    .build()
                cm.registerNetworkCallback(req, object : ConnectivityManager.NetworkCallback() {
                    override fun onLost(network: Network) {
                        lostSinceLastAvailable.set(true)
                    }

                    override fun onAvailable(network: Network) {
                        if (lostSinceLastAvailable.compareAndSet(true, false)) {
                            mainHandler.post {
                                com.velvet.app.ui.PlayerConnection.onNetworkRegained()
                            }
                        }
                    }
                })
            }
        }

        wireCoPlayLearning(com.velvet.app.ui.PlayerConnection.queueManager)
        if (library.data.value.autoUpdateCheck) {
            com.velvet.app.data.UpdateCheckJobService.schedule(this)
        }
    }

    // Artwork URLs never change, so keep images cached aggressively in memory and on disk
    override fun newImageLoader(context: PlatformContext): ImageLoader = ImageLoader.Builder(context)
        .components {
            add(OkHttpNetworkFetcherFactory(callFactory = { httpImages }))
        }
        .crossfade(120)
        .memoryCache { MemoryCache.Builder().maxSizePercent(context, 0.20).build() }
        .diskCache { DiskCache.Builder().directory(cacheDir.resolve("images")).maxSizeBytes(200L * 1024 * 1024).build() }
        .build()

    @Suppress("DEPRECATION")
    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (level >= TRIM_MEMORY_UI_HIDDEN) {
            CoroutineScope(Dispatchers.IO).launch {
                runCatching { library.flushBlocking() }
                runCatching { saveCoPlayGraph() }
            }
        }
        if (level >= TRIM_MEMORY_BACKGROUND || level >= TRIM_MEMORY_RUNNING_LOW) {
            runCatching {
                SingletonImageLoader.get(this).memoryCache?.clear()
            }
            runCatching {
                com.velvet.app.data.YouTubeMusicInnertube.clearSessionCaches()
            }
            runCatching {
                com.velvet.app.data.LyricsTranslator.clearCache()
            }
            com.velvet.app.diagnostics.DiagnosticsLogger.i(
                "PERF-DEBUG",
                "onTrimMemory level=$level flushed state & cleared Coil + InnerTube/VelvetBrowse caches",
            )
        }
    }

    companion object {
        lateinit var instance: VelvetApp
            private set

        val library: Library get() = instance.library
        val downloads: Downloads get() = instance.downloads
        val backups: Backups get() = instance.backups
        val http: OkHttpClient get() = instance.http
        val sessionHistory: com.velvet.app.playback.SessionHistory get() = instance.sessionHistory
        val recommendationEventRepo: com.velvet.app.recommendation.events.RecommendationEventRepository
            get() = instance.recommendationEventRepo
        val eventRecorder: com.velvet.app.recommendation.events.EventRecorder
            get() = instance.eventRecorder
        val trackFeatureRepository: com.velvet.app.recommendation.features.TrackFeatureRepository
            get() = instance.trackFeatureRepository
        val userProfileRepository: com.velvet.app.recommendation.profile.UserProfileRepository
            get() = instance.userProfileRepository
        val recommendationEngine: com.velvet.app.recommendation.engine.DefaultRecommendationEngine
            get() = instance.recommendationEngine
        val radioSessionManager: com.velvet.app.recommendation.modes.RadioSessionManager
            get() = instance.radioSessionManager
        val homeRecommendationComposer: com.velvet.app.recommendation.home.HomeRecommendationComposer
            get() = instance.homeRecommendationComposer
        val libraryIndex: com.velvet.app.recommendation.candidates.LibraryIndex
            get() = instance.libraryIndex
        val autoplayRefillCoordinator: com.velvet.app.recommendation.engine.AutoplayRefillCoordinator
            get() = instance.autoplayRefillCoordinator
        val runwayController: com.velvet.app.recommendation.engine.RunwayController
            get() = instance.runwayController

        fun eventRecorderOrNull(): com.velvet.app.recommendation.events.EventRecorder? =
            if (::instance.isInitialized) runCatching { instance.eventRecorder }.getOrNull() else null

        fun recommendationEngineOrNull(): com.velvet.app.recommendation.engine.DefaultRecommendationEngine? =
            if (::instance.isInitialized) runCatching { instance.recommendationEngine }.getOrNull() else null

        fun radioSessionManagerOrNull(): com.velvet.app.recommendation.modes.RadioSessionManager? =
            if (::instance.isInitialized) runCatching { instance.radioSessionManager }.getOrNull() else null

        fun runwayControllerOrNull(): com.velvet.app.recommendation.engine.RunwayController? =
            if (::instance.isInitialized) runCatching { instance.runwayController }.getOrNull() else null

        fun homeRecommendationComposerOrNull(): com.velvet.app.recommendation.home.HomeRecommendationComposer? =
            if (::instance.isInitialized) runCatching { instance.homeRecommendationComposer }.getOrNull() else null

        fun saveCoPlayGraphOrNull() {
            if (::instance.isInitialized) runCatching { instance.saveCoPlayGraphAsync() }
        }
    }
}
