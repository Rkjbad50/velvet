package com.velvet.app.data

import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.File
import java.io.IOException
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.math.abs

/**
 * Pure lyrics timing & anti-jitter logic derived directly from Aeri Mobile
 * (`LyricsTiming.kt` + `SteadyPlace`).
 */
object LyricsTiming {
    /** Line switches slightly before its timestamp so reading feels natural. */
    const val LEAD_MS = 50L

    /** Small backwards position corrections are absorbed; larger moves are real seeks. */
    const val JUMP_MS = 1_000L

    /** Binary search: index of the line sung at [posMs], or -1 before the first line. */
    fun lineAt(lines: List<Lyrics.Line>, posMs: Long): Int {
        var lo = 0
        var hi = lines.size - 1
        var found = -1
        val target = posMs + LEAD_MS
        while (lo <= hi) {
            val mid = (lo + hi) ushr 1
            if (lines[mid].timeMs <= target) {
                found = mid
                lo = mid + 1
            } else {
                hi = mid - 1
            }
        }
        return found
    }
}

/**
 * Prevents the displayed lyric line from jittering backwards when the player corrects its
 * position by a few hundred milliseconds; still snaps immediately on seeks or track changes.
 */
class SteadyPlace {
    private var mediaId: String? = null
    private var shown: Long? = null

    fun at(playerMs: Long, mediaId: String?): Long {
        val same = mediaId == this.mediaId
        this.mediaId = mediaId
        val held = shown?.takeIf { same && playerMs < it && it - playerMs < LyricsTiming.JUMP_MS }
        return (held ?: playerMs).also { shown = it }
    }

    fun reset() {
        mediaId = null
        shown = null
    }
}

/**
 * Fresh multi-source lyrics engine derived from Aeri Mobile:
 * - Queries YouTube Music's own signed-out Lyrics tab (`ANDROID_MUSIC` line-timed + Web plain)
 *   AND LRCLIB (`lrclib.net/api/search`, primaryArtist-first) **in parallel**.
 * - Emits the first usable result immediately via [onPart] and upgrades seamlessly if a
 *   higher-priority synced source arrives afterwards.
 * - Memory LRU + disk cache (28 days found / 3 days confirmed miss). Network errors are NEVER
 *   cached as misses so retry/auto-retry always works.
 */
object Lyrics {

    @Serializable
    data class Line(val timeMs: Long, val text: String, val endMs: Long = 0L)

    /** [lines] is empty when only plain (unsynced) text is known. */
    class Result(
        val lines: List<Line>,
        val plain: String,
        val source: String = "lrclib",
    ) {
        val synced: Boolean get() = lines.isNotEmpty()
    }

    @Serializable
    private data class DiskEntry(
        val savedAtMs: Long,
        val missing: Boolean = false,
        val source: String = "lrclib",
        val plain: String = "",
        val lines: List<Line> = emptyList(),
    )

    @Serializable
    private data class LrcLibTrack(
        val trackName: String? = null,
        val artistName: String? = null,
        val duration: Double? = null,
        val instrumental: Boolean = false,
        val plainLyrics: String? = null,
        val syncedLyrics: String? = null,
    )

    private const val FOUND_TTL_MS = 28L * 24 * 3600 * 1000L
    private const val MISS_TTL_MS = 3L * 24 * 3600 * 1000L
    private const val YT_MUSIC_VERSION = "9.50.51"
    private const val YT_ORIGIN = "https://music.youtube.com"
    private const val YT_TIMED_FIELDS =
        "contents/elementRenderer/newElement/type/componentType/model/timedLyricsModel/lyricsData/timedLyricsData(lyricLine,cueRange)"
    private val JSON_MEDIA = "application/json".toMediaType()
    private val YTM_ID = Regex("^[A-Za-z0-9_-]{11}$")

    private val json = Json { ignoreUnknownKeys = true }
    private val memCache = BoundedCache<String, Result>(200)
    private val misses = BoundedCache<String, Long>(500)
    @Volatile private var cacheDir: File? = null

