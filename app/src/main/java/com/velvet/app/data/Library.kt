package com.velvet.app.data

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.updateAndGet
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.encodeToStream
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.UUID
import com.velvet.app.data.charts.ChartCountries

/** Sound settings: equalizer band levels in millibels, effect strengths 0..1000, loudness gain in millibels. */
@Serializable
data class EqSettings(
    val enabled: Boolean = false,
    val preset: String = "Flat",
    val bands: List<Int> = emptyList(),
    val bandsTen: List<Int> = emptyList(),
    val bass: Int = 0,
    val virtualizer: Int = 0,
    val loudness: Int = 0,
    val ultra: Boolean = false,
    val uhqMode: String = "OFF",
    val lastUhqProfile: String = "BIT_AIR",
    val crossfadeSeconds: Int = 0,
    val crossfadeStyle: String = "SMOOTH",
)

@Serializable
data class SearchRecentItem(
    val key: String,
    val kind: String, // "QUERY", "SONG", "ARTIST", "ALBUM", "PLAYLIST"
    val title: String,
    val subtitle: String = "",
    val thumb: String? = null,
    val song: Song? = null,
    val artist: ArtistRef? = null,
    val album: AlbumRef? = null,
    val query: String? = null,
    val searchedAt: Long = 0L,
)

/**
 * Everything saved on the device. Every field has a default, so older files load into newer
 * versions; bump [version] and migrate in [LibraryStore.load] when a field changes meaning.
 */
@Serializable
data class LibraryData(
    val version: Int = CURRENT_VERSION,
    val liked: List<Song> = emptyList(),
    val playlists: List<Playlist> = emptyList(),
    val albums: List<AlbumRef> = emptyList(),
    val artists: List<ArtistRef> = emptyList(),
    val downloads: List<Song> = emptyList(),
    /** Downloads requested but not finished; resumed on the next start if the app was killed. */
    val pendingDownloads: List<Song> = emptyList(),
    val recent: List<Song> = emptyList(),
    val contextRecents: List<RecentItem> = emptyList(),
    val searches: List<String> = emptyList(),
    val searchRecents: List<SearchRecentItem> = emptyList(),
    val autoplay: Boolean = true,
    val gaplessPlayback: Boolean = true,
    val dataSaver: Boolean = false,
    /** Look lyrics up on LRCLIB automatically (sends title and artist to lrclib.net). */
    val autoLyrics: Boolean = true,
    /** Keep a copy of the library in Download/VELVET so it survives uninstalling. */
    val autoBackup: Boolean = false,
    val eq: EqSettings = EqSettings(),
    val themeId: String = "velvet_aeri",
    val reduceAnimations: Boolean = false,
    val isDarkTheme: Boolean = true,
    val liquidGlassEnabled: Boolean = true,
    val amoledMode: Boolean = true,
    val accentColor: String = "VELVET",
    val fontPreference: String = "SYSTEM",
    val musicLanguages: List<String> = listOf("Hindi", "English"),
    val seekbarStyle: String = "MINIMAL",
    val showPulseWave: Boolean = true,
    val showHomeNowPlayingCard: Boolean = true,
    val pulseVisualizerStyle: String = "FLUID_WAVE",
    val developerOptionsUnlocked: Boolean = false,
    val selfHealingEnabled: Boolean = true,
    val newPlaybackEngine: Boolean = true,
    val jioSaavnAlbumFallback: Boolean = true,
    val includePrereleases: Boolean = false,
    val autoUpdateCheck: Boolean = true,
    val skipNearDuplicatesInShuffle: Boolean = true,
    val queueDragReorderEnabled: Boolean = true,
    val playedGroupIds: List<String> = emptyList(),
    val listenEvents: List<ListenEvent> = emptyList(),
    val onboardingCompleted: Boolean = false,
    val preferredArtists: List<String> = emptyList(),
    val preferredGenres: List<String> = emptyList(),
    val persistedShuffleMode: String = "OFF",
    val shuffleToastShownOnce: Boolean = false,
    val smartShuffleToastShownOnce: Boolean = false,
    val includeSmartShuffleInModes: Boolean = true,
    val allowMixedLanguagesInAutoplay: Boolean = false,
    /** Region used by the Home trending chart; defaults to the device country, then IN. */
    val country: String = ChartCountries.defaultDeviceCountry(),
    val artistLanguageMap: Map<String, com.velvet.app.recommendation.vibe.ArtistLanguageProfile> = emptyMap(),
    val verboseLogging: Boolean = false,
) {
    companion object {
        const val CURRENT_VERSION = 3
    }
}

/** How the library file was found at startup. */
sealed interface LoadResult {
    /** No file yet: first run. */
    data object Missing : LoadResult

    /** Read fine. [fromBackup] when the main file was damaged and the last good copy was used. */
    data class Loaded(val data: LibraryData, val fromBackup: Boolean) : LoadResult

    /** Unreadable, with no usable backup. The damaged file was kept as [quarantined]. */
    data class Failed(val quarantined: File?, val reason: String) : LoadResult
}

/** Cover refs are file names inside covers/, never paths (a restored backup may be crafted). */
internal fun isValidCoverRef(ref: String?): Boolean {
    if (ref.isNullOrBlank() || ref == "." || ref == "..") return false
    if (ref.contains('/') || ref.contains('\\')) return false
    return File(ref).name == ref
}

