package com.velvet.app.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.os.Build
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import com.velvet.app.data.YouTubeMusicInnertube
import com.velvet.app.diagnostics.QueueHealthMonitor
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Request
import org.json.JSONObject
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.velvet.app.BuildConfig
import com.velvet.app.diagnostics.CheckResult
import com.velvet.app.VelvetApp
import com.velvet.app.diagnostics.DiagnosticRunner
import androidx.compose.material3.Switch
import com.velvet.app.diagnostics.DiagnosticsLogger
import com.velvet.app.diagnostics.DiagnosticsVerdict
import com.velvet.app.diagnostics.LastErrorInfo
import com.velvet.app.diagnostics.LastErrorTracker
import com.velvet.app.diagnostics.LogEntry
import com.velvet.app.engine.EnginePlaybackService
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
private fun DevAppHealthCard() {
    val context = LocalContext.current
    val runtime = remember { Runtime.getRuntime() }
    val usedMb = remember { ((runtime.totalMemory() - runtime.freeMemory()) / (1024L * 1024L)).coerceAtLeast(1L) }
    val maxMb = remember { (runtime.maxMemory() / (1024L * 1024L)).coerceAtLeast(1L) }
    val cacheMb by androidx.compose.runtime.produceState(0L) {
        value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            runCatching { com.velvet.app.engine.EngineSongCache.cacheBytes(context) / (1024L * 1024L) }.getOrDefault(0L)
        }
    }
    val lib = remember { VelvetApp.library.data.value }
    val searchCode = YouTubeMusicInnertube.lastSearchHttpCode
    val searchStatusText = when (searchCode) {
        0 -> "Idle"
        in 200..299 -> "OK (HTTP $searchCode)"
        403, 429 -> "Rate-Limited (HTTP $searchCode)"
        -1 -> "Network Error"
        else -> "HTTP $searchCode"
    }
    val searchStatusColor = when (searchCode) {
        in 200..299 -> Color(0xFF22C55E)
        403, 429, -1 -> velvetColors.danger
        else -> velvetColors.muted
    }
    val memColor = when {
        usedMb.toFloat() / maxMb.toFloat() > 0.80f -> velvetColors.danger
        usedMb.toFloat() / maxMb.toFloat() > 0.60f -> Color(0xFFF59E0B)
        else -> Color(0xFF22C55E)
    }
    val queueSummary = remember {
        runCatching {
            val ahead = PlayerConnection.queue.count { it.qid != "current" }
            val playing = if (PlayerConnection.isPlaying) "Playing" else "Idle"
            "$playing • $ahead upcoming"
        }.getOrDefault("Idle")
    }

    DevSectionCard(title = "App Health") {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 4.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("Memory (RAM Heap)", style = MaterialTheme.typography.bodySmall, color = velvetColors.muted)
            Text("$usedMb / $maxMb MB", style = MaterialTheme.typography.bodySmall, color = memColor, fontWeight = FontWeight.SemiBold)
        }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 4.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("YTM Search API", style = MaterialTheme.typography.bodySmall, color = velvetColors.muted)
            Text(searchStatusText, style = MaterialTheme.typography.bodySmall, color = searchStatusColor, fontWeight = FontWeight.SemiBold)
        }
        InfoRow("Playback & Queue", queueSummary)
        InfoRow("Stream Cache", "$cacheMb MB")
        InfoRow("Library", "${lib.liked.size} liked • ${lib.playlists.size} playlists • ${lib.downloads.size} downloads")
        InfoRow("SDK Range", "min ${BuildConfig.MIN_SDK_VERSION} • target ${BuildConfig.TARGET_SDK_VERSION} • compile ${BuildConfig.COMPILE_SDK_VERSION}")
    }
}

private data class DependencyEntry(
    val label: String,
    val installed: String,
    val githubRepo: String?,
    val latest: String? = null,
    val status: String? = null,
)

private fun normalizeVersion(raw: String): String =
    raw.trim().removePrefix("v").removePrefix("V").removePrefix("release-")

