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
import androidx.media3.common.Timeline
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
import com.velvet.app.data.JioSaavnSource
import com.velvet.app.data.Song
import com.velvet.app.data.StreamResolver
import com.velvet.app.data.isValidVideoId
import com.velvet.app.diagnostics.DiagnosticsLogger
import com.velvet.app.playback.ChunkedRangeDataSource
import com.velvet.app.playback.ChunkedRangeMath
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
 *
 * Phase 2 order:
 *   1. Media3 offline download cache (`VelvetDownloads`)
 *   2. Legacy downloaded file (`filesDir/downloads/<id>`)
 *   3. JioSaavn exact match (when song hint is available or `js_` id)
 *   4. Aeri `VISIONOS` (direct, no signature/throttle)
 *   5. Aeri `IOS_PRODUCER` (direct AAC fallback)
 *   6. Legacy `StreamResolver.resolve()` (`ANDROID_VR` / `NewPipe` last resort)
 *
 * Skips any source currently blocked by [refusals] (10-minute block after 2nd 403/410).
 * Logs `client`, `quality`, `rendition`, and `resolveMs` ONLY — never logs URLs.
 */
@OptIn(UnstableApi::class)
internal class EngineResolvingMediaSource(
    private val context: Context,
    private val sourceItem: MediaItem,
    private val scope: CoroutineScope,
    private val refusals: EngineRefusalTracker,
    private val onSourceResolved: (songId: String, source: String, quality: String) -> Unit = { _, _, _ -> },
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
            onSourceResolved(songId, "OFFLINE_MEDIA3", "OFFLINE")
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
            onSourceResolved(songId, "OFFLINE_FILE", "OFFLINE")
            DiagnosticsLogger.i("EngineStream", "id=$songId client=OFFLINE_FILE resolveMs=0")
            return
        }

        // 3. Lazy network resolve with Aeri client order + refusal filtering
        val dataSaver = runCatching { VelvetApp.library.data.value.dataSaver }.getOrDefault(false)
        val songHint = songHintFromItem(sourceItem, songId)
        resolveJob = scope.launch {
            val startedMs = System.currentTimeMillis()
            val result = try {
                val resolved = withContext(Dispatchers.IO) {
                    resolveInOrder(songId, songHint, dataSaver)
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
                        onSourceResolved(songId, resolved.source, resolved.quality)
                        DiagnosticsLogger.i(
                            "EngineStream",
                            "id=$songId client=${resolved.source} quality=${resolved.quality} rendition=${resolved.rendition} size=${resolved.contentLength} resolveMs=$elapsedMs",
                        )
                        val cacheKey = EngineSongKey.build(songId, "${resolved.source}_${resolved.rendition}", resolved.contentLength)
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

    private fun resolveInOrder(songId: String, hint: Song?, dataSaver: Boolean): EngineResolvedAudio {
        var lastError: Throwable? = null

        // Tier 1: JioSaavn exact match (direct id or hint match)
        if (!refusals.isBlocked(songId, "JIOSAAVN")) {
            val js = runCatching {
                when {
                    JioSaavnSource.isJioSaavnId(songId) ->
                        JioSaavnSource.resolveById(songId, dataSaver = dataSaver)
                    hint != null ->
                        JioSaavnSource.resolve(
                            videoId = songId,
                            title = hint.title,
                            artist = hint.artist,
                            durationSec = hint.durationSec.toInt(),
                            dataSaver = dataSaver,
                        )
                    else -> null
                }
            }.onFailure { lastError = it }.getOrNull()
            if (js != null) {
                return EngineResolvedAudio(
                    url = js.url,
                    source = "JIOSAAVN",
                    quality = js.quality,
                    rendition = js.rendition,
                    contentLength = 0L,
                    headers = js.headers,
                )
            }
        }

        // Tier 2: Aeri Mobile YouTube clients in exact order (VISIONOS, then IOS_PRODUCER)
        for (client in EngineYouTubeClient.CLIENT_ORDER) {
            if (refusals.isBlocked(songId, client.name)) continue
            val yt = runCatching {
                EngineYouTubeFetcher.resolve(VelvetApp.http, songId, client, dataSaver)
            }.onFailure {
                lastError = it
                DiagnosticsLogger.w("EngineStream", "id=$songId client=${client.name} failed=${it.message?.take(80)}")
            }.getOrNull()
            if (yt != null) return yt
        }

        // Tier 3: Existing VELVET StreamResolver fallback (ANDROID_VR / NewPipe)
        if (!refusals.isBlocked(songId, "LEGACY_YT")) {
            val legacy = runCatching {
                if (hint != null) StreamResolver.resolve(songId, hint) else StreamResolver.resolve(songId)
            }.onFailure { lastError = it }.getOrNull()
            if (legacy != null) {
                val clen = ChunkedRangeMath.extractClen(Uri.parse(legacy.url).encodedQuery) ?: 0L
                return EngineResolvedAudio(
                    url = legacy.url,
                    source = "LEGACY_YT",
                    quality = legacy.quality,
                    rendition = legacy.rendition,
                    contentLength = clen,
                    headers = legacy.headers,
                )
            }
        }

        throw (lastError as? IOException ?: IOException(lastError?.message ?: "All sources unavailable for $songId"))
    }

    private fun songHintFromItem(item: MediaItem, songId: String): Song? {
        val md = item.mediaMetadata
        val title = md.title?.toString()?.takeIf { it.isNotBlank() } ?: return null
        val artist = md.artist?.toString().orEmpty()
        return Song(
            id = songId,
            title = title,
            artist = artist,
            durationSec = 0L,
            thumb = md.artworkUri?.toString(),
            album = md.albumTitle?.toString(),
        )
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
        newTimeline: Timeline,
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