internal fun sanitizeCoverRef(ref: String?): String? = ref.takeIf(::isValidCoverRef)

/**
 * Reads and writes `library.json` safely: a damaged file is never treated as an empty library,
 * it is copied aside and the last successfully loaded copy (`library.json.bak`) is used instead.
 * Writes go to a temp file that is synced to disk before it replaces the real one.
 */
class LibraryStore(private val dir: File) {
    private val file = File(dir, "library.json")
    private val backup = File(dir, "library.json.bak")
    private val json = Json { ignoreUnknownKeys = true }

    fun load(): LoadResult {
        if (!file.exists()) {
            // a crash between deleting and renaming could leave only the backup
            return parse(backup)?.let { LoadResult.Loaded(it, fromBackup = true) } ?: LoadResult.Missing
        }
        val main = parse(file)
        if (main != null) {
            syncBackupIfChanged()
            return LoadResult.Loaded(main, fromBackup = false)
        }
        val quarantined = runCatching {
            File(dir, "library.json.corrupt-${System.currentTimeMillis()}").also { file.copyTo(it) }
        }.getOrNull()
        val fromBackup = parse(backup)
        return if (fromBackup != null) LoadResult.Loaded(fromBackup, fromBackup = true)
        else LoadResult.Failed(quarantined, "library.json could not be read")
    }

    /** Copies library.json to .bak only when length or lastModified differs. Returns true if copied. */
    fun backupFileExistsForTest(): Boolean = backup.exists()

    fun syncBackupIfChanged(): Boolean {
        if (!file.exists()) return false
        val same = backup.exists() &&
            backup.length() == file.length() &&
            backup.lastModified() == file.lastModified()
        if (same) return false
        return runCatching {
            val tmpBak = File(dir, "library.json.bak.tmp")
            file.copyTo(tmpBak, overwrite = true)
            try {
                Files.move(
                    tmpBak.toPath(),
                    backup.toPath(),
                    StandardCopyOption.REPLACE_EXISTING,
                    StandardCopyOption.ATOMIC_MOVE,
                )
            } catch (_: Exception) {
                tmpBak.copyTo(backup, overwrite = true)
                tmpBak.delete()
            }
            backup.setLastModified(file.lastModified())
            true
        }.getOrDefault(false)
    }

    /** Writes [data]; throws on failure so the caller can retry and report. */
    @OptIn(kotlinx.serialization.ExperimentalSerializationApi::class)
    fun save(
        data: LibraryData,
        atomicMove: (File, File) -> Unit = ::defaultAtomicMove,
    ) {
        val tmp = File(dir, "library.json.tmp")
        FileOutputStream(tmp).use { out ->
            json.encodeToStream(LibraryData.serializer(), data, out)
            out.flush()
            runCatching { out.fd.sync() }
        }
        try {
            atomicMove(tmp, file)
        } catch (_: Exception) {
            // Never delete the target before copy succeeds; copy tmp over file atomically-safe.
            tmp.copyTo(file, overwrite = true)
            tmp.delete()
        }
    }

    private fun defaultAtomicMove(src: File, dst: File) {
        Files.move(
            src.toPath(),
            dst.toPath(),
            StandardCopyOption.REPLACE_EXISTING,
            StandardCopyOption.ATOMIC_MOVE,
        )
    }

    private fun parse(f: File): LibraryData? = runCatching {
        if (!f.exists()) return null
        migrate(json.decodeFromString<LibraryData>(f.readText()))
    }.getOrNull()

    // version 1 files had no version field (decoded as the default); version 3 defaults queue drag handles ON
    private fun migrate(data: LibraryData): LibraryData {
        var current = if (data.version < LibraryData.CURRENT_VERSION) {
            data.copy(
                version = LibraryData.CURRENT_VERSION,
                queueDragReorderEnabled = if (data.version < 3) true else data.queueDragReorderEnabled,
            )
        } else {
            data
        }
        val coversDir = File(dir, "covers")
        val migratedPlaylists = current.playlists.map { p ->
            var pl = p
            // 1. Ensure entries are populated from legacy songs if missing
            if (pl.entries.isEmpty() && pl.songs.isNotEmpty()) {
                val entries = pl.songs.mapIndexed { i, s ->
                    PlaylistEntry(entryId = "${pl.id}_legacy_${i}_${s.id}", song = s, addedAt = 0L)
                }
                pl = pl.copy(entries = entries, songs = entries.map { it.song })
            } else if (pl.entries.isNotEmpty() && pl.songs.isEmpty()) {
                pl = pl.copy(songs = pl.entries.map { it.song })
            }
            // 2. Ensure createdAt / addedAt consistency
            if (pl.createdAt == 0L && pl.addedAt > 0L) {
                pl = pl.copy(createdAt = pl.addedAt)
            } else if (pl.addedAt == 0L && pl.createdAt > 0L) {
                pl = pl.copy(addedAt = pl.createdAt)
            }
            // 3. Migrate legacy customCover string if coverMode is AUTO and coverRef is null
            if (pl.coverMode == CoverMode.AUTO && pl.coverRef == null && pl.customCover != null) {
                val legacy = pl.customCover
                pl = when {
                    legacy.startsWith("preset:") -> {
                        pl.copy(coverMode = CoverMode.PRESET, coverRef = legacy.removePrefix("preset:"))
                    }
                    legacy.startsWith("file://") || legacy.startsWith("/") -> {
                        val fileName = File(legacy.removePrefix("file://")).name
                        pl.copy(coverMode = CoverMode.CUSTOM_IMAGE, coverRef = fileName)
                    }
                    else -> {
                        pl.copy(coverMode = CoverMode.TRACK_ART, coverRef = legacy)
                    }
                }
            }
            // 4. If custom image file does not exist on disk, silently fall back to AUTO
            if (pl.coverMode == CoverMode.CUSTOM_IMAGE) {
                val fileName = pl.coverRef
                val file = fileName?.let { ref -> if (isValidCoverRef(ref)) File(coversDir, ref) else null }
                if (file == null || !file.exists() || file.length() == 0L) {
                    pl = pl.copy(coverMode = CoverMode.AUTO, coverRef = null, customCover = null)
                }
            }
            pl
        }
        current = current.copy(playlists = migratedPlaylists)

        if (current.contextRecents.isEmpty() && current.recent.isNotEmpty()) {
            val migrated = ContextRecentsManager.migrateOldFormat(current.recent, current.playlists)
            if (migrated.isNotEmpty()) {
                current = current.copy(contextRecents = migrated)
            }
        }
        return current.copy(
            contextRecents = ContextRecentsManager.filterDeletedPlaylists(current.contextRecents, current.playlists)
                .filterNot { it.type == RecentType.REMOTE_PLAYLIST && (it.id.startsWith("mood:") || it.id.startsWith("genre:")) },
        )
    }
}

