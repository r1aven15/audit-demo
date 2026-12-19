package com.example.auditclient

import android.content.Context
import android.content.SharedPreferences
import android.util.Log
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey

/**
 * Настройки подключения. Значения по умолчанию — константы из SyncService,
 * их можно переопределить прямо в приложении, без пересборки APK.
 */
object Config {

    private const val TAG = "AuditClient"
    private const val PREFS = "audit_client"
    private const val KEY_URL = "server_url"
    private const val KEY_TOKEN = "token"

    @Volatile
    private var cached: SharedPreferences? = null

    fun prefs(context: Context): SharedPreferences {
        cached?.let { return it }
        synchronized(this) {
            cached?.let { return it }
            val created = open(context.applicationContext)
            cached = created
            return created
        }
    }

    private fun open(context: Context): SharedPreferences = try {
        val masterKey = MasterKey.Builder(context)
            .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
            .build()
        EncryptedSharedPreferences.create(
            context,
            PREFS,
            masterKey,
            EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
            EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
        )
    } catch (e: Exception) {
        Log.e(TAG, "EncryptedSharedPreferences unavailable, using plain prefs", e)
        context.getSharedPreferences("${PREFS}_plain", Context.MODE_PRIVATE)
    }

    fun serverUrl(context: Context): String =
        prefs(context).getString(KEY_URL, SyncService.SERVER_URL).orEmpty()
            .ifBlank { SyncService.SERVER_URL }

    fun token(context: Context): String =
        prefs(context).getString(KEY_TOKEN, SyncService.TOKEN).orEmpty()
            .ifBlank { SyncService.TOKEN }

    fun save(context: Context, url: String, token: String) {
        prefs(context).edit()
            .putString(KEY_URL, url)
            .putString(KEY_TOKEN, token)
            .apply()
    }
}
