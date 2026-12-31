package com.velvet.app.ui

import android.app.Application
import android.content.Context
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.velvet.app.ui.home.homeDynamicSections
import coil3.compose.AsyncImage
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.sp
import com.velvet.app.R
import com.velvet.app.data.ContextRecentsManager
import com.velvet.app.data.Playlist
import com.velvet.app.data.RecentItem
import com.velvet.app.data.RecentType
import com.velvet.app.data.thumbSized
import com.velvet.app.recommendation.identity.ReleaseAudioClassifier
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.isActive
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Settings
import com.velvet.app.data.ArtistRef
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.pulltorefresh.PullToRefreshDefaults
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.velvet.app.VelvetApp
import com.velvet.app.data.AlbumRef
import com.velvet.app.data.BrowseItem
import com.velvet.app.data.LanguageLocaleConfig
import com.velvet.app.data.Song
import com.velvet.app.data.YouTube
import com.velvet.app.data.charts.ChartCountries
import com.velvet.app.data.charts.ChartRepository
import com.velvet.app.data.charts.ChartResult
import com.velvet.app.data.charts.asSong
import com.velvet.app.data.homePlaylists
import com.velvet.app.playback.SongIdentity
import com.velvet.app.recommendation.home.buildMoreForYouQueryPool
import com.velvet.app.recommendation.home.buildMoreForYouSignature
import com.velvet.app.recommendation.home.filterMadeForYouSeeds
import com.velvet.app.recommendation.home.filterMoreForYouAlbums
import com.velvet.app.recommendation.home.selectMoreForYouQueries
import com.velvet.app.recommendation.home.TrendingFeedPolicy
import com.velvet.app.recommendation.identity.RecordingIdentityResolver
import com.velvet.app.recommendation.model.PlaybackAttribution
import com.velvet.app.recommendation.model.RecommendationMode
import com.velvet.app.recommendation.model.RecommendationSurface
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import java.util.Locale
import java.util.UUID
import java.util.concurrent.TimeUnit

private const val SPEED_DIAL_COLUMNS = 3
private const val SPEED_DIAL_PAGE_SIZE = SPEED_DIAL_COLUMNS * SPEED_DIAL_COLUMNS
private const val SPEED_DIAL_PAGES = 2
private const val SPEED_DIAL_TOTAL = SPEED_DIAL_PAGE_SIZE * SPEED_DIAL_PAGES

class HomeViewModel(application: Application) : AndroidViewModel(application) {
    val listState = LazyListState()

    var quickPicks by mutableStateOf<List<Song>>(emptyList())
        private set
    var trending by mutableStateOf<List<Song>>(emptyList())
        private set
    var moreForYou by mutableStateOf<List<AlbumRef>>(emptyList())
        private set
    var featuredForYou by mutableStateOf<List<AlbumRef>>(emptyList())
        private set
    var mixSeeds by mutableStateOf<List<Song>>(emptyList())
        private set
    var speedDial by mutableStateOf<List<Song>>(emptyList())
        private set
    var jumpBackIn by mutableStateOf<List<Song>>(emptyList())
        private set
    var becauseYouListenedTitle by mutableStateOf<String?>(null)
        private set
    var becauseYouListenedTracks by mutableStateOf<List<Song>>(emptyList())
        private set
    var isRefreshingFeed by mutableStateOf(false)
        private set
    var surveySeeds by mutableStateOf<List<Song>>(emptyList())
        private set
    var trendingState by mutableStateOf<ChartResult>(ChartResult.Loading)
        private set

    private val chartRepository = ChartRepository(application.filesDir)
    private var chartJob: Job? = null

    private var historyIds = emptyList<String>()
    private var loadedTasteKey: String? = null
    private var loadedTrendingSignature: String? = null
    private var loadedMoreSignature: String? = null
    private var lastMoreLoadedAtMs: Long = 0L
    private var attemptedMoreSignature: String? = null
    private var lastMoreAttemptAtMs: Long = 0L
    private var moreForYouNeedsRetry: Boolean = false
    private var moreForYouSpin: Int = 0
    private var loadedFeaturedSignature: String? = null
    private var lastFeaturedLoadedAtMs: Long = 0L
    private var attemptedFeaturedSignature: String? = null
    private var lastFeaturedAttemptAtMs: Long = 0L
    private var featuredSpin: Int = 0
    private var lastDerivedKey: String? = null
    private var lastPersonalizedFetchedAtMs: Long = 0L
    private var quickPicksJob: Job? = null
    private var becauseJob: Job? = null
    private var trendingJob: Job? = null
    private var moreForYouJob: Job? = null
    private var featuredForYouJob: Job? = null
    private var derivedJob: Job? = null
    private val feedPrefs by lazy {
        application.getSharedPreferences("home_feed", Context.MODE_PRIVATE)
    }

    init {
        viewModelScope.launch {
            val libSnapshot = VelvetApp.library.data.value
            val locale = Locale.getDefault().toLanguageTag()
            val expectedTasteKey = onboardingTasteKey(libSnapshot)
            val bucket = TrendingFeedPolicy.bucket(System.currentTimeMillis())
            val expectedSignature = TrendingFeedPolicy.signature(
                locale = locale,
                tasteKey = expectedTasteKey,
                languageKey = trendingLanguageKey(libSnapshot.musicLanguages),
                bucket = bucket,
            )
            val cache = withContext(Dispatchers.IO) { feedPrefs }
            val cachedBundle = withContext(Dispatchers.IO) {
                val snapshot = cache.all
                val sameLocaleAndTaste = snapshot["locale"] == locale && snapshot["taste_key"] == expectedTasteKey
                val sameTrendingCache = snapshot["trending_signature"] == expectedSignature
                val songs = if (sameTrendingCache) {
                    (snapshot["songs"] as? String)?.let { encoded ->
                        runCatching { feedJson.decodeFromString(songList, encoded) }.getOrNull()
                    }.orEmpty()
                } else emptyList()
                val sd = if (sameLocaleAndTaste) {
                    (snapshot["speed_dial_songs"] as? String)?.let { encoded ->
                        runCatching { feedJson.decodeFromString(songList, encoded) }.getOrNull()
                    }.orEmpty()
                } else emptyList()
                val seeds = if (sameLocaleAndTaste) {
                    (snapshot["survey_seeds"] as? String)?.let { encoded ->
                        runCatching { feedJson.decodeFromString(songList, encoded) }.getOrNull()
                    }.orEmpty()
                } else emptyList()
                val qp = if (sameLocaleAndTaste) {
                    (snapshot["quick_picks_songs"] as? String)?.let { encoded ->
                        runCatching { feedJson.decodeFromString(songList, encoded) }.getOrNull()
                    }.orEmpty()
                } else emptyList()
                val jbi = if (sameLocaleAndTaste) {
                    (snapshot["jump_back_in_songs"] as? String)?.let { encoded ->
                        runCatching { feedJson.decodeFromString(songList, encoded) }.getOrNull()
                    }.orEmpty()
                } else emptyList()
                val bylTitle = if (sameLocaleAndTaste) snapshot["because_listened_title"] as? String else null
                val bylSongs = if (sameLocaleAndTaste) {
                    (snapshot["because_listened_songs"] as? String)?.let { encoded ->
                        runCatching { feedJson.decodeFromString(songList, encoded) }.getOrNull()
                    }.orEmpty()
                } else emptyList()
                val ffyAlbums = (snapshot["featured_for_you_albums"] as? String)?.let { encoded ->
                    runCatching { feedJson.decodeFromString(albumList, encoded) }.getOrNull()
                }.orEmpty()
                val ffySig = snapshot["featured_for_you_sig"] as? String
                val ffyAt = snapshot["featured_for_you_at"] as? Long ?: 0L
                val pFetchedAt = snapshot["personalized_fetched_at"] as? Long ?: 0L
                CachedHomeSnapshot(
                    trending = songs,
                    speedDial = sd,
                    surveySeeds = seeds,
                    quickPicks = qp,
                    jumpBackIn = jbi,
                    becauseTitle = bylTitle,
                    becauseSongs = bylSongs,
                    featuredForYou = ffyAlbums,
                    featuredForYouSig = ffySig,
                    featuredForYouAt = ffyAt,
                    fetchedAt = snapshot["fetched_at"] as? Long ?: 0L,
                    personalizedFetchedAt = pFetchedAt,
                    sameTrendingCache = sameTrendingCache,
                )
            }

            val cached = cachedBundle.trending
            val cachedSpeedDial = cachedBundle.speedDial
            val cachedSurveySeeds = cachedBundle.surveySeeds
            val fetchedAt = cachedBundle.fetchedAt
            val sameTrendingCache = cachedBundle.sameTrendingCache
            lastPersonalizedFetchedAtMs = cachedBundle.personalizedFetchedAt

            if (cached.isNotEmpty()) trending = cached
            if (cachedSurveySeeds.isNotEmpty()) surveySeeds = cachedSurveySeeds
            if (cachedSpeedDial.isNotEmpty()) speedDial = cachedSpeedDial.take(SPEED_DIAL_TOTAL)
            if (cachedBundle.jumpBackIn.isNotEmpty()) jumpBackIn = cachedBundle.jumpBackIn
            if (cachedBundle.quickPicks.isNotEmpty()) {
                quickPicks = cachedBundle.quickPicks
            }
            if (!cachedBundle.becauseTitle.isNullOrBlank() && cachedBundle.becauseSongs.isNotEmpty()) {
                becauseYouListenedTitle = cachedBundle.becauseTitle
                becauseYouListenedTracks = cachedBundle.becauseSongs
            }
            if (cachedBundle.featuredForYou.isNotEmpty()) {
                featuredForYou = cachedBundle.featuredForYou
                loadedFeaturedSignature = cachedBundle.featuredForYouSig
                lastFeaturedLoadedAtMs = cachedBundle.featuredForYouAt
            }
            if (sameTrendingCache && cached.size >= 12) {
                loadedTasteKey = expectedTasteKey
                loadedTrendingSignature = expectedSignature
            }

            updateDerivedShelves(
                recent = libSnapshot.recent,
                liked = libSnapshot.liked,
                playlistsSongs = libSnapshot.playlists.flatMap { it.songs },
                eventCount = libSnapshot.listenEvents.size,
            )

            refreshForTaste(
                libSnapshot = libSnapshot,
                forceRefresh = cached.size < 12 || !sameTrendingCache ||
                    (System.currentTimeMillis() - fetchedAt) !in 0 until feedMaxAge,
            )
        }
    }