private fun fetchLatestGithubTag(repo: String): String? = runCatching {
    val req = Request.Builder()
        .url("https://api.github.com/repos/$repo/releases/latest")
        .header("Accept", "application/vnd.github+json")
        .header("User-Agent", "VELVET/${BuildConfig.VERSION_NAME}")
        .build()
    VelvetApp.http.newCall(req).execute().use { resp ->
        if (!resp.isSuccessful) return@use null
        val body = resp.body.string()
        JSONObject(body).optString("tag_name").takeIf { it.isNotBlank() }
    }
}.getOrNull() ?: runCatching {
    val req = Request.Builder()
        .url("https://api.github.com/repos/$repo/tags?per_page=1")
        .header("Accept", "application/vnd.github+json")
        .header("User-Agent", "VELVET/${BuildConfig.VERSION_NAME}")
        .build()
    VelvetApp.http.newCall(req).execute().use { resp ->
        if (!resp.isSuccessful) return@use null
        val body = resp.body.string()
        val arr = org.json.JSONArray(body)
        if (arr.length() > 0) arr.getJSONObject(0).optString("name").takeIf { it.isNotBlank() } else null
    }
}.getOrNull()

@Composable
private fun DevDependenciesUpdateCard() {
    val scope = rememberCoroutineScope()
    val initial = remember {
        listOf(
            // Core App & Streaming Engines
            DependencyEntry("VELVET App", BuildConfig.VERSION_NAME, "Rkjbad50/velvet"),
            DependencyEntry("YouTube Music InnerTube", "WEB_REMIX 1.20241120", null, status = "Live YouTube Music API (Search / Browse / Radio)"),
            DependencyEntry("JioSaavn Stream API", "v4 (web6dot0)", null, status = "Primary 320K AAC stream engine (YTM fallback)"),
            DependencyEntry("NewPipeExtractor", BuildConfig.NEWPIPE_VERSION, "TeamNewPipe/NewPipeExtractor"),
            DependencyEntry("nanojson", "e9d656ddb4", null, status = "Pinned to NewPipeExtractor commit"),
            DependencyEntry("LRCLIB Lyrics API", "v1 (lrclib.net)", null, status = "Synced & plain lyrics provider"),
            DependencyEntry("GitHub Releases API", "REST v3", null, status = "App & dependency update checks"),
            // Networking, Media & Image
            DependencyEntry("Media3 (ExoPlayer)", BuildConfig.MEDIA3_VERSION, "androidx/media"),
            DependencyEntry("OkHttp", BuildConfig.OKHTTP_VERSION, "square/okhttp"),
            DependencyEntry("Coil Image Loader", "3.7.0", "coil-kt/coil"),
            // Language, UI & Runtime
            DependencyEntry("Kotlin", BuildConfig.KOTLIN_VERSION, "JetBrains/kotlin"),
            DependencyEntry("Jetpack Compose BOM", BuildConfig.COMPOSE_VERSION, null, status = "Latest Compose BOM (SDK 37)"),
            DependencyEntry("kotlinx.coroutines", "1.11.0", "Kotlin/kotlinx.coroutines"),
            DependencyEntry("kotlinx.serialization", "1.13.0", "Kotlin/kotlinx.serialization"),
            // AndroidX & Platform
            DependencyEntry("AndroidX Core KTX", "1.19.0", null, status = "Platform core utilities"),
            DependencyEntry("AndroidX Activity Compose", "1.9.3", null, status = "Edge-to-edge & back handling"),
            DependencyEntry("AndroidX Lifecycle Compose", "2.8.7", null, status = "ViewModel & StateFlow lifecycle"),
            DependencyEntry("AndroidX Palette KTX", "1.1.0", null, status = "Dynamic cover art color extraction"),
            DependencyEntry("AndroidX ProfileInstaller", "1.4.1", null, status = "Startup baseline profile installer"),
            DependencyEntry("Desugar JDK Libs NIO", "2.1.5", null, status = "Java time / NIO backport"),
        )
    }
    var entries by remember { mutableStateOf(initial) }
    var checking by remember { mutableStateOf(false) }

    DevSectionCard(title = "Dependencies, APIs & Updates") {
        entries.forEachIndexed { idx, entry ->
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 5.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = entry.label,
                        style = MaterialTheme.typography.bodyMedium,
                        color = velvetColors.text,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier
                            .weight(1f)
                            .padding(end = 10.dp),
                    )
                    Text(
                        text = entry.installed,
                        style = MaterialTheme.typography.bodySmall,
                        fontFamily = FontFamily.Monospace,
                        color = velvetColors.muted,
                        textAlign = androidx.compose.ui.text.style.TextAlign.End,
                    )
                }
                if (entry.latest != null) {
                    val isUpToDate = normalizeVersion(entry.latest) == normalizeVersion(entry.installed) ||
                        entry.latest.contains(normalizeVersion(entry.installed), ignoreCase = true)
                    val badgeColor = if (isUpToDate) Color(0xFF22C55E) else Color(0xFFF59E0B)
                    Text(
                        text = if (isUpToDate) {
                            "Latest: ${entry.latest}  •  Up to date"
                        } else {
                            "Latest: ${entry.latest}  •  Update available"
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = badgeColor,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.padding(top = 2.dp),
                    )
                } else if (entry.status != null) {
                    Text(
                        text = entry.status,
                        style = MaterialTheme.typography.labelSmall,
                        color = velvetColors.muted,
                        modifier = Modifier.padding(top = 2.dp),
                    )
                }
            }
            if (idx < entries.lastIndex) {
                HorizontalDivider(color = velvetColors.rule.copy(alpha = 0.55f))
            }
        }

        Spacer(Modifier.height(10.dp))

        FilledTonalButton(
            onClick = {
                if (checking) return@FilledTonalButton
                checking = true
                scope.launch {
                    val updated = withContext(Dispatchers.IO) {
                        entries.map { entry ->
                            val repo = entry.githubRepo ?: return@map entry
                            val latest = fetchLatestGithubTag(repo)
                            if (latest != null) {
                                entry.copy(latest = latest, status = null)
                            } else {
                                entry.copy(status = "Could not check (offline or rate-limited)")
                            }
                        }
                    }
                    entries = updated
                    checking = false
                }
            },
            enabled = !checking,
            modifier = Modifier.fillMaxWidth(),
        ) {
            if (checking) {
                CircularProgressIndicator(
                    modifier = Modifier.size(16.dp),
                    strokeWidth = 2.dp,
                )
                Spacer(Modifier.width(8.dp))
                Text("Checking latest versions…")
            } else {
                Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text("Check Dependency Updates")
            }
        }
    }
}

