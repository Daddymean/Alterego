package com.example.data.grim

import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketException
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean
import org.json.JSONArray
import org.json.JSONObject

// Capability-authenticated loopback-only (127.0.0.1) MCP & /deal-check fixture
// server (nirholas/x402-shop-scout Apache-2.0 + MuseLink loopback-only pattern).
// Defaults strictly OFF (zero threads, zero sockets). When enabled via /mcp on,
// binds strictly to 127.0.0.1 and requires a fresh 128-bit Bearer token verified
// in constant time on every endpoint except /health.

internal class GrimLoopbackMcpServer(
    private val auditLog: GrimNetworkAuditLog = GrimNetworkAuditLog.session,
) {
    private val running = AtomicBoolean(false)
    private var serverSocket: ServerSocket? = null
    private var acceptThread: Thread? = null

    @Volatile
    private var activePort: Int = 0

    @Volatile
    private var bearerToken: String? = null

    fun isRunning(): Boolean = running.get()

    fun port(): Int = activePort

    fun token(): String? = bearerToken

    @Synchronized
    fun start(port: Int = 0): String {
        if (running.get()) {
            return "Loopback MCP server already ON at 127.0.0.1:$activePort (token issued at start)."
        }
        if (port != 0 && port !in 1024..65535) {
            return "Refused: /mcp on port must be 0 (ephemeral) or 1024..65535."
        }
        val socket = ServerSocket(port, 8, InetAddress.getByName("127.0.0.1"))
        val tokenBytes = ByteArray(16).also(SecureRandom()::nextBytes)
        val newToken = tokenBytes.joinToString("") { "%02x".format(it.toInt() and 0xFF) }
        serverSocket = socket
        activePort = socket.localPort
        bearerToken = newToken
        running.set(true)
        auditLog.record(GrimAuditKind.MCP_LOOPBACK_START, "127.0.0.1/mcp", detail = "port=$activePort")

        val thread = Thread({ acceptLoop(socket) }, "grim-loopback-mcp").apply {
            isDaemon = true
            start()
        }
        acceptThread = thread
        return "Loopback MCP server ON -> 127.0.0.1:$activePort (/mcp, /deal-check, /health; bearer=$newToken)."
    }

    @Synchronized
    fun stop(): String {
        if (!running.getAndSet(false)) {
            return "Loopback MCP server is already OFF."
        }
        val closedPort = activePort
        activePort = 0
        bearerToken = null
        try {
            serverSocket?.close()
        } catch (_: Exception) {
        }
        serverSocket = null
        acceptThread?.interrupt()
        try {
            acceptThread?.join(500)
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
        }
        acceptThread = null
        auditLog.record(GrimAuditKind.MCP_LOOPBACK_STOP, "127.0.0.1/mcp", detail = "port=$closedPort")
        return "Loopback MCP server OFF."
    }

    fun statusLine(): String = if (running.get()) {
        "Loopback MCP server: ON -> 127.0.0.1:$activePort (bearer-authenticated, 0 WAN)."
    } else {
        "Loopback MCP server: OFF. Enable with /mcp on [port] (binds 127.0.0.1 only)."
    }

    fun executeCommand(args: String): String {
        val trimmed = args.trim()
        val sub = trimmed.substringBefore(' ').lowercase(Locale.ROOT)
        val rest = trimmed.substringAfter(' ', "").trim()
        return when (sub) {
            "", "status" -> statusLine()
            "on", "start" -> {
                val p = if (rest.isEmpty()) 0 else (rest.toIntOrNull() ?: return "Use /mcp on [port].")
                start(p)
            }
            "off", "stop" -> stop()
            else -> "Use /mcp [status|on [port]|off]."
        }
    }

    private fun acceptLoop(socket: ServerSocket) {
        while (running.get()) {
            val client = try {
                socket.accept()
            } catch (_: SocketException) {
                break
            } catch (_: Exception) {
                continue
            }
            try {
                client.use { handleClient(it) }
            } catch (_: Exception) {
                // Keep listener alive across malformed client sockets.
            }
        }
    }

    private fun handleClient(client: Socket) {
        client.soTimeout = READ_TIMEOUT_MS
        if (!client.inetAddress.isLoopbackAddress) {
            auditLog.record(GrimAuditKind.MCP_AUTH_REJECT, "127.0.0.1/mcp", detail = "non-loopback")
            writeHttpJson(client, 403, "Forbidden", JSONObject().put("error", "loopback-only"))
            return
        }
        val reader = BufferedReader(InputStreamReader(client.getInputStream(), Charsets.UTF_8))
        val requestLine = reader.readLine() ?: return
        val reqParts = requestLine.split(' ')
        if (reqParts.size < 2) return
        val method = reqParts[0].uppercase(Locale.ROOT)
        val rawPath = reqParts[1].substringBefore('?').substringBefore('#')

        var contentLength = 0
        var authHeader: String? = null
        while (true) {
            val line = reader.readLine() ?: break
            if (line.isEmpty()) break
            val colon = line.indexOf(':')
            if (colon <= 0) continue
            val name = line.substring(0, colon).trim().lowercase(Locale.ROOT)
            val value = line.substring(colon + 1).trim()
            when (name) {
                "content-length" -> contentLength = value.toIntOrNull() ?: -1
                "authorization" -> authHeader = value
            }
        }
        if (contentLength < 0 || contentLength > MAX_BODY_BYTES) {
            writeHttpJson(client, 413, "Payload Too Large", JSONObject().put("error", "body-too-large"))
            return
        }
        val bodyChars = CharArray(contentLength)
        var read = 0
        while (read < contentLength) {
            val n = reader.read(bodyChars, read, contentLength - read)
            if (n < 0) break
            read += n
        }
        val body = String(bodyChars, 0, read)

        if (method == "GET" && rawPath == "/health") {
            writeHttpJson(
                client,
                200,
                "OK",
                JSONObject().put("status", "ok").put("scope", "127.0.0.1-only"),
            )
            return
        }

        if (!verifyBearer(authHeader)) {
            auditLog.record(GrimAuditKind.MCP_AUTH_REJECT, "127.0.0.1$rawPath", detail = "bad-bearer")
            writeHttpJson(client, 401, "Unauthorized", JSONObject().put("error", "unauthorized"))
            return
        }

        when {
            method == "POST" && rawPath == "/deal-check" -> handleDealCheck(client, body)
            method == "POST" && rawPath == "/mcp" -> handleMcpRpc(client, body)
            else -> writeHttpJson(client, 404, "Not Found", JSONObject().put("error", "not-found"))
        }
    }

    private fun verifyBearer(authHeader: String?): Boolean {
        val expected = bearerToken ?: return false
        if (authHeader == null || !authHeader.startsWith("Bearer ", ignoreCase = false)) return false
        val presented = authHeader.removePrefix("Bearer ").trim()
        return MessageDigest.isEqual(
            expected.toByteArray(Charsets.US_ASCII),
            presented.toByteArray(Charsets.US_ASCII),
        )
    }

    private fun handleDealCheck(client: Socket, body: String) {
        val req = try {
            JSONObject(body)
        } catch (_: Exception) {
            writeHttpJson(client, 400, "Bad Request", JSONObject().put("error", "invalid-json"))
            return
        }
        val query = req.optString("query").trim()
        if (query.isEmpty()) {
            writeHttpJson(client, 400, "Bad Request", JSONObject().put("error", "missing-query"))
            return
        }
        val ask = if (req.has("ask") && !req.isNull("ask")) req.opt("ask")?.toString()?.trim() else null
        val cmd = if (!ask.isNullOrEmpty()) "/comp $query ask=$ask" else "/comp $query"
        val summary = GrimFieldSourcing.execute("/comp", cmd.removePrefix("/comp "))
        val verdict = when {
            summary.startsWith("BUY AT ") -> "BUY"
            summary.startsWith("NEGOTIATE AT ") -> "NEGOTIATE"
            summary.startsWith("PASS AT ") -> "PASS"
            summary.startsWith("No offline comp") -> "NO_MATCH"
            else -> "INFO"
        }
        auditLog.record(GrimAuditKind.MCP_LOOPBACK_CALL, "127.0.0.1/deal-check", bytes = body.length.toLong(), detail = verdict)
        writeHttpJson(
            client,
            200,
            "OK",
            JSONObject().put("verdict", verdict).put("query", query).put("summary", summary),
        )
    }

    private fun handleMcpRpc(client: Socket, body: String) {
        val req = try {
            JSONObject(body)
        } catch (_: Exception) {
            writeHttpJson(
                client,
                400,
                "Bad Request",
                JSONObject().put("jsonrpc", "2.0").put("error", JSONObject().put("code", -32700).put("message", "Parse error")),
            )
            return
        }
        val id = if (req.has("id")) req.opt("id") else JSONObject.NULL
        val rpcMethod = req.optString("method")
        val params = req.optJSONObject("params") ?: JSONObject()

        val result = when (rpcMethod) {
            "initialize" -> JSONObject()
                .put("protocolVersion", "2024-11-05")
                .put("capabilities", JSONObject().put("tools", JSONObject()))
                .put("serverInfo", JSONObject().put("name", "grim-sovereign-mcp").put("version", "1.0.0"))
            "tools/list" -> JSONObject().put(
                "tools",
                JSONArray()
                    .put(toolDef("comp_search", "Search offline encrypted comp catalog", listOf("query")))
                    .put(toolDef("deal_check", "Grade an asking price against offline comps", listOf("query"), listOf("query", "ask")))
                    .put(toolDef("draft_list", "List confirmed offline sourcing drafts", emptyList()))
                    .put(toolDef("soul_hybrid_search", "Hybrid FTS4 + 128-D vector search over Sovereign Soul", listOf("query"))),
            )
            "tools/call" -> handleToolCall(params)
            else -> {
                writeHttpJson(
                    client,
                    200,
                    "OK",
                    JSONObject()
                        .put("jsonrpc", "2.0")
                        .put("id", id)
                        .put("error", JSONObject().put("code", -32601).put("message", "Method not found: $rpcMethod")),
                )
                return
            }
        }
        auditLog.record(GrimAuditKind.MCP_LOOPBACK_CALL, "127.0.0.1/mcp", bytes = body.length.toLong(), detail = rpcMethod)
        writeHttpJson(client, 200, "OK", JSONObject().put("jsonrpc", "2.0").put("id", id).put("result", result))
    }

    private fun toolDef(name: String, description: String, required: List<String>, fields: List<String> = required): JSONObject {
        val props = JSONObject()
        for (f in fields) {
            props.put(f, JSONObject().put("type", "string"))
        }
        return JSONObject()
            .put("name", name)
            .put("description", description)
            .put(
                "inputSchema",
                JSONObject()
                    .put("type", "object")
                    .put("properties", props)
                    .put("required", JSONArray(required)),
            )
    }

    private fun handleToolCall(params: JSONObject): JSONObject {
        val name = params.optString("name")
        val args = params.optJSONObject("arguments") ?: JSONObject()
        val text = when (name) {
            "comp_search" -> {
                val q = args.optString("query").trim()
                if (q.isEmpty()) return toolError("Missing query")
                GrimFieldSourcing.execute("/comp", q)
            }
            "deal_check" -> {
                val q = args.optString("query").trim()
                if (q.isEmpty()) return toolError("Missing query")
                val ask = args.opt("ask")?.toString()?.trim().orEmpty()
                GrimFieldSourcing.execute("/comp", if (ask.isNotEmpty()) "$q ask=$ask" else q)
            }
            "draft_list" -> GrimFieldSourcing.execute("/draft", "list")
            "soul_hybrid_search" -> {
                val q = args.optString("query").trim()
                if (q.isEmpty()) return toolError("Missing query")
                GrimSovereignSoul.session.executeCommand("hybrid $q")
            }
            else -> return toolError("Unknown tool: $name")
        }
        return JSONObject()
            .put("content", JSONArray().put(JSONObject().put("type", "text").put("text", text)))
            .put("isError", false)
    }

    private fun toolError(message: String): JSONObject =
        JSONObject()
            .put("content", JSONArray().put(JSONObject().put("type", "text").put("text", message)))
            .put("isError", true)

    private fun writeHttpJson(client: Socket, code: Int, reason: String, json: JSONObject) {
        val bytes = json.toString().toByteArray(Charsets.UTF_8)
        val headers = "HTTP/1.1 $code $reason\r\n" +
            "Content-Type: application/json; charset=utf-8\r\n" +
            "Content-Length: ${bytes.size}\r\n" +
            "Connection: close\r\n\r\n"
        val out = client.getOutputStream()
        out.write(headers.toByteArray(Charsets.US_ASCII))
        out.write(bytes)
        out.flush()
    }

    companion object {
        private const val MAX_BODY_BYTES = 32 * 1024
        private const val READ_TIMEOUT_MS = 2_000
        val session = GrimLoopbackMcpServer()
    }
}
