package com.yuu18id.mangatranslator.service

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
import com.yuu18id.mangatranslator.MainActivity
import com.yuu18id.mangatranslator.R
import com.yuu18id.mangatranslator.domain.model.BatchPageStatus
import com.yuu18id.mangatranslator.domain.model.BatchUiState
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import java.lang.ref.WeakReference
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import javax.inject.Inject

@AndroidEntryPoint
class BatchTranslationService : Service() {

    @Inject
    lateinit var batchTranslationManager: BatchTranslationManager

    companion object {
        const val CHANNEL_ID = "batch_translation_channel"
        const val NOTIFICATION_ID = 4001
        const val COMPLETE_NOTIFICATION_ID = 4002

        const val ACTION_START = "com.yuu18id.mangatranslator.action.START_BATCH_SERVICE"
        const val ACTION_STOP = "com.yuu18id.mangatranslator.action.STOP_BATCH_SERVICE"
        const val ACTION_CANCEL = "com.yuu18id.mangatranslator.action.CANCEL_BATCH"
        const val ACTION_OPEN_BATCH_READER = "com.yuu18id.mangatranslator.action.OPEN_BATCH_READER"

        const val EXTRA_TOTAL = "extra_total"
        const val EXTRA_COMPLETED = "extra_completed"
        const val EXTRA_IS_SUCCESS = "extra_is_success"
        const val EXTRA_READER_HISTORY_IDS = "extra_reader_history_ids"
        private const val EXTRA_SESSION_TOKEN = "extra_session_token"
        private const val WAKELOCK_TIMEOUT_MS = 30 * 60 * 1000L

        private val activeSessionToken = AtomicLong(0L)
        private val isSessionRunning = AtomicBoolean(false)
        @Volatile
        private var activeServiceRef: WeakReference<BatchTranslationService>? = null

        fun start(context: Context, total: Int) {
            val token = activeSessionToken.incrementAndGet()
            isSessionRunning.set(true)
            val intent = Intent(context, BatchTranslationService::class.java).apply {
                action = ACTION_START
                putExtra(EXTRA_TOTAL, total)
                putExtra(EXTRA_SESSION_TOKEN, token)
            }
            try {
                context.startForegroundService(intent)
            } catch (e: Throwable) {
                // Handles ForegroundServiceStartNotAllowedException on Android 12+ (API 31+)
                // and IllegalStateException when invoked while backgrounded.
                android.util.Log.e("BatchTranslationService", "Could not start foreground batch service: ${e.message}", e)
            }
        }

        fun updateProgress(context: Context, completed: Int, total: Int, progress: Float, message: String) {
            if (!isSessionRunning.get()) return
            try {
                val notificationManager = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
                if (notificationManager != null) {
                    ensureNotificationChannel(context, notificationManager)
                    val notification = buildOngoingNotification(context, completed, total, progress, message)
                    notificationManager.notify(NOTIFICATION_ID, notification)
                }
                activeServiceRef?.get()?.renewWakeLockIfHeld()
            } catch (_: Throwable) {}
        }

        fun stop(
            context: Context,
            isSuccess: Boolean = true,
            completed: Int = 0,
            total: Int = 0,
            historyIds: List<Long> = emptyList()
        ) {
            isSessionRunning.set(false)
            activeSessionToken.incrementAndGet()
            try {
                val intent = Intent(context, BatchTranslationService::class.java).apply {
                    action = ACTION_STOP
                    putExtra(EXTRA_IS_SUCCESS, isSuccess)
                    putExtra(EXTRA_COMPLETED, completed)
                    putExtra(EXTRA_TOTAL, total)
                    if (historyIds.isNotEmpty()) {
                        putExtra(EXTRA_READER_HISTORY_IDS, historyIds.joinToString(","))
                    }
                }
                context.startService(intent)
            } catch (_: IllegalStateException) {
                // If app is in background and cannot startService, cancel ongoing notification
                // and display completion notification directly.
                try {
                    val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
                    if (nm != null) {
                        ensureNotificationChannel(context, nm)
                        nm.cancel(NOTIFICATION_ID)
                        if (isSuccess && completed > 0) {
                            val completeNotification = buildCompleteNotification(context, completed, total, historyIds)
                            nm.notify(COMPLETE_NOTIFICATION_ID, completeNotification)
                        }
                    }
                } catch (_: Throwable) {}
            } catch (_: Throwable) {}
        }

        fun buildOngoingNotification(context: Context, completed: Int, total: Int, progress: Float, message: String): Notification {
            val appIntent = Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            }
            val contentPendingIntent = PendingIntent.getActivity(
                context,
                0,
                appIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )

            val cancelIntent = Intent(context, BatchTranslationService::class.java).apply {
                action = ACTION_CANCEL
            }
            val cancelPendingIntent = PendingIntent.getService(
                context,
                1,
                cancelIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )

            val progressPercent = (progress * 100).toInt().coerceIn(0, 100)
            val contentText = if (message.isNotBlank()) {
                context.getString(R.string.notification_batch_progress_with_stage, completed, total, progressPercent, message)
            } else {
                context.getString(R.string.notification_batch_progress, completed, total, progressPercent)
            }

            return NotificationCompat.Builder(context, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_notification_badge)
                .setContentTitle(context.getString(R.string.notification_batch_title))
                .setContentText(contentText)
                .setProgress(100, progressPercent, false)
                .setOngoing(true)
                .setContentIntent(contentPendingIntent)
                .addAction(
                    android.R.drawable.ic_menu_close_clear_cancel,
                    context.getString(R.string.action_cancel),
                    cancelPendingIntent
                )
                .setPriority(NotificationCompat.PRIORITY_LOW)
                .setCategory(NotificationCompat.CATEGORY_PROGRESS)
                .build()
        }

