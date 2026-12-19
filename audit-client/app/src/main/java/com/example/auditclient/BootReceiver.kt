package com.example.auditclient

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.core.content.ContextCompat

/**
 * Возобновляет аудит после перезагрузки телефона.
 * На Android 12+ запуск foreground-сервиса из BOOT_COMPLETED разрешён как исключение.
 */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == Intent.ACTION_BOOT_COMPLETED) {
            ContextCompat.startForegroundService(
                context,
                Intent(context, SyncService::class.java)
            )
        }
    }
}
