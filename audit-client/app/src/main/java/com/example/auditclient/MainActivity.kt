package com.example.auditclient

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.widget.Button
import android.widget.EditText
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat

class MainActivity : AppCompatActivity() {

    private lateinit var statusText: TextView
    private lateinit var serverInfo: TextView
    private lateinit var etUrl: EditText
    private lateinit var etToken: EditText

    private val notificationPermission =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            if (!granted) {
                Toast.makeText(
                    this,
                    "Без разрешения на уведомления постоянный статус аудита не будет виден",
                    Toast.LENGTH_LONG
                ).show()
            }
            refreshStatus()
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        statusText = findViewById(R.id.statusText)
        serverInfo = findViewById(R.id.serverInfo)
        etUrl = findViewById(R.id.etUrl)
        etToken = findViewById(R.id.etToken)

        etUrl.setText(Config.serverUrl(this))
        etToken.setText(Config.token(this))

        findViewById<Button>(R.id.btnSave).setOnClickListener { saveConfig() }

        findViewById<Button>(R.id.btnNotifications).setOnClickListener {
            requestNotificationPermission()
        }
        findViewById<Button>(R.id.btnNotifAccess).setOnClickListener {
            openSettings(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)
        }
        findViewById<Button>(R.id.btnUsageAccess).setOnClickListener {
            openSettings(Settings.ACTION_USAGE_ACCESS_SETTINGS)
        }
        findViewById<Button>(R.id.btnStart).setOnClickListener {
            if (needsNotificationPermission()) {
                requestNotificationPermission()
            } else {
                startAudit()
            }
        }
        findViewById<Button>(R.id.btnStop).setOnClickListener {
            stopService(Intent(this, SyncService::class.java))
            refreshStatus()
        }
    }

    override fun onResume() {
        super.onResume()
        refreshStatus()
    }

    private fun needsNotificationPermission(): Boolean =
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED

    private fun requestNotificationPermission() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            Toast.makeText(this, "На этой версии Android разрешение не требуется", Toast.LENGTH_SHORT)
                .show()
        }
    }

    private fun saveConfig() {
        val url = etUrl.text.toString().trim().trimEnd('/')
        val token = etToken.text.toString().trim()
        if (!url.startsWith("http://") && !url.startsWith("https://")) {
            Toast.makeText(this, "URL должен начинаться с http:// или https://", Toast.LENGTH_LONG)
                .show()
            return
        }
        if (token.isEmpty()) {
            Toast.makeText(this, "Введите токен", Toast.LENGTH_LONG).show()
            return
        }
        Config.save(this, url, token)
        etUrl.setText(url)
        Toast.makeText(this, "Сохранено, применится к следующей отправке", Toast.LENGTH_LONG).show()
        refreshStatus()
    }

    private fun startAudit() {
        ContextCompat.startForegroundService(this, Intent(this, SyncService::class.java))
        Toast.makeText(this, "Аудит запущен", Toast.LENGTH_SHORT).show()
        refreshStatus()
    }

    private fun openSettings(action: String) {
        try {
            startActivity(Intent(action))
        } catch (e: Exception) {
            Toast.makeText(this, "Не удалось открыть настройки: ${e.message}", Toast.LENGTH_LONG)
                .show()
        }
    }

    private fun refreshStatus() {
        serverInfo.text = "Сервер: ${Config.serverUrl(this)}"
        val notifications = if (needsNotificationPermission()) "нет" else "есть"
        val listener = if (Collector.hasNotificationAccess(this)) "есть" else "нет"
        val usage = if (Collector.hasUsageAccess(this)) "есть" else "нет"
        statusText.text = buildString {
            appendLine("Разрешение на уведомления: $notifications")
            appendLine("Доступ к уведомлениям: $listener")
            appendLine("Статистика использования: $usage")
            append("Сервис: ")
            append(if (SyncService.isRunning) "запущен" else "остановлен")
        }
    }
}
