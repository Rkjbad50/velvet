package com.velvet.app.unit

import com.velvet.app.data.LibraryData
import com.velvet.app.data.Song
import com.velvet.app.playback.QueueItem
import com.velvet.app.playback.QueueManager
import com.velvet.app.playback.QueueSourceType
import com.velvet.app.playback.QueueState
import com.velvet.app.playback.SongIdentity
import com.velvet.app.playback.SongIdentity.TrackDurationBucket
import com.velvet.app.playback.SongIdentity.TrackLanguageHint
import com.velvet.app.playback.SongIdentity.TrackVariantType
import com.velvet.app.recommendation.candidates.ArtistCatalogueCandidateSource
import com.velvet.app.recommendation.candidates.CandidatePoolBuilder
import com.velvet.app.recommendation.candidates.RollingCandidatePool
import com.velvet.app.recommendation.candidates.SeedRelatedCandidateSource
import com.velvet.app.recommendation.engine.AutoplayRefillCoordinator
import com.velvet.app.recommendation.engine.DefaultRecommendationEngine
import com.velvet.app.recommendation.engine.QueueRefillSnapshot
import com.velvet.app.recommendation.engine.RefillDecision
import com.velvet.app.recommendation.engine.RefillPolicy
import com.velvet.app.recommendation.features.TrackFeatureRepository
import com.velvet.app.recommendation.events.EventRecorder
import com.velvet.app.recommendation.events.InMemoryEventBackend
import com.velvet.app.recommendation.events.RecommendationEventRepository
import com.velvet.app.recommendation.home.HomeRecommendationComposer
import com.velvet.app.recommendation.model.RecommendationEventType
import com.velvet.app.recommendation.model.RecommendationMode
import com.velvet.app.recommendation.model.RecommendationRequest
import com.velvet.app.recommendation.profile.DefaultUserProfileRepository
import com.velvet.app.recommendation.profile.FatigueSnapshot
import com.velvet.app.recommendation.profile.FeaturePreferenceVector
import com.velvet.app.recommendation.profile.UserTasteSnapshot
import com.velvet.app.search.SearchIndex
import com.velvet.app.search.SearchRankingPolicy
import com.velvet.app.search.SearchSource
import com.velvet.app.search.SearchTasteContext
import com.velvet.app.ui.QueueScrollPolicy
import com.velvet.app.ui.QueueSettleTarget
import com.velvet.app.ui.QueueSwipePolicy
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.atomic.AtomicLong

class OverhaulEndToEndVerificationTest {

    private fun topicSong(
        id: String,
        title: String,
        artist: String,
        durationSec: Long = 230L,
        viewCount: Long = 10_000L,
    ) = Song(
        id = id,
        title = title,
        artist = artist,
        durationSec = durationSec,
        isTopicRelease = true,
        isYouTubeMusicCatalog = true,
        isUploaderVerified = true,
        preferredMusicSource = true,
        rawUploaderName = "$artist - Topic",
        hasSquareArtwork = true,
        viewCount = viewCount,
    )

    // -------------------- PART 1: Canonical Identity & Profile Extraction --------------------

    @Test
    fun labelChannelExtractsPerformingArtistAndVariantPriorityIsStrict() {
        val labelUpload = Song(
            id = "lbl1",
            title = "Arijit Singh - Apna Bana Le [Official 4K Video]",
            artist = "Zee Music Company",
            durationSec = 262L,
            rawUploaderName = "Zee Music Company",
        )
        val profile = SongIdentity.extractTrackProfile(labelUpload)
        assertEquals("arijit sing", profile.primaryArtist)
        assertEquals(TrackVariantType.STUDIO, profile.variantType)
        assertEquals(TrackDurationBucket.STANDARD, profile.durationBucket)
        assertEquals(TrackLanguageHint.HINDI, profile.languageHint)

        val slowed = topicSong("slw", "Kesariya (Slowed + Reverb) Lofi", "Arijit Singh", durationSec = 280L)
        val remix = topicSong("rmx", "Kesariya 8D Audio Mashup", "DJ Remixer", durationSec = 240L)
        val jukebox = topicSong("jbx", "Best of Arijit Singh Jukebox", "T-Series", durationSec = 1800L)
        val shortClip = topicSong("sht", "Kesariya WhatsApp Status", "Random", durationSec = 29L)
        val longLoop = topicSong("lng", "Kesariya 1 Hour Evening Vibes", "Relax Channel", durationSec = 1800L)

        assertEquals(TrackVariantType.SLOWED_REVERB, SongIdentity.extractTrackProfile(slowed).variantType)
        assertEquals(TrackVariantType.REMIX, SongIdentity.extractTrackProfile(remix).variantType)
        assertEquals(TrackVariantType.REMIX, SongIdentity.extractTrackProfile(jukebox).variantType)
        assertEquals(TrackVariantType.SHORT, SongIdentity.extractTrackProfile(shortClip).variantType)
        assertEquals(TrackVariantType.LONG_MIX, SongIdentity.extractTrackProfile(longLoop).variantType)
    }

