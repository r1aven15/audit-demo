package com.example.auditclient

import java.io.BufferedInputStream
import java.io.Closeable
import java.io.InputStream
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.URLDecoder
import java.util.concurrent.Executors
import java.util.concurrent.RejectedExecutionException
import kotlin.concurrent.thread

/**
 * Крошечный HTTP-сервер на голых сокетах: отдаёт страницу пульта и JSON-отчёт,
 * выполняет команды сразу и сообщает результат. Без Android-зависимостей,
 * поэтому полностью тестируется на JVM.
 */
class LocalServer(
    private val requestedPort: Int,
    private val token: String,
    private val pageHtml: String,
    private val reportJson: () -> String,
    private val onCommand: (String) -> String?,
    private val logger: (String) -> Unit = {}
) : Closeable {

    private val serverSocket = ServerSocket()
    private val pool = Executors.newFixedThreadPool(4)

    @Volatile
    private var running = false

    val port: Int get() = serverSocket.localPort

    fun start() {
        serverSocket.reuseAddress = true
        serverSocket.bind(InetSocketAddress("0.0.0.0", requestedPort))
        running = true
        thread(name = "audit-http", isDaemon = true) { acceptLoop() }
        logger("listening on 0.0.0.0:$port")
    }

    override fun close() {
        running = false
        runCatching { serverSocket.close() }
        pool.shutdownNow()
    }

    private fun acceptLoop() {
        while (running) {
            val client = try {
                serverSocket.accept()
            } catch (e: Exception) {
                if (running) logger("accept failed: ${e.message}")
                return
            }
            try {
                pool.execute {
                    runCatching { handle(client) }.onFailure { logger("request failed: $it") }
                }
            } catch (e: RejectedExecutionException) {
                runCatching { client.close() }
            }
        }
    }

    private fun handle(client: Socket) {
        client.use { socket ->
            socket.soTimeout = 5000
            val input = BufferedInputStream(socket.getInputStream())
            val requestLine = readLine(input) ?: return
            val parts = requestLine.split(' ')
            if (parts.size < 2) return

            val method = parts[0].uppercase()
            val target = parts[1]
            val headers = HashMap<String, String>()
            while (true) {
                val line = readLine(input) ?: break
                if (line.isEmpty()) break
                val separator = line.indexOf(':')
                if (separator > 0) {
                    headers[line.substring(0, separator).trim().lowercase()] =
                        line.substring(separator + 1).trim()
                }
            }

            val bodyLength = headers["content-length"]?.toIntOrNull() ?: 0
            val body = if (bodyLength in 1..65536) readBody(input, bodyLength) else ""

            val path = target.substringBefore('?')
            val query = parseQuery(target.substringAfter('?', ""))
            val providedToken = headers["x-token"] ?: query["t"]

            when {
                path == "/" || path == "/index.html" ->
                    respond(socket, 200, "text/html; charset=utf-8", pageHtml)

                path == "/health" ->
                    respond(
                        socket, 200, "application/json; charset=utf-8",
                        """{"ok":true,"port":$port}"""
                    )

                path == "/report" && !authorized(providedToken) ->
                    respond(socket, 401, "application/json; charset=utf-8", UNAUTHORIZED)

                path == "/report" ->
                    respond(
                        socket, 200, "application/json; charset=utf-8",
                        """{"ok":true,"report":${reportJson()},"lastSeen":${System.currentTimeMillis()}}"""
                    )

                path == "/command" && !authorized(providedToken) ->
                    respond(socket, 401, "application/json; charset=utf-8", UNAUTHORIZED)

                path == "/command" && method == "POST" ->
                    handleCommand(socket, commandFromJson(body))

                path == "/command" ->
                    handleCommand(socket, query["command"])

                else -> respond(socket, 404, "application/json; charset=utf-8", NOT_FOUND)
            }
        }
    }

    private fun handleCommand(socket: Socket, command: String?) {
        if (command != ALLOWED_COMMANDS.first() && command != ALLOWED_COMMANDS.last()) {
            respond(
                socket, 400, "application/json; charset=utf-8",
                """{"ok":false,"error":"unknown command","allowed":["vibrate","ping"]}"""
            )
            return
        }

        val error = runCatching { onCommand(command) }
            .getOrElse { "внутренняя ошибка: ${it.message}" }
        logger("command $command -> ${error ?: "ok"}")

        val payload = buildString {
            append("{\"ok\":true,\"command\":\"").append(command).append("\",")
            append("\"executed\":").append(error == null)
            if (error != null) append(",\"error\":\"").append(escape(error)).append('"')
            append('}')
        }
        respond(socket, 200, "application/json; charset=utf-8", payload)
    }

    private fun authorized(provided: String?): Boolean = provided == token

    private fun commandFromJson(body: String): String? {
        val match = Regex("\"command\"\\s*:\\s*\"([^\"]+)\"").find(body) ?: return null
        return match.groupValues[1]
    }

    private fun escape(value: String): String = value
        .replace("\\", "\\\\")
        .replace("\"", "\\\"")
        .replace("\n", " ")
        .replace("\r", " ")

    private fun parseQuery(raw: String): Map<String, String> {
        if (raw.isEmpty()) return emptyMap()
        val result = HashMap<String, String>()
        for (pair in raw.split('&')) {
            if (pair.isEmpty()) continue
            val key = pair.substringBefore('=')
            val value = pair.substringAfter('=', "")
            result[runCatching { URLDecoder.decode(key, "UTF-8") }.getOrDefault(key)] =
                runCatching { URLDecoder.decode(value, "UTF-8") }.getOrDefault(value)
        }
        return result
    }

    private fun readLine(input: InputStream): String? {
        val builder = StringBuilder()
        while (true) {
            val byte = input.read()
            if (byte == -1) return if (builder.isEmpty()) null else builder.toString()
            if (byte == '\n'.code) {
                if (builder.isNotEmpty() && builder.last() == '\r') {
                    builder.setLength(builder.length - 1)
                }
                return builder.toString()
            }
            builder.append(byte.toChar())
        }
    }

    private fun readBody(input: InputStream, length: Int): String {
        val buffer = ByteArray(length)
        var offset = 0
        while (offset < length) {
            val read = input.read(buffer, offset, length - offset)
            if (read <= 0) break
            offset += read
        }
        return String(buffer, 0, offset, Charsets.UTF_8)
    }

    private fun respond(socket: Socket, status: Int, contentType: String, body: String) {
        val bytes = body.toByteArray(Charsets.UTF_8)
        val header = buildString {
            append("HTTP/1.1 $status ${reason(status)}\r\n")
            append("Content-Type: $contentType\r\n")
            append("Content-Length: ${bytes.size}\r\n")
            append("Cache-Control: no-store\r\n")
            append("Connection: close\r\n")
            append("\r\n")
        }
        val output = socket.getOutputStream()
        output.write(header.toByteArray(Charsets.US_ASCII))
        output.write(bytes)
        output.flush()
    }

    private fun reason(status: Int): String = when (status) {
        200 -> "OK"
        400 -> "Bad Request"
        401 -> "Unauthorized"
        404 -> "Not Found"
        else -> "Error"
    }

    companion object {
        private val ALLOWED_COMMANDS = listOf("vibrate", "ping")
        private const val UNAUTHORIZED = """{"ok":false,"error":"invalid or missing token"}"""
        private const val NOT_FOUND = """{"ok":false,"error":"not found"}"""
    }
}
