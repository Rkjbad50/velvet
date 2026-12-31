/*
 * Copyright (C) 2026 Aeri Mobile contributors (https://github.com/grapedjuice/aeri-mobile)
 * Adapted for VELVET under GNU General Public License v3.0 (GPL-3.0).
 *
 * SongKey format adapted from Aeri Mobile's SongCache.kt so bytes from two different
 * renditions or sizes of the same song are never mixed.
 */
package com.velvet.app.engine

import android.content.Context
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.database.StandaloneDatabaseProvider
import androidx.media3.datasource.cache.LeastRecentlyUsedCacheEvictor
import androidx.media3.datasource.cache.SimpleCache
import java.io.File

/**
 * Pure cache key builder adapted from Aeri Mobile's `SongKey`.
 * Key encodes song id + exact format/rendition + byte length (when known).
 */
internal object EngineSongKey {
    fun build(songId: String, rendition: String, sizeBytes: Long): String {
        val cleanRendition = rendition.trim().replace('|', '_').ifBlank { "default" }
        val safeSize = sizeBytes.coerceAtLeast(0L)
        return "$songId|$cleanRendition|$safeSize"
    }

    fun prefix(songId: String): String = "$songId|"

    fun songIdOf(key: String): String = key.substringBefore('|')

    fun parse(key: String): Triple<String, String, Long>? {
        val parts = key.split('|')
        if (parts.size != 3) return null
        val id = parts[0].takeIf { it.isNotBlank() } ?: return null
        val rendition = parts[1].takeIf { it.isNotBlank() } ?: return null
        val size = parts[2].toLongOrNull()?.takeIf { it >= 0L } ?: return null
        return Triple(id, rendition, size)
    }
}

/**
 * Dedicated Media3 cache for [EnginePlaybackService] (`cacheDir/engine_media`).
 */
@OptIn(UnstableApi::class)
internal object EngineSongCache {
    private const val MIN_BYTES = 128L * 1024L * 1024L // 128 MB
    private const val MAX_BYTES = 512L * 1024L * 1024L // 512 MB

    @Volatile
    private var cache: SimpleCache? = null

    fun cacheDir(context: Context): File =
        File(context.applicationContext.cacheDir, "engine_media")

    private fun resolveMaxBytes(dir: File): Long {
        val available = runCatching { dir.usableSpace }.getOrDefault(MAX_BYTES)
        return (available / 4L).coerceIn(MIN_BYTES, MAX_BYTES)
    }

    fun get(context: Context): SimpleCache = cache ?: synchronized(this) {
        val dir = cacheDir(context).apply { if (!exists()) mkdirs() }
        cache ?: SimpleCache(
            dir,
            LeastRecentlyUsedCacheEvictor(resolveMaxBytes(dir)),
            StandaloneDatabaseProvider(context.applicationContext),
        ).also { cache = it }
    }

    /** Returns bytes currently used by the engine streaming cache. Call off the main thread. */
    fun cacheBytes(context: Context): Long {
        val active = cache
        if (active != null) {
            return runCatching { active.cacheSpace }.getOrDefault(0L)
        }
        val dir = cacheDir(context)
        if (!dir.exists()) return 0L
        return runCatching {
            dir.walkTopDown().filter { it.isFile }.sumOf { it.length() }
        }.getOrDefault(0L)
    }

    /** Clears only the streaming cache (`cacheDir/engine_media`). Never touches downloads. */
    fun clear(context: Context) {
        val active = cache
        if (active != null) {
            runCatching {
                active.keys.toList().forEach { key ->
                    runCatching { active.removeResource(key) }
                }
            }
            return
        }
        val dir = cacheDir(context)
        if (dir.exists()) {
            runCatching { dir.deleteRecursively() }
        }
    }

    /** Deletes the legacy `cacheDir/media2` directory once, off the main thread. */
    fun deleteLegacyMedia2Once(context: Context) {
        val legacyDir = File(context.applicationContext.cacheDir, "media2")
        if (legacyDir.exists()) {
            runCatching { legacyDir.deleteRecursively() }
        }
    }

    fun release() {
        synchronized(this) {
            runCatching { cache?.release() }
            cache = null
        }
    }
}
