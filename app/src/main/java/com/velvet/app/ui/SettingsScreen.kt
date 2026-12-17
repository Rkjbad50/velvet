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
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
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
    var isDownloading by remember { mutableStateOf(false) }
    var downloadProgress by remember { mutableFloatStateOf(0f) }
    var downloadStatusText by remember { mutableStateOf("") }
    var confirm by remember { mutableStateOf<ConfirmRequest?>(null) }
    HistoryDialog(confirm) { confirm = null }

    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        AppUpdater.checkInstallResult(context) { message ->
            showToast(message, Toast.LENGTH_LONG)
        }
    }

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
    val version = remember {
        val raw = runCatching { context.packageManager.getPackageInfo(context.packageName, 0).versionName }.getOrNull() ?: "2.0"
        if (raw.startsWith("v")) raw else "v$raw"
    }

    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState()),
    ) {
        SettingsHeading("Settings", onBack)

        // Modern Hero Overview Card with quick-glance Velvet status pills
        SettingsHeroCard(
            version = version,
            accentName = data.accentColor,
            isDarkTheme = data.isDarkTheme,
            isHiRes = !data.dataSaver,
            autoplay = data.autoplay,
            downloadsCount = data.downloads.size,
            downloadsMb = downloadsMb,
            onToggleTheme = { library.setDarkTheme(!data.isDarkTheme) },
            onToggleHiRes = { PlayerConnection.setHiRes(data.dataSaver) },
            onToggleAutoplay = { library.setAutoplay(!data.autoplay) },
            onOpenDownloads = { nav.open(Route.Downloads) },
        )

        SettingsGroup("Appearance & Theme") {
            ToggleRow(
                title = "Dark theme",
                subtitle = if (data.isDarkTheme) "Pitch AMOLED dark surface" else "Translucent daylight glass",
                checked = data.isDarkTheme,
                icon = Icons.Default.Star,
                onChange = library::setDarkTheme,
            )

            SettingsDivider(inset = true)

            ToggleRow(
                title = "Liquid Glass UI",
                subtitle = "Apple iOS 18 frosted glass surfaces & specular highlights",
                checked = data.liquidGlassEnabled,
                icon = AppIcons.Sparkles,
                onChange = library::setLiquidGlassEnabled,
            )

            SettingsDivider(inset = true)

            // Accent Color Chooser (Horizontal scrollable with all 10 color swatches + active name badge)
            Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp)) {
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text("Accent color", style = MaterialTheme.typography.titleMedium)
                        Text(
                            "Personalize buttons, highlights & glow",
                            style = MaterialTheme.typography.bodySmall,
                            color = velvetColors.muted,
                        )
                    }
                    Surface(
                        shape = RoundedCornerShape(999.dp),
                        color = velvetColors.accent.copy(alpha = 0.16f),
                        border = androidx.compose.foundation.BorderStroke(
                            1.dp,
                            velvetColors.accent.copy(alpha = 0.35f),
                        ),
                    ) {
                        Text(
                            text = data.accentColor.replaceFirstChar { it.uppercase() },
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = velvetColors.accentText,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                        )
                    }
                }
                Spacer(Modifier.size(12.dp))
                val isDark = velvetColors.surface.luminance() < 0.5f
                val selectionRingColor = if (isDark) Color.White else velvetColors.text
                Row(
                    Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    VelvetAccents.available.forEach { (name, color) ->
                        val isSelected = data.accentColor.equals(name, ignoreCase = true)
                        val checkTint = if (color.luminance() > 0.55f) VelvetInk else Color.White
                        Box(
                            modifier = Modifier
                                .size(38.dp)
                                .clip(CircleShape)
                                .background(color)
                                .clickable { library.setAccentColor(name) }
                                .then(
                                    if (isSelected) Modifier.border(2.5.dp, selectionRingColor, CircleShape) else Modifier,
                                ),
                            contentAlignment = Alignment.Center,
                        ) {
                            if (isSelected) {
                                Icon(Icons.Default.Check, null, tint = checkTint, modifier = Modifier.size(18.dp))
                            }
                        }
                    }
                }
            }

            SettingsDivider(inset = true)

            // Font Chooser Modal Dialog (high-contrast themed popup)
            var fontDialogOpen by remember { mutableStateOf(false) }
            val fontOptions = listOf(
                Triple("SYSTEM", "System font (default)", "Default system typography"),
                Triple("SPACE_GROTESK", "Space Grotesk", "Modern geometric display sans-serif"),
                Triple("SOURCE_SERIF", "Source Serif", "Editorial literary serif aesthetic"),
                Triple("MONOSPACE", "Monospace", "Clean fixed-width code aesthetic"),
                Triple("COOL_JAZZ", "Cool Jazz", "Expressive handwritten casual style"),
                Triple("CHOCO_COOKY", "Choco Cooky", "Playful rounded friendly typeface"),
                Triple("ROSEMARY", "Rosemary", "Graceful rhythmic script"),
            )
            val currentFontLabel = fontOptions.firstOrNull { it.first.equals(data.fontPreference, ignoreCase = true) }?.second ?: "System font (default)"

            ActionRow(
                title = "Font style",
                subtitle = currentFontLabel,
                readout = "Change",
                icon = Icons.Default.Settings,
            ) {
                fontDialogOpen = true
            }

            if (fontDialogOpen) {
                ThemedRadioSelectionDialog(
                    title = "Font style",
                    subtitle = "Select app-wide typography",
                    options = fontOptions,
                    selected = data.fontPreference,
                    onSelect = { library.setFontPreference(it) },
                    onDismiss = { fontDialogOpen = false },
                )
            }

            SettingsDivider(inset = true)

            // Seekbar Style inline quick pills + modal dialog
            var seekbarDialogOpen by remember { mutableStateOf(false) }
            val seekbarOptions = listOf(
                Triple("MINIMAL", "Minimal", "Ultra-clean thin timeline bar"),
                Triple("WIDE", "Wide", "Modern expressive pill seekbar"),
                Triple("DOT_MATRIX", "DotMatrix", "Futuristic digital dot matrix timeline"),
            )
            val currentSeekbarLabel = seekbarOptions.find { it.first == data.seekbarStyle }?.second ?: "Minimal"

            ActionRow(
                title = "Seekbar style",
                subtitle = "Now Playing timeline appearance",
                readout = currentSeekbarLabel,
                icon = Icons.Default.PlayArrow,
            ) {
                seekbarDialogOpen = true
            }

            if (seekbarDialogOpen) {
                ThemedRadioSelectionDialog(
                    title = "Seekbar style",
                    subtitle = "Choose Now Playing progress bar style",
                    options = seekbarOptions,
                    selected = data.seekbarStyle,
                    onSelect = { library.setSeekbarStyle(it) },
                    onDismiss = { seekbarDialogOpen = false },
                )
            }

            SettingsDivider(inset = true)

            ToggleRow(
                title = "Pulse wave visualizer",
                subtitle = "Show beat-synchronized waveform animation in player",
                checked = data.showPulseWave,
                icon = AppIcons.Sparkles,
                onChange = library::setShowPulseWave,
            )

            if (data.showPulseWave) {
                var visualizerDialogOpen by remember { mutableStateOf(false) }
                val visualizerOptions = listOf(
                    Triple("FLUID_WAVE", "Fluid Wave", "Silky continuous harmonic flow"),
                    Triple("BEAT_BARS", "Beat Equalizer", "Symmetric studio spectrum bars"),
                    Triple("NEON_RIPPLE", "Neon Ripple", "Concentric radial acoustic ripples & particles"),
                    Triple("MINIMAL_CREST", "Minimal Crest", "Acoustic needle & oscilloscope profile"),
                )
                val currentVisualizerLabel = visualizerOptions.find { it.first == data.pulseVisualizerStyle }?.second ?: "Fluid Wave"

                SettingsDivider(inset = true)
                ActionRow(
                    title = "Visualizer style",
                    subtitle = "Select motion dynamics and waveform design",
                    readout = currentVisualizerLabel,
                    icon = AppIcons.Sparkles,
                ) {
                    visualizerDialogOpen = true
                }

                if (visualizerDialogOpen) {
                    ThemedRadioSelectionDialog(
                        title = "Visualizer style",
                        subtitle = "Select motion dynamics and acoustic waveform design",
                        options = visualizerOptions,
                        selected = data.pulseVisualizerStyle,
                        onSelect = { library.setPulseVisualizerStyle(it) },
                        onDismiss = { visualizerDialogOpen = false },
                    )
                }
            }
        }

        SettingsGroup("Playback & Audio") {
            // Multiple choice music listening languages
            var languagesDialogOpen by remember { mutableStateOf(false) }
            val currentLangs = data.musicLanguages.ifEmpty { listOf("Hindi", "English") }
            val langsSummary = currentLangs.joinToString(", ")

            ActionRow(
                title = "Listening languages",
                subtitle = langsSummary,
                readout = "${currentLangs.size} active",
                icon = AppIcons.QueueMusic,
            ) {
                languagesDialogOpen = true
            }

            if (languagesDialogOpen) {
                MusicLanguagesDialog(
                    selected = currentLangs,
                    onDismiss = { languagesDialogOpen = false },
                    onSave = { updated ->
                        library.setMusicLanguages(updated)
                        languagesDialogOpen = false
                    }
                )
            }

            SettingsDivider(inset = true)

            var countryDialogOpen by remember { mutableStateOf(false) }
            val currentCountry = ChartCountries.normalize(
                data.country,
                fallback = ChartCountries.defaultDeviceCountry(),
            )
            ActionRow(
                title = "Chart region",
                subtitle = "Region used for the Home trending chart",
                readout = currentCountry,
                icon = Icons.Default.Star,
            ) {
                countryDialogOpen = true
            }

            if (countryDialogOpen) {
                ThemedRadioSelectionDialog(
                    title = "Chart region",
                    subtitle = "Choose the country for Trending now",
                    options = ChartCountries.OPTIONS.map { (code, name) -> Triple(code, name, null as String?) },
                    selected = currentCountry,
                    onSelect = { library.setCountry(it) },
                    onDismiss = { countryDialogOpen = false },
                )
            }

            SettingsDivider(inset = true)
            ToggleRow(
                title = "Autoplay",
                subtitle = "Keep playing similar songs when your queue ends",
                checked = data.autoplay,
                icon = Icons.Default.PlayArrow,
                onChange = library::setAutoplay,
            )
            SettingsDivider(inset = true)
            ToggleRow(
                title = "Mix languages in Autoplay",
                subtitle = "Allow Autoplay to mix across all listening languages instead of locking to the current session vibe",
                checked = data.allowMixedLanguagesInAutoplay,
                icon = AppIcons.Shuffle,
                onChange = library::setAllowMixedLanguagesInAutoplay,
            )
            SettingsDivider(inset = true)
            ToggleRow(
                title = "Self-healing",
                subtitle = "Automatically retry transient errors, re-resolve expired links, and skip broken songs",
                checked = data.selfHealingEnabled,
                icon = Icons.Default.Refresh,
                onChange = library::setSelfHealing,
            )
            SettingsDivider(inset = true)
            ToggleRow(
                title = "Hi-Res audio",
                subtitle = "Stream the best quality YouTube offers. Off saves mobile data",
                checked = !data.dataSaver,
                icon = AppIcons.Sparkles,
            ) { PlayerConnection.setHiRes(it) }
            SettingsDivider(inset = true)
            ToggleRow(
                title = "Look up lyrics automatically",
                subtitle = "Sends the song title and artist to lrclib.net when Now Playing opens. Off: only when you tap Lyrics",
                checked = data.autoLyrics,
                icon = Icons.Default.Info,
                onChange = library::setAutoLyrics,
            )
            SettingsDivider(inset = true)
            ActionRow(
                title = "Equalizer & ULT Bass",
                subtitle = "Bass boost, 5-band EQ, 3D sound and loudness",
                readout = if (data.eq.enabled) "Active" else "Off",
                icon = Icons.Default.Build,
            ) { nav.open(Route.Equalizer) }
        }

        val lastBackup by VelvetApp.backups.lastBackupAt.collectAsStateWithLifecycle()
        val exportBackup = rememberExportAction()
        val restoreBackup = rememberRestoreAction()
        SettingsGroup("Backup & Restore") {
            ToggleRow(
                title = "Back up automatically",
                subtitle = if (!VelvetApp.backups.autoSupported) "Needs Android 10 or newer. Use Export below instead"
                else "Keeps a copy in Download/VELVET that survives uninstalling" +
                    if (lastBackup > 0) " · auto-backup active" else "",
                checked = data.autoBackup && VelvetApp.backups.autoSupported,
                enabled = VelvetApp.backups.autoSupported,
                icon = AppIcons.Download,
                onChange = library::setAutoBackup,
            )
            SettingsDivider(inset = true)
            ActionRow(
                title = "Export backup",
                subtitle = "Save your playlists, likes and settings to a file you choose",
                icon = AppIcons.Download,
            ) { exportBackup() }
            SettingsDivider(inset = true)
            ActionRow(
                title = "Restore from backup",
                subtitle = "Pick a VELVET backup file; it's merged with what's here",
                icon = Icons.Default.Refresh,
            ) { restoreBackup() }
            SettingsDivider(inset = true)
            ActionRow(
                title = "Import a playlist",
                subtitle = "From Spotify, YouTube Music, or a CSV / text file",
                icon = AppIcons.QueueMusic,
            ) { nav.open(Route.Import) }
        }

        SettingsGroup("Storage & Privacy") {
            ActionRow(
                title = "Downloads",
                subtitle = "${data.downloads.size} songs saved offline",
                readout = "$downloadsMb MB",
                icon = AppIcons.Download,
            ) { nav.open(Route.Downloads) }
            SettingsDivider(inset = true)
            ActionRow(
                title = "Streaming cache",
                subtitle = "Up to 512 MB of recently played audio, cleared automatically",
                icon = Icons.Default.Info,
            )
            SettingsDivider(inset = true)
            ActionRow(
                title = "Clear listening history",
                subtitle = "${data.contextRecents.size.takeIf { it > 0 } ?: data.recent.size} items in Recently played",
                icon = AppIcons.History,
            ) {
                confirm = ConfirmRequest("Clear listening history?", "Recently played and Quick picks will start fresh.", "Clear history") {
                    library.clearRecent()
                    library.clearContextRecents()
                }
            }
            SettingsDivider(inset = true)
            ActionRow(
                title = "Clear search history",
                subtitle = "${data.searches.size} recent searches",
                icon = Icons.Default.Delete,
            ) {
                confirm = ConfirmRequest("Clear search history?", "Your recent searches will be removed.", "Clear history") {
                    library.clearSearches()
                }
            }
            SettingsDivider(inset = true)
            ActionRow(
                title = "Reset recommendation profile",
                subtitle = "Clears learned listening affinities, skips, and session taste state",
                icon = Icons.Default.Refresh,
            ) {
                confirm = ConfirmRequest("Reset recommendation profile?", "Your liked songs and playlists remain saved; personalized learning starts fresh.", "Reset profile") {
                    scope.launch {
                        library.clearListenEvents()
                        VelvetApp.userProfileRepository.resetLocalProfile()
                        Toast.makeText(context, "Recommendation profile reset", Toast.LENGTH_SHORT).show()
                    }
                }
            }
        }

        SettingsGroup("About") {
            if (updateInfo?.hasAppUpdate == true) {
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = MaterialTheme.colorScheme.primaryContainer,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 8.dp)
                        .clickable {
                            updateDialogInfo = updateInfo
                            showUpdateDialog = true
                        }
                ) {
                    Row(
                        modifier = Modifier.padding(16.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    text = "Update Available",
                                    style = MaterialTheme.typography.titleMedium,
                                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                                    fontWeight = FontWeight.Bold
                                )
                                Spacer(Modifier.width(8.dp))
                                Surface(
                                    color = MaterialTheme.colorScheme.primary,
                                    shape = RoundedCornerShape(6.dp)
                                ) {
                                    Text(
                                        text = "v${updateInfo?.latestVersion}",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onPrimary,
                                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                                        fontWeight = FontWeight.Bold
                                    )
                                }
                            }
                            Spacer(Modifier.height(4.dp))
                            Text(
                                text = "A newer stable build is available. Tap to review changelog and install.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.85f)
                            )
                        }
                        Spacer(modifier = Modifier.width(8.dp))
                        FilledTonalButton(
                            onClick = {
                                updateDialogInfo = updateInfo
                                showUpdateDialog = true
                            },
                            colors = ButtonDefaults.filledTonalButtonColors(
                                containerColor = MaterialTheme.colorScheme.primary,
                                contentColor = MaterialTheme.colorScheme.onPrimary
                            )
                        ) {
                            Text("Update")
                        }
                    }
                }
            }

            // Redesigned Software Update Card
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

            Surface(
                shape = RoundedCornerShape(14.dp),
                color = velvetColors.surface,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 6.dp)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .captureOriginOnPress(cornerRadiusDp = 14f)
                        .clickable(enabled = !checkingVersion, onClick = triggerManualUpdateCheck)
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Check for updates",
                            style = MaterialTheme.typography.titleMedium,
                            color = velvetColors.text,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Spacer(Modifier.height(3.dp))
                        Text(
                            text = when {
                                checkingVersion -> "Checking GitHub for newer releases…"
                                updateInfo?.hasAppUpdate == true -> "New update v${updateInfo?.latestVersion} available! Tap to review"
                                updateInfo?.isRateLimited == true -> "GitHub rate limit reached (cached info shown)"
                                updateInfo?.isOffline == true -> "Offline: Check your internet connection"
                                updateInfo != null -> "Up to date • Latest stable release"
                                else -> "Tap to verify latest stable release"
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = if (updateInfo?.hasAppUpdate == true) velvetColors.accentText else velvetColors.muted,
                        )
                    }
                    if (checkingVersion) {
                        Box(
                            modifier = Modifier
                                .padding(start = 12.dp)
                                .defaultMinSize(minWidth = 68.dp, minHeight = 36.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(20.dp),
                                strokeWidth = 2.dp,
                                color = velvetColors.accentText,
                            )
                        }
                    } else if (updateInfo?.hasAppUpdate == true) {
                        Button(
                            onClick = {
                                updateDialogInfo = updateInfo
                                showUpdateDialog = true
                            },
                            modifier = Modifier
                                .padding(start = 12.dp)
                                .defaultMinSize(minHeight = 36.dp)
                                .captureOriginOnPress(cornerRadiusDp = 10f),
                            shape = RoundedCornerShape(10.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = velvetColors.accent,
                                contentColor = velvetColors.onAccent,
                            ),
                            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
                        ) {
                            Text("Update", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
                        }
                    } else {
                        OutlinedButton(
                            enabled = !checkingVersion,
                            onClick = triggerManualUpdateCheck,
                            modifier = Modifier
                                .padding(start = 12.dp)
                                .defaultMinSize(minHeight = 36.dp),
                            shape = RoundedCornerShape(10.dp),
                            colors = ButtonDefaults.outlinedButtonColors(
                                containerColor = velvetColors.raised,
                                contentColor = velvetColors.text,
                            ),
                            border = androidx.compose.foundation.BorderStroke(1.dp, velvetColors.glassBorder),
                            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
                        ) {
                            Text("Check", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Medium)
                        }
                    }
                }
            }

            ToggleRow(
                "Check for updates automatically",
                "Checks once every 24 hours on Wi-Fi and notifies silently",
                data.autoUpdateCheck,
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
                    // Ask first; if denied, leave the toggle off and the job unscheduled.
                    requestAutoUpdateNotifications.launch(Manifest.permission.POST_NOTIFICATIONS)
                }
            }

            ActionRow(
                title = "Version",
                subtitle = "Velvet for Android • Build ${BuildConfig.VERSION_CODE}",
                readout = version,
            ) {
                // Developer options unlock: tap version text 7 times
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
            }

            if (data.developerOptionsUnlocked) {
                ActionRow(
                    title = "Developer options",
                    subtitle = "Playback diagnostics, crash info & recovery tools",
                    readout = "Enabled",
                ) {
                    nav.open(Route.Developer)
                }
            }
            val releasesUrl = BuildConfig.RELEASES_URL.ifBlank { UPSTREAM_RELEASES_URL }
            ActionRow("Project releases", "Opens the GitHub releases page") {
                openReleases(context, releasesUrl)
            }
        }

        Text(
            "VELVET is a modern Material 3 Expressive music player powered by YouTube Music, designed and crafted by Narayan. Features synchronized lyrics from LRCLIB, pure music streaming, lossless cache, and offline playback. Personal use only.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(16.dp),
        )
    }

    if (showUpdateDialog && updateDialogInfo != null) {
        val info = updateDialogInfo!!
        VelvetAlertDialog(
            onDismissRequest = {
                if (!isDownloading) {
                    showUpdateDialog = false
                }
            },
            canDismiss = !isDownloading,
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

                    if (info.isRateLimited) {
                        Spacer(Modifier.height(8.dp))
                        Text(
                            "GitHub API rate limit reached. Cached info shown.",
                            style = MaterialTheme.typography.labelSmall,
                            color = Color(0xFFE5A93C),
                        )
                    } else if (info.isOffline) {
                        Spacer(Modifier.height(8.dp))
                        Text(
                            "Network offline. Cached info shown.",
                            style = MaterialTheme.typography.labelSmall,
                            color = Color(0xFFE5A93C),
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
                                .height(130.dp)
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

                    if (isDownloading) {
                        Spacer(Modifier.height(16.dp))
                        LinearProgressIndicator(
                            progress = { downloadProgress },
                            modifier = Modifier.fillMaxWidth(),
                            color = velvetColors.accent,
                            trackColor = velvetColors.track,
                        )
                        Spacer(Modifier.height(4.dp))
                        Text(
                            text = downloadStatusText,
                            style = MaterialTheme.typography.labelSmall,
                            color = velvetColors.accentText,
                        )
                    }
                }
            },
            confirmButton = { dialog ->
                if (info.hasAppUpdate) {
                    FilledTonalButton(
                        enabled = !isDownloading,
                        onClick = {
                            if (!info.downloadUrl.endsWith(".apk", ignoreCase = true)) {
                                dialog.dismissThen {
                                    openReleases(context, info.downloadUrl)
                                    showUpdateDialog = false
                                }
                                return@FilledTonalButton
                            }
                            isDownloading = true
                            downloadProgress = 0f
                            downloadStatusText = "Connecting..."
                            scope.launch(Dispatchers.IO) {
                                val apkFile = AppUpdater.getUpdateFile(context)
                                try {
                                    AppUpdater.downloadApk(
                                        http = VelvetApp.http,
                                        downloadUrl = info.downloadUrl,
                                        destinationFile = apkFile,
                                    ) { downloaded, total ->
                                        if (total > 0) {
                                            downloadProgress = (downloaded.toFloat() / total.toFloat()).coerceIn(0f, 1f)
                                            val mbDown = downloaded / (1024 * 1024f)
                                            val mbTot = total / (1024 * 1024f)
                                            downloadStatusText = "Downloading: %.1f MB / %.1f MB (%.0f%%)".format(mbDown, mbTot, downloadProgress * 100)
                                        } else {
                                            val mbDown = downloaded / (1024 * 1024f)
                                            downloadStatusText = "Downloading: %.1f MB".format(mbDown)
                                        }
                                    }
                                    downloadStatusText = "Verifying SHA-256..."
                                    AppUpdater.verifySha256(apkFile, info.expectedSha256)

                                    downloadStatusText = "Verifying signing certificate..."
                                    AppUpdater.verifySigningCertificate(context, apkFile)

                                    withContext(Dispatchers.Main) {
                                        downloadStatusText = "Installing..."
                                        when (val result = AppUpdater.installApk(context, apkFile, info.latestVersionCode)) {
                                            is UpdateInstallResult.PromptLaunched -> {
                                                showToast("Installing update...", Toast.LENGTH_SHORT)
                                                dialog.dismissThen { showUpdateDialog = false }
                                            }
                                            is UpdateInstallResult.PermissionRequired -> {
                                                showToast("Please allow Velvet to install unknown apps, then tap Install again", Toast.LENGTH_LONG)
                                            }
                                            is UpdateInstallResult.Failure -> {
                                                showToast("Install error: ${result.reason}", Toast.LENGTH_LONG)
                                            }
                                        }
                                    }
                                } catch (e: Exception) {
                                    withContext(Dispatchers.Main) {
                                        showToast(e.message ?: "Update failed", Toast.LENGTH_LONG)
                                    }
                                } finally {
                                    withContext(Dispatchers.Main) {
                                        isDownloading = false
                                    }
                                }
                            }
                        },
                        colors = ButtonDefaults.filledTonalButtonColors(
                            containerColor = velvetColors.accent,
                            contentColor = velvetColors.onAccent,
                        ),
                    ) {
                        Text(if (isDownloading) "Downloading..." else "Download & Install")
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
                        enabled = !isDownloading,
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

/** Quiet divider used between logical groups inside one settings card. */
@Composable
private fun SettingsDivider(inset: Boolean = false) {
    HorizontalDivider(
        Modifier.padding(
            start = if (inset) 64.dp else 16.dp,
            end = 16.dp,
            top = 2.dp,
            bottom = 2.dp,
        ),
        color = velvetColors.glassBorder.copy(alpha = 0.65f),
    )
}

@Composable
private fun SettingsIconBadge(icon: ImageVector) {
    Box(
        modifier = Modifier
            .size(36.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(velvetColors.accent.copy(alpha = 0.14f))
            .border(1.dp, velvetColors.accent.copy(alpha = 0.22f), RoundedCornerShape(10.dp)),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = velvetColors.accentText,
            modifier = Modifier.size(18.dp),
        )
    }
}

@Composable
private fun SettingsHeroCard(
    version: String,
    accentName: String,
    isDarkTheme: Boolean,
    isHiRes: Boolean,
    autoplay: Boolean,
    downloadsCount: Int,
    downloadsMb: Long,
    onToggleTheme: () -> Unit,
    onToggleHiRes: () -> Unit,
    onToggleAutoplay: () -> Unit,
    onOpenDownloads: () -> Unit,
) {
    val heroShape = RoundedCornerShape(26.dp)
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp, vertical = 6.dp)
            .then(
                if (isLiquidGlass) {
                    Modifier.liquidGlassSurface(shape = heroShape, baseColor = velvetColors.raised)
                } else {
                    Modifier
                        .clip(heroShape)
                        .background(velvetColors.raised)
                        .border(1.dp, velvetColors.glassBorder, heroShape)
                },
            ),
    ) {
        Box(
            Modifier
                .fillMaxWidth()
                .background(
                    Brush.linearGradient(
                        colors = listOf(
                            velvetColors.accent.copy(alpha = 0.18f),
                            Color.Transparent,
                        ),
                    ),
                )
                .padding(16.dp),
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            "VELVET",
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.Bold,
                            color = velvetColors.text,
                        )
                        Text(
                            "$version • Build ${BuildConfig.VERSION_CODE}",
                            style = MaterialTheme.typography.bodySmall,
                            color = velvetColors.muted,
                        )
                    }
                    Surface(
                        shape = RoundedCornerShape(999.dp),
                        color = velvetColors.surface.copy(alpha = 0.72f),
                        border = androidx.compose.foundation.BorderStroke(1.dp, velvetColors.glassBorder),
                        modifier = Modifier
                            .clip(RoundedCornerShape(999.dp))
                            .clickable(onClick = onToggleTheme),
                    ) {
                        Text(
                            text = "${if (isDarkTheme) "Dark" else "Light"} • ${accentName.replaceFirstChar { it.uppercase() }}",
                            style = MaterialTheme.typography.labelMedium,
                            color = velvetColors.accentText,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                        )
                    }
                }
                Row(
                    Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    SettingsHeroChip(
                        label = if (isHiRes) "Hi-Res Audio" else "Data Saver",
                        active = isHiRes,
                        onClick = onToggleHiRes,
                    )
                    SettingsHeroChip(
                        label = if (autoplay) "Autoplay On" else "Autoplay Off",
                        active = autoplay,
                        onClick = onToggleAutoplay,
                    )
                    SettingsHeroChip(
                        label = "$downloadsCount Offline • $downloadsMb MB",
                        active = downloadsCount > 0,
                        onClick = onOpenDownloads,
                    )
                }
            }
        }
    }
}

