package com.velvet.app.ui

import android.Manifest
import android.annotation.SuppressLint
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Star
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.RadioButtonDefaults
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.TextButton
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.sp

import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.ui.graphics.luminance
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.ui.text.font.FontFamily
import com.velvet.app.BuildConfig
import com.velvet.app.VelvetApp
import com.velvet.app.data.AppUpdateState
import com.velvet.app.data.AppUpdater
import com.velvet.app.data.charts.ChartCountries
import com.velvet.app.data.ReleaseCheck
import com.velvet.app.data.SemVer
import com.velvet.app.data.UPSTREAM_RELEASES_URL
import com.velvet.app.data.UpdateInfo
import com.velvet.app.data.UpdateInstallResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal sealed interface ManualUpdateOutcome {
    data object ShowUpdateDialog : ManualUpdateOutcome
    data class ShowToast(val message: String) : ManualUpdateOutcome
}

internal fun resolveManualUpdateOutcome(
    info: UpdateInfo,
    formattedVersion: String,
): ManualUpdateOutcome = when {
    info.hasAppUpdate -> ManualUpdateOutcome.ShowUpdateDialog
    info.isOffline -> ManualUpdateOutcome.ShowToast(
        info.errorMessage ?: "Offline: Check your internet connection",
    )
    info.isRateLimited -> ManualUpdateOutcome.ShowToast(
        info.errorMessage ?: "GitHub API rate limit reached.",
    )
    info.appUpdateState is AppUpdateState.Error -> ManualUpdateOutcome.ShowToast(
        info.errorMessage ?: "Couldn't check for updates. Try again.",
    )
    else -> ManualUpdateOutcome.ShowToast("You're on the latest version ($formattedVersion)")
}

/** Keeps the pure tap counter plus the timestamp needed to restore its idle timeout. */
internal class SavedVersionTapCounter(
    val counter: VersionTapCounter = VersionTapCounter(),
    var lastTapTimestampMs: Long = 0L,
) {
    fun onVersionTapped(currentTimeMs: Long, isAlreadyUnlocked: Boolean): VersionTapEvent {
        lastTapTimestampMs = currentTimeMs
        return counter.onVersionTapped(currentTimeMs, isAlreadyUnlocked)
    }
}

internal fun encodeSavedVersionTapCounter(state: SavedVersionTapCounter): String =
    "${state.counter.currentTapCount}|${state.lastTapTimestampMs}"

internal val SavedVersionTapCounterSaver = Saver<SavedVersionTapCounter, String>(
    save = { state -> encodeSavedVersionTapCounter(state) },
    restore = { saved ->
        val parts = saved.split('|')
        if (parts.size != 2) {
            null
        } else {
            runCatching {
                val count = parts[0].toInt().coerceIn(0, 6)
                val timestamp = parts[1].toLong()
                val counter = VersionTapCounter()
                // Replaying at one timestamp rebuilds the private tap count and idle deadline.
                repeat(count) { counter.onVersionTapped(timestamp, isAlreadyUnlocked = false) }
                SavedVersionTapCounter(counter, timestamp)
            }.getOrNull()
        }
    },
)

