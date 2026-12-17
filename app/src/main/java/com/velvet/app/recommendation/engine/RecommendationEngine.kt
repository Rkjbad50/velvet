package com.velvet.app.recommendation.engine

import com.velvet.app.data.Song
import com.velvet.app.recommendation.candidates.CandidatePoolBuilder
import com.velvet.app.recommendation.features.TrackFeatureRepository
import com.velvet.app.recommendation.filtering.DefaultEligibilityPolicy
import com.velvet.app.recommendation.filtering.DuplicateFilter
import com.velvet.app.recommendation.filtering.EligibilityPolicy
import com.velvet.app.recommendation.identity.RecordingIdentityResolver
import com.velvet.app.recommendation.model.RecommendationMode
import com.velvet.app.recommendation.model.RecommendationRequest
import com.velvet.app.recommendation.model.RecommendationResult
import com.velvet.app.recommendation.profile.UserProfileRepository
import com.velvet.app.recommendation.ranking.CandidateRanker
import com.velvet.app.recommendation.ranking.DefaultCandidateRanker
import com.velvet.app.recommendation.ranking.RankerWeights
import com.velvet.app.recommendation.sequencing.DefaultSequenceOptimizer
import com.velvet.app.recommendation.sequencing.SequenceOptimizer
import java.util.UUID

interface RecommendationEngine {
    suspend fun recommend(request: RecommendationRequest): RecommendationResult

    suspend fun nextSimilar(
        seed: Song,
        contextSnapshot: List<Song> = emptyList(),
        mode: RecommendationMode = RecommendationMode.AUTOPLAY_REFILL,
        limit: Int = 10,
        radioSessionId: String? = null,
        excludedRecordingIds: Set<String> = emptySet(),
        excludedProviderIds: Set<String> = emptySet(),
        queueSongs: List<Song> = emptyList(),
        userQueueSongs: List<Song> = emptyList(),
        recentSongs: List<Song> = emptyList(),
        selectedArtistId: String? = null,
        requestedLanguageIds: Set<String> = emptySet(),
        allowExplicitUserIntentOverride: Boolean = false,
        seedSongsOverride: List<Song> = emptyList(),
        allowMixedLanguages: Boolean = false,
        artistLanguageMap: Map<String, com.velvet.app.recommendation.vibe.ArtistLanguageProfile> = emptyMap(),
        sessionVibeOverride: com.velvet.app.recommendation.vibe.SessionVibe? = null,
        randomSeed: Long? = null,
        sessionSkippedArtistCounts: Map<String, Int> = emptyMap(),
        sessionSkippedGenreCounts: Map<String, Int> = emptyMap(),
        widenEra: Boolean = false,
        widenMood: Boolean = false,
    ): RecommendationResult

    fun invalidateCandidateCache(seedId: String? = null)
}

/**
 * Unified orchestration facade uniting:
 * Multi-source CandidatePoolBuilder -> Strict Original Studio Audio EligibilityPolicy ->
 * DuplicateFilter -> Normalised Mode-Aware CandidateRanker -> Bounded Beam SequenceOptimizer.
 */
