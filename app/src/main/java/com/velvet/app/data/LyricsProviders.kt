package com.velvet.app.data

import java.io.IOException
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException

/**
 * Single pluggable lyrics provider (e.g. LRCLIB default; extra word-synced sources in Step 6b).
 */
interface LyricsProvider {
    val id: String
    fun fetch(song: Song): Lyrics.Result?
}

/**
 * Runs lyrics providers in priority order with a strict per-provider timeout,
 * positive result cache, and confirmed-miss cache.
 * Network errors and timeouts are NEVER cached as misses so Retry always works.
 */
class LyricsProviderChain(
    private val providers: List<LyricsProvider>,
    private val perProviderTimeoutMs: Long = 5_000L,
    private val missTtlMs: Long = 30 * 60 * 1000L,
    private val nowMs: () -> Long = { System.currentTimeMillis() },
) {
    private val cache = BoundedCache<String, Lyrics.Result>(200)
    private val misses = BoundedCache<String, Long>(500)
    private val executor = Executors.newCachedThreadPool { r ->
        Thread(r, "velvet-lyrics-prov").apply { isDaemon = true }
    }

    fun find(song: Song): Lyrics.Result? {
        cache[song.id]?.let { return it }
        misses[song.id]?.let { if (nowMs() - it < missTtlMs) return null }

        var lastError: Throwable? = null
        var anyConfirmedMiss = false

        for (provider in providers) {
            val future = executor.submit<Lyrics.Result?> { provider.fetch(song) }
            val result = try {
                future.get(perProviderTimeoutMs, TimeUnit.MILLISECONDS)
            } catch (e: TimeoutException) {
                future.cancel(true)
                lastError = IOException("${provider.id} timed out after ${perProviderTimeoutMs}ms", e)
                continue
            } catch (e: Exception) {
                lastError = e.cause ?: e
                continue
            }

            if (result != null) {
                cache[song.id] = result
                return result
            }
            anyConfirmedMiss = true
        }

        if (!anyConfirmedMiss && lastError != null) {
            throw (lastError as? IOException ?: IOException(lastError.message ?: "Lyrics lookup failed", lastError))
        }
        misses[song.id] = nowMs()
        return null
    }
}