    @Test
    fun canonicalDuplicateSelectionPrefersTopicStudioOverLyricsVideoAndCollapses() {
        val lyricsReupload = Song(
            id = "lyr_1",
            title = "Tum Hi Ho (Full Lyrics Video) HD",
            artist = "Lyrics Channel",
            durationSec = 262L,
            isYouTubeMusicCatalog = false,
            isTopicRelease = false,
        )
        val topicStudio = topicSong("top_1", "Tum Hi Ho", "Arijit Singh", durationSec = 262L)
        val remix = Song(
            id = "rmx_1",
            title = "Tum Hi Ho (DJ Remix)",
            artist = "Arijit Singh",
            durationSec = 220L,
        )

        val best = SongIdentity.selectBetterSource(lyricsReupload, topicStudio, TrackVariantType.STUDIO)
        assertEquals("top_1", best.id)
        assertFalse(SongIdentity.isSameSong(topicStudio, remix))
    }

    // -------------------- PART 4: Search Intent Parsing & Ranking --------------------

    @Test
    fun searchRankerElevatesStudioForNormalQueriesAndVariantsWhenExplicitlyRequested() {
        val now = 1_800_000_000_000L
        val studio = topicSong("studio_1", "Kesariya", "Arijit Singh", durationSec = 268L, viewCount = 1_000_000L)
        val slowed = topicSong("slowed_1", "Kesariya Slowed Reverb", "Arijit Singh", durationSec = 290L, viewCount = 900_000L)
        val short = topicSong("short_1", "Kesariya Status", "Fan Cut", durationSec = 28L, viewCount = 50_000L)
        val longMix = topicSong("long_1", "Kesariya 1 Hour Loop Jukebox", "Loop Channel", durationSec = 3600L)

        val studioIntent = SearchIndex.parseSearchIntent("Kesariya")
        assertEquals(TrackVariantType.STUDIO, studioIntent.requestedVariant)
        val normalRanked = SearchIndex.rank(
            entities = listOf(longMix, short, slowed, studio).map {
                SearchIndex.fromSong(it, "Kesariya", SearchSource.YOUTUBE_MUSIC)
            },
            query = "Kesariya",
            nowMillis = now,
        )
        assertEquals("studio_1", normalRanked.first().song?.id)
        assertTrue(
            SearchRankingPolicy.songQualityScore(studio, now, studioIntent) >
                SearchRankingPolicy.songQualityScore(slowed, now, studioIntent),
        )
        assertTrue(
            SearchRankingPolicy.songQualityScore(studio, now, studioIntent) >
                SearchRankingPolicy.songQualityScore(short, now, studioIntent),
        )
        assertTrue(
            SearchRankingPolicy.songQualityScore(studio, now, studioIntent) >
                SearchRankingPolicy.songQualityScore(longMix, now, studioIntent),
        )

        val slowedIntent = SearchIndex.parseSearchIntent("Kesariya slowed reverb")
        assertEquals(TrackVariantType.SLOWED_REVERB, slowedIntent.requestedVariant)
        val explicitRanked = SearchIndex.rank(
            entities = listOf(studio, slowed).map {
                SearchIndex.fromSong(it, "Kesariya slowed reverb", SearchSource.YOUTUBE_MUSIC)
            },
            query = "Kesariya slowed reverb",
            nowMillis = now,
        )
        assertEquals("slowed_1", explicitRanked.first().song?.id)

        // Personalization tie-breaker stays bounded (+5..+12)
        val taste = SearchTasteContext(
            artistAffinityScores = mapOf("arijit sing" to 10.0),
            preferredLanguageHints = setOf(TrackLanguageHint.HINDI),
        )
        val boostDiff = SearchRankingPolicy.songQualityScore(studio, now, studioIntent, taste) -
            SearchRankingPolicy.songQualityScore(studio, now, studioIntent, null)
        assertTrue("Expected bounded +5..+12 tie-breaker, got $boostDiff", boostDiff in 5..12)
    }

