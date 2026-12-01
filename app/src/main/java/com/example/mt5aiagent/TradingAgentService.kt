package com.example.mt5aiagent

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat

class TradingAgentService : Service() {
    companion object {
        private const val CHANNEL_ID = "sentinel_x_foreground_v1"
        private const val NOTIF_ID = 1001
    }

    override fun onCreate() {
        super.onCreate()
        try { createNotificationChannel() } catch (_: Exception) { }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        return try {
            val notification = buildNotification()
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                startForeground(NOTIF_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
            } else {
                startForeground(NOTIF_ID, notification)
            }
            START_STICKY
        } catch (e: Exception) {
            // Fallback jika startForeground gagal
            try {
                val fallback = NotificationCompat.Builder(this, CHANNEL_ID)
                    .setContentTitle("Sentinel X")
                    .setContentText("Service berjalan (limited)")
                    .setSmallIcon(android.R.drawable.ic_menu_compass)
                    .build()
                startForeground(NOTIF_ID, fallback)
                START_STICKY
            } catch (_: Exception) {
                try { stopSelf() } catch (_: Exception) { }
                START_NOT_STICKY
            }
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                stopForeground(STOP_FOREGROUND_REMOVE)
            } else {
                @Suppress("DEPRECATION")
                stopForeground(true)
            }
        } catch (_: Exception) { }
        super.onDestroy()
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        try {
            val nm = getSystemService(NotificationManager::class.java) ?: return
            if (nm.getNotificationChannel(CHANNEL_ID) != null) return
            val channel = NotificationChannel(
                CHANNEL_ID, "Sentinel X Agent", NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Bot trading aktif di background"
                setSound(null, null)
                enableVibration(false)
            }
            nm.createNotificationChannel(channel)
        } catch (_: Exception) { }
    }

    private fun buildNotification(): Notification {
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("Sentinel X V12.0")
            .setContentText("Bot trading aktif — memantau market")
            .setSmallIcon(android.R.drawable.ic_menu_compass)
            .setOngoing(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setSilent(true)
            .build()
    }
}
