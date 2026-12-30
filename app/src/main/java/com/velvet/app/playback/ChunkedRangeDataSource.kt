/*
 * VELVET — GPL-3.0
 * Ranged 512 KB chunked streaming idea adapted from Aeri Mobile (https://github.com/grapedjuice/aeri-mobile, GPL-3.0).
 * Written independently for VELVET's Media3 DataSource chain.
 */
package com.velvet.app.playback

import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.HttpDataSource
import androidx.media3.datasource.TransferListener
import java.io.IOException

/**
 * Pure range-arithmetic helpers for YouTube `googlevideo.com` 512 KB ranged fetches.
 */
internal object ChunkedRangeMath {
    const val CHUNK_BYTES: Long = 524_288L // 512 KB
    const val MAX_ATTEMPTS: Int = 6
    const val BASE_RETRY_DELAY_MS: Long = 200L

    fun isYouTubeGoogleVideo(host: String?): Boolean {
        val h = host?.lowercase() ?: return false
        return h == "googlevideo.com" || h.endsWith(".googlevideo.com")
    }

    /** Extracts total content length from a `clen=<bytes>` query parameter, or null if absent/invalid. */
    fun extractClen(query: String?): Long? {
        if (query.isNullOrBlank()) return null
        val raw = query.split('&')
            .firstOrNull { it.startsWith("clen=") }
            ?.substringAfter("clen=")
            ?: return null
        return raw.toLongOrNull()?.takeIf { it > 0L }
    }

    /**
     * Returns inclusive `[start, end]` byte range for the next chunk starting at [cursor]
     * bounded by [totalLength] and optional [requestedEndExclusive].
     */
    fun nextChunkRange(
        cursor: Long,
        totalLength: Long,
        requestedEndExclusive: Long = C.LENGTH_UNSET.toLong(),
        chunkSize: Long = CHUNK_BYTES,
    ): LongRange? {
        val limit = if (requestedEndExclusive > 0L) minOf(totalLength, requestedEndExclusive) else totalLength
        if (cursor < 0L || cursor >= limit) return null
        val endInclusive = minOf(cursor + chunkSize - 1L, limit - 1L)
        return cursor..endInclusive
    }

    /** Replaces or appends `range=<start>-<end>` in a query string without touching other params. */
    fun replaceRangeParam(url: String, start: Long, endInclusive: Long): String {
        val stripped = url.replace(Regex("""([?&])range=[^&]*""")) { m ->
            if (m.groupValues[1] == "?") "?" else ""
        }
            .replace("?&", "?")
            .trimEnd('?', '&')
        val sep = if (stripped.contains('?')) '&' else '?'
        return "${stripped}${sep}range=$start-$endInclusive"
    }

    fun retryDelayMs(attemptIndexZeroBased: Int): Long =
        BASE_RETRY_DELAY_MS * (1L shl attemptIndexZeroBased.coerceIn(0, 4))
}

/**
 * Wraps an HTTP [DataSource] so YouTube `googlevideo.com` URLs containing `clen` are fetched
 * in 512 KB `&range=a-b` pieces (no `Range` header). Everything else — including JioSaavn —
 * passes through completely unchanged.
 *
 * HTTP 403/410 errors are immediately propagated so Step 2 handles refreshing the link.
 */