// Compose lint misses the downloads size producer's value assignment.
@SuppressLint("ProduceStateDoesNotAssignValue")
@Composable
fun SettingsScreen(onBack: () -> Unit) {
    val library = VelvetApp.library
    val data by library.data.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val nav = LocalNav.current
    val scope = rememberCoroutineScope()
    val requestAutoUpdateNotifications = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        if (granted) {
            library.setAutoUpdateCheck(true)
            com.velvet.app.data.UpdateCheckJobService.schedule(context)
        }
    }
    var checkingVersion by remember { mutableStateOf(false) }
    val tapCounter = rememberSaveable(saver = SavedVersionTapCounterSaver) { SavedVersionTapCounter() }
    var currentToast by remember { mutableStateOf<Toast?>(null) }
    val showToast = { text: String, duration: Int ->
        currentToast?.cancel()
        val toast = Toast.makeText(context, text, duration)
        currentToast = toast
        toast.show()
    }
    var updateInfo by remember { mutableStateOf<UpdateInfo?>(null) }
    var showUpdateDialog by remember { mutableStateOf(false) }
    var updateDialogInfo by remember { mutableStateOf<UpdateInfo?>(null) }
    var confirm by remember { mutableStateOf<ConfirmRequest?>(null) }
    HistoryDialog(confirm) { confirm = null }

    LaunchedEffect(Unit) {
        withContext(Dispatchers.IO) {
            val info = ReleaseCheck.checkUpdate(
                http = VelvetApp.http,
                installedVersionCode = BuildConfig.VERSION_CODE,
                currentVersionName = BuildConfig.VERSION_NAME,
                includePrereleases = false,
            )
            withContext(Dispatchers.Main) {
                updateInfo = info
            }
        }
    }
    // measuring files is disk work: do it off the main thread
    val downloadsMb by produceState(0L, data.downloads.size) {
        value = withContext(Dispatchers.IO) { VelvetApp.downloads.usedBytes() / (1024 * 1024) }
    }
    var cacheRefreshTick by remember { mutableIntStateOf(0) }
    val streamCacheMb by produceState(0L, cacheRefreshTick) {
        value = withContext(Dispatchers.IO) {
            com.velvet.app.engine.EngineSongCache.cacheBytes(context) / (1024L * 1024L)
        }
    }
    val version = remember {
        val raw = runCatching { context.packageManager.getPackageInfo(context.packageName, 0).versionName }.getOrNull() ?: "1.4"
        if (raw.startsWith("v")) raw else "v$raw"
    }
    val scrollState = rememberScrollState()
    var searchQuery by rememberSaveable { mutableStateOf("") }
    val searchResults = remember(searchQuery) { SettingsSearch.filter(searchQuery) }

    Column(
        Modifier
            .fillMaxSize()
            .background(velvetColors.background)
            .verticalScroll(scrollState),
    ) {
        SettingsHeading("Settings", onBack)

        // Clean 14.dp vertical gap below the back button & heading so they never touch
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .padding(top = 14.dp, bottom = 10.dp)
                .clip(RoundedCornerShape(16.dp))
                .background(velvetColors.surface)
                .border(1.dp, velvetColors.rule, RoundedCornerShape(16.dp))
                .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(Icons.Default.Search, "Search settings", tint = velvetColors.muted, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(10.dp))
            Box(Modifier.weight(1f)) {
                if (searchQuery.isEmpty()) {
                    Text("Search settings…", style = MaterialTheme.typography.bodyMedium, color = velvetColors.muted)
                }
                androidx.compose.foundation.text.BasicTextField(
                    value = searchQuery,
                    onValueChange = { searchQuery = it },
                    singleLine = true,
                    textStyle = MaterialTheme.typography.bodyMedium.copy(color = velvetColors.text),
                    cursorBrush = androidx.compose.ui.graphics.SolidColor(velvetColors.accent),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            if (searchQuery.isNotEmpty()) {
                Icon(
                    Icons.Default.Close,
                    "Clear search",
                    tint = velvetColors.muted,
                    modifier = Modifier.size(18.dp).clickable { searchQuery = "" },
                )
            }
        }

        if (searchQuery.isNotBlank()) {
            if (searchResults.isEmpty()) {
                Text(
                    "No matching settings for \"$searchQuery\"",
                    style = MaterialTheme.typography.bodyMedium,
                    color = velvetColors.muted,
                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 18.dp),
                )
            } else {
                SettingsGroup("Search results (${searchResults.size})", showTopDivider = false) {
                    searchResults.forEach { entry ->
                        ActionRow(
                            title = entry.title,
                            subtitle = "${entry.group} · ${entry.subtitle}",
                            icon = Icons.Default.Search,
                        ) {
                            when (entry.id) {
                                "theme" -> nav.open(Route.AccentColor)
                                "reduce_animations" -> library.setReduceAnimations(!data.reduceAnimations)
                                "home_cd_card" -> library.setShowHomeNowPlayingCard(!data.showHomeNowPlayingCard)
                                "languages" -> nav.open(Route.ListeningLanguages)
                                "country" -> nav.open(Route.ChartRegion)
                                "equalizer" -> nav.open(Route.Equalizer)
                                "downloads" -> nav.open(Route.Downloads)
                                "developer" -> nav.open(Route.Developer)
                            }
                        }
                    }
                }
            }
            Spacer(Modifier.height(48.dp))
            return@Column
        }

        SettingsGroup("Appearance & Theme", showTopDivider = false) {
            val activePreset = VelvetThemes.find(data.themeId)

            SettingsRow(
                title = "Theme",
                subtitle = "${activePreset.name} · ${activePreset.badge}",
                icon = AppIcons.Palette,
                onClick = { nav.open(Route.AccentColor) },
                trailing = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            modifier = Modifier
                                .size(24.dp)
                                .clip(CircleShape)
                                .background(activePreset.background)
                                .border(
                                    1.2.dp,
                                    if (activePreset.isDark) Color.White.copy(alpha = 0.28f) else Color.Black.copy(alpha = 0.18f),
                                    CircleShape,
                                ),
                            contentAlignment = Alignment.Center,
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(11.dp)
                                    .clip(CircleShape)
                                    .background(activePreset.accent),
                            )
                        }
                        Spacer(Modifier.width(8.dp))
                        SettingsChevron()
                    }
                },
            )
            ToggleRow(
                title = "Reduce animations",
                subtitle = "Disables heavy transitions, waves & motion for low-powered devices",
                checked = data.reduceAnimations,
                icon = Icons.Default.Refresh,
                onChange = library::setReduceAnimations,
            )
            ToggleRow(
                title = "Home Now Playing card",
                subtitle = "Show the spinning CD showcase pill at the top of Home",
                checked = data.showHomeNowPlayingCard,
                icon = AppIcons.Album,
                onChange = library::setShowHomeNowPlayingCard,
            )
        }

        SettingsGroup("Playback & Audio") {
            val currentLangs = data.musicLanguages.ifEmpty { listOf("Hindi", "English") }
            val langsSummary = currentLangs.joinToString(", ")

            ActionRow(
                title = "Listening languages",
                subtitle = langsSummary,
                readout = "${currentLangs.size} active",
                icon = AppIcons.QueueMusic,
            ) {
                nav.open(Route.ListeningLanguages)
            }

            val currentCountry = ChartCountries.normalize(
                data.country,
                fallback = ChartCountries.defaultDeviceCountry(),
            )
            ActionRow(
                title = "Chart region",
                subtitle = "Home trending chart region",
                readout = currentCountry,
                icon = Icons.Default.Star,
            ) {
                nav.open(Route.ChartRegion)
            }

            ToggleRow(
                title = "Autoplay",
                subtitle = "Keep playing similar songs",
                checked = data.autoplay,
                icon = Icons.Default.PlayArrow,
                onChange = library::setAutoplay,
            )
            ToggleRow(
                title = "Include Smart Shuffle",
                subtitle = "Weave matched suggestions into your playlists (OFF → Standard → Smart)",
                checked = data.includeSmartShuffleInModes,
                icon = AppIcons.Sparkles,
                onChange = library::setIncludeSmartShuffleInModes,
            )
            ToggleRow(
                title = "Gapless playback",
                subtitle = "Seamless transitions with upcoming track preload",
                checked = data.gaplessPlayback,
                icon = Icons.Default.PlayArrow,
                onChange = library::setGaplessPlayback,
            )
            // Sleek, minimal, calm Crossfade control
            val cfSeconds = data.eq.crossfadeSeconds.coerceIn(0, 12)
            val cfStyle = data.eq.crossfadeStyle
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 18.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            "Crossfade",
                            style = MaterialTheme.typography.bodyLarge,
                            color = velvetColors.text,
                        )
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(6.dp))
                                .background(velvetColors.accent.copy(alpha = 0.14f))
                                .padding(horizontal = 6.dp, vertical = 2.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                "BETA",
                                style = MaterialTheme.typography.labelSmall,
                                color = velvetColors.accentText,
                            )
                        }
                    }
                    Text(
                        if (cfSeconds == 0) "Off" else "${cfSeconds}s",
                        style = MaterialTheme.typography.bodyMedium,
                        color = if (cfSeconds > 0) velvetColors.accentText else velvetColors.muted,
                    )
                }
                androidx.compose.material3.Slider(
                    value = cfSeconds.toFloat(),
                    onValueChange = { v -> library.setCrossfade(kotlin.math.round(v).toInt()) },
                    valueRange = 0f..12f,
                    steps = 11,
                    colors = androidx.compose.material3.SliderDefaults.colors(
                        thumbColor = velvetColors.accent,
                        activeTrackColor = velvetColors.accent,
                        inactiveTrackColor = velvetColors.track.copy(alpha = 0.35f),
                        activeTickColor = Color.Transparent,
                        inactiveTickColor = Color.Transparent,
                    ),
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text("0s", style = MaterialTheme.typography.labelSmall, color = velvetColors.muted)
                    Text("12s", style = MaterialTheme.typography.labelSmall, color = velvetColors.muted)
                }
                if (cfSeconds > 0) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 6.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        com.velvet.app.playback.CrossfadeStyle.entries.forEach { style ->
                            val selected = cfStyle.equals(style.id, ignoreCase = true)
                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(if (selected) velvetColors.accent.copy(alpha = 0.16f) else velvetColors.raised.copy(alpha = 0.55f))
                                    .clickable { library.setCrossfade(cfSeconds, style.id) }
                                    .padding(vertical = 8.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    style.label,
                                    style = MaterialTheme.typography.labelMedium,
                                    color = if (selected) velvetColors.accentText else velvetColors.muted,
                                    maxLines = 1,
                                )
                            }
                        }
                    }
                }
            }
            ToggleRow(
                title = "Mix languages",
                subtitle = "Let Autoplay cross languages",
                checked = data.allowMixedLanguagesInAutoplay,
                icon = AppIcons.Shuffle,
                onChange = library::setAllowMixedLanguagesInAutoplay,
            )
            ToggleRow(
                title = "Self-healing",
                subtitle = "Retry errors and skip broken tracks",
                checked = data.selfHealingEnabled,
                icon = Icons.Default.Refresh,
                onChange = library::setSelfHealing,
            )
            ToggleRow(
                title = "Hi-Res audio",
                subtitle = "Best quality; off saves mobile data",
                checked = !data.dataSaver,
                icon = AppIcons.Sparkles,
            ) { PlayerConnection.setHiRes(it) }
            ToggleRow(
                title = "Look up lyrics",
                subtitle = "Fetch synced lyrics automatically",
                checked = data.autoLyrics,
                icon = Icons.Default.Info,
                onChange = library::setAutoLyrics,
            )
            ActionRow(
                title = "Equalizer & ULT Bass",
                subtitle = "Bass boost, 10-band EQ and 3D sound",
                readout = if (data.eq.enabled) "Active" else "Off",
                icon = Icons.Default.Build,
            ) { nav.open(Route.Equalizer) }
            ActionRow(
                title = "Downloads",
                subtitle = if (downloadsMb > 0) "Saved for offline · $downloadsMb MB" else "Saved for offline",
                readout = countLabel(data.downloads.size, "song", "songs"),
                icon = AppIcons.Download,
            ) { nav.open(Route.Downloads) }
        }

        val lastBackup by VelvetApp.backups.lastBackupAt.collectAsStateWithLifecycle()
        val exportBackup = rememberExportAction()
        val restoreBackup = rememberRestoreAction()
        SettingsGroup("Backup & Restore") {
            ToggleRow(
                title = "Back up automatically",
                subtitle = if (!VelvetApp.backups.autoSupported) "Needs Android 10 or newer"
                else if (lastBackup > 0) "Download/VELVET · auto-backup active" else "Keeps a copy in Download/VELVET",
                checked = data.autoBackup && VelvetApp.backups.autoSupported,
                enabled = VelvetApp.backups.autoSupported,
                icon = AppIcons.Download,
                onChange = library::setAutoBackup,
            )
            ActionRow(
                title = "Export backup",
                subtitle = "Save playlists, likes and settings",
                icon = AppIcons.Download,
            ) { exportBackup() }
            ActionRow(
                title = "Restore from backup",
                subtitle = "Merge a VELVET backup file",
                icon = Icons.Default.Refresh,
            ) { restoreBackup() }
            ActionRow(
                title = "Import a playlist",
                subtitle = "Spotify, YouTube Music or CSV",
                icon = AppIcons.QueueMusic,
            ) { nav.open(Route.Import) }
        }

        SettingsGroup("Storage") {
            ActionRow(
                title = "Streaming cache",
                subtitle = "$streamCacheMb MB · cleared automatically",
                readout = "Clear",
                icon = Icons.Default.Info,
                showChevron = false,
            ) {
                confirm = ConfirmRequest(
                    "Clear streaming cache?",
                    "Cached audio files ($streamCacheMb MB) will be removed and re-streamed when played.",
                    "Clear cache",
                ) {
                    scope.launch {
                        withContext(Dispatchers.IO) {
                            com.velvet.app.engine.EngineSongCache.clear(context)
                        }
                        cacheRefreshTick++
                        Toast.makeText(context, "Streaming cache cleared", Toast.LENGTH_SHORT).show()
                    }
                }
            }
            val recentCount = data.contextRecents.size.takeIf { it > 0 } ?: data.recent.size
            ActionRow(
                title = "Clear listening history",
                subtitle = "${countLabel(recentCount, "item", "items")} in Recently played",
                icon = AppIcons.History,
            ) {
                confirm = ConfirmRequest("Clear listening history?", "Recently played and Quick picks will start fresh.", "Clear history") {
                    library.clearRecent()
                    library.clearContextRecents()
                }
            }
            ActionRow(
                title = "Clear search history",
                subtitle = countLabel(data.searches.size, "recent search", "recent searches"),
                icon = Icons.Default.Delete,
            ) {
                confirm = ConfirmRequest("Clear search history?", "Your recent searches will be removed.", "Clear history") {
                    library.clearSearches()
                }
            }
        }

        SettingsGroup("Privacy & Data") {
            ActionRow(
                title = "Reset recommendations",
                subtitle = "Clear learned taste and session state",
                icon = Icons.Default.Refresh,
            ) {
                confirm = ConfirmRequest("Reset recommendations?", "Your liked songs and playlists remain saved; personalized learning starts fresh.", "Reset profile") {
                    scope.launch {
                        library.clearListenEvents()
                        VelvetApp.userProfileRepository.resetLocalProfile()
                        Toast.makeText(context, "Recommendation profile reset", Toast.LENGTH_SHORT).show()
                    }
                }
            }
        }

        SettingsGroup(
            text = "About",
            onHeaderClick = {
                when (val event = tapCounter.onVersionTapped(System.currentTimeMillis(), data.developerOptionsUnlocked)) {
                    is VersionTapEvent.Silent -> {}
                    is VersionTapEvent.StepsRemaining -> {
                        val steps = event.steps
                        showToast("You are now $steps step${if (steps > 1) "s" else ""} away from developer options", Toast.LENGTH_SHORT)
                    }
                    is VersionTapEvent.Unlocked -> {
                        library.setDeveloperOptions(true)
                        showToast("Developer options unlocked! 🚀", Toast.LENGTH_LONG)
                        nav.open(Route.Developer)
                    }
                    is VersionTapEvent.AlreadyEnabled -> {
                        showToast("Developer options are already enabled", Toast.LENGTH_SHORT)
                    }
                }
            },
        ) {
            val triggerManualUpdateCheck: () -> Unit = {
                if (!checkingVersion) {
                    checkingVersion = true
                    scope.launch {
                        try {
                            val info = withContext(Dispatchers.IO) {
                                ReleaseCheck.checkUpdate(
                                    http = VelvetApp.http,
                                    installedVersionCode = BuildConfig.VERSION_CODE,
                                    currentVersionName = BuildConfig.VERSION_NAME,
                                    includePrereleases = false,
                                    forceRefresh = true,
                                )
                            }
                            updateInfo = info
                            when (val outcome = resolveManualUpdateOutcome(info, version)) {
                                ManualUpdateOutcome.ShowUpdateDialog -> {
                                    updateDialogInfo = info
                                    showUpdateDialog = true
                                }
                                is ManualUpdateOutcome.ShowToast -> {
                                    showToast(outcome.message, Toast.LENGTH_SHORT)
                                }
                            }
                        } catch (e: CancellationException) {
                            throw e
                        } catch (_: Exception) {
                            showToast("Couldn't check for updates. Try again.", Toast.LENGTH_SHORT)
                        } finally {
                            checkingVersion = false
                        }
                    }
                }
            }

            SettingsRow(
                title = "Updates",
                subtitle = when {
                    checkingVersion -> "Checking GitHub for newer releases…"
                    updateInfo?.hasAppUpdate == true -> "v${updateInfo?.latestVersion} available · Tap to install"
                    updateInfo?.isRateLimited == true -> "Rate limit reached · $version (${BuildConfig.VERSION_CODE})"
                    updateInfo?.isOffline == true -> "Offline · $version (${BuildConfig.VERSION_CODE})"
                    updateInfo != null -> "Up to date · $version (${BuildConfig.VERSION_CODE})"
                    else -> "$version (${BuildConfig.VERSION_CODE}) · Tap to check"
                },
                icon = AppIcons.Download,
                enabled = !checkingVersion,
                onClick = {
                    if (updateInfo?.hasAppUpdate == true) {
                        updateDialogInfo = updateInfo
                        showUpdateDialog = true
                    } else {
                        triggerManualUpdateCheck()
                    }
                },
                trailing = {
                    when {
                        checkingVersion -> CircularProgressIndicator(
                            modifier = Modifier.size(18.dp),
                            strokeWidth = 2.dp,
                            color = velvetColors.accentText,
                        )
                        updateInfo?.hasAppUpdate == true -> SettingsReadout("Update")
                        else -> SettingsReadout("Check")
                    }
                },
            )

            ToggleRow(
                title = "Check automatically",
                subtitle = "Every 24 hours on Wi-Fi",
                checked = data.autoUpdateCheck,
                icon = Icons.Default.Refresh,
            ) { enabled ->
                if (!enabled) {
                    library.setAutoUpdateCheck(false)
                    com.velvet.app.data.UpdateCheckJobService.cancel(context)
                } else if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
                    context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
                ) {
                    library.setAutoUpdateCheck(true)
                    com.velvet.app.data.UpdateCheckJobService.schedule(context)
                } else {
                    requestAutoUpdateNotifications.launch(Manifest.permission.POST_NOTIFICATIONS)
                }
            }

            ActionRow(
                title = "Developer options",
                subtitle = "App health, library versions, updates and diagnostics",
                readout = "Open",
                icon = Icons.Default.Build,
            ) {
                nav.open(Route.Developer)
            }
            val releasesUrl = BuildConfig.RELEASES_URL.ifBlank { UPSTREAM_RELEASES_URL }
            ActionRow(
                title = "Project releases",
                subtitle = "Opens the GitHub releases page",
                icon = Icons.Default.Star,
            ) {
                openReleases(context, releasesUrl)
            }
        }

        Spacer(Modifier.height(24.dp))
    }

    if (showUpdateDialog && updateDialogInfo != null) {
        val info = updateDialogInfo!!
        VelvetAlertDialog(
            onDismissRequest = {
                showUpdateDialog = false
            },
            canDismiss = true,
            title = {
                Text(
                    text = if (info.hasAppUpdate) "Update Available" else "App is Up to Date",
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    color = velvetColors.text,
                )
            },
            text = { _ ->
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState())
                ) {
                    // Version comparison
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text("VELVET App:", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold, color = velvetColors.text)
                        Text(
                            "v${info.bundledVersion} (build ${info.bundledVersionCode}) → v${info.latestVersion} (build ${info.latestVersionCode})",
                            style = MaterialTheme.typography.bodyMedium,
                            color = velvetColors.accentText,
                        )
                    }

                    val warningColor = if (velvetColors.background.luminance() < 0.5f) Color(0xFFE5A93C) else Color(0xFFB45309)
                    if (info.isRateLimited) {
                        Spacer(Modifier.height(8.dp))
                        Text(
                            "GitHub API rate limit reached. Cached info shown.",
                            style = MaterialTheme.typography.labelSmall,
                            color = warningColor,
                        )
                    } else if (info.isOffline) {
                        Spacer(Modifier.height(8.dp))
                        Text(
                            "Network offline. Cached info shown.",
                            style = MaterialTheme.typography.labelSmall,
                            color = warningColor,
                        )
                    }

                    if (info.expectedSha256 != null) {
                        Spacer(Modifier.height(8.dp))
                        Text(
                            "SHA-256: ${info.expectedSha256.take(16)}...",
                            style = MaterialTheme.typography.labelSmall,
                            fontFamily = FontFamily.Monospace,
                            color = velvetColors.muted,
                        )
                    }

                    if (info.releaseNotes.isNotBlank()) {
                        Spacer(Modifier.height(12.dp))
                        Text(
                            "Release Notes:",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Bold,
                            color = velvetColors.text,
                        )
                        Spacer(Modifier.height(4.dp))
                        Surface(
                            shape = RoundedCornerShape(8.dp),
                            color = velvetColors.raised,
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 80.dp, max = 180.dp)
                        ) {
                            Text(
                                text = info.releaseNotes,
                                style = MaterialTheme.typography.bodySmall,
                                color = velvetColors.text,
                                modifier = Modifier
                                    .padding(8.dp)
                                    .verticalScroll(rememberScrollState()),
                            )
                        }
                    }

                }
            },
            confirmButton = { dialog ->
                if (info.hasAppUpdate) {
                    FilledTonalButton(
                        onClick = {
                            dialog.dismissThen {
                                val targetUrl = BuildConfig.RELEASES_URL.ifBlank { UPSTREAM_RELEASES_URL }
                                openReleases(context, targetUrl)
                                showUpdateDialog = false
                            }
                        },
                        colors = ButtonDefaults.filledTonalButtonColors(
                            containerColor = velvetColors.accent,
                            contentColor = velvetColors.onAccent,
                        ),
                    ) {
                        Text("Download on GitHub")
                    }
                } else {
                    TextButton(onClick = { dialog.dismissThen { showUpdateDialog = false } }) {
                        Text("OK", color = velvetColors.accentText)
                    }
                }
            },
            dismissButton = { dialog ->
                if (info.hasAppUpdate) {
                    TextButton(
                        onClick = { dialog.dismissThen { showUpdateDialog = false } }
                    ) {
                        Text("Later", color = velvetColors.muted)
                    }
                }
            }
        )
    }
}