        fun buildCompleteNotification(
            context: Context,
            completed: Int,
            total: Int,
            historyIds: List<Long> = emptyList()
        ): Notification {
            val appIntent = Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
                if (historyIds.isNotEmpty()) {
                    action = ACTION_OPEN_BATCH_READER
                    putExtra(EXTRA_READER_HISTORY_IDS, historyIds.joinToString(","))
                }
            }
            val contentPendingIntent = PendingIntent.getActivity(
                context,
                2,
                appIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )

            return NotificationCompat.Builder(context, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_notification_badge)
                .setContentTitle(context.getString(R.string.notification_batch_complete_title))
                .setContentText(context.resources.getQuantityString(R.plurals.notification_batch_complete_msg, total, completed, total))
                .setContentIntent(contentPendingIntent)
                .setAutoCancel(true)
                .setPriority(NotificationCompat.PRIORITY_DEFAULT)
                .build()
        }

        private fun ensureNotificationChannel(context: Context, nm: NotificationManager) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                context.getString(R.string.notification_channel_batch_title),
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = context.getString(R.string.notification_channel_batch_desc)
                setShowBadge(false)
            }
            nm.createNotificationChannel(channel)
        }

        internal fun resolveStopSuccess(state: BatchUiState): Boolean {
            state.lastRunSucceeded?.let { return it }
            val isCancelled = state.pages.any { it.status == BatchPageStatus.CANCELLED }
            return BatchTranslationManager.computeBatchSuccess(
                finalCompleted = state.completedCount,
                finalFailed = state.failedCount,
                total = state.pages.size,
                isCancelled = isCancelled
            )
        }
    }

    private var wakeLock: PowerManager.WakeLock? = null
    private lateinit var notificationManager: NotificationManager
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var isForegroundActive = false
    private var lastStartId: Int = -1

    override fun onCreate() {
        super.onCreate()
        notificationManager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        ensureNotificationChannel(this, notificationManager)

        // Monitor batch processing state to self-terminate gracefully when batch completes or cancels
        serviceScope.launch {
            batchTranslationManager.uiState.collect { state ->
                if (!state.isProcessing && isForegroundActive) {
                    val completed = state.completedCount
                    val total = state.pages.size
                    val isSuccess = resolveStopSuccess(state)
                    val historyIds = state.pages.mapNotNull { it.historyId }
                    handleStop(isSuccess, completed, total, historyIds)
                }
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        lastStartId = startId
        val action = intent?.action ?: return START_NOT_STICKY

        when (action) {
            ACTION_START -> {
                val token = intent.getLongExtra(EXTRA_SESSION_TOKEN, -1L)
                if (!isSessionRunning.get() || (token != -1L && token != activeSessionToken.get())) {
                    // Batch already finished or was cancelled before ACTION_START arrived.
                    handleStop(isSuccess = false, completed = 0, total = 0)
                    return START_NOT_STICKY
                }
                val total = intent.getIntExtra(EXTRA_TOTAL, 0)
                val notification = buildOngoingNotification(this, 0, total, 0f, "")
                if (startForegroundCompat(notification)) {
                    activeServiceRef = WeakReference(this)
                    acquireWakeLock()
                }
            }
            ACTION_CANCEL -> {
                batchTranslationManager.cancelBatchTranslation()
                handleStop(isSuccess = false, completed = 0, total = 0)
            }
            ACTION_STOP -> {
                val isSuccess = intent.getBooleanExtra(EXTRA_IS_SUCCESS, true)
                val completed = intent.getIntExtra(EXTRA_COMPLETED, 0)
                val total = intent.getIntExtra(EXTRA_TOTAL, 0)
                val rawIds = intent.getStringExtra(EXTRA_READER_HISTORY_IDS)
                val historyIds = com.yuu18id.mangatranslator.ui.reader.ReaderViewModel.parseHistoryIdsArg(rawIds)
                handleStop(isSuccess, completed, total, historyIds)
            }
        }

        return START_NOT_STICKY
    }

    override fun onTimeout(startId: Int, fgsType: Int) {
        android.util.Log.w("BatchTranslationService", "Foreground dataSync timeout reached; stopping batch cleanly")
        batchTranslationManager.cancelBatchTranslation()
        handleStop(isSuccess = false, completed = 0, total = 0)
    }

    private fun handleStop(
        isSuccess: Boolean,
        completed: Int,
        total: Int,
        historyIds: List<Long> = emptyList()
    ) {
        val wasForeground = isForegroundActive
        isForegroundActive = false
        releaseWakeLock()
        if (wasForeground) {
            stopForeground(STOP_FOREGROUND_REMOVE)
            if (isSuccess && completed > 0) {
                val completeNotification = buildCompleteNotification(this, completed, total, historyIds)
                notificationManager.notify(COMPLETE_NOTIFICATION_ID, completeNotification)
            }
        } else {
            notificationManager.cancel(NOTIFICATION_ID)
        }

        if (lastStartId >= 0) {
            stopSelf(lastStartId)
        } else {
            stopSelf()
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        if (activeServiceRef?.get() === this) {
            activeServiceRef = null
        }
        serviceScope.cancel()
        releaseWakeLock()
        super.onDestroy()
    }

    private fun startForegroundCompat(notification: Notification): Boolean {
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
            } else {
                startForeground(NOTIFICATION_ID, notification)
            }
            isForegroundActive = true
            true
        } catch (e: Throwable) {
            isForegroundActive = false
            android.util.Log.e("BatchTranslationService", "startForeground failed: ${e.message}", e)
            stopSelf()
            false
        }
    }

    private fun acquireWakeLock() {
        if (wakeLock == null) {
            val powerManager = getSystemService(Context.POWER_SERVICE) as PowerManager
            wakeLock = powerManager.newWakeLock(
                PowerManager.PARTIAL_WAKE_LOCK,
                "MangaTranslator:BatchTranslationWakeLock"
            ).apply {
                setReferenceCounted(false)
                acquire(WAKELOCK_TIMEOUT_MS)
            }
        } else {
            renewWakeLockIfHeld()
        }
    }

    private fun renewWakeLockIfHeld() {
        try {
            val wl = wakeLock ?: return
            if (isForegroundActive) {
                wl.acquire(WAKELOCK_TIMEOUT_MS)
            }
        } catch (_: Exception) {}
    }

    private fun releaseWakeLock() {
        try {
            if (wakeLock?.isHeld == true) {
                wakeLock?.release()
            }
        } catch (_: Exception) {}
        wakeLock = null
    }
}
