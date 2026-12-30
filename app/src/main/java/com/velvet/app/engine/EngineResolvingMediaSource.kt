/*
 * Copyright (C) 2026 Aeri Mobile contributors (https://github.com/grapedjuice/aeri-mobile)
 * Adapted for VELVET under GNU General Public License v3.0 (GPL-3.0).
 *
 * Lazy per-item CompositeMediaSource pattern adapted from Aeri Mobile's ResolvingMediaSource.kt.
 */
package com.velvet.app.engine

import android.content.Context
import android.net.Uri
import android.os.Handler
import androidx.annotation.OptIn
import androidx.media3.common.MediaItem
import androidx.media3.common.util.UnstableApi
import androidx.media3.common.util.Util
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.FileDataSource
import androidx.media3.datasource.TransferListener
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.source.CompositeMediaSource
import androidx.media3.exoplayer.source.MediaPeriod
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import androidx.media3.exoplayer.upstream.Allocator
import com.velvet.app.VelvetApp
import com.velvet.app.data.StreamResolver
import com.velvet.app.data.isValidVideoId
import com.velvet.app.diagnostics.DiagnosticsLogger
import com.velvet.app.playback.ChunkedRangeDataSource
import com.velvet.app.playback.downloads.VelvetDownloads
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException

/**
 * Resolves a single queue item lazily ONLY when ExoPlayer prepares it.
 * Queue items never hold expiring stream URLs.
 *
 * Order (Phase 1):
 *   1. Media3 offline download cache (`VelvetDownloads`)
 *   2. Legacy downloaded file (`filesDir/downloads/<id>`)
 *   3. `StreamResolver.resolve()` (JioSaavn match + existing YouTube cascade)
 *
 * Logs `client` and `resolveMs` ONLY — never logs URLs.
 */