@Composable
fun DeveloperScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    val lastError by LastErrorTracker.lastError.collectAsStateWithLifecycle()
    val diagState by DiagnosticRunner.state.collectAsStateWithLifecycle()
    val logEntries by DiagnosticsLogger.entries.collectAsStateWithLifecycle()

    Column(
        Modifier
            .fillMaxSize()
            .background(velvetColors.background)
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 20.dp),
    ) {
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = onBack) {
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                    contentDescription = "Back",
                    tint = velvetColors.text,
                )
            }
            Spacer(Modifier.width(8.dp))
            Column {
                Text(
                    text = "Developer Options",
                    style = MaterialTheme.typography.titleLarge,
                    color = velvetColors.text,
                    fontWeight = FontWeight.Bold,
                )
                Text(
                    text = "Playback diagnostics, crash info & recovery tools",
                    style = MaterialTheme.typography.bodySmall,
                    color = velvetColors.muted,
                )
            }
        }

        Spacer(Modifier.height(20.dp))

        DevLastCrashCard()

        Spacer(Modifier.height(16.dp))

        DevSectionCard(title = "App & Device Info") {
            InfoRow("App Version", "${BuildConfig.VERSION_NAME} (Build ${BuildConfig.VERSION_CODE})")
            InfoRow("Git Commit", BuildConfig.GIT_COMMIT)
            InfoRow("Device", "${Build.MANUFACTURER} ${Build.MODEL}")
            InfoRow("Android Version", "Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})")
        }

        Spacer(Modifier.height(16.dp))

        DevAppHealthCard()

        Spacer(Modifier.height(16.dp))

        DevDependenciesUpdateCard()

        Spacer(Modifier.height(16.dp))

        DevSectionCard(title = "Last Playback Error") {
            val err = lastError
            if (err == null) {
                Text(
                    text = "No playback or streaming errors recorded.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = velvetColors.muted,
                    modifier = Modifier.padding(vertical = 8.dp),
                )
            } else {
                val timeStr = remember(err.timestamp) {
                    SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date(err.timestamp))
                }
                InfoRow("Error", err.errorCodeName)
                InfoRow("Time", timeStr)
                if (err.httpStatus != null) {
                    InfoRow("HTTP Status", err.httpStatus.toString())
                }
                if (!err.videoId.isNullOrBlank()) {
                    InfoRow("Track ID", err.videoId)
                }

                if (err.causeChain.isNotEmpty()) {
                    Spacer(Modifier.height(8.dp))
                    Text(
                        text = "Details:",
                        style = MaterialTheme.typography.bodySmall,
                        fontWeight = FontWeight.Bold,
                        color = velvetColors.text,
                    )
                    err.causeChain.forEachIndexed { idx, cause ->
                        Text(
                            text = "  ${idx + 1}. $cause",
                            style = MaterialTheme.typography.bodySmall,
                            fontFamily = FontFamily.Monospace,
                            color = velvetColors.danger,
                            modifier = Modifier.padding(vertical = 2.dp),
                        )
                    }
                }

                Spacer(Modifier.height(8.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    Text(
                        text = "Clear Last Error",
                        color = velvetColors.accentText,
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .clickable { LastErrorTracker.clear() }
                            .padding(horizontal = 8.dp, vertical = 4.dp),
                    )
                }
            }
        }

        Spacer(Modifier.height(16.dp))

        val libraryData by VelvetApp.library.data.collectAsStateWithLifecycle()

        DevSectionCard(title = "Playback Diagnostics") {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Column(Modifier.weight(1f).padding(end = 12.dp)) {
                    Text(
                        text = "Verbose logging",
                        style = MaterialTheme.typography.titleSmall,
                        color = velvetColors.text,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        text = "Include PERF-DEBUG, swipe, and prefetch INFO logs",
                        style = MaterialTheme.typography.bodySmall,
                        color = velvetColors.muted,
                    )
                }
                Switch(
                    checked = libraryData.verboseLogging,
                    onCheckedChange = { VelvetApp.library.setVerboseLogging(it) },
                )
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Column(Modifier.weight(1f).padding(end = 12.dp)) {
                    Text(
                        text = "JioSaavn album fallback",
                        style = MaterialTheme.typography.titleSmall,
                        color = velvetColors.text,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        text = "Temp AAC 320K fix: use autocomplete albums when search returns empty",
                        style = MaterialTheme.typography.bodySmall,
                        color = velvetColors.muted,
                    )
                }
                Switch(
                    checked = libraryData.jioSaavnAlbumFallback,
                    onCheckedChange = { VelvetApp.library.setJioSaavnAlbumFallback(it) },
                )
            }
            Button(
                onClick = {
                    scope.launch { DiagnosticRunner.runDiagnostics(context) }
                },
                enabled = !diagState.isRunning,
                colors = ButtonDefaults.buttonColors(containerColor = velvetColors.accent),
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(10.dp),
            ) {
                if (diagState.isRunning) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(18.dp),
                        color = velvetColors.onAccent,
                        strokeWidth = 2.dp,
                    )
                    Spacer(Modifier.width(8.dp))
                    Text("Running Checks...", color = velvetColors.onAccent)
                } else {
                    Icon(Icons.Default.Refresh, contentDescription = null, tint = velvetColors.onAccent)
                    Spacer(Modifier.width(8.dp))
                    Text("Run Diagnostics", color = velvetColors.onAccent, fontWeight = FontWeight.Bold)
                }
            }

            if (diagState.verdict != null) {
                Spacer(Modifier.height(12.dp))
                val isHealthy = diagState.verdict == DiagnosticsVerdict.HEALTHY
                val bannerBg = if (isHealthy) Color(0xFF1B5E20) else Color(0xFFB71C1C)
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(8.dp))
                        .background(bannerBg)
                        .padding(12.dp),
                ) {
                    Column {
                        Text(
                            text = "VERDICT: ${diagState.verdict!!.plainText}",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = Color.White,
                        )
                        Text(
                            text = when (diagState.verdict!!) {
                                DiagnosticsVerdict.HEALTHY -> "All checks passed. Audio playback pipeline is healthy."
                                DiagnosticsVerdict.NETWORK_PROBLEM -> "Cannot reach streaming servers. Check Wi-Fi or mobile data."
                                DiagnosticsVerdict.URL_EXPIRED_OR_BLOCKED -> "Stream URL expired or blocked. Try clearing stream cache below."
                                DiagnosticsVerdict.EXTRACTOR_OUTDATED -> "YouTube stream format changed or extractor could not parse the track."
                                DiagnosticsVerdict.SONG_SPECIFIC -> "Track has age or region restrictions."
                                DiagnosticsVerdict.UNKNOWN_FAILURE -> "Diagnostics detected an unexpected playback failure."
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = Color(0xFFECEFF1),
                        )
                    }
                }
            }

            if (diagState.results.isNotEmpty()) {
                Spacer(Modifier.height(12.dp))
                diagState.results.forEach { res ->
                    DiagnosticStepRow(res)
                }
            }
        }

        Spacer(Modifier.height(16.dp))

        DevSectionCard(title = "Recovery & Support") {
            ActionTile(
                title = "Clear Stream Cache",
                subtitle = "Clears cached audio links and temporary media cache",
                onClick = {
                    scope.launch {
                        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                            com.velvet.app.engine.EngineSongCache.clear(context)
                        }
                        Toast.makeText(context, "Stream cache cleared", Toast.LENGTH_SHORT).show()
                    }
                },
            )

            HorizontalDivider(color = velvetColors.rule, thickness = 1.dp)

            ActionTile(
                title = "Re-resolve Current Song & Retry",
                subtitle = "Forces fresh audio resolution for the current track",
                onClick = {
                    EnginePlaybackService.reloadCurrent()
                    Toast.makeText(context, "Re-resolving track...", Toast.LENGTH_SHORT).show()
                },
            )

            HorizontalDivider(color = velvetColors.rule, thickness = 1.dp)

            ActionTile(
                title = "Reset Audio Engine",
                subtitle = "Reinitializes streaming extractor state",
                onClick = {
                    DiagnosticRunner.resetExtractor(context)
                    Toast.makeText(context, "Audio engine reset", Toast.LENGTH_SHORT).show()
                },
            )

            HorizontalDivider(color = velvetColors.rule, thickness = 1.dp)

            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedButton(
                    onClick = {
                        val report = buildDiagnosticsReportText(lastError, diagState.results, diagState.verdict, logEntries)
                        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                        clipboard.setPrimaryClip(ClipData.newPlainText("VELVET Diagnostics Report", report))
                        Toast.makeText(context, "Report copied to clipboard", Toast.LENGTH_SHORT).show()
                    },
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(8.dp),
                ) {
                    Text("Copy Report", color = velvetColors.text, fontSize = 13.sp)
                }

                FilledTonalButton(
                    onClick = {
                        val report = buildDiagnosticsReportText(lastError, diagState.results, diagState.verdict, logEntries)
                        val sendIntent = Intent().apply {
                            action = Intent.ACTION_SEND
                            putExtra(Intent.EXTRA_TEXT, report)
                            type = "text/plain"
                        }
                        val shareIntent = Intent.createChooser(sendIntent, "Share VELVET Diagnostics")
                        try {
                            context.startActivity(shareIntent)
                        } catch (_: android.content.ActivityNotFoundException) {
                            Toast.makeText(context, "No share app available", Toast.LENGTH_SHORT).show()
                        }
                    },
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(8.dp),
                ) {
                    Icon(Icons.Default.Share, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("Export Report", fontSize = 13.sp)
                }
            }
        }

        Spacer(Modifier.height(40.dp))
    }
}