/** Internal callback actions forwarded to recommendation event instrumentation without blocking storage. */
sealed interface LibraryActionHook {
    data class LikeToggled(val song: Song, val isNowLiked: Boolean) : LibraryActionHook
    data class PlaylistSongChanged(val playlistId: String, val song: Song, val added: Boolean) : LibraryActionHook
    data object SearchesCleared : LibraryActionHook
    data object ListenEventsCleared : LibraryActionHook
}

/** Everything the user saves. State changes are immediate; disk writes are batched in the background. */
class Library(dir: File) {
    private val store = LibraryStore(dir)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val saveSignals = Channel<Unit>(Channel.CONFLATED)

    @Volatile
    var onRecommendationAction: ((LibraryActionHook) -> Unit)? = null

    val loadResult: LoadResult = store.load()

    /** False after a failed load: then nothing may be deleted on the library's word (e.g. downloads). */
    val loadedCleanly: Boolean = loadResult !is LoadResult.Failed

    /** True only when library.json itself loaded; a stale .bak recovery must not authorize file deletion. */
    val trustedForFileCleanup: Boolean = loadResult is LoadResult.Loaded && !loadResult.fromBackup

    private val _data = MutableStateFlow(
        when (loadResult) {
            is LoadResult.Loaded -> loadResult.data
            else -> LibraryData()
        }
    )
    val data: StateFlow<LibraryData> = _data

    private val _saveError = MutableStateFlow<String?>(null)

    /** Set when the library couldn't be written after retries. */
    val saveError: StateFlow<String?> = _saveError

    // id sets so long song lists can check "liked?" / "downloaded?" cheaply
    val likedIds: StateFlow<Set<String>> =
        _data.map { it.liked }
            .distinctUntilChanged()
            .map { list -> list.mapTo(HashSet()) { it.id } }
            .stateIn(scope, SharingStarted.Eagerly, emptySet())
    val downloadedIds: StateFlow<Set<String>> =
        _data.map { it.downloads }
            .distinctUntilChanged()
            .map { list -> list.mapTo(HashSet()) { it.id } }
            .stateIn(scope, SharingStarted.Eagerly, emptySet())

    @Volatile
    private var pendingUrgentSave: Boolean = false
    private val urgentSaveSignals = Channel<Unit>(Channel.CONFLATED)

    init {
        com.velvet.app.recommendation.vibe.ArtistLanguageRegistry.setDeviceMap(_data.value.artistLanguageMap)
        com.velvet.app.diagnostics.DiagnosticsLogger.verboseLoggingEnabled = _data.value.verboseLogging
        // one writer: rapid changes (EQ sliders, likes) collapse into a single write of the latest state
        scope.launch {
            for (signal in saveSignals) {
                if (pendingUrgentSave) {
                    pendingUrgentSave = false
                    delay(SAVE_COALESCE_MS)
                } else {
                    // Allow a later urgent mutation to cut short the 5s non-critical coalesce window
                    val escalated = kotlinx.coroutines.withTimeoutOrNull(SAVE_COALESCE_NON_CRITICAL_MS) {
                        urgentSaveSignals.receive()
                        true
                    } ?: false
                    if (escalated) {
                        pendingUrgentSave = false
                        delay(SAVE_COALESCE_MS)
                    }
                }
                writeWithRetry()
            }
        }
    }

    // ---------------------------------------------------------------- liked songs

    fun isLiked(id: String) = _data.value.liked.any { it.id == id }