class DefaultRecommendationEngine(
    private val candidatePoolBuilder: CandidatePoolBuilder,
    private val userProfileRepository: UserProfileRepository,
    private val featureRepository: TrackFeatureRepository = TrackFeatureRepository(),
    private val eligibilityPolicy: EligibilityPolicy = DefaultEligibilityPolicy(),
    private val duplicateFilter: DuplicateFilter = DuplicateFilter(),
    private val ranker: CandidateRanker = DefaultCandidateRanker(),
    private val sequenceOptimizer: SequenceOptimizer = DefaultSequenceOptimizer(),
    val diagnosticsLog: RecommendationDiagnosticsLog = RecommendationDiagnosticsLog(),
    private val clock: () -> Long = System::currentTimeMillis,
    private val coPlayGraphProvider: (() -> com.velvet.app.recommendation.graph.CoPlayGraph?)? = null,
) : RecommendationEngine {

    private val recentSurfacedLock = Any()
    private val recentSurfacedBuffer = java.util.ArrayDeque<String>(60)

    override suspend fun recommend(request: RecommendationRequest): RecommendationResult {
        val startedAt = clock()
        val profile = userProfileRepository.getSnapshot(sessionId = request.radioSessionId)
        val pool = candidatePoolBuilder.build(request, profile)

        val primarySeed = request.primarySeed
        val seedFeatures = buildWeightedSeedFeatures(request, primarySeed)
        val vibe = request.sessionVibe ?: com.velvet.app.recommendation.vibe.SessionVibe.fromRequest(
            request = request,
            featureRepository = featureRepository,
            artistLanguageMap = request.artistLanguageMap,
        )
        val isDeterministicSeeded = request.randomSeed != null
        val bufferedSurfaced = if (isDeterministicSeeded) {
            emptySet()
        } else {
            synchronized(recentSurfacedLock) { recentSurfacedBuffer.toSet() }
        }
        val effectiveSurfaced = bufferedSurfaced + request.recentSurfacedKeys
        val effectiveSeed = request.randomSeed ?: if (
            request.mode in setOf(
                RecommendationMode.AUTOPLAY_REFILL,
                RecommendationMode.SIMILAR_SONGS,
                RecommendationMode.SONG_RADIO,
            )
        ) {
            clock() xor System.nanoTime()
        } else {
            null
        }
        val effectiveRequest = request.copy(
            sessionVibe = request.sessionVibe ?: vibe,
            recentSurfacedKeys = effectiveSurfaced,
            randomSeed = effectiveSeed,
        )

        // F3 Fixed-order gate degradation ladder when verified survivors < 40 (never relaxing language or devotional safety):
        // Step 1: allow near-duplicates of unplayed songs -> Step 2: widen era -> Step 3: widen mood
        var passRequest = effectiveRequest
        val appliedRelaxations = linkedSetOf<String>()
        var eval = evaluateFilteringPass(pool.candidates, passRequest, profile, seedFeatures)

        if (eval.deduped.kept.size < TARGET_VERIFIED_SURVIVORS && !passRequest.allowNearDuplicateUnplayedUploads) {
            passRequest = passRequest.copy(allowNearDuplicateUnplayedUploads = true)
            appliedRelaxations += "near_duplicate_unplayed_uploads"
            eval = evaluateFilteringPass(pool.candidates, passRequest, profile, seedFeatures)
        }
        if (eval.deduped.kept.size < TARGET_VERIFIED_SURVIVORS && !passRequest.widenEra) {
            passRequest = passRequest.copy(widenEra = true)
            appliedRelaxations += "widen_era"
            eval = evaluateFilteringPass(pool.candidates, passRequest, profile, seedFeatures)
        }
        if (eval.deduped.kept.size < TARGET_VERIFIED_SURVIVORS && !passRequest.widenMood) {
            passRequest = passRequest.copy(widenMood = true)
            appliedRelaxations += "widen_mood"
            eval = evaluateFilteringPass(pool.candidates, passRequest, profile, seedFeatures)
        }

        val eligible = eval.eligible
        val evalReasonsById = eval.evalReasonsById
        val rejectionCounts = eval.rejectionCounts
        val dedupedResult = eval.deduped
        val seedFacts = primarySeed?.let {
            com.velvet.app.recommendation.filtering.SessionThemeClassifier.factsFor(it, seedFeatures)
        }
        val gatedCandidates = if (
            seedFacts != null &&
            seedFacts.theme == com.velvet.app.recommendation.filtering.SessionTheme.DEVOTIONAL &&
            passRequest.mode != RecommendationMode.ARTIST_RADIO &&
            !passRequest.allowExplicitUserIntentOverride
        ) {
            dedupedResult.kept.filter { cand ->
                val candFacts = com.velvet.app.recommendation.filtering.SessionThemeClassifier.factsFor(
                    cand.song,
                    cand.features,
                )
                com.velvet.app.recommendation.filtering.QueueCoherenceGate.isCoherent(seedFacts, candFacts)
            }
        } else {
            dedupedResult.kept
        }
        val rankedRaw = ranker.rank(gatedCandidates, passRequest, profile, seedFeatures)
        val ranked = if (
            primarySeed != null &&
            passRequest.mode != RecommendationMode.ARTIST_RADIO
        ) {
            val seedRankFacts = com.velvet.app.recommendation.ranking.SceneRegistry.factsFor(
                primarySeed,
                seedFeatures,
            )
            val relatedFactsById = mutableMapOf<String, com.velvet.app.recommendation.ranking.RankFacts>()
            val effectiveScene = if (seedRankFacts.scene != com.velvet.app.recommendation.ranking.Scene.UNKNOWN) {
                seedRankFacts.scene
            } else {
                val relatedItems = rankedRaw.filter { item ->
                    item.candidate.sourceIds.any { it.equals("g1_related", ignoreCase = true) }
                }
                if (relatedItems.size >= 3) {
                    val counts = relatedItems
                        .map { item ->
                            relatedFactsById.getOrPut(item.candidate.song.id) {
                                com.velvet.app.recommendation.ranking.SceneRegistry.factsFor(
                                    item.candidate.song,
                                    item.candidate.features,
                                )
                            }.scene
                        }
                        .filter { it != com.velvet.app.recommendation.ranking.Scene.UNKNOWN }
                        .groupingBy { it }
                        .eachCount()
                    val topEntry = counts.maxByOrNull { it.value }
                    if (topEntry != null && topEntry.value >= 2 && topEntry.value.toDouble() / relatedItems.size >= 0.35) {
                        topEntry.key
                    } else {
                        com.velvet.app.recommendation.ranking.Scene.UNKNOWN
                    }
                } else {
                    com.velvet.app.recommendation.ranking.Scene.UNKNOWN
                }
            }
            val graph = coPlayGraphProvider?.invoke()
            val graphNeighbours = if (graph != null && graph.edgeCount() > 0) {
                graph.neighbours(primarySeed.id)
            } else {
                emptyMap()
            }
            if ((effectiveScene != com.velvet.app.recommendation.ranking.Scene.UNKNOWN &&
                    effectiveScene != com.velvet.app.recommendation.ranking.Scene.BOLLYWOOD_PLAYBACK) ||
                graphNeighbours.isNotEmpty()
            ) {
                // Boost matching scene + observed CoPlayGraph neighbours without forcing same-artist dominance,
                // so SequenceOptimizer can still vary artists across the queue.
                val scored = rankedRaw.map { item ->
                    val candFacts = relatedFactsById[item.candidate.song.id]
                        ?: com.velvet.app.recommendation.ranking.SceneRegistry.factsFor(
                            item.candidate.song,
                            item.candidate.features,
                        )
                    val sameScene = effectiveScene != com.velvet.app.recommendation.ranking.Scene.UNKNOWN &&
                        effectiveScene != com.velvet.app.recommendation.ranking.Scene.BOLLYWOOD_PLAYBACK &&
                        candFacts.scene == effectiveScene
                    val sceneMultiplier = if (sameScene) 1.45 else 1.0
                    val graphProb = graphNeighbours[item.candidate.song.id] ?: 0.0
                    val graphMultiplier = if (graphProb > 0.0) 1.0 + minOf(0.45, graphProb * 1.5) else 1.0
                    val boosted = item.rankScore * sceneMultiplier * graphMultiplier
                    Triple(item.copy(rankScore = boosted), candFacts, boosted)
                }.sortedByDescending { it.third }

                if (effectiveScene != com.velvet.app.recommendation.ranking.Scene.UNKNOWN) {
                    val localMates = scored.filter { it.second.scene == effectiveScene }
                    com.velvet.app.diagnostics.DiagnosticsLogger.i(
                        "ALGO-DEBUG",
                        "SceneSeed artist='${primarySeed.artist}' scene=$effectiveScene inferred=${seedRankFacts.scene == com.velvet.app.recommendation.ranking.Scene.UNKNOWN} localCount=${localMates.size}/${scored.size} graphHits=${graphNeighbours.size}",
                    )
                    val isStrictSceneFilter = seedRankFacts.scene != com.velvet.app.recommendation.ranking.Scene.UNKNOWN && (
                        effectiveScene == com.velvet.app.recommendation.ranking.Scene.DEVOTIONAL ||
                            effectiveScene == com.velvet.app.recommendation.ranking.Scene.REGIONAL_HARYANVI ||
                            effectiveScene == com.velvet.app.recommendation.ranking.Scene.REGIONAL_BHOJPURI ||
                            effectiveScene == com.velvet.app.recommendation.ranking.Scene.REGIONAL_PUNJABI
                        )
                    if (isStrictSceneFilter && (effectiveScene == com.velvet.app.recommendation.ranking.Scene.DEVOTIONAL || localMates.size >= 8)) {
                        val byId = scored.associateBy { it.first.candidate.song.id }
                        val localPairs = localMates.map { it.first.candidate.song.id to it.second }
                        val generalPairs = scored
                            .filterNot { it.second.scene == effectiveScene }
                            .map { it.first.candidate.song.id to it.second }
                        val selectedIds = com.velvet.app.recommendation.ranking.QueueFiller.fill(
                            seed = seedRankFacts.copy(scene = effectiveScene),
                            local = localPairs,
                            general = generalPairs,
                            target = scored.size.coerceAtLeast(passRequest.limit),
                            minLocal = 8,
                        )
                        selectedIds.mapNotNull { byId[it]?.first }
                    } else {
                        scored.map { it.first }
                    }
                } else {
                    scored.map { it.first }
                }
            } else {
                rankedRaw
            }
        } else {
            rankedRaw
        }

        val chronologicalLeadIn = (
            passRequest.recentSongs.takeLast(4) +
                listOfNotNull(primarySeed) +
                passRequest.userQueueSongs +
                passRequest.queueSongs
            ).distinctBy { it.id }.takeLast(6)
        val recentFeatures = chronologicalLeadIn
            .map { featureRepository.getCachedOrExtract(it) }
        val seamAnchorFeatures = recentFeatures.lastOrNull() ?: seedFeatures
        val seqConfig = com.velvet.app.recommendation.sequencing.SequenceConfigs
            .forMode(passRequest.mode, passRequest.limit)
            .copy(widenEra = passRequest.widenEra, widenMood = passRequest.widenMood)
        val sequenced = sequenceOptimizer.optimize(
            ranked = ranked,
            request = passRequest,
            recentHistoryFeatures = recentFeatures,
            seedFeatures = seamAnchorFeatures,
            config = seqConfig,
            userProfile = profile,
        )
        val finalTracks = applyLibraryRediscoveryCap(
            selected = sequenced.tracks,
            rankedPool = ranked,
            request = passRequest,
            recentHistoryFeatures = recentFeatures,
            seedFeatures = seamAnchorFeatures,
            userProfile = profile,
        )
        if (!isDeterministicSeeded && finalTracks.isNotEmpty() && passRequest.mode in setOf(
                RecommendationMode.AUTOPLAY_REFILL,
                RecommendationMode.SIMILAR_SONGS,
                RecommendationMode.SONG_RADIO,
            )
        ) {
            synchronized(recentSurfacedLock) {
                for (track in finalTracks) {
                    val ck = com.velvet.app.playback.canonicalKey(track.song.title, track.song.artist)
                    if (ck.isNotBlank()) {
                        recentSurfacedBuffer.remove(ck)
                        recentSurfacedBuffer.addLast(ck)
                        while (recentSurfacedBuffer.size > 60) {
                            recentSurfacedBuffer.removeFirst()
                        }
                    }
                }
            }
        }

        val finishedAt = clock()
        val (totalFunnel, perGeneratorFunnels) = computePassiveFunnelCounts(
            pool = pool,
            evalReasonsById = evalReasonsById,
            keptAfterDuplicateFilter = dedupedResult.kept,
            acceptedTracks = finalTracks,
            request = passRequest,
        )
        val sessionIdentity = com.velvet.app.diagnostics.SessionIdentitySummary(
            category = vibe.identity.category ?: "unknown",
            categoryConfidence = vibe.identity.categoryConfidence,
            subcategory = vibe.identity.subcategory,
            format = vibe.identity.format,
            deities = vibe.identity.deityIds,
            deityConfidence = vibe.identity.deityConfidence,
            eraBucket = vibe.identity.eraBucket,
            locked = vibe.identity.isSessionLocked,
        )
        val acceptedTierCounts = countAcceptedTiers(finalTracks)
        // Count every OUTSIDE-tier candidate: most are rejected by the penalty, but a truly
        // empty in-identity pool may still accept one. Tier counts show that separately.
        val outsideCount = ranked.count { it.breakdown.sessionTier == "OUTSIDE" }
        val sessionRejectReasonCounts = if (outsideCount > 0) {
            mapOf("outside_session_identity" to outsideCount)
        } else emptyMap()
        val diagnosticsId = UUID.randomUUID().toString()
        val diagRecord = RecommendationDiagnostics(
            diagnosticsId = diagnosticsId,
            requestId = request.requestId,
            mode = request.mode,
            rawCandidateCount = pool.rawFetchedCount,
            eligibleCandidateCount = eligible.size,
            duplicateRemovedCount = dedupedResult.removedAlreadyKnownCount + dedupedResult.removedDuplicateUploadCount,
            rejectedReasonCounts = rejectionCounts,
            sourceHealth = pool.sourceHealth,
            averageTransitionScore = sequenced.averageTransitionScore,
            constraintRelaxations = (appliedRelaxations + sequenced.constraintRelaxations).distinct(),
            returnedCount = finalTracks.size,
            durationMs = (finishedAt - startedAt).coerceAtLeast(0L),
            usedCache = pool.fromCache,
            recordedAtMillis = finishedAt,
            totalFunnel = totalFunnel,
            perGeneratorFunnels = perGeneratorFunnels,
            sessionIdentity = sessionIdentity,
            acceptedTierCounts = acceptedTierCounts,
            sessionRejectReasonCounts = sessionRejectReasonCounts,
        )
        diagnosticsLog.record(diagRecord)
        com.velvet.app.diagnostics.QueueHealthMonitor.recordEngineDiagnostics(
            diag = diagRecord,
            seed = primarySeed,
            featureRepository = featureRepository,
            requestedLanguages = request.requestedLanguageIds,
            sessionIdentity = sessionIdentity,
            acceptedTierCounts = acceptedTierCounts,
            sessionRejectReasonCounts = sessionRejectReasonCounts,
        )

        val finalSelectedIds = finalTracks.mapTo(HashSet()) { it.song.id }
        val overflowSongs = ranked.asSequence()
            .map { it.candidate.song }
            .filter { it.id !in finalSelectedIds }
            .take(80)
            .toList()

        return RecommendationResult(
            requestId = request.requestId,
            mode = request.mode,
            candidates = finalTracks,
            modelVersion = RankerWeights.PHASE5_MODEL_VERSION,
            generatedAtMillis = finishedAt,
            sourceHealth = pool.sourceHealth,
            diagnosticsId = diagnosticsId,
            overflowSongs = overflowSongs,
        )
    }

    private data class FilteringPassOutcome(
        val eligible: List<com.velvet.app.recommendation.model.CandidateTrack>,
        val evalReasonsById: LinkedHashMap<String, List<String>>,
        val rejectionCounts: LinkedHashMap<String, Int>,
        val deduped: com.velvet.app.recommendation.filtering.DuplicateFilterResult,
    )

    private fun evaluateFilteringPass(
        candidates: List<com.velvet.app.recommendation.model.CandidateTrack>,
        request: RecommendationRequest,
        profile: com.velvet.app.recommendation.profile.UserTasteSnapshot,
        seedFeatures: com.velvet.app.recommendation.model.TrackFeatureRecord?,
    ): FilteringPassOutcome {
        val rejectionCounts = linkedMapOf<String, Int>()
        val evalReasonsById = LinkedHashMap<String, List<String>>(candidates.size)
        val eligible = candidates.filter { cand ->
            val decision = eligibilityPolicy.evaluate(cand, request, profile, seedFeatures)
            evalReasonsById[cand.song.id] = decision.reasons
            if (!decision.eligible) {
                decision.reasons.forEach { reason ->
                    rejectionCounts[reason] = (rejectionCounts[reason] ?: 0) + 1
                }
            }
            decision.eligible
        }
        val deduped = duplicateFilter.filter(eligible, request)
        return FilteringPassOutcome(
            eligible = eligible,
            evalReasonsById = evalReasonsById,
            rejectionCounts = rejectionCounts,
            deduped = deduped,
        )
    }

    companion object {
        const val TARGET_VERIFIED_SURVIVORS = 40
    }

    private fun isLibraryOnlySource(sourceIds: Set<String>): Boolean =
        sourceIds.isNotEmpty() && sourceIds.all { it == "g6_library" || it == "g0_instant_catalog" }

    /**
     * C4: Caps owner's library rediscovery tracks to ~25% of an online autoplay batch when
     * fresh discovery candidates exist, while leaving library fallback intact offline.
     */
    private fun applyLibraryRediscoveryCap(
        selected: List<com.velvet.app.recommendation.model.RecommendedTrack>,
        rankedPool: List<com.velvet.app.recommendation.model.RankedCandidate>,
        request: RecommendationRequest,
        recentHistoryFeatures: List<com.velvet.app.recommendation.model.TrackFeatureRecord>,
        seedFeatures: com.velvet.app.recommendation.model.TrackFeatureRecord?,
        userProfile: com.velvet.app.recommendation.profile.UserTasteSnapshot? = null,
    ): List<com.velvet.app.recommendation.model.RecommendedTrack> {
        if (request.mode !in setOf(RecommendationMode.AUTOPLAY_REFILL, RecommendationMode.SIMILAR_SONGS, RecommendationMode.SONG_RADIO)) {
            return selected
        }
        val limit = request.limit
        if (limit < 4 || selected.isEmpty()) return selected

        val selectedIds = selected.mapTo(HashSet()) { it.song.id }
        val unusedDiscovery = rankedPool.filter {
            it.candidate.song.id !in selectedIds && !isLibraryOnlySource(it.candidate.sourceIds)
        }
        val selectedDiscoveryCount = selected.count { !isLibraryOnlySource(it.sourceIds) }
        val totalDiscoveryAvailable = selectedDiscoveryCount + unusedDiscovery.size

        // F2: Strictly enforce <= 25% library rediscovery cap whenever discovery exists (never leave uncapped on sparse discovery).
        val baseMaxLibrary = (limit * 0.25).toInt().coerceAtLeast(1)
        val maxLibraryCount = if (totalDiscoveryAvailable > 0) {
            minOf(baseMaxLibrary, totalDiscoveryAvailable / 3)
        } else {
            baseMaxLibrary
        }
        val libraryInSelected = selected.count { isLibraryOnlySource(it.sourceIds) }
        if (libraryInSelected <= maxLibraryCount) return selected

        val kept = ArrayList<com.velvet.app.recommendation.model.RecommendedTrack>(limit)
        var libUsed = 0
        for (track in selected) {
            if (isLibraryOnlySource(track.sourceIds)) {
                if (libUsed < maxLibraryCount) {
                    kept.add(track)
                    libUsed++
                }
            } else {
                kept.add(track)
            }
        }
        if (kept.size < limit && unusedDiscovery.isNotEmpty()) {
            val fillSlots = limit - kept.size
            val existingRecs = kept.mapTo(HashSet()) { it.recordingId }
            val extra = sequenceOptimizer.optimize(
                ranked = unusedDiscovery.filter { it.candidate.identity.canonicalRecordingId !in existingRecs },
                request = request.copy(limit = fillSlots, excludedRecordingIds = request.excludedRecordingIds + existingRecs),
                recentHistoryFeatures = recentHistoryFeatures,
                seedFeatures = seedFeatures,
                userProfile = userProfile,
            ).tracks
            kept.addAll(extra.take(fillSlots))
        }
        return kept.mapIndexed { idx, t -> t.copy(selectedPosition = idx) }
    }

    override suspend fun nextSimilar(
        seed: Song,
        contextSnapshot: List<Song>,
        mode: RecommendationMode,
        limit: Int,
        radioSessionId: String?,
        excludedRecordingIds: Set<String>,
        excludedProviderIds: Set<String>,
        queueSongs: List<Song>,
        userQueueSongs: List<Song>,
        recentSongs: List<Song>,
        selectedArtistId: String?,
        requestedLanguageIds: Set<String>,
        allowExplicitUserIntentOverride: Boolean,
        seedSongsOverride: List<Song>,
        allowMixedLanguages: Boolean,
        artistLanguageMap: Map<String, com.velvet.app.recommendation.vibe.ArtistLanguageProfile>,
        sessionVibeOverride: com.velvet.app.recommendation.vibe.SessionVibe?,
        randomSeed: Long?,
        sessionSkippedArtistCounts: Map<String, Int>,
        sessionSkippedGenreCounts: Map<String, Int>,
        widenEra: Boolean,
        widenMood: Boolean,
    ): RecommendationResult {
        val snapshotRecs = contextSnapshot.map { RecordingIdentityResolver.resolve(it).canonicalRecordingId }
        val snapshotIds = contextSnapshot.map { it.id }
        val effectiveSeeds = if (seedSongsOverride.isNotEmpty()) seedSongsOverride else listOf(seed)
        val request = RecommendationRequest(
            requestId = UUID.randomUUID().toString(),
            mode = mode,
            seedSongs = effectiveSeeds,
            seedRecordingIds = effectiveSeeds.map { RecordingIdentityResolver.resolve(it).canonicalRecordingId },
            currentSong = seed,
            currentRecordingId = RecordingIdentityResolver.resolve(seed).canonicalRecordingId,
            recentSongs = recentSongs,
            queueSongs = queueSongs,
            userQueueSongs = userQueueSongs,
            excludedRecordingIds = excludedRecordingIds + snapshotRecs,
            excludedProviderIds = excludedProviderIds + snapshotIds,
            selectedArtistId = selectedArtistId,
            requestedLanguageIds = requestedLanguageIds,
            radioSessionId = radioSessionId,
            limit = limit,
            allowExplicitUserIntentOverride = allowExplicitUserIntentOverride,
            requireVerifiedOriginalAudio = true,
            allowMixedLanguages = allowMixedLanguages,
            allowNearDuplicateUnplayedUploads = widenEra || widenMood,
            widenEra = widenEra,
            widenMood = widenMood,
            artistLanguageMap = artistLanguageMap,
            sessionVibe = sessionVibeOverride,
            randomSeed = randomSeed,
            sessionSkippedArtistCounts = sessionSkippedArtistCounts,
            sessionSkippedGenreCounts = sessionSkippedGenreCounts,
            createdAtMillis = clock(),
        )
        return recommend(request)
    }

    /**
     * Blends anchor (45%) + recent positive radio tracks (25% / 20% / 10%) for evolved SONG_RADIO / SIMILAR_SONGS
     * without permitting incompatible categories to overwrite primary anchor identity.
     */
    private fun buildWeightedSeedFeatures(
        request: RecommendationRequest,
        primarySeed: Song?,
    ): com.velvet.app.recommendation.model.TrackFeatureRecord? {
        val anchor = primarySeed?.let { featureRepository.getCachedOrExtract(it) } ?: return null
        if (request.seedSongs.size <= 1 || request.mode == RecommendationMode.ARTIST_RADIO) {
            return anchor
        }
        val decayWeights = listOf(0.45, 0.25, 0.20, 0.10)
        val seedRecords = request.seedSongs.take(decayWeights.size).mapIndexed { idx, s ->
            decayWeights[idx] to featureRepository.getCachedOrExtract(s)
        }
        val anchorTopType = anchor.musicTypes.maxByOrNull { it.value }?.key
        val compatSeeds = seedRecords.filter { (w, rec) ->
            val recType = rec.musicTypes.maxByOrNull { it.value }?.key
            if (anchorTopType == null || recType == null) w == decayWeights[0]
            else com.velvet.app.recommendation.features.GenreOntology.musicTypeCompatibility(anchorTopType, recType) >= 0.45
        }
        if (compatSeeds.size <= 1) return anchor

        val normFactor = compatSeeds.sumOf { it.first }.coerceAtLeast(1e-6)
        val genres = linkedMapOf<String, Double>()
        val subgenres = linkedMapOf<String, Double>()
        val moods = linkedMapOf<String, Double>()
        for ((w, rec) in compatSeeds) {
            val weight = w / normFactor
            rec.genreIds.forEach { (g, v) -> genres[g] = (genres[g] ?: 0.0) + v * weight }
            rec.subgenreIds.forEach { (sg, v) -> subgenres[sg] = (subgenres[sg] ?: 0.0) + v * weight }
            rec.moodIds.forEach { (m, v) -> moods[m] = (moods[m] ?: 0.0) + v * weight }
        }
        return anchor.copy(
            genreIds = genres.mapValues { it.value.coerceIn(0.0, 1.0) },
            subgenreIds = subgenres.mapValues { it.value.coerceIn(0.0, 1.0) },
            moodIds = moods.mapValues { it.value.coerceIn(0.0, 1.0) },
        )
    }

    override fun invalidateCandidateCache(seedId: String?) {
        candidatePoolBuilder.invalidateSeed(seedId)
    }

    /** Counts accepted songs by the session identity tier recorded by the ranker. */
    private fun countAcceptedTiers(
        tracks: List<com.velvet.app.recommendation.model.RecommendedTrack>,
    ): Map<String, Int> {
        val counts = linkedMapOf<String, Int>()
        tracks.forEach { track ->
            val tier = track.reasons.firstOrNull { it.code.startsWith("SESSION_TIER_") }
                ?.code?.removePrefix("SESSION_TIER_") ?: "UNKNOWN"
            counts[tier] = (counts[tier] ?: 0) + 1
        }
        return counts
    }

    /**
     * Passive read-only F0 funnel telemetry. Never modifies [acceptedTracks] or any gate outcome.
     */
    private fun computePassiveFunnelCounts(
        pool: com.velvet.app.recommendation.candidates.CandidatePool,
        evalReasonsById: Map<String, List<String>>,
        keptAfterDuplicateFilter: List<com.velvet.app.recommendation.model.CandidateTrack>,
        acceptedTracks: List<com.velvet.app.recommendation.model.RecommendedTrack>,
        request: RecommendationRequest,
    ): Pair<com.velvet.app.diagnostics.StageFunnelCounts, Map<String, com.velvet.app.diagnostics.StageFunnelCounts>> {
        val keptByDedupeIds = keptAfterDuplicateFilter.mapTo(HashSet()) { it.song.id }
        val acceptedIds = acceptedTracks.mapTo(HashSet()) { it.song.id }

        data class GatePass(
            val baseElig: Boolean,
            val idDedupe: Boolean,
            val langOk: Boolean,
            val genreTypeOk: Boolean,
            val purityOk: Boolean,
            val accepted: Boolean,
        )

        val refSongs = (
            request.seedSongs +
                listOfNotNull(request.currentSong) +
                request.queueSongs +
                request.userQueueSongs +
                request.recentSongs
            ).distinctBy { it.id }
        val excludedRecs = (
            request.excludedRecordingIds +
                request.seedRecordingIds +
                listOfNotNull(request.currentRecordingId) +
                request.queueRecordingIds +
                request.userQueueRecordingIds +
                request.recentRecordingIds +
                refSongs.map { RecordingIdentityResolver.resolve(it).canonicalRecordingId } +
                refSongs.map { com.velvet.app.playback.SongIdentity.canonicalGroupId(it) }
            ).toHashSet()
        val excludedIds = (request.excludedProviderIds + refSongs.map { it.id }).toHashSet()
        val blockComp = !request.allowExplicitUserIntentOverride
        val refComps = if (blockComp) {
            refSongs.mapNotNullTo(HashSet()) { RecordingIdentityResolver.canonicalCompositionTitleKey(it).takeIf { k -> k.isNotBlank() } }
        } else emptySet()

        // Preserve all keptAfterDuplicateFilter winners; deduplicate other base-eligible tracks for funnel accounting
        val seenRecs = HashSet<String>(excludedRecs).apply {
            keptAfterDuplicateFilter.forEach { add(it.identity.canonicalRecordingId) }
        }
        val seenComps = HashSet<String>(refComps).apply {
            if (blockComp) {
                keptAfterDuplicateFilter.forEach {
                    val ck = RecordingIdentityResolver.canonicalCompositionTitleKey(it.song)
                    if (ck.isNotBlank()) add(ck)
                }
            }
        }

        val passBySongId = LinkedHashMap<String, GatePass>(pool.candidates.size)
        for (cand in pool.candidates) {
            val id = cand.song.id
            val reasons = evalReasonsById[id].orEmpty()
            val baseElig = reasons.none { !isLanguageReason(it) && !isGenreTypeReason(it) && !isArtistPurityReason(it) }
            val langOk = baseElig && reasons.none(::isLanguageReason)
            val genreOk = langOk && reasons.none(::isGenreTypeReason)
            val purityOk = genreOk && reasons.none(::isArtistPurityReason)

            val idDedupe = when {
                !baseElig -> false
                id in keptByDedupeIds -> true
                else -> {
                    val recId = cand.identity.canonicalRecordingId
                    val grpId = com.velvet.app.playback.SongIdentity.canonicalGroupId(cand.song)
                    val compKey = if (blockComp) RecordingIdentityResolver.canonicalCompositionTitleKey(cand.song) else ""
                    val matchesKnown = id in excludedIds ||
                        recId in excludedRecs ||
                        grpId in excludedRecs ||
                        (compKey.isNotBlank() && compKey in excludedRecs) ||
                        refSongs.any { RecordingIdentityResolver.isSameRecording(it, cand.song) } ||
                        (compKey.isNotBlank() && compKey in seenComps) ||
                        recId in seenRecs ||
                        grpId in seenRecs
                    if (!matchesKnown) {
                        seenRecs.add(recId)
                        seenRecs.add(grpId)
                        if (compKey.isNotBlank()) seenComps.add(compKey)
                        true
                    } else false
                }
            }

            val finalPurityOk = purityOk && idDedupe
            passBySongId[id] = GatePass(
                baseElig = baseElig,
                idDedupe = idDedupe,
                langOk = langOk && idDedupe,
                genreTypeOk = genreOk && idDedupe,
                purityOk = finalPurityOk,
                accepted = finalPurityOk && id in acceptedIds,
            )
        }

        fun countFunnel(sourceId: String, fetched: Int, subset: List<com.velvet.app.recommendation.model.CandidateTrack>): com.velvet.app.diagnostics.StageFunnelCounts {
            var elig = 0
            var dedupe = 0
            var lang = 0
            var genre = 0
            var purity = 0
            var acc = 0
            for (c in subset) {
                val p = passBySongId[c.song.id] ?: continue
                if (p.baseElig) elig++
                if (p.idDedupe) dedupe++
                if (p.langOk) lang++
                if (p.genreTypeOk) genre++
                if (p.purityOk) purity++
                if (p.accepted) acc++
            }
            return com.velvet.app.diagnostics.StageFunnelCounts(
                sourceId = sourceId,
                fetched = maxOf(fetched, subset.size),
                afterEligibility = elig,
                afterIdentityDedupe = dedupe,
                afterDismissedFilter = dedupe,
                afterLanguageGate = lang,
                afterGenreTypeGate = genre,
                afterArtistPurity = purity,
                accepted = acc,
                appended = acc,
            )
        }

        val allSourceIds = (pool.rawCountBySource.keys + pool.sourceHealth.keys + pool.candidates.flatMap { it.sourceIds }).toSortedSet()
        val perSource = LinkedHashMap<String, com.velvet.app.diagnostics.StageFunnelCounts>()
        for (srcId in allSourceIds) {
            val rawFetched = pool.rawCountBySource[srcId] ?: pool.sourceHealth[srcId]?.returnedCount ?: 0
            val srcCands = pool.candidates.filter { srcId in it.sourceIds }
            perSource[srcId] = countFunnel(srcId, rawFetched, srcCands)
        }
        val total = countFunnel("TOTAL", pool.rawFetchedCount, pool.candidates).copy(
            accepted = acceptedTracks.size,
            appended = acceptedTracks.size,
        )
        return total to perSource
    }

    private fun isLanguageReason(reason: String): Boolean =
        reason == "artist_language_mismatch" ||
            reason == "vibe_language_mismatch" ||
            reason == "explicit_language_mismatch" ||
            reason == "unknown_language_low_vibe_or_untrusted_lineage" ||
            reason == "devotional_regional_mismatch"

    private fun isGenreTypeReason(reason: String): Boolean =
        reason == "music_type_genre_mismatch" ||
            reason == "genre_compatibility_below_threshold" ||
            reason == "devotional_category_mismatch"

    private fun isArtistPurityReason(reason: String): Boolean =
        reason == "artist_station_unrelated_artist"
}
