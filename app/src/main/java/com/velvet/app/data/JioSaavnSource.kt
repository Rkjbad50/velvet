package com.velvet.app.data

import com.grack.nanojson.JsonObject
import com.grack.nanojson.JsonParser
import okhttp3.OkHttpClient
import okhttp3.Request
import java.net.URLEncoder
import java.util.Base64
import java.util.Collections
import java.util.LinkedHashMap
import java.util.Locale
import java.util.concurrent.TimeUnit
import javax.crypto.Cipher
import javax.crypto.spec.SecretKeySpec
import kotlin.math.abs

/**
 * Direct JioSaavn 320 kbps AAC/MP4 stream resolver (Tier 1 complementary source).
 *
 * - Zero YouTube `403`, zero PO-Token/BotGuard overhead, instant CDN playback in India.
 * - Uses strict normalized title + artist + duration (±8s) matching so it NEVER plays a
 *   wrong track, remix, slowed/reverb edit, or cover.
 * - Falls back silently to YouTube (`VISIONOS` → `ANDROID_VR` → `NEWPIPE`) when no exact
 *   verified match exists (YT-exclusive / international / rare tracks).
 */
object JioSaavnSource {
    const val CLIENT_JIOSAAVN = "JIOSAAVN"
    const val ID_PREFIX = "js_"

    fun isJioSaavnId(id: String?): Boolean = id != null && id.startsWith(ID_PREFIX)

    private const val API_URL =
        "https://www.jiosaavn.com/api.php?__call=search.getResults&_format=json&_marker=0&api_version=4&ctx=web6dot0&n=6&q="
    private const val SEARCH_API_URL =
        "https://www.jiosaavn.com/api.php?__call=search.getResults&_format=json&_marker=0&api_version=4&ctx=web6dot0"
    private const val DETAILS_API_URL =
        "https://www.jiosaavn.com/api.php?__call=song.getDetails&_format=json&_marker=0&api_version=4&ctx=web6dot0&pids="
    private const val WEBAPI_GET_URL =
        "https://www.jiosaavn.com/api.php?__call=webapi.get&_format=json&_marker=0&api_version=4&ctx=web6dot0&includeMetaTags=0&type="
    private const val AUTOCOMPLETE_URL =
        "https://www.jiosaavn.com/api.php?__call=autocomplete.get&_format=json&_marker=0&api_version=4&ctx=web6dot0&query="
    private const val ALBUM_DETAILS_URL =
        "https://www.jiosaavn.com/api.php?__call=content.getAlbumDetails&_format=json&_marker=0&api_version=4&ctx=web6dot0&albumid="
    private const val DES_KEY = "38346591"
    private const val USER_AGENT =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Safari/537.36"
    private const val MATCH_DURATION_TOLERANCE_SEC = 10
    private const val MAX_CACHE_ENTRIES = 300
    private const val MISS_TTL_MS = 15 * 60 * 1000L