    fun toggleLike(song: Song) {
        var nowLiked = false
        update { d ->
            val exists = d.liked.any { it.id == song.id }
            nowLiked = !exists
            if (exists) d.copy(liked = d.liked.filterNot { it.id == song.id })
            else d.copy(liked = listOf(song) + d.liked)
        }
        onRecommendationAction?.invoke(LibraryActionHook.LikeToggled(song, nowLiked))
    }

    // ---------------------------------------------------------------- playlists

    val coversDir: File = File(dir, "covers").apply { mkdirs() }

    fun deleteCoverFile(fileName: String?) {
        fileName?.let { ref ->
            if (isValidCoverRef(ref)) {
                runCatching {
                    val f = File(coversDir, ref)
                    if (f.exists()) f.delete()
                }
            }
        }
    }

    fun createPlaylist(name: String, songs: List<Song> = emptyList()): String {
        val id = UUID.randomUUID().toString()
        val entries = songs.mapIndexed { i, s ->
            PlaylistEntry(entryId = UUID.randomUUID().toString(), song = s, addedAt = now())
        }
        val playlist = Playlist(
            id = id,
            name = name.trim(),
            songs = songs,
            entries = entries,
            createdAt = now(),
            addedAt = now(),
            updatedAt = now(),
            coverMode = CoverMode.AUTO,
            sortKey = SortKey.CUSTOM,
            sortDirection = SortDirection.ASC,
        )
        update { it.copy(playlists = listOf(playlist) + it.playlists) }
        songs.forEach { song ->
            onRecommendationAction?.invoke(LibraryActionHook.PlaylistSongChanged(id, song, added = true))
        }
        return id
    }

    fun duplicatePlaylist(id: String): String? {
        val original = _data.value.playlists.find { it.id == id } ?: return null
        val newId = UUID.randomUUID().toString()
        val newName = "${original.name} (Copy)"
        val copiedEntries = original.resolvedEntries().map {
            it.copy(entryId = UUID.randomUUID().toString(), addedAt = now())
        }
        val originalRef = if (original.coverMode == CoverMode.CUSTOM_IMAGE) sanitizeCoverRef(original.coverRef) else original.coverRef
        var newCoverRef = originalRef
        if (original.coverMode == CoverMode.CUSTOM_IMAGE && originalRef != null) {
            val origFile = File(coversDir, originalRef)
            if (origFile.exists()) {
                val copyFileName = "${newId}_${now()}.jpg"
                origFile.copyTo(File(coversDir, copyFileName), overwrite = true)
                newCoverRef = copyFileName
            }
        }
        val invalidCustomCover = original.coverMode == CoverMode.CUSTOM_IMAGE && originalRef == null
        val copy = original.copy(
            id = newId,
            name = newName,
            entries = copiedEntries,
            songs = copiedEntries.map { it.song },
            createdAt = now(),
            addedAt = now(),
            updatedAt = now(),
            playCount = 0L,
            lastPlayedAt = 0L,
            coverMode = if (invalidCustomCover) CoverMode.AUTO else original.coverMode,
            coverRef = newCoverRef,
            customCover = when {
                invalidCustomCover -> null
                original.coverMode == CoverMode.CUSTOM_IMAGE -> newCoverRef?.let { "file://${File(coversDir, it).absolutePath}" }
                else -> original.customCover
            },
        )
        update { it.copy(playlists = listOf(copy) + it.playlists) }
        return newId
    }

    fun renamePlaylist(id: String, name: String) = updatePlaylist(id) { it.copy(name = name.trim()) }

    fun updatePlaylistDetails(id: String, name: String, description: String? = null) = updatePlaylist(id) {
        it.copy(name = name.trim(), description = description?.trim()?.ifEmpty { null })
    }

    fun setPlaylistCover(id: String, mode: CoverMode, ref: String?) = updatePlaylist(id) { p ->
        if (p.coverMode == CoverMode.CUSTOM_IMAGE && p.coverRef != null && p.coverRef != ref) {
            deleteCoverFile(p.coverRef)
        }
        val needsRef = mode != CoverMode.AUTO
        val safeRef = if (needsRef) {
            when (mode) {
                CoverMode.CUSTOM_IMAGE -> sanitizeCoverRef(ref)
                CoverMode.PRESET -> ref?.trim()?.toIntOrNull()?.toString()
                CoverMode.TRACK_ART -> ref?.trim()?.takeIf {
                    it.isNotBlank() &&
                        (it.startsWith("https://") || it.startsWith("http://") || isValidCoverRef(it))
                }
                CoverMode.AUTO -> null
            }
        } else {
            null
        }
        val safeMode = if (needsRef && safeRef == null) CoverMode.AUTO else mode
        val legacy = when (safeMode) {
            CoverMode.PRESET -> "preset:$safeRef"
            CoverMode.CUSTOM_IMAGE -> safeRef?.let { "file://${File(coversDir, it).absolutePath}" }
            CoverMode.TRACK_ART -> safeRef
            CoverMode.AUTO -> null
        }
        p.copy(coverMode = safeMode, coverRef = safeRef, customCover = legacy)
    }

    fun revertPlaylistCover(id: String) = updatePlaylist(id) { p ->
        if (p.coverMode == CoverMode.CUSTOM_IMAGE && p.coverRef != null) {
            deleteCoverFile(p.coverRef)
        }
        p.copy(coverMode = CoverMode.AUTO, coverRef = null, customCover = null)
    }

