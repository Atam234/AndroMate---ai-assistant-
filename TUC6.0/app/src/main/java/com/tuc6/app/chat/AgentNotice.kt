package com.tuc6.app.chat

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import com.tuc6.app.R
import com.tuc6.app.tuc

/**
 * While the agent works in another app with no Accessibility overlay: a notification shows the
 * step it is on, opens the chat when tapped, and has a STOP button.
 */
object AgentNotice {
    private const val CHANNEL = "agent"
    private const val ID = 77

    fun show(ctx: Context, goal: String) = post(ctx, "JARVIS ▸ GINAGAWA", goal)
    fun step(ctx: Context, n: Int, line: String) = post(ctx, "JARVIS ▸ HAKBANG $n", line)
    fun hide(ctx: Context) { ctx.getSystemService(NotificationManager::class.java).cancel(ID) }

    private fun post(ctx: Context, title: String, text: String) {
        val nm = ctx.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CHANNEL, "Jarvis agent", NotificationManager.IMPORTANCE_LOW))
        val open = PendingIntent.getActivity(ctx, 0, Intent(ctx, ChatActivity::class.java), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val stop = PendingIntent.getBroadcast(ctx, 1, Intent(ctx, Stop::class.java), PendingIntent.FLAG_IMMUTABLE)
        val n = NotificationCompat.Builder(ctx, CHANNEL)
            .setSmallIcon(R.drawable.ic_tuc)
            .setContentTitle(title).setContentText(text).setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setOngoing(true).setOnlyAlertOnce(true).setContentIntent(open)
            .addAction(0, "■ STOP", stop)
            .build()
        runCatching { nm.notify(ID, n) } // no notification permission: the chat still shows each step
    }

    class Stop : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) { context.tuc.jarvis.stop() }
    }
}
