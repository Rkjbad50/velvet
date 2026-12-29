package com.velvet.app.data

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.SystemClock
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import com.velvet.app.R
import com.velvet.app.ui.MainActivity

/**
 * Posts throttled, silent Android system notifications for ongoing, completed, and failed
 * offline downloads. Safe across Android 9–17 (checks POST_NOTIFICATIONS on API 33+).
 */
internal class DownloadNotificationManager(private val context: Context) {

    private val nm = NotificationManagerCompat.from(context)
    @Volatile private var channelReady = false
    @Volatile private var lastProgressPostMs = 0L

    private fun ensureChannel() {
        if (channelReady) return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val sys = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
            val channel = NotificationChannel(
                CHANNEL_ID,
                "Downloads",
                NotificationManager.IMPORTANCE_LOW,
            ).apply {
                description = "Shows progress and completion for offline music downloads."
                setShowBadge(false)
            }
            sys.createNotificationChannel(channel)
        }
        channelReady = true
    }

    private fun canNotify(): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                return false
            }
        }
        return nm.areNotificationsEnabled()
    }

    private fun openAppIntent(): PendingIntent = PendingIntent.getActivity(
        context,
        0,
        Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        },
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    fun showProgress(
        title: String,
        activeCount: Int,
        percent: Int,
        indeterminate: Boolean,
        force: Boolean = false,
    ) {
        if (!canNotify()) return
        val now = SystemClock.elapsedRealtime()
        if (!force && now - lastProgressPostMs < PROGRESS_THROTTLE_MS) return
        lastProgressPostMs = now
        ensureChannel()

        val heading = if (activeCount > 1) "Downloading $activeCount songs…" else "Downloading $title"
        val sub = if (indeterminate) "Preparing stream…" else "$percent%"
        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_velvet_mono)
            .setContentTitle(heading)
            .setContentText(sub)
            .setProgress(100, percent.coerceIn(0, 100), indeterminate)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setContentIntent(openAppIntent())
            .build()
        runCatching { nm.notify(ID_PROGRESS, notification) }
    }

    fun showCompleted(completedCount: Int, lastTitle: String) {
        nm.cancel(ID_PROGRESS)
        if (!canNotify()) return
        ensureChannel()

        val heading = if (completedCount > 1) {
            "Downloaded $completedCount songs"
        } else {
            "Download complete"
        }
        val text = if (completedCount > 1) {
            "Saved for offline playback in Library."
        } else {
            "$lastTitle — ready offline"
        }
        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_velvet_mono)
            .setContentTitle(heading)
            .setContentText(text)
            .setAutoCancel(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setContentIntent(openAppIntent())
            .build()
        runCatching { nm.notify(ID_COMPLETE, notification) }
    }

    fun showFailed(songTitle: String, reason: String? = null) {
        if (!canNotify()) return
        ensureChannel()

        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_velvet_mono)
            .setContentTitle("Download failed")
            .setContentText(if (reason.isNullOrBlank()) songTitle else "$songTitle — $reason")
            .setAutoCancel(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setContentIntent(openAppIntent())
            .build()
        runCatching { nm.notify(ID_FAILED, notification) }
    }

    fun cancelProgress() {
        nm.cancel(ID_PROGRESS)
    }

    companion object {
        private const val CHANNEL_ID = "velvet_downloads"
        private const val ID_PROGRESS = 4101
        private const val ID_COMPLETE = 4102
        private const val ID_FAILED = 4103
        private const val PROGRESS_THROTTLE_MS = 400L
    }
}