private fun openReleases(context: android.content.Context, url: String) {
    try {
        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
    } catch (_: ActivityNotFoundException) {
        Toast.makeText(context, "No browser found. Visit $url", Toast.LENGTH_LONG).show()
    }
}

private fun countLabel(n: Int, one: String, many: String): String = "$n ${if (n == 1) one else many}"

@Composable
private fun SettingsIconBadge(icon: ImageVector) {
    Box(
        modifier = Modifier
            .size(34.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(velvetColors.accent.copy(alpha = 0.12f))
            .border(1.dp, velvetColors.accent.copy(alpha = 0.20f), RoundedCornerShape(10.dp)),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = velvetColors.accentText,
            modifier = Modifier.size(17.dp),
        )
    }
}

/**
 * Grouped frosted glass card for each Settings section.
 * Dividers are omitted intentionally so the card boundary and row spacing separate items cleanly.
 */
@Composable
private fun SettingsGroup(
    text: String,
    showTopDivider: Boolean = true,
    onHeaderClick: (() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(Modifier.fillMaxWidth()) {
        if (showTopDivider) {
            HorizontalDivider(
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 6.dp),
                thickness = 0.5.dp,
                color = velvetColors.rule,
            )
        }
        Text(
            text.uppercase(),
            style = MaterialTheme.typography.labelMedium.copy(letterSpacing = 1.1.sp),
            color = velvetColors.accentText,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier
                .fillMaxWidth()
                .then(
                    if (onHeaderClick != null) {
                        Modifier.clickable(
                            interactionSource = remember { androidx.compose.foundation.interaction.MutableInteractionSource() },
                            indication = null,
                            onClick = onHeaderClick,
                        )
                    } else {
                        Modifier
                    },
                )
                .padding(horizontal = 22.dp, vertical = 10.dp),
        )
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 2.dp),
            content = content,
        )
    }
}

