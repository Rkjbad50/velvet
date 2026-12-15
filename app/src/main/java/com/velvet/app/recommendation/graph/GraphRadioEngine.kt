package com.velvet.app.recommendation.graph

import com.velvet.app.ranking.ReciprocalRankFusion

/** A seed with how much it should steer the result. The current track usually dominates. */
data class RadioSeed(val id: String, val weight: Double = 1.0)

/** One ranked autoplay candidate plus why it is here, for diagnostics and the dev screen. */
data class RadioCandidate(
    val id: String,
    val score: Double,
    val graphScore: Double,
    /** 1-based position in the seed's live YouTube Music radio panel, when it was there. */
    val liveRank: Int?,
    val signals: Set<String>,
)

/**
 * Autoplay / "similar songs" ranking.
 *
 * The pipeline is deliberately three separate steps, because mixing them is what makes heuristic
 * autoplay feel random:
 *
 * 1. **Candidates** come from two places — the live YouTube Music radio panel for the seed (fresh,
 *    provider-quality) and the learned [CoPlayGraph] (persistent, personal). Feature-based
 *    similarity is an optional third source, never the only one.
 * 2. **Fusion** uses [ReciprocalRankFusion] over the independent orderings. There is no place to
 *    hand-tune "genre 0.36, context 0.04" here, and the provider's own ordering keeps real weight
 *    instead of being re-derived from metadata that is often unknown for regional tracks.
 * 3. **Sequencing** is [DiversitySequencer]'s job — see there.
 *
 * Hard eligibility (strict studio audio only, language lock, duplicates) stays upstream of this
 * class: this ranks whatever it is given and never relaxes a filter to keep a queue full.
 */
class GraphRadioEngine(
    private val graph: CoPlayGraph,
    private val rrfK: Int = ReciprocalRankFusion.DEFAULT_K,
    private val graphWeight: Double = 1.0,
    private val liveRadioWeight: Double = 1.0,
    private val featureWeight: Double = 0.6,
    private val tasteWeight: Double = 0.3,
    private val twoHopDamping: Double = 0.5,
) {

    /**
     * @param seeds current track first, then recent history, then artist/affinity seeds, with
     *   decreasing weights (e.g. 1.0 / 0.5 / 0.3).
     * @param liveRadioPanel ordered videoIds from the seed's live YouTube Music radio, keyed by
     *   seed id. Pass what the extractor already returned; do not re-sort it.
     * @param featureSimilarity optional 0..1 metadata similarity per candidate id.
     * @param tasteAffinity optional 0..1 long-term artist/genre affinity per candidate id.
     * @param exclude ids that must not appear (current track, queue, recently played, dismissed).
     */
    fun rank(
        seeds: List<RadioSeed>,
        liveRadioPanel: Map<String, List<String>> = emptyMap(),
        featureSimilarity: Map<String, Double> = emptyMap(),
        tasteAffinity: Map<String, Double> = emptyMap(),
        exclude: Set<String> = emptySet(),
    ): List<RadioCandidate> {
        if (seeds.isEmpty()) return emptyList()

        val seedWeights = LinkedHashMap<String, Double>()
        for (seed in seeds) {
            if (seed.id.isBlank() || seed.weight <= 0.0) continue
            seedWeights[seed.id] = (seedWeights[seed.id] ?: 0.0) + seed.weight
        }
        if (seedWeights.isEmpty()) return emptyList()

        val graphScores = graph.expand(
            seedWeights = seedWeights,
            damping = twoHopDamping,
            exclude = exclude + seedWeights.keys,
        )

        val livePositions = HashMap<String, Int>()
        for (seedId in seedWeights.keys) {
            val panel = liveRadioPanel[seedId] ?: continue
            panel.forEachIndexed { index, id ->
                if (id.isBlank() || id in exclude || id in seedWeights) return@forEachIndexed
                val position = index + 1
                val existing = livePositions[id]
                if (existing == null || position < existing) livePositions[id] = position
            }
        }

        val allIds = LinkedHashSet<String>()
        allIds.addAll(graphScores.keys)
        allIds.addAll(livePositions.keys)
        allIds.addAll(featureSimilarity.keys.filter { it !in exclude && it !in seedWeights })
        allIds.addAll(tasteAffinity.keys.filter { it !in exclude && it !in seedWeights })
        if (allIds.isEmpty()) return emptyList()

        val lists = ArrayList<ReciprocalRankFusion.RankedList>(4)
        if (graphScores.isNotEmpty()) {
            lists.add(
                ReciprocalRankFusion.rankedFromScores(
                    graphScores,
                    weight = graphWeight,
                    minScore = 0.0,
                ),
            )
        }
        if (livePositions.isNotEmpty()) {
            lists.add(
                ReciprocalRankFusion.rankedFromPositions(
                    livePositions,
                    weight = liveRadioWeight,
                ),
            )
        }
        if (featureSimilarity.isNotEmpty()) {
            lists.add(
                ReciprocalRankFusion.rankedFromScores(
                    featureSimilarity,
                    weight = featureWeight,
                    minScore = 0.0,
                ),
            )
        }
        if (tasteAffinity.isNotEmpty()) {
            lists.add(
                ReciprocalRankFusion.rankedFromScores(
                    tasteAffinity,
                    weight = tasteWeight,
                    minScore = 0.0,
                ),
            )
        }

        val fused = ReciprocalRankFusion.fuse(lists, rrfK)
        val out = ArrayList<RadioCandidate>(fused.size)
        for (id in allIds) {
            val score = fused[id] ?: continue
            val signals = LinkedHashSet<String>(3)
            if (graphScores.containsKey(id)) signals.add("graph")
            if (livePositions.containsKey(id)) signals.add("live_radio")
            if (featureSimilarity.containsKey(id)) signals.add("features")
            if (tasteAffinity.containsKey(id)) signals.add("taste")
            out.add(
                RadioCandidate(
                    id = id,
                    score = score,
                    graphScore = graphScores[id] ?: 0.0,
                    liveRank = livePositions[id],
                    signals = signals,
                ),
            )
        }
        return out.sortedWith(
            compareByDescending<RadioCandidate> { it.score }.thenBy { it.id },
        )
    }

    /**
     * Convenience: rank, then sequence in one call. This is the whole autoplay answer —
     * "what plays next" — for a caller that already has eligible tracks.
     */
    fun rankAndSequence(
        seeds: List<RadioSeed>,
        liveRadioPanel: Map<String, List<String>> = emptyMap(),
        featureSimilarity: Map<String, Double> = emptyMap(),
        tasteAffinity: Map<String, Double> = emptyMap(),
        exclude: Set<String> = emptySet(),
        itemFor: (String) -> SequenceItem?,
        count: Int,
        sequencer: DiversitySequencer = DiversitySequencer(),
    ): List<SequenceItem> {
        val ranked = rank(
            seeds = seeds,
            liveRadioPanel = liveRadioPanel,
            featureSimilarity = featureSimilarity,
            tasteAffinity = tasteAffinity,
            exclude = exclude,
        )
        val pool = ranked.mapNotNull { candidate ->
            itemFor(candidate.id)?.copy(relevance = candidate.score)
        }
        return sequencer.sequence(pool, count)
    }
}