@Composable
private fun DevSectionCard(title: String, content: @Composable () -> Unit) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        color = velvetColors.surface,
        shape = RoundedCornerShape(12.dp),
    ) {
        Column(Modifier.padding(16.dp)) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                color = velvetColors.accentText,
            )
            Spacer(Modifier.height(12.dp))
            content()
        }
    }
}

@Composable
private fun InfoRow(label: String, value: String) {
    Row(
        Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodySmall,
            color = velvetColors.muted,
        )
        Text(
            text = value,
            style = MaterialTheme.typography.bodySmall,
            fontWeight = FontWeight.Medium,
            fontFamily = FontFamily.Monospace,
            color = velvetColors.text,
        )
    }
}

@Composable
private fun DiagnosticStepRow(res: CheckResult) {
    Row(
        Modifier
            .fillMaxWidth()
            .padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(24.dp)
                .clip(CircleShape)
                .background(if (res.passed) Color(0xFF2E7D32) else Color(0xFFC62828)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = if (res.passed) Icons.Default.Check else Icons.Default.Close,
                contentDescription = null,
                tint = Color.White,
                modifier = Modifier.size(16.dp),
            )
        }
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(
                text = "${res.step.stepNumber}. ${res.step.title}",
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.SemiBold,
                color = velvetColors.text,
            )
            if (res.detail.isNotBlank()) {
                Text(
                    text = res.detail,
                    style = MaterialTheme.typography.bodySmall,
                    color = if (res.passed) velvetColors.muted else Color(0xFFFF8A80),
                    fontFamily = FontFamily.Monospace,
                )
            }
        }
        Text(
            text = "${res.latencyMs} ms",
            style = MaterialTheme.typography.labelSmall,
            fontFamily = FontFamily.Monospace,
            color = velvetColors.muted,
        )
    }
}

