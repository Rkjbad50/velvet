package com.velvet.app.playback.downloads

import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.cache.CacheWriter
import androidx.media3.datasource.cache.ContentMetadata
import androidx.media3.datasource.cache.ContentMetadataMutations
import androidx.media3.datasource.cache.SimpleCache
import androidx.media3.exoplayer.offline.Downloader
import com.velvet.app.data.StreamResolver
import com.velvet.app.diagnostics.DiagnosticsLogger
import java.io.IOException

/**
 * Media3 [Downloader] that resolves the stream URL dynamically when the download starts or resumes.
 * Never persists URLs. Pins `rendition` inside cache metadata and resets partial bytes on mismatch
 * so two different sources/bitrates are never concatenated into a corrupt file.
 */
@OptIn(UnstableApi::class)
class ResolvingDownloader(
    private val songId: String,
    private val cache: SimpleCache,
    private val upstreamFactory: DataSource.Factory,
    private val indexStore: DownloadIndexStore,
) : Downloader {

    @Volatile
    private var cancelled = false

    @Volatile
    private var activeWriter: CacheWriter? = null

    override fun download(progressListener: Downloader.ProgressListener?) {
        if (cancelled) return
        val hint = indexStore.get(songId)?.song
        if (hint != null) StreamResolver.rememberSongHint(hint)

        val resolved = try {
            StreamResolver.resolve(songId, hint)
        } catch (e: Exception) {
            throw IOException("Stream resolve failed for $songId: ${e.message}", e)
        }
        if (cancelled) return

        val key = songId
        val existingMeta = cache.getContentMetadata(key)
        val keptRendition = existingMeta.get(META_RENDITION, "").orEmpty()
        val keptLength = ContentMetadata.getContentLength(existingMeta)
        val newRendition = resolved.rendition.ifBlank { "unknown" }

        if (shouldResetPartialDownload(keptRendition.ifBlank { null }, newRendition, keptLength, -1L)) {
            DiagnosticsLogger.w("DownloadsV2", "Rendition changed for $songId ($keptRendition -> $newRendition); resetting partial cache")
            cache.removeResource(key)
        }

        val dataSpec = DataSpec.Builder()
            .setUri(Uri.parse(resolved.url))
            .setKey(key)
            .setHttpRequestHeaders(resolved.headers)
            .build()

        val cacheDataSource = CacheDataSource.Factory()
            .setCache(cache)
            .setUpstreamDataSourceFactory(upstreamFactory)
            .createDataSourceForDownloading()

        val mutations = ContentMetadataMutations().set(META_RENDITION, newRendition)
        cache.applyContentMetadataMutations(key, mutations)
        indexStore.updateRendition(songId, newRendition, mime = null, size = 0L)

        val writer = CacheWriter(cacheDataSource, dataSpec, null) { requestLength, bytesCached, _ ->
            val pct = if (requestLength > 0L) (bytesCached * 100f / requestLength).coerceIn(0f, 100f) else -1f
            progressListener?.onProgress(requestLength, bytesCached, pct)
        }
        activeWriter = writer
        try {
            writer.cache()
            val finalLen = ContentMetadata.getContentLength(cache.getContentMetadata(key)).coerceAtLeast(0L)
            indexStore.updateRendition(songId, newRendition, mime = null, size = finalLen)
        } finally {
            activeWriter = null
        }
    }

    override fun cancel() {
        cancelled = true
        activeWriter?.cancel()
    }

    override fun remove() {
        cache.removeResource(songId)
        indexStore.remove(songId)
    }

    companion object {
        const val META_RENDITION = "velvet_rendition"
    }
}