@Composable
private fun SettingsHeroChip(
    label: String,
    active: Boolean,
    onClick: () -> Unit,
) {
    Surface(
        shape = RoundedCornerShape(999.dp),
        color = if (active) velvetColors.accent.copy(alpha = 0.18f) else velvetColors.surface.copy(alpha = 0.55f),
        border = androidx.compose.foundation.BorderStroke(
            1.dp,
            if (active) velvetColors.accent.copy(alpha = 0.42f) else velvetColors.glassBorder,
        ),
        modifier = Modifier
            .clip(RoundedCornerShape(999.dp))
            .clickable(onClick = onClick),
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = if (active) velvetColors.accentText else velvetColors.muted,
            maxLines = 1,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
        )
    }
}

@Composable
private fun SettingsGroup(text: String, content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(top = 20.dp, bottom = 10.dp, start = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(Modifier.size(7.dp).clip(CircleShape).background(velvetColors.accent))
            Spacer(Modifier.width(9.dp))
            Text(
                text.uppercase(),
                style = MaterialTheme.typography.labelLarge.copy(letterSpacing = 0.9.sp),
                color = velvetColors.accentText,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.padding(end = 12.dp),
            )
            HorizontalDivider(Modifier.weight(1f), color = velvetColors.glassBorder.copy(alpha = 0.5f))
        }
        val groupShape = RoundedCornerShape(24.dp)
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .then(
                    if (isLiquidGlass) {
                        Modifier.liquidGlassSurface(shape = groupShape, baseColor = velvetColors.raised)
                    } else {
                        Modifier
                            .clip(groupShape)
                            .background(velvetColors.raised)
                            .border(1.dp, velvetColors.glassBorder, groupShape)
                    },
                ),
        ) {
            Column(Modifier.fillMaxWidth().padding(vertical = 6.dp), content = content)
        }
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
        lightUncheckedTrack = MaterialTheme.colorScheme.surfaceVariant,
        lightUncheckedBorder = MaterialTheme.colorScheme.outline,
        lightUncheckedThumb = Color.White,
        lightUncheckedDot = MaterialTheme.colorScheme.onSurfaceVariant,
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
            .padding(horizontal = 16.dp, vertical = 12.dp),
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
                Text(subtitle, style = MaterialTheme.typography.bodySmall, color = velvetColors.muted)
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
    onClick: (() -> Unit)? = null,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .then(
                if (onClick != null) {
                    Modifier
                        .captureOriginOnPress(cornerRadiusDp = 16f)
                        .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
                } else {
                    Modifier
                },
            )
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) {
            SettingsIconBadge(icon)
            Spacer(Modifier.width(12.dp))
        }
        Column(Modifier.weight(1f)) {
            Text(
                title,
                style = MaterialTheme.typography.titleMedium,
                color = if (enabled) velvetColors.text else velvetColors.muted,
            )
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = velvetColors.muted)
        }
        if (readout != null) ConsoleReadout(readout, Modifier.padding(start = 8.dp))
        if (onClick != null) {
            Icon(
                Icons.AutoMirrored.Filled.KeyboardArrowRight,
                null,
                tint = velvetColors.muted,
            )
        }
    }
}