@OptIn(UnstableApi::class)
internal class EngineResolvingMediaSource(
    private val context: Context,
    private val sourceItem: MediaItem,
    private val scope: CoroutineScope,
) : CompositeMediaSource<Int>() {

    private var child: MediaSource? = null
    private var resolveJob: Job? = null
    private var generation = 0

    override fun getMediaItem(): MediaItem = sourceItem

    override fun prepareSourceInternal(mediaTransferListener: TransferListener?) {
        super.prepareSourceInternal(mediaTransferListener)
        val handler: Handler = Util.createHandlerForCurrentLooper()
        val gen = ++generation
        val songId = sourceItem.mediaId.takeIf(::isValidVideoId)
            ?: sourceItem.localConfiguration?.uri?.lastPathSegment?.takeIf(::isValidVideoId)

        if (songId == null) {
            val failed = ProgressiveMediaSource.Factory(failingFactory("Invalid song id")).createMediaSource(sourceItem)
            child = failed
            prepareChildSource(0, failed)
            return
        }

        // 1. Offline Media3 download cache (read-only)
        val offlineCache = VelvetDownloads.get(context, VelvetApp.http).cache
        val isOfflineCached = runCatching {
            offlineCache.getCachedSpans(songId).isNotEmpty()
        }.getOrDefault(false)
        if (isOfflineCached) {
            val offlineFactory = CacheDataSource.Factory()
                .setCache(offlineCache)
                .setUpstreamDataSourceFactory(null)
                .setFlags(CacheDataSource.FLAG_BLOCK_ON_CACHE)
            val offlineItem = sourceItem.buildUpon()
                .setCustomCacheKey(songId)
                .build()
            val c = ProgressiveMediaSource.Factory(offlineFactory).createMediaSource(offlineItem)
            child = c
            prepareChildSource(0, c)
            DiagnosticsLogger.i("EngineStream", "id=$songId client=OFFLINE_MEDIA3 resolveMs=0")
            return
        }

        // 2. Legacy downloaded file
        val legacyFile = VelvetApp.downloads.fileFor(songId)
        if (legacyFile != null && legacyFile.exists() && legacyFile.length() > 0L) {
            val localItem = sourceItem.buildUpon()
                .setUri(Uri.fromFile(legacyFile))
                .build()
            val c = ProgressiveMediaSource.Factory(FileDataSource.Factory()).createMediaSource(localItem)
            child = c
            prepareChildSource(0, c)
            DiagnosticsLogger.i("EngineStream", "id=$songId client=OFFLINE_FILE resolveMs=0")
            return
        }

        // 3. Lazy network resolve (JioSaavn + existing YouTube resolver)
        resolveJob = scope.launch {
            val startedMs = System.currentTimeMillis()
            val result = try {
                val resolved = withContext(Dispatchers.IO) {
                    StreamResolver.resolve(songId)
                }
                Result.success(resolved)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Result.failure(e)
            }
            val elapsedMs = System.currentTimeMillis() - startedMs
            handler.post {
                if (gen != generation) return@post
                val c = result.fold(
                    onSuccess = { resolved ->
                        val clen = com.velvet.app.playback.ChunkedRangeMath.extractClen(
                            Uri.parse(resolved.url).encodedQuery,
                        ) ?: 0L
                        val clientLabel = if (resolved.quality.startsWith("AAC 320")) "JIOSAAVN" else "YOUTUBE"
                        DiagnosticsLogger.i(
                            "EngineStream",
                            "id=$songId client=$clientLabel quality=${resolved.quality} rendition=${resolved.rendition} resolveMs=$elapsedMs",
                        )
                        val cacheKey = EngineSongKey.build(songId, resolved.rendition, clen)
                        val httpFactory = OkHttpDataSource.Factory(VelvetApp.http)
                        if (resolved.headers.isNotEmpty()) {
                            httpFactory.setDefaultRequestProperties(resolved.headers)
                        }
                        val chunkedFactory = DataSource.Factory {
                            ChunkedRangeDataSource(httpFactory.createDataSource())
                        }
                        val cacheFactory = CacheDataSource.Factory()
                            .setCache(EngineSongCache.get(context))
                            .setUpstreamDataSourceFactory(chunkedFactory)
                            .setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)
                        val resolvedItem = sourceItem.buildUpon()
                            .setUri(Uri.parse(resolved.url))
                            .setCustomCacheKey(cacheKey)
                            .build()
                        ProgressiveMediaSource.Factory(cacheFactory).createMediaSource(resolvedItem)
                    },
                    onFailure = { e ->
                        DiagnosticsLogger.w(
                            "EngineStream",
                            "id=$songId FAILED resolveMs=$elapsedMs error=${e.javaClass.simpleName}",
                        )
                        ProgressiveMediaSource.Factory(failingFactory(e.message ?: "Stream unavailable"))
                            .createMediaSource(sourceItem)
                    },
                )
                child = c
                prepareChildSource(0, c)
            }
        }
    }

    override fun createPeriod(
        id: MediaSource.MediaPeriodId,
        allocator: Allocator,
        startPositionUs: Long,
    ): MediaPeriod {
        val c = child ?: throw IllegalStateException("Child MediaSource not prepared")
        return c.createPeriod(id, allocator, startPositionUs)
    }

    override fun releasePeriod(mediaPeriod: MediaPeriod) {
        child?.releasePeriod(mediaPeriod)
    }

    override fun onChildSourceInfoRefreshed(
        childSourceId: Int,
        mediaSource: MediaSource,
        newTimeline: androidx.media3.common.Timeline,
    ) {
        refreshSourceInfo(newTimeline)
    }

    override fun releaseSourceInternal() {
        generation++
        resolveJob?.cancel()
        resolveJob = null
        child = null
        super.releaseSourceInternal()
    }

    private fun failingFactory(reason: String): DataSource.Factory = DataSource.Factory {
        object : DataSource {
            override fun addTransferListener(transferListener: TransferListener) = Unit
            override fun open(dataSpec: DataSpec): Long = throw IOException(reason)
            override fun read(buffer: ByteArray, offset: Int, length: Int): Int = throw IOException(reason)
            override fun getUri(): Uri? = null
            override fun close() = Unit
        }
    }
}
