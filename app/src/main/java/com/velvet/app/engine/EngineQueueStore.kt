/*
 * Copyright (C) 2026 Aeri Mobile contributors (https://github.com/grapedjuice/aeri-mobile)
 * Adapted for VELVET under GNU General Public License v3.0 (GPL-3.0).
 *
 * Queue persistence pattern adapted from Aeri Mobile's QueueStore.kt.
 */
package com.velvet.app.engine

import com.velvet.app.data.Song
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File

@Serializable
internal data class EngineSavedItem(
    val id: String,
    val title: String,
    val artist: String,
    val durationSec: Long = 0L,
    val thumb: String? = null,
    val album: String? = null,
    val origin: EngineOrigin = EngineOrigin.Context,
) {
    fun toSong(): Song = Song(
        id = id,
        title = title,
        artist = artist,
        durationSec = durationSec,
        thumb = thumb,
        album = album,
    )

    companion object {
        fun fromSong(song: Song, origin: EngineOrigin): EngineSavedItem = EngineSavedItem(
            id = song.id,
            title = song.title,
            artist = song.artist,
            durationSec = song.durationSec,
            thumb = song.thumb,
            album = song.album,
            origin = origin,
        )
    }
}

@Serializable
internal data class EngineSavedQueue(
    val items: List<EngineSavedItem>,
    val index: Int = 0,
    val positionMs: Long = 0L,
    val shuffle: Boolean = false,
    val repeatMode: Int = 0,
    val shuffleOrder: List<Int>? = null,
) {
    fun validatedShuffleOrder(): IntArray? {
        if (!shuffle || items.isEmpty()) return null
        val candidate = shuffleOrder?.toIntArray()
        if (candidate != null && EngineQueuePlan.isPermutation(candidate, items.size)) return candidate
        return EngineQueuePlan.shuffleOrder(items.size, index, items.map { it.origin })
    }
}

/**
 * Persists the new engine's ExoPlayer queue as JSON (`filesDir/engine_queue.json`).
 * Safe atomic write (temp file -> rename) so app kills never corrupt the saved queue.
 */
internal class EngineQueueStore(private val file: File) {
    private val json = Json { ignoreUnknownKeys = true }

    fun encode(q: EngineSavedQueue): String {
        val capped = if (q.items.size <= MAX_ITEMS) {
            q
        } else {
            val start = (q.index - 50).coerceIn(0, (q.items.size - MAX_ITEMS).coerceAtLeast(0))
            val kept = q.items.drop(start).take(MAX_ITEMS)
            q.copy(
                items = kept,
                index = (q.index - start).coerceIn(0, kept.lastIndex),
                shuffleOrder = null,
            )
        }
        return json.encodeToString(capped)
    }

    fun decode(raw: String): EngineSavedQueue? = runCatching {
        val decoded = json.decodeFromString<EngineSavedQueue>(raw)
        if (decoded.items.isEmpty()) return null
        val safeIdx = decoded.index.coerceIn(0, decoded.items.lastIndex)
        val safePos = decoded.positionMs.coerceAtLeast(0L)
        val safeRepeat = decoded.repeatMode.coerceIn(0, 2)
        val safeOrder = decoded.shuffleOrder?.takeIf {
            decoded.shuffle && EngineQueuePlan.isPermutation(it.toIntArray(), decoded.items.size)
        }
        decoded.copy(index = safeIdx, positionMs = safePos, repeatMode = safeRepeat, shuffleOrder = safeOrder)
    }.getOrNull()

    fun read(): EngineSavedQueue? = runCatching {
        if (!file.exists() || file.length() == 0L) return null
        decode(file.readText())
    }.getOrNull()

    fun save(queue: EngineSavedQueue?) {
        runCatching {
            if (queue == null || queue.items.isEmpty()) {
                file.delete()
                return
            }
            file.parentFile?.mkdirs()
            val tmp = File(file.parentFile, "${file.name}.tmp")
            tmp.writeText(encode(queue))
            if (!tmp.renameTo(file)) {
                tmp.copyTo(file, overwrite = true)
                tmp.delete()
            }
        }
    }

    companion object {
        const val MAX_ITEMS = 500
    }
}
