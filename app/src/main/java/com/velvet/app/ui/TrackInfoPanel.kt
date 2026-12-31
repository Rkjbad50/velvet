package com.velvet.app.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.velvet.app.data.AlbumRef
import com.velvet.app.data.AppDisplayLocale
import com.velvet.app.data.ArtistCredit
import com.velvet.app.data.ArtistRef
import com.velvet.app.data.YouTubeMusicInnertube
import com.velvet.app.diagnostics.DiagnosticsLogger
import com.velvet.app.search.SearchFilter
import com.velvet.app.search.VelvetSearch
import com.velvet.app.data.Song
import com.velvet.app.data.StreamResolver
import com.velvet.app.search.BrowseCard
import com.velvet.app.search.BrowseTarget
import java.util.Locale

internal data class TrackInfoEntry(val label: String, val value: String, val copyable: Boolean = false)

/**
 * Builds Track Info rows for the song menu sheet.
 * Strictly reports `"Unknown"` instead of guessing when a field is missing.
 */
internal fun buildTrackInfoRows(song: Song, resolved: StreamResolver.Resolved?): List<TrackInfoEntry> {
    val artists = when {
        song.artistCredits.isNotEmpty() -> song.artistCredits.joinToString(", ") { it.name }.ifBlank { "Unknown" }
        song.artist.isNotBlank() -> song.artist
        else -> "Unknown"
    }
    val duration = if (song.durationSec > 0L) {
        String.format(Locale.ROOT, "%d:%02d", song.durationSec / 60L, song.durationSec % 60L)
    } else "Unknown"
    val source = when (resolved?.clientId?.uppercase(Locale.ROOT)) {
        "JIOSAAVN" -> "JioSaavn"
        "ANDROID_VR" -> "YouTube Music (ANDROID_VR)"
        "NEWPIPE" -> "YouTube Music (NewPipe)"
        "VISIONOS" -> "YouTube Music (VisionOS)"
        else -> "Unknown"
    }
    return listOf(
        TrackInfoEntry("Title", song.title.ifBlank { "Unknown" }),
        TrackInfoEntry("Artists", artists),
        TrackInfoEntry("Album", song.album?.takeIf { it.isNotBlank() } ?: "Unknown"),
        TrackInfoEntry("Duration", duration),
        TrackInfoEntry("Video ID", song.id.ifBlank { "Unknown" }, copyable = song.id.isNotBlank()),
        TrackInfoEntry("Audio source", source),
        TrackInfoEntry("Quality", resolved?.quality?.takeIf { it.isNotBlank() } ?: "Unknown"),
    )
}

/** Matches an album search result only when both album name and artist name match. */
internal fun matchAlbumFromCards(song: Song, cards: List<BrowseCard>): AlbumRef? {
    val albumName = song.album?.trim()?.lowercase(Locale.ROOT)?.takeIf { it.isNotEmpty() } ?: return null
    val primaryArtist = song.artist.split(',', '&').firstOrNull()?.trim()?.lowercase(Locale.ROOT).orEmpty()
    if (primaryArtist.isEmpty()) return null
    return cards
        .mapNotNull { (it.target as? BrowseTarget.AlbumTarget)?.album }
        .firstOrNull { ref ->
            val refTitle = ref.title.trim().lowercase(Locale.ROOT)
            val refSub = ref.subtitle.trim().lowercase(Locale.ROOT)
            (refTitle == albumName || refTitle.contains(albumName)) && refSub.contains(primaryArtist)
        }
}

private val ARTIST_NAME_DELIMITERS = Regex(
    """\s*(?:,|&|\band\b|\bfeat\.?\b|\bft\.?\b)\s*""",
    RegexOption.IGNORE_CASE,
)

/** Splits combined multi-artist strings (e.g. "A, B feat. C & D") into distinct artist names. */
internal fun splitArtistNames(raw: String): List<String> = raw
    .split(ARTIST_NAME_DELIMITERS)
    .map { it.trim().trim(',', '&', '.') }
    .filter { it.isNotBlank() }
    .distinctBy { it.lowercase(Locale.ROOT) }

/**
 * Returns individual selectable artist options for "Go to artist".
 * Prefers structured [Song.artistCredits] when present, and splits combined names otherwise
 * (e.g. JioSaavn tracks whose [Song.artist] is comma-separated with no [Song.artistUrl]).
 */
internal fun resolveArtistOptions(song: Song): List<ArtistCredit> {
    val credits = song.artistCredits
        .map { ArtistCredit(it.name.trim(), it.url?.takeIf { u -> u.isNotBlank() }) }
        .filter { it.name.isNotBlank() }
        .distinctBy { it.name.lowercase(Locale.ROOT) }
    if (credits.size > 1) return credits
    if (credits.size == 1) {
        val parts = splitArtistNames(credits.first().name)
        return if (parts.size > 1) {
            parts.mapIndexed { i, name -> ArtistCredit(name, if (i == 0) credits.first().url else null) }
        } else {
            credits
        }
    }
    val names = splitArtistNames(song.artist)
    return names.mapIndexed { i, name ->
        ArtistCredit(name, if (i == 0) song.artistUrl?.takeIf { it.isNotBlank() } else null)
    }
}

