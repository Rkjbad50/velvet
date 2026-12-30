package com.velvet.app.playback.downloads

import android.app.Notification
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.annotation.OptIn
import androidx.core.app.NotificationCompat
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.offline.Download
import androidx.media3.exoplayer.offline.DownloadManager
import androidx.media3.exoplayer.offline.DownloadService
import androidx.media3.exoplayer.scheduler.Scheduler
import com.velvet.app.VelvetApp
import kotlin.math.roundToInt

/**
 * Foreground `dataSync` service powering VELVET's Media3 offline downloads with
 * aggregate batch progress and a Cancel action.
 */
@OptIn(UnstableApi::class)
class VelvetDownloadService : DownloadService(
    NOTIFICATION_ID,
    DEFAULT_FOREGROUND_NOTIFICATION_UPDATE_INTERVAL,
    CHANNEL_ID,
    com.velvet.app.R.string.app_name,
    0,
) {
    override fun getDownloadManager(): DownloadManager =
        VelvetDownloads.get(this, VelvetApp.http).manager

    override fun getScheduler(): Scheduler? = null

    override fun getForegroundNotification(downloads: List<Download>, notMetRequirements: Int): Notification {
        val active = downloads.filter {
            it.state == Download.STATE_DOWNLOADING ||
                it.state == Download.STATE_QUEUED ||
                it.state == Download.STATE_RESTARTING
        }
        val running = active.filter { it.state == Download.STATE_DOWNLOADING }
        val avgPct = if (running.isNotEmpty()) {
            running.map { it.percentDownloaded.coerceIn(0f, 100f) }.average().roundToInt()
        } else -1

        val title = when {
            notMetRequirements != 0 && running.isEmpty() -> "Waiting for network (${active.size})"
            active.size == 1 -> "Downloading 1 song"
            else -> "Downloading ${active.size} songs"
        }

        val openIntent = packageManager.getLaunchIntentForPackage(packageName)?.let {
            PendingIntent.getActivity(this, 0, it, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        }
        val cancelIntent = PendingIntent.getBroadcast(
            this,
            0,
            Intent(this, CancelDownloadsReceiver::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle(title)
            .setContentIntent(openIntent)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setProgress(100, avgPct.coerceAtLeast(0), avgPct < 0)
            .addAction(android.R.drawable.ic_menu_close_clear_cancel, "Cancel", cancelIntent)
            .build()
    }

    companion object {
        const val CHANNEL_ID = "velvet_downloads_v2"
        const val NOTIFICATION_ID = 4207
    }
}

class CancelDownloadsReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        VelvetDownloads.get(context, VelvetApp.http).cancelAll()
    }
}
