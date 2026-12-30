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
 * Pure JVM-testable state machine for opening, reading, retrying (strictly capped at
 * [ChunkedRangeMath.MAX_ATTEMPTS] total attempts per piece), and reliably closing upstream.
 */
@OptIn(UnstableApi::class)
internal class ChunkedRangeController(
    private val openUpstream: (url: String, position: Long, length: Long, stripRangeHeader: Boolean) -> Long,
    private val readUpstream: (buffer: ByteArray, offset: Int, length: Int) -> Int,
    private val closeUpstream: () -> Unit,
    private val sleepMs: (Long) -> Unit = { Thread.sleep(it) },
    private val httpCodeOf: (IOException) -> Int? = { e ->
        (e as? HttpDataSource.InvalidResponseCodeException)?.responseCode
    },
) {
    private var baseUrl: String? = null
    private var chunkedActive = false
    private var totalLength = 0L
    private var requestedEndExclusive = C.LENGTH_UNSET.toLong()
    private var cursor = 0L
    private var chunkRemaining = 0L
    private var chunkOpen = false
    private var upstreamOpen = false
    var activeUrl: String? = null
        private set

    fun open(url: String, host: String?, query: String?, position: Long, length: Long): Long {
        baseUrl = url
        val clen = if (ChunkedRangeMath.isYouTubeGoogleVideo(host)) {
            ChunkedRangeMath.extractClen(query)
        } else {
            null
        }
        if (clen == null) {
            chunkedActive = false
            activeUrl = url
            upstreamOpen = true
            return try {
                openUpstream(url, position, length, false)
            } catch (e: Throwable) {
                upstreamOpen = false
                throw e
            }
        }

        chunkedActive = true
        totalLength = clen
        cursor = position.coerceAtLeast(0L)
        requestedEndExclusive = if (length != C.LENGTH_UNSET.toLong()) cursor + length else clen
        activeUrl = url
        if (cursor >= requestedEndExclusive || cursor >= clen) {
            chunkRemaining = 0L
            return 0L
        }

        var lastError: IOException? = null
        for (attempt in 0 until ChunkedRangeMath.MAX_ATTEMPTS) {
            try {
                openNextChunkOnce()
                return (minOf(requestedEndExclusive, clen) - cursor).coerceAtLeast(0L)
            } catch (e: IOException) {
                val code = httpCodeOf(e)
                if (code == 403 || code == 410) throw e
                lastError = e
            }
            closeQuietly()
            if (attempt < ChunkedRangeMath.MAX_ATTEMPTS - 1) {
                sleepOrThrow(attempt, lastError)
            }
        }
        throw lastError ?: IOException("Failed to open ranged stream at cursor=$cursor")
    }

    /** Opens the next ranged piece ONCE (no internal retry loop; caller enforces MAX_ATTEMPTS). */
    private fun openNextChunkOnce() {
        val url = baseUrl ?: throw IOException("Missing base URL")
        val range = ChunkedRangeMath.nextChunkRange(cursor, totalLength, requestedEndExclusive)
        if (range == null) {
            chunkRemaining = 0L
            chunkOpen = false
            return
        }
        val rangedUrl = ChunkedRangeMath.replaceRangeParam(url, range.first, range.last)
        closeQuietly()
        upstreamOpen = true
        try {
            openUpstream(rangedUrl, 0L, C.LENGTH_UNSET.toLong(), true)
            chunkOpen = true
            chunkRemaining = range.last - range.first + 1L
            activeUrl = rangedUrl
        } catch (e: Throwable) {
            upstreamOpen = false
            chunkOpen = false
            throw e
        }
    }

    fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (!chunkedActive) return readUpstream(buffer, offset, length)
        if (length == 0) return 0
        if (cursor >= minOf(requestedEndExclusive, totalLength)) return C.RESULT_END_OF_INPUT

        var lastError: IOException? = null
        for (attempt in 0 until ChunkedRangeMath.MAX_ATTEMPTS) {
            try {
                if (!chunkOpen || chunkRemaining <= 0L) {
                    openNextChunkOnce()
                    if (!chunkOpen) return C.RESULT_END_OF_INPUT
                }
                val toRead = minOf(length.toLong(), chunkRemaining).toInt()
                val read = readUpstream(buffer, offset, toRead)
                if (read == C.RESULT_END_OF_INPUT) {
                    closeQuietly()
                    chunkRemaining = 0L
                    continue
                }
                if (read > 0) {
                    cursor += read
                    chunkRemaining -= read
                }
                return read
            } catch (e: IOException) {
                val code = httpCodeOf(e)
                if (code == 403 || code == 410) throw e
                lastError = e
            }
            closeQuietly()
            chunkRemaining = 0L
            if (attempt < ChunkedRangeMath.MAX_ATTEMPTS - 1) {
                sleepOrThrow(attempt, lastError)
            }
        }
        throw lastError ?: IOException("Failed reading ranged chunk at cursor=$cursor")
    }

    fun close() {
        chunkedActive = false
        chunkRemaining = 0L
        if (upstreamOpen || chunkOpen) {
            upstreamOpen = false
            chunkOpen = false
            closeUpstream()
        }
        baseUrl = null
    }

    private fun closeQuietly() {
        if (upstreamOpen || chunkOpen) {
            upstreamOpen = false
            chunkOpen = false
            try {
                closeUpstream()
            } catch (_: Throwable) {
                // ignore close errors during retry teardown
            }
        }
    }

    private fun sleepOrThrow(attempt: Int, lastError: IOException?) {
        try {
            sleepMs(ChunkedRangeMath.retryDelayMs(attempt))
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
            throw lastError ?: IOException("Interrupted during chunk retry")
        }
    }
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
    private val controller = ChunkedRangeController(
        openUpstream = { url, position, length, stripRangeHeader ->
            val spec = baseSpec ?: throw IOException("Missing DataSpec")
            val nextSpec = if (!stripRangeHeader && url == spec.uri.toString()) {
                spec
            } else {
                val headers = if (stripRangeHeader) {
                    spec.httpRequestHeaders.filterKeys { !it.equals("Range", ignoreCase = true) }
                } else {
                    spec.httpRequestHeaders
                }
                spec.buildUpon()
                    .setUri(Uri.parse(url))
                    .setPosition(position)
                    .setLength(length)
                    .setHttpRequestHeaders(headers)
                    .build()
            }
            upstream.open(nextSpec)
        },
        readUpstream = { buffer, offset, length -> upstream.read(buffer, offset, length) },
        closeUpstream = { upstream.close() },
    )

    override fun addTransferListener(transferListener: TransferListener) {
        upstream.addTransferListener(transferListener)
    }

    override fun open(dataSpec: DataSpec): Long {
        baseSpec = dataSpec
        val uri = dataSpec.uri
        return controller.open(
            url = uri.toString(),
            host = uri.host,
            query = uri.encodedQuery,
            position = dataSpec.position,
            length = dataSpec.length,
        )
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int =
        controller.read(buffer, offset, length)

    override fun getUri(): Uri? = controller.activeUrl?.let(Uri::parse) ?: upstream.uri

    override fun getResponseHeaders(): Map<String, List<String>> = upstream.responseHeaders

    override fun close() {
        controller.close()
        baseSpec = null
    }
}