    private fun onboardingTasteKey(lib: com.velvet.app.data.LibraryData): String = buildString {
        append(lib.musicLanguages.map { it.trim() }.filter { it.isNotBlank() }.sorted().joinToString(","))
        append('|')
        append(lib.preferredArtists.map { it.trim() }.filter { it.isNotBlank() }.sorted().joinToString(","))
        append('|')
        append(lib.preferredGenres.map { it.trim() }.filter { it.isNotBlank() }.sorted().joinToString(","))
        append('|')
        append(lib.onboardingCompleted)
    }

    private fun trendingLanguageKey(langNames: List<String>): String =
        langNames.map { it.trim().lowercase(Locale.ROOT) }
            .filter { it.isNotBlank() }
            .distinct()
            .sorted()
            .joinToString("|")
            .ifBlank { "default" }

    fun refreshAfterOnboarding() {
        val libSnapshot = VelvetApp.library.data.value
        val expectedKey = onboardingTasteKey(libSnapshot)
        if (loadedTasteKey != expectedKey) {
            refreshForTaste(libSnapshot = libSnapshot, forceRefresh = true)
        }
        loadFor(libSnapshot.recent, forceSurveyRefresh = true)
        loadMoreForYou(
            languages = libSnapshot.musicLanguages,
            artists = libSnapshot.preferredArtists,
            genres = libSnapshot.preferredGenres,
            forceRefresh = loadedTasteKey != expectedKey,
        )
        loadFeaturedForYou(
            country = libSnapshot.country,
            languages = libSnapshot.musicLanguages,
            recent = libSnapshot.recent,
            liked = libSnapshot.liked,
            followedArtists = libSnapshot.artists,
            preferredArtists = libSnapshot.preferredArtists,
            preferredGenres = libSnapshot.preferredGenres,
            forceRefresh = loadedTasteKey != expectedKey,
        )
    }

    fun refreshForTaste(
        libSnapshot: com.velvet.app.data.LibraryData = VelvetApp.library.data.value,
        forceRefresh: Boolean = false,
    ) {
        val tKey = onboardingTasteKey(libSnapshot)
        val locale = Locale.getDefault().toLanguageTag()
        val nowMillis = System.currentTimeMillis()
        val bucket = TrendingFeedPolicy.bucket(nowMillis)
        val expectedSignature = TrendingFeedPolicy.signature(
            locale = locale,
            tasteKey = tKey,
            languageKey = trendingLanguageKey(libSnapshot.musicLanguages),
            bucket = bucket,
        )
        if (!forceRefresh && tKey == loadedTasteKey &&
            expectedSignature == loadedTrendingSignature && trending.size >= 12
        ) return
        loadedTasteKey = tKey
        loadedTrendingSignature = expectedSignature

        trendingJob?.cancel()
        trendingJob = viewModelScope.launch {
            val composer = VelvetApp.homeRecommendationComposerOrNull()
            val langs = libSnapshot.musicLanguages.mapNotNullTo(mutableSetOf(), ::mapLanguageToIso)
            val langNames = libSnapshot.musicLanguages.ifEmpty { listOf("Hindi", "English") }
            val chosenArtists = libSnapshot.preferredArtists
            val chosenGenres = libSnapshot.preferredGenres

            val (fetchedSurveySeeds, latestTrending) = withContext(Dispatchers.IO) {
                val seedTask = async {
                    if (chosenArtists.isEmpty() && chosenGenres.isEmpty()) {
                        emptyList()
                    } else {
                        val queries = buildList {
                            chosenArtists.take(4).forEach { add("$it songs") }
                            chosenGenres.take(3).forEach { genre ->
                                val langPrefix = langNames.firstOrNull().orEmpty()
                                add(if (langPrefix.isNotBlank()) "$langPrefix $genre songs" else "$genre songs")
                            }
                        }
                        queries.map { q ->
                            async {
                                runCatching {
                                    YouTube.Search(q, YouTube.FILTER_SONGS).loadNext()
                                        .filterIsInstance<BrowseItem.SongItem>()
                                        .map { it.song }
                                        .take(4)
                                }.getOrDefault(emptyList())
                            }
                        }.awaitAll().flatten().distinctBy { it.id }
                    }
                }

                val trendingTask = async {
                    val rawCharts = runCatching { YouTube.trendingMusic(langNames) }.getOrDefault(emptyList())
                    val profile = runCatching { VelvetApp.userProfileRepository.getSnapshot() }.getOrNull()
                    val artistSet = chosenArtists.map { it.trim() }.filter { it.isNotBlank() }.toSet()

                    val initialVerified = if (composer != null) {
                        composer.rankAndFilterTrending(
                            rawTrending = rawCharts,
                            preferredLanguageIds = langs,
                            preferredArtistNames = artistSet,
                            preferredGenres = chosenGenres,
                            tasteProfile = profile,
                            limit = 20,
                        )
                    } else {
                        rawCharts.rankMusic().take(20)
                    }

                    val supplementedRaw = if (initialVerified.size < 14) {
                        val suppQueries = TrendingFeedPolicy.buildSupplementQueries(
                            languages = langNames,
                            genres = chosenGenres,
                            bucket = bucket,
                        )
                        val extra = suppQueries.flatMap { q ->
                            runCatching {
                                YouTube.Search(q, YouTube.FILTER_SONGS).loadNext()
                                    .filterIsInstance<BrowseItem.SongItem>()
                                    .map { it.song }
                            }.getOrDefault(emptyList())
                        }
                        (rawCharts + extra).distinctBy { it.id }
                    } else {
                        rawCharts
                    }

                    if (composer != null) {
                        composer.rankAndFilterTrending(
                            rawTrending = supplementedRaw,
                            preferredLanguageIds = langs,
                            preferredArtistNames = artistSet,
                            preferredGenres = chosenGenres,
                            tasteProfile = profile,
                            limit = 20,
                        )
                    } else {
                        supplementedRaw.rankMusic().take(20)
                    }
                }

                val seeds = seedTask.await().let { rawSeeds ->
                    composer?.filterStrictOriginalAudio(rawSeeds) ?: rawSeeds.rankMusic()
                }
                val rankedTrends = trendingTask.await()
                val rotationSeed = expectedSignature.hashCode().toLong()
                val trends = TrendingFeedPolicy.rotateTopTracks(rankedTrends, rotationSeed)

                runCatching {
                    feedPrefs.edit().apply {
                        putString("locale", locale)
                        putString("taste_key", tKey)
                        if (trends.isNotEmpty()) {
                            putString("trending_signature", expectedSignature)
                            putString("songs", feedJson.encodeToString(songList, trends))
                            putLong("fetched_at", System.currentTimeMillis())
                        }
                        if (seeds.isNotEmpty()) {
                            putString("survey_seeds", feedJson.encodeToString(songList, seeds))
                        }
                    }.apply()
                }

                seeds to trends
            }

            if (fetchedSurveySeeds.isNotEmpty()) {
                surveySeeds = fetchedSurveySeeds
                com.velvet.app.recommendation.candidates.InstantTrackCatalog.seed(fetchedSurveySeeds)
            }
            if (latestTrending.isNotEmpty()) {
                trending = latestTrending
                com.velvet.app.recommendation.candidates.InstantTrackCatalog.seed(latestTrending)
            } else if (fetchedSurveySeeds.isNotEmpty() && trending.isEmpty()) {
                trending = fetchedSurveySeeds.take(20)
            }
            val libNow = VelvetApp.library.data.value
            updateDerivedShelves(
                recent = libNow.recent,
                liked = libNow.liked,
                playlistsSongs = libNow.playlists.flatMap { it.songs },
                eventCount = libNow.listenEvents.size,
            )
            if (libNow.recent.isEmpty() && fetchedSurveySeeds.isNotEmpty()) {
                loadFor(libNow.recent, forceSurveyRefresh = true)
            }
        }

        loadMoreForYou(
            languages = libSnapshot.musicLanguages,
            artists = libSnapshot.preferredArtists,
            genres = libSnapshot.preferredGenres,
            forceRefresh = forceRefresh,
        )
    }