@Composable
private fun VelvetSwitch(
    checked: Boolean,
    onCheckedChange: ((Boolean) -> Unit)?,
    modifier: Modifier = Modifier,
) {
    val toggle = SettingsToggleColors.colors(
        accent = velvetColors.accent,
        onAccent = velvetColors.onAccent,
        surface = velvetColors.surface,
        lightUncheckedTrack = Color(0xFFE1E5EE),
        lightUncheckedBorder = Color(0xFF8A93A4),
        lightUncheckedThumb = Color.White,
        lightUncheckedDot = Color(0xFF4A5364),
    )
    Switch(
        checked = checked,
        onCheckedChange = onCheckedChange,
        modifier = modifier,
        thumbContent = {
            if (!checked) {
                Box(
                    modifier = Modifier
                        .size(6.dp)
                        .background(toggle.uncheckedDot, CircleShape)
                )
            }
        },
        colors = SwitchDefaults.colors(
            checkedThumbColor = toggle.checkedThumb,
            checkedTrackColor = toggle.checkedTrack,
            checkedBorderColor = toggle.checkedBorder,
            checkedIconColor = Color.Transparent,
            uncheckedThumbColor = toggle.uncheckedThumb,
            uncheckedTrackColor = toggle.uncheckedTrack,
            uncheckedBorderColor = toggle.uncheckedBorder,
            uncheckedIconColor = toggle.uncheckedIcon,
        ),
    )
}