@Composable
private fun ActionTile(title: String, subtitle: String, onClick: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .clickable(onClick = onClick)
            .padding(vertical = 10.dp, horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold, color = velvetColors.text)
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = velvetColors.muted)
        }
    }
}

internal fun buildDiagnosticsReportText(
    lastError: LastErrorInfo?,
    results: List<CheckResult>,
    verdict: DiagnosticsVerdict?,
    logs: List<LogEntry>,
): String = buildString {
    appendLine("=== VELVET SUPPORT REPORT ===")
    appendLine("Timestamp: ${SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.getDefault()).format(Date())}")
    appendLine("App: ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})")
    appendLine("Device: ${Build.MANUFACTURER} ${Build.MODEL}")
    appendLine("Android: ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})")
    appendLine()
    appendLine("--- LAST PLAYBACK ERROR ---")
    if (lastError != null) {
        appendLine("Error Code: ${lastError.errorCodeName}")
        appendLine("HTTP Status: ${lastError.httpStatus ?: "N/A"}")
        appendLine("Track ID: ${lastError.videoId ?: "N/A"}")
        appendLine("Causes:")
        lastError.causeChain.forEach { appendLine("  - $it") }
    } else {
        appendLine("None recorded")
    }
    appendLine()
    appendLine("--- DIAGNOSTICS ---")
    appendLine("VERDICT: ${verdict?.plainText ?: "Not run"}")
    results.forEach { res ->
        val mark = if (res.passed) "[PASS]" else "[FAIL]"
        appendLine("$mark Step ${res.step.stepNumber}: ${res.step.title} (${res.latencyMs} ms) - ${res.detail}")
    }
    appendLine()
    appendLine("--- RECENT LOGS (Last ${logs.takeLast(50).size}) ---")
    logs.takeLast(50).forEach { entry ->
        appendLine("[${entry.level.name}] [${entry.tag}] ${entry.message}")
    }
}
