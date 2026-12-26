package com.manjulkadyan.unblend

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
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

/** What long-running work is doing right now, shared by the view model and [WorkService]. */
object WorkProgress {

    /** [done] of [total] files finished; [fraction] 0..1 for the file in progress. */
    data class Status(val done: Int, val total: Int, val fraction: Float, val name: String)

    /** Set when the work ends: how many files were cleaned. */
    data class Finished(val cleaned: Int)

    private val _status = MutableStateFlow<Status?>(null)
    val status: StateFlow<Status?> = _status

    @Volatile var finished: Finished? = null
        private set

    /** Id of the run that owns the notification. A newer run takes it over. */
    private var current = 0L

    /** Starts a run and returns its id, which [update] and [end] must pass back. */
    @Synchronized
    fun start(context: Context, status: Status): Long {
        current++
        finished = null
        _status.value = status
        runCatching { ContextCompat.startForegroundService(context, Intent(context, WorkService::class.java)) }
        return current
    }

    @Synchronized
    fun update(run: Long, status: Status) {
        if (run == current && _status.value != null) _status.value = status
    }

    /** Ends [run]. A run that was already replaced by a newer one changes nothing. */
    @Synchronized
    fun end(run: Long, cleaned: Int) {
        if (run != current || _status.value == null) return
        finished = Finished(cleaned)
        _status.value = null
    }

    /**
     * Stops the work when Android ends the service at its time limit. The view model sets it.
     * Runs on the main thread.
     */
    @Volatile var onTimeout: (() -> Unit)? = null

    /** The system stopped the service. Cancel the work, so nothing runs without the notification. */
    fun timedOut() {
        runCatching { onTimeout?.invoke() }
        synchronized(this) {
            finished = null
            _status.value = null
        }
    }
}

/** True while an activity of this app is on screen. Set by [MainActivity]. */
object AppVisibility {
    @Volatile var foreground: Boolean = false
}

/**
 * Keeps the app running with a progress notification while a batch or a video is being
 * cleaned, so the work goes on when the person leaves the app. It holds no work itself:
 * it mirrors [WorkProgress] and stops when that ends.
 */
class WorkService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var watcher: Job? = null
    private var lastStartId = 0

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        lastStartId = startId
        ensureChannel(this)
        val first = WorkProgress.status.value
        val type = when {
            Build.VERSION.SDK_INT >= 35 -> ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROCESSING
            else -> ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
        }
        // Must be called promptly after startForegroundService, even if the work already ended.
        runCatching { ServiceCompat.startForeground(this, PROGRESS_ID, progress(first), type) }
            .onFailure { stopSelf(startId); return START_NOT_STICKY }
        if (first == null) {
            finish()
            return START_NOT_STICKY
        }
        if (watcher == null) {
            watcher = scope.launch {
                // A StateFlow hands a slow collector only the latest value.
                WorkProgress.status.collect { s ->
                    if (s == null) {
                        finish()
                        return@collect
                    }
                    notify(PROGRESS_ID, progress(s))
                    delay(UPDATE_EVERY_MS) // Throttled: the system drops rapid updates anyway.
                }
            }
        }
        return START_NOT_STICKY
    }

    private fun finish() {
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        val f = WorkProgress.finished
        if (f != null && f.cleaned > 0 && !AppVisibility.foreground) {
            val n = NotificationCompat.Builder(this, CHANNEL)
                .setSmallIcon(R.drawable.ic_notification)
                .setContentTitle(resources.getQuantityString(R.plurals.marks_removed, f.cleaned, f.cleaned))
                .setContentText(getString(R.string.work_done_body))
                .setContentIntent(openApp(this))
                .setAutoCancel(true)
                .build()
            notify(DONE_ID, n)
        }
        // Only stops if no newer run has started the service again in the meantime.
        stopSelf(lastStartId)
    }

    private fun progress(s: WorkProgress.Status?): Notification {
        val b = NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(getString(R.string.removing_marks))
            .setContentIntent(openApp(this))
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
        if (s == null) return b.setProgress(0, 0, true).build()
        val current = (s.done + 1).coerceAtMost(s.total)
        val permille = (((s.done + s.fraction.coerceIn(0f, 1f)) / s.total.coerceAtLeast(1)) * 1000).toInt()
        return b.setContentText(getString(R.string.work_progress, current, s.total, s.name))
            .setProgress(1000, permille.coerceIn(0, 1000), false)
            .build()
    }

    private fun notify(id: Int, n: Notification) {
        val nm = NotificationManagerCompat.from(this)
        if (nm.areNotificationsEnabled()) runCatching { nm.notify(id, n) }
    }

    /**
     * Android 15 and later stop a mediaProcessing service after six hours in a day. The app must
     * stop the service within seconds, or the system ends the app. Files saved so far stay saved.
     */
    override fun onTimeout(startId: Int, fgsType: Int) {
        WorkProgress.timedOut()
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    companion object {
        private const val CHANNEL = "work"
        private const val PROGRESS_ID = 1
        private const val DONE_ID = 2
        private const val UPDATE_EVERY_MS = 700L

        fun ensureChannel(context: Context) {
            val nm = context.getSystemService(NotificationManager::class.java)
            if (nm.getNotificationChannel(CHANNEL) == null) {
                nm.createNotificationChannel(
                    NotificationChannel(CHANNEL, context.getString(R.string.channel_work), NotificationManager.IMPORTANCE_LOW),
                )
            }
        }

        fun openApp(context: Context): PendingIntent = PendingIntent.getActivity(
            context, 0,
            Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
    }
}