    private val pool = Executors.newCachedThreadPool { r ->
        Thread(r, "velvet-lyrics-io").apply { isDaemon = true }
    }

    fun attachCacheDir(baseCacheDir: File) {
        cacheDir = File(baseCacheDir, "lyrics_v2").apply { runCatching { mkdirs() } }
    }

    /** Returns cached lyrics immediately (memory first, then disk), or null if not cached. */
    fun peek(songId: String): Result? {
        memCache[songId]?.let { return it }
        val entry = readDisk(songId) ?: return null
        val age = System.currentTimeMillis() - entry.savedAtMs
        if (entry.missing) {
            if (age < MISS_TTL_MS) misses[songId] = entry.savedAtMs
            return null
        }
        if (age >= FOUND_TTL_MS) return null
        val res = Result(entry.lines, entry.plain, entry.source)
        memCache[songId] = res
        return res
    }

    /**
     * Blocking multi-source lookup. Fires YouTube Music Lyrics tab and LRCLIB in parallel.
     * Invokes [onPart] immediately as soon as the first usable result arrives.
     * Returns null on confirmed miss; throws [IOException] only when ALL sources failed to answer.
     */
    fun find(
        client: OkHttpClient,
        song: Song,
        onPart: (Result) -> Unit = {},
    ): Result? {
        peek(song.id)?.let { return it }
        misses[song.id]?.let {
            if (System.currentTimeMillis() - it < MISS_TTL_MS) return null
        }

        val fastClient = client.newBuilder()
            .connectTimeout(5, TimeUnit.SECONDS)
            .readTimeout(6, TimeUnit.SECONDS)
            .callTimeout(8, TimeUnit.SECONDS)
            .build()

        val canUseYtMusic = YTM_ID.matches(song.id)
        val lock = Any()
        var best: Result? = null
        var anyAnswered = false
        var lastError: Throwable? = null

        fun consider(candidate: Result?) {
            if (candidate == null) return
            val shouldEmit = synchronized(lock) {
                val cur = best
                val better = cur == null || (candidate.synced && !cur.synced)
                if (better) best = candidate
                better
            }
            if (shouldEmit) {
                runCatching { onPart(candidate) }
            }
        }

        val tasks = mutableListOf<Callable<Unit>>()

        // Source 1: YouTube Music's own Lyrics tab (signed-out line-timed + plain fallback)
        if (canUseYtMusic) {
            tasks += Callable {
                try {
                    val tabId = fetchYoutubeLyricsTabId(fastClient, song.id)
                    if (tabId == null) {
                        synchronized(lock) { anyAnswered = true }
                    } else {
                        val timed = runCatching {
                            fetchYoutubeTimedLyrics(fastClient, tabId, (song.durationSec * 1000L).toInt())
                        }.getOrNull()
                        if (timed != null) {
                            synchronized(lock) { anyAnswered = true }
                            consider(timed)
                        } else {
                            val plain = runCatching {
                                fetchYoutubePlainLyrics(fastClient, tabId)
                            }.getOrNull()
                            synchronized(lock) { anyAnswered = true }
                            consider(plain)
                        }
                    }
                } catch (e: Exception) {
                    synchronized(lock) { lastError = e }
                }
            }
        }

        // Source 2: LRCLIB (primaryArtist-first, synced preferred over plain)
        tasks += Callable {
            try {
                val res = fetchLrclib(fastClient, song)
                synchronized(lock) { anyAnswered = true }
                consider(res)
            } catch (e: Exception) {
                synchronized(lock) { lastError = e }
            }
        }

        val futures = tasks.map { pool.submit(it) }
        for (f in futures) {
            runCatching { f.get(9, TimeUnit.SECONDS) }
                .onFailure { f.cancel(true) }
        }

        val finalResult = synchronized(lock) { best }
        if (finalResult != null) {
            memCache[song.id] = finalResult
            writeDisk(song.id, DiskEntry(System.currentTimeMillis(), false, finalResult.source, finalResult.plain, finalResult.lines))
            return finalResult
        }

        if (!anyAnswered && lastError != null) {
            throw (lastError as? IOException ?: IOException(lastError?.message ?: "Lyrics lookup failed", lastError))
        }

        val now = System.currentTimeMillis()
        misses[song.id] = now
        writeDisk(song.id, DiskEntry(now, missing = true))
        return null
    }