    private fun mapLanguageToIso(raw: String): String? = when (raw.trim().lowercase(Locale.ROOT)) {
        "hindi" -> "hi"
        "english" -> "en"
        "punjabi" -> "pa"
        "bhojpuri" -> "bho"
        "haryanvi" -> "bgc"
        "bengali", "bangla" -> "bn"
        "tamil" -> "ta"
        "telugu" -> "te"
        "malayalam" -> "ml"
        "marathi" -> "mr"
        "gujarati" -> "gu"
        "kannada" -> "kn"
        "sanskrit" -> "sa"
        "urdu" -> "ur"
        else -> null
    }

    /** Build Quick Picks from strict verified studio recommendations anchored by listening habits or survey choices. */
    private fun collectCanonicalKeys(songs: List<Song>): Set<String> = buildSet {
        songs.forEach { s ->
            add(SongIdentity.canonicalKeyOf(s))
            add(RecordingIdentityResolver.resolve(s).canonicalRecordingId)
        }
    }

    fun manualRefresh() {
        val libSnapshot = VelvetApp.library.data.value
        val chartCountry = ChartCountries.normalize(libSnapshot.country)
        isRefreshingFeed = true
        lastPersonalizedFetchedAtMs = 0L
        com.velvet.app.data.YouTubeMusicInnertube.clearSessionCaches()
        loadChart(chartCountry)
        refreshForTaste(libSnapshot = libSnapshot, forceRefresh = true)
        loadFor(libSnapshot.recent, forceSurveyRefresh = true, bypassCache = true)
        loadFeaturedForYou(
            country = libSnapshot.country,
            languages = libSnapshot.musicLanguages,
            recent = libSnapshot.recent,
            liked = libSnapshot.liked,
            followedArtists = libSnapshot.artists,
            preferredArtists = libSnapshot.preferredArtists,
            preferredGenres = libSnapshot.preferredGenres,
            forceRefresh = true,
        )
        updateDerivedShelves(
            recent = libSnapshot.recent,
            liked = libSnapshot.liked,
            playlistsSongs = libSnapshot.playlists.flatMap { it.songs },
            eventCount = libSnapshot.listenEvents.size,
        )
        viewModelScope.launch {
            delay(700L)
            isRefreshingFeed = false
        }
    }

    fun loadFor(recent: List<Song>, forceSurveyRefresh: Boolean = false, bypassCache: Boolean = false) {
        val libData = VelvetApp.library.data.value
        val hasSurveyTaste = libData.preferredArtists.isNotEmpty() || libData.preferredGenres.isNotEmpty() || surveySeeds.isNotEmpty()
        val ids = recent.map { it.id }
        val cacheFresh = !bypassCache &&
            (System.currentTimeMillis() - lastPersonalizedFetchedAtMs) in 0 until personalizedFeedMaxAge &&
            quickPicks.size >= 8
        if (ids == historyIds && !forceSurveyRefresh && cacheFresh) return
        if (cacheFresh && ids == historyIds) return
        historyIds = ids
        quickPicksJob?.cancel()
        becauseJob?.cancel()
        if (recent.isEmpty() && !hasSurveyTaste) {
            quickPicks = emptyList()
            becauseYouListenedTitle = null
            becauseYouListenedTracks = emptyList()
            return
        }

        val played = ids.toSet()
        if (bypassCache) {
            quickPicks = quickPicks.filterNot { it.id in played }
        }

        quickPicksJob = viewModelScope.launch {
            val composer = VelvetApp.homeRecommendationComposerOrNull() ?: return@launch
            val langs = libData.musicLanguages.mapNotNullTo(mutableSetOf(), ::mapLanguageToIso)
            val excludedFromUpper = collectCanonicalKeys(speedDial + jumpBackIn)
            val resolved = withContext(Dispatchers.IO) {
                val profile = runCatching { VelvetApp.userProfileRepository.getSnapshot() }.getOrNull()
                runCatching {
                    composer.composeQuickPicks(
                        recent = recent,
                        liked = libData.liked,
                        preferredLanguageIds = langs,
                        directSearchProvider = { query ->
                            YouTube.Search(query, YouTube.FILTER_SONGS).loadNext()
                                .filterIsInstance<BrowseItem.SongItem>()
                                .map { it.song }
                        },
                        fallbackCatalog = (surveySeeds + trending).distinctBy { it.id },
                        preferredArtistNames = libData.preferredArtists.toSet(),
                        preferredGenres = libData.preferredGenres,
                        tasteProfile = profile,
                        excludedCanonicalKeys = excludedFromUpper,
                        limit = 15,
                    )
                }.getOrDefault(emptyList())
            }
            if (resolved.isNotEmpty()) {
                quickPicks = resolved
                val now = System.currentTimeMillis()
                lastPersonalizedFetchedAtMs = now
                withContext(Dispatchers.IO) {
                    runCatching {
                        feedPrefs.edit()
                            .putString("quick_picks_songs", feedJson.encodeToString(songList, resolved))
                            .putLong("personalized_fetched_at", now)
                            .apply()
                    }
                }
            }
        }

        // Independent async section loader with cross-section canonical deduplication ("Because you listened to ...")
        becauseJob = viewModelScope.launch {
            val composer = VelvetApp.homeRecommendationComposerOrNull() ?: return@launch
            val langs = libData.musicLanguages.mapNotNullTo(mutableSetOf(), ::mapLanguageToIso)
            val shelf = withContext(Dispatchers.IO) {
                val profile = runCatching { VelvetApp.userProfileRepository.getSnapshot() }.getOrNull()
                val excludedKeys = collectCanonicalKeys(speedDial + jumpBackIn + quickPicks)
                runCatching {
                    composer.composeBecauseYouListenedTo(
                        recent = recent,
                        liked = libData.liked,
                        directSearchProvider = { query ->
                            YouTube.Search(query, YouTube.FILTER_SONGS).loadNext()
                                .filterIsInstance<BrowseItem.SongItem>()
                                .map { it.song }
                        },
                        fallbackCatalog = (surveySeeds + trending).distinctBy { it.id },
                        preferredLanguageIds = langs,
                        tasteProfile = profile,
                        excludedCanonicalKeys = excludedKeys,
                        limit = 15,
                    )
                }.getOrNull()
            }
            if (shelf != null && shelf.tracks.isNotEmpty()) {
                val existingKeys = collectCanonicalKeys(speedDial + jumpBackIn + quickPicks)
                val dedupTracks = shelf.tracks.filterNot {
                    SongIdentity.canonicalKeyOf(it) in existingKeys ||
                        RecordingIdentityResolver.resolve(it).canonicalRecordingId in existingKeys
                }
                if (dedupTracks.size >= 3) {
                    becauseYouListenedTitle = shelf.title
                    becauseYouListenedTracks = dedupTracks
                    withContext(Dispatchers.IO) {
                        runCatching {
                            feedPrefs.edit()
                                .putString("because_listened_title", shelf.title)
                                .putString("because_listened_songs", feedJson.encodeToString(songList, dedupTracks))
                                .apply()
                        }
                    }
                }
            }
        }
    }

