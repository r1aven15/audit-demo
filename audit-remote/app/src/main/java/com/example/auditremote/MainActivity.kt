package com.example.auditremote

import android.content.SharedPreferences
import android.os.Bundle
import android.util.Log
import android.widget.Button
import android.widget.EditText
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.TimeUnit

class MainActivity : AppCompatActivity() {

    companion object {
        private const val TAG = "AuditRemote"
        private const val PREFS = "audit_remote"
        private const val KEY_URL = "server_url"
        private const val KEY_TOKEN = "token"
        private const val DEFAULT_URL = "http://192.168.1.100:8080"
        private const val DEFAULT_TOKEN = "test-token-123"
        private const val REFRESH_INTERVAL_MS = 15_000L
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
    }

    private lateinit var etUrl: EditText
    private lateinit var etToken: EditText
    private lateinit var tvStatus: TextView
    private lateinit var tvReport: TextView
    private lateinit var prefs: SharedPreferences

    private val http = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .build()

    @Volatile
    private var connected = false

    @Volatile
    private var fetching = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        etUrl = findViewById(R.id.etUrl)
        etToken = findViewById(R.id.etToken)
        tvStatus = findViewById(R.id.tvStatus)
        tvReport = findViewById(R.id.tvReport)
        prefs = openPrefs()

        etUrl.setText(prefs.getString(KEY_URL, DEFAULT_URL))
        etToken.setText(prefs.getString(KEY_TOKEN, DEFAULT_TOKEN))
        setControlsEnabled(false)

        findViewById<Button>(R.id.btnConnect).setOnClickListener { connect() }
        findViewById<Button>(R.id.btnRefresh).setOnClickListener { requestReport() }
        findViewById<Button>(R.id.btnVibrate).setOnClickListener { sendCommand("vibrate") }
        findViewById<Button>(R.id.btnPing).setOnClickListener { sendCommand("ping") }

