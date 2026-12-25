package com.nuvio.app.features.downloads

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.util.Log
import com.nuvio.app.R
import java.util.concurrent.atomic.AtomicBoolean

internal const val DOWNLOAD_SERVICE_TAG = "DownloadForeground"
internal const val DOWNLOAD_SERVICE_NOTIFICATION_ID = 0x444E
private const val ACTION_START_DOWNLOAD_SERVICE = "com.nuvio.app.downloads.START_SERVICE"
private const val ACTION_STOP_DOWNLOAD_SERVICE = "com.nuvio.app.downloads.STOP_SERVICE"
private const val DOWNLOAD_CHANNEL_ID = "downloads_live_status"

class DownloadForegroundService : Service() {
    private var wakeLock: PowerManager.WakeLock? = null
    private var promotedToForeground = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        // Started with startForegroundService(): Android kills the process when startForeground()
        // is not called within ~5 seconds, so promote before anything else. A sticky restart with
        // no notification in memory promotes with a minimal one and is stopped by onStartCommand.
        promotedToForeground = promoteToForeground()
        if (!promotedToForeground) {
            stopSelf()
            return
        }
        acquireWakeLock()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val action = intent?.action
        if (action == ACTION_STOP_DOWNLOAD_SERVICE) {
            stopForegroundService()
            stopSelf(startId)
            return START_NOT_STICKY
        }

        if (!promotedToForeground || action != ACTION_START_DOWNLOAD_SERVICE) {
            stopForegroundService()
            stopSelf(startId)
            return START_NOT_STICKY
        }

        // onCreate already promoted the service; refresh the notification with the live one.
        val notification = DownloadServiceState.notification
        if (notification == null) {
            stopForegroundService()
            stopSelf(startId)
            return START_NOT_STICKY
        }
        runCatching {
            val manager = getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
            manager?.notify(DownloadServiceState.notificationId, notification)
        }.onFailure { error ->
            Log.w(DOWNLOAD_SERVICE_TAG, "Failed to publish download notification", error)
        }

        acquireWakeLock()
        return START_STICKY
    }

    private fun promoteToForeground(): Boolean {
        val notification = DownloadServiceState.notification ?: buildFallbackNotification()
        val notifId = DownloadServiceState.notificationId
        val promoted = runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                startForeground(
                    notifId,
                    notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC,
                )
            } else {
                startForeground(notifId, notification)
            }
        }.onFailure { error ->
            Log.w(DOWNLOAD_SERVICE_TAG, "Failed to promote download foreground service", error)
        }.isSuccess
        if (!promoted) {
            Log.w(DOWNLOAD_SERVICE_TAG, "Stopping download service: foreground promotion was refused")
        }
        return promoted
    }

    private fun buildFallbackNotification(): Notification {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val manager = getSystemService(NotificationManager::class.java)
            if (manager?.getNotificationChannel(DOWNLOAD_CHANNEL_ID) == null) {
                manager?.createNotificationChannel(
                    NotificationChannel(
                        DOWNLOAD_CHANNEL_ID,
                        "Downloads",
                        NotificationManager.IMPORTANCE_LOW,
                    ).apply {
                        description = "Download progress"
                    },
                )
            }
        }
        val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Notification.Builder(this, DOWNLOAD_CHANNEL_ID)
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(this)
        }
        return builder
            .setSmallIcon(R.drawable.ic_notification_small)
            .setContentTitle("NETMAX")
            .setContentText("Download")
            .setOnlyAlertOnce(true)
            .setOngoing(true)
            .setShowWhen(false)
            .build()
    }

    override fun onDestroy() {
        releaseWakeLock()
        stopForegroundService()
        DownloadServiceState.isRunning.set(false)
        super.onDestroy()
    }

    private fun stopForegroundService() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            stopForeground(STOP_FOREGROUND_REMOVE)
        } else {
            @Suppress("DEPRECATION")
            stopForeground(true)
        }
    }

    private fun acquireWakeLock() {
        if (wakeLock?.isHeld == true) return
        runCatching {
            val powerManager = getSystemService(Context.POWER_SERVICE) as? PowerManager
            wakeLock = powerManager?.newWakeLock(
                PowerManager.PARTIAL_WAKE_LOCK,
                "NetMax:DownloadWakeLock",
            )?.apply {
                setReferenceCounted(false)
                acquire(4 * 60 * 60 * 1000L) // 4 hours safety timeout
            }
        }.onFailure { error ->
            Log.w(DOWNLOAD_SERVICE_TAG, "Failed to acquire download wake lock", error)
        }
    }

    private fun releaseWakeLock() {
        runCatching {
            if (wakeLock?.isHeld == true) {
                wakeLock?.release()
            }
        }.onFailure { error ->
            Log.w(DOWNLOAD_SERVICE_TAG, "Failed to release download wake lock", error)
        }
        wakeLock = null
    }

    companion object {
        fun start(context: Context, notification: Notification, notificationId: Int = DOWNLOAD_SERVICE_NOTIFICATION_ID) {
            val appContext = context.applicationContext
            DownloadServiceState.notification = notification
            DownloadServiceState.notificationId = notificationId

            if (!DownloadServiceState.isRunning.getAndSet(true)) {
                val intent = Intent(appContext, DownloadForegroundService::class.java).apply {
                    action = ACTION_START_DOWNLOAD_SERVICE
                }
                runCatching {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                        appContext.startForegroundService(intent)
                    } else {
                        appContext.startService(intent)
                    }
                }.onFailure { error ->
                    Log.w(DOWNLOAD_SERVICE_TAG, "Unable to start DownloadForegroundService", error)
                    DownloadServiceState.isRunning.set(false)
                }
            } else {
                // Already running, update notification
                runCatching {
                    val manager = appContext.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
                    manager?.notify(notificationId, notification)
                }
            }
        }

        fun stop(context: Context) {
            val appContext = context.applicationContext
            if (DownloadServiceState.isRunning.getAndSet(false)) {
                DownloadServiceState.notification = null
                val intent = Intent(appContext, DownloadForegroundService::class.java).apply {
                    action = ACTION_STOP_DOWNLOAD_SERVICE
                }
                runCatching {
                    appContext.startService(intent)
                }.onFailure {
                    appContext.stopService(Intent(appContext, DownloadForegroundService::class.java))
                }
            }
        }
    }
}

private object DownloadServiceState {
    val isRunning = AtomicBoolean(false)
    @Volatile
    var notification: Notification? = null
    @Volatile
    var notificationId: Int = DOWNLOAD_SERVICE_NOTIFICATION_ID
}
