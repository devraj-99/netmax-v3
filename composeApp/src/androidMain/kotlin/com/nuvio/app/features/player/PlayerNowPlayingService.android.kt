package com.nuvio.app.features.player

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
import android.util.Log
import com.nuvio.app.R
import com.nuvio.app.core.build.AppFeaturePolicy
import com.nuvio.app.core.concurrent.ConflatedTaskDispatcher
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

internal const val NOW_PLAYING_TAG = "NuvioNowPlaying"
internal const val NOW_PLAYING_CHANNEL_ID = "nuvio_playback"
internal const val NOW_PLAYING_NOTIFICATION_ID = 0x4E55
private const val ACTION_START_FOREGROUND = "com.nuvio.app.nowplaying.START_FOREGROUND"

/**
 * Creates the playback notification channel. Safe to call any number of times: creating an
 * existing channel again never changes its importance.
 */
internal fun ensureNowPlayingChannel(context: Context) {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
    val manager = context.getSystemService(NotificationManager::class.java) ?: return
    val channel = NotificationChannel(
        NOW_PLAYING_CHANNEL_ID,
        "Playback",
        NotificationManager.IMPORTANCE_LOW,
    ).apply {
        description = "Media playback controls"
        setSound(null, null)
        enableVibration(false)
        setShowBadge(false)
        lockscreenVisibility = Notification.VISIBILITY_PUBLIC
    }
    manager.createNotificationChannel(channel)
}

class PlayerNowPlayingService : Service() {
    private var promotedToForeground = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        // This service is always started with startForegroundService(), and Android kills the
        // process when startForeground() has not been called within ~5 seconds of that call
        // (RemoteServiceException$ForegroundServiceDidNotStartInTimeException). Promote first,
        // before any other work, and never depend on onStartCommand arriving in time.
        promotedToForeground = promoteToForeground()
        if (!promotedToForeground) {
            stopSelf()
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (!promotedToForeground) {
            stopSelf(startId)
            return START_NOT_STICKY
        }

        if (intent?.action != ACTION_START_FOREGROUND) {
            stopSelf(startId)
            return START_NOT_STICKY
        }

        // onCreate already promoted the service with the pending (or fallback) notification.
        // Swap in the current one so the notification carries the real title and controls.
        PlayerNowPlayingServiceState.consumeStartNotification()
        val currentNotification = PlayerNowPlayingServiceState.notification
        if (currentNotification == null) {
            stopSelf(startId)
            return START_NOT_STICKY
        }

        runCatching {
            getSystemService(NotificationManager::class.java)
                ?.notify(NOW_PLAYING_NOTIFICATION_ID, currentNotification)
        }.onFailure { error ->
            Log.w(NOW_PLAYING_TAG, "Unable to publish playback notification", error)
        }
        return START_NOT_STICKY
    }

    private fun promoteToForeground(): Boolean {
        val notification = PlayerNowPlayingServiceState.startNotification()
            ?: buildFallbackNotification()
        val promoted = runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                startForeground(
                    NOW_PLAYING_NOTIFICATION_ID,
                    notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK,
                )
            } else {
                startForeground(NOW_PLAYING_NOTIFICATION_ID, notification)
            }
        }.onFailure { error ->
            Log.w(NOW_PLAYING_TAG, "Unable to promote playback service to foreground", error)
        }.isSuccess
        if (!promoted) {
            Log.w(NOW_PLAYING_TAG, "Stopping playback service: foreground promotion was refused")
        }
        return promoted
    }

    /**
     * Minimal notification used when the service is promoted before a playback notification
     * exists (cold process, state cleared by a stop, start that raced a hide). It is replaced
     * by the real notification as soon as one is published, or removed when the service stops.
     */
    private fun buildFallbackNotification(): Notification {
        ensureNowPlayingChannel(this)
        val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Notification.Builder(this, NOW_PLAYING_CHANNEL_ID)
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(this)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            builder.setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE)
        }
        return builder
            .setSmallIcon(R.drawable.ic_notification_small)
            .setContentTitle("NETMAX")
            .setContentText("Playback")
            .setContentIntent(buildLaunchIntent())
            .setCategory(Notification.CATEGORY_TRANSPORT)
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .setOnlyAlertOnce(true)
            .setOngoing(true)
            .setShowWhen(false)
            .build()
    }

    private fun buildLaunchIntent(): PendingIntent? {
        val launchIntent = packageManager.getLaunchIntentForPackage(packageName) ?: return null
        return PendingIntent.getActivity(
            this,
            0,
            launchIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    override fun onDestroy() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            stopForeground(STOP_FOREGROUND_REMOVE)
        } else {
            @Suppress("DEPRECATION")
            stopForeground(true)
        }
        PlayerNowPlayingServiceController.onServiceDestroyed(applicationContext)
        super.onDestroy()
    }

    companion object {
        internal fun publish(context: Context, notification: Notification) {
            if (!AppFeaturePolicy.mediaPlaybackForegroundServiceEnabled) return
            PlayerNowPlayingServiceController.publish(context.applicationContext, notification)
        }

        internal fun hide(context: Context) {
            if (!AppFeaturePolicy.mediaPlaybackForegroundServiceEnabled) return
            PlayerNowPlayingServiceController.hide(context.applicationContext)
        }
    }
}