        lifecycleScope.launch {
            while (isActive) {
                if (connected) fetchReport()
                delay(REFRESH_INTERVAL_MS)
            }
        }
    }

    private fun openPrefs(): SharedPreferences = try {
        val masterKey = MasterKey.Builder(this)
            .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
            .build()
        EncryptedSharedPreferences.create(
            this,
            PREFS,
            masterKey,
            EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
            EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
        )
    } catch (e: Exception) {
        Log.e(TAG, "EncryptedSharedPreferences unavailable, using plain prefs", e)
        getSharedPreferences("${PREFS}_plain", MODE_PRIVATE)
    }

    private fun connect() {
        val url = etUrl.text.toString().trim().trimEnd('/')
        val token = etToken.text.toString().trim()

        if (!url.startsWith("http://") && !url.startsWith("https://")) {
            tvStatus.text = "URL должен начинаться с http:// или https://"
            return
        }
        if (token.isEmpty()) {
            tvStatus.text = "Введите токен"
            return
        }

        prefs.edit().putString(KEY_URL, url).putString(KEY_TOKEN, token).apply()
        etUrl.setText(url)
        connected = true
        setControlsEnabled(true)
        tvStatus.text = "Подключено: $url"
        requestReport()
    }

    private fun requestReport() {
        if (!connected) {
            tvStatus.text = "Сначала нажмите «Подключиться»"
            return
        }
        lifecycleScope.launch { fetchReport() }
    }

    private suspend fun fetchReport() {
        if (fetching) return
        fetching = true
        try {
            val url = prefs.getString(KEY_URL, DEFAULT_URL).orEmpty()
            val token = prefs.getString(KEY_TOKEN, DEFAULT_TOKEN).orEmpty()

            val payload = withContext(Dispatchers.IO) {
                val request = Request.Builder()
                    .url("$url/report")
                    .header("x-token", token)
                    .get()
                    .build()
                http.newCall(request).execute().use { response ->
                    val body = response.body?.string().orEmpty()
                    if (!response.isSuccessful) {
                        throw IOException("HTTP ${response.code}: ${body.take(200)}")
                    }
                    JSONObject(body)
                }
            }
            render(payload)
        } catch (e: Exception) {
            Log.e(TAG, "report fetch failed", e)
            tvStatus.text = "Ошибка: ${e.message}"
        } finally {
            fetching = false
        }
    }

    private fun render(payload: JSONObject) {
        val report = payload.optJSONObject("report")
        val lastSeen = payload.optLong("lastSeen", 0L)

        if (report == null) {
            tvReport.text = "Клиент ещё не выходил на связь"
            tvStatus.text = "Сервер отвечает, отчёта пока нет"
            return
        }

        tvStatus.text = "Отчёт обновлён: ${formatTime(lastSeen)}"
        tvReport.text = buildReport(report, lastSeen)
    }

    private fun buildReport(report: JSONObject, lastSeen: Long): String = buildString {
        appendLine("Устройство: ${report.optString("device", "—")}")
        appendLine("Android: ${report.optString("android", "—")}")
        val battery = report.optInt("battery", -1)
        appendLine("Батарея: ${if (battery in 0..100) "$battery%" else "—"}")
        appendLine("Отчёт собран: ${formatTime(report.optLong("ts", 0L))}")
        appendLine("Последний контакт: ${formatTime(lastSeen)}")
        appendLine()

        val apps = report.optJSONArray("apps") ?: JSONArray()
        appendLine("Приложений с опасными разрешениями: ${apps.length()}")
        for (index in 0 until apps.length()) {
            val app = apps.optJSONObject(index) ?: continue
            val perms = app.optJSONArray("perms")
            val permText = if (perms == null || perms.length() == 0) {
                "—"
            } else {
                (0 until perms.length()).joinToString(", ") { perms.optString(it) }
            }
            appendLine("• ${app.optString("name", "?")} (${app.optString("pkg", "?")})")
            appendLine("    $permText")
        }
        appendLine()

        val admins = report.optJSONArray("admins") ?: JSONArray()
        if (admins.length() == 0) {
            appendLine("Администраторы устройства: нет")
        } else {
            appendLine("Администраторы устройства:")
            for (index in 0 until admins.length()) {
                appendLine("• ${admins.optString(index)}")
            }
        }
        appendLine()

        appendLine("Доступ к уведомлениям: ${if (report.optBoolean("notifAccess")) "ДА" else "нет"}")
        val accessibility = report.optString("accessibility", "")
        appendLine("Службы доступности: ${accessibility.ifBlank { "нет" }}")
        appendLine("Статистика использования: ${if (report.optBoolean("usageAccess")) "ДА" else "нет"}")
        appendLine()

        val notifications = report.optJSONArray("notifications") ?: JSONArray()
        appendLine("Последние уведомления (${notifications.length()}):")
        if (notifications.length() == 0) {
            appendLine("—")
        } else {
            for (index in 0 until notifications.length()) {
                appendLine("• ${notifications.optString(index)}")
            }
        }
    }

    private fun sendCommand(command: String) {
        if (!connected) {
            tvStatus.text = "Сначала нажмите «Подключиться»"
            return
        }
        lifecycleScope.launch {
            try {
                val pending = withContext(Dispatchers.IO) {
                    val url = prefs.getString(KEY_URL, DEFAULT_URL).orEmpty()
                    val token = prefs.getString(KEY_TOKEN, DEFAULT_TOKEN).orEmpty()
                    val body = JSONObject()
                        .put("command", command)
                        .toString()
                        .toRequestBody(JSON_MEDIA_TYPE)
                    val request = Request.Builder()
                        .url("$url/command")
                        .header("x-token", token)
                        .post(body)
                        .build()
                    http.newCall(request).execute().use { response ->
                        val text = response.body?.string().orEmpty()
                        if (!response.isSuccessful) {
                            throw IOException("HTTP ${response.code}: ${text.take(200)}")
                        }
                        JSONObject(text).optInt("pending", 0)
                    }
                }
                tvStatus.text = "Команда «$command» в очереди, ожидает: $pending"
            } catch (e: Exception) {
                Log.e(TAG, "command failed", e)
                tvStatus.text = "Ошибка: ${e.message}"
            }
        }
    }

    private fun setControlsEnabled(enabled: Boolean) {
        findViewById<Button>(R.id.btnRefresh).isEnabled = enabled
        findViewById<Button>(R.id.btnVibrate).isEnabled = enabled
        findViewById<Button>(R.id.btnPing).isEnabled = enabled
    }

    private fun formatTime(ts: Long): String =
        if (ts <= 0L) {
            "—"
        } else {
            SimpleDateFormat("HH:mm:ss dd.MM.yyyy", Locale.getDefault()).format(Date(ts))
        }
}
