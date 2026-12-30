package com.velvet.app.data

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.math.abs

/** Lyrics from LRCLIB (lrclib.net), a free, keyless lyrics database with time-synced lines. */
object Lyrics {

    data class Line(val timeMs: Long, val text: String)

    /** [lines] is empty when only plain (unsynced) text is known. */
    class Result(val lines: List<Line>, val plain: String) {
        val synced get() = lines.isNotEmpty()
    }

    @Serializable
    private data class Track(
        val trackName: String? = null,
        val artistName: String? = null,
        val duration: Double? = null,
        val instrumental: Boolean = false,
        val plainLyrics: String? = null,
        val syncedLyrics: String? = null,
    )

    private val json = Json { ignoreUnknownKeys = true }
    private val cache = BoundedCache<String, Result>(200)

    // confirmed "no lyrics" answers, remembered for a while; network errors are never remembered
    private val misses = BoundedCache<String, Long>(500)

    /** Returns cached lyrics immediately without hitting the network, or null if not cached yet. */
    fun peek(songId: String): Result? = cache[songId]

    /**
     * Blocking. Returns null when LRCLIB has no matching lyrics; throws [IOException] when it
     * couldn't be reached, so the caller can offer a retry.
     * Uses primaryArtist first so multi-artist tracks hit on the first request instead of
     * firing up to 5 sequential slow searches.
     */
    fun find(client: OkHttpClient, song: Song): Result? {
        cache[song.id]?.let { return it }
        misses[song.id]?.let { if (System.currentTimeMillis() - it < MISS_TTL_MS) return null }

        val fastClient = client.newBuilder()
            .connectTimeout(6, TimeUnit.SECONDS)
            .readTimeout(8, TimeUnit.SECONDS)
            .callTimeout(10, TimeUnit.SECONDS)
            .build()

        val title = cleanTitle(song.title, song.artist)
        val shortTitle = title.split(Regex("""\s*[|•–—-]\s*""")).firstOrNull()?.trim()
            ?.takeIf { it.isNotBlank() && !it.equals(title, ignoreCase = true) }
        val primaryArtist = song.artist.split(Regex("""\s*(?:,|&|/|\bfeat\.?|\bft\.?|\bx\b)\s*""", RegexOption.IGNORE_CASE))
            .firstOrNull()?.trim()?.takeIf { it.isNotBlank() }

        val best = pickBest(search(fastClient, title, primaryArtist), title, song.durationSec)
            ?: pickBest(search(fastClient, title, null), title, song.durationSec)
            ?: shortTitle?.let { st ->
                pickBest(search(fastClient, st, primaryArtist), st, song.durationSec)
            }

        if (best == null) {
            misses[song.id] = System.currentTimeMillis()
            return null
        }
        val result = Result(
            lines = best.syncedLyrics?.let(::parseLrc).orEmpty(),
            plain = best.plainLyrics ?: best.syncedLyrics.orEmpty().replace(Regex("""\[\d+:\d+(?:\.\d+)?]\s?"""), ""),
        )
        cache[song.id] = result
        return result
    }

    // usable, same title, then synced and closest in length; prefer <15s match, fall back to <30s for edit variants
    private fun pickBest(candidates: List<Track>, title: String, durationSec: Long): Track? {
        val ranked = candidates
            .filter { !it.instrumental && (it.syncedLyrics != null || it.plainLyrics != null) }
            .filter { titlesMatch(title, it.trackName.orEmpty()) }
            .sortedWith(
                compareBy<Track> { if (it.syncedLyrics != null) 0 else 1 }
                    .thenBy { abs((it.duration ?: 0.0) - durationSec) }
            )
        if (durationSec <= 0) return ranked.firstOrNull()
        return ranked.firstOrNull { abs((it.duration ?: 0.0) - durationSec) < 15 }
            ?: ranked.firstOrNull { abs((it.duration ?: 0.0) - durationSec) < 30 }
    }

    /** Loose title comparison; shared with playlist import. */
    internal fun titlesMatch(a: String, b: String): Boolean = PlaylistImport.titlesMatch(a, b)

    private fun search(client: OkHttpClient, title: String, artist: String?): List<Track> {
        val url = "https://lrclib.net/api/search".toHttpUrl().newBuilder()
            .addQueryParameter("track_name", title)
            .apply { if (artist != null) addQueryParameter("artist_name", artist) }
            .build()
        val request = Request.Builder().url(url).header("User-Agent", "VELVET (personal music player)").build()
        return client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) throw IOException("LRCLIB HTTP ${response.code}")
            json.decodeFromString<List<Track>>(response.body.string())
        }
    }

    // "Artist - Song (Official Video) [4K]" -> "Song"
    private fun cleanTitle(title: String, artist: String): String {
        var t = title.replace(Regex("""\(.*?\)|\[.*?]"""), "")
        val dash = t.indexOf(" - ")
        if (dash > 0 && t.substring(0, dash).contains(artist, ignoreCase = true)) t = t.substring(dash + 3)
        t = t.replace(Regex("""(?i)\b(official|lyrics?|audio|video|music video|hd|4k)\b"""), "")
        t = t.split(Regex("""(?i)\s+(ft\.?|feat\.?)\s+""")).first()
        return t.replace(Regex("""\s+"""), " ").trim(' ', '-', '|').ifBlank { title }
    }

    internal fun parseLrc(lrc: String): List<Line> {
        val tag = Regex("""\[(\d+):(\d+(?:[.:]\d+)?)]""")
        return lrc.lines().flatMap { raw ->
            val stamps = tag.findAll(raw).toList()
            if (stamps.isEmpty()) return@flatMap emptyList()
            val text = raw.substring(stamps.last().range.last + 1).trim()
            if (text.isBlank()) return@flatMap emptyList()
            stamps.map { m ->
                val sec = m.groupValues[2].replace(':', '.').toDoubleOrNull() ?: 0.0
                val ms = m.groupValues[1].toLong() * 60_000 + (sec * 1000).toLong()
                Line(ms, text)
            }
        }.sortedBy { it.timeMs }
    }

    private const val MISS_TTL_MS = 30 * 60_000L
}