    fun setPlaylistCover(id: String, cover: String?) = updatePlaylist(id) { p ->
        if (cover == null) {
            if (p.coverMode == CoverMode.CUSTOM_IMAGE && p.coverRef != null) {
                deleteCoverFile(p.coverRef)
            }
            p.copy(coverMode = CoverMode.AUTO, coverRef = null, customCover = null)
        } else if (cover.startsWith("preset:")) {
            if (p.coverMode == CoverMode.CUSTOM_IMAGE && p.coverRef != null) {
                deleteCoverFile(p.coverRef)
            }
            val presetId = cover.removePrefix("preset:")
            p.copy(coverMode = CoverMode.PRESET, coverRef = presetId, customCover = cover)
        } else if (cover.startsWith("file://") || cover.startsWith("/")) {
            val fileName = File(cover.removePrefix("file://")).name
            p.copy(coverMode = CoverMode.CUSTOM_IMAGE, coverRef = fileName, customCover = cover)
        } else {
            p.copy(coverMode = CoverMode.TRACK_ART, coverRef = cover, customCover = cover)
        }
    }

    fun setPlaylistSort(id: String, key: SortKey, direction: SortDirection) = updatePlaylist(id) { p ->
        p.copy(sortKey = key, sortDirection = direction)
    }

    fun savePlaylistOrder(id: String, reordered: List<PlaylistEntry>) = updatePlaylist(id) { p ->
        p.copy(
            entries = reordered,
            songs = reordered.map { it.song },
            sortKey = SortKey.CUSTOM,
            sortDirection = SortDirection.ASC,
        )
    }

    fun deletePlaylist(id: String) {
        val target = _data.value.playlists.find { it.id == id }
        if (target != null && target.coverMode == CoverMode.CUSTOM_IMAGE && target.coverRef != null) {
            deleteCoverFile(target.coverRef)
        }
        update { d ->
            d.copy(
                playlists = d.playlists.filterNot { it.id == id },
                contextRecents = d.contextRecents.filterNot { it.type == RecentType.LOCAL_PLAYLIST && it.id == id },
            )
        }
    }

    internal fun recordPlaylistPlay(id: String) = update { d ->
        d.copy(playlists = d.playlists.map { playlist ->
            if (playlist.id == id) playlist.copy(playCount = playlist.playCount + 1, lastPlayedAt = now()) else playlist
        })
    }

    fun addToPlaylist(playlistId: String, song: Song) {
        updatePlaylist(playlistId) { p ->
            val newEntry = PlaylistEntry(entryId = UUID.randomUUID().toString(), song = song, addedAt = now())
            val entries = p.resolvedEntries() + newEntry
            p.copy(entries = entries, songs = entries.map { it.song })
        }
        onRecommendationAction?.invoke(LibraryActionHook.PlaylistSongChanged(playlistId, song, added = true))
    }

    fun removeEntryFromPlaylist(playlistId: String, entryId: String) {
        var removedSong: Song? = null
        updatePlaylist(playlistId) { p ->
            val existing = p.resolvedEntries()
            removedSong = existing.find { it.entryId == entryId }?.song
            val entries = existing.filterNot { it.entryId == entryId }
            p.copy(entries = entries, songs = entries.map { it.song })
        }
        removedSong?.let {
            onRecommendationAction?.invoke(LibraryActionHook.PlaylistSongChanged(playlistId, it, added = false))
        }
    }

    fun removeFromPlaylist(playlistId: String, songId: String) {
        var removedSong: Song? = null
        updatePlaylist(playlistId) { p ->
            val existing = p.resolvedEntries()
            removedSong = existing.find { it.song.id == songId }?.song
            val entries = existing.filterNot { it.song.id == songId }
            p.copy(entries = entries, songs = entries.map { it.song })
        }
        removedSong?.let {
            onRecommendationAction?.invoke(LibraryActionHook.PlaylistSongChanged(playlistId, it, added = false))
        }
    }

    fun moveInPlaylist(playlistId: String, from: Int, to: Int) = updatePlaylist(playlistId) { p ->
        val entries = p.resolvedEntries().toMutableList()
        if (from !in entries.indices || to !in entries.indices) return@updatePlaylist p
        entries.add(to, entries.removeAt(from))
        p.copy(entries = entries, songs = entries.map { it.song })
    }

    private fun updatePlaylist(id: String, change: (Playlist) -> Playlist) = update { d ->
        var updatedPlaylist: Playlist? = null
        val updatedPlaylists = d.playlists.map {
            if (it.id == id) {
                val updated = change(it).copy(updatedAt = now())
                updatedPlaylist = updated
                updated
            } else it
        }
        val updatedRecents = if (updatedPlaylist != null) {
            d.contextRecents.map { item ->
                if (item.type == RecentType.LOCAL_PLAYLIST && item.id == id) {
                    val p = updatedPlaylist
                    val coverUrl = when (p.coverMode) {
                        CoverMode.CUSTOM_IMAGE -> p.coverRef?.let { ref ->
                            if (isValidCoverRef(ref)) "file://${File(coversDir, ref).absolutePath}" else null
                        }
                        CoverMode.PRESET -> p.customCover ?: "preset:${p.coverRef}"
                        CoverMode.TRACK_ART -> p.songs.find { it.id == p.coverRef }?.thumb ?: p.songs.firstOrNull()?.thumb
                        CoverMode.AUTO -> p.songs.firstOrNull()?.thumb
                    } ?: p.customCover ?: p.songs.firstOrNull()?.thumb
                    item.copy(
                        title = p.name,
                        artworkUrl = coverUrl,
                    )
                } else item
            }
        } else d.contextRecents
        d.copy(playlists = updatedPlaylists, contextRecents = updatedRecents)
    }