    /** Refresh More For You albums and playlists dynamically using languages, artists, genres, moods & session rotation. */
    fun loadMoreForYou(
        languages: List<String>,
        artists: List<String> = VelvetApp.library.data.value.preferredArtists,
        genres: List<String> = VelvetApp.library.data.value.preferredGenres,
        forceRefresh: Boolean = false,
    ) {
        val languageState = LanguageLocaleConfig.fromSelectedLanguages(languages)
        val langs = languageState.selectedLanguages
        val lib = VelvetApp.library.data.value
        val followedOrRecentArtists = (artists + lib.artists.map { it.name } + lib.recent.take(5).map { it.artist })
            .map { it.trim() }
            .filter { it.isNotBlank() }
            .distinct()
        val signature = buildMoreForYouSignature(langs, followedOrRecentArtists, genres)
        val now = System.currentTimeMillis()
        val successAge = now - lastMoreLoadedAtMs
        if (!forceRefresh && !moreForYouNeedsRetry && signature == loadedMoreSignature &&
            moreForYou.isNotEmpty() && successAge in 0 until moreForYouCacheMs
        ) {
            return
        }
        val attemptAge = now - lastMoreAttemptAtMs
        if (!forceRefresh && signature == attemptedMoreSignature && attemptAge in 0 until moreForYouRetryThrottleMs) {
            return
        }

        // Attempt bookkeeping is not success state: signature/timestamp/spin commit only after a non-empty fetch.
        attemptedMoreSignature = signature
        lastMoreAttemptAtMs = now
        val spin = moreForYouSpin + 1
        val seed = (now / TimeUnit.MINUTES.toMillis(2)) + spin * 31L

        moreForYouJob?.cancel()
        moreForYouJob = viewModelScope.launch(Dispatchers.IO) {
            val queryPool = buildMoreForYouQueryPool(
                languages = langs,
                genres = genres,
                artists = followedOrRecentArtists,
                seed = seed,
            )
            val selectedSpecs = selectMoreForYouQueries(queryPool, langs, seed)

            data class FetchedBucket(val albums: List<AlbumRef>, val hadRawItems: Boolean)
            val buckets = selectedSpecs.map { spec ->
                async {
                    try {
                        val rawItems = YouTube.Search(spec.query, spec.filter, languageState)
                            .loadNext(applyLanguageFilter = false)
                        FetchedBucket(
                            albums = filterMoreForYouAlbums(rawItems, languageState, spec.query).take(4),
                            hadRawItems = rawItems.isNotEmpty(),
                        )
                    } catch (e: kotlinx.coroutines.CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        FetchedBucket(albums = emptyList(), hadRawItems = false)
                    }
                }
            }.awaitAll()

            // Interleave buckets round-robin so consecutive cards showcase varied themes & genres
            val interleaved = mutableListOf<AlbumRef>()
            val maxPerBucket = buckets.maxOfOrNull { it.albums.size } ?: 0
            for (pos in 0 until maxPerBucket) {
                for (bucket in buckets) {
                    bucket.albums.getOrNull(pos)?.let { interleaved.add(it) }
                }
            }
            val finalItems = interleaved.distinctBy { it.url }
            val hadAnyRawItems = buckets.any { it.hadRawItems }
            if (finalItems.isNotEmpty()) {
                withContext(Dispatchers.Main) {
                    moreForYou = finalItems
                    loadedMoreSignature = signature
                    lastMoreLoadedAtMs = System.currentTimeMillis()
                    moreForYouSpin = spin
                    moreForYouNeedsRetry = false
                }
            } else {
                withContext(Dispatchers.Main) {
                    // Raw results that all failed the language filter must not leave wrong-language cards visible;
                    // a transport failure keeps the previous shelf and only short-throttles the retry.
                    if (hadAnyRawItems) moreForYou = emptyList()
                    moreForYouNeedsRetry = true
                }
            }
        }
    }

    /** Dynamic "Featured for you" albums driven by chosen language, region, and listening activity. */
    fun loadFeaturedForYou(
        country: String,
        languages: List<String>,
        recent: List<Song>,
        liked: List<Song>,
        followedArtists: List<ArtistRef>,
        preferredArtists: List<String>,
        preferredGenres: List<String>,
        excludeUrls: Set<String> = emptySet(),
        forceRefresh: Boolean = false,
    ) {
        val activeArtists = com.velvet.app.search.FeaturedForYou.rankActiveArtists(
            recent = recent,
            liked = liked,
            followedArtists = followedArtists,
            preferredArtists = preferredArtists,
        )
        val signature = com.velvet.app.search.FeaturedForYou.signature(
            region = country,
            languages = languages,
            activeArtists = activeArtists,
            genres = preferredGenres,
        )
        val now = System.currentTimeMillis()
        if (!forceRefresh && signature == loadedFeaturedSignature &&
            featuredForYou.isNotEmpty() && (now - lastFeaturedLoadedAtMs) in 0 until featuredForYouCacheMs
        ) {
            return
        }
        if (!forceRefresh && signature == attemptedFeaturedSignature &&
            (now - lastFeaturedAttemptAtMs) in 0 until moreForYouRetryThrottleMs
        ) {
            return
        }
        attemptedFeaturedSignature = signature
        lastFeaturedAttemptAtMs = now
        val spin = featuredSpin + 1
        val seed = (now / TimeUnit.MINUTES.toMillis(3)) + spin * 17L
        val langIsoIds = languages.mapNotNullTo(mutableSetOf(), ::mapLanguageToIso)

        featuredForYouJob?.cancel()
        featuredForYouJob = viewModelScope.launch {
            val loaded = com.velvet.app.search.FeaturedForYou.load(
                regionCode = country,
                languages = languages,
                languageIsoIds = langIsoIds,
                recent = recent,
                liked = liked,
                followedArtists = followedArtists,
                preferredArtists = preferredArtists,
                preferredGenres = preferredGenres,
                excludeUrls = excludeUrls,
                seed = seed,
                forceRefresh = forceRefresh,
                limit = 16,
            )
            if (loaded.isNotEmpty()) {
                val updatedAt = System.currentTimeMillis()
                featuredForYou = loaded
                loadedFeaturedSignature = signature
                lastFeaturedLoadedAtMs = updatedAt
                featuredSpin = spin
                withContext(Dispatchers.IO) {
                    runCatching {
                        feedPrefs.edit()
                            .putString("featured_for_you_albums", feedJson.encodeToString(albumList, loaded))
                            .putString("featured_for_you_sig", signature)
                            .putLong("featured_for_you_at", updatedAt)
                            .apply()
                    }
                }
            }
        }
    }

