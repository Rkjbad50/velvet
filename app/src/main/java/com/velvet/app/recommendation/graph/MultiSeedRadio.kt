package com.velvet.app.recommendation.graph

/**
 * YouTube Music radio seed tokens, verified against SimpMusic's RadioBuilderViewModel (GPL-3).
 * Kept as pure strings so they can be tested without a network call.
 */
object RadioSeedTokens {
    /** One song's radio. */
    fun song(videoId: String): String = "RDAMVM$videoId"

    /** Replay Mix for a song — the personalised "more like your week" mix. */
    fun replayMix(videoId: String): String = "RDATv$videoId"

    /** Genre radio. */
    fun genre(genreId: String): String = "RDATG${genreId}E"

    /** Artist radio. */
    fun artist(channelId: String): String = "RDAO$channelId"

    fun isRadioId(id: String?): Boolean =
        id != null && (id.startsWith("RDAMVM") || id.startsWith("RDAT") ||
            id.startsWith("RDATG") || id.startsWith("RDAO") || id.startsWith("RDCLAK"))
}

/**
 * Merges the radio of several seeds into one ordered list.
 *
 * A single seed gives one neighbourhood, so autoplay stays inside that neighbourhood and drifts.
 * Several seeds — the current track plus the last two played — describe the session instead, and
 * a track that two seeds agree on outranks a track only one seed offered.
 *
 * Fusion is reciprocal rank, the same rule used elsewhere in the app: score = SUM weight / (k + rank).
 */
object MultiSeedRadio {

    const val DEFAULT_K = 60

    /**
     * @param seedPages seed id -> that seed's radio page, already ordered by the server.
     * @param weights seed id -> weight, so the current track can outvote recent history.
     */
    fun merge(
        seedPages: Map<String, List<String>>,
        weights: Map<String, Double> = emptyMap(),
        k: Int = DEFAULT_K,
        limit: Int = 40,
    ): List<String> {
        val scores = LinkedHashMap<String, Double>()
        for ((seed, page) in seedPages) {
            val weight = weights[seed] ?: 1.0
            if (weight <= 0.0) continue
            var rank = 0
            val seen = HashSet<String>(page.size)
            for (id in page) {
                if (id.isBlank() || !seen.add(id)) continue
                rank += 1
                scores[id] = (scores[id] ?: 0.0) + weight / (k + rank).toDouble()
            }
        }
        // The seeds themselves are never candidates.
        seedPages.keys.forEach { scores.remove(it) }
        return scores.entries
            .sortedWith(compareByDescending<Map.Entry<String, Double>> { it.value }.thenBy { it.key })
            .map { it.key }
            .take(limit)
    }
}
