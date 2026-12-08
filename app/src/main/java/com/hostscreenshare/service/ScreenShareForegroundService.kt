package com.hostscreenshare.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import com.hostscreenshare.HostScreenShareApp
import com.hostscreenshare.MainActivity
import com.hostscreenshare.R
import com.hostscreenshare.domain.model.StopReason

/**
 * Visible foreground service for active or paused MediaProjection sessions.
 *
 * Transparency guarantees:
 * - Never hidden or silent; always displays a non-dismissible notification when sharing/paused.
 * - Includes an immediate "Stop Sharing" action directly in the notification shade.
 * - Never auto-starts on boot or silently restarts capture.
 */
class ScreenShareForegroundService : Service() {

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        ensureNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP_SHARING -> {
                val app = application as? HostScreenShareApp
                app?.container?.sessionManager?.stopSharing(StopReason.HOST_REQUESTED)
                stopSelfAndForeground()
                return START_NOT_STICKY
            }
            ACTION_UPDATE_NOTIFICATION -> {
                val viewerName = intent.getStringExtra(EXTRA_VIEWER_NAME) ?: "Paired Viewer"
                val isPaused = intent.getBooleanExtra(EXTRA_IS_PAUSED, false)
                val notification = buildNotification(viewerName, isPaused)
                val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
                nm.notify(NOTIFICATION_ID, notification)
                return START_NOT_STICKY
            }
            ACTION_START_FOREGROUND -> {
                val viewerName = intent.getStringExtra(EXTRA_VIEWER_NAME) ?: "Paired Viewer"
                val isPaused = intent.getBooleanExtra(EXTRA_IS_PAUSED, false)
                val notification = buildNotification(viewerName, isPaused)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    startForeground(
                        NOTIFICATION_ID,
                        notification,
                        ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
                    )
                } else {
                    startForeground(NOTIFICATION_ID, notification)
                }
                return START_NOT_STICKY
            }
            else -> {
                stopSelfAndForeground()
                return START_NOT_STICKY
            }
        }
    }

    private fun stopSelfAndForeground() {
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun ensureNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            val channel = NotificationChannel(
                CHANNEL_ID,
                getString(R.string.notification_channel_name),
                NotificationManager.IMPORTANCE_HIGH
            ).apply {
                description = getString(R.string.notification_channel_description)
                setShowBadge(true)
                lockscreenVisibility = Notification.VISIBILITY_PUBLIC
            }
            nm.createNotificationChannel(channel)
        }
    }

    private fun buildNotification(viewerName: String, isPaused: Boolean): Notification {
        val openAppIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val openPendingIntent = PendingIntent.getActivity(
            this,
            100,
            openAppIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val stopIntent = Intent(this, ScreenShareForegroundService::class.java).apply {
            action = ACTION_STOP_SHARING
        }
        val stopPendingIntent = PendingIntent.getService(
            this,
            101,
            stopIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val title = if (isPaused) {
            getString(R.string.notification_title_paused, viewerName)
        } else {
            getString(R.string.notification_title_sharing, viewerName)
        }
        val text = if (isPaused) {
            getString(R.string.notification_text_paused)
        } else {
            getString(R.string.notification_text_sharing)
        }

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_screen_share)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setContentIntent(openPendingIntent)
            .addAction(
                0,
                getString(R.string.notification_action_stop),
                stopPendingIntent
            )
            .build()
    }

    companion object {
        private const val CHANNEL_ID = "host_screen_share_active"
        private const val NOTIFICATION_ID = 4102
        const val ACTION_START_FOREGROUND = "com.hostscreenshare.action.START_FOREGROUND"
        const val ACTION_UPDATE_NOTIFICATION = "com.hostscreenshare.action.UPDATE_NOTIFICATION"
        const val ACTION_STOP_SHARING = "com.hostscreenshare.action.STOP_SHARING"
        const val EXTRA_VIEWER_NAME = "extra_viewer_name"
        const val EXTRA_IS_PAUSED = "extra_is_paused"

        fun startSharingForeground(context: Context, viewerName: String) {
            val intent = Intent(context, ScreenShareForegroundService::class.java).apply {
                action = ACTION_START_FOREGROUND
                putExtra(EXTRA_VIEWER_NAME, viewerName)
                putExtra(EXTRA_IS_PAUSED, false)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
        }

        fun updateNotificationState(context: Context, viewerName: String, isPaused: Boolean) {
            val intent = Intent(context, ScreenShareForegroundService::class.java).apply {
                action = ACTION_UPDATE_NOTIFICATION
                putExtra(EXTRA_VIEWER_NAME, viewerName)
                putExtra(EXTRA_IS_PAUSED, isPaused)
            }
            context.startService(intent)
        }

        fun stopService(context: Context) {
            context.stopService(Intent(context, ScreenShareForegroundService::class.java))
        }
    }
}