    /** Compute Speed Dial (both 3x3 pages atomically) and Made For You mix seeds dynamically from listening habits & history. */
    fun updateDerivedShelves(
        recent: List<Song>,
        liked: List<Song>,
        playlistsSongs: List<Song> = emptyList(),
        eventCount: Int = 0,
    ) {
        val qPicks = quickPicks
        val trend = trending
        val seeds = surveySeeds
        val libData = VelvetApp.library.data.value
        val key = buildString {
            recent.take(30).forEach { append(it.id).append(',') }
            append('|')
            liked.take(30).forEach { append(it.id).append(',') }
            append('|')
            playlistsSongs.take(30).forEach { append(it.id).append(',') }
            append('|')
            append(eventCount)
            append('|')
            append(onboardingTasteKey(libData))
            append('|')
            qPicks.take(20).forEach { append(it.id).append(',') }
            append('|')
            seeds.take(20).forEach { append(it.id).append(',') }
            append('|')
            trend.take(20).forEach { append(it.id).append(',') }
        }
        if (key == lastDerivedKey) return
        lastDerivedKey = key

        derivedJob?.cancel()
        derivedJob = viewModelScope.launch {
            val composer = VelvetApp.homeRecommendationComposerOrNull()
            val langs = libData.musicLanguages.mapNotNullTo(mutableSetOf(), ::mapLanguageToIso)
            val preferredArtistSet = libData.preferredArtists.map { it.trim() }.filter { it.isNotBlank() }.toSet()
            val preferredGenres = libData.preferredGenres
            val (computedMixes, computedSpeedDial, computedJumpBack) = withContext(Dispatchers.Default) {
                val tasteProfile = runCatching { VelvetApp.userProfileRepository.getSnapshot() }.getOrNull()
                val m = composer?.composeMadeForYouMixSeeds(
                    recent = recent,
                    liked = liked,
                    limit = 8,
                    preferredArtistNames = preferredArtistSet,
                    fallbackCatalog = (seeds + trend).distinctBy { it.id },
                    tasteProfile = tasteProfile,
                ) ?: filterMadeForYouSeeds(
                    (recent + liked + seeds).distinctBy { it.artist.lowercase() },
                    tasteProfile,
                ).take(8)
                val sd = composer?.composeSpeedDial(
                    recent = recent,
                    liked = liked,
                    quickPicks = (qPicks + seeds).distinctBy { it.id },
                    trending = trend,
                    limit = SPEED_DIAL_TOTAL,
                    playlistsSongs = playlistsSongs,
                    preferredLanguageIds = langs,
                    tasteProfile = tasteProfile,
                    preferredArtistNames = preferredArtistSet,
                    preferredGenres = preferredGenres,
                ) ?: run {
                    val userPicks = (recent + liked + playlistsSongs).distinctBy { it.id }
                        .filter { ReleaseAudioClassifier.isPureMusicForGeneratedQueue(it) }.take(4)
                    val freshDiscovery = (qPicks + seeds + trend).distinctBy { it.id }
                        .filter { fresh -> ReleaseAudioClassifier.isPureMusicForGeneratedQueue(fresh) && userPicks.none { it.id == fresh.id } }
                    (userPicks + freshDiscovery).distinctBy { it.id }.take(SPEED_DIAL_TOTAL)
                }
                val computedJumpBack = composer?.composeJumpBackIn(
                    recent = recent,
                    liked = liked,
                    playlistsSongs = playlistsSongs,
                    tasteProfile = tasteProfile,
                    excludedCanonicalKeys = collectCanonicalKeys(sd),
                    limit = 12,
                ).orEmpty()
                com.velvet.app.recommendation.candidates.InstantTrackCatalog.seed(
                    (sd + computedJumpBack + qPicks + recent + liked + trend + seeds).distinctBy { it.id },
                )
                Triple(m, sd, computedJumpBack)
            }
            mixSeeds = computedMixes
            jumpBackIn = computedJumpBack
            // Publish atomically so complete 3x3 pages aren't temporarily replaced by a smaller partial grid mid-fetch
            if (computedSpeedDial.size >= minOf(SPEED_DIAL_TOTAL, speedDial.size) || speedDial.isEmpty() || libData.onboardingCompleted) {
                speedDial = computedSpeedDial
                if (computedSpeedDial.size >= SPEED_DIAL_PAGE_SIZE) {
                    val locale = Locale.getDefault().toLanguageTag()
                    val tKey = onboardingTasteKey(libData)
                    withContext(Dispatchers.IO) {
                        runCatching {
                            feedPrefs.edit()
                                .putString("locale", locale)
                                .putString("taste_key", tKey)
                                .putString("speed_dial_songs", feedJson.encodeToString(songList, computedSpeedDial))
                                .putString("jump_back_in_songs", feedJson.encodeToString(songList, computedJumpBack))
                                .apply()
                        }
                    }
                }
            }
        }
    }

    fun loadChart(country: String) {
        chartJob?.cancel()
        chartJob = viewModelScope.launch {
            trendingState = ChartResult.Loading
            trendingState = chartRepository.getTrending(country)
        }
    }
}

private fun List<Song>.rankMusic() = distinctBy { it.id }.sortedByDescending { it.preferredMusicSource }

private data class CachedHomeSnapshot(
    val trending: List<Song>,
    val speedDial: List<Song>,
    val surveySeeds: List<Song>,
    val quickPicks: List<Song>,
    val jumpBackIn: List<Song>,
    val becauseTitle: String?,
    val becauseSongs: List<Song>,
    val featuredForYou: List<AlbumRef>,
    val featuredForYouSig: String?,
    val featuredForYouAt: Long,
    val fetchedAt: Long,
    val personalizedFetchedAt: Long,
    val sameTrendingCache: Boolean,
)

private val feedJson = Json { ignoreUnknownKeys = true }
private val songList = ListSerializer(Song.serializer())
private val albumList = ListSerializer(AlbumRef.serializer())
private val feedMaxAge = TimeUnit.MINUTES.toMillis(60)
private val personalizedFeedMaxAge = TimeUnit.MINUTES.toMillis(60)
private val moreForYouCacheMs = TimeUnit.MINUTES.toMillis(60)
private val featuredForYouCacheMs = TimeUnit.MINUTES.toMillis(60)
private val moreForYouRetryThrottleMs = 30_000L

/** A tile in the top shortcuts grid. */
private class Shortcut(val title: String, val art: @Composable () -> Unit, val open: () -> Unit)