@Composable
private fun MusicLanguagesDialog(
    selected: List<String>,
    onDismiss: () -> Unit,
    onSave: (List<String>) -> Unit,
) {
    val allLanguages = remember { com.velvet.app.data.LanguageLocaleConfig.allLanguages.map { it.id } }
    val chosen = remember { mutableStateListOf<String>().apply { addAll(selected) } }

    VelvetAlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text("Listening languages", style = MaterialTheme.typography.titleLarge, color = velvetColors.text, fontWeight = FontWeight.Bold)
        },
        text = { _ ->
            Column(Modifier.fillMaxWidth()) {
                Text(
                    "Choose one or more languages for your personalized 'More for you' recommendations:",
                    style = MaterialTheme.typography.bodySmall,
                    color = velvetColors.muted,
                    modifier = Modifier.padding(bottom = 10.dp),
                )
                Column(
                    Modifier
                        .fillMaxWidth()
                        .heightIn(max = 320.dp)
                        .verticalScroll(rememberScrollState()),
                ) {
                    allLanguages.forEach { lang ->
                        val isChecked = lang in chosen
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .clickable {
                                    if (isChecked) {
                                        if (chosen.size > 1) chosen.remove(lang)
                                    } else {
                                        chosen.add(lang)
                                    }
                                }
                                .padding(vertical = 4.dp, horizontal = 4.dp),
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
                                onCheckedChange = { check ->
                                    if (check) chosen.add(lang) else if (chosen.size > 1) chosen.remove(lang)
                                },
                                colors = CheckboxDefaults.colors(
                                    checkedColor = velvetColors.accent,
                                    checkmarkColor = Color.White,
                                    uncheckedColor = velvetColors.muted,
                                ),
                            )
                        }
                    }
                }
            }
        },
        confirmButton = { dialog ->
            TextButton(onClick = { dialog.dismissThen { onSave(chosen.toList()) } }) {
                Text("Save", color = velvetColors.accentText, fontWeight = FontWeight.Bold)
            }
        },
        dismissButton = { dialog ->
            TextButton(onClick = { dialog.dismissThen(onDismiss) }) {
                Text("Cancel", color = velvetColors.muted)
            }
        },
    )
}

