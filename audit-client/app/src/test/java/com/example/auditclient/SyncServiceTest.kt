package com.example.auditclient

import android.content.Intent
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.android.controller.ServiceController
import org.robolectric.annotation.Config
import java.net.HttpURLConnection
import java.net.URL

/**
 * Поднимает настоящий SyncService (Android-фреймворк через Robolectric),
 * стучится в его встроенный HTTP-сервер по TCP и проверяет реальный отчёт.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SyncServiceTest {

    private var controller: ServiceController<SyncService>? = null

    @After
    fun tearDown() {
        controller?.destroy()
    }

    @Test
    fun serviceServesReportOverHttp() {
        controller = Robolectric.buildService(SyncService::class.java, Intent())
        controller!!.create()
        controller!!.startCommand(0, 1)

        val port = SyncService.localPort
        assertTrue("local server must start, port=$port", port in 8080..8089)
        assertTrue(SyncService.isRunning)

        val health = get("http://127.0.0.1:$port/health", null)
        assertEquals(200, health.first)
        assertTrue(health.second.contains("\"ok\":true"))

        val unauthorized = get("http://127.0.0.1:$port/report", null)
        assertEquals(401, unauthorized.first)

        val report = get("http://127.0.0.1:$port/report", SyncService.TOKEN)
        assertEquals(200, report.first)
        for (key in listOf("\"device\":", "\"android\":", "\"battery\":", "\"apps\":", "\"admins\":", "\"notifAccess\":", "\"usageAccess\":", "\"ts\":")) {
            assertTrue("report must contain $key, got: ${report.second.take(400)}", report.second.contains(key))
        }

        val page = get("http://127.0.0.1:$port/", null)
        assertEquals(200, page.first)
        assertTrue(page.second.contains("Пульт аудита"))
    }

    private fun get(url: String, token: String?): Pair<Int, String> {
        val connection = URL(url).openConnection() as HttpURLConnection
        connection.connectTimeout = 3000
        connection.readTimeout = 5000
        if (token != null) connection.setRequestProperty("x-token", token)
        val code = connection.responseCode
        val stream = if (code in 200..299) connection.inputStream else connection.errorStream
        return code to stream?.bufferedReader()?.use { it.readText() }.orEmpty()
    }
}
