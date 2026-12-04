package com.smrp.launcher.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.wifi.WifiManager
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.smrp.launcher.MainActivity
import com.smrp.launcher.R
import com.smrp.launcher.data.CacheDownloadManager
import com.smrp.launcher.data.CachePhase
import com.smrp.launcher.data.CacheState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

class CacheDownloadService : Service() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private lateinit var cacheDownloadManager: CacheDownloadManager
    private lateinit var notificationManager: NotificationManager

    private var downloadJob: Job? = null
    private var observerJob: Job? = null
    private var wakeLock: PowerManager.WakeLock? = null
    private var wifiLock: WifiManager.WifiLock? = null

    override fun onCreate() {
        super.onCreate()
        cacheDownloadManager = CacheDownloadManager.getInstance(applicationContext)
        notificationManager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        ensureNotificationChannel()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_PAUSE_DOWNLOAD -> {
                handlePauseRequest()
                return START_NOT_STICKY
            }
            ACTION_START_DOWNLOAD, null -> {
                val forceRedownload = intent?.getBooleanExtra(EXTRA_FORCE_REDOWNLOAD, false) ?: false
                startForegroundCompat(buildProgressNotification(cacheDownloadManager.state.value))
                startBackgroundWork(forceRedownload)
                return START_REDELIVER_INTENT
            }
            else -> return START_NOT_STICKY
        }
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        // Keep foreground download running even when user swipes launcher UI from recents
        super.onTaskRemoved(rootIntent)
    }

    override fun onDestroy() {
        releaseLocks()
        observerJob?.cancel()
        downloadJob?.cancel()
        serviceScope.cancel()
        super.onDestroy()
    }

    private fun startBackgroundWork(forceRedownload: Boolean) {
        if (downloadJob?.isActive == true) return

        acquireLocks()
        notificationManager.cancel(RESULT_NOTIFICATION_ID)

        observerJob?.cancel()
        observerJob = serviceScope.launch {
            var lastNotifyMs = 0L
            var lastPhase: CachePhase? = null
            cacheDownloadManager.state.collect { state ->
                if (state.phase == CachePhase.DOWNLOADING || state.phase == CachePhase.EXTRACTING) {
                    val now = System.currentTimeMillis()
                    if (state.phase != lastPhase || now - lastNotifyMs >= 350L) {
                        lastPhase = state.phase
                        lastNotifyMs = now
                        notificationManager.notify(PROGRESS_NOTIFICATION_ID, buildProgressNotification(state))
                    }
                }
            }
        }

        downloadJob = serviceScope.launch {
            try {
                cacheDownloadManager.downloadAndExtract(forceRedownload = forceRedownload)
            } catch (_: CancellationException) {
                // Paused cleanly; partial file preserved on disk
            } finally {
                observerJob?.cancel()
                releaseLocks()
                postCompletionNotification(cacheDownloadManager.state.value)
                ServiceCompat.stopForeground(this@CacheDownloadService, ServiceCompat.STOP_FOREGROUND_REMOVE)
                stopSelf()
            }
        }
    }

    private fun handlePauseRequest() {
        cacheDownloadManager.abortActiveNetworkCall()
        downloadJob?.cancel()
        if (downloadJob == null) {
            releaseLocks()
            ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
            stopSelf()
        }
    }

    private fun startForegroundCompat(notification: Notification) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ServiceCompat.startForeground(
                this,
                PROGRESS_NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
            )
        } else {
            startForeground(PROGRESS_NOTIFICATION_ID, notification)
        }
    }

    private fun acquireLocks() {
        runCatching {
            if (wakeLock == null) {
                val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
                wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, WAKE_LOCK_TAG).apply {
                    setReferenceCounted(false)
                }
            }
            if (wakeLock?.isHeld == false) {
                wakeLock?.acquire(TWO_HOURS_MS)
            }
        }

        runCatching {
            if (wifiLock == null) {
                val wm = applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
                val mode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    WifiManager.WIFI_MODE_FULL_LOW_LATENCY
                } else {
                    @Suppress("DEPRECATION")
                    WifiManager.WIFI_MODE_FULL_HIGH_PERF
                }
                wifiLock = wm.createWifiLock(mode, WIFI_LOCK_TAG).apply {
                    setReferenceCounted(false)
                }
            }
            if (wifiLock?.isHeld == false) {
                wifiLock?.acquire()
            }
        }
    }

    private fun releaseLocks() {
        runCatching {
            if (wakeLock?.isHeld == true) {
                wakeLock?.release()
            }
        }
        runCatching {
            if (wifiLock?.isHeld == true) {
                wifiLock?.release()
            }
        }
    }

    private fun ensureNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "Game File Downloads",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Shows background download and extraction progress for SMRP game files"
                setShowBadge(false)
            }
            notificationManager.createNotificationChannel(channel)
        }
    }

    private fun buildProgressNotification(state: CacheState): Notification {
        val openAppIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val pauseIntent = PendingIntent.getService(
            this,
            1,
            Intent(this, CacheDownloadService::class.java).apply {
                action = ACTION_PAUSE_DOWNLOAD
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val title = when (state.phase) {
            CachePhase.EXTRACTING -> "Extracting SMRP game files..."
            else -> "Downloading SMRP game files..."
        }

        val contentText = buildString {
            if (state.formattedSizeProgress.isNotEmpty()) {
                append(state.formattedSizeProgress)
            } else {
                append(state.statusText)
            }
            if (state.formattedSpeed.isNotEmpty()) {
                append(" • ")
                append(state.formattedSpeed)
            }
            if (!state.isIndeterminate) {
                append(" (${state.percentage}%)")
            }
        }

        val builder = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_launcher_foreground)
            .setContentTitle(title)
            .setContentText(contentText)
            .setContentIntent(openAppIntent)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setProgress(100, state.percentage, state.isIndeterminate)

        if (state.phase != CachePhase.EXTRACTING) {
            builder.addAction(0, "Pause", pauseIntent)
        }

        return builder.build()
    }

    private fun postCompletionNotification(state: CacheState) {
        val openAppIntent = PendingIntent.getActivity(
            this,
            2,
            Intent(this, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val (title, text) = when (state.phase) {
            CachePhase.READY -> "SMRP Game Files Ready" to "Tap to open launcher and play."
            CachePhase.PAUSED -> "Download Paused" to (
                if (state.formattedSizeProgress.isNotEmpty()) {
                    "Saved ${state.formattedSizeProgress}. Reopen launcher to resume."
                } else {
                    "Reopen launcher to resume."
                }
            )
            CachePhase.ERROR -> "Download Interrupted" to (
                state.errorMessage ?: "Tap to reopen launcher and resume."
            )
            else -> return
        }

        val notification = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_launcher_foreground)
            .setContentTitle(title)
            .setContentText(text)
            .setContentIntent(openAppIntent)
            .setAutoCancel(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .build()

        notificationManager.notify(RESULT_NOTIFICATION_ID, notification)
    }

    companion object {
        private const val CHANNEL_ID = "smrp_cache_download"
        private const val PROGRESS_NOTIFICATION_ID = 4101
        private const val RESULT_NOTIFICATION_ID = 4102
        private const val WAKE_LOCK_TAG = "SMRPLauncher:CacheDownloadWakeLock"
        private const val WIFI_LOCK_TAG = "SMRPLauncher:CacheDownloadWifiLock"
        private const val TWO_HOURS_MS = 2L * 60L * 60L * 1000L

        const val ACTION_START_DOWNLOAD = "com.smrp.launcher.action.START_DOWNLOAD"
        const val ACTION_PAUSE_DOWNLOAD = "com.smrp.launcher.action.PAUSE_DOWNLOAD"
        const val EXTRA_FORCE_REDOWNLOAD = "extra_force_redownload"

        fun startDownload(context: Context, forceRedownload: Boolean = false) {
            val intent = Intent(context.applicationContext, CacheDownloadService::class.java).apply {
                action = ACTION_START_DOWNLOAD
                putExtra(EXTRA_FORCE_REDOWNLOAD, forceRedownload)
            }
            ContextCompat.startForegroundService(context.applicationContext, intent)
        }

        fun pauseDownload(context: Context) {
            val appCtx = context.applicationContext
            CacheDownloadManager.getInstance(appCtx).abortActiveNetworkCall()
            val intent = Intent(appCtx, CacheDownloadService::class.java).apply {
                action = ACTION_PAUSE_DOWNLOAD
            }
            runCatching { appCtx.startService(intent) }
        }
    }
}
