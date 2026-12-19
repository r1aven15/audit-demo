package com.example.auditclient

import android.Manifest
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.util.Log
import android.widget.Button
import android.widget.EditText
import android.widget.ImageView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import com.google.zxing.BarcodeFormat
import com.google.zxing.qrcode.QRCodeWriter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.net.HttpURLConnection
import java.net.URL

class MainActivity : AppCompatActivity() {

    private lateinit var tvServerState: TextView
    private lateinit var tvUrl: TextView
    private lateinit var tvAlt: TextView
    private lateinit var tvCheck: TextView
    private lateinit var tvPermissions: TextView
    private lateinit var ivQr: ImageView
    private lateinit var etUrl: EditText
    private lateinit var etToken: EditText

    private var lastQrText: String? = null

    private val notificationPermission =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            if (!granted) {
                Toast.makeText(
                    this,
                    "Без разрешения на уведомления статус аудита не будет виден",
                    Toast.LENGTH_LONG
                ).show()
            }
            refresh()
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        tvServerState = findViewById(R.id.tvServerState)
        tvUrl = findViewById(R.id.tvUrl)
        tvAlt = findViewById(R.id.tvAlt)
        tvCheck = findViewById(R.id.tvCheck)
        tvPermissions = findViewById(R.id.tvPermissions)
        ivQr = findViewById(R.id.ivQr)
        etUrl = findViewById(R.id.etUrl)
        etToken = findViewById(R.id.etToken)

        etUrl.setText(Config.serverUrl(this))
        etToken.setText(Config.token(this))

