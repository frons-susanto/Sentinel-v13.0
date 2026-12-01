package com.example.mt5aiagent

import android.app.Notification
import android.app.NotificationChannel
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.util.Log
import androidx.core.app.NotificationCompat

/**
 * Foreground service penanda mode otonom Sentinel-X.
 *
 * Tipe FGS:
 *  - API >= 34 : specialUse  (tanpa batas durasi)
 *  - API 30-33 : dataSync
 *  - API < 30  : startForeground 2-arg
 *
 * Manifest WAJIB: android:foregroundServiceType="specialUse|dataSync"
 * plus izin FOREGROUND_SERVICE_SPECIAL_USE dan FOREGROUND_SERVICE_DATA_SYNC.
 *
 * Catatan: android.app.NotificationManager dirujuk fully-qualified karena
 * proyek ini memiliki object bernama NotificationManager sendiri.
 */
class TradingAgentService : Service() {

    companion object {
        private const val TAG = "SentinelX_FGS"
        private const val CHANNEL_ID = "sentinel_x_foreground_v1"
        private const val NOTIF_ID = 1001

        private const val WAKELOCK_TAG = "SentinelX:AgentLoop"
        private const val WAKELOCK_TIMEOUT_MS = 6L * 60L * 60L * 1000L
        private const val WAKELOCK_REFRESH_MS = 5L * 60L * 60L * 1000L

        /** Set false bila konsumsi baterai menjadi masalah. */
        private const val USE_WAKE_LOCK = true
    }

    private var wakeLock: PowerManager.WakeLock? = null
    private val mainHandler = Handler(Looper.getMainLooper())
    private var wakeRefreshRunnable: Runnable? = null

    @Volatile private var isForegroundPromoted = false

    // ═══════════════════ LIFECYCLE ═══════════════════

    override fun onCreate() {
        super.onCreate()
        try {
            createNotificationChannel()
        } catch (e: Exception) {
            Log.w(TAG, "createNotificationChannel: ${e.message}")
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val notification = try {
            buildNotification()
        } catch (e: Exception) {
            Log.w(TAG, "buildNotification: ${e.message}")
            buildMinimalNotification()
        }

        isForegroundPromoted = promoteToForeground(notification)

        if (!isForegroundPromoted) {
            Log.e(TAG, "startForeground gagal pada semua jalur - layanan dihentikan")
            releaseWakeLock()
            try {
                stopSelf()
            } catch (_: Exception) {
            }
            return START_NOT_STICKY
        }

        if (USE_WAKE_LOCK) {
            acquireWakeLock()
            scheduleWakeRefresh()
        }
        return START_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onTaskRemoved(rootIntent: Intent?) {
        super.onTaskRemoved(rootIntent)
    }

    override fun onDestroy() {
        cancelWakeRefresh()
        releaseWakeLock()
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                stopForeground(STOP_FOREGROUND_REMOVE)
            } else {
                @Suppress("DEPRECATION")
                stopForeground(true)
            }
        } catch (_: Exception) {
        }
        isForegroundPromoted = false
        super.onDestroy()
    }

    // ═══════════════════ FOREGROUND PROMOTION ═══════════════════

    private fun promoteToForeground(notification: Notification): Boolean {
        try {
            when {
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE ->
                    startForeground(
                        NOTIF_ID,
                        notification,
                        ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
                    )

                Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q ->
                    startForeground(
                        NOTIF_ID,
                        notification,
                        ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
                    )

                else ->
                    startForeground(NOTIF_ID, notification)
            }
            return true
        } catch (e: Exception) {
            Log.w(TAG, "startForeground bertipe gagal: ${e.message}")
        }

        try {
            startForeground(NOTIF_ID, notification)
            Log.i(TAG, "startForeground fallback (tipe dari manifest) berhasil")
            return true
        } catch (e: Exception) {
            Log.w(TAG, "startForeground 2-arg gagal: ${e.message}")
        }

        return try {
            startForeground(NOTIF_ID, buildMinimalNotification())
            Log.i(TAG, "startForeground minimal berhasil")
            true
        } catch (e: Exception) {
            Log.e(TAG, "startForeground minimal gagal: ${e.message}")
            false
        }
    }

