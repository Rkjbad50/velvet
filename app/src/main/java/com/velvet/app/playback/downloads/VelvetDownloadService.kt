package com.velvet.app.playback.downloads

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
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
 * Pure batch progress helper: combines already-finished songs in the batch plus fractional
 * progress of currently downloading songs. Returns `-1` when indeterminate.
 */
internal fun computeBatchProgressPercent(
    batchSize: Int,
    activeCount: Int,
    inFlightFractions: List<Float>,
): Int {
    if (batchSize <= 0) return -1
    val finished = (batchSize - activeCount).coerceAtLeast(0)
    if (finished == 0 && inFlightFractions.isEmpty()) return -1
    val inFlightSum = inFlightFractions.sumOf { it.coerceIn(0f, 1f).toDouble() }
    return (((finished + inFlightSum) * 100.0) / batchSize).roundToInt().coerceIn(0, 100)
}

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
    private val batchIds = LinkedHashSet<String>()

    override fun onCreate() {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, "Downloads", NotificationManager.IMPORTANCE_LOW),
        )
        super.onCreate()
    }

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
        if (active.isEmpty()) {
            batchIds.clear()
        } else {
            batchIds += active.map { it.request.id }
        }
        val pct = computeBatchProgressPercent(
            batchSize = batchIds.size,
            activeCount = active.size,
            inFlightFractions = running.map { it.percentDownloaded / 100f },
        )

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
            .setProgress(100, pct.coerceAtLeast(0), pct < 0)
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
