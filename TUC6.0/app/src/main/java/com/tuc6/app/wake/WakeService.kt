package com.tuc6.app.wake

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.IBinder
import android.util.Log
import com.tuc6.app.MainActivity
import com.tuc6.app.R
import com.tuc6.app.access.TucAccessibilityService
import com.tuc6.app.tuc

/**
 * A notification that says TUC is listening for its name, with a switch to turn it off. The
 * listening itself is done by [WakeEar]; this service marks the app as using the microphone in the
 * foreground, which some phones need to hear anything, and which lets TUC hear its name behind
 * other apps even while it is off in Accessibility.
 *
 * Started only from the app's own screen, never sticky: if Android stops it, it stays stopped
 * instead of being restarted in the background (where a microphone service is not allowed and
 * would crash the app, and with it TUC).
 */
class WakeService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        val ok = runCatching { startForeground(NOTE_ID, notification(), ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE) }
            .onFailure { Log.w("TUC-wake", "no foreground microphone service; the ear runs without it", it) }.isSuccess
        if (!ok) { stopSelf(); return }
        running = true
        tuc.jarvis.applyWake()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            tuc.settings.wakeOn = false
            TucAccessibilityService.instance?.applyWakeSettings()
            tuc.jarvis.applyWake()
            stopSelf()
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() { running = false; tuc.jarvis.applyWake(); super.onDestroy() }

    private fun notification(): Notification {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CHANNEL, "Wake word", NotificationManager.IMPORTANCE_LOW))
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val stop = PendingIntent.getService(this, 1, Intent(this, WakeService::class.java).setAction(ACTION_STOP), PendingIntent.FLAG_IMMUTABLE)
        return Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_mic)
            .setContentTitle("TUC ▸ listening for \"${tuc.settings.wakeName}\"")
            .setContentText("Say \"${tuc.settings.wakeName}\", wait for the chime, then the order")
            .setContentIntent(open)
            .addAction(Notification.Action.Builder(null, "Turn off", stop).build())
            .setOngoing(true)
            .build()
    }

    companion object {
        private const val CHANNEL = "tuc_wake"
        private const val NOTE_ID = 6
        private const val ACTION_STOP = "com.tuc6.app.wake.STOP"

        @Volatile var running = false
            private set

        /** From a visible screen only. Never throws. */
        fun start(ctx: Context) { runCatching { ctx.startForegroundService(Intent(ctx, WakeService::class.java)) } }
        fun stop(ctx: Context) { runCatching { ctx.stopService(Intent(ctx, WakeService::class.java)) } }
    }
}