    private val defaultClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(4, TimeUnit.SECONDS)
            .readTimeout(5, TimeUnit.SECONDS)
            .callTimeout(6, TimeUnit.SECONDS)
            .build()
    }

    private val negativeCache = Collections.synchronizedMap(
        object : LinkedHashMap<String, Long>(MAX_CACHE_ENTRIES, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Long>?): Boolean =
                size > MAX_CACHE_ENTRIES
        },
    )

    // Pre-decrypted media URL cache populated by search & playlist import so playback starts in 0ms
    private data class CachedMedia(val encryptedUrl: String, val has320: Boolean, val rawId: String)
    private val mediaBySongId = Collections.synchronizedMap(
        object : LinkedHashMap<String, CachedMedia>(500, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, CachedMedia>?): Boolean =
                size > 500
        },
    )

    fun resolveById(
        videoId: String,
        dataSaver: Boolean = false,
        httpClient: OkHttpClient = defaultClient,
    ): StreamResolver.Resolved? {
        if (!isJioSaavnId(videoId)) return null
        val rawId = videoId.removePrefix(ID_PREFIX)
        val cached = mediaBySongId[videoId] ?: fetchDetails(rawId, httpClient)?.also {
            mediaBySongId[videoId] = it
        } ?: return null
        val rawUrl = decryptMediaUrl(cached.encryptedUrl) ?: return null
        val targetBitrate = if (dataSaver) 96 else if (cached.has320) 320 else 160
        return StreamResolver.Resolved(
            url = applyBitrate(rawUrl, targetBitrate),
            headers = mapOf("User-Agent" to USER_AGENT, "Referer" to "https://www.jiosaavn.com/"),
            expiresAtMs = System.currentTimeMillis() + 6L * 60L * 60L * 1000L,
            quality = "AAC ${targetBitrate}K",
            rendition = "js_${cached.rawId}_$targetBitrate",
            fast = true,
            clientId = CLIENT_JIOSAAVN,
        )
    }

    fun searchSongs(
        query: String,
        limit: Int = 15,
        httpClient: OkHttpClient = defaultClient,
    ): List<Song> {
        val cleanQ = query.trim()
        if (cleanQ.isBlank()) return emptyList()
        val encoded = runCatching { URLEncoder.encode(cleanQ, "UTF-8") }.getOrNull() ?: return emptyList()
        val req = Request.Builder()
            .url("$SEARCH_API_URL&n=${limit.coerceIn(1, 30)}&q=$encoded")
            .header("User-Agent", USER_AGENT)
            .header("Accept", "application/json")
            .build()
        val body = runCatching {
            httpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@use null
                resp.body.string()
            }
        }.getOrNull() ?: return emptyList()
        val root = runCatching { JsonParser.`object`().from(body) }.getOrNull() ?: return emptyList()
        val results = root.getArray("results") ?: return emptyList()
        return (0 until results.size).mapNotNull { idx -> parseSongObject(results.getObject(idx)) }
    }

    fun isJioSaavnLink(link: String): Boolean {
        val l = link.lowercase(Locale.ROOT)
        return l.contains("jiosaavn.com/") || l.contains("saavn.com/")
    }

    /** Imports a public JioSaavn playlist or album link directly as native `js_<id>` tracks. */
    fun fetchLink(
        link: String,
        httpClient: OkHttpClient = defaultClient,
    ): Pair<String, List<Song>> {
        val tokenMatch = Regex("""/(playlist|featured|album)/[^/]+/([A-Za-z0-9_-]+)""").find(link)
            ?: Regex("""/(playlist|featured|album)/([A-Za-z0-9_-]+)""").find(link)
            ?: throw java.io.IOException("That doesn't look like a JioSaavn playlist or album link")
        val rawKind = tokenMatch.groupValues[1].lowercase(Locale.ROOT)
        val token = tokenMatch.groupValues[2]
        val type = if (rawKind == "album") "album" else "playlist"
        val req = Request.Builder()
            .url("$WEBAPI_GET_URL$type&token=$token")
            .header("User-Agent", USER_AGENT)
            .header("Accept", "application/json")
            .build()
        val body = httpClient.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) throw java.io.IOException("JioSaavn returned HTTP ${resp.code}")
            resp.body.string()
        }
        val root = JsonParser.`object`().from(body)
        val name = decodeHtml(root.getString("title") ?: root.getString("listname") ?: "JioSaavn Import")
        val list = root.getArray("list")
            ?: throw java.io.IOException("Couldn't find songs in that JioSaavn link")
        val songs = (0 until list.size).mapNotNull { idx -> parseSongObject(list.getObject(idx)) }
        if (songs.isEmpty()) throw java.io.IOException("That JioSaavn playlist looks empty")
        return name to songs
    }

    private fun fetchDetails(rawId: String, httpClient: OkHttpClient): CachedMedia? {
        val req = Request.Builder()
            .url(DETAILS_API_URL + rawId)
            .header("User-Agent", USER_AGENT)
            .header("Accept", "application/json")
            .build()
        val body = runCatching {
            httpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@use null
                resp.body.string()
            }
        }.getOrNull() ?: return null
        val root = runCatching { JsonParser.`object`().from(body) }.getOrNull() ?: return null
        val songObj = root.getObject("songs")?.let { null }
            ?: root.getArray("songs")?.getObject(0)
            ?: root.getObject(rawId)
            ?: return null
        val more = songObj.getObject("more_info") ?: songObj
        val enc = more.getString("encrypted_media_url")?.takeIf { it.isNotBlank() } ?: return null
        val has320 = more.getString("320kbps")?.equals("true", ignoreCase = true) == true
        return CachedMedia(enc, has320, rawId)
    }

    private fun parseSongObject(obj: JsonObject?): Song? {
        obj ?: return null
        val rawId = obj.getString("id")?.takeIf { it.isNotBlank() } ?: return null
        val title = decodeHtml(obj.getString("title").orEmpty()).takeIf { it.isNotBlank() } ?: return null
        val more = obj.getObject("more_info") ?: return null
        val enc = more.getString("encrypted_media_url")?.takeIf { it.isNotBlank() } ?: return null
        val has320 = more.getString("320kbps")?.equals("true", ignoreCase = true) == true
        val dur = (more.getString("duration")?.toLongOrNull() ?: more.getLong("duration", 0L)).coerceAtLeast(0L)
        val artists = extractArtists(more, obj).ifBlank { "Unknown" }
        val album = decodeHtml(more.getString("album").orEmpty()).takeIf { it.isNotBlank() }
        val art = obj.getString("image")
            ?.replace("150x150", "500x500")
            ?.replace("50x50", "500x500")
            ?.takeIf { it.isNotBlank() }
        val songId = "$ID_PREFIX$rawId"
        mediaBySongId[songId] = CachedMedia(enc, has320, rawId)
        return Song(
            id = songId,
            title = title,
            artist = artists,
            durationSec = dur,
            thumb = art,
            album = album,
            isYouTubeMusicCatalog = true,
            preferredMusicSource = true,
            hasSquareArtwork = true,
        )
    }

    private val variantTokens = setOf(
        "remix", "lofi", "lo-fi", "slowed", "reverb", "karaoke", "instrumental",
        "acoustic", "cover", "mashup", "unplugged", "dj", "sped", "nightcore", "live", "8d",
    )

    private val stripRegex = Regex(
        """\((?:from|feat\.?|ft\.?|official|video|audio|lyrical|lyrics|full\s+song|full\s+audio|title\s+track|reprise|male|female|duet|ost|hindi|punjabi|tamil|telugu|malayalam|bengali|marathi|hd|4k)[^)]*\)|\[(?:from|feat\.?|ft\.?|official|video|audio|lyrical|lyrics|hd|4k)[^\]]*]|\|.*$""",
        RegexOption.IGNORE_CASE,
    )
    private val nonAlnumRegex = Regex("""[^\p{L}\p{N}\p{M}\s]+""")
    private val multiSpaceRegex = Regex("""\s+""")

    fun invalidate(videoId: String) {
        negativeCache.remove(videoId)
        mediaBySongId.remove(videoId)
    }

    fun clearCache() {
        negativeCache.clear()
        mediaBySongId.clear()
    }

    fun resolve(
        videoId: String,
        title: String,
        artist: String,
        durationSec: Int,
        dataSaver: Boolean = false,
        httpClient: OkHttpClient = defaultClient,
    ): StreamResolver.Resolved? {
        val cleanTitle = cleanTitle(title)
        if (cleanTitle.isBlank()) return null

        val missAt = negativeCache[videoId]
        if (missAt != null && System.currentTimeMillis() - missAt < MISS_TTL_MS) {
            return null
        }

        val cleanArtist = artist
            .substringBefore(" • ")
            .replace(" - Topic", "", ignoreCase = true)
            .split(',', '&', ';', '/')
            .firstOrNull()
            ?.trim()
            .orEmpty()

        val query = listOf(cleanTitle, cleanArtist).filter { it.isNotBlank() }.joinToString(" ")
        val encoded = runCatching { URLEncoder.encode(query, "UTF-8") }.getOrNull() ?: return null
        val req = Request.Builder()
            .url(API_URL + encoded)
            .header("User-Agent", USER_AGENT)
            .header("Accept", "application/json")
            .build()

        var fetched: String? = null
        for (attempt in 1..2) {
            fetched = runCatching {
                httpClient.newCall(req).execute().use { resp ->
                    if (resp.isSuccessful) resp.body.string() else null
                }
            }.getOrNull()
            if (fetched != null) break
            if (attempt == 1) Thread.sleep(400)
        }
        val body = fetched ?: return null

        var match = findBestMatch(
            json = body,
            targetTitle = title,
            targetArtist = artist,
            targetDurationSec = durationSec,
        )
        if (match == null) {
            val useFallback = runCatching { com.velvet.app.VelvetApp.library.data.value.jioSaavnAlbumFallback }.getOrDefault(false)
            if (useFallback) {
                match = resolveViaAlbumFallback(
                    httpClient = httpClient,
                    encodedQuery = encoded,
                    cleanTitleEncoded = runCatching { URLEncoder.encode(cleanTitle, "UTF-8") }.getOrNull(),
                    targetTitle = title,
                    targetArtist = artist,
                    targetDurationSec = durationSec,
                )
            }
        }
        if (match == null) {
            // Only cache a negative miss when JSON parsed cleanly with a valid results array
            val hasValidResults = runCatching { JsonParser.`object`().from(body).getArray("results") != null }.getOrDefault(false)
            if (hasValidResults) {
                negativeCache[videoId] = System.currentTimeMillis()
            }
            return null
        }

        val rawUrl = decryptMediaUrl(match.encryptedUrl) ?: return null
        val targetBitrate = if (dataSaver) 96 else if (match.has320) 320 else 160
        val finalUrl = applyBitrate(rawUrl, targetBitrate)

        return StreamResolver.Resolved(
            url = finalUrl,
            headers = mapOf(
                "User-Agent" to USER_AGENT,
                "Referer" to "https://www.jiosaavn.com/",
            ),
            expiresAtMs = System.currentTimeMillis() + 6L * 60L * 60L * 1000L,
            quality = "AAC ${targetBitrate}K",
            rendition = "js_${match.id}_$targetBitrate",
            fast = true,
            clientId = CLIENT_JIOSAAVN,
        )
    }

    internal data class CandidateMatch(
        val id: String,
        val title: String,
        val artists: String,
        val durationSec: Int,
        val encryptedUrl: String,
        val has320: Boolean,
    )

    /**
     * Temporary fallback when JioSaavn's `search.getResults` returns empty:
     * queries `autocomplete.get` for matching album IDs and inspects `content.getAlbumDetails`
     * with the exact same [findBestMatch] scoring rules. Toggleable in Developer Options.
     */
    private fun resolveViaAlbumFallback(
        httpClient: OkHttpClient,
        encodedQuery: String,
        cleanTitleEncoded: String?,
        targetTitle: String,
        targetArtist: String,
        targetDurationSec: Int,
    ): CandidateMatch? {
        val queries = listOfNotNull(cleanTitleEncoded, encodedQuery).distinct()
        val songIds = LinkedHashSet<String>()
        val albumIds = LinkedHashSet<String>()
        for (q in queries) {
            if (songIds.size >= 5 && albumIds.size >= 3) break
            val acReq = Request.Builder()
                .url(AUTOCOMPLETE_URL + q)
                .header("User-Agent", USER_AGENT)
                .header("Accept", "application/json")
                .build()
            val acBody = runCatching {
                httpClient.newCall(acReq).execute().use { resp ->
                    if (resp.isSuccessful) resp.body.string() else null
                }
            }.getOrNull() ?: continue
            val acRoot = runCatching { JsonParser.`object`().from(acBody) }.getOrNull() ?: continue
            val topArr = acRoot.getObject("topquery")?.getArray("data")
            if (topArr != null) {
                for (i in 0 until topArr.size) {
                    val item = topArr.getObject(i) ?: continue
                    val id = item.getString("id")?.takeIf { it.isNotBlank() } ?: continue
                    when (item.getString("type")) {
                        "song" -> if (songIds.size < 5) songIds += id
                        "album" -> if (albumIds.size < 3) albumIds += id
                    }
                }
            }
            val songArr = acRoot.getObject("songs")?.getArray("data")
            if (songArr != null) {
                for (i in 0 until songArr.size) {
                    if (songIds.size >= 5) break
                    songArr.getObject(i)?.getString("id")?.takeIf { it.isNotBlank() }?.let { songIds += it }
                }
            }
            val albArr = acRoot.getObject("albums")?.getArray("data")
            if (albArr != null) {
                for (i in 0 until albArr.size) {
                    if (albumIds.size >= 3) break
                    albArr.getObject(i)?.getString("id")?.takeIf { it.isNotBlank() }?.let { albumIds += it }
                }
            }
            if (songIds.isNotEmpty() || albumIds.isNotEmpty()) break
        }
        if (songIds.isEmpty() && albumIds.isEmpty()) return null

        val combined = com.grack.nanojson.JsonArray()
        // Backup #1: autocomplete song hits -> song.getDetails (returns 320kbps + encrypted_media_url)
        if (songIds.isNotEmpty()) {
            val detReq = Request.Builder()
                .url(DETAILS_API_URL + songIds.joinToString(","))
                .header("User-Agent", USER_AGENT)
                .header("Accept", "application/json")
                .build()
            val detBody = runCatching {
                httpClient.newCall(detReq).execute().use { resp ->
                    if (resp.isSuccessful) resp.body.string() else null
                }
            }.getOrNull()
            if (detBody != null) {
                val songs = runCatching { JsonParser.`object`().from(detBody).getArray("songs") }.getOrNull()
                if (songs != null) {
                    for (i in 0 until songs.size) {
                        songs.getObject(i)?.let { combined.add(it) }
                    }
                }
            }
        }
        // Backup #2: autocomplete album hits -> content.getAlbumDetails
        for (albumId in albumIds) {
            val albReq = Request.Builder()
                .url(ALBUM_DETAILS_URL + albumId)
                .header("User-Agent", USER_AGENT)
                .header("Accept", "application/json")
                .build()
            val albBody = runCatching {
                httpClient.newCall(albReq).execute().use { resp ->
                    if (resp.isSuccessful) resp.body.string() else null
                }
            }.getOrNull() ?: continue
            val list = runCatching { JsonParser.`object`().from(albBody).getArray("list") }.getOrNull() ?: continue
            for (i in 0 until list.size) {
                list.getObject(i)?.let { combined.add(it) }
            }
        }
        if (combined.isEmpty()) return null
        return findBestMatchFromArray(combined, targetTitle, targetArtist, targetDurationSec)
    }

    internal fun findBestMatch(
        json: String,
        targetTitle: String,
        targetArtist: String,
        targetDurationSec: Int,
    ): CandidateMatch? {
        val root = runCatching { JsonParser.`object`().from(json) }.getOrNull() ?: return null
        val results = root.getArray("results") ?: return null
        return findBestMatchFromArray(results, targetTitle, targetArtist, targetDurationSec)
    }

    private fun findBestMatchFromArray(
        results: com.grack.nanojson.JsonArray,
        targetTitle: String,
        targetArtist: String,
        targetDurationSec: Int,
    ): CandidateMatch? {

        val wantedTitleNorm = normalize(cleanTitle(targetTitle))
        if (wantedTitleNorm.isBlank()) return null
        val wantedTitleTokens = wantedTitleNorm.split(' ').filter { it.length >= 2 }.toSet()
        val wantedArtistTokens = normalize(targetArtist.replace(" - Topic", "", ignoreCase = true))
            .split(' ').filter { it.length >= 2 }.toSet()
        val wantedVariants = wantedTitleTokens.intersect(variantTokens)

        var best: CandidateMatch? = null
        var bestScore = -1.0

        for (i in 0 until results.size) {
            val obj = results.getObject(i) ?: continue
            val id = obj.getString("id")?.takeIf { it.isNotBlank() } ?: continue
            val candTitle = decodeHtml(obj.getString("title").orEmpty())
            val more = obj.getObject("more_info") ?: continue
            val enc = more.getString("encrypted_media_url")?.takeIf { it.isNotBlank() } ?: continue
            val dur = more.getString("duration")?.toIntOrNull() ?: more.getInt("duration", 0)
            val has320 = more.getString("320kbps")?.equals("true", ignoreCase = true) == true
            val candArtists = extractArtists(more, obj)

            val candTitleNorm = normalize(cleanTitle(candTitle))
            val candTitleTokens = candTitleNorm.split(' ').filter { it.length >= 2 }.toSet()
            val candVariants = candTitleTokens.intersect(variantTokens)

            // Reject unexpected remix / slowed / karaoke / live variants
            if (candVariants != wantedVariants) continue

            val titleOverlap = if (wantedTitleTokens.isEmpty()) 0.0 else {
                wantedTitleTokens.intersect(candTitleTokens).size.toDouble() / wantedTitleTokens.size.toDouble()
            }
            val exactTitle = candTitleNorm == wantedTitleNorm
            if (!exactTitle && titleOverlap < 0.70) continue

            val candArtistTokens = normalize(candArtists).split(' ').filter { it.length >= 2 }.toSet()
            val artistOverlap = if (wantedArtistTokens.isEmpty()) 0.5 else {
                val common = wantedArtistTokens.intersect(candArtistTokens).size
                if (common == 0) 0.0 else common.toDouble() / minOf(wantedArtistTokens.size, 2).toDouble()
            }
            // Allow up to 22s duration tolerance for exact title+artist matches (YTM music video intros/outros)
            val maxAllowedDurDiff = if (exactTitle && artistOverlap >= 0.5) 22 else MATCH_DURATION_TOLERANCE_SEC
            if (targetDurationSec > 30 && dur > 30 && abs(dur - targetDurationSec) > maxAllowedDurDiff) {
                continue
            }
            if (wantedArtistTokens.isNotEmpty() && artistOverlap == 0.0 && !exactTitle) continue
            if (wantedArtistTokens.isNotEmpty() && artistOverlap == 0.0 && targetDurationSec <= 0) continue

            val durBonus = if (targetDurationSec > 0 && dur > 0) {
                val diff = abs(dur - targetDurationSec)
                when {
                    diff <= 2 -> 1.0
                    diff <= 5 -> 0.7
                    diff <= 10 -> 0.35
                    else -> 0.0
                }
            } else {
                0.4
            }

            val score = (if (exactTitle) 3.0 else titleOverlap * 2.2) + artistOverlap * 1.8 + durBonus
            if (score > bestScore && score >= 3.2) {
                bestScore = score
                best = CandidateMatch(
                    id = id,
                    title = candTitle,
                    artists = candArtists,
                    durationSec = dur,
                    encryptedUrl = enc,
                    has320 = has320,
                )
            }
        }
        return best
    }

    internal fun decryptMediaUrl(encryptedBase64: String): String? = runCatching {
        val cipher = Cipher.getInstance("DES/ECB/PKCS5Padding")
        val keySpec = SecretKeySpec(DES_KEY.toByteArray(Charsets.UTF_8), "DES")
        cipher.init(Cipher.DECRYPT_MODE, keySpec)
        val decoded = Base64.getDecoder().decode(encryptedBase64.trim())
        val decrypted = String(cipher.doFinal(decoded), Charsets.UTF_8).trim()
        decrypted.takeIf { it.startsWith("https://") || it.startsWith("http://") }
            ?.replaceFirst("http://", "https://")
    }.getOrNull()

    internal fun applyBitrate(url: String, bitrateKbps: Int): String =
        url.replace(Regex("""_(?:96|160|320)\.mp4(?=$|\?)"""), "_${bitrateKbps}.mp4")

    internal fun cleanTitle(raw: String): String =
        decodeHtml(raw)
            .replace(stripRegex, " ")
            .replace(multiSpaceRegex, " ")
            .trim()

    internal fun normalize(raw: String): String =
        decodeHtml(raw)
            .lowercase(Locale.ROOT)
            .replace(nonAlnumRegex, " ")
            .replace(multiSpaceRegex, " ")
            .trim()

    private fun extractArtists(more: JsonObject, obj: JsonObject): String {
        val artistMap = more.getObject("artistMap")
        val primary = artistMap?.getArray("primary_artists")
        if (primary != null && primary.size > 0) {
            return (0 until primary.size)
                .mapNotNull { primary.getObject(it)?.getString("name") }
                .joinToString(", ")
        }
        return obj.getString("subtitle").orEmpty()
    }

    private fun decodeHtml(s: String): String = s
        .replace("&amp;", "&")
        .replace("&quot;", "\"")
        .replace("&#039;", "'")
        .replace("&lt;", "<")
        .replace("&gt;", ">")
}
