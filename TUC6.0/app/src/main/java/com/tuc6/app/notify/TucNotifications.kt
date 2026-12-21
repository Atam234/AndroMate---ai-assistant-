package com.tuc6.app.notify

import android.app.Notification
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification

/**
 * Reads the notifications for "Jarvis, basahin ang notifications ko" and clears them on request.
 * Android lets this run only after the user (or Shizuku, in one tap) allows notification access.
 * Nothing is stored or sent anywhere: it is read from the phone when asked.
 */
class TucNotifications : NotificationListenerService() {
    data class Item(val app: String, val title: String, val text: String, val time: Long)

    override fun onListenerConnected() { instance = this }
    override fun onListenerDisconnected() { if (instance === this) instance = null }
    override fun onDestroy() { if (instance === this) instance = null; super.onDestroy() }

    /** The newest first: messages and alerts, not ongoing ones (music, downloads) or TUC's own. */
    fun latest(max: Int = 8): List<Item> = runCatching { activeNotifications.orEmpty() }.getOrDefault(emptyArray())
        .filter { it.packageName != packageName && !it.isOngoing && (it.notification.flags and Notification.FLAG_GROUP_SUMMARY) == 0 }
        .sortedByDescending { it.postTime }
        .mapNotNull(::item)
        .take(max)

    private fun item(n: StatusBarNotification): Item? {
        val e = n.notification.extras
        val title = e.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty()
        val text = (e.getCharSequence(Notification.EXTRA_BIG_TEXT) ?: e.getCharSequence(Notification.EXTRA_TEXT))?.toString().orEmpty()
        if (title.isBlank() && text.isBlank()) return null
        val app = runCatching { packageManager.getApplicationLabel(packageManager.getApplicationInfo(n.packageName, 0)).toString() }.getOrDefault(n.packageName)
        return Item(app, title, text.take(160), n.postTime)
    }

    fun clearAll() = cancelAllNotifications()

    companion object {
        @Volatile var instance: TucNotifications? = null
            private set
    }
}
