package com.velvet.app.ranking

/**
 * Reciprocal Rank Fusion (Cormack, Clarke & Buettcher, 2009).
 *
 * ```
 * score(d) = SUM over lists L of  weight(L) / (k + rank_L(d))
 * ```
 *
 * Why this instead of a weighted sum of scores:
 *
 * Every ranking signal VELVET has lives on its own scale — BM25 text score, log10 view count,
 * YouTube's own result position, a source-trust tier, chart membership, taste affinity. Adding
 * those numbers together needs hand calibration per language, per genre and per query type, and
 * one signal with a wide range silently swamps the rest. RRF only consumes *positions*, so the
 * scales stop mattering, no weights need re-tuning when a new signal is added, and a missing
 * signal simply contributes nothing instead of dragging the score towards zero.
 *
 * It is also the only sane way to keep the provider's own ordering as a strong prior instead of
 * throwing it away and re-deriving relevance from scratch.
 */
object ReciprocalRankFusion {

    /** 60 is the value from the original paper; it is also the de-facto default everywhere. */
    const val DEFAULT_K: Int = 60

    /** One input ranking. [ids] must be ordered best-first; [weight] scales its influence. */
    data class RankedList(
        val ids: List<String>,
        val weight: Double = 1.0,
    )

    /**
     * Fuses any number of ranked lists into one score per id. Ids may appear in some lists and not
     * others; an absent id gets no contribution from that list (it is not treated as rank infinity
     * with a penalty, which would make the result depend on list lengths).
     */
    fun fuse(lists: List<RankedList>, k: Int = DEFAULT_K): Map<String, Double> {
        if (lists.isEmpty()) return emptyMap()
        val safeK = k.coerceAtLeast(1)
        val scores = LinkedHashMap<String, Double>()
        for (list in lists) {
            if (list.weight == 0.0) continue
            var rank = 0
            val seen = HashSet<String>(list.ids.size)
            for (id in list.ids) {
                if (id.isBlank() || !seen.add(id)) continue
                rank += 1
                val contribution = list.weight / (safeK + rank).toDouble()
                scores[id] = (scores[id] ?: 0.0) + contribution
            }
        }
        return scores
    }

    /**
     * Builds a [RankedList] from an id -> score map, best first.
     *
     * [tieBreak] decides between *equal* scores. This matters more than it looks: RRF consumes
     * positions, so two results with identical relevance must not be separated by their id —
     * otherwise the alphabet silently becomes a ranking signal and every later tie-break is
     * dead code. [minScore] drops items that carry no evidence at all, which keeps empty signals
     * out of the fusion instead of letting them vote for arbitrary orderings.
     */
    fun rankedFromScores(
        scores: Map<String, Double>,
        weight: Double = 1.0,
        minScore: Double = 0.0,
        limit: Int = Int.MAX_VALUE,
        tieBreak: Map<String, Double> = emptyMap(),
    ): RankedList {
        val ids = scores.entries
            .asSequence()
            .filter { it.value > minScore && it.key.isNotBlank() }
            .sortedWith(
                compareByDescending<Map.Entry<String, Double>> { it.value }
                    .thenByDescending { tieBreak[it.key] ?: 0.0 }
                    .thenBy { it.key },
            )
            .map { it.key }
            .take(limit)
            .toList()
        return RankedList(ids = ids, weight = weight)
    }

    /** Builds a [RankedList] from an id -> 1-based-position map, best (lowest) position first. */
    fun rankedFromPositions(
        positions: Map<String, Int>,
        weight: Double = 1.0,
        limit: Int = Int.MAX_VALUE,
    ): RankedList {
        val ids = positions.entries
            .asSequence()
            .filter { it.value > 0 && it.key.isNotBlank() }
            .sortedWith(compareBy<Map.Entry<String, Int>> { it.value }.thenBy { it.key })
            .map { it.key }
            .take(limit)
            .toList()
        return RankedList(ids = ids, weight = weight)
    }
}
