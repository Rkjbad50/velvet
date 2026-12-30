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
import com.velvet.app.data.ArtistRef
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

/** Matches an artist search result by normalized primary artist name. */
internal fun matchArtistFromCards(song: Song, cards: List<BrowseCard>): ArtistRef? {
    val primaryArtist = song.artist.split(',', '&').firstOrNull()?.trim()?.lowercase(Locale.ROOT).orEmpty()
    if (primaryArtist.isEmpty()) return null
    return cards
        .mapNotNull { (it.target as? BrowseTarget.ArtistTarget)?.artist }
        .firstOrNull { ref ->
            val name = ref.name.trim().lowercase(Locale.ROOT)
            name == primaryArtist || name.contains(primaryArtist)
        }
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
