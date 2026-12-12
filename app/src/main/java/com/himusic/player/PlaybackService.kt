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
import android.util.Log
import androidx.core.app.NotificationCompat

/**
 * Keeps the process at foreground priority while audio is playing.
 *
 * Hard-won design notes (an earlier version crashed the app as soon as Play was
 * pressed):
 *
 *  1. The audio lives in a WebView, so Android sees NO MediaSession. On API 34+
 *     a "mediaPlayback" typed foreground service is rejected for that reason.
 *     "specialUse" is tried first because it has no such requirement.
 *  2. If promotion fails we must not call stopSelf() bare: the system was
 *     promised a foreground service by startForegroundService() and raises
 *     RemoteServiceException. stopForeground + stopSelf is used instead, and
 *     every call is wrapped so nothing propagates to the main thread.
 *  3. A partial WakeLock stops the CPU deep-sleeping and stalling the WebView
 *     audio thread when the screen turns off (MagicOS / ColorOS).
 *  4. START_NOT_STICKY: if the process dies we must not resurrect a "playing"
 *     notification for audio that no longer exists.
 */
class PlaybackService : Service() {

    private var wakeLock: PowerManager.WakeLock? = null

    override fun onCreate() {
        super.onCreate()
        runCatching { createChannel() }
            .onFailure { Log.w(TAG, "createChannel failed", it) }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            runCatching { stopPlayback() }
            return START_NOT_STICKY
        }

        val promoted = runCatching { promoteToForeground() }
            .onFailure { Log.w(TAG, "promoteToForeground failed", it) }
            .getOrDefault(false)

        if (!promoted) {
            Log.w(TAG, "not promoted to foreground; stopping service")
            runCatching { stopPlayback() }
            return START_NOT_STICKY
        }

        runCatching { acquireWakeLock() }
            .onFailure { Log.w(TAG, "acquireWakeLock failed", it) }

        return START_NOT_STICKY
    }

    /** Tries each legal foreground-service type, newest Android first. */
    private fun promoteToForeground(): Boolean {
        val notification = buildNotification()

        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
            startForeground(NOTIFICATION_ID, notification)
            return true
        }

        val types = mutableListOf<Int>()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            types.add(ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        }
        types.add(ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK)
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            types.add(ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        }

        for (type in types) {
            val ok = runCatching {
                startForeground(NOTIFICATION_ID, notification, type)
                true
            }.onFailure {
                Log.w(TAG, "startForeground(type=$type) rejected", it)
            }.getOrDefault(false)
            if (ok) return true
        }
        return false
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
            // A real icon resource: passing 0 here throws and crashes the app.
            .addAction(R.drawable.ic_stat_music, "停止", stopIntent)
            .setOngoing(true)
            .setSilent(true)
            .setShowWhen(false)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setCategory(NotificationCompat.CATEGORY_TRANSPORT)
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
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                stopForeground(STOP_FOREGROUND_REMOVE)
            } else {
                @Suppress("DEPRECATION")
                stopForeground(true)
            }
        }
        releaseWakeLock()
        runCatching { stopSelf() }
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        super.onTaskRemoved(rootIntent)
        if (wakeLock?.isHeld != true) {
            runCatching { stopPlayback() }
        }
    }

    override fun onDestroy() {
        releaseWakeLock()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        private const val TAG = "HiMusicSvc"
        private const val CHANNEL_ID = "hi_music_playback"
        private const val NOTIFICATION_ID = 1001
        private const val ACTION_STOP = "com.himusic.player.STOP_PLAYBACK"
        private const val WAKE_LOCK_TIMEOUT_MS = 3L * 60 * 60 * 1000 // 3h cap

        fun start(context: Context) {
            runCatching {
                val intent = Intent(context, PlaybackService::class.java)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    context.startForegroundService(intent)
                } else {
                    context.startService(intent)
                }
            }.onFailure {
                Log.w(TAG, "could not start PlaybackService", it)
            }
        }

        fun stop(context: Context) {
            runCatching {
                context.stopService(Intent(context, PlaybackService::class.java))
            }
        }
    }
}
