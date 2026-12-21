package com.example.session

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
import com.example.MainActivity
import com.example.R
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

class SessionService : Service() {
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var engine: SessionEngine? = null
    private var wakeLock: PowerManager.WakeLock? = null
    private var uiObserverJob: Job? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START -> startForegroundSession()
            ACTION_STOP_ACTION -> engine?.stopAll(fromUserTouch = false)
            ACTION_TOGGLE_MUTE -> {
                engine?.toggleMute()
                updateNotification()
            }
            ACTION_END_SESSION -> {
                engine?.endSession()
                stopSelf()
            }
        }
        return START_NOT_STICKY
    }

    private fun startForegroundSession() {
        val notification = buildNotification(muted = false)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }

        val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
        wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "SkydiveLive::SessionWakeLock")
            .apply { acquire(8 * 60 * 60 * 1000L) }

        if (engine == null) {
            engine = SessionEngine(
                context = applicationContext,
                settingsRepo = SkydiveAppContainer.settings(applicationContext),
                memoryStore = SkydiveAppContainer.memory(applicationContext),
                reportStore = SkydiveAppContainer.reports(applicationContext),
                logger = SkydiveAppContainer.logger(applicationContext),
                onRequestOpenApp = { openMainActivity() },
                onSessionStopped = {
                    releaseWakeLock()
                    stopForeground(STOP_FOREGROUND_REMOVE)
                    stopSelf()
                }
            )
        }

        uiObserverJob?.cancel()
        uiObserverJob = serviceScope.launch {
            SessionStateHolder.uiState.collect { st ->
                if (st.sessionRunning) {
                    updateNotification(st.muted)
                }
            }
        }

        engine?.startSession()
    }

    private fun openMainActivity() {
        val i = Intent(this, MainActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        }
        startActivity(i)
    }

    private fun createNotificationChannel() {
        val channel = NotificationChannel(
            CHANNEL_ID,
            getString(R.string.notification_channel_name),
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = getString(R.string.notification_channel_description)
            setShowBadge(false)
        }
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.createNotificationChannel(channel)
    }

    private fun updateNotification(muted: Boolean = SessionStateHolder.uiState.value.muted) {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.notify(NOTIFICATION_ID, buildNotification(muted))
    }

    private fun buildNotification(muted: Boolean): Notification {
        val openPending = PendingIntent.getActivity(
            this, 0,
            Intent(this, MainActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val stopPending = PendingIntent.getService(
            this, 1,
            Intent(this, SessionService::class.java).setAction(ACTION_STOP_ACTION),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val mutePending = PendingIntent.getService(
            this, 2,
            Intent(this, SessionService::class.java).setAction(ACTION_TOGGLE_MUTE),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val endPending = PendingIntent.getService(
            this, 3,
            Intent(this, SessionService::class.java).setAction(ACTION_END_SESSION),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val title = if (muted) "Skydive Live is muted" else "Skydive Live is listening"
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_launcher_foreground)
            .setContentTitle(title)
            .setContentText("Tap to return to Skydive Live")
            .setContentIntent(openPending)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .addAction(0, "Stop", stopPending)
            .addAction(0, if (muted) "Unmute" else "Mute", mutePending)
            .addAction(0, "End", endPending)
            .build()
    }

    private fun releaseWakeLock() {
        runCatching {
            if (wakeLock?.isHeld == true) wakeLock?.release()
        }
        wakeLock = null
    }

    override fun onDestroy() {
        uiObserverJob?.cancel()
        serviceScope.cancel()
        releaseWakeLock()
        super.onDestroy()
    }

    companion object {
        private const val CHANNEL_ID = "skydive_live_session"
        private const val NOTIFICATION_ID = 4107
        const val ACTION_START = "com.example.action.START_SESSION"
        const val ACTION_STOP_ACTION = "com.example.action.STOP_ACTION"
        const val ACTION_TOGGLE_MUTE = "com.example.action.TOGGLE_MUTE"
        const val ACTION_END_SESSION = "com.example.action.END_SESSION"

        fun start(context: Context) {
            val intent = Intent(context, SessionService::class.java).setAction(ACTION_START)
            context.startForegroundService(intent)
        }

        fun end(context: Context) {
            val intent = Intent(context, SessionService::class.java).setAction(ACTION_END_SESSION)
            context.startService(intent)
        }
    }
}
