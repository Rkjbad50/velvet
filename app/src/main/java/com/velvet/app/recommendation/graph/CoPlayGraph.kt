package com.velvet.app.recommendation.graph

import kotlinx.serialization.Serializable
import kotlin.math.pow

/** One persisted edge. The graph survives restarts by serialising these. */
@Serializable
data class GraphEdge(val from: String, val to: String, val weight: Double)

/**
 * Sparse, time-decaying co-occurrence graph: "which tracks belong together".
 *
 * This is the piece that turns similarity from a *guess* into *evidence*. Two independent
 * sources feed it:
 *
 * 1. [recordRadioPanel] — every YouTube Music radio panel is a free human-curated (and ML-ranked)
 *    statement that those tracks belong in the same listening session. One panel is weak
 *    evidence; the same pair appearing across many panels, many seeds and many days is strong.
 * 2. [recordPlayback] — the user actually letting track B follow track A is the strongest signal
 *    the app can observe without an account.
 *
 * Weights decay with a half-life so that a taste that changed six months ago stops steering
 * autoplay. Nodes are pruned to [maxNeighboursPerNode] so memory stays bounded on a phone.
 *
 * Threading: synchronized internally so background radio fetches and main/playback hooks can
 * safely record and export without ConcurrentModificationException.
 */
