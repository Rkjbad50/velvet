/*
 * Copyright (C) 2026 Aeri Mobile contributors (https://github.com/grapedjuice/aeri-mobile)
 * Adapted for VELVET under GNU General Public License v3.0 (GPL-3.0).
 *
 * Queue origins, insertion plan, and shuffle ordering adapted from Aeri Mobile's
 * Queue.kt, QueueRules.kt, and ShuffleRules.kt.
 */
package com.velvet.app.engine

import android.os.Bundle
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.source.ShuffleOrder
import kotlinx.serialization.Serializable
import kotlin.random.Random

/** Why an item is in the ExoPlayer queue (the single source of truth). */
@Serializable
enum class EngineOrigin {
    User,
    Context,
    Auto,
    Smart,
}

/** Bundle extra key stored on each [MediaItem]'s metadata extras. */
internal const val EXTRA_ENGINE_ORIGIN = "velvet_engine_origin"

internal fun MediaItem.engineOrigin(): EngineOrigin {
    val raw = mediaMetadata.extras?.getString(EXTRA_ENGINE_ORIGIN) ?: return EngineOrigin.Context
    return EngineOrigin.entries.firstOrNull { it.name == raw } ?: EngineOrigin.Context
}

internal fun MediaItem.withEngineOrigin(origin: EngineOrigin): MediaItem {
    val nextExtras = Bundle(mediaMetadata.extras ?: Bundle()).apply {
        putString(EXTRA_ENGINE_ORIGIN, origin.name)
    }
    return buildUpon()
        .setMediaMetadata(mediaMetadata.buildUpon().setExtras(nextExtras).build())
        .build()
}

/**
 * Pure, testable queue rules matching Aeri Mobile's `QueuePlan` and `ShuffleRules`.
 */
internal object EngineQueuePlan {

    /** Play next: immediately after the current song (or 0 when queue is empty). */
    fun playNextAt(size: Int, currentIndex: Int): Int =
        if (size <= 0) 0 else (currentIndex + 1).coerceIn(0, size)

    /** Add to queue: immediately after existing contiguous `User` songs following `currentIndex`. */
    fun addToQueueAt(origins: List<EngineOrigin>, currentIndex: Int): Int {
        if (origins.isEmpty()) return 0
        var at = (currentIndex + 1).coerceIn(0, origins.size)
        while (at < origins.size && origins[at] == EngineOrigin.User) at++
        return at
    }

    /** Rest of a list: after list's own songs and `User` songs, before the trailing `Auto` songs. */
    fun restAt(origins: List<EngineOrigin>, currentIndex: Int): Int {
        var next = (currentIndex + 1).coerceIn(0, origins.size)
        while (next < origins.size && origins[next] == EngineOrigin.User) next++
        val listEnd = origins.indexOfLast { it != EngineOrigin.Auto } + 1
        return maxOf(next, listEnd).coerceIn(0, origins.size)
    }

    /**
     * Shuffle order:
     * - Current song first
     * - Contiguous `User`-added songs right after current (in their added order)
     * - Everything else shuffled
     */
    fun shuffleOrder(
        size: Int,
        currentIndex: Int,
        origins: List<EngineOrigin>,
        random: Random = Random.Default,
    ): IntArray {
        if (size <= 0) return IntArray(0)
        if (currentIndex !in 0 until size) return (0 until size).shuffled(random).toIntArray()
        val userNext = (currentIndex + 1 until size)
            .takeWhile { origins.getOrNull(it) == EngineOrigin.User }
        val head = listOf(currentIndex) + userNext
        val taken = head.toSet()
        val rest = (0 until size).filter { it !in taken }.shuffled(random)
        return (head + rest).toIntArray()
    }

    /** With autoplay OFF, playback pauses before the first `Auto` song plays. */
    fun shouldPauseForAutoplayOff(nextOrigin: EngineOrigin, autoplayEnabled: Boolean): Boolean =
        nextOrigin == EngineOrigin.Auto && !autoplayEnabled

    /** Validates that [order] is a full permutation of `0 until size`. */
    fun isPermutation(order: IntArray, size: Int): Boolean {
        if (order.size != size) return false
        val seen = BooleanArray(size)
        for (i in order) {
            if (i !in 0 until size || seen[i]) return false
            seen[i] = true
        }
        return true
    }
}

/**
 * Custom Media3 [ShuffleOrder] preserving the exact order produced by [EngineQueuePlan.shuffleOrder].
 */
@OptIn(UnstableApi::class)
internal class EngineQueueShuffleOrder(private val order: IntArray) : ShuffleOrder {
    private val indexInOrder = IntArray(order.size).apply {
        order.forEachIndexed { pos, idx -> this[idx] = pos }
    }

    override fun getLength(): Int = order.size

    override fun getNextIndex(index: Int): Int {
        val pos = indexInOrder.getOrNull(index) ?: return C.INDEX_UNSET
        return if (pos + 1 < order.size) order[pos + 1] else C.INDEX_UNSET
    }

    override fun getPreviousIndex(index: Int): Int {
        val pos = indexInOrder.getOrNull(index) ?: return C.INDEX_UNSET
        return if (pos - 1 >= 0) order[pos - 1] else C.INDEX_UNSET
    }

    override fun getLastIndex(): Int = order.lastOrNull() ?: C.INDEX_UNSET

    override fun getFirstIndex(): Int = order.firstOrNull() ?: C.INDEX_UNSET

    override fun cloneAndInsert(insertionIndex: Int, insertionCount: Int): ShuffleOrder {
        val shifted = order.map { if (it >= insertionIndex) it + insertionCount else it }.toMutableList()
        for (i in 0 until insertionCount) {
            shifted.add(insertionIndex + i)
        }
        return EngineQueueShuffleOrder(shifted.toIntArray())
    }

    override fun cloneAndRemove(indexFrom: Int, indexToExclusive: Int): ShuffleOrder {
        val removed = indexToExclusive - indexFrom
        val next = order.filter { it !in indexFrom until indexToExclusive }
            .map { if (it >= indexToExclusive) it - removed else it }
            .toIntArray()
        return EngineQueueShuffleOrder(next)
    }

    override fun cloneAndClear(): ShuffleOrder = EngineQueueShuffleOrder(IntArray(0))

    fun toList(): List<Int> = order.toList()
}
