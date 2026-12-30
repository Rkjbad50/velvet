package com.velvet.app.playback.downloads

import com.velvet.app.data.Song
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File

@Serializable
data class DownloadEntry(
    val song: Song,
    val addedAt: Long,
    val listId: String? = null,
    val rendition: String? = null,
    val mime: String? = null,
    val size: Long = 0L,
)

/**
 * Pure rule preventing two incompatible audio sources from ever being stitched into one file.
 * Returns true if cached partial bytes must be deleted before downloading the new [newRendition].
 */
internal fun shouldResetPartialDownload(
    keptRendition: String?,
    newRendition: String,
    keptSize: Long,
    newSize: Long,
): Boolean {
    if (!keptRendition.isNullOrBlank() && keptRendition != newRendition) return true
    if (keptSize > 0L && newSize > 0L && keptSize != newSize) return true
    return false
}

/**
 * Persists lightweight metadata for Media3 downloads in `filesDir/downloads_v2/downloads.json`.
 * Stream URLs are intentionally NEVER stored.
 */
class DownloadIndexStore(private val file: File) {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = false }
    private val lock = Any()
    private val entries = LinkedHashMap<String, DownloadEntry>()

    @Synchronized
    fun load() {
        if (!file.isFile) return
        val raw = runCatching { file.readText() }.getOrNull() ?: return
        val list = runCatching { json.decodeFromString<List<DownloadEntry>>(raw) }.getOrNull() ?: return
        synchronized(lock) {
            entries.clear()
            list.forEach { entries[it.song.id] = it }
        }
    }

    fun get(id: String): DownloadEntry? = synchronized(lock) { entries[id] }

    fun all(): List<DownloadEntry> = synchronized(lock) { entries.values.toList() }

    fun put(entry: DownloadEntry) {
        synchronized(lock) {
            entries[entry.song.id] = entry
            saveLocked()
        }
    }

    fun updateRendition(id: String, rendition: String, mime: String?, size: Long) {
        synchronized(lock) {
            val existing = entries[id] ?: return
            entries[id] = existing.copy(
                rendition = rendition,
                mime = mime ?: existing.mime,
                size = if (size > 0L) size else existing.size,
            )
            saveLocked()
        }
    }

    fun remove(id: String) {
        synchronized(lock) {
            if (entries.remove(id) != null) saveLocked()
        }
    }

    private fun saveLocked() {
        runCatching {
            file.parentFile?.mkdirs()
            val tmp = File(file.parentFile, "${file.name}.tmp")
            tmp.writeText(json.encodeToString(entries.values.toList()))
            if (!tmp.renameTo(file)) {
                file.writeText(tmp.readText())
                tmp.delete()
            }
        }
    }
}
