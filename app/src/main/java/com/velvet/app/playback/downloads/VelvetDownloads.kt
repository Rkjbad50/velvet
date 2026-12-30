package com.velvet.app.playback.downloads

import android.content.Context
import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.database.StandaloneDatabaseProvider
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.datasource.cache.NoOpCacheEvictor
import androidx.media3.datasource.cache.SimpleCache
import androidx.media3.exoplayer.offline.DefaultDownloadIndex
import androidx.media3.exoplayer.offline.Download
import androidx.media3.exoplayer.offline.DownloadManager
import androidx.media3.exoplayer.offline.DownloadRequest
import androidx.media3.exoplayer.offline.DownloadService
import androidx.media3.exoplayer.offline.Downloader
import androidx.media3.exoplayer.offline.DownloaderFactory
import androidx.media3.exoplayer.scheduler.Requirements
import com.velvet.app.data.Song
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import okhttp3.OkHttpClient
import java.io.File
import java.util.concurrent.Executors

enum class VelvetDownloadStatus { QUEUED, DOWNLOADING, DONE, FAILED }

data class VelvetDownloadState(val status: VelvetDownloadStatus, val fraction: Float = 0f)

/**
 * VELVET v2 Media3-backed offline download engine.
 * Keeps its own [SimpleCache] (`filesDir/downloads_v2/cache`) with [NoOpCacheEvictor]
 * completely isolated from the streaming cache and legacy `filesDir/downloads`.
 */
@OptIn(UnstableApi::class)
class VelvetDownloads(
    private val context: Context,
    httpClient: OkHttpClient,
) {
    private val rootDir = File(context.filesDir, "downloads_v2").apply { mkdirs() }
    val db by lazy { StandaloneDatabaseProvider(context) }
    val cache: SimpleCache by lazy { SimpleCache(File(rootDir, "cache"), NoOpCacheEvictor(), db) }
    val indexStore = DownloadIndexStore(File(rootDir, "downloads.json")).also { it.load() }

    private val _states = MutableStateFlow<Map<String, VelvetDownloadState>>(emptyMap())
    val states: StateFlow<Map<String, VelvetDownloadState>> = _states.asStateFlow()

    private val upstreamFactory = OkHttpDataSource.Factory(httpClient)
    private val executor = Executors.newFixedThreadPool(2) { r ->
        Thread(r, "velvet-dl").apply { isDaemon = true }
    }

    val manager: DownloadManager by lazy {
        val downloadIndex = DefaultDownloadIndex(db)
        val factory = DownloaderFactory { request: DownloadRequest ->
            ResolvingDownloader(
                songId = request.id,
                cache = cache,
                upstreamFactory = upstreamFactory,
                indexStore = indexStore,
            ) as Downloader
        }
        DownloadManager(context, downloadIndex, factory).apply {
            maxParallelDownloads = 2
            addListener(object : DownloadManager.Listener {
                override fun onDownloadChanged(
                    downloadManager: DownloadManager,
                    download: Download,
                    finalException: Exception?,
                ) {
                    val mapped = when (download.state) {
                        Download.STATE_COMPLETED -> VelvetDownloadState(VelvetDownloadStatus.DONE, 1f)
                        Download.STATE_DOWNLOADING -> VelvetDownloadState(
                            VelvetDownloadStatus.DOWNLOADING,
                            (download.percentDownloaded / 100f).coerceIn(0f, 1f),
                        )
                        Download.STATE_FAILED -> VelvetDownloadState(VelvetDownloadStatus.FAILED, 0f)
                        Download.STATE_QUEUED, Download.STATE_RESTARTING -> VelvetDownloadState(VelvetDownloadStatus.QUEUED, 0f)
                        else -> null
                    }
                    _states.update { cur ->
                        if (mapped == null) cur - download.request.id else cur + (download.request.id to mapped)
                    }
                }

                override fun onDownloadRemoved(downloadManager: DownloadManager, download: Download) {
                    _states.update { it - download.request.id }
                }
            })
        }
    }

    fun enqueue(song: Song, listId: String? = null) {
        if (song.id.isBlank() || isDownloaded(song.id)) return
        indexStore.put(DownloadEntry(song = song, addedAt = System.currentTimeMillis(), listId = listId))
        val request = DownloadRequest.Builder(song.id, Uri.parse("velvet://track/${song.id}")).build()
        DownloadService.sendAddDownload(context, VelvetDownloadService::class.java, request, false)
    }

    /** Queues an album or playlist batch; skips already-downloaded tracks without stopping on failures. */
    fun enqueueAll(songs: List<Song>, listId: String? = null): Int {
        var added = 0
        for (song in songs.distinctBy { it.id }) {
            if (song.id.isNotBlank() && !isDownloaded(song.id)) {
                enqueue(song, listId = listId)
                added++
            }
        }
        return added
    }

    fun remove(songId: String) {
        indexStore.remove(songId)
        DownloadService.sendRemoveDownload(context, VelvetDownloadService::class.java, songId, false)
    }

    fun cancelAll() {
        DownloadService.sendRemoveAllDownloads(context, VelvetDownloadService::class.java, false)
    }

    fun setWifiOnly(enabled: Boolean) {
        val req = if (enabled) {
            Requirements(Requirements.NETWORK_UNMETERED)
        } else {
            Requirements(Requirements.NETWORK)
        }
        DownloadService.sendSetRequirements(context, VelvetDownloadService::class.java, req, false)
    }

    /** True when Media3 has a completed cached entry for [songId]. */
    fun isDownloaded(songId: String): Boolean {
        val d = runCatching { manager.downloadIndex.getDownload(songId) }.getOrNull()
        return d?.state == Download.STATE_COMPLETED
    }

    companion object {
        @Volatile
        private var instance: VelvetDownloads? = null

        fun get(context: Context, httpClient: OkHttpClient): VelvetDownloads =
            instance ?: synchronized(this) {
                instance ?: VelvetDownloads(context.applicationContext, httpClient).also { instance = it }
            }
    }
}