    // -------------------- QUEUE UX: 3-Stop Detents, Scrim, Axis Lock & Ownership --------------------

    @Test
    fun queueDetentsNormalizeDensityAndRelaxAtPartialWithoutAccidentalDismiss() {
        val peek = 1600f
        val expanded = 2250f
        val density = 3f

        // Small jitter below 24dp (72px @ 3x) with low velocity rebounds cleanly to PARTIAL
        assertEquals(
            QueueSettleTarget.Peek,
            QueueScrollPolicy.resolveThreeStopAnchor(
                startAnchor = QueueSettleTarget.Peek,
                currentHeightPx = peek - 40f,
                velocityY = 120f,
                peekHeightPx = peek,
                expandedHeightPx = expanded,
                density = density,
            ),
        )
        // Normal gentle downward drag (>= 24dp, zero velocity) at PARTIAL collapses smoothly to HIDDEN
        assertEquals(
            QueueSettleTarget.Hidden,
            QueueScrollPolicy.resolveThreeStopAnchor(
                startAnchor = QueueSettleTarget.Peek,
                currentHeightPx = peek - 80f,
                velocityY = 0f,
                peekHeightPx = peek,
                expandedHeightPx = expanded,
                density = density,
            ),
        )
        // Moderate pull down from EXPANDED stops and rests at PARTIAL
        assertEquals(
            QueueSettleTarget.Peek,
            QueueScrollPolicy.resolveThreeStopAnchor(
                startAnchor = QueueSettleTarget.Expanded,
                currentHeightPx = expanded - 350f,
                velocityY = 3000f,
                peekHeightPx = peek,
                expandedHeightPx = expanded,
                density = density,
            ),
        )
        // Extreme high fling down from EXPANDED (> 2200 dp/s) STILL stops at PARTIAL (single-step detent)
        assertEquals(
            QueueSettleTarget.Peek,
            QueueScrollPolicy.resolveThreeStopAnchor(
                startAnchor = QueueSettleTarget.Expanded,
                currentHeightPx = expanded - 200f,
                velocityY = 7200f,
                peekHeightPx = peek,
                expandedHeightPx = expanded,
                density = density,
            ),
        )

        // Scrim interpolation check: 0 -> 0.65 (Partial) -> 0.80 (Expanded)
        assertEquals(0f, QueueScrollPolicy.scrimAlpha(0f, peek, expanded), 0.001f)
        assertEquals(0.65f, QueueScrollPolicy.scrimAlpha(peek, peek, expanded), 0.001f)
        assertEquals(0.80f, QueueScrollPolicy.scrimAlpha(expanded, peek, expanded), 0.001f)

        // Strict horizontal axis lock ratio |dx| > |dy| * 1.25
        assertEquals(QueueSwipePolicy.AxisLock.UNDECIDED, QueueSwipePolicy.lockAxis(dx = 12f, dy = 11f, touchSlop = 8f))
        assertEquals(QueueSwipePolicy.AxisLock.HORIZONTAL, QueueSwipePolicy.lockAxis(dx = 26f, dy = 16f, touchSlop = 8f))
    }

