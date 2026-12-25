package com.velvet.app.data

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.annotation.RequiresApi
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.io.IOException
import com.velvet.app.data.charts.ChartCountries

/** The file format of a VELVET backup: the library plus a little metadata. */
@Serializable
data class BackupFile(
    val app: String = "VELVET",
    val backupVersion: Int = CURRENT_BACKUP_VERSION,
    val exportedAt: Long = 0,
    val library: LibraryData = LibraryData(),
) {
    companion object {
        const val CURRENT_BACKUP_VERSION = 1
    }
}

/** Turns a library into backup JSON and back. Pure Kotlin, so it is unit-tested. */
object BackupCodec {
    private val json = Json { ignoreUnknownKeys = true; prettyPrint = true }

    /** Downloaded audio doesn't travel with a backup, so the download lists are left out. */
    fun encode(data: LibraryData, now: Long = System.currentTimeMillis()): String =
        json.encodeToString(
            BackupFile.serializer(),
            BackupFile(exportedAt = now, library = data.copy(downloads = emptyList(), pendingDownloads = emptyList())),
        )

    fun decode(text: String): LibraryData {
        val file = runCatching { json.decodeFromString(BackupFile.serializer(), text) }
            .getOrElse { throw IOException("This isn't a VELVET backup file") }
        if (file.app != "VELVET") throw IOException("This isn't a VELVET backup file")
        if (file.backupVersion > BackupFile.CURRENT_BACKUP_VERSION) {
            throw IOException("Backup version ${file.backupVersion} is newer than this app supports")
        }
        return file.library
    }
}

/**
 * Combines a restored backup with what's already on the phone, without losing either:
 * songs, albums and artists are unioned; playlists are matched by id and the newer one wins;
 * settings come from the backup.
 */
fun mergeLibraries(current: LibraryData, incoming: LibraryData): LibraryData {
    fun <T, K> union(a: List<T>, b: List<T>, key: (T) -> K) = (a + b).distinctBy(key)
    val playlists = (current.playlists + incoming.playlists)
        .groupBy { it.id }
        .map { (_, versions) ->
            val newest = versions.maxBy { it.updatedAt }
            val resolvedEnt = newest.resolvedEntries()
            val safeCoverRef = if (newest.coverMode == CoverMode.CUSTOM_IMAGE) sanitizeCoverRef(newest.coverRef) else newest.coverRef
            val invalidCustomCover = newest.coverMode == CoverMode.CUSTOM_IMAGE && safeCoverRef == null
            newest.copy(
                entries = resolvedEnt,
                songs = if (newest.songs.isNotEmpty()) newest.songs else resolvedEnt.map { it.song },
                coverRef = safeCoverRef,
                coverMode = if (invalidCustomCover) CoverMode.AUTO else newest.coverMode,
                customCover = if (invalidCustomCover) null else newest.customCover,
                playCount = versions.maxOf { it.playCount },
                lastPlayedAt = versions.maxOf { it.lastPlayedAt },
            )
        }
    return current.copy(
        liked = union(current.liked, incoming.liked) { it.id },
        playlists = playlists,
        albums = union(current.albums, incoming.albums) { it.url },
        artists = union(current.artists, incoming.artists) { it.url },
        recent = union(current.recent, incoming.recent) { it.id }.take(100),
        contextRecents = ContextRecentsManager.merge(current.contextRecents, incoming.contextRecents),
        searches = union(current.searches, incoming.searches) { it.lowercase() }.take(15),
        autoplay = incoming.autoplay,
        dataSaver = incoming.dataSaver,
        autoLyrics = incoming.autoLyrics,
        autoBackup = incoming.autoBackup,
        eq = incoming.eq,
        isDarkTheme = incoming.isDarkTheme,
        liquidGlassEnabled = incoming.liquidGlassEnabled,
        amoledMode = incoming.amoledMode,
        accentColor = incoming.accentColor,
        fontPreference = incoming.fontPreference,
        seekbarStyle = incoming.seekbarStyle,
        showPulseWave = incoming.showPulseWave,
        pulseVisualizerStyle = incoming.pulseVisualizerStyle,
        developerOptionsUnlocked = current.developerOptionsUnlocked,
        selfHealingEnabled = incoming.selfHealingEnabled,
        includePrereleases = current.includePrereleases,
        autoUpdateCheck = incoming.autoUpdateCheck,
        skipNearDuplicatesInShuffle = incoming.skipNearDuplicatesInShuffle,
        queueDragReorderEnabled = incoming.queueDragReorderEnabled,
        playedGroupIds = (current.playedGroupIds + incoming.playedGroupIds).distinct().take(200),
        listenEvents = (current.listenEvents + incoming.listenEvents).distinct().sortedBy { it.startedAt }.takeLast(3_000),
        musicLanguages = incoming.musicLanguages.ifEmpty { current.musicLanguages },
        onboardingCompleted = current.onboardingCompleted || incoming.onboardingCompleted,
        preferredArtists = union(current.preferredArtists, incoming.preferredArtists) { it.lowercase() },
        preferredGenres = union(current.preferredGenres, incoming.preferredGenres) { it.lowercase() },
        persistedShuffleMode = if (incoming.persistedShuffleMode != "OFF") incoming.persistedShuffleMode else current.persistedShuffleMode,
        shuffleToastShownOnce = current.shuffleToastShownOnce || incoming.shuffleToastShownOnce,
        smartShuffleToastShownOnce = current.smartShuffleToastShownOnce || incoming.smartShuffleToastShownOnce,
        allowMixedLanguagesInAutoplay = incoming.allowMixedLanguagesInAutoplay,
        country = ChartCountries.normalize(incoming.country, fallback = current.country),
        artistLanguageMap = com.velvet.app.recommendation.vibe.ArtistLanguageMap.mergeMaps(
            current.artistLanguageMap,
            incoming.artistLanguageMap,
        ),
    )
}

