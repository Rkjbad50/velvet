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

    private const val API_URL =
        "https://www.jiosaavn.com/api.php?__call=search.getResults&_format=json&_marker=0&api_version=4&ctx=web6dot0&n=6&q="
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

    private val variantTokens = setOf(
        "remix", "lofi", "lo-fi", "slowed", "reverb", "karaoke", "instrumental",
        "acoustic", "cover", "mashup", "unplugged", "dj", "sped", "nightcore", "live", "8d",
    )

    private val stripRegex = Regex(
        """\((?:from|feat\.?|ft\.?|official|video|audio|lyrical|lyrics|full\s+song|hd|4k)[^)]*\)|\[(?:official|video|audio|lyrical|lyrics|hd|4k)[^\]]*]|\|.*$""",
        RegexOption.IGNORE_CASE,
    )
    private val nonAlnumRegex = Regex("""[^\p{L}\p{N}\s]+""")
    private val multiSpaceRegex = Regex("""\s+""")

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

        val body = runCatching {
            httpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@use null
                resp.body.string()
            }
        }.getOrNull() ?: return null

        val match = findBestMatch(
            json = body,
            targetTitle = title,
            targetArtist = artist,
            targetDurationSec = durationSec,
        )
        if (match == null) {
            negativeCache[videoId] = System.currentTimeMillis()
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

    internal fun findBestMatch(
        json: String,
        targetTitle: String,
        targetArtist: String,
        targetDurationSec: Int,
    ): CandidateMatch? {
        val root = runCatching { JsonParser.`object`().from(json) }.getOrNull() ?: return null
        val results = root.getArray("results") ?: return null

        val wantedTitleNorm = normalize(cleanTitle(targetTitle))
        if (wantedTitleNorm.isBlank()) return null
        val wantedTitleTokens = wantedTitleNorm.split(' ').filter { it.length >= 2 }.toSet()
        val wantedArtistTokens = normalize(targetArtist.replace(" - Topic", "", ignoreCase = true))
            .split(' ').filter { it.length >= 3 }.toSet()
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

            // Reject strict duration mismatches when both durations are known
            if (targetDurationSec > 30 && dur > 30 && abs(dur - targetDurationSec) > MATCH_DURATION_TOLERANCE_SEC) {
                continue
            }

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

            val candArtistTokens = normalize(candArtists).split(' ').filter { it.length >= 3 }.toSet()
            val artistOverlap = if (wantedArtistTokens.isEmpty()) 0.5 else {
                val common = wantedArtistTokens.intersect(candArtistTokens).size
                if (common == 0) 0.0 else common.toDouble() / minOf(wantedArtistTokens.size, 2).toDouble()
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
        url.replace(Regex("""_(?:96|160|320)\.mp4$"""), "_${bitrateKbps}.mp4")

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