    @Test
    fun reorderMarksUserManualAndEarlySkipPrunesOnlyMatchingAutoSuggestedTracks() {
        val current = topicSong("cur_1", "Tum Hi Ho", "Arijit Singh")
        val skippedTrack = topicSong("skip_1", "Bad Party Song", "SkipArtist")
        val autoSameArtist = QueueItem(
            song = topicSong("auto_1", "Another SkipArtist Song", "SkipArtist"),
            sourceType = QueueSourceType.AUTO_SUGGESTED,
        )
        val autoOtherArtist = QueueItem(
            song = topicSong("auto_2", "Calm Acoustic Song", "Mohit Chauhan"),
            sourceType = QueueSourceType.AUTO_SUGGESTED,
        )
        val userPinnedSameArtist = QueueItem(
            song = topicSong("man_1", "User Kept Song", "SkipArtist"),
            sourceType = QueueSourceType.USER_MANUAL,
        )
        val contextSameArtist = QueueItem(
            song = topicSong("ctx_1", "Playlist Song", "SkipArtist"),
            sourceType = QueueSourceType.CONTEXT,
        )

        val mgr = QueueManager(
            initialState = QueueState(
                current = QueueItem(current),
                upNext = listOf(autoSameArtist, userPinnedSameArtist, autoOtherArtist, contextSameArtist),
            ),
        )

        // Reorder promotes moved item to USER_MANUAL
        assertTrue(mgr.reorder(autoOtherArtist.qid, 1))
        val movedItem = mgr.state.upNext.first { it.qid == autoOtherArtist.qid }
        assertEquals(QueueSourceType.USER_MANUAL, movedItem.sourceType)

        // Early skip prunes only AUTO_SUGGESTED tracks matching skipped artist/vibe
        val pruned = mgr.pruneAutoSuggestedOnEarlySkip(skippedTrack)
        assertEquals(1, pruned)
        val remainingIds = mgr.state.upNext.map { it.song.id }
        assertFalse("auto_1" in remainingIds)
        assertTrue("man_1" in remainingIds)
        assertTrue("auto_2" in remainingIds)
        assertTrue("ctx_1" in remainingIds)
    }

    // -------------------- PARTS 2 & 3: Telemetry Thresholds & Per-Seed Cache --------------------

    @Test
    fun eventRecorderApplies70Pct15sCompletionAnd18s25PctEarlySkipWithoutDoubleCount() {
        val clock = AtomicLong(10_000L)
        val repo = RecommendationEventRepository(InMemoryEventBackend()) { clock.get() }
        val recorder = EventRecorder(repo) { clock.get() }

        val s1 = topicSong("s1", "Track 72 Pct", "Artist A", durationSec = 200L)
        val s2 = topicSong("s2", "Track Early Skip", "Artist B", durationSec = 200L)
        val s3 = topicSong("s3", "Track Mid Skip", "Artist C", durationSec = 200L)

        // 72% listened -> COMPLETED
        recorder.onPlayRequested(s1)
        recorder.onIsPlayingChanged(true, s1, 200_000L)
        clock.addAndGet(145_000L)
        recorder.onExplicitTrackAdvance(s1, s2, 145_000L, 200_000L, "OFF", "NEXT")

        // 15s (< 18s and < 25%) -> SKIP_EARLY
        recorder.onIsPlayingChanged(true, s2, 200_000L)
        clock.addAndGet(15_000L)
        recorder.onExplicitTrackAdvance(s2, s3, 15_000L, 200_000L, "OFF", "NEXT")

        // 60s (>= 18s, < 70%) -> SKIP_LATE (mid_skip)
        recorder.onIsPlayingChanged(true, s3, 200_000L)
        clock.addAndGet(60_000L)
        recorder.onExplicitTrackAdvance(s3, null, 60_000L, 200_000L, "OFF", "NEXT")

        assertTrue(repo.flushBlocking())
        val events = repo.queryRecent()
        assertEquals(1, events.count { it.eventType == RecommendationEventType.TRACK_COMPLETED && it.providerItemId == "s1" })
        assertEquals(1, events.count { it.eventType == RecommendationEventType.TRACK_SKIPPED_EARLY && it.providerItemId == "s2" })
        assertEquals(1, events.count { it.eventType == RecommendationEventType.TRACK_SKIPPED_LATE && it.providerItemId == "s3" })
    }

