package com.example.auditclient

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.net.HttpURLConnection
import java.net.URL

class LocalServerTest {

    private lateinit var server: LocalServer
    private val executed = mutableListOf<String>()

    @Before
    fun setUp() {
        server = LocalServer(
            requestedPort = 0,
            token = "test-token-123",
            pageHtml = "<html><body>remote page</body></html>",
            reportJson = { """{"device":"Test Phone","battery":42,"apps":[]}""" },
            onCommand = { command ->
                executed.add(command)
                if (command == "vibrate") null else null
            }
        )
        server.start()
    }

    @After
    fun tearDown() {
        server.close()
    }

    private fun call(
        path: String,
        method: String = "GET",
        token: String? = null,
        body: String? = null
    ): Triple<Int, String, String> {
        val connection = URL("http://127.0.0.1:${server.port}$path").openConnection() as HttpURLConnection
        connection.requestMethod = method
        connection.connectTimeout = 3000
        connection.readTimeout = 3000
        if (token != null) connection.setRequestProperty("x-token", token)
        if (body != null) {
            connection.doOutput = true
            connection.setRequestProperty("Content-Type", "application/json")
            connection.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
        }
        val code = connection.responseCode
        val stream = if (code in 200..299) connection.inputStream else connection.errorStream
        val text = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
        return Triple(code, text, connection.contentType.orEmpty())
    }

    @Test
    fun healthIsPublic() {
        val (code, body, type) = call("/health")
        assertEquals(200, code)
        assertTrue(type.startsWith("application/json"))
        assertTrue(body.contains("\"ok\":true"))
        assertTrue(body.contains("\"port\":${server.port}"))
    }

    @Test
    fun reportRequiresToken() {
        val (code, body, _) = call("/report")
        assertEquals(401, code)
        assertTrue(body.contains("invalid or missing token"))
    }

    @Test
    fun reportReturnsJsonWithToken() {
        val (code, body, _) = call("/report", token = "test-token-123")
        assertEquals(200, code)
        assertTrue(body.contains("\"report\":{\"device\":\"Test Phone\""))
        assertTrue(body.contains("\"lastSeen\":"))
    }

    @Test
    fun tokenCanBePassedInQuery() {
        val (code, body, _) = call("/report?t=test-token-123")
        assertEquals(200, code)
        assertTrue(body.contains("Test Phone"))
    }

    @Test
    fun postCommandIsExecutedImmediately() {
        val (code, body, _) = call(
            "/command",
            method = "POST",
            token = "test-token-123",
            body = """{"command":"vibrate"}"""
        )
        assertEquals(200, code)
        assertTrue(body.contains("\"command\":\"vibrate\""))
        assertTrue(body.contains("\"executed\":true"))
        assertEquals(listOf("vibrate"), executed)
    }

    @Test
    fun getCommandWorksForBrowser() {
        val (code, body, _) = call("/command?command=ping&t=test-token-123")
        assertEquals(200, code)
        assertTrue(body.contains("\"executed\":true"))
        assertEquals(listOf("ping"), executed)
    }

    @Test
    fun failureIsReportedToRemote() {
        val failing = LocalServer(
            requestedPort = 0,
            token = "test-token-123",
            pageHtml = "<html></html>",
            reportJson = { "{}" },
            onCommand = { "в телефоне нет вибромотора" }
        )
        failing.start()
        try {
            val connection = URL("http://127.0.0.1:${failing.port}/command?command=vibrate&t=test-token-123")
                .openConnection() as HttpURLConnection
            connection.connectTimeout = 3000
            connection.readTimeout = 3000
            val body = connection.inputStream.bufferedReader().use { it.readText() }
            assertEquals(200, connection.responseCode)
            assertTrue(body.contains("\"executed\":false"))
            assertTrue(body.contains("нет вибромотора"))
        } finally {
            failing.close()
        }
    }

    @Test
    fun unknownCommandRejected() {
        val (code, body, _) = call(
            "/command",
            method = "POST",
            token = "test-token-123",
            body = """{"command":"format-disk"}"""
        )
        assertEquals(400, code)
        assertTrue(body.contains("unknown command"))
        assertEquals(emptyList<String>(), executed)
    }

    @Test
    fun commandRequiresToken() {
        val (code, _, _) = call("/command", method = "POST", body = """{"command":"ping"}""")
        assertEquals(401, code)
        assertEquals(emptyList<String>(), executed)
    }

    @Test
    fun pageIsServed() {
        val (code, body, type) = call("/")
        assertEquals(200, code)
        assertTrue(type.startsWith("text/html"))
        assertTrue(body.contains("remote page"))
    }

    @Test
    fun unknownPathReturns404() {
        val (code, _, _) = call("/nope")
        assertEquals(404, code)
    }

    @Test
    fun realPageFromAssetsIsServed() {
        val html = java.io.File("src/main/assets/remote.html").readText(Charsets.UTF_8)
        assertTrue("asset remote.html must not be empty", html.length > 2000)

        val realServer = LocalServer(
            requestedPort = 0,
            token = "test-token-123",
            pageHtml = html,
            reportJson = { """{"device":"Test Phone","battery":42,"apps":[]}""" },
            onCommand = { null }
        )
        realServer.start()
        try {
            val connection = URL("http://127.0.0.1:${realServer.port}/").openConnection() as HttpURLConnection
            connection.connectTimeout = 3000
            connection.readTimeout = 3000
            val body = connection.inputStream.bufferedReader().use { it.readText() }
            assertEquals(200, connection.responseCode)
            assertTrue(body.contains("id=\"vibrate\""))
            assertTrue(body.contains("id=\"report\""))
            assertTrue(body.contains("x-token"))
        } finally {
            realServer.close()
        }
    }
}
