package com.velvet.app.recommendation.engine

/**
 * Appends a fresh batch when the queue runs out.
 *
 * Behaviour adapted from Spotube's `handleQueueCompletion` (AGPL-3) — re-implemented, not copied.
 * The three guards are the whole point: an in-flight flag so two completions cannot double-append,
 * a suppression flag so a user who turned autoplay off is respected, and a seed cap so a 200-track
 * queue does not turn into a 200-seed query.
 */
class EndlessPlaybackController(
    private val fetchRecommendations: suspend (seedIds: List<String>, limit: Int) -> List<String>,
    private val isEligible: (String) -> Boolean,
    private val append: (List<String>) -> Unit,
    private val seedCount: Int = 5,
    private val batchSize: Int = 20,
    private val random: kotlin.random.Random = kotlin.random.Random.Default,
) {
    @Volatile
    private var fetching = false

    /** Set from the user's autoplay toggle. Never append while this is true. */
    @Volatile
    var suppressed: Boolean = false

    suspend fun onQueueCompleted(queueIds: List<String>, alreadyPlayed: Set<String>) {
        if (fetching || suppressed) return
        val seeds = if (queueIds.size <= seedCount) queueIds else queueIds.shuffled(random).take(seedCount)
        if (seeds.isEmpty()) return

        fetching = true
        try {
            val batch = fetchRecommendations(seeds, batchSize)
                .filter { it.isNotBlank() }
                .filter { it !in alreadyPlayed }
                .distinct()
                .filter(isEligible)
            if (batch.isNotEmpty()) append(batch)
        } finally {
            fetching = false
        }
    }
}