private sealed interface PlayerNowPlayingServiceCommand {
    data class Publish(
        val context: Context,
        val notification: Notification,
    ) : PlayerNowPlayingServiceCommand

    data class Hide(val context: Context) : PlayerNowPlayingServiceCommand
}

private object PlayerNowPlayingServiceController {
    private val executor = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "NuvioNowPlayingService").apply { isDaemon = true }
    }
    private val startRequested = AtomicBoolean(false)
    private val commands = ConflatedTaskDispatcher<PlayerNowPlayingServiceCommand>(
        schedule = { task -> executor.execute(task) },
        consume = ::execute,
    )

    fun publish(context: Context, notification: Notification) {
        PlayerNowPlayingServiceState.notification = notification
        commands.dispatch(PlayerNowPlayingServiceCommand.Publish(context, notification))
    }

    fun hide(context: Context) {
        PlayerNowPlayingServiceState.notification = null
        commands.dispatch(PlayerNowPlayingServiceCommand.Hide(context))
    }

    fun onServiceDestroyed(context: Context) {
        startRequested.set(false)
        val notification = PlayerNowPlayingServiceState.notification ?: return
        commands.dispatch(PlayerNowPlayingServiceCommand.Publish(context, notification))
    }

    private fun execute(command: PlayerNowPlayingServiceCommand) {
        when (command) {
            is PlayerNowPlayingServiceCommand.Publish -> publishNow(command)
            is PlayerNowPlayingServiceCommand.Hide -> hideNow(command)
        }
    }

    private fun publishNow(command: PlayerNowPlayingServiceCommand.Publish) {
        if (PlayerNowPlayingServiceState.notification !== command.notification) return
        if (startRequested.compareAndSet(false, true)) {
            PlayerNowPlayingServiceState.pendingStartNotification = command.notification
            val intent = Intent(command.context, PlayerNowPlayingService::class.java)
                .setAction(ACTION_START_FOREGROUND)
            val started = runCatching {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    command.context.startForegroundService(intent)
                } else {
                    command.context.startService(intent)
                }
            }.onFailure { error ->
                Log.w(NOW_PLAYING_TAG, "Unable to start playback service", error)
            }.isSuccess
            if (!started) {
                PlayerNowPlayingServiceState.clearPendingStartNotification(command.notification)
                startRequested.set(false)
                return
            }
        }
        if (PlayerNowPlayingServiceState.notification !== command.notification) return
        runCatching {
            command.context.getSystemService(NotificationManager::class.java)
                ?.notify(NOW_PLAYING_NOTIFICATION_ID, command.notification)
        }.onFailure { error ->
            Log.w(NOW_PLAYING_TAG, "Unable to publish playback notification", error)
        }
    }

    private fun hideNow(command: PlayerNowPlayingServiceCommand.Hide) {
        if (PlayerNowPlayingServiceState.notification != null) return
        startRequested.set(false)
        runCatching {
            command.context.stopService(Intent(command.context, PlayerNowPlayingService::class.java))
        }.onFailure { error ->
            Log.w(NOW_PLAYING_TAG, "Unable to stop playback service", error)
        }
        runCatching {
            command.context.getSystemService(NotificationManager::class.java)
                ?.cancel(NOW_PLAYING_NOTIFICATION_ID)
        }.onFailure { error ->
            Log.w(NOW_PLAYING_TAG, "Unable to hide playback notification", error)
        }
    }
}

private object PlayerNowPlayingServiceState {
    @Volatile
    var notification: Notification? = null

    @Volatile
    var pendingStartNotification: Notification? = null

    /** Notification to promote the foreground service with: the pending start, else the live one. */
    fun startNotification(): Notification? = synchronized(this) {
        pendingStartNotification ?: notification
    }

    fun consumeStartNotification(): Notification? = synchronized(this) {
        pendingStartNotification.also { pendingStartNotification = null }
    }

    fun clearPendingStartNotification(notification: Notification) = synchronized(this) {
        if (pendingStartNotification === notification) {
            pendingStartNotification = null
        }
    }
}
