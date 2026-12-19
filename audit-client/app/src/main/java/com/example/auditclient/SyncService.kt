package com.example.auditclient

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.IBinder
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/**
 * Foreground-сервис: поднимает встроенный HTTP-сервер (второй телефон открывает
 * страницу пульта по Wi-Fi) и, если задан внешний сервер, раз в 30 секунд шлёт ему отчёт.
 * Постоянное уведомление «Аудит безопасности активен» видно всё время.
 */
class SyncService : Service() {

    companion object {
        private const val TAG = "AuditClient"

        // Необязательный внешний сервер (Node.js из audit-server).
        // Пустая строка = приложение работает само, без ПК.
        const val SERVER_URL = ""
        const val TOKEN = "test-token-123"

        private const val CHANNEL_ID = "audit_status"
        private const val NOTIFICATION_ID = 1001
        private const val SYNC_INTERVAL_MS = 30_000L
        private const val ACTION_STOP = "com.example.auditclient.action.STOP"
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()

        @Volatile
        var isRunning: Boolean = false
            private set

        @Volatile
        var localPort: Int = 0
            private set
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var worker: Job? = null
    private var localServer: LocalServer? = null
    private val http = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .build()

    override fun onCreate() {
        super.onCreate()
        createChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopSelf()
            return START_NOT_STICKY
        }

        startInForeground()
        isRunning = true
        startLocalServer()

        if (worker?.isActive != true) {
            worker = scope.launch { runLoop() }
        }
        return START_STICKY
    }

    override fun onDestroy() {
        isRunning = false
        localPort = 0
        runCatching { localServer?.close() }
        localServer = null
        scope.cancel()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private suspend fun runLoop() {
        var lastSync = 0L
        while (currentCoroutineContext().isActive) {
            val external = Config.serverUrl(this)
            val now = System.currentTimeMillis()
            if (external.isNotBlank() && now - lastSync >= SYNC_INTERVAL_MS) {
                lastSync = now
                runCatching { syncOnce(external) }
                    .onFailure { Log.e(TAG, "sync failed", it) }
            }
            delay(1000)
        }
    }

    private fun startLocalServer() {
        if (localServer != null) return

        val page = runCatching {
            assets.open("remote.html").bufferedReader(Charsets.UTF_8).use { it.readText() }
        }.getOrElse {
            Log.e(TAG, "remote.html missing in assets", it)
            "<!DOCTYPE html><meta charset=\"utf-8\"><h1>remote.html отсутствует в APK</h1>"
        }

        for (candidate in 8080..8089) {
            val server = LocalServer(
                requestedPort = candidate,
                token = Config.token(this),
                pageHtml = page,
                reportJson = { Collector.collect(this).toString() },
                onCommand = { handleCommand(it) },
                logger = { Log.i(TAG, "http: $it") }
            )
            try {
                server.start()
                localServer = server
                localPort = server.port
                Log.i(TAG, "local server started on port $localPort")
                return
            } catch (e: Exception) {
                Log.w(TAG, "port $candidate unavailable: ${e.message}")
                runCatching { server.close() }
            }
        }
        Log.e(TAG, "no free port in 8080..8089")
    }

    private fun syncOnce(serverUrl: String) {
        val report = Collector.collect(this)
        val request = Request.Builder()
            .url("${serverUrl.trimEnd('/')}/sync")
            .header("x-token", Config.token(this))
            .post(report.toString().toRequestBody(JSON_MEDIA_TYPE))
            .build()

        http.newCall(request).execute().use { response ->
            val body = response.body?.string().orEmpty()
            if (!response.isSuccessful) {
                Log.e(TAG, "sync HTTP ${response.code}: ${body.take(200)}")
                return
            }
            val commands = JSONObject(body).optJSONArray("commands") ?: JSONArray()
            for (index in 0 until commands.length()) {
                handleCommand(commands.optString(index))
            }
        }
    }

    private fun startInForeground() {
        ServiceCompat.startForeground(
            this,
            NOTIFICATION_ID,
            buildNotification(),
            ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
        )
    }

    private fun createChannel() {
        val manager = getSystemService(NotificationManager::class.java)
        val channel = NotificationChannel(
            CHANNEL_ID,
            "Аудит безопасности",
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = "Постоянный индикатор работы аудита"
            setShowBadge(false)
        }
        manager.createNotificationChannel(channel)
    }

    private fun buildNotification(status: String? = null): Notification {
        val openApp = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val stop = PendingIntent.getService(
            this,
            1,
            Intent(this, SyncService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_notify_sync)
            .setContentTitle("Аудит безопасности активен")
            .setContentText(status ?: "Адрес для второго телефона — в приложении")
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(openApp)
            .addAction(0, "Остановить", stop)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .build()
    }

    private fun handleCommand(command: String): String? {
        val error = when (command) {
            "vibrate" -> VibrationHelper.buzz(this)
            "ping" -> null
            else -> "unknown command"
        }
        Log.i(TAG, "command $command -> ${error ?: "ok"}")
        notifyStatus(
            "С пульта: $command — " + (error?.let { "ошибка: $it" } ?: "выполнено")
        )
        return error
    }

    private fun notifyStatus(text: String) {
        runCatching {
            getSystemService(NotificationManager::class.java)
                .notify(NOTIFICATION_ID, buildNotification(text))
        }
    }
}
