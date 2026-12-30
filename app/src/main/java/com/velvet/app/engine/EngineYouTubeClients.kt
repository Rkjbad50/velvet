/*
 * Copyright (C) 2026 Aeri Mobile contributors (https://github.com/grapedjuice/aeri-mobile)
 * Adapted for VELVET under GNU General Public License v3.0 (GPL-3.0).
 *
 * Client constants, request bodies, headers, and format selection ported directly from
 * Aeri Mobile's innertube/PlayerApi.kt.
 */
package com.velvet.app.engine

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.util.concurrent.TimeUnit

internal data class EngineYouTubeClient(
    val name: String,
    val id: String,
    val version: String,
    val ua: String,
    val model: String,
    val os: String,
    val osVersion: String,
    val make: String = "Apple",
    val origin: String = "https://www.youtube.com",
) {
    companion object {
        const val VISIONOS_UA =
            "Mozilla/5.0 (Macintosh; Intel Mac OS X 15_7_3) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/26.0 Safari/605.1.15"
        const val IOS_PRODUCER_UA =
            "com.google.ios.youtubeproducer/0.147.945 (iPhone16,2; U; CPU iOS 18_3_2 like Mac OS X;)"

        /** Plain stream URLs: no signature, no throttle parameter, no PO token. */
        val VISIONOS = EngineYouTubeClient(
            name = "VISIONOS",
            id = "101",
            version = "1.02",
            ua = VISIONOS_UA,
            model = "RealityDevice17,1",
            os = "visionOS",
            osVersion = "26.5.23O471",
        )

        /** Fallback for tracks VISIONOS marks unavailable (Made for Kids etc.): direct AAC files. */
        val IOS_PRODUCER = EngineYouTubeClient(
            name = "IOS_PRODUCER",
            id = "92",
            version = "0.147.945",
            ua = IOS_PRODUCER_UA,
            model = "iPhone16,2",
            os = "iPhone",
            osVersion = "18.3.2.22D82",
        )

        /** Single ordered list (updated from Phase 2 live phone measurements: IOS_PRODUCER had 0 403s). */
        val CLIENT_ORDER: List<EngineYouTubeClient> = listOf(IOS_PRODUCER, VISIONOS)

        /** Opus WebM itags. */
        val OPUS_ITAGS: Set<Int> = setOf(249, 250, 251, 774)

        /** Preferred format order matching Aeri Mobile's `PlayerApi.itagsFor`. */
        fun itagsFor(dataSaver: Boolean): List<Int> =
            if (dataSaver) listOf(250, 249, 139, 251, 140) else listOf(251, 140, 139)
    }
}

internal data class EngineResolvedAudio(
    val url: String,
    val source: String,
    val quality: String,
    val rendition: String,
    val contentLength: Long,
    val headers: Map<String, String>,
)

/**
 * Fetches direct progressive audio URLs from YouTube `/player` using Aeri Mobile's
 * signature-free clients (`VISIONOS`, then `IOS_PRODUCER`).
 */
internal object EngineYouTubeFetcher {
    private val json = kotlinx.serialization.json.Json { ignoreUnknownKeys = true }
    private val jsonMedia = "application/json".toMediaType()
    @Volatile private var cachedVisitorData: String? = null

