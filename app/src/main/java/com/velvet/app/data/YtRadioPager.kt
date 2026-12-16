package com.velvet.app.data

import com.grack.nanojson.JsonArray
import com.grack.nanojson.JsonObject
import java.util.Locale

/**
 * The real radio identity YouTube Music wants for this video.
 *
 * Adapted from ViMusic's `nextPage` (GPL-3). When a `next` request carries only a videoId, the last
 * item of the playlist panel is an `automixPreviewVideoRenderer` whose
 * `navigationEndpoint.watchPlaylistEndpoint` holds the playlist id and the `params` for this radio.
 */
data class RadioBootstrap(val playlistId: String, val params: String?)

data class PanelPage(
    val playlistId: String?,
    val params: String?,
    val playlistSetVideoId: String?,
    val continuation: String?,
)

fun JsonObject.readAutomixBootstrap(): RadioBootstrap? {
    val tabs = getObject("contents")
        .getObject("singleColumnMusicWatchNextResultsRenderer")
        .getObject("tabbedRenderer")
        .getObject("watchNextTabbedResultsRenderer")
        .getArray("tabs") ?: return null

    for (tabIndex in 0 until tabs.size) {
        val panel = tabs.getObject(tabIndex)
            ?.getObject("tabRenderer")
            ?.getObject("content")
            ?.getObject("musicQueueRenderer")
            ?.getObject("content")
            ?.getObject("playlistPanelRenderer")
            ?: continue
        val contents = panel.getArray("contents") ?: continue
        // The automix entry is last, but scan backwards so a trailing slot cannot hide it.
        for (index in contents.size - 1 downTo 0) {
            val nav = contents.getObject(index)
                ?.getObject("automixPreviewVideoRenderer")
                ?.getObject("content")
                ?.getObject("automixPlaylistVideoRenderer")
                ?.getObject("navigationEndpoint")
                ?: continue
            val endpoint = if (nav.has("watchPlaylistEndpoint")) {
                nav.getObject("watchPlaylistEndpoint")
            } else {
                nav.getObject("watchEndpoint")
            }
            val playlistId = endpoint.getString("playlistId")?.takeIf { it.isNotBlank() } ?: continue
            return RadioBootstrap(playlistId, endpoint.getString("params")?.takeIf { it.isNotBlank() })
        }
    }
    return null
}

/**
 * One YouTube Music radio, paged. Adapted from ViMusic's `YouTubeRadio` (GPL-3).
 *
 * Every value the server returns is written back into this object and sent again on the next
 * request. `playlistSetVideoId` in particular keeps the radio position-stable across pages.
 */
class YtRadioPager(private val videoId: String) {
    @Volatile
    var playlistId: String? = null
        private set

    @Volatile
    var params: String? = null
        private set

    @Volatile
    var playlistSetVideoId: String? = null
        private set

    @Volatile
    var continuation: String? = null
        private set

    val hasMore: Boolean get() = continuation != null

    /** Body for the first page. Send the videoId alone so the server can pick the radio. */
    fun firstBody(context: JsonObject): JsonObject = JsonObject().apply {
        put("context", context)
        put("videoId", videoId)
        put("isAudioOnly", true)
        put("enablePersistentPlaylistPanel", true)
    }

    /** Body once R1 has resolved a playlist id and optional params. */
    fun resolvedBody(context: JsonObject): JsonObject = JsonObject().apply {
        put("context", context)
        put("videoId", videoId)
        playlistId?.let { put("playlistId", it) }
        params?.let { put("params", it) }
        playlistSetVideoId?.let { put("playlistSetVideoId", it) }
        put("isAudioOnly", true)
        put("enablePersistentPlaylistPanel", true)
    }

    /** Fallback body if automix bootstrap was absent on the first response. */
    fun fallbackBody(context: JsonObject): JsonObject = JsonObject().apply {
        put("context", context)
        put("videoId", videoId)
        put("playlistId", "RDAMVM$videoId")
        put("isAudioOnly", true)
        put("enablePersistentPlaylistPanel", true)
    }

    fun continuationBody(context: JsonObject, overrideToken: String? = null): JsonObject? {
        val token = overrideToken?.takeIf { it.isNotBlank() } ?: continuation ?: return null
        return JsonObject().apply {
            put("context", context)
            put("continuation", token)
            put("isAudioOnly", true)
        }
    }