    // ---------------------------------------------------------------- albums & artists

    fun isAlbumSaved(url: String) = _data.value.albums.any { it.url == url }

    fun toggleAlbum(album: AlbumRef) = update { d ->
        if (d.albums.any { it.url == album.url }) d.copy(albums = d.albums.filterNot { it.url == album.url })
        else d.copy(albums = listOf(album.copy(addedAt = now())) + d.albums)
    }

    fun isFollowing(url: String) = _data.value.artists.any { it.url == url }

    fun toggleFollow(artist: ArtistRef) = update { d ->
        if (d.artists.any { it.url == artist.url }) d.copy(artists = d.artists.filterNot { it.url == artist.url })
        else d.copy(artists = listOf(artist.copy(addedAt = now())) + d.artists)
    }

    // ---------------------------------------------------------------- history & downloads

    fun addRecent(song: Song) = update(urgent = false) { d ->
        val existingThumb = d.recent.firstOrNull { it.id == song.id }?.thumb
        val merged = when {
            !song.thumb.isNullOrBlank() -> song
            !existingThumb.isNullOrBlank() -> song.copy(thumb = existingThumb)
            isValidVideoId(song.id) -> song.copy(thumb = "https://i.ytimg.com/vi/${song.id}/hqdefault.jpg")
            else -> song
        }
        d.copy(recent = (listOf(merged) + d.recent.filterNot { it.id == song.id }).take(MAX_RECENT))
    }

    fun clearRecent() = update { it.copy(recent = emptyList()) }

    fun addContextRecent(context: PlaybackContext) = update { d ->
        // Never record synthetic un-openable mood:/genre: browse hub IDs in Recently Played;
        // real songs & real albums/playlists are tracked directly with their own artwork.
        if (context.type == RecentType.REMOTE_PLAYLIST && (context.id.startsWith("mood:") || context.id.startsWith("genre:"))) {
            return@update d
        }
        val updatedContextRecents = ContextRecentsManager.record(d.contextRecents, context, now())
        if (context.type == RecentType.LOCAL_PLAYLIST) {
            d.copy(
                contextRecents = updatedContextRecents,
                playlists = d.playlists.map { p ->
                    if (p.id == context.id) p.copy(lastPlayedAt = now(), playCount = p.playCount + 1) else p
                },
            )
        } else {
            d.copy(contextRecents = updatedContextRecents)
        }
    }

    fun removeContextRecent(id: String, type: RecentType) = update { d ->
        d.copy(contextRecents = ContextRecentsManager.remove(d.contextRecents, id, type))
    }

    fun clearContextRecents() = update { it.copy(contextRecents = emptyList()) }

    fun addSearch(query: String) = update { d ->
        val q = query.trim()
        if (q.isBlank()) return@update d
        val item = SearchRecentItem(
            key = "query:${q.lowercase()}",
            kind = "QUERY",
            title = q,
            query = q,
            searchedAt = now(),
        )
        d.copy(
            searches = (listOf(q) + d.searches.filterNot { it.equals(q, ignoreCase = true) }).take(MAX_SEARCHES),
            searchRecents = (listOf(item) + d.searchRecents.filterNot { it.key == item.key }).take(MAX_SEARCH_RECENTS),
        )
    }

    fun addSearchRecent(item: SearchRecentItem) = update { d ->
        if (item.key.isBlank() || item.title.isBlank()) return@update d
        val stamped = item.copy(searchedAt = now())
        d.copy(
            searchRecents = (listOf(stamped) + d.searchRecents.filterNot { it.key == stamped.key }).take(MAX_SEARCH_RECENTS),
        )
    }

    fun removeSearchRecent(key: String) = update { d ->
        val queryTitle = d.searchRecents.firstOrNull { it.key == key && it.kind == "QUERY" }?.query
        d.copy(
            searchRecents = d.searchRecents.filterNot { it.key == key },
            searches = if (queryTitle != null) d.searches.filterNot { it.equals(queryTitle, ignoreCase = true) } else d.searches,
        )
    }

    fun removeSearch(query: String) = update { d ->
        val qKey = "query:${query.trim().lowercase()}"
        d.copy(
            searches = d.searches - query,
            searchRecents = d.searchRecents.filterNot { it.key == qKey },
        )
    }

    fun clearSearches() {
        update { it.copy(searches = emptyList(), searchRecents = emptyList()) }
        onRecommendationAction?.invoke(LibraryActionHook.SearchesCleared)
    }

    fun addPendingDownload(song: Song) = update { d ->
        if (d.pendingDownloads.any { it.id == song.id }) d else d.copy(pendingDownloads = d.pendingDownloads + song)
    }

    fun removePendingDownload(id: String) = update { d -> d.copy(pendingDownloads = d.pendingDownloads.filterNot { it.id == id }) }