    @Test
    fun candidatePoolBuilderInvalidatesSingleSeedWithoutWipingOtherSeeds() = runBlocking {
        var fetchCalls = 0
        val seedA = topicSong("seedA", "Song A", "Artist A")
        val seedB = topicSong("seedB", "Song B", "Artist B")
        val poolBuilder = CandidatePoolBuilder(
            sources = listOf(
                SeedRelatedCandidateSource(
                    relatedProvider = { seed ->
                        fetchCalls++
                        listOf(topicSong("rel_${seed.id}", "Related to ${seed.title}", "Artist R"))
                    },
                ),
            ),
        )

        val emptyTaste = UserTasteSnapshot()
        val pA1 = poolBuilder.build(
            RecommendationRequest(requestId = "r1", mode = RecommendationMode.SONG_RADIO, seedSongs = listOf(seedA), currentSong = seedA),
            userProfile = emptyTaste,
        )
        val pB1 = poolBuilder.build(
            RecommendationRequest(requestId = "r2", mode = RecommendationMode.SONG_RADIO, seedSongs = listOf(seedB), currentSong = seedB),
            userProfile = emptyTaste,
        )
        assertFalse(pA1.fromCache)
        assertFalse(pB1.fromCache)
        assertEquals(2, fetchCalls)

        // Invalidate only seedA; seedB must stay cached!
        poolBuilder.invalidateSeed("seedA")
        val pA2 = poolBuilder.build(
            RecommendationRequest(requestId = "r3", mode = RecommendationMode.SONG_RADIO, seedSongs = listOf(seedA), currentSong = seedA),
            userProfile = emptyTaste,
        )
        val pB2 = poolBuilder.build(
            RecommendationRequest(requestId = "r4", mode = RecommendationMode.SONG_RADIO, seedSongs = listOf(seedB), currentSong = seedB),
            userProfile = emptyTaste,
        )
        assertFalse("seedA must re-fetch after per-seed invalidation", pA2.fromCache)
        assertTrue("seedB must stay warm in cache", pB2.fromCache)
        assertEquals(3, fetchCalls)
    }

    // -------------------- PART 5: Personalized Home Feed & Cross-Section Dedup --------------------

    @Test
    fun homeComposerHidesJumpBackOnColdStartBlends7030AndDedupesAcrossShelves() = runBlocking {
        val composer = HomeRecommendationComposer()

        // Cold start (< 3 completed tracks): Jump back in must stay hidden
        val coldJump = composer.composeJumpBackIn(
            recent = listOf(topicSong("r1", "Single Song", "Arijit Singh")),
            tasteProfile = UserTasteSnapshot(),
        )
        assertTrue(coldJump.isEmpty())

        // Warm user (>= 3 completed tracks): builds non-overlapping Jump Back In, Quick Picks (70/30), & Because You Listened
        val h1 = topicSong("h1", "Tum Hi Ho", "Arijit Singh")
        val h2 = topicSong("h2", "Channa Mereya", "Arijit Singh")
        val h3 = topicSong("h3", "Kun Faya Kun", "A.R. Rahman")
        val h4 = topicSong("h4", "Agar Tum Saath Ho", "Alka Yagnik")

        val catalog = (1..18).map { i ->
            val artist = if (i % 2 == 0) "Artist Fresh $i" else "Artist Fav ${(i % 3) + 1}"
            topicSong("cat_$i", "Studio Track $i Dil", artist)
        } + listOf(
            topicSong("bad_short", "Status Clip", "Fan", durationSec = 20L),
            topicSong("bad_jukebox", "1 Hour Nonstop Jukebox", "Label", durationSec = 3600L),
        )

        val profile = UserTasteSnapshot(
            longTerm = FeaturePreferenceVector(
                artistWeights = mapOf("artist fav 1" to 0.9, "artist fav 2" to 0.8),
            ),
            fatigue = FatigueSnapshot(earlySkipped14dProviderIds = setOf("h4")),
        )

        val jumpBack = composer.composeJumpBackIn(
            recent = listOf(h1, h2, h3, h4),
            liked = listOf(h1, h2),
            tasteProfile = profile,
            limit = 6,
        )
        assertTrue(jumpBack.isNotEmpty())
        assertFalse("Early skipped track must not surface in Jump back in", jumpBack.any { it.id == "h4" })

        val jumpKeys = jumpBack.mapTo(HashSet()) { SongIdentity.canonicalKeyOf(it) }
        val quickPicks = composer.composeQuickPicks(
            recent = listOf(h1, h2, h3),
            liked = listOf(h1),
            fallbackCatalog = catalog,
            preferredArtistNames = setOf("Artist Fav 1", "Artist Fav 2"),
            tasteProfile = profile,
            excludedCanonicalKeys = jumpKeys,
            limit = 10,
        )
        assertEquals(10, quickPicks.size)
        assertTrue(quickPicks.none { it.id == "bad_short" || it.id == "bad_jukebox" })
        assertTrue(quickPicks.none { SongIdentity.canonicalKeyOf(it) in jumpKeys })

        val quickKeys = jumpKeys + quickPicks.map { SongIdentity.canonicalKeyOf(it) }
        val becauseShelf = composer.composeBecauseYouListenedTo(
            recent = listOf(h1, h2, h3),
            liked = listOf(h1),
            fallbackCatalog = catalog,
            tasteProfile = profile,
            excludedCanonicalKeys = quickKeys,
            limit = 10,
        )
        assertNotNull(becauseShelf)
        assertTrue(becauseShelf!!.title.startsWith("Because you listened to"))
        assertTrue(becauseShelf.tracks.none { SongIdentity.canonicalKeyOf(it) in quickKeys })
    }