fun LibraryData.isEmptyLibrary() =
    liked.isEmpty() && playlists.isEmpty() && albums.isEmpty() && artists.isEmpty() && recent.isEmpty() && contextRecents.isEmpty()

/**
 * Keeps a copy of the library in Download/VELVET/velvet-backup.json, outside the app, so it
 * survives uninstalling. Also handles manual export and restore through the system file picker.
 */
@OptIn(FlowPreview::class)
class Backups(private val context: Context, private val library: Library) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val uriFile = File(context.filesDir, "backup_uri.txt")
    private val _lastBackupAt = MutableStateFlow(0L)

    /** When the automatic backup last succeeded (0 = not yet this session). */
    val lastBackupAt: StateFlow<Long> = _lastBackupAt

    /** Automatic backups need Android 10+ (writing to Downloads without a permission). */
    val autoSupported = Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q

    init {
        scope.launch {
            var lastBackupDigest: String? = null
            // skip the value loaded at startup; coalesce library edits and avoid MediaStore storms on play ticks
            library.data.drop(1).debounce(30_000).collect { data ->
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && data.autoBackup && !data.isEmptyLibrary()) {
                    val digest = buildString {
                        append(data.liked.size).append('|')
                        append(data.playlists.size).append(':').append(
                            data.playlists.joinToString(";") { p ->
                                "${p.id}:${p.name}:${p.customCover.orEmpty()}:${p.coverRef.orEmpty()}:${p.songs.joinToString(",") { it.id }}"
                            }.hashCode(),
                        ).append('|')
                        append(data.albums.size).append(':').append(data.artists.size).append('|')
                        append(data.musicLanguages.joinToString(",")).append('|')
                        append(data.eq.hashCode()).append('|').append(data.onboardingCompleted).append('|')
                        append(data.isDarkTheme).append(':').append(data.liquidGlassEnabled).append(':').append(data.accentColor).append(':')
                        append(data.fontPreference).append(':').append(data.seekbarStyle).append(':')
                        append(data.showPulseWave).append(':').append(data.pulseVisualizerStyle).append(':')
                        append(data.country).append(':').append(data.autoplay).append(':')
                        append(data.allowMixedLanguagesInAutoplay).append(':').append(data.selfHealingEnabled).append(':')
                        append(data.dataSaver).append(':').append(data.autoLyrics).append(':')
                        append(data.autoUpdateCheck).append(':').append(data.autoBackup)
                    }
                    if (digest != lastBackupDigest) {
                        runCatching { writeToDownloads(BackupCodec.encode(data)) }.onSuccess {
                            lastBackupDigest = digest
                            _lastBackupAt.value = System.currentTimeMillis()
                        }
                    }
                }
            }
        }
    }

    fun exportTo(uri: Uri) {
        context.contentResolver.openOutputStream(uri, "wt")?.use {
            it.write(BackupCodec.encode(library.data.value).toByteArray())
        } ?: throw IOException("Couldn't open that file")
    }

    /** Reads a backup file (bounded to 25 MB) and merges it into the library. Returns how many playlists it had. */
    fun restoreFrom(uri: Uri): Int {
        val maxBytes = 25 * 1024 * 1024
        val text = context.contentResolver.openInputStream(uri)?.use { input ->
            val buf = ByteArray(8192)
            val out = java.io.ByteArrayOutputStream()
            var total = 0
            while (true) {
                val n = input.read(buf)
                if (n <= 0) break
                total += n
                if (total > maxBytes) throw IOException("Backup file is too large (max 25 MB)")
                out.write(buf, 0, n)
            }
            out.toString(Charsets.UTF_8.name())
        } ?: throw IOException("Couldn't open that file")
        val incoming = BackupCodec.decode(text)
        library.restore(incoming)
        val merged = library.data.value
        if (merged.autoUpdateCheck) {
            UpdateCheckJobService.schedule(context)
        } else {
            UpdateCheckJobService.cancel(context)
        }
        return incoming.playlists.size
    }

    @RequiresApi(Build.VERSION_CODES.Q)
    private fun writeToDownloads(text: String) {
        val resolver = context.contentResolver
        // keep updating the same file; if it's gone (deleted, or made by an earlier install), make a new one
        val saved = runCatching { Uri.parse(uriFile.readText()) }.getOrNull()
        if (saved != null) {
            val ok = runCatching { resolver.openOutputStream(saved, "wt")?.use { it.write(text.toByteArray()) } != null }
                .getOrDefault(false)
            if (ok) return
        }
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, "velvet-backup.json")
            put(MediaStore.MediaColumns.MIME_TYPE, "application/json")
            put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/VELVET")
        }
        val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values) ?: throw IOException("Can't create backup")
        resolver.openOutputStream(uri, "wt")?.use { it.write(text.toByteArray()) } ?: throw IOException("Can't write backup")
        uriFile.writeText(uri.toString())
    }
}