    /** Marks a download finished: one state change, so it can't be both pending and done. */
    fun completeDownload(song: Song) = update { d ->
        d.copy(
            downloads = listOf(song) + d.downloads.filterNot { it.id == song.id },
            pendingDownloads = d.pendingDownloads.filterNot { it.id == song.id },
        )
    }

    fun removeDownload(id: String) = update { d ->
        d.copy(downloads = d.downloads.filterNot { it.id == id }, pendingDownloads = d.pendingDownloads.filterNot { it.id == id })
    }

    // ---------------------------------------------------------------- settings

    fun setAutoplay(enabled: Boolean) = update { it.copy(autoplay = enabled) }

    fun setIncludeSmartShuffleInModes(enabled: Boolean) = update { it.copy(includeSmartShuffleInModes = enabled) }

    fun setGaplessPlayback(enabled: Boolean) = update { it.copy(gaplessPlayback = enabled) }

    fun setCrossfade(seconds: Int, style: String? = null) = update { current ->
        val clamped = seconds.coerceIn(0, 12)
        val nextStyle = style?.takeIf { it.isNotBlank() } ?: current.eq.crossfadeStyle
        current.copy(eq = current.eq.copy(crossfadeSeconds = clamped, crossfadeStyle = nextStyle))
    }

    fun setQueueDragReorderEnabled(enabled: Boolean) = update { it.copy(queueDragReorderEnabled = enabled) }

    fun setDarkTheme(dark: Boolean) = update { it.copy(isDarkTheme = dark) }

    fun setLiquidGlassEnabled(enabled: Boolean) = update { it.copy(liquidGlassEnabled = enabled) }

    fun setAmoledMode(amoled: Boolean) = update { it.copy(amoledMode = amoled) }

    fun setThemeId(id: String) = update {
        val preset = com.velvet.app.ui.VelvetThemes.find(id)
        it.copy(
            themeId = preset.id,
            isDarkTheme = preset.isDark,
            accentColor = preset.accentHex,
        )
    }

    fun setReduceAnimations(enabled: Boolean) = update { it.copy(reduceAnimations = enabled) }

    fun setAccentColor(accent: String) = update { it.copy(accentColor = accent) }

    fun setFontPreference(font: String) = update { it.copy(fontPreference = font) }

    fun setMusicLanguages(languages: List<String>) = update { it.copy(musicLanguages = languages) }

    fun setCountry(country: String) = update { current ->
        val normalized = ChartCountries.normalize(country, fallback = current.country)
        if (current.country == normalized) current else current.copy(country = normalized)
    }

    fun setAllowMixedLanguagesInAutoplay(enabled: Boolean) = update {
        it.copy(allowMixedLanguagesInAutoplay = enabled)
    }

    fun updateArtistLanguageMap(profiles: Map<String, com.velvet.app.recommendation.vibe.ArtistLanguageProfile>) {
        if (sameArtistLanguageSemantics(profiles, _data.value.artistLanguageMap)) return
        com.velvet.app.recommendation.vibe.ArtistLanguageRegistry.setDeviceMap(profiles)
        update(urgent = false) { it.copy(artistLanguageMap = profiles) }
    }

    private fun sameArtistLanguageSemantics(
        a: Map<String, com.velvet.app.recommendation.vibe.ArtistLanguageProfile>,
        b: Map<String, com.velvet.app.recommendation.vibe.ArtistLanguageProfile>,
    ): Boolean {
        if (a.size != b.size) return false
        for ((k, pa) in a) {
            val pb = b[k] ?: return false
            if (pa.sampleCount != pb.sampleCount ||
                pa.languageWeights != pb.languageWeights ||
                pa.genreWeights != pb.genreWeights ||
                pa.eraBuckets != pb.eraBuckets
            ) return false
        }
        return true
    }

    fun completeOnboarding(
        languages: List<String>,
        artists: List<ArtistRef>,
        genres: List<String>,
    ) {
        val cleanedLangs = languages.map { it.trim() }.filter { it.isNotBlank() }.distinct().ifEmpty { listOf("Hindi", "English") }
        val cleanedArtists = artists.map { it.name.trim() }.filter { it.isNotBlank() }.distinct()
        val cleanedGenres = genres.map { it.trim() }.filter { it.isNotBlank() }.distinct()
        update { d ->
            val existingUrls = d.artists.map { it.url }.toSet()
            val now = System.currentTimeMillis()
            val addedArtistRefs = artists
                .filter { it.url.isNotBlank() && it.name.isNotBlank() && it.url !in existingUrls }
                .map { if (it.addedAt <= 0L) it.copy(addedAt = now) else it }
            d.copy(
                musicLanguages = cleanedLangs,
                preferredArtists = cleanedArtists,
                preferredGenres = cleanedGenres,
                artists = d.artists + addedArtistRefs,
                onboardingCompleted = true,
            )
        }
    }

    fun reopenOnboarding() = update { it.copy(onboardingCompleted = false) }

    fun setPersistedShuffleMode(mode: String) = update {
        val normalized = when (mode.uppercase()) {
            "STANDARD", "SMART" -> mode.uppercase()
            else -> "OFF"
        }
        if (it.persistedShuffleMode == normalized) it else it.copy(persistedShuffleMode = normalized)
    }