    // ═══════════════════ WAKE LOCK ═══════════════════

    private fun acquireWakeLock() {
        try {
            val existing = wakeLock
            if (existing != null && existing.isHeld) return

            val pm = getSystemService(Context.POWER_SERVICE) as? PowerManager ?: return
            if (!pm.isWakeLockLevelSupported(PowerManager.PARTIAL_WAKE_LOCK)) return

            val wl = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, WAKELOCK_TAG)
            wl.setReferenceCounted(false)
            wl.acquire(WAKELOCK_TIMEOUT_MS)
            wakeLock = wl
            Log.d(TAG, "WakeLock acquired")
        } catch (e: Exception) {
            Log.w(TAG, "acquireWakeLock: ${e.message}")
        }
    }

    private fun releaseWakeLock() {
        try {
            val wl = wakeLock
            if (wl != null && wl.isHeld) wl.release()
        } catch (_: Exception) {
        }
        wakeLock = null
    }

    private fun scheduleWakeRefresh() {
        cancelWakeRefresh()
        val runnable = object : Runnable {
            override fun run() {
                if (!isForegroundPromoted) return
                try {
                    val wl = wakeLock
                    if (wl != null && wl.isHeld) {
                        wl.acquire(WAKELOCK_TIMEOUT_MS)
                    } else {
                        acquireWakeLock()
                    }
                } catch (e: Exception) {
                    Log.w(TAG, "wakeRefresh: ${e.message}")
                }
                mainHandler.postDelayed(this, WAKELOCK_REFRESH_MS)
            }
        }
        wakeRefreshRunnable = runnable
        mainHandler.postDelayed(runnable, WAKELOCK_REFRESH_MS)
    }

    private fun cancelWakeRefresh() {
        try {
            wakeRefreshRunnable?.let { mainHandler.removeCallbacks(it) }
        } catch (_: Exception) {
        }
        wakeRefreshRunnable = null
    }

    // ═══════════════════ NOTIFIKASI ═══════════════════

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val nm = getSystemService(android.app.NotificationManager::class.java) ?: return
        if (nm.getNotificationChannel(CHANNEL_ID) != null) return
        val channel = NotificationChannel(
            CHANNEL_ID,
            "Sentinel X Agent",
            android.app.NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = "Bot trading aktif di background"
            setSound(null, null)
            enableVibration(false)
            setShowBadge(false)
        }
        nm.createNotificationChannel(channel)
    }

    private fun buildContentIntent(): PendingIntent? {
        return try {
            val launch = Intent(this, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            }
            var flag = PendingIntent.FLAG_UPDATE_CURRENT
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                flag = flag or PendingIntent.FLAG_IMMUTABLE
            }
            PendingIntent.getActivity(this, 0, launch, flag)
        } catch (e: Exception) {
            Log.w(TAG, "buildContentIntent: ${e.message}")
            null
        }
    }

    private fun buildNotification(): Notification {
        val builder = NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("Sentinel X V12.0")
            .setContentText("Bot trading aktif - memantau market")
            .setSmallIcon(android.R.drawable.ic_menu_compass)
            .setOngoing(true)
            .setShowWhen(false)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setSilent(true)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
        buildContentIntent()?.let { builder.setContentIntent(it) }
        return builder.build()
    }

    private fun buildMinimalNotification(): Notification {
        val builder = NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("Sentinel X")
            .setContentText("Service berjalan (limited)")
            .setSmallIcon(android.R.drawable.ic_menu_compass)
            .setOngoing(true)
            .setShowWhen(false)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setSilent(true)
        buildContentIntent()?.let { builder.setContentIntent(it) }
        return builder.build()
    }
}
