package com.velvet.app.search

import com.velvet.app.ranking.ReciprocalRankFusion

/**
 * Everything the fusion stage knows about one result. Every field is a *signal*, not a weight —
 * the weights live in one place, [FusionWeights], so tuning happens in one file instead of being
 * spread across additive `+15` / `-40` constants.
 */
data class FusionDoc(
    val id: String,
    /** 0..1 from [SearchTextModel]. */
    val textScore: Double = 0.0,
    /** 1-based position in the provider's (YouTube Music / NewPipe) own result order. */
    val providerRank: Int? = null,
    /** 0..1 source authority (verified topic audio / label studio audio / third party). */
    val authorityScore: Double = 0.0,
    /** 0..1 log-scaled view count. */
    val popularityScore: Double = 0.0,
    /** 0..1 recency. */
    val freshnessScore: Double = 0.0,
    /** 1.0 when the track is on a currently-running chart. */
    val trendScore: Double = 0.0,
    /** 0..1 long-term personal affinity. */
    val tasteScore: Double = 0.0,
    /** 1.0 when this row is the kind of thing the user asked for (artist row for an artist query). */
    val kindScore: Double = 0.0,
    /**
     * Existing per-result quality score. It only separates results whose fused relevance is
     * exactly equal, which is what keeps the behaviours the current test suite locks in
     * (view count, duration, official source) without letting that score decide the whole order.
     */
    val tieBreakScore: Double = 0.0,
    /** 0..1 how much of an unrequested alternate version this is (remix/live/slowed/8D...). */
    val variantPenalty: Double = 0.0,
)

/** What kind of thing the user typed. Drives which signals deserve more say. */
enum class SearchIntent {
    /** "arijit singh" — the artist itself should win, popularity matters less. */
    ARTIST,
    /** "kesariya" — one specific recording; exact text and popularity both matter. */
    SONG,
    /** "brahmastra" — album/playlist first. */
    ALBUM,
    GENERIC,
}

/**
 * Relative weights, not absolute: only their ratios change the ordering, so nothing needs
 * re-calibrating when the candidate pool size changes. Exposed as a data class so the dev screen
 * can shadow-evaluate alternatives without touching the ranker.
 *
 * The `...Boost` fields are multipliers applied *after* ranking, so they can nudge a result by a
 * bounded amount but can never leapfrog a large relevance gap.
 */
data class FusionWeights(
    val provider: Double = 1.00,
    val text: Double = 1.00,
    val authorityBoost: Double = 0.35,
    val popularityBoost: Double = 0.20,
    val freshnessBoost: Double = 0.08,
    val trendBoost: Double = 0.12,
    val tasteBoost: Double = 0.10,
    val kindBoost: Double = 0.35,
    /** Hard ceiling on the combined boost, so boosts can never double a weak result's score. */
    val maxBoost: Double = 1.90,
) {
    fun forIntent(intent: SearchIntent): FusionWeights = when (intent) {
        SearchIntent.ARTIST -> copy(
            provider = 1.15,
            text = 1.25,
            authorityBoost = 0.40,
            popularityBoost = 0.12,
            freshnessBoost = 0.05,
            trendBoost = 0.08,
            tasteBoost = 0.15,
            kindBoost = 0.80,
        )
        SearchIntent.SONG -> copy(
            provider = 1.00,
            text = 1.30,
            authorityBoost = 0.35,
            popularityBoost = 0.25,
            freshnessBoost = 0.10,
            trendBoost = 0.18,
            tasteBoost = 0.10,
            kindBoost = 0.30,
        )
        SearchIntent.ALBUM -> copy(
            provider = 1.10,
            text = 1.15,
            authorityBoost = 0.40,
            popularityBoost = 0.15,
            freshnessBoost = 0.08,
            trendBoost = 0.10,
            tasteBoost = 0.08,
            kindBoost = 0.55,
        )
        SearchIntent.GENERIC -> this
    }
}

/**
 * Search ordering in two stages: **rank, then boost**.
 *
 * Stage 1 fuses the genuinely *ranked* signals — the provider's own result order and BM25F text
 * relevance — with [ReciprocalRankFusion]. Those are the only two signals that produce a real
 * ordering of every candidate, and they are the ones that answer "how relevant is this".
 *
 * Stage 2 multiplies in the *per-result* signals — authority, popularity, freshness, chart
 * membership, taste, kind. These must NOT be RRF lists, because a list treats "absent" as "rank
 * infinity": one trending flag would hand a result a full extra list contribution, which at
 * k = 60 is roughly ten times the gap between adjacent ranks, so a single boolean could outrank a
 * clearly better match. As bounded multipliers they shift the order by a few percent and cannot
 * cross a real relevance gap. [FusionWeights.maxBoost] caps the total.
 *
 * This is also why the previous additive quality score misbehaved: it added a wide-range term
 * (log view count, up to +45) to a narrow one (text match, 0..110 in coarse buckets), so popularity
 * decided the order.
 *
 * Hard rules stay hard: callers still split tiers and apply their own eligibility rules; this class
 * only decides the order of what it is given.
 */