    fun markShuffleToastShown() = update {
        if (it.shuffleToastShownOnce) it else it.copy(shuffleToastShownOnce = true)
    }

    fun markSmartShuffleToastShown() = update {
        if (it.smartShuffleToastShownOnce) it else it.copy(smartShuffleToastShownOnce = true)
    }

    fun setSeekbarStyle(style: String) = update { it.copy(seekbarStyle = style) }

    fun setShowPulseWave(enabled: Boolean) = update { it.copy(showPulseWave = enabled) }
    fun setShowHomeNowPlayingCard(enabled: Boolean) = update { it.copy(showHomeNowPlayingCard = enabled) }

    fun setPulseVisualizerStyle(style: String) = update { it.copy(pulseVisualizerStyle = style) }

    fun setDeveloperOptions(unlocked: Boolean) = update { it.copy(developerOptionsUnlocked = unlocked) }

    fun setSelfHealing(enabled: Boolean) = update { it.copy(selfHealingEnabled = enabled) }

    fun setNewPlaybackEngine(enabled: Boolean) = update { it.copy(newPlaybackEngine = enabled) }

    fun setJioSaavnAlbumFallback(enabled: Boolean) = update { it.copy(jioSaavnAlbumFallback = enabled) }

    fun setIncludePrereleases(include: Boolean) = update { it.copy(includePrereleases = include) }

    fun setAutoUpdateCheck(enabled: Boolean) = update { it.copy(autoUpdateCheck = enabled) }

    fun setSkipNearDuplicatesInShuffle(enabled: Boolean) = update { it.copy(skipNearDuplicatesInShuffle = enabled) }

    fun recordListenEvent(event: ListenEvent) = update(urgent = false) { current ->
        val now = now()
        val retentionCutoff = now - (180L * 24 * 60 * 60 * 1000L) // 180 days
        val prunedEvents = (current.listenEvents.filter { it.startedAt >= retentionCutoff } + event)
            .takeLast(3_000)

        val updatedGroupIds = (listOf(event.songGroupId) + current.playedGroupIds.filter { it != event.songGroupId })
            .take(200)

        current.copy(
            listenEvents = prunedEvents,
            playedGroupIds = updatedGroupIds,
        )
    }

    fun clearListenEvents() {
        update { it.copy(listenEvents = emptyList(), playedGroupIds = emptyList()) }
        onRecommendationAction?.invoke(LibraryActionHook.ListenEventsCleared)
    }

    fun setPlaylistSongs(playlistId: String, songs: List<Song>) = updatePlaylist(playlistId) { p ->
        val entries = songs.mapIndexed { i, s ->
            PlaylistEntry(entryId = UUID.randomUUID().toString(), song = s, addedAt = now())
        }
        p.copy(entries = entries, songs = songs)
    }

    fun setPlaylistEntries(playlistId: String, entries: List<PlaylistEntry>) = updatePlaylist(playlistId) { p ->
        p.copy(entries = entries, songs = entries.map { it.song })
    }

    fun setDataSaver(enabled: Boolean) = update { it.copy(dataSaver = enabled) }

    fun setAutoLyrics(enabled: Boolean) = update { it.copy(autoLyrics = enabled) }

    fun updateEq(change: (EqSettings) -> EqSettings) = update { it.copy(eq = change(it.eq)) }

    fun setAutoBackup(enabled: Boolean) = update { it.copy(autoBackup = enabled) }

    fun setVerboseLogging(enabled: Boolean) {
        com.velvet.app.diagnostics.DiagnosticsLogger.verboseLoggingEnabled = enabled
        update { it.copy(verboseLogging = enabled) }
    }

    /** Merges a restored backup into the library (nothing already here is lost). */
    fun restore(incoming: LibraryData) = update { mergeLibraries(it, incoming) }

    /** Saves an imported playlist; returns its id. */
    fun importPlaylist(name: String, songs: List<Song>): String = createPlaylist(name, songs.distinctBy { it.id })

    // ---------------------------------------------------------------- storage

    private fun update(urgent: Boolean = true, change: (LibraryData) -> LibraryData) {
        val next = _data.updateAndGet(change)
        com.velvet.app.recommendation.vibe.ArtistLanguageRegistry.setDeviceMap(next.artistLanguageMap)
        if (urgent) {
            pendingUrgentSave = true
            urgentSaveSignals.trySend(Unit)
        }
        saveSignals.trySend(Unit)
    }

    /** Writes the latest state now (blocking). For tests and for shutdown paths. */
    fun flushBlocking() = writeOnce()

    private suspend fun writeWithRetry() {
        repeat(SAVE_ATTEMPTS) { attempt ->
            if (writeOnce()) return
            delay(200L shl attempt)
        }
    }

    private fun writeOnce(): Boolean = try {
        store.save(_data.value)
        _saveError.value = null
        true
    } catch (e: Exception) {
        _saveError.value = e.message ?: "Couldn't save your library"
        false
    }

    private fun now() = System.currentTimeMillis()

    companion object {
        private const val MAX_RECENT = 100
        private const val MAX_SEARCHES = 15
        private const val MAX_SEARCH_RECENTS = 20
        private const val SAVE_COALESCE_MS = 450L
        private const val SAVE_COALESCE_NON_CRITICAL_MS = 5_000L
        private const val SAVE_ATTEMPTS = 3
    }
}