class CoPlayGraph(
    private val maxNeighboursPerNode: Int = 64,
    private val minEdgeWeight: Double = 0.02,
    private val halfLifeDays: Double = 45.0,
    /** A radio panel is weaker evidence than the user actually playing the pair back to back. */
    private val radioScale: Double = 0.35,
    /** How far down a radio panel a pairwise (track i <-> track j) edge is worth recording. */
    private val radioWindow: Int = 8,
    /** Reverse edges let a track that was never used as a seed still have neighbours. */
    private val reverseScale: Double = 0.5,
) {
    private val lock = Any()
    private val adjacency = HashMap<String, HashMap<String, Double>>()
    private var lastDecayMs: Long = 0L

    val nodeCount: Int get() = synchronized(lock) { adjacency.size }

    fun edgeCount(): Int = synchronized(lock) {
        var total = 0
        for (edges in adjacency.values) total += edges.size
        return total
    }

    fun weight(from: String, to: String): Double = synchronized(lock) {
        adjacency[from]?.get(to) ?: 0.0
    }

    /**
     * Learns from one ordered YouTube Music radio panel for [seedId].
     *
     * Position matters twice: the seed's own edge to an item decays with how far down the panel it
     * sat, and the pairwise edges between panel items decay with their distance, so the graph
     * encodes "these four songs flow together" rather than "these thirty songs are all equally
     * related".
     */
    fun recordRadioPanel(
        seedId: String,
        orderedTargets: List<String>,
        atMillis: Long = System.currentTimeMillis(),
    ) {
        if (seedId.isBlank()) return
        val targets = orderedTargets.asSequence()
            .filter { it.isNotBlank() && it != seedId }
            .distinct()
            .take(radioWindow * 4)
            .toList()
        if (targets.isEmpty()) return
        synchronized(lock) {
            maybeDecay(atMillis)

            targets.forEachIndexed { index, target ->
                val positionWeight = 1.0 / (1.0 + index * 0.5)
                addEdge(seedId, target, radioScale * positionWeight)
            }

            for (i in targets.indices) {
                val windowEnd = minOf(targets.size, i + radioWindow)
                for (j in i + 1 until windowEnd) {
                    val gap = j - i
                    val pairWeight = radioScale * 0.5 / gap
                    if (pairWeight >= minEdgeWeight) addEdge(targets[i], targets[j], pairWeight)
                }
            }
        }
    }

    /**
     * Learns from a real user transition.
     *
     * A skip or a track abandoned early is weak *positive* evidence, not negative evidence: the
     * pair still appeared together in the session, it just did not work. We do not model negative
     * edges because with phone-scale data they mostly encode "the user was in a hurry".
     */
    fun recordPlayback(
        fromId: String,
        toId: String,
        completionRatio: Double = 1.0,
        skipped: Boolean = false,
        atMillis: Long = System.currentTimeMillis(),
    ) {
        if (fromId.isBlank() || toId.isBlank() || fromId == toId) return
        val strength = when {
            skipped -> 0.15
            completionRatio >= 0.5 -> 1.0
            else -> 0.4
        }
        synchronized(lock) {
            maybeDecay(atMillis)
            addEdge(fromId, toId, strength)
        }
    }

    /**
     * Outgoing neighbours of [id] as a probability distribution over at most [limit] tracks.
     * Normalised so a node with 3 edges and a node with 60 edges are comparable.
     */
    fun neighbours(id: String, limit: Int = 32): Map<String, Double> = synchronized(lock) {
        neighboursLocked(id, limit)
    }

    private fun neighboursLocked(id: String, limit: Int): Map<String, Double> {
        val edges = adjacency[id] ?: return emptyMap()
        val top = edges.entries
            .sortedWith(compareByDescending<Map.Entry<String, Double>> { it.value }.thenBy { it.key })
            .take(limit)
        val total = top.sumOf { it.value }
        if (total <= 0.0) return emptyMap()
        val out = LinkedHashMap<String, Double>(top.size)
        for (entry in top) out[entry.key] = entry.value / total
        return out
    }

    /** Raw (unnormalised) neighbour weights, for diagnostics and tests. */
    fun rawNeighbours(id: String): Map<String, Double> = synchronized(lock) {
        adjacency[id]?.toMap() ?: emptyMap()
    }

    /**
     * Multi-seed expansion: 1-hop neighbours of every seed plus damped 2-hop neighbours.
     *
     * The 2-hop step is what makes "similar songs" find the second ring (a song by a different
     * artist that keeps appearing next to this one) instead of only the immediate radio page.
     * [damping] keeps 2-hop from overwhelming direct evidence.
     */
    fun expand(
        seedWeights: Map<String, Double>,
        damping: Double = 0.5,
        limit: Int = 40,
        exclude: Set<String> = emptySet(),
    ): Map<String, Double> = synchronized(lock) {
        val out = HashMap<String, Double>()
        for ((seed, seedWeight) in seedWeights) {
            if (seed.isBlank() || seedWeight <= 0.0) continue
            val firstHop = neighboursLocked(seed, limit)
            for ((firstId, firstProb) in firstHop) {
                if (firstId != seed && firstId !in exclude) {
                    out[firstId] = (out[firstId] ?: 0.0) + seedWeight * firstProb
                }
                val secondHop = neighboursLocked(firstId, limit)
                for ((secondId, secondProb) in secondHop) {
                    if (secondId == seed || secondId == firstId || secondId in exclude) continue
                    out[secondId] = (out[secondId] ?: 0.0) + seedWeight * damping * firstProb * secondProb
                }
            }
        }
        out.entries
            .sortedWith(compareByDescending<Map.Entry<String, Double>> { it.value }.thenBy { it.key })
            .take(limit * 4)
            .associate { it.key to it.value }
    }

    /** Applies one half-life step of decay. Called lazily at most every 6 hours. */
    fun decay(nowMillis: Long = System.currentTimeMillis()) = synchronized(lock) {
        if (adjacency.isEmpty()) {
            lastDecayMs = nowMillis
            return@synchronized
        }
        if (lastDecayMs == 0L) {
            lastDecayMs = nowMillis
            return@synchronized
        }
        val elapsedDays = (nowMillis - lastDecayMs).toDouble() / DAY_MS
        if (elapsedDays <= 0.0) return@synchronized
        val factor = 0.5.pow(elapsedDays / halfLifeDays)
        if (factor >= 0.999) return@synchronized

        val deadNodes = ArrayList<String>()
        for ((node, edges) in adjacency) {
            val deadTargets = ArrayList<String>()
            for ((target, value) in edges) {
                val decayed = value * factor
                if (decayed < minEdgeWeight) deadTargets.add(target) else edges[target] = decayed
            }
            deadTargets.forEach { edges.remove(it) }
            if (edges.isEmpty()) deadNodes.add(node) else prune(node)
        }
        deadNodes.forEach { adjacency.remove(it) }
        lastDecayMs = nowMillis
    }

    fun export(): List<GraphEdge> = synchronized(lock) {
        val out = ArrayList<GraphEdge>()
        for ((from, edges) in adjacency) {
            for ((to, value) in edges) out.add(GraphEdge(from, to, value))
        }
        out
    }

    fun import(edges: List<GraphEdge>) = synchronized(lock) {
        for (edge in edges) addDirected(edge.from, edge.to, edge.weight)
    }

    fun clear() = synchronized(lock) {
        adjacency.clear()
        lastDecayMs = 0L
    }

    private fun maybeDecay(nowMillis: Long) {
        if (lastDecayMs == 0L) {
            lastDecayMs = nowMillis
            return
        }
        if (nowMillis - lastDecayMs >= DECAY_INTERVAL_MS) decay(nowMillis)
    }

    private fun addEdge(from: String, to: String, weight: Double) {
        if (from.isBlank() || to.isBlank() || from == to || weight <= 0.0) return
        addDirected(from, to, weight)
        addDirected(to, from, weight * reverseScale)
    }

    private fun addDirected(from: String, to: String, weight: Double) {
        if (weight <= 0.0) return
        val edges = adjacency.getOrPut(from) { HashMap() }
        edges[to] = (edges[to] ?: 0.0) + weight
        if (edges.size > maxNeighboursPerNode) prune(from)
    }

    private fun prune(node: String) {
        val edges = adjacency[node] ?: return
        if (edges.size <= maxNeighboursPerNode) return
        val keep = edges.entries
            .sortedWith(compareByDescending<Map.Entry<String, Double>> { it.value }.thenBy { it.key })
            .take(maxNeighboursPerNode)
        val pruned = HashMap<String, Double>(maxNeighboursPerNode * 2)
        for (entry in keep) pruned[entry.key] = entry.value
        adjacency[node] = pruned
    }

    private companion object {
        const val DAY_MS = 86_400_000L
        const val DECAY_INTERVAL_MS = 6L * 60L * 60L * 1000L
    }
}
