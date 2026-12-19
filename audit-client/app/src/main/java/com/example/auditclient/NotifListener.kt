package com.example.auditclient

import android.app.Notification
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.util.Log

/**
 * Держит последние 50 уведомлений в памяти процесса.
 * Служба включается пользователем вручную в системных настройках.
 */
class NotifListener : NotificationListenerService() {

    companion object {
        private const val TAG = "AuditClient"
        private const val MAX_ITEMS = 50
        private val lock = Any()
        private val buffer = ArrayDeque<String>()

        fun snapshot(): List<String> = synchronized(lock) { buffer.toList() }

        private fun remember(line: String) {
            synchronized(lock) {
                buffer.addLast(line)
                while (buffer.size > MAX_ITEMS) {
                    buffer.removeFirst()
                }
            }
        }
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        val notification = sbn?.notification ?: return
        try {
            val extras = notification.extras
            val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty()
            val text = extras.getCharSequence(Notification.EXTRA_TEXT)?.toString().orEmpty()
            remember("${sbn.packageName}: $title — $text")
        } catch (e: Exception) {
            Log.e(TAG, "onNotificationPosted failed", e)
        }
    }
}
