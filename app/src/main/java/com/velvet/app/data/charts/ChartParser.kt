package com.velvet.app.data.charts

import com.grack.nanojson.JsonArray
import com.grack.nanojson.JsonObject
import com.grack.nanojson.JsonParser

/** Parses only the song shelf of a real YouTube Music chart playlist response. */
object ChartParser {

    private const val MAX_TRACKS = 50

    fun parse(rawJson: String?): List<ChartTrack> {
        if (rawJson.isNullOrBlank()) return emptyList()
        val root = runCatching { JsonParser.`object`().from(rawJson) }.getOrNull() ?: return emptyList()

        val renderers = mutableListOf<JsonObject>()
        val shelves = mutableListOf<JsonObject>()
        collectSongShelves(root, shelves)
        for (shelf in shelves) {
            val contents = shelf.getArray("contents") ?: continue
            for (i in 0 until contents.size) {
                contents.getObject(i)?.let { item ->
                    item.getObject("musicResponsiveListItemRenderer")?.let(renderers::add)
                }
            }
        }

        val tracks = mutableListOf<ChartTrack>()
        for (renderer in renderers) {
            val videoId = renderer.getObject("playlistItemData").getString("videoId")?.trim().orEmpty()
            if (videoId.isEmpty()) continue
            val title = flexText(renderer, 0).ifBlank { "Untitled" }
            val artist = flexText(renderer, 1)
            val thumbnailUrl = thumbnail(renderer)
            val explicitRank = renderer.getObject("customIndexColumn")
                .getObject("musicCustomIndexColumnRenderer")
                .getObject("text")
                .getArray("runs")
                ?.let(::runsText)
                ?.toIntOrNull()
            tracks += ChartTrack(
                rank = explicitRank?.takeIf { it > 0 } ?: (tracks.size + 1),
                videoId = videoId,
                title = title,
                artist = artist,
                thumbnailUrl = thumbnailUrl,
            )
            if (tracks.size >= MAX_TRACKS) break
        }
        return tracks
    }

    /** Finds the regional "Trending 20" playlist on the `FEmusic_charts` landing page. */
    fun chartPlaylistId(rawJson: String?): String? {
        if (rawJson.isNullOrBlank()) return null
        val root = runCatching { JsonParser.`object`().from(rawJson) }.getOrNull() ?: return null
        val renderers = mutableListOf<JsonObject>()
        collectRenderers(root, "musicTwoRowItemRenderer", renderers)

        for (renderer in renderers) {
            val title = runsText(renderer.getObject("title").getArray("runs"))
                ?: renderer.getObject("title").getString("simpleText", "")
                .orEmpty()
            val browseId = renderer.getObject("navigationEndpoint")
                .getObject("browseEndpoint")
                .getString("browseId")
                ?.takeIf { it.startsWith("VL") }
            if (!browseId.isNullOrBlank() && title.contains("trending", ignoreCase = true)) return browseId
        }
        return renderers.firstNotNullOfOrNull { renderer ->
            renderer.getObject("navigationEndpoint")
                .getObject("browseEndpoint")
                .getString("browseId")
                ?.takeIf { it.startsWith("VLOLAK") }
        }
    }

    private fun collectRenderers(node: Any?, key: String, out: MutableList<JsonObject>) {
        when (node) {
            is JsonObject -> {
                if (node.has(key)) out.add(node.getObject(key))
                for (value in node.values) collectRenderers(value, key, out)
            }
            is JsonArray -> for (value in node) collectRenderers(value, key, out)
        }
    }

    private fun collectSongShelves(node: Any?, out: MutableList<JsonObject>) {
        when (node) {
            is JsonObject -> {
                node.getObject("musicPlaylistShelfRenderer")?.let(out::add)
                node.getObject("musicShelfRenderer")?.let(out::add)
                for ((key, value) in node) {
                    if (key == "musicCarouselShelfRenderer") continue
                    collectSongShelves(value, out)
                }
            }
            is JsonArray -> for (value in node) collectSongShelves(value, out)
        }
    }

    private fun flexText(renderer: JsonObject, index: Int): String {
        val flexColumns = renderer.getArray("flexColumns") ?: return ""
        val column = flexColumns.getObject(index) ?: return ""
        val text = column.getObject("musicResponsiveListItemFlexColumnRenderer").getObject("text")
        return runsText(text.getArray("runs")) ?: text.getString("simpleText", "").orEmpty()
    }

    private fun runsText(runs: JsonArray?): String? {
        if (runs == null || runs.size == 0) return null
        val builder = StringBuilder()
        for (i in 0 until runs.size) {
            builder.append(runs.getObject(i)?.getString("text", "").orEmpty())
        }
        return builder.toString().trim().takeIf { it.isNotEmpty() }
    }

    private fun thumbnail(renderer: JsonObject): String? {
        val thumbs = renderer.getObject("thumbnail")
            .getObject("musicThumbnailRenderer")
            .getObject("thumbnail")
            .getArray("thumbnails") ?: return null
        for (i in thumbs.size - 1 downTo 0) {
            val url = thumbs.getObject(i)?.getString("url")?.takeIf { it.isNotBlank() }
            if (url != null) return url
        }
        return null
    }
}