    /** Feed every response here. Returns true when another page is available. */
    @Synchronized
    fun onResponse(root: JsonObject): Boolean {
        root.readAutomixBootstrap()?.let { bootstrap ->
            if (playlistId == null) {
                playlistId = bootstrap.playlistId
                params = bootstrap.params
            }
        }
        val page = root.readPanelPage()
        if (page != null) {
            page.playlistId?.takeIf { it.isNotBlank() }?.let { playlistId = it }
            page.params?.takeIf { it.isNotBlank() }?.let { params = it }
            page.playlistSetVideoId?.takeIf { it.isNotBlank() }?.let { playlistSetVideoId = it }
            continuation = page.continuation
        } else {
            continuation = root.readContinuationToken()
        }
        return continuation != null
    }
}

/** Reads the panel metadata the server echoed back on this page. */
fun JsonObject.readPanelPage(): PanelPage? {
    val tabs = getObject("contents")
        .getObject("singleColumnMusicWatchNextResultsRenderer")
        .getObject("tabbedRenderer")
        .getObject("watchNextTabbedResultsRenderer")
        .getArray("tabs") ?: return null
    for (tabIndex in 0 until tabs.size) {
        val tab = tabs.getObject(tabIndex)?.getObject("tabRenderer") ?: continue
        val content = tab.getObject("content")
        if (!content.has("musicQueueRenderer")) continue
        val panel = content.getObject("musicQueueRenderer")
            .getObject("content")
            .getObject("playlistPanelRenderer")
        if (panel.isEmpty()) continue
        return PanelPage(
            playlistId = panel.getString("playlistId")?.takeIf { it.isNotBlank() },
            params = panel.getString("params")?.takeIf { it.isNotBlank() },
            playlistSetVideoId = panel.getString("playlistSetVideoId")?.takeIf { it.isNotBlank() },
            continuation = readPanelContinuationToken(panel.getArray("continuations")),
        )
    }
    return null
}

/** Continuation tokens live under either of two keys depending on the endpoint. */
fun JsonObject.readContinuationToken(): String? =
    readPanelContinuationToken(
        getObject("continuationContents")
            .getObject("playlistPanelContinuation")
            .getArray("continuations"),
    )

private fun readPanelContinuationToken(continuations: JsonArray?): String? {
    if (continuations == null) return null
    for (index in 0 until continuations.size) {
        val entry = continuations.getObject(index) ?: continue
        val token = entry.getObject("nextRadioContinuationData").getString("continuation")
            ?.takeIf { it.isNotBlank() }
            ?: entry.getObject("nextContinuationData").getString("continuation")
                ?.takeIf { it.isNotBlank() }
        if (token != null) return token
    }
    return null
}

/**
 * Artist channel ids from the related page's "Similar artists" carousel.
 *
 * Adapted from ViMusic's `RelatedPage` (GPL-3). The section is identified by its title because the
 * renderer shape alone is shared with "Fans might also like" and the "More from" shelves.
 */
fun JsonObject.readSimilarArtists(limit: Int = 12): List<String> {
    val out = ArrayList<String>(limit)
    val shelves = ArrayList<JsonObject>()
    collectCarouselShelves(this, "musicCarouselShelfRenderer", shelves)
    for (shelf in shelves) {
        val header = shelf.getObject("header").getObject("musicCarouselShelfBasicHeaderRenderer")
        val runs = header.getObject("title").getArray("runs")
        val title = buildString {
            if (runs != null) {
                for (i in 0 until runs.size) {
                    runs.getObject(i)?.getString("text")?.let(::append)
                }
            }
        }.ifBlank { header.getString("title", "") }.lowercase(Locale.ROOT)
        if (!title.contains("similar artist")) continue
        val contents = shelf.getArray("contents") ?: continue
        for (index in 0 until contents.size) {
            val item = contents.getObject(index)?.getObject("musicTwoRowItemRenderer") ?: continue
            val channelId = item.getObject("navigationEndpoint")
                .getObject("browseEndpoint")
                .getString("browseId")
                ?.takeIf { it.startsWith("UC") }
                ?: continue
            if (channelId !in out) out.add(channelId)
            if (out.size >= limit) return out
        }
    }
    return out
}

private fun collectCarouselShelves(node: Any?, key: String, out: MutableList<JsonObject>) {
    when (node) {
        is JsonObject -> {
            if (node.has(key)) out.add(node.getObject(key))
            for (v in node.values) collectCarouselShelves(v, key, out)
        }
        is JsonArray -> {
            for (v in node) collectCarouselShelves(v, key, out)
        }
    }
}
