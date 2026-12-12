package com.himusic.player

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
import android.os.PowerManager
import androidx.core.app.NotificationCompat

/**
 * Keeps the process at foreground priority while audio is playing.
 *
 * Design notes for aggressive OEM ROMs (Honor MagicOS 9 / OPPO ColorOS 15):
 *  - The service is started from a real "playing" signal, never from onStop(),
 *    so Android 14+'s mediaPlayback-type requirement is satisfied.
 *  - A partial WakeLock is held so the CPU does not deep-sleep and stall the
 *    WebView's audio thread when the screen turns off.
 *  - START_NOT_STICKY: if the process is killed we must NOT resurrect a
 *    "playing" notification for audio that no longer exists.
 */
class PlaybackService : Service() {

    private var wakeLock: PowerManager.WakeLock? = null

    override fun onCreate() {
        super.onCreate()
        createChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // If the system restarted us (START_NOT_STICKY means it should not, but
        // some ROMs do it anyway) there is no real playback session.
        if (intent == null && flags and START_FLAG_REDELIVERY != 0) {
            stopSelf(startId)
            return START_NOT_STICKY
        }

        // When launched via startForegroundService(), Android REQUIRES a
        // startForeground() call within ~5s or it throws
        // ForegroundServiceDidNotStartInTimeException. So this happens first,
        // even for the STOP action.
        val notification = buildNotification()
        val promoted = try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                startForeground(
                    NOTIFICATION_ID,
                    notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK
                )
            } else {
                startForeground(NOTIFICATION_ID, notification)
            }
            true
        } catch (e: Exception) {
            // Android 12+ may refuse a background FGS start; Android 14+ may
            // refuse mediaPlayback without an active session. Audio keeps
            // playing inside the WebView — we just lose the priority boost.
            false
        }

        if (intent?.action == ACTION_STOP) {
            stopPlayback()
            return START_NOT_STICKY
        }

        if (!promoted) {
            stopSelf(startId)
            return START_NOT_STICKY
        }

        acquireWakeLock()
        return START_NOT_STICKY
    }

    private fun acquireWakeLock() {
        if (wakeLock?.isHeld == true) return
        val pm = getSystemService(PowerManager::class.java) ?: return
        wakeLock = pm.newWakeLock(
            PowerManager.PARTIAL_WAKE_LOCK,
            "$packageName:playback"
        ).apply {
            setReferenceCounted(false)
            runCatching { acquire(WAKE_LOCK_TIMEOUT_MS) }
        }
    }

    private fun releaseWakeLock() {
        runCatching { wakeLock?.let { if (it.isHeld) it.release() } }
        wakeLock = null
    }

    private fun buildNotification(): Notification {
        val contentIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or
                    Intent.FLAG_ACTIVITY_REORDER_TO_FRONT
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val stopIntent = PendingIntent.getService(
            this,
            1,
            Intent(this, PlaybackService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("Hi Music")
            .setContentText("正在后台播放")
            .setSmallIcon(R.drawable.ic_stat_music)
            .setContentIntent(contentIntent)
            .addAction(0, "停止", stopIntent)
            .setOngoing(true)
            .setSilent(true)
            .setShowWhen(false)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setCategory(NotificationCompat.CATEGORY_TRANSPORT)
            .setForegroundServiceBehavior(
                NotificationCompat.FOREGROUND_SERVICE_IMMINENT
            )
            .build()
    }

    private fun createChannel() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val manager = getSystemService(NotificationManager::class.java) ?: return
        val channel = NotificationChannel(
            CHANNEL_ID,
            "后台播放",
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = "播放音乐时保持应用在后台运行"
            setShowBadge(false)
            lockscreenVisibility = Notification.VISIBILITY_PUBLIC
            setSound(null, null)
        }
        manager.createNotificationChannel(channel)
    }

    private fun stopPlayback() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            stopForeground(STOP_FOREGROUND_REMOVE)
        } else {
            @Suppress("DEPRECATION")
            stopForeground(true)
        }
        releaseWakeLock()
        stopSelf()
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        // Honor/OPPO often kill the whole process when the task is swiped away.
        // If audio is genuinely playing we want to survive that; if not, quit.
        super.onTaskRemoved(rootIntent)
        if (wakeLock?.isHeld != true) {
            stopPlayback()
        }
    }

    override fun onDestroy() {
        releaseWakeLock()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        private const val CHANNEL_ID = "hi_music_playback"
        private const val NOTIFICATION_ID = 1001
        private const val ACTION_STOP = "com.himusic.player.STOP_PLAYBACK"
        private const val WAKE_LOCK_TIMEOUT_MS = 3L * 60 * 60 * 1000 // 3h safety cap

        fun start(context: Context) {
            val intent = Intent(context, PlaybackService::class.java)
            runCatching {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    context.startForegroundService(intent)
                } else {
                    context.startService(intent)
                }
            }
        }

        fun stop(context: Context) {
            runCatching {
                context.stopService(Intent(context, PlaybackService::class.java))
            }
        }
    }
}