@OptIn(UnstableApi::class)
class ChunkedRangeDataSource(
    private val upstream: DataSource,
) : DataSource {

    private var baseSpec: DataSpec? = null
    private var chunkedActive = false
    private var totalLength = 0L
    private var requestedEndExclusive = C.LENGTH_UNSET.toLong()
    private var cursor = 0L
    private var chunkRemaining = 0L
    private var chunkOpen = false
    private var activeUri: Uri? = null

    override fun addTransferListener(transferListener: TransferListener) {
        upstream.addTransferListener(transferListener)
    }

    override fun open(dataSpec: DataSpec): Long {
        baseSpec = dataSpec
        val uri = dataSpec.uri
        val clen = if (ChunkedRangeMath.isYouTubeGoogleVideo(uri.host)) {
            ChunkedRangeMath.extractClen(uri.encodedQuery)
        } else {
            null
        }
        if (clen == null) {
            chunkedActive = false
            activeUri = uri
            return upstream.open(dataSpec)
        }

        chunkedActive = true
        totalLength = clen
        cursor = dataSpec.position.coerceAtLeast(0L)
        requestedEndExclusive = if (dataSpec.length != C.LENGTH_UNSET.toLong()) {
            cursor + dataSpec.length
        } else {
            clen
        }
        activeUri = uri
        if (cursor >= requestedEndExclusive || cursor >= clen) {
            chunkRemaining = 0L
            return 0L
        }
        openNextChunk()
        return (minOf(requestedEndExclusive, clen) - cursor).coerceAtLeast(0L)
    }

    private fun openNextChunk() {
        val spec = baseSpec ?: throw IOException("Missing DataSpec")
        val range = ChunkedRangeMath.nextChunkRange(cursor, totalLength, requestedEndExclusive)
        if (range == null) {
            chunkRemaining = 0L
            chunkOpen = false
            return
        }
        val rangedUrl = ChunkedRangeMath.replaceRangeParam(spec.uri.toString(), range.first, range.last)
        val headersWithoutRange = spec.httpRequestHeaders.filterKeys { !it.equals("Range", ignoreCase = true) }
        val chunkSpec = spec.buildUpon()
            .setUri(Uri.parse(rangedUrl))
            .setPosition(0L)
            .setLength(C.LENGTH_UNSET.toLong())
            .setHttpRequestHeaders(headersWithoutRange)
            .build()

        var lastError: IOException? = null
        for (attempt in 0 until ChunkedRangeMath.MAX_ATTEMPTS) {
            try {
                if (chunkOpen) {
                    runCatching { upstream.close() }
                    chunkOpen = false
                }
                upstream.open(chunkSpec)
                chunkOpen = true
                chunkRemaining = range.last - range.first + 1L
                activeUri = chunkSpec.uri
                return
            } catch (e: HttpDataSource.InvalidResponseCodeException) {
                // Propagate 403/410 directly up to Step 2 handling.
                if (e.responseCode == 403 || e.responseCode == 410) throw e
                lastError = e
            } catch (e: IOException) {
                lastError = e
            }
            if (attempt < ChunkedRangeMath.MAX_ATTEMPTS - 1) {
                try {
                    Thread.sleep(ChunkedRangeMath.retryDelayMs(attempt))
                } catch (_: InterruptedException) {
                    Thread.currentThread().interrupt()
                    throw lastError ?: IOException("Interrupted during chunk retry")
                }
            }
        }
        throw lastError ?: IOException("Failed to open ranged chunk $range")
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (!chunkedActive) return upstream.read(buffer, offset, length)
        if (length == 0) return 0
        if (cursor >= minOf(requestedEndExclusive, totalLength)) return C.RESULT_END_OF_INPUT

        var lastError: IOException? = null
        for (attempt in 0 until ChunkedRangeMath.MAX_ATTEMPTS) {
            try {
                if (!chunkOpen || chunkRemaining <= 0L) {
                    openNextChunk()
                    if (!chunkOpen) return C.RESULT_END_OF_INPUT
                }
                val toRead = minOf(length.toLong(), chunkRemaining).toInt()
                val read = upstream.read(buffer, offset, toRead)
                if (read == C.RESULT_END_OF_INPUT) {
                    runCatching { upstream.close() }
                    chunkOpen = false
                    chunkRemaining = 0L
                    continue
                }
                if (read > 0) {
                    cursor += read
                    chunkRemaining -= read
                }
                return read
            } catch (e: HttpDataSource.InvalidResponseCodeException) {
                if (e.responseCode == 403 || e.responseCode == 410) throw e
                lastError = e
            } catch (e: IOException) {
                lastError = e
            }
            runCatching { upstream.close() }
            chunkOpen = false
            chunkRemaining = 0L
            if (attempt < ChunkedRangeMath.MAX_ATTEMPTS - 1) {
                try {
                    Thread.sleep(ChunkedRangeMath.retryDelayMs(attempt))
                } catch (_: InterruptedException) {
                    Thread.currentThread().interrupt()
                    throw lastError ?: IOException("Interrupted during chunk read retry")
                }
            }
        }
        throw lastError ?: IOException("Failed reading ranged chunk at cursor=$cursor")
    }

    override fun getUri(): Uri? = activeUri ?: upstream.uri

    override fun getResponseHeaders(): Map<String, List<String>> = upstream.responseHeaders

    override fun close() {
        chunkedActive = false
        chunkRemaining = 0L
        if (chunkOpen) {
            chunkOpen = false
            upstream.close()
        } else if (baseSpec != null && !ChunkedRangeMath.isYouTubeGoogleVideo(baseSpec?.uri?.host)) {
            upstream.close()
        }
        baseSpec = null
    }
}