    @Test
    fun artistRadioCompletesViaFastEarlyQuorumWithoutWaitingForSlowSources() = runBlocking {
        val seed = topicSong("seed_ar", "Seed Song", "Artist Fast")
        val fastCatalog = (1..20).map { i ->
            topicSong("ar_$i", "Studio Anthem $i", "Artist Fast")
        }
        val builder = CandidatePoolBuilder(
            sources = listOf(
                ArtistCatalogueCandidateSource(
                    artistTracksProvider = { fastCatalog },
                ),
                SeedRelatedCandidateSource(
                    relatedProvider = {
                        delay(2_000L)
                        listOf(topicSong("slow_rel", "Delayed Track", "Other Artist"))
                    },
                ),
            ),
            perSourceTimeoutMs = 2_200L,
            overallDeadlineMs = 2_500L,
            enableEarlyQuorum = true,
            earlyQuorumMinCandidates = 18,
            earlyQuorumGraceMs = 150L,
        )

        val t0 = System.currentTimeMillis()
        val pool = builder.build(
            RecommendationRequest(
                requestId = "ar_fast",
                mode = RecommendationMode.ARTIST_RADIO,
                seedSongs = listOf(seed),
                currentSong = seed,
                selectedArtistId = "Artist Fast",
            ),
            userProfile = UserTasteSnapshot(),
        )
        val elapsedMs = System.currentTimeMillis() - t0
        assertTrue("Expected fast early quorum pool (>=18 tracks), got ${pool.candidates.size}", pool.candidates.size >= 18)
        assertTrue("Early quorum took ${elapsedMs}ms instead of completing ahead of 2s slow source", elapsedMs < 1_000L)
    }