    /** Loose title comparison; shared with playlist import and unit tests. */
    internal fun titlesMatch(a: String, b: String): Boolean = PlaylistImport.titlesMatch(a, b)

    internal fun parseLrc(lrc: String): List<Line> {
        val tag = Regex("""\[(\d+):(\d+(?:[.:]\d+)?)]""")
        val rawLines = lrc.lines().flatMap { raw ->
            val stamps = tag.findAll(raw).toList()
            if (stamps.isEmpty()) return@flatMap emptyList()
            val text = raw.substring(stamps.last().range.last + 1).trim()
            if (text.isBlank()) return@flatMap emptyList()
            stamps.map { m ->
                val sec = m.groupValues[2].replace(':', '.').toDoubleOrNull() ?: 0.0
                val ms = m.groupValues[1].toLong() * 60_000L + (sec * 1000.0).toLong()
                Line(ms, text)
            }
        }.sortedBy { it.timeMs }
        return rawLines.mapIndexed { idx, line ->
            val nextStart = rawLines.getOrNull(idx + 1)?.timeMs ?: (line.timeMs + 3_500L)
            line.copy(endMs = nextStart.coerceAtLeast(line.timeMs + 400L))
        }
    }

    // ------------------------------------------------------------------ YouTube Music Lyrics tab

