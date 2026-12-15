package com.velvet.app.recommendation.graph

/**
 * One candidate handed to the sequencer.
 *
 * [relevance] is the fused ranking score (already 0..1 is ideal, but any positive scale works —
 * it is normalised internally). [tags] is whatever "sounds like" evidence is available: genre ids,
 * mood ids, language, era, tempo bucket, artist keys. Jaccard overlap on tags is the redundancy
 * proxy, so the sequencer works even with no audio embeddings at all.
 */
data class SequenceItem(
    val id: String,
    val relevance: Double,
    val artistKey: String = "",
    val albumKey: String = "",
    val tags: Set<String> = emptySet(),
)

/**
 * Turns a *set* of good candidates into an *order* that flows.
 *
 * A ranker answers "which tracks are relevant". It cannot answer "what should play next", because
 * relevance is not order-independent: five great Arijit Singh tracks in a row is a worse radio
 * than the same five interleaved. Two mechanisms handle that:
 *
 * - **MMR (Maximal Marginal Relevance)** — each next pick maximises
 *   `lambda * relevance - (1 - lambda) * maxSimilarity(already chosen)`, so novelty is paid for
 *   out of the same budget as relevance instead of being a separate penalty.
 * - **Hard gaps** — same artist not within [artistGap] slots, same album not within [albumGap].
 *   These are absolute; MMR alone still lets a dominant artist win when its relevance is high.
 *
 * If the pool is too narrow to satisfy the gaps (a five-track artist station), constraints relax
 * from album to artist rather than the sequencer returning a short list. It never silently drops
 * candidates.
 */
class DiversitySequencer(
    private val lambda: Double = 0.72,
    private val artistGap: Int = 3,
    private val albumGap: Int = 5,
) {
    fun sequence(pool: List<SequenceItem>, count: Int): List<SequenceItem> {
        if (count <= 0 || pool.isEmpty()) return emptyList()
        val target = minOf(count, pool.size)
        val maxRelevance = pool.maxOf { it.relevance }.takeIf { it > 0.0 } ?: 1.0

        val remaining = pool.sortedWith(
            compareByDescending<SequenceItem> { it.relevance }.thenBy { it.id },
        ).toMutableList()
        val chosen = ArrayList<SequenceItem>(target)

        while (chosen.size < target && remaining.isNotEmpty()) {
            var bestIndex = -1
            var bestScore = Double.NEGATIVE_INFINITY

            for (index in remaining.indices) {
                val candidate = remaining[index]
                if (!satisfiesGaps(candidate, chosen)) continue
                val relevance = (candidate.relevance / maxRelevance).coerceIn(0.0, 1.0)
                val redundancy = maxSimilarity(candidate, chosen)
                val mmr = lambda * relevance - (1.0 - lambda) * redundancy
                if (mmr > bestScore) {
                    bestScore = mmr
                    bestIndex = index
                }
            }

            // Pool too narrow for the gaps: take the most relevant remaining item rather than
            // shortening the queue.
            if (bestIndex < 0) bestIndex = 0
            chosen.add(remaining.removeAt(bestIndex))
        }
        return chosen.toList()
    }

    private fun satisfiesGaps(candidate: SequenceItem, chosen: List<SequenceItem>): Boolean {
        if (chosen.isEmpty()) return true
        val artistWindow = chosen.takeLast(artistGap - 1)
        if (candidate.artistKey.isNotBlank() &&
            artistWindow.any { it.artistKey.isNotBlank() && it.artistKey == candidate.artistKey }
        ) {
            return false
        }
        val albumWindow = chosen.takeLast(albumGap - 1)
        if (candidate.albumKey.isNotBlank() &&
            albumWindow.any { it.albumKey.isNotBlank() && it.albumKey == candidate.albumKey }
        ) {
            return false
        }
        return true
    }

    private fun maxSimilarity(candidate: SequenceItem, chosen: List<SequenceItem>): Double {
        if (chosen.isEmpty()) return 0.0
        var max = 0.0
        for (existing in chosen) {
            val sim = similarity(candidate, existing)
            if (sim > max) max = sim
        }
        return max
    }

    private fun similarity(a: SequenceItem, b: SequenceItem): Double {
        if (a.artistKey.isNotBlank() && a.artistKey == b.artistKey) return 1.0
        if (a.albumKey.isNotBlank() && a.albumKey == b.albumKey) return 0.85
        if (a.tags.isEmpty() || b.tags.isEmpty()) return 0.0
        val intersection = a.tags.count { it in b.tags }
        if (intersection == 0) return 0.0
        val union = a.tags.size + b.tags.size - intersection
        return intersection.toDouble() / union.toDouble()
    }
}
