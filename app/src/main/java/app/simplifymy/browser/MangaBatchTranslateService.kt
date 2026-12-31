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
import app.simplifymy.browser.core.manga.BatchTranslateProgress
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
 * Foreground service keeping batch manga translation alive while the user works in other apps,
 * reporting live progress + ETA + Pause/Resume + Cancel, and firing a completion notification
 * that opens the translated chapter directly.
 */
class MangaBatchTranslateService : Service() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var collectJob: Job? = null
    private var foregroundStarted = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        ensureChannels(this)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val manager = components.mangaBatchTranslator
        when (intent?.action) {
            ACTION_TOGGLE_PAUSE -> manager.setPaused(!manager.isPaused())
            ACTION_CANCEL -> {
                manager.cancel()
                stopSelfCleanly()
                return START_NOT_STICKY
            }
        }

        val current = manager.progress.value
        if (!current.active && intent?.action != ACTION_START) {
            stopSelfCleanly()
            return START_NOT_STICKY
        }

        val initialNotif = buildProgressNotification(current)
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
                manager.progress.collectLatest { progress ->
                    if (!progress.active) {
                        stopSelfCleanly()
                    } else {
                        notifyManager().notify(NOTIFICATION_ID, buildProgressNotification(progress))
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

    private fun buildProgressNotification(progress: BatchTranslateProgress): Notification {
        val isVi = Locale.getDefault().language == "vi"
        val title = if (progress.paused) {
            getString(R.string.manga_batch_notif_paused, progress.completed, progress.total)
        } else {
            getString(R.string.manga_batch_notif_title, progress.completed, progress.total)
        }
        val etaText = PreviewHydrator.formatEta(progress.estimatedRemainingMs, isVi)
        val contentParts = buildList {
            if (etaText.isNotEmpty() && !progress.paused) {
                add(if (isVi) "Còn ~$etaText" else "~$etaText left")
            }
            if (progress.currentPage > 0) {
                add(if (isVi) "Trang ${progress.currentPage}" else "Page ${progress.currentPage}")
            }
            if (progress.queuedCount > 0) {
                add(if (isVi) "+${progress.queuedCount} đang chờ" else "+${progress.queuedCount} queued")
            }
            if (progress.groupName.isNotBlank()) add(progress.groupName)
        }
        val openIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val openPending = PendingIntent.getActivity(this, 200, openIntent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val pauseIntent = Intent(this, MangaBatchTranslateService::class.java).setAction(ACTION_TOGGLE_PAUSE)
        val pausePending = PendingIntent.getService(this, 201, pauseIntent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val cancelIntent = Intent(this, MangaBatchTranslateService::class.java).setAction(ACTION_CANCEL)
        val cancelPending = PendingIntent.getService(this, 202, cancelIntent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)

        return NotificationCompat.Builder(this, CHANNEL_PROGRESS_ID)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle(title)
            .setContentText(contentParts.joinToString(" · "))
            .setContentIntent(openPending)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setCategory(NotificationCompat.CATEGORY_PROGRESS)
            .setProgress(progress.total.coerceAtLeast(1), progress.completed.coerceIn(0, progress.total.coerceAtLeast(1)), progress.total <= 0)
            .addAction(0, getString(if (progress.paused) R.string.hydration_resume else R.string.hydration_pause), pausePending)
            .addAction(0, getString(R.string.action_cancel), cancelPending)
            .build()
    }

    companion object {
        private const val CHANNEL_PROGRESS_ID = "prism_manga_batch_progress"
        private const val CHANNEL_DONE_ID = "prism_manga_batch_done"
        private const val NOTIFICATION_ID = 4205
        private const val DONE_NOTIFICATION_ID = 4206
        const val ACTION_START = "app.simplifymy.browser.action.MANGA_BATCH_START"
        const val ACTION_TOGGLE_PAUSE = "app.simplifymy.browser.action.MANGA_BATCH_PAUSE"
        const val ACTION_CANCEL = "app.simplifymy.browser.action.MANGA_BATCH_CANCEL"
        const val EXTRA_OPEN_MANGA_CHAPTER = "prism_open_manga_chapter"

        private fun ensureChannels(context: Context) {
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            val prog = NotificationChannel(
                CHANNEL_PROGRESS_ID,
                context.getString(R.string.manga_batch_notif_channel),
                NotificationManager.IMPORTANCE_LOW,
            ).apply {
                setShowBadge(false)
                enableLights(false)
                enableVibration(false)
                setSound(null, null)
            }
            val done = NotificationChannel(
                CHANNEL_DONE_ID,
                context.getString(R.string.manga_batch_done_channel),
                NotificationManager.IMPORTANCE_DEFAULT,
            )
            nm.createNotificationChannel(prog)
            nm.createNotificationChannel(done)
        }

        fun startSafely(context: Context) {
            ensureChannels(context)
            runCatching {
                val intent = Intent(context, MangaBatchTranslateService::class.java).setAction(ACTION_START)
                ContextCompat.startForegroundService(context, intent)
            }
        }

        fun notifyCompleted(
            context: Context,
            chapterId: String,
            title: String,
            groupName: String,
            completedPages: Int,
        ) {
            runCatching {
                ensureChannels(context)
                val openIntent = Intent(context, MainActivity::class.java).apply {
                    flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
                    putExtra(EXTRA_OPEN_MANGA_CHAPTER, chapterId)
                }
                val openPending = PendingIntent.getActivity(
                    context,
                    210,
                    openIntent,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
                )
                val notif = NotificationCompat.Builder(context, CHANNEL_DONE_ID)
                    .setSmallIcon(R.mipmap.ic_launcher)
                    .setContentTitle(context.getString(R.string.manga_batch_done_title, completedPages))
                    .setContentText(context.getString(R.string.manga_batch_done_body, title, groupName))
                    .setContentIntent(openPending)
                    .setAutoCancel(true)
                    .setPriority(NotificationCompat.PRIORITY_DEFAULT)
                    .build()
                val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
                nm.notify(DONE_NOTIFICATION_ID, notif)
            }
        }
    }
}
