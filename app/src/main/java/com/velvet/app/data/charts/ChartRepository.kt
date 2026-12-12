package com.velvet.app.data.charts

import com.velvet.app.VelvetApp
import com.velvet.app.data.YouTubeMusicInnertube
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.io.FileOutputStream

/** Loads the regional chart with a six-hour on-device JSON cache and stale offline fallback. */
class ChartRepository(
    private val filesDir: File = VelvetApp.instance.filesDir,
    private val fetcher: suspend (String) -> String? = { country ->
        YouTubeMusicInnertube.fetchChartPlaylistRaw(country)
    },
    private val nowMs: () -> Long = { System.currentTimeMillis() },
) {

    @Serializable
    private data class CachedChart(
        val country: String,
        val fetchedAtMs: Long,
        val rawJson: String,
    )

    private val mutex = Mutex()
    private val json = Json { ignoreUnknownKeys = true }

    suspend fun getTrending(country: String): ChartResult = withContext(Dispatchers.IO) {
        val code = ChartCountries.normalize(country)
        mutex.withLock {
            val cache = readCache(code)
            val cachedTracks = cache?.let { ChartParser.parse(it.rawJson) }.orEmpty()
            val age = cache?.let { nowMs() - it.fetchedAtMs } ?: Long.MAX_VALUE

            if (cachedTracks.isNotEmpty() && age in 0 until MAX_AGE_MS) {
                ChartResult.Ready(cachedTracks, isStale = false)
            } else {
                val fetched = runCatching { fetcher(code) }.getOrNull()
                val freshTracks = fetched?.let(ChartParser::parse).orEmpty()
                when {
                    freshTracks.isNotEmpty() -> {
                        writeCache(code, fetched.orEmpty())
                        ChartResult.Ready(freshTracks, isStale = false)
                    }
                    cachedTracks.isNotEmpty() -> ChartResult.Ready(cachedTracks, isStale = true)
                    else -> ChartResult.Error("Couldn't load trending. Tap to retry.")
                }
            }
        }
    }

    private fun cacheFile(code: String): File = File(File(filesDir, "charts"), "trending_${code}.json")

    private fun readCache(code: String): CachedChart? {
        val file = cacheFile(code)
        if (!file.exists()) return null
        return runCatching {
            json.decodeFromString<CachedChart>(CachedChart.serializer(), file.readText())
                .takeIf { it.country == code && it.fetchedAtMs > 0 && it.rawJson.isNotBlank() }
        }.getOrNull()
    }

    private fun writeCache(code: String, rawJson: String) {
        val file = cacheFile(code)
        val tmp = File(file.path + ".tmp")
        runCatching {
            file.parentFile?.mkdirs()
            FileOutputStream(tmp).use { out ->
                val bytes = json.encodeToString(
                    CachedChart.serializer(),
                    CachedChart(country = code, fetchedAtMs = nowMs(), rawJson = rawJson),
                ).toByteArray()
                out.write(bytes)
                out.fd.sync()
            }
            if (!tmp.renameTo(file)) {
                tmp.copyTo(file, overwrite = true)
                tmp.delete()
            }
        }
    }

    private companion object {
        const val MAX_AGE_MS = 6L * 60 * 60 * 1000
    }
}
