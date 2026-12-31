package app.simplifymy.browser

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
import androidx.core.content.ContextCompat
import app.simplifymy.browser.core.previews.HydrationProgress
import app.simplifymy.browser.core.previews.PreviewHydrator
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import java.util.Locale

/**
 * Low-priority foreground service that keeps preview hydration alive while the user browses
 * or switches away to another app, displaying live progress + ETA + Pause/Cancel actions.
 */
class PreviewHydrationService : Service() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var collectJob: Job? = null
    private var foregroundStarted = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        ensureChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val hydrator = components.previewHydrator
        when (intent?.action) {
            ACTION_TOGGLE_PAUSE -> {
                hydrator.setPaused(!hydrator.isPaused())
            }
            ACTION_CANCEL -> {
                hydrator.cancelAll()
                stopSelfCleanly()
                return START_NOT_STICKY
            }
        }

        val current = hydrator.progress.value
        if (!current.active && intent?.action != ACTION_START) {
            stopSelfCleanly()
            return START_NOT_STICKY
        }

        val initialNotif = buildNotification(current)
        if (!foregroundStarted) {
            val started = runCatching {
                if (Build.VERSION.SDK_INT >= 34) {
                    startForeground(NOTIFICATION_ID, initialNotif, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
                } else {
                    startForeground(NOTIFICATION_ID, initialNotif)
                }
                true
            }.getOrDefault(false)
            if (!started) {
                stopSelf()
                return START_NOT_STICKY
            }
            foregroundStarted = true
        } else {
            notifyManager().notify(NOTIFICATION_ID, initialNotif)
        }

        if (collectJob == null) {
            collectJob = serviceScope.launch {
                hydrator.progress.collectLatest { progress ->
                    if (!progress.active) {
                        stopSelfCleanly()
                    } else {
                        notifyManager().notify(NOTIFICATION_ID, buildNotification(progress))
                    }
                }
            }
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        collectJob?.cancel()
        collectJob = null
        serviceScope.cancel()
        foregroundStarted = false
        super.onDestroy()
    }

    private fun stopSelfCleanly() {
        runCatching { stopForeground(STOP_FOREGROUND_REMOVE) }
        foregroundStarted = false
        stopSelf()
    }

    private fun notifyManager(): NotificationManager =
        getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

    private fun ensureChannel() {
        val manager = notifyManager()
        val channel = NotificationChannel(
            CHANNEL_ID,
            getString(R.string.hydration_notif_channel),
            NotificationManager.IMPORTANCE_LOW,
        ).apply {
            setShowBadge(false)
            enableLights(false)
            enableVibration(false)
            setSound(null, null)
        }
        manager.createNotificationChannel(channel)
    }

    private fun buildNotification(progress: HydrationProgress): Notification {
        val isVi = Locale.getDefault().language == "vi"
        val isMetadata = progress.phase == "metadata"
        val displayDone = if (isMetadata) progress.scanned else progress.completed
        val title = when {
            progress.paused -> getString(R.string.hydration_notif_paused, progress.completed, progress.total)
            isMetadata -> getString(R.string.hydration_notif_scanning, displayDone, progress.total)
            else -> getString(R.string.hydration_notif_title, progress.completed, progress.total)
        }
        val etaText = PreviewHydrator.formatEta(progress.estimatedRemainingMs, isVi)
        val contentParts = buildList {
            if (progress.cooldownNote.isNotBlank()) {
                add(progress.cooldownNote)
            } else if (etaText.isNotEmpty() && !progress.paused) {
                add(if (isVi) "Còn $etaText" else "$etaText left")
            }
            if (progress.currentTitle.isNotBlank()) {
                add(progress.currentTitle)
            }
        }
        val contentText = contentParts.joinToString(" · ").ifEmpty {
            getString(R.string.hydrating_fetching)
        }

        val openAppIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val openPending = PendingIntent.getActivity(
            this,
            100,
            openAppIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val pauseIntent = Intent(this, PreviewHydrationService::class.java).setAction(ACTION_TOGGLE_PAUSE)
        val pausePending = PendingIntent.getService(
            this,
            101,
            pauseIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val cancelIntent = Intent(this, PreviewHydrationService::class.java).setAction(ACTION_CANCEL)
        val cancelPending = PendingIntent.getService(
            this,
            102,
            cancelIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        val builder = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle(title)
            .setContentText(contentText)
            .setContentIntent(openPending)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setCategory(NotificationCompat.CATEGORY_PROGRESS)
            .setProgress(progress.total.coerceAtLeast(1), progress.completed.coerceIn(0, progress.total.coerceAtLeast(1)), progress.total <= 0)

        if (progress.stage.startsWith("Rendering")) {
            builder.addAction(
                0,
                getString(if (progress.paused) R.string.hydration_resume else R.string.hydration_pause),
                pausePending,
            )
        }
        builder.addAction(0, getString(R.string.action_cancel), cancelPending)
        return builder.build()
    }

    companion object {
        private const val CHANNEL_ID = "prism_preview_hydration"
        private const val NOTIFICATION_ID = 4102
        const val ACTION_START = "app.simplifymy.browser.action.HYDRATION_START"
        const val ACTION_TOGGLE_PAUSE = "app.simplifymy.browser.action.HYDRATION_TOGGLE_PAUSE"
        const val ACTION_CANCEL = "app.simplifymy.browser.action.HYDRATION_CANCEL"

        fun startSafely(context: Context) {
            runCatching {
                val intent = Intent(context, PreviewHydrationService::class.java).setAction(ACTION_START)
                ContextCompat.startForegroundService(context, intent)
            }
        }
    }
}