@Composable
private fun SettingsChevron() {
    Icon(
        Icons.AutoMirrored.Filled.KeyboardArrowRight,
        contentDescription = null,
        tint = velvetColors.muted,
        modifier = Modifier.size(20.dp),
    )
}

@Composable
private fun SettingsReadout(text: String, modifier: Modifier = Modifier) {
    Text(
        text = text,
        style = MaterialTheme.typography.labelMedium,
        fontWeight = FontWeight.Medium,
        color = velvetColors.accentText,
        maxLines = 1,
        modifier = modifier
            .clip(RoundedCornerShape(8.dp))
            .background(velvetColors.accent.copy(alpha = 0.12f))
            .padding(horizontal = 8.dp, vertical = 3.dp),
    )
}

@Composable
private fun SettingsRow(
    title: String,
    subtitle: String? = null,
    icon: ImageVector? = null,
    enabled: Boolean = true,
    onClick: (() -> Unit)? = null,
    trailing: @Composable (() -> Unit)? = null,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .then(
                if (onClick != null) {
                    Modifier.clickable(enabled = enabled, role = Role.Button, onClick = onClick)
                } else {
                    Modifier
                },
            )
            .padding(horizontal = 14.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) {
            SettingsIconBadge(icon)
            Spacer(Modifier.width(12.dp))
        }
        Column(Modifier.weight(1f).padding(end = 12.dp)) {
            Text(
                title,
                style = MaterialTheme.typography.titleMedium,
                color = if (enabled) velvetColors.text else velvetColors.muted,
            )
            if (!subtitle.isNullOrBlank()) {
                Text(
                    subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = velvetColors.muted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        trailing?.invoke()
    }
}

@Composable
private fun ToggleRow(
    title: String,
    subtitle: String = "",
    checked: Boolean,
    onChange: (Boolean) -> Unit,
) = ToggleRow(title = title, subtitle = subtitle, checked = checked, enabled = true, icon = null, onChange = onChange)

@Composable
private fun ToggleRow(
    title: String,
    subtitle: String = "",
    checked: Boolean,
    enabled: Boolean = true,
    icon: ImageVector? = null,
    onChange: (Boolean) -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .toggleable(value = checked, enabled = enabled, role = Role.Switch, onValueChange = onChange)
            .padding(horizontal = 14.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) {
            SettingsIconBadge(icon)
            Spacer(Modifier.width(12.dp))
        }
        Column(Modifier.weight(1f).padding(end = 12.dp)) {
            Text(
                title,
                style = MaterialTheme.typography.titleMedium,
                color = if (enabled) velvetColors.text else velvetColors.muted,
            )
            if (subtitle.isNotBlank()) {
                Text(
                    subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = velvetColors.muted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        VelvetSwitch(
            checked = checked,
            onCheckedChange = null,
        )
    }
}

@Composable
private fun ActionRow(
    title: String,
    subtitle: String,
    readout: String? = null,
    enabled: Boolean = true,
    icon: ImageVector? = null,
    showChevron: Boolean = true,
    onClick: (() -> Unit)? = null,
) {
    SettingsRow(
        title = title,
        subtitle = subtitle,
        icon = icon,
        enabled = enabled,
        onClick = onClick,
        trailing = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (readout != null) {
                    SettingsReadout(readout)
                }
                if (onClick != null && showChevron) {
                    if (readout != null) Spacer(Modifier.width(6.dp))
                    SettingsChevron()
                }
            }
        },
    )
}

@Composable
fun ListeningLanguagesScreen(onBack: () -> Unit) {
    val library = VelvetApp.library
    val data by library.data.collectAsStateWithLifecycle()
    val allLanguages = remember { com.velvet.app.data.LanguageLocaleConfig.allLanguages.map { it.id } }
    val selected = data.musicLanguages.ifEmpty { listOf("Hindi", "English") }

    val toggleLanguage: (String) -> Unit = { lang ->
        val updated = if (lang in selected) {
            if (selected.size > 1) selected - lang else selected
        } else {
            selected + lang
        }
        library.setMusicLanguages(updated)
    }

    Column(
        Modifier
            .fillMaxSize()
            .background(velvetColors.background)
            .verticalScroll(rememberScrollState())
            .padding(bottom = 28.dp),
    ) {
        SettingsHeading("Listening languages", onBack)
        Text(
            "Choose one or more languages for your personalized recommendations, autoplay, and home charts.",
            style = MaterialTheme.typography.bodyMedium,
            color = velvetColors.muted,
            modifier = Modifier.padding(horizontal = 22.dp, vertical = 6.dp),
        )
        Spacer(Modifier.height(8.dp))
        allLanguages.forEachIndexed { index, lang ->
            val isChecked = lang in selected
            if (index > 0) {
                HorizontalDivider(
                    modifier = Modifier.padding(horizontal = 20.dp),
                    thickness = 0.5.dp,
                    color = velvetColors.rule,
                )
            }
            Row(
                Modifier
                    .fillMaxWidth()
                    .clickable { toggleLanguage(lang) }
                    .padding(horizontal = 22.dp, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    lang,
                    style = MaterialTheme.typography.bodyLarge,
                    color = if (isChecked) velvetColors.accentText else velvetColors.text,
                    fontWeight = if (isChecked) FontWeight.SemiBold else FontWeight.Normal,
                )
                Checkbox(
                    checked = isChecked,
                    onCheckedChange = { toggleLanguage(lang) },
                    colors = CheckboxDefaults.colors(
                        checkedColor = velvetColors.accent,
                        checkmarkColor = velvetColors.onAccent,
                        uncheckedColor = velvetColors.muted,
                    ),
                )
            }
        }
    }
}

@Composable
fun ChartRegionScreen(onBack: () -> Unit) {
    val library = VelvetApp.library
    val data by library.data.collectAsStateWithLifecycle()
    val currentCountry = ChartCountries.normalize(
        data.country,
        fallback = ChartCountries.defaultDeviceCountry(),
    )

    Column(
        Modifier
            .fillMaxSize()
            .background(velvetColors.background)
            .verticalScroll(rememberScrollState())
            .padding(bottom = 28.dp),
    ) {
        SettingsHeading("Chart region", onBack)
        Text(
            "Choose the country for the Home \"Trending now\" chart.",
            style = MaterialTheme.typography.bodyMedium,
            color = velvetColors.muted,
            modifier = Modifier.padding(horizontal = 22.dp, vertical = 6.dp),
        )
        Spacer(Modifier.height(8.dp))
        ChartCountries.OPTIONS.forEachIndexed { index, (code, name) ->
            val isSelected = code == currentCountry
            if (index > 0) {
                HorizontalDivider(
                    modifier = Modifier.padding(horizontal = 20.dp),
                    thickness = 0.5.dp,
                    color = velvetColors.rule,
                )
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(if (isSelected) velvetColors.accent.copy(alpha = 0.08f) else Color.Transparent)
                    .clickable { library.setCountry(code) }
                    .padding(horizontal = 22.dp, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Column(Modifier.weight(1f)) {
                    Text(
                        text = name,
                        style = MaterialTheme.typography.bodyLarge.copy(
                            fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
                        ),
                        color = if (isSelected) velvetColors.accentText else velvetColors.text,
                    )
                    Text(
                        text = code,
                        style = MaterialTheme.typography.labelSmall,
                        color = velvetColors.muted,
                    )
                }
                RadioButton(
                    selected = isSelected,
                    onClick = { library.setCountry(code) },
                    colors = RadioButtonDefaults.colors(
                        selectedColor = velvetColors.accent,
                        unselectedColor = velvetColors.muted,
                    ),
                )
            }
        }
    }
}


@Composable
internal fun ThemePickerScreen(onBack: () -> Unit) {
    val library = VelvetApp.library
    val data by library.data.collectAsStateWithLifecycle()
    val activePreset = VelvetThemes.find(data.themeId)

    Column(
        Modifier
            .fillMaxSize()
            .background(velvetColors.background)
            .verticalScroll(rememberScrollState()),
    ) {
        SettingsHeading("Theme", onBack)
        Spacer(Modifier.height(14.dp))

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp)
                .padding(bottom = 108.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            // Subtle active-theme preview banner
            Surface(
                shape = RoundedCornerShape(18.dp),
                color = velvetColors.surface,
                border = androidx.compose.foundation.BorderStroke(1.dp, velvetColors.glassBorder),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .size(44.dp)
                            .clip(CircleShape)
                            .background(activePreset.background)
                            .border(
                                1.5.dp,
                                if (activePreset.isDark) Color.White.copy(alpha = 0.28f) else Color.Black.copy(alpha = 0.16f),
                                CircleShape,
                            ),
                        contentAlignment = Alignment.Center,
                    ) {
                        Box(
                            modifier = Modifier
                                .size(20.dp)
                                .clip(CircleShape)
                                .background(velvetColors.accent),
                        )
                    }
                    Column(Modifier.weight(1f)) {
                        Text(
                            text = activePreset.name,
                            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                            color = velvetColors.text,
                        )
                        Text(
                            text = "${activePreset.badge} · Active",
                            style = MaterialTheme.typography.bodySmall,
                            color = velvetColors.muted,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }

            Spacer(Modifier.height(2.dp))

            // Responsive grid: 2 columns on phones, 3 on small tablets, 4 on wide tablets / landscape
            BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
                val columns = when {
                    maxWidth >= 900.dp -> 4
                    maxWidth >= 600.dp -> 3
                    else -> 2
                }
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    VelvetThemes.ALL.chunked(columns).forEach { rowItems ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            rowItems.forEach { preset ->
                                val selected = preset.id == activePreset.id
                                Surface(
                                    shape = RoundedCornerShape(16.dp),
                                    color = if (selected) velvetColors.accent.copy(alpha = 0.14f) else velvetColors.surface,
                                    border = androidx.compose.foundation.BorderStroke(
                                        width = if (selected) 1.5.dp else 0.75.dp,
                                        color = if (selected) velvetColors.accent else velvetColors.glassBorder,
                                    ),
                                    modifier = Modifier
                                        .weight(1f)
                                        .clip(RoundedCornerShape(16.dp))
                                        .clickable { library.setThemeId(preset.id) },
                                ) {
                                    Column(
                                        modifier = Modifier.padding(14.dp),
                                        verticalArrangement = Arrangement.spacedBy(10.dp),
                                    ) {
                                        Row(
                                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                        ) {
                                            Box(
                                                modifier = Modifier
                                                    .size(22.dp)
                                                    .clip(CircleShape)
                                                    .background(preset.background)
                                                    .border(
                                                        0.9.dp,
                                                        if (preset.isDark) Color.White.copy(alpha = 0.24f) else Color.Black.copy(alpha = 0.16f),
                                                        CircleShape,
                                                    ),
                                            )
                                            Box(
                                                modifier = Modifier
                                                    .size(22.dp)
                                                    .clip(CircleShape)
                                                    .background(preset.surface)
                                                    .border(
                                                        0.9.dp,
                                                        if (preset.isDark) Color.White.copy(alpha = 0.18f) else Color.Black.copy(alpha = 0.12f),
                                                        CircleShape,
                                                    ),
                                            )
                                            Box(
                                                modifier = Modifier
                                                    .size(22.dp)
                                                    .clip(CircleShape)
                                                    .background(preset.accent),
                                            )
                                        }
                                        Column {
                                            Text(
                                                text = preset.name,
                                                style = MaterialTheme.typography.titleSmall.copy(
                                                    fontWeight = if (selected) FontWeight.Bold else FontWeight.SemiBold,
                                                ),
                                                color = velvetColors.text,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                            Text(
                                                text = preset.badge,
                                                style = MaterialTheme.typography.labelSmall,
                                                color = if (selected) velvetColors.accentText else velvetColors.muted,
                                            )
                                        }
                                    }
                                }
                            }
                            repeat(columns - rowItems.size) {
                                Spacer(Modifier.weight(1f))
                            }
                        }
                    }
                }
            }
        }
    }
}