        findViewById<Button>(R.id.btnCheck).setOnClickListener { runSelfTest() }
        findViewById<Button>(R.id.btnTestVibrate).setOnClickListener { testVibration() }
        findViewById<Button>(R.id.btnNotifications).setOnClickListener {
            requestNotificationPermission()
        }
        findViewById<Button>(R.id.btnNotifAccess).setOnClickListener { openNotificationAccess() }
        findViewById<Button>(R.id.btnUsageAccess).setOnClickListener { openUsageAccess() }
        findViewById<Button>(R.id.btnAppSettings).setOnClickListener {
            startFirstAvailable(listOf(appDetailsIntent()))
        }
        findViewById<Button>(R.id.btnStart).setOnClickListener { startAudit() }
        findViewById<Button>(R.id.btnStop).setOnClickListener { stopAudit() }
        findViewById<Button>(R.id.btnSave).setOnClickListener { saveSettings() }
    }

    override fun onResume() {
        super.onResume()
        refresh()
    }

    private fun startAudit() {
        ContextCompat.startForegroundService(this, Intent(this, SyncService::class.java))
        Toast.makeText(this, "Аудит запущен", Toast.LENGTH_SHORT).show()
        lifecycleScope.launch {
            delay(700)
            refresh()
        }
    }

    private fun stopAudit() {
        stopService(Intent(this, SyncService::class.java))
        lastQrText = null
        lifecycleScope.launch {
            delay(300)
            refresh()
        }
    }

    private fun refresh() {
        val url = currentUrl()
        if (url == null) {
            tvServerState.text = if (SyncService.isRunning) {
                "Сервер запускается…"
            } else {
                "Сервер выключен. Нажмите «Запустить аудит»."
            }
            tvUrl.text = "—"
            tvAlt.text = ""
            ivQr.setImageDrawable(null)
            lastQrText = null
        } else {
            tvServerState.text = "Откройте этот адрес на втором телефоне (та же Wi-Fi):"
            tvUrl.text = url
            val others = NetworkUtils.ipv4Addresses().drop(1)
            tvAlt.text = if (others.isEmpty()) {
                "Либо отсканируйте QR камерой второго телефона."
            } else {
                "Если не открывается, попробуйте: " + others.joinToString(", ") { "http://$it:${SyncService.localPort}/" }
            }
            renderQr(url)
        }

        val notifications = if (needsNotificationPermission()) "нет" else "есть"
        val listener = if (Collector.hasNotificationAccess(this)) "есть" else "нет"
        val usage = if (Collector.hasUsageAccess(this)) "есть" else "нет"
        tvPermissions.text = "Уведомления: $notifications · Доступ к уведомлениям: $listener · Статистика: $usage"
    }

    private fun currentUrl(): String? {
        if (!SyncService.isRunning || SyncService.localPort == 0) return null
        val ip = NetworkUtils.ipv4Addresses().firstOrNull() ?: return null
        return "http://$ip:${SyncService.localPort}/?t=${Config.token(this)}"
    }

    private fun renderQr(text: String) {
        if (text == lastQrText) return
        lastQrText = text
        val size = 512
        val bitmap = runCatching {
            val matrix = QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, size, size)
            val pixels = IntArray(size * size)
            for (y in 0 until size) {
                val row = y * size
                for (x in 0 until size) {
                    pixels[row + x] = if (matrix[x, y]) Color.BLACK else Color.WHITE
                }
            }
            Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888).apply {
                setPixels(pixels, 0, size, 0, 0, size, size)
            }
        }.getOrNull()
        ivQr.setImageBitmap(bitmap)
    }

    private fun runSelfTest() {
        val port = SyncService.localPort
        if (!SyncService.isRunning || port == 0) {
            tvCheck.text = "Сначала нажмите «Запустить аудит»"
            return
        }
        val token = Config.token(this)
        lifecycleScope.launch {
            tvCheck.text = "Проверяю…"
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val connection = URL("http://127.0.0.1:$port/health")
                        .openConnection() as HttpURLConnection
                    connection.connectTimeout = 3000
                    connection.readTimeout = 3000
                    connection.setRequestProperty("x-token", token)
                    val code = connection.responseCode
                    val stream = if (code in 200..299) connection.inputStream else connection.errorStream
                    val body = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
                    code to body
                }
            }
            result.onSuccess { (code, body) ->
                tvCheck.text = if (code == 200) {
                    "Сервер отвечает (HTTP 200). Всё работает: $body"
                } else {
                    "Сервер ответил кодом $code: $body"
                }
            }.onFailure {
                tvCheck.text = "Ошибка проверки: ${it.message}"
            }
        }
    }

    private fun saveSettings() {
        val url = etUrl.text.toString().trim().trimEnd('/')
        val token = etToken.text.toString().trim()

        if (url.isNotEmpty() && !url.startsWith("http://") && !url.startsWith("https://")) {
            Toast.makeText(this, "Адрес должен начинаться с http:// или https://", Toast.LENGTH_LONG)
                .show()
            return
        }
        if (token.isEmpty()) {
            Toast.makeText(this, "Токен не может быть пустым", Toast.LENGTH_LONG).show()
            return
        }

        Config.save(this, url, token)
        etUrl.setText(url)

        if (SyncService.isRunning) {
            stopService(Intent(this, SyncService::class.java))
            ContextCompat.startForegroundService(this, Intent(this, SyncService::class.java))
            lastQrText = null
        }
        Toast.makeText(this, "Сохранено", Toast.LENGTH_SHORT).show()
        lifecycleScope.launch {
            delay(700)
            refresh()
        }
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

    private fun testVibration() {
        val error = VibrationHelper.buzz(this)
        tvCheck.text = if (error == null) {
            "Вибрация сработала. Если её не чувствуете — проверьте беззвучный режим и «Вибрация при звонке»."
        } else {
            "Вибрация не сработала: $error"
        }
    }

    private fun openNotificationAccess() {
        val component = ComponentName(this, NotifListener::class.java)
        val candidates = mutableListOf<Intent>()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            candidates.add(
                Intent(Settings.ACTION_NOTIFICATION_LISTENER_DETAIL_SETTINGS)
                    .putExtra(
                        Settings.EXTRA_NOTIFICATION_LISTENER_COMPONENT_NAME,
                        component.flattenToString()
                    )
            )
        }
        candidates.add(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
        candidates.add(appDetailsIntent())
        startFirstAvailable(candidates)
    }

    private fun openUsageAccess() {
        startFirstAvailable(
            listOf(
                Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS),
                appDetailsIntent()
            )
        )
    }

    private fun appDetailsIntent(): Intent =
        Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName"))

    private fun startFirstAvailable(intents: List<Intent>) {
        for (intent in intents) {
            try {
                startActivity(intent)
                return
            } catch (e: Exception) {
                Log.w("AuditClient", "cannot open $intent", e)
            }
        }
        Toast.makeText(this, "Не удалось открыть настройки — откройте вручную", Toast.LENGTH_LONG)
            .show()
    }
}