/** Matches an artist search result by normalized score (handles punctuation, spacing, and token order). */
internal fun matchArtistByName(artistName: String, cards: List<BrowseCard>): ArtistRef? {
    val target = artistName.trim()
    if (target.isEmpty()) return null
    val artists = cards.mapNotNull { (it.target as? BrowseTarget.ArtistTarget)?.artist }
    return pickBestArtistMatch(target, artists)
}

private fun pickBestArtistMatch(artistName: String, candidates: List<ArtistRef>): ArtistRef? {
    if (candidates.isEmpty()) return null
    val target = artistName.trim().lowercase(Locale.ROOT)
    val bestScored = candidates
        .map { it to YouTubeMusicInnertube.artistMatchScore(artistName, it.name) }
        .maxByOrNull { it.second }
    if (bestScored != null && bestScored.second >= 60) return bestScored.first
    return candidates.firstOrNull { it.name.trim().lowercase(Locale.ROOT) == target }
        ?: candidates.firstOrNull { it.name.trim().lowercase(Locale.ROOT).contains(target) }
        ?: candidates.firstOrNull { target.contains(it.name.trim().lowercase(Locale.ROOT)) }
}

/**
 * Fast, resilient 3-tier artist resolver for "Go to artist":
 * 1. Direct InnerTube artist search (`searchArtists`, 1 call, scored matching)
 * 2. Filtered YTM Artists tab (`VelvetSearch.searchCards(..., ARTISTS)`)
 * 3. Relaxed InnerTube artist search (`relaxed = true`) for channels missing strict artist pageType
 */
internal suspend fun resolveArtistByName(artistName: String): ArtistRef? {
    val clean = artistName.trim()
    if (clean.isEmpty()) return null
    val gl = AppDisplayLocale.gl()
    val hl = AppDisplayLocale.hl()

    val direct = runCatching {
        YouTubeMusicInnertube.searchArtists(clean, limit = 15, glOverride = gl, hlOverride = hl)
    }.getOrDefault(emptyList())
    pickBestArtistMatch(clean, direct)?.let {
        DiagnosticsLogger.i("GoToArtist", "tier1 matched '$clean' -> '${it.name}' (${it.url})")
        return it
    }

    val filteredCards = runCatching {
        VelvetSearch.searchCards(clean, SearchFilter.ARTISTS, gl, hl)
    }.getOrDefault(emptyList())
    matchArtistByName(clean, filteredCards)?.let {
        DiagnosticsLogger.i("GoToArtist", "tier2 matched '$clean' -> '${it.name}' (${it.url})")
        return it
    }

    val relaxed = runCatching {
        YouTubeMusicInnertube.searchArtists(clean, limit = 15, glOverride = gl, hlOverride = hl, relaxed = true)
    }.getOrDefault(emptyList())
    pickBestArtistMatch(clean, relaxed)?.let {
        DiagnosticsLogger.i("GoToArtist", "tier3 matched '$clean' -> '${it.name}' (${it.url})")
        return it
    }

    DiagnosticsLogger.w(
        "GoToArtist",
        "no match for '$clean' (direct=${direct.size}, filtered=${filteredCards.size}, relaxed=${relaxed.size})",
    )
    return null
}

/** Matches an artist search result by normalized primary artist name. */
internal fun matchArtistFromCards(song: Song, cards: List<BrowseCard>): ArtistRef? {
    val primaryArtist = splitArtistNames(song.artist).firstOrNull().orEmpty()
    return matchArtistByName(primaryArtist, cards)
}

@Composable
internal fun TrackInfoPanel(song: Song, onBack: () -> Unit) {
    val context = LocalContext.current
    val resolved = remember(song.id) { StreamResolver.peek(song.id) }
    val rows = remember(song, resolved) { buildTrackInfoRows(song, resolved) }

    SheetAction(Icons.AutoMirrored.Filled.ArrowBack, "Back") { onBack() }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp, vertical = 6.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        rows.forEach { entry ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .then(
                        if (entry.copyable) {
                            Modifier.clickable {
                                val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                cm.setPrimaryClip(ClipData.newPlainText(entry.label, entry.value))
                                Toast.makeText(context, "${entry.label} copied", Toast.LENGTH_SHORT).show()
                            }
                        } else {
                            Modifier
                        },
                    ),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(entry.label, style = MaterialTheme.typography.bodySmall, color = velvetColors.muted)
                Text(
                    entry.value,
                    style = MaterialTheme.typography.bodyMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(start = 16.dp),
                )
            }
        }
    }
    Spacer(Modifier.height(24.dp))
}