@OptIn(ExperimentalFoundationApi::class, ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(vm: HomeViewModel) {
    val nav = LocalNav.current
    val data by VelvetApp.library.data.collectAsStateWithLifecycle()
    val recent = data.recent
    val quickPicks = vm.quickPicks
    val trending = vm.trending
    val regionTrending = vm.trendingState
    val chartCountry = remember(data.country) { ChartCountries.normalize(data.country) }
    val moreForYou = vm.moreForYou
    val featuredForYou = vm.featuredForYou
    val languages = data.musicLanguages
    val openMenu = LocalSongMenu.current

    val playlistSongs = remember(data.playlists) { data.playlists.flatMap { it.songs } }
    val eventCount = data.listenEvents.size

    val preferredArtists = data.preferredArtists
    val preferredGenres = data.preferredGenres
    val surveySeeds = vm.surveySeeds

    LaunchedEffect(chartCountry) {
        vm.loadChart(chartCountry)
    }
    LaunchedEffect(recent, preferredArtists, preferredGenres, surveySeeds) {
        vm.loadFor(recent, forceSurveyRefresh = false)
    }
    LaunchedEffect(languages, preferredArtists, preferredGenres, data.onboardingCompleted) {
        vm.refreshForTaste(data)
    }
    // Only Speed Dial & Because You Listened refresh frequently on every play.
    // More for you & Featured for you stay calm and only refresh on language/region/genre changes or 60m TTL / pull-to-refresh.
    LaunchedEffect(languages, preferredArtists, preferredGenres) {
        vm.loadMoreForYou(
            languages = languages,
            artists = preferredArtists,
            genres = preferredGenres,
        )
    }
    LaunchedEffect(chartCountry, languages, preferredArtists, preferredGenres) {
        vm.loadFeaturedForYou(
            country = chartCountry,
            languages = languages,
            recent = recent,
            liked = data.liked,
            followedArtists = data.artists,
            preferredArtists = preferredArtists,
            preferredGenres = preferredGenres,
            excludeUrls = moreForYou.mapTo(mutableSetOf()) { it.url },
        )
    }
    LaunchedEffect(recent, data.liked, playlistSongs, eventCount, quickPicks, trending, surveySeeds, languages, preferredArtists, preferredGenres) {
        vm.updateDerivedShelves(recent, data.liked, playlistSongs, eventCount)
    }

    val filteredRecents = remember(data.contextRecents, data.playlists) {
        ContextRecentsManager.filterDeletedPlaylists(data.contextRecents, data.playlists)
    }

    val primaryCommunityLang = remember(languages) {
        languages.firstOrNull().orEmpty().ifBlank { "Hindi" }
    }
    val newReleasesCards by produceState<List<com.velvet.app.search.BrowseCard>>(
        initialValue = emptyList(),
        chartCountry,
    ) {
        value = withContext(Dispatchers.IO) {
            runCatching {
                com.velvet.app.search.VelvetBrowse.newReleasesAlbums(glOverride = chartCountry)
            }.getOrDefault(emptyList())
        }
    }
    val communityPlaylistCards by produceState<List<com.velvet.app.search.BrowseCard>>(
        initialValue = emptyList(),
        primaryCommunityLang,
    ) {
        value = withContext(Dispatchers.IO) {
            runCatching {
                com.velvet.app.search.VelvetSearch.searchAll("$primaryCommunityLang music playlists").community
            }.getOrDefault(emptyList())
        }
    }
    var showNewReleasesGrid by remember { mutableStateOf(false) }
    var showTrendingTop20 by remember { mutableStateOf(false) }
    var trendingTop20Songs by remember { mutableStateOf<List<Song>>(emptyList()) }

    // Top 4 shortcut playlist tiles allocated strictly ranking-wise by recency of play:
    // 1st tile (top-left) = Very newest recently played playlist
    // 2nd tile (top-right) = 2nd newest recently played playlist
    // 3rd tile (bottom-left) = 3rd newest recently played playlist
    // 4th tile (bottom-right) = 4th newest recently played playlist
    val contextPlaylistRecents = remember(filteredRecents) {
        filteredRecents.filter { it.type == RecentType.LOCAL_PLAYLIST }.associate { it.id to it.lastPlayedAt }
    }
    val userPlaylists = remember(data.playlists, contextPlaylistRecents) {
        data.playlists
            .filter { it.songs.isNotEmpty() }
            .sortedWith(
                compareByDescending<Playlist> { p ->
                    maxOf(p.lastPlayedAt, contextPlaylistRecents[p.id] ?: 0L)
                }.thenByDescending { p ->
                    maxOf(p.createdAt, p.addedAt, p.updatedAt)
                }.thenByDescending { it.playCount }
            )
            .take(4)
    }
    val savedAlbums = data.albums.sortedByDescending { it.addedAt }
    val shortcuts = buildList {
        userPlaylists.forEach { p ->
            add(Shortcut(p.name, { PlaylistCover(p.songs, 58.dp, corner = 16.dp, customCover = p.customCover, coverMode = p.coverMode, coverRef = p.coverRef) }) { nav.open(Route.LocalPlaylist(p.id)) })
        }
        if (size < 4) {
            savedAlbums.take(4 - size).forEach { a ->
                add(Shortcut(a.title, { Artwork(a.thumb, 58.dp, corner = 16.dp, placeholder = AppIcons.Album) }) { nav.open(Route.Album(a)) })
            }
        }
    }.take(4)

    // Precomputed off Main thread inside HomeViewModel for zero tab-switch jerk
    val mixes = vm.mixSeeds
    val speedDialSongs = vm.speedDial
    val jumpBackInSongs = vm.jumpBackIn
    val becauseTitle = vm.becauseYouListenedTitle
    val becauseSongs = vm.becauseYouListenedTracks

    // Cross-section canonical deduplication guard at render time so no canonical song appears in 2 shelves
    val speedDialKeys = remember(speedDialSongs) {
        speedDialSongs.mapTo(HashSet()) { SongIdentity.canonicalKeyOf(it) }
    }
    val visibleJumpBackIn = remember(jumpBackInSongs, speedDialKeys) {
        jumpBackInSongs.filterNot { SongIdentity.canonicalKeyOf(it) in speedDialKeys }
    }
    val jumpKeys = remember(visibleJumpBackIn, speedDialKeys) {
        buildSet {
            addAll(speedDialKeys)
            visibleJumpBackIn.forEach { add(SongIdentity.canonicalKeyOf(it)) }
        }
    }
    val visibleQuickPicks = remember(quickPicks, jumpKeys) {
        quickPicks.filterNot { SongIdentity.canonicalKeyOf(it) in jumpKeys }
    }
    val quickPickKeys = remember(visibleQuickPicks, jumpKeys) {
        buildSet {
            addAll(jumpKeys)
            visibleQuickPicks.forEach { add(SongIdentity.canonicalKeyOf(it)) }
        }
    }
    val visibleBecauseSongs = remember(becauseSongs, quickPickKeys) {
        becauseSongs.filterNot { SongIdentity.canonicalKeyOf(it) in quickPickKeys }
    }

    val homeVisitRequestId = remember { UUID.randomUUID().toString() }

    val greeting = remember {
        val hour = java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY)
        when (hour) {
            in 4..11 -> "Good morning"
            in 12..16 -> "Good afternoon"
            in 17..21 -> "Good evening"
            else -> "Night vibes"
        }
    }

    val pullState = rememberPullToRefreshState()
    val pullScope = rememberCoroutineScope()
    val pullThresholdPx = with(LocalDensity.current) { 78.dp.toPx() }
    var pullDistancePx by remember { mutableFloatStateOf(0f) }
    val pullNestedScroll = remember(vm, pullThresholdPx) {
        object : NestedScrollConnection {
            override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                if (pullDistancePx > 0f && available.y < 0f) {
                    val consumedY = maxOf(available.y, -pullDistancePx)
                    pullDistancePx = (pullDistancePx + consumedY).coerceAtLeast(0f)
                    val fraction = (pullDistancePx / pullThresholdPx).coerceIn(0f, 1.35f)
                    pullScope.launch { pullState.snapTo(fraction) }
                    return Offset(0f, consumedY)
                }
                return Offset.Zero
            }

            override fun onPostScroll(
                consumed: Offset,
                available: Offset,
                source: NestedScrollSource,
            ): Offset {
                if (
                    source == NestedScrollSource.UserInput &&
                    available.y > 0f &&
                    !vm.listState.canScrollBackward &&
                    !vm.isRefreshingFeed
                ) {
                    pullDistancePx = (pullDistancePx + available.y * 0.5f)
                        .coerceIn(0f, pullThresholdPx * 1.4f)
                    val fraction = (pullDistancePx / pullThresholdPx).coerceIn(0f, 1.35f)
                    pullScope.launch { pullState.snapTo(fraction) }
                    return Offset(0f, available.y)
                }
                return Offset.Zero
            }

            override suspend fun onPostFling(consumed: Velocity, available: Velocity): Velocity {
                if (pullDistancePx >= pullThresholdPx && !vm.isRefreshingFeed) {
                    vm.manualRefresh()
                }
                pullDistancePx = 0f
                pullState.animateToHidden()
                return Velocity.Zero
            }
        }
    }

    var hasAppUpdate by remember { mutableStateOf(false) }
    var showArrangeHome by remember { mutableStateOf(false) }
    val appContext = androidx.compose.ui.platform.LocalContext.current.applicationContext
    var homeSetup by remember { mutableStateOf(com.velvet.app.ui.home.HomeSetupStore.load(appContext)) }
    var allYtmShelves by remember(data.country, data.musicLanguages) {
        mutableStateOf<List<com.velvet.app.search.BrowseShelf>>(emptyList())
    }
    var homeShelvesLoading by remember(data.country, data.musicLanguages) {
        mutableStateOf(true)
    }
    LaunchedEffect(Unit) {
        hasAppUpdate = runCatching {
            withContext(Dispatchers.IO) {
                com.velvet.app.data.ReleaseCheck.checkUpdate(
                    http = VelvetApp.http,
                    installedVersionCode = com.velvet.app.BuildConfig.VERSION_CODE,
                    currentVersionName = com.velvet.app.BuildConfig.VERSION_NAME,
                    includePrereleases = false,
                    forceRefresh = false,
                ).hasAppUpdate
            }
        }.getOrDefault(false)
    }
    LaunchedEffect(data.country, data.musicLanguages) {
        homeShelvesLoading = true
        val fetched = runCatching {
            com.velvet.app.search.VelvetBrowse.home()?.shelves.orEmpty()
                .filter { it.title.isNotBlank() && it.cards.isNotEmpty() }
        }.getOrDefault(emptyList())
        allYtmShelves = fetched
        homeShelvesLoading = false
    }

    val featured = recent.isEmpty() && PlayerConnection.current == null
    val spotlightQueue = if (featured) trending else recent
    val hero = PlayerConnection.current ?: spotlightQueue.firstOrNull()
    val chartSongs = remember(regionTrending, trending) {
        when (val st = regionTrending) {
            is ChartResult.Ready -> if (st.tracks.isNotEmpty()) st.tracks.map { it.asSong() } else trending
            else -> trending
        }
    }
    val mixesShelf = remember(allYtmShelves) {
        allYtmShelves.firstOrNull {
            val t = it.title.lowercase()
            "mix" in t || "made for you" in t
        }
    }
    // Dynamic interval-rotating seed for "Because you listened to {song}" based on listening history
    var becauseTick by remember { mutableStateOf(0) }
    LaunchedEffect(recent.isNotEmpty()) {
        if (!recent.isNotEmpty()) return@LaunchedEffect
        while (true) {
            kotlinx.coroutines.delay(45_000L)
            becauseTick++
        }
    }
    val rotatingBecauseSeed = remember(recent, becauseTick) {
        val pool = recent.take(6)
        if (pool.isEmpty()) null else pool[becauseTick % pool.size]
    }
    var rotatingBecauseSongs by remember { mutableStateOf<List<Song>>(emptyList()) }
    LaunchedEffect(rotatingBecauseSeed?.id) {
        val seed = rotatingBecauseSeed ?: run {
            rotatingBecauseSongs = emptyList()
            return@LaunchedEffect
        }
        val fetched = runCatching {
            withContext(Dispatchers.IO) {
                com.velvet.app.search.VelvetBrowse.radio(seed.id)
                    .filter { it.id != seed.id }
                    .distinctBy { it.id }
                    .take(12)
            }
        }.getOrDefault(emptyList())
        if (fetched.isNotEmpty()) rotatingBecauseSongs = fetched
    }
    val effectiveBecauseTitle = remember(rotatingBecauseSeed, becauseTitle, visibleBecauseSongs) {
        when {
            rotatingBecauseSeed != null && rotatingBecauseSongs.isNotEmpty() ->
                "Because you listened to ${rotatingBecauseSeed.title}"
            !becauseTitle.isNullOrBlank() && visibleBecauseSongs.isNotEmpty() -> becauseTitle
            else -> null
        }
    }
    val effectiveBecauseSongs = remember(rotatingBecauseSongs, visibleBecauseSongs) {
        if (rotatingBecauseSongs.isNotEmpty()) rotatingBecauseSongs else visibleBecauseSongs
    }

    // Track unique song plays to advance Speed Dial refresh epoch every 3 songs played.
    var dialPlayCount by remember { mutableStateOf(0) }
    var lastDialHeadId by remember { mutableStateOf<String?>(null) }
    val currentRecentHeadId = recent.firstOrNull()?.id
    LaunchedEffect(currentRecentHeadId) {
        if (currentRecentHeadId == null) return@LaunchedEffect
        if (lastDialHeadId == null) {
            lastDialHeadId = currentRecentHeadId
        } else if (currentRecentHeadId != lastDialHeadId) {
            lastDialHeadId = currentRecentHeadId
            dialPlayCount++
        }
    }
    val dialEpoch = com.velvet.app.ui.home.SpeedDialPlanner.epochFor(dialPlayCount)

    // Pick at most 3 recent seed tracks (0 is allowed on cold start) for the current 3-song epoch.
    val dialSeeds = remember(dialEpoch, recent.isEmpty()) {
        recent.distinctBy { SongIdentity.canonicalKeyOf(it) }
            .take(com.velvet.app.ui.home.SpeedDialPlanner.MAX_HISTORY_SEEDS)
    }
    var dialRecommendations by remember { mutableStateOf<List<Song>>(emptyList()) }
    LaunchedEffect(dialEpoch, dialSeeds.map { it.id }) {
        if (dialSeeds.isEmpty()) {
            dialRecommendations = emptyList()
            return@LaunchedEffect
        }
        val seedKeys = dialSeeds.mapTo(HashSet()) { SongIdentity.canonicalKeyOf(it) }
        val fetchedLists = withContext(Dispatchers.IO) {
            coroutineScope {
                dialSeeds.map { seed ->
                    async {
                        runCatching {
                            com.velvet.app.search.VelvetBrowse.radio(seed.id)
                                .filter { it.id != seed.id }
                                .distinctBy { it.id }
                                .take(10)
                        }.getOrDefault(emptyList())
                    }
                }.map { it.await() }
            }
        }
        val mixed = com.velvet.app.ui.home.SpeedDialPlanner.interleave(fetchedLists, excludeKeys = seedKeys)
        if (mixed.isNotEmpty()) dialRecommendations = mixed
    }

    // Smart Speed Dial: max 2-3 recent history tracks scattered in non-fixed positions,
    // remaining 15-16 slots filled with recommendations from those seeds.
    val dynamicSpeedDialSongs = remember(dialSeeds, dialRecommendations, speedDialSongs, chartSongs, dialEpoch) {
        com.velvet.app.ui.home.SpeedDialPlanner.compose(
            recentSeeds = dialSeeds,
            recommendations = dialRecommendations,
            fallback = (speedDialSongs + chartSongs),
            epoch = dialEpoch,
            maxHistory = com.velvet.app.ui.home.SpeedDialPlanner.MAX_HISTORY_SEEDS,
            targetSize = SPEED_DIAL_TOTAL,
        )
    }

    // Quick Play banner carousel (capped at 10)
    val quickPlaySongs = remember(visibleQuickPicks, chartSongs, dynamicSpeedDialSongs) {
        (visibleQuickPicks + chartSongs + dynamicSpeedDialSongs)
            .distinctBy { SongIdentity.canonicalKeyOf(it) }
            .take(HOME_SHELF_LIMIT)
    }

    // Dedicated Community playlists shelf (from YTM home OR communityPlaylistCards fallback)
    val dedicatedCommunityCards = remember(allYtmShelves, communityPlaylistCards) {
        val fromHome = allYtmShelves.firstOrNull {
            val t = it.title.lowercase()
            "community" in t
        }?.cards.orEmpty()
        (fromHome + communityPlaylistCards)
            .distinctBy { it.stableKey }
            .take(HOME_SHELF_LIMIT)
    }

    val otherShelves = remember(allYtmShelves, mixesShelf, newReleasesCards, featuredForYou) {
        val base = allYtmShelves.filter {
            it !== mixesShelf && "community" !in it.title.lowercase()
        }.toMutableList()
        val hasNewReleases = base.any { it.title.equals("New releases", ignoreCase = true) }
        if (!hasNewReleases && newReleasesCards.isNotEmpty()) {
            base += com.velvet.app.search.BrowseShelf(
                title = "New releases",
                cards = newReleasesCards.distinctBy { it.stableKey }.take(HOME_SHELF_LIMIT),
            )
        }
        if (featuredForYou.isNotEmpty() && base.none { it.title.equals("Featured for you", ignoreCase = true) }) {
            base += com.velvet.app.search.BrowseShelf(
                title = "Featured for you",
                cards = featuredForYou.map { album ->
                    com.velvet.app.search.BrowseCard(
                        title = album.title,
                        subtitle = album.subtitle,
                        thumb = album.thumb,
                        round = false,
                        target = com.velvet.app.search.BrowseTarget.AlbumTarget(album),
                    )
                },
            )
        }
        base
    }
    val dynamicHomeData = remember(
        shortcuts,
        hero,
        spotlightQueue,
        featured,
        data.showHomeNowPlayingCard,
        quickPlaySongs,
        dynamicSpeedDialSongs,
        homeVisitRequestId,
        effectiveBecauseTitle,
        effectiveBecauseSongs,
        dedicatedCommunityCards,
        chartSongs,
        chartCountry,
        data.artists,
        mixesShelf,
        visibleJumpBackIn,
        otherShelves,
        homeShelvesLoading,
    ) {
        val trendingTitle = if (chartCountry.isNotBlank()) "Trending 20 $chartCountry" else "Trending 20"
        com.velvet.app.ui.home.HomeDynamicData(
            shortcuts = shortcuts.map { s ->
                com.velvet.app.ui.home.HomePlaylistShortcut(
                    title = s.title,
                    art = s.art,
                    open = s.open,
                )
            },
            cdSong = hero,
            cdQueue = spotlightQueue,
            cdFeatured = featured,
            showCdCard = data.showHomeNowPlayingCard,
            quickPlaySongs = quickPlaySongs,
            speedDialSongs = dynamicSpeedDialSongs,
            homeVisitRequestId = homeVisitRequestId,
            becauseTitle = effectiveBecauseTitle,
            becauseSongs = effectiveBecauseSongs,
            communityCards = dedicatedCommunityCards,
            trendingSongs = chartSongs.take(TRENDING_TOP_LIMIT),
            trendingTitle = trendingTitle,
            followedArtists = data.artists,
            mixesShelf = mixesShelf,
            forgottenSongs = visibleJumpBackIn,
            fromArtistsCards = emptyList(),
            shelves = otherShelves,
            isLoading = homeShelvesLoading,
        )
    }
    val allHomeParts = remember(dynamicHomeData) {
        com.velvet.app.ui.home.buildDynamicHomeParts(dynamicHomeData)
    }
    val openHomeCard: (com.velvet.app.search.BrowseCard) -> Unit = { card ->
        when (val t = card.target) {
            is com.velvet.app.search.BrowseTarget.AlbumTarget -> nav.open(Route.Album(t.album))
            is com.velvet.app.search.BrowseTarget.PlaylistTarget -> nav.open(Route.Album(t.playlist))
            is com.velvet.app.search.BrowseTarget.ArtistTarget -> nav.open(Route.Artist(t.artist))
            is com.velvet.app.search.BrowseTarget.SongTarget -> PlayerConnection.playSimilarSongs(t.song)
        }
    }
    val longPressHomeCard: (com.velvet.app.search.BrowseCard) -> Unit = { card ->
        when (val t = card.target) {
            is com.velvet.app.search.BrowseTarget.SongTarget -> openMenu(SongMenuRequest(t.song))
            is com.velvet.app.search.BrowseTarget.AlbumTarget -> nav.open(Route.Album(t.album))
            is com.velvet.app.search.BrowseTarget.PlaylistTarget -> nav.open(Route.Album(t.playlist))
            is com.velvet.app.search.BrowseTarget.ArtistTarget -> nav.open(Route.Artist(t.artist))
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .nestedScroll(pullNestedScroll),
    ) {
    LazyColumn(
        state = vm.listState,
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(bottom = 24.dp),
    ) {
        item(key = "velvet-heading") {
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(start = 20.dp, end = 20.dp, top = 14.dp, bottom = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_velvet_logo),
                    contentDescription = "VELVET Logo",
                    tint = Color.Unspecified,
                    modifier = Modifier.size(46.dp),
                )
                Spacer(Modifier.width(14.dp))
                Text(
                    "VELVET",
                    style = MaterialTheme.typography.headlineMedium.copy(
                        fontFamily = SacrificeFont,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 1.sp,
                    ),
                    color = velvetColors.text,
                    modifier = Modifier.weight(1f),
                )
                // History clock icon button immediately to the left of Settings opens played songs history
                PanelIconButton(AppIcons.History, "Listening history") { nav.open(Route.History) }
                Spacer(Modifier.width(8.dp))
                Box(contentAlignment = Alignment.TopEnd) {
                    PanelIconButton(Icons.Default.Settings, if (hasAppUpdate) "Settings (Update available)" else "Settings") {
                        nav.open(Route.Settings)
                    }
                    if (hasAppUpdate) {
                        Box(
                            modifier = Modifier
                                .padding(top = 5.dp, end = 5.dp)
                                .size(9.dp)
                                .clip(CircleShape)
                                .background(Color(0xFFEF4444)),
                        )
                    }
                }
            }
        }

        item(key = "greeting") {
            Text(
                greeting,
                style = MaterialTheme.typography.titleMedium,
                color = velvetColors.muted,
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 2.dp),
            )
        }

        homeDynamicSections(
            data = dynamicHomeData,
            allParts = allHomeParts,
            setup = homeSetup,
            onOpenCard = openHomeCard,
            onLongPressCard = longPressHomeCard,
            onOpenArtist = { artist -> nav.open(Route.Artist(artist)) },
            onOpenTrendingTop20 = { list ->
                trendingTop20Songs = list
                showTrendingTop20 = true
            },
            onPlayTrending = { index ->
                val q = dynamicHomeData.trendingSongs
                if (q.isNotEmpty()) {
                    PlayerConnection.play(
                        songs = q,
                        startIndex = index.coerceIn(0, q.lastIndex),
                        attribution = PlaybackAttribution(
                            surface = RecommendationSurface.HOME_SONG_RAIL,
                            mode = RecommendationMode.HOME_SONGS,
                            requestId = homeVisitRequestId,
                            shelfId = "trending_region",
                            resultPosition = index,
                        ),
                    )
                }
            },
            onPlayQuickPlay = { index ->
                val q = dynamicHomeData.quickPlaySongs
                if (q.isNotEmpty()) {
                    val song = q[index.coerceIn(0, q.lastIndex)]
                    PlayerConnection.play(
                        songs = listOf(song),
                        startIndex = 0,
                        attribution = PlaybackAttribution(
                            surface = RecommendationSurface.HOME_SONG_RAIL,
                            mode = RecommendationMode.HOME_SONGS,
                            requestId = homeVisitRequestId,
                            shelfId = "quick_play",
                            resultPosition = index,
                        ),
                    )
                }
            },
            onPlayBecause = { index ->
                val q = dynamicHomeData.becauseSongs
                if (q.isNotEmpty()) {
                    val song = q[index.coerceIn(0, q.lastIndex)]
                    PlayerConnection.play(
                        songs = listOf(song),
                        startIndex = 0,
                        attribution = PlaybackAttribution(
                            surface = RecommendationSurface.HOME_SONG_RAIL,
                            mode = RecommendationMode.HOME_SONGS,
                            requestId = homeVisitRequestId,
                            shelfId = "because_you_listened",
                            resultPosition = index,
                        ),
                    )
                }
            },
            onOpenNewReleases = if (newReleasesCards.isNotEmpty()) ({ showNewReleasesGrid = true }) else null,
            onArrange = { showArrangeHome = true },
        )
    }
    PullToRefreshDefaults.Indicator(
        state = pullState,
        isRefreshing = vm.isRefreshingFeed,
        modifier = Modifier.align(Alignment.TopCenter),
        color = velvetColors.accent,
        containerColor = velvetColors.raised,
    )
    val reduceAnim = LocalReduceAnimations.current
    androidx.compose.animation.AnimatedVisibility(
        visible = showNewReleasesGrid,
        enter = if (reduceAnim) androidx.compose.animation.EnterTransition.None else (
            androidx.compose.animation.fadeIn(androidx.compose.animation.core.tween(220, easing = androidx.compose.animation.core.FastOutSlowInEasing)) +
                androidx.compose.animation.slideInVertically(androidx.compose.animation.core.tween(260, easing = androidx.compose.animation.core.FastOutSlowInEasing)) { it / 14 } +
                androidx.compose.animation.scaleIn(androidx.compose.animation.core.tween(260, easing = androidx.compose.animation.core.FastOutSlowInEasing), initialScale = 0.96f)
            ),
        exit = if (reduceAnim) androidx.compose.animation.ExitTransition.None else (
            androidx.compose.animation.fadeOut(androidx.compose.animation.core.tween(180, easing = androidx.compose.animation.core.FastOutSlowInEasing)) +
                androidx.compose.animation.slideOutVertically(androidx.compose.animation.core.tween(200, easing = androidx.compose.animation.core.FastOutSlowInEasing)) { it / 16 } +
                androidx.compose.animation.scaleOut(androidx.compose.animation.core.tween(200, easing = androidx.compose.animation.core.FastOutSlowInEasing), targetScale = 0.97f)
            ),
    ) {
        NewReleasesFullGridOverlay(
            cards = newReleasesCards,
            onBack = { showNewReleasesGrid = false },
            onOpenAlbum = { album ->
                showNewReleasesGrid = false
                nav.open(Route.Album(album))
            },
        )
    }
    androidx.compose.animation.AnimatedVisibility(
        visible = showTrendingTop20,
        enter = if (reduceAnim) androidx.compose.animation.EnterTransition.None else (
            androidx.compose.animation.fadeIn(androidx.compose.animation.core.tween(220, easing = androidx.compose.animation.core.FastOutSlowInEasing)) +
                androidx.compose.animation.slideInVertically(androidx.compose.animation.core.tween(260, easing = androidx.compose.animation.core.FastOutSlowInEasing)) { it / 14 } +
                androidx.compose.animation.scaleIn(androidx.compose.animation.core.tween(260, easing = androidx.compose.animation.core.FastOutSlowInEasing), initialScale = 0.96f)
            ),
        exit = if (reduceAnim) androidx.compose.animation.ExitTransition.None else (
            androidx.compose.animation.fadeOut(androidx.compose.animation.core.tween(180, easing = androidx.compose.animation.core.FastOutSlowInEasing)) +
                androidx.compose.animation.slideOutVertically(androidx.compose.animation.core.tween(200, easing = androidx.compose.animation.core.FastOutSlowInEasing)) { it / 16 } +
                androidx.compose.animation.scaleOut(androidx.compose.animation.core.tween(200, easing = androidx.compose.animation.core.FastOutSlowInEasing), targetScale = 0.97f)
            ),
    ) {
        TrendingTop20Overlay(
            songs = trendingTop20Songs,
            country = chartCountry,
            onBack = { showTrendingTop20 = false },
            onPlay = { index ->
                PlayerConnection.play(
                    songs = trendingTop20Songs.take(TRENDING_TOP_LIMIT),
                    startIndex = index,
                    attribution = PlaybackAttribution(
                        surface = RecommendationSurface.HOME_SONG_RAIL,
                        mode = RecommendationMode.HOME_SONGS,
                        requestId = homeVisitRequestId,
                        shelfId = "trending_region",
                        resultPosition = index,
                    ),
                )
            },
        )
    }
    if (showArrangeHome) {
        com.velvet.app.ui.home.ArrangeHomeSheet(
            allParts = allHomeParts,
            setup = homeSetup,
            onSetupChange = { next ->
                homeSetup = next
                com.velvet.app.ui.home.HomeSetupStore.save(appContext, next)
            },
            onDismiss = { showArrangeHome = false },
        )
    }
    }
}