class SearchFusionRanker(
    private val weights: FusionWeights = FusionWeights(),
    private val k: Int = ReciprocalRankFusion.DEFAULT_K,
    /** How much an unrequested alternate version is pushed down. 1.0 halves its final score. */
    private val variantPenaltyScale: Double = 0.5,
) {

    fun rank(
        documents: List<FusionDoc>,
        intent: SearchIntent = SearchIntent.GENERIC,
    ): List<FusionDoc> {
        val scores = score(documents, intent)
        return documents.sortedWith(
            compareByDescending<FusionDoc> { scores[it.id] ?: 0.0 }
                .thenByDescending { tieKey(it) }
                .thenBy { it.id },
        )
    }

    /**
     * Order used to separate results whose fused relevance is exactly equal: the existing quality
     * score first, then the provider's own position, then the id.
     *
     * Provider position has to sit inside the tie-break chain, not only in the fusion. Otherwise two
     * results with identical text relevance and identical quality would be separated by their id,
     * which is the alphabet deciding a ranking.
     */
    private fun tieKey(doc: FusionDoc): Double =
        doc.tieBreakScore * QUALITY_TIE_SCALE - (doc.providerRank ?: NO_PROVIDER_RANK)

    /** Final fused score per document id: relevance x boost x variant penalty. */
    fun score(
        documents: List<FusionDoc>,
        intent: SearchIntent = SearchIntent.GENERIC,
    ): Map<String, Double> {
        if (documents.isEmpty()) return emptyMap()
        val applied = weights.forIntent(intent)

        val providerPositions = LinkedHashMap<String, Int>()
        for (doc in documents) {
            val position = doc.providerRank ?: continue
            if (position > 0) providerPositions[doc.id] = position
        }
        val textScores = LinkedHashMap<String, Double>(documents.size)
        val tieBreaks = LinkedHashMap<String, Double>(documents.size)
        for (doc in documents) {
            if (doc.tieBreakScore != 0.0 || doc.providerRank != null) tieBreaks[doc.id] = tieKey(doc)
            if (doc.textScore > 0.0) textScores[doc.id] = doc.textScore
        }

        val lists = ArrayList<ReciprocalRankFusion.RankedList>(2)
        if (providerPositions.isNotEmpty()) {
            lists.add(ReciprocalRankFusion.rankedFromPositions(providerPositions, applied.provider))
        }
        if (textScores.isNotEmpty()) {
            lists.add(
                ReciprocalRankFusion.rankedFromScores(
                    textScores,
                    weight = applied.text,
                    tieBreak = tieBreaks,
                ),
            )
        }
        val relevance = ReciprocalRankFusion.fuse(lists, k)

        val out = LinkedHashMap<String, Double>(documents.size)
        for (doc in documents) {
            val base = relevance[doc.id] ?: 0.0
            if (base <= 0.0) {
                out[doc.id] = 0.0
                continue
            }
            val boost = (1.0 +
                applied.authorityBoost * doc.authorityScore.coerceIn(0.0, 1.0) +
                applied.popularityBoost * doc.popularityScore.coerceIn(0.0, 1.0) +
                applied.freshnessBoost * doc.freshnessScore.coerceIn(0.0, 1.0) +
                applied.trendBoost * doc.trendScore.coerceIn(0.0, 1.0) +
                applied.tasteBoost * doc.tasteScore.coerceIn(0.0, 1.0) +
                applied.kindBoost * doc.kindScore.coerceIn(0.0, 1.0)
                ).coerceAtMost(applied.maxBoost)
            val penalty = 1.0 - variantPenaltyScale * doc.variantPenalty.coerceIn(0.0, 1.0)
            out[doc.id] = base * boost * penalty
        }
        return out
    }

    private companion object {
        /** Quality dominates the tie key; provider position only breaks quality ties. */
        const val QUALITY_TIE_SCALE = 1_000_000.0
        const val NO_PROVIDER_RANK = 10_000
    }
}
