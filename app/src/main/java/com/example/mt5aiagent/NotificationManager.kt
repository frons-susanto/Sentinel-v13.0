package com.example.mt5aiagent

import android.app.NotificationChannel
import android.app.NotificationManager as AndroidNotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat

object NotificationManager {

    private const val CHANNEL_TRADES = "sentinel_trades"
    private const val CHANNEL_ALERTS = "sentinel_alerts"

    private const val NOTIF_ID_TRADE = 2001
    private const val NOTIF_ID_ALERT = 2002

    fun initChannels(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        try {
            val nm = context.getSystemService(AndroidNotificationManager::class.java) ?: return
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL_TRADES, "Trading Events", AndroidNotificationManager.IMPORTANCE_DEFAULT).apply {
                    description = "Notifikasi trade dibuka/ditutup"
                    enableVibration(true)
                }
            )
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL_ALERTS, "Alerts & Warnings", AndroidNotificationManager.IMPORTANCE_HIGH).apply {
                    description = "Guardian block, emergency"
                    enableVibration(true)
                }
            )
        } catch (_: Exception) { }
    }

    fun notifyTradeOpened(
        context: Context, symbol: String, decision: String,
        lot: String, entryPrice: Double, slPoints: Int, tpPoints: Int
    ) {
        try {
            val icon = if (decision == "BUY") "🟢" else "🔴"
            val title = "$icon $decision $symbol @ ${String.format("%.2f", entryPrice)}"
            val body = "Lot: $lot | SL: $slPoints | TP: $tpPoints"

            val intent = Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            }
            val pending = PendingIntent.getActivity(
                context, NOTIF_ID_TRADE, intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )

            val notif = NotificationCompat.Builder(context, CHANNEL_TRADES)
                .setSmallIcon(android.R.drawable.ic_dialog_info)
                .setContentTitle(title)
                .setContentText(body)
                .setStyle(NotificationCompat.BigTextStyle().bigText(body))
                .setPriority(NotificationCompat.PRIORITY_DEFAULT)
                .setContentIntent(pending)
                .setAutoCancel(true)
                .build()

            if (hasPermission(context)) {
                NotificationManagerCompat.from(context).notify(NOTIF_ID_TRADE, notif)
            }
        } catch (_: Exception) { }
    }

    fun notifyTradeClosed(context: Context, symbol: String, outcome: String, pnlPoints: Int) {
        try {
            val icon = when (outcome) {
                "WIN" -> "✅"
                "LOSS" -> "❌"
                else -> "➖"
            }
            val title = "$icon Trade Closed: $outcome"
            val body = "$symbol | PnL: ${if (pnlPoints >= 0) "+" else ""}$pnlPoints pts"

            val intent = Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            }
            val pending = PendingIntent.getActivity(
                context, NOTIF_ID_TRADE, intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )

            val notif = NotificationCompat.Builder(context, CHANNEL_TRADES)
                .setSmallIcon(android.R.drawable.ic_dialog_info)
                .setContentTitle(title)
                .setContentText(body)
                .setPriority(NotificationCompat.PRIORITY_DEFAULT)
                .setContentIntent(pending)
                .setAutoCancel(true)
                .build()

            if (hasPermission(context)) {
                NotificationManagerCompat.from(context).notify(NOTIF_ID_TRADE, notif)
            }
        } catch (_: Exception) { }
    }

    fun notifyGuardianBlock(context: Context, reason: String, type: String) {
        try {
            val title = "🛡️ Guardian Block: $type"
            val body = reason.take(200)

            val intent = Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            }
            val pending = PendingIntent.getActivity(
                context, NOTIF_ID_ALERT, intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )

            val notif = NotificationCompat.Builder(context, CHANNEL_ALERTS)
                .setSmallIcon(android.R.drawable.ic_dialog_alert)
                .setContentTitle(title)
                .setContentText(body)
                .setStyle(NotificationCompat.BigTextStyle().bigText(body))
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setContentIntent(pending)
                .setAutoCancel(true)
                .build()

            if (hasPermission(context)) {
                NotificationManagerCompat.from(context).notify(NOTIF_ID_ALERT, notif)
            }
        } catch (_: Exception) { }
    }

    fun notifyEmergencyClose(context: Context, positionsClosed: Int, brokers: Int) {
        try {
            val title = "🛑 EMERGENCY CLOSE"
            val body = "$positionsClosed posisi ditutup di $brokers broker"

            val intent = Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            }
            val pending = PendingIntent.getActivity(
                context, NOTIF_ID_ALERT, intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )

            val notif = NotificationCompat.Builder(context, CHANNEL_ALERTS)
                .setSmallIcon(android.R.drawable.ic_dialog_alert)
                .setContentTitle(title)
                .setContentText(body)
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setContentIntent(pending)
                .setAutoCancel(true)
                .build()

            if (hasPermission(context)) {
                NotificationManagerCompat.from(context).notify(NOTIF_ID_ALERT, notif)
            }
        } catch (_: Exception) { }
    }

    private fun hasPermission(context: Context): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            context.checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) ==
                    android.content.pm.PackageManager.PERMISSION_GRANTED
        } else true
    }

    fun cancelAll(context: Context) {
        try { NotificationManagerCompat.from(context).cancelAll() } catch (_: Exception) { }
    }
}