    @Test
    fun artistRadioReusesRollingPoolAndClearsOnStationSwitch() = runBlocking {
        val seedA = topicSong("seed_a", "Midnight Echo", "Taylor Swift")
        val seedB = topicSong("seed_b", "Blinding Lights", "The Weeknd")
        val titlesA = listOf(
            "Love Story", "Blank Space", "Style", "Cruel Summer", "Wildest Dreams",
            "Cardigan", "Willow", "Delicate", "All Too Well", "Enchanted",
            "Lavender Haze", "Anti Hero", "Lover", "Daylight", "Cornelia Street",
            "Getaway Car", "August", "Ivy", "Bejeweled", "Fearless",
            "Mine", "Sparks Fly", "Red", "Back To December",
        )
        val titlesB = listOf(
            "Starboy", "Save Your Tears", "After Hours", "Die For You", "Out Of Time",
            "Less Than Zero", "The Hills", "Can't Feel My Face", "I Feel It Coming", "Heartless",
        )
        val artistATracks = titlesA.mapIndexed { i, title -> topicSong("a_$i", title, "Taylor Swift") }
        val artistBTracks = titlesB.mapIndexed { i, title -> topicSong("b_$i", title, "The Weeknd") }
        var primaryFetches = 0

        val poolBuilder = CandidatePoolBuilder(
            sources = listOf(
                ArtistCatalogueCandidateSource(
                    artistTracksProvider = { artist ->
                        primaryFetches++
                        if (artist.contains("Taylor", ignoreCase = true)) artistATracks else artistBTracks
                    },
                ),
            ),
            enableEarlyQuorum = true,
            earlyQuorumMinCandidates = 18,
            earlyQuorumGraceMs = 50L,
        )
        val featRepo = TrackFeatureRepository()
        val profileRepo = DefaultUserProfileRepository(
            eventRepository = RecommendationEventRepository(backend = InMemoryEventBackend()),
            libraryDataProvider = { LibraryData() },
        )
        val engine = DefaultRecommendationEngine(
            candidatePoolBuilder = poolBuilder,
            userProfileRepository = profileRepo,
            featureRepository = featRepo,
        )
        val rollingPool = RollingCandidatePool()
        val coordinator = AutoplayRefillCoordinator(
            engine = engine,
            policy = RefillPolicy(targetUpcomingBuffer = 14, lowWatermarkTrigger = 8, refillBatchSize = 10, minCooldownMs = 0L),
            featureRepository = featRepo,
            rollingPool = rollingPool,
        )

        val snapA1 = QueueRefillSnapshot(
            currentSong = seedA,
            upcomingSongs = emptyList(),
            queueVersion = 1L,
            isAutoplayEnabled = true,
            isRadioActive = true,
            isArtistRadioActive = true,
            radioSeedSong = seedA,
            preferredLanguageIds = setOf("en"),
        )
        val d1 = coordinator.requestRefill(snapA1, latestSnapshotProvider = { snapA1 }, force = true)
        assertTrue("Expected AppendSongs for seedA, got $d1", d1 is RefillDecision.AppendSongs)
        val firstBatch = (d1 as RefillDecision.AppendSongs).songs
        assertEquals(10, firstBatch.size)
        assertEquals(1, primaryFetches)

        // Second Artist A refill drains surplus from RollingCandidatePool without re-fetching network
        val snapA2 = snapA1.copy(upcomingSongs = firstBatch.take(5), queueVersion = 2L)
        val d2 = coordinator.requestRefill(snapA2, latestSnapshotProvider = { snapA2 }, force = true)
        assertTrue("Expected AppendSongs for snapA2, got $d2", d2 is RefillDecision.AppendSongs)
        val secondBatch = (d2 as RefillDecision.AppendSongs).songs
        assertTrue(secondBatch.isNotEmpty())
        assertTrue(secondBatch.all { it.artist == "Taylor Swift" })
        assertEquals("Artist A follow-up must reuse RollingCandidatePool without re-fetching", 1, primaryFetches)

        // Switching to Artist B must clear Artist A's rolling pool so zero Artist A songs leak
        val snapB = QueueRefillSnapshot(
            currentSong = seedB,
            upcomingSongs = emptyList(),
            queueVersion = 3L,
            isAutoplayEnabled = true,
            isRadioActive = true,
            isArtistRadioActive = true,
            radioSeedSong = seedB,
            preferredLanguageIds = setOf("en"),
        )
        val dB = coordinator.requestRefill(snapB, latestSnapshotProvider = { snapB }, force = true)
        assertTrue("Expected AppendSongs for seedB, got $dB", dB is RefillDecision.AppendSongs)
        val batchB = (dB as RefillDecision.AppendSongs).songs
        assertTrue(batchB.isNotEmpty())
        assertTrue("Artist B station must never receive Artist A surplus", batchB.none { it.artist == "Taylor Swift" })
    }
}
