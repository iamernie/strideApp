package dev.stride.hud

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.IBinder
import android.util.Log

/**
 * Fork (ernie/stride): keeps STRIDE's process in the foreground while a workout
 * runs behind another app (the Apps panel, Moonfin and the like).
 *
 * The board state lives in MainActivity, so this holds nothing and restores
 * nothing: it is a foreground notification and no more. Started from
 * `MainActivity.onStop` when the belt is live, stopped when STRIDE comes back
 * and when the session ends. See docs/design/launcher-fgs.md §3.
 *
 * Plain `android.app.Notification.Builder`, no AndroidX: the app avoids it on
 * purpose (build.gradle.kts). targetSdk 28 means no foregroundServiceType.
 */
class KeepAliveService : Service() {

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        startForeground(NOTIFICATION_ID, notification(this))
        return START_NOT_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        started = false
        super.onDestroy()
    }

    companion object {
        private const val CHANNEL = "stride"
        private const val NOTIFICATION_ID = 1

        /** True from [start] until [stop] or the service's own end. */
        @Volatile var started = false

        /**
         * Create the notification channel. Idempotent. On Android 13 the first
         * channel an app creates is what raises the one-time notification
         * prompt, so this is called only when a workout is chosen (STRIDE in
         * front), never at boot.
         */
        fun ensureChannel(ctx: Context) {
            if (Build.VERSION.SDK_INT < 26) return
            runCatching {
                val nm = ctx.getSystemService(NotificationManager::class.java) ?: return
                if (nm.getNotificationChannel(CHANNEL) != null) return
                nm.createNotificationChannel(NotificationChannel(
                    CHANNEL, "Workout", NotificationManager.IMPORTANCE_LOW))
            }.onFailure { Log.w(MainActivity.TAG, "keepalive: no channel", it) }
        }

        fun start(ctx: Context) {
            ensureChannel(ctx)
            val i = Intent(ctx, KeepAliveService::class.java)
            runCatching {
                if (Build.VERSION.SDK_INT >= 26) ctx.startForegroundService(i)
                else ctx.startService(i)
                started = true
                Log.i(MainActivity.TAG, "keepalive: started")
            }.onFailure { Log.w(MainActivity.TAG, "keepalive: start refused", it) }
        }

        fun stop(ctx: Context) {
            runCatching { ctx.stopService(Intent(ctx, KeepAliveService::class.java)) }
            if (started) Log.i(MainActivity.TAG, "keepalive: stopped")
            started = false
        }

        @Suppress("DEPRECATION")
        private fun notification(ctx: Context): Notification {
            val open = Intent(ctx, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            val tap = PendingIntent.getActivity(ctx, 0, open, PendingIntent.FLAG_IMMUTABLE)
            val b = if (Build.VERSION.SDK_INT >= 26) Notification.Builder(ctx, CHANNEL)
                    else Notification.Builder(ctx)
            return b.setSmallIcon(R.drawable.ic_launcher_foreground)
                .setContentTitle("Workout running")
                .setContentText("Tap to return")
                .setContentIntent(tap)
                .setOngoing(true)
                .build()
        }
    }
}
