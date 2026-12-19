package com.example.auditclient

import android.content.Context
import android.os.Build
import android.os.VibrationAttributes
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.util.Log

/**
 * Вибрация с понятным результатом: null — сработало, строка — причина отказа.
 * Используется и сервисом (команда с пульта), и кнопкой проверки в приложении.
 */
object VibrationHelper {

    private const val TAG = "AuditClient"
    private val PATTERN = longArrayOf(0, 400, 200, 400, 200, 400)

    fun buzz(context: Context): String? {
        val vibrator = obtain(context)
            ?: return "вибромотор недоступен"
        if (!vibrator.hasVibrator()) return "в телефоне нет вибромотора"

        return try {
            val effect = VibrationEffect.createWaveform(PATTERN, -1)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                vibrator.vibrate(
                    effect,
                    VibrationAttributes.createForUsage(VibrationAttributes.USAGE_ALARM)
                )
            } else {
                @Suppress("DEPRECATION")
                vibrator.vibrate(effect)
            }
            Log.i(TAG, "vibration started")
            null
        } catch (e: Exception) {
            Log.e(TAG, "vibration failed", e)
            e.message ?: "система запретила вибрацию"
        }
    }

    @Suppress("DEPRECATION")
    private fun obtain(context: Context): Vibrator? =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            (context.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as? VibratorManager)
                ?.defaultVibrator
        } else {
            context.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
        }
}
