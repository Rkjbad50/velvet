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
 * Dedicated Media3 cache for [EnginePlaybackService] (`cacheDir/engine_media`),
 * isolated from the legacy engine's `media2` cache so switching engines is always safe.
 */
@OptIn(UnstableApi::class)
internal object EngineSongCache {
    private const val MAX_BYTES = 512L * 1024L * 1024L // 512 MB

    @Volatile
    private var cache: SimpleCache? = null

    fun get(context: Context): SimpleCache = cache ?: synchronized(this) {
        cache ?: SimpleCache(
            File(context.applicationContext.cacheDir, "engine_media"),
            LeastRecentlyUsedCacheEvictor(MAX_BYTES),
            StandaloneDatabaseProvider(context.applicationContext),
        ).also { cache = it }
    }

    fun release() {
        synchronized(this) {
            runCatching { cache?.release() }
            cache = null
        }
    }
}
