package com.banglaepub.converter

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

class OcrForegroundService : Service() {

    private var wakeLock: PowerManager.WakeLock? = null
    private var currentTitle: String = "Bangla EPUB Converter"
    private var currentMode: String = "OCR"

    companion object {
        const val CHANNEL_ID = "bangla_epub_ocr_channel"
        const val NOTIFICATION_ID = 4102

        const val ACTION_START = "com.banglaepub.converter.OCR_START"
        const val ACTION_UPDATE = "com.banglaepub.converter.OCR_UPDATE"
        const val ACTION_STOP = "com.banglaepub.converter.OCR_STOP"

        const val EXTRA_TITLE = "title"
        const val EXTRA_MODE = "mode"
        const val EXTRA_CURRENT = "current"
        const val EXTRA_TOTAL = "total"
        const val EXTRA_ETA = "eta"

        @Volatile
        var isRunning: Boolean = false
            private set

        fun start(context: Context, title: String, mode: String) {
            val intent = Intent(context, OcrForegroundService::class.java).apply {
                action = ACTION_START
                putExtra(EXTRA_TITLE, title)
                putExtra(EXTRA_MODE, mode)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
        }

        fun update(context: Context, current: Int, total: Int, eta: String) {
            if (!isRunning) return
            val intent = Intent(context, OcrForegroundService::class.java).apply {
                action = ACTION_UPDATE
                putExtra(EXTRA_CURRENT, current)
                putExtra(EXTRA_TOTAL, total)
                putExtra(EXTRA_ETA, eta)
            }
            context.startService(intent)
        }

        fun stop(context: Context) {
            if (!isRunning) return
            val intent = Intent(context, OcrForegroundService::class.java).apply {
                action = ACTION_STOP
            }
            context.startService(intent)
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        ensureNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START -> {
                currentTitle = intent.getStringExtra(EXTRA_TITLE)?.ifBlank { null }
                    ?: "Bangla EPUB Converter"
                currentMode = intent.getStringExtra(EXTRA_MODE)?.ifBlank { null }
                    ?: "OCR"
                isRunning = true
                acquireWakeLock()
                val notification = buildNotification(
                    contentText = "$currentMode running in background...",
                    current = 0,
                    total = 0
                )
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                    startForeground(
                        NOTIFICATION_ID,
                        notification,
                        ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
                    )
                } else {
                    startForeground(NOTIFICATION_ID, notification)
                }
            }

            ACTION_UPDATE -> {
                val current = intent.getIntExtra(EXTRA_CURRENT, 0).coerceAtLeast(0)
                val total = intent.getIntExtra(EXTRA_TOTAL, 0).coerceAtLeast(0)
                val eta = intent.getStringExtra(EXTRA_ETA).orEmpty().trim()
                val text = buildString {
                    append(currentMode)
                    if (total > 0) {
                        append(" ")
                        append(current)
                        append("/")
                        append(total)
                    } else {
                        append(" active")
                    }
                    if (eta.isNotEmpty()) {
                        append(" · ")
                        append(eta)
                    }
                }
                val mgr = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
                mgr.notify(NOTIFICATION_ID, buildNotification(text, current, total))
            }

            ACTION_STOP -> {
                stopAndRelease()
            }
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        releaseWakeLock()
        isRunning = false
        super.onDestroy()
    }

    private fun stopAndRelease() {
        isRunning = false
        releaseWakeLock()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            stopForeground(STOP_FOREGROUND_REMOVE)
        } else {
            @Suppress("DEPRECATION")
            stopForeground(true)
        }
        stopSelf()
    }

    private fun acquireWakeLock() {
        if (wakeLock?.isHeld == true) return
        val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
        wakeLock = pm.newWakeLock(
            PowerManager.PARTIAL_WAKE_LOCK,
            "BanglaEpubConverter::OcrWakeLock"
        ).apply {
            setReferenceCounted(false)
            acquire(6 * 60 * 60 * 1000L)
        }
    }

    private fun releaseWakeLock() {
        try {
            if (wakeLock?.isHeld == true) {
                wakeLock?.release()
            }
        } catch (_: Exception) {
        }
        wakeLock = null
    }

    private fun ensureNotificationChannel() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val channel = NotificationChannel(
            CHANNEL_ID,
            "Background OCR & EPUB Conversion",
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = "Keeps OCR running smoothly when switching apps or locking the screen."
            setShowBadge(false)
        }
        val mgr = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        mgr.createNotificationChannel(channel)
    }

    private fun buildNotification(
        contentText: String,
        current: Int,
        total: Int
    ): Notification {
        val openIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val openPending = PendingIntent.getActivity(
            this,
            0,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val stopIntent = Intent(this, OcrForegroundService::class.java).apply {
            action = ACTION_STOP
        }
        val stopPending = PendingIntent.getService(
            this,
            1,
            stopIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val builder = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle(currentTitle)
            .setContentText(contentText)
            .setContentIntent(openPending)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setCategory(NotificationCompat.CATEGORY_PROGRESS)
            .addAction(0, "Stop", stopPending)

        if (total > 0) {
            builder.setProgress(total, current.coerceAtMost(total), false)
        } else {
            builder.setProgress(0, 0, true)
        }
        return builder.build()
    }
}
