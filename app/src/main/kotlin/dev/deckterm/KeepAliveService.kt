package dev.deckterm

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.IBinder

/** Foreground service: keeps the app process (and so the shells) alive while sessions run. */
class KeepAliveService : Service() {

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_EXIT) {
            Sessions.map.values.forEach { it.kill() }
            stopForeground(true)
            stopSelf()
            return START_NOT_STICKY
        }

        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL, "Running sessions", NotificationManager.IMPORTANCE_LOW),
        )
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE,
        )
        val exit = PendingIntent.getService(
            this, 1, Intent(this, KeepAliveService::class.java).setAction(ACTION_EXIT), PendingIntent.FLAG_IMMUTABLE,
        )
        val n = Notification.Builder(this, CHANNEL)
            .setContentTitle("DeckTerm")
            .setContentText("${Sessions.map.size} session(s) running")
            .setSmallIcon(android.R.drawable.ic_menu_manage)
            .setContentIntent(open)
            .setOngoing(true)
            .addAction(0, "Exit all", exit)
            .build()
        startForeground(NOTIF_ID, n)
        return START_NOT_STICKY
    }

    companion object {
        const val ACTION_EXIT = "dev.deckterm.EXIT"
        private const val CHANNEL = "sessions"
        private const val NOTIF_ID = 1

        fun refresh(ctx: Context) {
            if (Sessions.map.isEmpty()) {
                ctx.stopService(Intent(ctx, KeepAliveService::class.java))
            } else {
                ctx.startForegroundService(Intent(ctx, KeepAliveService::class.java))
            }
        }
    }
}
