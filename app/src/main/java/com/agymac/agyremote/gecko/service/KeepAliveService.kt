package com.agymac.agyremote.gecko.service

import android.app.Notification
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.os.IBinder
import androidx.core.app.NotificationCompat
import com.agymac.agyremote.gecko.AgyGeckoApp
import com.agymac.agyremote.gecko.MainActivity
import com.agymac.agyremote.gecko.R
import org.json.JSONObject

class KeepAliveService : Service() {

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
                return START_NOT_STICKY
            }
            ACTION_UPDATE_STATUS -> {
                val status = intent.getStringExtra(EXTRA_STATUS_TEXT) ?: "点击快速返回 Antigravity 会话"
                startForeground(NOTIFICATION_ID, buildNotification(status))
                return START_STICKY
            }
        }
        startForeground(NOTIFICATION_ID, buildNotification("点击快速返回 Antigravity 会话"))
        return START_STICKY
    }

    private fun buildNotification(contentText: String): Notification {
        val openIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val openPendingIntent = PendingIntent.getActivity(
            this, 0, openIntent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val stopIntent = Intent(this, KeepAliveService::class.java).apply { action = ACTION_STOP }
        val stopPendingIntent = PendingIntent.getService(
            this, 1, stopIntent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        return NotificationCompat.Builder(this, AgyGeckoApp.CHANNEL_KEEP_ALIVE)
            .setContentTitle("AgyRemote Gecko · 保活中")
            .setContentText(contentText)
            .setSmallIcon(R.drawable.ic_notification)
            .setColor(0xFFFB923C.toInt())
            .setOngoing(true)
            .setSilent(true)
            .setUsesChronometer(true)
            .setCategory(NotificationCompat.CATEGORY_STATUS)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setContentIntent(openPendingIntent)
            .addAction(0, "停止保活", stopPendingIntent)
            .addExtras(buildSuperIslandExtras())
            .build()
    }

    private fun buildSuperIslandExtras(): Bundle {
        val focusParam = JSONObject().apply {
            put("param_v2", JSONObject().apply {
                put("business", "agy_gecko_keep_alive")
                put("ticker", "AgyRemote Gecko 已连接")
                put("enableFloat", false)
                put("updatable", true)
                put("baseInfo", JSONObject().apply {
                    put("type", 1)
                    put("title", "AgyRemote Gecko")
                    put("content", "远程会话保活中")
                    put("subTitle", "点击返回")
                })
            })
        }.toString()

        return Bundle().apply {
            putString("miui.focus.param", focusParam)
            putBoolean("android.requestPromotedOngoing", true)
            putString("android.shortCriticalText", "AGY")
        }
    }

    companion object {
        private const val NOTIFICATION_ID = 2001
        private const val ACTION_STOP = "com.agymac.agyremote.gecko.ACTION_STOP"
        private const val ACTION_UPDATE_STATUS = "com.agymac.agyremote.gecko.ACTION_UPDATE_STATUS"
        private const val EXTRA_STATUS_TEXT = "extra_status_text"

        @Volatile
        var onQuickReplyListener: ((String) -> Unit)? = null

        fun start(context: Context) {
            val intent = Intent(context, KeepAliveService::class.java)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, KeepAliveService::class.java))
        }

        fun updateStatus(context: Context, statusText: String) {
            val intent = Intent(context, KeepAliveService::class.java).apply {
                action = ACTION_UPDATE_STATUS
                putExtra(EXTRA_STATUS_TEXT, statusText)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
        }
    }
}