@Composable
private fun <T> ThemedRadioSelectionDialog(
    title: String,
    subtitle: String? = null,
    options: List<Triple<T, String, String?>>,
    selected: T,
    onSelect: (T) -> Unit,
    onDismiss: () -> Unit,
) {
    VelvetAlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Column {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleLarge,
                    color = velvetColors.text,
                    fontWeight = FontWeight.Bold,
                )
                if (!subtitle.isNullOrBlank()) {
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = velvetColors.muted,
                    )
                }
            }
        },
        text = { dialog ->
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                options.forEach { (value, label, desc) ->
                    val isSelected = (value == selected)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(14.dp))
                            .background(if (isSelected) velvetColors.accent.copy(alpha = 0.12f) else velvetColors.surface)
                            .border(
                                width = if (isSelected) 1.5.dp else 1.dp,
                                color = if (isSelected) velvetColors.accent.copy(alpha = 0.6f) else velvetColors.rule,
                                shape = RoundedCornerShape(14.dp),
                            )
                            .clickable {
                                dialog.dismissThen {
                                    onSelect(value)
                                    onDismiss()
                                }
                            }
                            .padding(horizontal = 14.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = label,
                                style = MaterialTheme.typography.bodyMedium.copy(
                                    fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                                ),
                                color = if (isSelected) velvetColors.accentText else velvetColors.text,
                            )
                            if (!desc.isNullOrBlank()) {
                                Spacer(Modifier.height(2.dp))
                                Text(
                                    text = desc,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (isSelected) velvetColors.accentText.copy(alpha = 0.85f) else velvetColors.muted,
                                )
                            }
                        }
                        Spacer(Modifier.width(8.dp))
                        RadioButton(
                            selected = isSelected,
                            onClick = {
                                dialog.dismissThen {
                                    onSelect(value)
                                    onDismiss()
                                }
                            },
                            colors = RadioButtonDefaults.colors(
                                selectedColor = velvetColors.accent,
                                unselectedColor = velvetColors.muted,
                            ),
                        )
                    }
                }
            }
        },
        confirmButton = { dialog ->
            TextButton(onClick = { dialog.dismissThen(onDismiss) }) {
                Text("Close", color = velvetColors.accentText, fontWeight = FontWeight.SemiBold)
            }
        },
    )
}