    private fun fetchYoutubeLyricsTabId(client: OkHttpClient, videoId: String): String? {
        val body = buildJsonObject {
            putJsonObject("context") {
                putJsonObject("client") {
                    put("clientName", "WEB_REMIX")
                    put("clientVersion", "1.20250101.01.00")
                    put("hl", "en")
                    put("gl", "US")
                }
            }
            put("videoId", videoId)
        }
        val req = Request.Builder()
            .url("$YT_ORIGIN/youtubei/v1/next?prettyPrint=false")
            .header("User-Agent", "Mozilla/5.0")
            .post(json.encodeToString(JsonObject.serializer(), body).toRequestBody(JSON_MEDIA))
            .build()
        return client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) throw IOException("YTM next HTTP ${resp.code}")
            val root = json.parseToJsonElement(resp.body.string())
            findMplyBrowseId(root)
        }
    }

    private fun findMplyBrowseId(node: JsonElement): String? {
        when (node) {
            is JsonObject -> {
                val browseId = node["browseId"]?.jsonPrimitive?.contentOrNull
                if (browseId != null && browseId.startsWith("MPLY")) return browseId
                for ((_, v) in node) {
                    val found = findMplyBrowseId(v)
                    if (found != null) return found
                }
            }
            is JsonArray -> {
                for (item in node) {
                    val found = findMplyBrowseId(item)
                    if (found != null) return found
                }
            }
            else -> Unit
        }
        return null
    }

    private fun fetchYoutubeTimedLyrics(client: OkHttpClient, tabId: String, songMs: Int): Result? {
        val body = buildJsonObject {
            putJsonObject("context") {
                putJsonObject("client") {
                    put("clientName", "ANDROID_MUSIC")
                    put("clientVersion", YT_MUSIC_VERSION)
                    put("hl", "en")
                    put("gl", "US")
                }
            }
            put("browseId", tabId)
        }
        val url = "$YT_ORIGIN/youtubei/v1/browse".toHttpUrl().newBuilder()
            .addQueryParameter("prettyPrint", "false")
            .addQueryParameter("fields", YT_TIMED_FIELDS)
            .build()
        val req = Request.Builder()
            .url(url)
            .header("User-Agent", "com.google.android.apps.youtube.music/$YT_MUSIC_VERSION (Linux; U; Android 14) gzip")
            .header("X-YouTube-Client-Name", "21")
            .header("X-YouTube-Client-Version", YT_MUSIC_VERSION)
            .post(json.encodeToString(JsonObject.serializer(), body).toRequestBody(JSON_MEDIA))
            .build()
        return client.newCall(req).execute().use { resp ->
            if (resp.code == 400 || resp.code == 404) return null
            if (!resp.isSuccessful) throw IOException("YTM timed lyrics HTTP ${resp.code}")
            val root = json.parseToJsonElement(resp.body.string())
            val timedArray = root.obj("contents")
                ?.obj("elementRenderer")
                ?.obj("newElement")
                ?.obj("type")
                ?.obj("componentType")
                ?.obj("model")
                ?.obj("timedLyricsModel")
                ?.obj("lyricsData")
                ?.get("timedLyricsData")
                ?.let { it as? JsonArray }
                ?: return null
            val lines = timedArray.mapNotNull { el ->
                val o = el as? JsonObject ?: return@mapNotNull null
                val text = o["lyricLine"]?.jsonPrimitive?.contentOrNull?.trim() ?: return@mapNotNull null
                if (text.isBlank() || text == "♪") return@mapNotNull null
                val cue = o.obj("cueRange") ?: return@mapNotNull null
                val start = cue["startTimeMilliseconds"]?.jsonPrimitive?.contentOrNull?.toLongOrNull() ?: return@mapNotNull null
                val end = cue["endTimeMilliseconds"]?.jsonPrimitive?.contentOrNull?.toLongOrNull() ?: (start + 3_500L)
                Line(timeMs = start, text = text, endMs = end.coerceAtLeast(start + 400L))
            }
            if (lines.isEmpty()) return null
            if (songMs > 0 && lines.any { it.timeMs >= songMs + 1_000L }) return null
            Result(lines = lines, plain = lines.joinToString("\n") { it.text }, source = "yt-synced")
        }
    }

    private fun fetchYoutubePlainLyrics(client: OkHttpClient, tabId: String): Result? {
        val body = buildJsonObject {
            putJsonObject("context") {
                putJsonObject("client") {
                    put("clientName", "WEB_REMIX")
                    put("clientVersion", "1.20250101.01.00")
                    put("hl", "en")
                    put("gl", "US")
                }
            }
            put("browseId", tabId)
        }
        val req = Request.Builder()
            .url("$YT_ORIGIN/youtubei/v1/browse?prettyPrint=false")
            .header("User-Agent", "Mozilla/5.0")
            .post(json.encodeToString(JsonObject.serializer(), body).toRequestBody(JSON_MEDIA))
            .build()
        return client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) return null
            val root = json.parseToJsonElement(resp.body.string())
            val text = findPlainLyricsText(root)?.trim().orEmpty()
            if (text.isBlank()) return null
            Result(lines = emptyList(), plain = text, source = "yt-plain")
        }
    }

    private fun findPlainLyricsText(node: JsonElement): String? {
        when (node) {
            is JsonObject -> {
                val shelf = node.obj("musicDescriptionShelfRenderer")
                if (shelf != null) {
                    val runs = shelf.obj("description")?.get("runs") as? JsonArray
                    val txt = runs?.mapNotNull {
                        (it as? JsonObject)?.get("text")?.jsonPrimitive?.contentOrNull
                    }?.joinToString("")
                    if (!txt.isNullOrBlank()) return txt
                }
                for ((_, v) in node) {
                    val found = findPlainLyricsText(v)
                    if (found != null) return found
                }
            }
            is JsonArray -> {
                for (item in node) {
                    val found = findPlainLyricsText(item)
                    if (found != null) return found
                }
            }
            else -> Unit
        }
        return null
    }

    private fun JsonElement.obj(key: String): JsonObject? =
        (this as? JsonObject)?.get(key) as? JsonObject

    // ------------------------------------------------------------------ LRCLIB

    private fun fetchLrclib(client: OkHttpClient, song: Song): Result? {
        val title = cleanTitle(song.title, song.artist)
        val primaryArtist = song.artist.split(Regex("""\s*(?:,|&|/|\bfeat\.?|\bft\.?|\bx\b)\s*""", RegexOption.IGNORE_CASE))
            .firstOrNull()?.trim()?.takeIf { it.isNotBlank() }

        val best = pickBest(searchLrclib(client, title, primaryArtist), title, song.durationSec)
            ?: pickBest(searchLrclib(client, title, null), title, song.durationSec)
            ?: return null

        val lines = best.syncedLyrics?.let(::parseLrc).orEmpty()
        val plain = best.plainLyrics
            ?: best.syncedLyrics.orEmpty().replace(Regex("""\[\d+:\d+(?:[.:]\d+)?]\s?"""), "")
        if (lines.isEmpty() && plain.isBlank()) return null
        return Result(lines = lines, plain = plain, source = if (lines.isNotEmpty()) "lrclib-synced" else "lrclib-plain")
    }

    private fun pickBest(candidates: List<LrcLibTrack>, title: String, durationSec: Long): LrcLibTrack? {
        val ranked = candidates
            .filter { !it.instrumental && (it.syncedLyrics != null || it.plainLyrics != null) }
            .filter { titlesMatch(title, it.trackName.orEmpty()) }
            .sortedWith(
                compareBy<LrcLibTrack> { if (it.syncedLyrics != null) 0 else 1 }
                    .thenBy { abs((it.duration ?: 0.0) - durationSec) },
            )
        if (durationSec <= 0) return ranked.firstOrNull()
        return ranked.firstOrNull { abs((it.duration ?: 0.0) - durationSec) < 3 }
            ?: ranked.firstOrNull { abs((it.duration ?: 0.0) - durationSec) < 15 }
            ?: ranked.firstOrNull { abs((it.duration ?: 0.0) - durationSec) < 30 }
    }

    private fun searchLrclib(client: OkHttpClient, title: String, artist: String?): List<LrcLibTrack> {
        val url = "https://lrclib.net/api/search".toHttpUrl().newBuilder()
            .addQueryParameter("track_name", title)
            .apply { if (artist != null) addQueryParameter("artist_name", artist) }
            .build()
        val request = Request.Builder()
            .url(url)
            .header("User-Agent", "VELVET (personal music player)")
            .build()
        return client.newCall(request).execute().use { response ->
            if (response.code == 404) return emptyList()
            if (!response.isSuccessful) throw IOException("LRCLIB HTTP ${response.code}")
            json.decodeFromString<List<LrcLibTrack>>(response.body.string())
        }
    }

    private fun cleanTitle(title: String, artist: String): String {
        var t = title.replace(Regex("""\(.*?\)|\[.*?]"""), "")
        val dash = t.indexOf(" - ")
        if (dash > 0 && t.substring(0, dash).contains(artist, ignoreCase = true)) t = t.substring(dash + 3)
        t = t.replace(Regex("""(?i)\b(official|lyrics?|audio|video|music video|hd|4k)\b"""), "")
        t = t.split(Regex("""(?i)\s+(ft\.?|feat\.?)\s+""")).first()
        return t.replace(Regex("""\s+"""), " ").trim(' ', '-', '|').ifBlank { title }
    }

    // ------------------------------------------------------------------ disk cache

    private fun diskFile(songId: String): File? {
        val dir = cacheDir ?: return null
        val safe = songId.replace(Regex("[^A-Za-z0-9_-]"), "_")
        return File(dir, "$safe.json")
    }

    private fun readDisk(songId: String): DiskEntry? = runCatching {
        val f = diskFile(songId) ?: return null
        if (!f.exists() || f.length() == 0L) return null
        json.decodeFromString<DiskEntry>(f.readText())
    }.getOrNull()

    private fun writeDisk(songId: String, entry: DiskEntry) {
        runCatching {
            val f = diskFile(songId) ?: return
            f.writeText(json.encodeToString(entry))
        }
    }
}