    fun resolve(
        http: OkHttpClient,
        videoId: String,
        client: EngineYouTubeClient,
        dataSaver: Boolean,
    ): EngineResolvedAudio {
        val fastHttp = http.newBuilder()
            .connectTimeout(6, TimeUnit.SECONDS)
            .readTimeout(8, TimeUnit.SECONDS)
            .callTimeout(10, TimeUnit.SECONDS)
            .build()

        val body = buildJsonObject {
            putJsonObject("context") {
                putJsonObject("client") {
                    put("clientName", client.name)
                    put("clientVersion", client.version)
                    put("deviceMake", client.make)
                    put("deviceModel", client.model)
                    put("userAgent", client.ua)
                    put("osName", client.os)
                    put("osVersion", client.osVersion)
                    put("hl", "en")
                    put("gl", "US")
                    cachedVisitorData?.let { put("visitorData", it) }
                }
            }
            put("videoId", videoId)
            put("contentCheckOk", true)
            put("racyCheckOk", true)
        }

        val reqBuilder = Request.Builder()
            .url("${client.origin}/youtubei/v1/player?prettyPrint=false")
            .header("User-Agent", client.ua)
            .header("X-YouTube-Client-Name", client.id)
            .header("X-YouTube-Client-Version", client.version)
            .header("Origin", client.origin)
            .post(json.encodeToString(JsonObject.serializer(), body).toRequestBody(jsonMedia))
        cachedVisitorData?.let { reqBuilder.header("X-Goog-Visitor-Id", it) }

        val respJson = fastHttp.newCall(reqBuilder.build()).execute().use { resp ->
            val text = resp.body.string()
            if (!resp.isSuccessful) throw IOException("${client.name} HTTP ${resp.code}")
            json.parseToJsonElement(text).jsonObject
        }

        // Capture fresh visitorData if returned for subsequent requests.
        val vd = respJson["responseContext"]?.jsonObject?.get("visitorData")?.let {
            (it as? kotlinx.serialization.json.JsonPrimitive)?.contentOrNull
        }
        if (!vd.isNullOrBlank()) cachedVisitorData = vd

        val status = respJson["playabilityStatus"]?.jsonObject
        val statusCode = status?.get("status")?.let {
            (it as? kotlinx.serialization.json.JsonPrimitive)?.contentOrNull
        }
        if (statusCode != "OK") {
            val reason = status?.get("reason")?.let {
                (it as? kotlinx.serialization.json.JsonPrimitive)?.contentOrNull
            }.orEmpty()
            throw IOException("${client.name} refused: $statusCode $reason")
        }

        val formats = (respJson["streamingData"] as? JsonObject)
            ?.get("adaptiveFormats") as? JsonArray
            ?: throw IOException("${client.name} returned no adaptiveFormats")

        val picked = pickFormat(formats, EngineYouTubeClient.itagsFor(dataSaver))
            ?: throw IOException("${client.name} returned no playable audio format")

        val bitrateKbps = (picked.bitrate / 1000L).coerceAtLeast(32L)
        val codecLabel = if (picked.itag in EngineYouTubeClient.OPUS_ITAGS) "OPUS" else "AAC"
        return EngineResolvedAudio(
            url = picked.url,
            source = client.name,
            quality = "$codecLabel ${bitrateKbps}K",
            rendition = picked.itag.toString(),
            contentLength = picked.contentLength,
            headers = mapOf("User-Agent" to client.ua),
        )
    }

    private data class PickedFormat(
        val itag: Int,
        val url: String,
        val contentLength: Long,
        val bitrate: Long,
    )

    private fun pickFormat(formats: JsonArray, wantedItags: List<Int>): PickedFormat? {
        for (itag in wantedItags) {
            val matching = formats.mapNotNull { it as? JsonObject }.filter {
                it["itag"]?.let { v -> (v as? kotlinx.serialization.json.JsonPrimitive)?.longOrNull } == itag.toLong()
            }
            val best = matching.firstOrNull { f ->
                val track = f["audioTrack"] as? JsonObject
                track?.get("audioIsDefault")?.let {
                    (it as? kotlinx.serialization.json.JsonPrimitive)?.booleanOrNull
                } == true
            } ?: matching.firstOrNull() ?: continue

            val url = best["url"]?.let {
                (it as? kotlinx.serialization.json.JsonPrimitive)?.contentOrNull
            }?.takeIf { it.isNotBlank() } ?: continue

            val size = best["contentLength"]?.let {
                (it as? kotlinx.serialization.json.JsonPrimitive)?.contentOrNull?.toLongOrNull()
            }?.takeIf { it > 0L } ?: continue

            val bitrate = best["averageBitrate"]?.let {
                (it as? kotlinx.serialization.json.JsonPrimitive)?.longOrNull
            } ?: best["bitrate"]?.let {
                (it as? kotlinx.serialization.json.JsonPrimitive)?.longOrNull
            } ?: 128_000L

            return PickedFormat(itag, url, size, bitrate)
        }
        return null
    }
}
