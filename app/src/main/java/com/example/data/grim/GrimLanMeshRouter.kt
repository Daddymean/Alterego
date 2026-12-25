package com.example.data.grim

import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

// Opt-in private LAN / Tailscale sovereign mesh router (clean-room pattern inspired
// by NVIDIA/Personal-AI-Router, Apache-2.0). Pure java.net implementation with zero
// Maven/Ktor dependencies and zero DNS resolution: only numeric loopback, RFC1918,
// Tailscale CGNAT (100.64.0.0/10), and IPv6 ULA/link-local literals are permitted.
// Defaults strictly to OFF and fails closed to local NanoGrimEngine on any error.

private const val MAX_MESH_RESPONSE_BYTES = 256 * 1024
private val MESH_MODEL_TAG_REGEX = Regex("""^[A-Za-z0-9._:/-]{1,64}$""")

internal fun isStrictlyPrivateOrTailscaleEndpoint(rawUrl: String): Boolean {
    val trimmed = rawUrl.trim()
    if (trimmed.isEmpty() || trimmed.length > 256) return false
    val uri = try {
        URI(trimmed)
    } catch (_: Exception) {
        return false
    }
    val scheme = uri.scheme?.lowercase(Locale.ROOT) ?: return false
    if (scheme != "http" && scheme != "https") return false
    if (uri.rawUserInfo != null || uri.rawQuery != null || uri.rawFragment != null) return false
    if (uri.port != -1 && uri.port !in 1..65535) return false

    val rawHost = uri.host?.trim().orEmpty()
    if (rawHost.isEmpty() || '%' in rawHost) return false
    val unbracketed = if (rawHost.startsWith('[') && rawHost.endsWith(']')) {
        rawHost.substring(1, rawHost.length - 1)
    } else {
        rawHost
    }
    if (unbracketed.isEmpty()) return false

    // Strictly numeric literals only — never invoke DNS resolution (prevents DNS rebinding).
    val ipv4 = parseStrictIpv4Literal(unbracketed)
    if (ipv4 != null) return isAllowedPrivateIpv4(ipv4)

    val ipv6 = parseStrictIpv6Literal(unbracketed) ?: return false
    return isAllowedPrivateIpv6(ipv6)
}

private fun parseStrictIpv4Literal(host: String): IntArray? {
    val parts = host.split('.')
    if (parts.size != 4) return null
    val out = IntArray(4)
    for (i in 0 until 4) {
        val part = parts[i]
        if (part.isEmpty() || part.length > 3) return null
        if (part.length > 1 && part[0] == '0') return null // reject octal-style ambiguity
        if (!part.all { it in '0'..'9' }) return null
        val value = part.toIntOrNull() ?: return null
        if (value !in 0..255) return null
        out[i] = value
    }
    return out
}

private fun isAllowedPrivateIpv4(b: IntArray): Boolean {
    val b0 = b[0]
    val b1 = b[1]
    return when {
        b0 == 127 -> true // loopback 127.0.0.0/8
        b0 == 10 -> true // RFC1918 10.0.0.0/8
        b0 == 172 && b1 in 16..31 -> true // RFC1918 172.16.0.0/12
        b0 == 192 && b1 == 168 -> true // RFC1918 192.168.0.0/16
        b0 == 100 && (b1 and 0xC0) == 64 -> true // Tailscale CGNAT 100.64.0.0/10
        else -> false
    }
}

private fun parseStrictIpv6Literal(host: String): ByteArray? {
    if (':' !in host || host.count { it == ':' } > 7 && !host.contains("::")) return null
    if (host.contains(":::")) return null
    val halves = host.split("::")
    if (halves.size > 2) return null

    fun parseGroups(segment: String, allowTrailingIpv4: Boolean): List<Int>? {
        if (segment.isEmpty()) return emptyList()
        val tokens = segment.split(':')
        val groups = mutableListOf<Int>()
        for ((idx, tok) in tokens.withIndex()) {
            if (tok.isEmpty()) return null
            if ('.' in tok) {
                if (!allowTrailingIpv4 || idx != tokens.lastIndex) return null
                val v4 = parseStrictIpv4Literal(tok) ?: return null
                groups += ((v4[0] shl 8) or v4[1])
                groups += ((v4[2] shl 8) or v4[3])
            } else {
                if (tok.length > 4 || !tok.all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' }) {
                    return null
                }
                groups += tok.toInt(16)
            }
        }
        return groups
    }

    val left = parseGroups(halves[0], allowTrailingIpv4 = halves.size == 1) ?: return null
    val words = if (halves.size == 1) {
        if (left.size != 8) return null
        left
    } else {
        val right = parseGroups(halves[1], allowTrailingIpv4 = true) ?: return null
        val zeros = 8 - (left.size + right.size)
        if (zeros < 1) return null
        buildList(8) {
            addAll(left)
            repeat(zeros) { add(0) }
            addAll(right)
        }
    }
    if (words.size != 8) return null
    return ByteArray(16) { idx ->
        val word = words[idx / 2]
        (if (idx % 2 == 0) word ushr 8 else word and 0xFF).toByte()
    }
}

private fun isAllowedPrivateIpv6(b: ByteArray): Boolean {
    fun u(i: Int): Int = b[i].toInt() and 0xFF
    val first10Zero = (0..9).all { u(it) == 0 }
    // IPv4-mapped IPv6 (::ffff:a.b.c.d): enforce private/Tailscale check on embedded IPv4.
    if (first10Zero && u(10) == 0xFF && u(11) == 0xFF) {
        return isAllowedPrivateIpv4(intArrayOf(u(12), u(13), u(14), u(15)))
    }
    // Loopback ::1
    if ((0..14).all { u(it) == 0 } && u(15) == 1) return true
    // Reject deprecated IPv4-compatible ::/96 and unspecified ::
    if ((0..11).all { u(it) == 0 }) return false
    // Unique Local fc00::/7
    if ((u(0) and 0xFE) == 0xFC) return true
    // Link-local fe80::/10
    if (u(0) == 0xFE && (u(1) and 0xC0) == 0x80) return true
    return false
}

internal class GrimLanMeshRouter(
    private val auditLog: GrimNetworkAuditLog = GrimNetworkAuditLog.session,
    private val connectTimeoutMs: Int = 1_500,
    private val readTimeoutMs: Int = 8_000,
) {
    private var enabled: Boolean = false
    private var endpointUrl: String? = null
    private var modelTag: String = "llama3.2"

    @Synchronized
    fun isEnabled(): Boolean = enabled && endpointUrl != null

    @Synchronized
    fun currentEndpoint(): String? = endpointUrl

    @Synchronized
    fun currentModel(): String = modelTag

    @Synchronized
    fun configureEndpoint(rawUrl: String, model: String = modelTag): String {
        val trimmedUrl = rawUrl.trim()
        val trimmedModel = model.trim()
        if (!MESH_MODEL_TAG_REGEX.matches(trimmedModel)) {
            return "Refused: invalid model tag '$trimmedModel'."
        }
        if (!isStrictlyPrivateOrTailscaleEndpoint(trimmedUrl)) {
            auditLog.record(GrimAuditKind.WAN_BLOCKED, trimmedUrl, bytes = 0L, detail = "non-private-ip")
            return "Refused: /mesh only accepts numeric private LAN, loopback, or Tailscale (100.64.0.0/10) IP literals. Zero WAN or DNS hostnames allowed."
        }
        endpointUrl = trimmedUrl
        modelTag = trimmedModel
        enabled = true
        return "Sovereign LAN mesh ON -> ${sanitizeGrimAuditEndpoint(trimmedUrl)} (model=$modelTag; redirects blocked; falls back to on-device Nano)."
    }

    @Synchronized
    fun disable(): String {
        enabled = false
        return "Sovereign LAN mesh OFF (100% on-device Gemini Nano / deterministic local mode)."
    }

    @Synchronized
    fun statusLine(): String = if (enabled && endpointUrl != null) {
        "Sovereign LAN mesh: ON -> ${sanitizeGrimAuditEndpoint(endpointUrl!!)} (model=$modelTag, redirects blocked)."
    } else {
        "Sovereign LAN mesh: OFF (on-device only). Enable with /mesh endpoint http://100.64.x.x:11434/api/generate [model=<tag>]."
    }

    fun executeCommand(args: String): String {
        val trimmed = args.trim()
        val sub = trimmed.substringBefore(' ').lowercase(Locale.ROOT)
        val rest = trimmed.substringAfter(' ', "").trim()
        return when (sub) {
            "", "status" -> statusLine()
            "off", "disable" -> disable()
            "endpoint" -> {
                val tokens = rest.split(Regex("""\s+""")).filter { it.isNotEmpty() }
                val url = tokens.firstOrNull { !it.startsWith("model=", ignoreCase = true) }
                    ?: return "Use /mesh endpoint http://192.168.x.x:11434/api/generate [model=<tag>]."
                val model = tokens.firstOrNull { it.startsWith("model=", ignoreCase = true) }
                    ?.substringAfter('=')
                    ?: currentModel()
                configureEndpoint(url, model)
            }
            else -> "Use /mesh [status|off|endpoint <private-ip-url> [model=<tag>]]."
        }
    }

    suspend fun tryInfer(
        history: List<GrimExchange>,
        message: String,
        memory: String,
    ): String? = withContext(Dispatchers.IO) {
        val (url, model) = synchronized(this@GrimLanMeshRouter) {
            if (!enabled || endpointUrl == null) return@withContext null
            endpointUrl!! to modelTag
        }
        if (!isStrictlyPrivateOrTailscaleEndpoint(url)) {
            auditLog.record(GrimAuditKind.WAN_BLOCKED, url, bytes = 0L, detail = "recheck-failed")
            return@withContext null
        }

        val isOllama = URI(url).rawPath.orEmpty().trimEnd('/').endsWith("/api/generate")
        val bodyBytes = buildRequestPayload(isOllama, model, history, message, memory).toByteArray(Charsets.UTF_8)
        var conn: HttpURLConnection? = null
        try {
            conn = (URL(url).openConnection() as HttpURLConnection).apply {
                instanceFollowRedirects = false // Prevent 301/302 redirect escape to WAN hosts.
                requestMethod = "POST"
                connectTimeout = connectTimeoutMs
                readTimeout = readTimeoutMs
                doOutput = true
                setRequestProperty("Content-Type", "application/json; charset=utf-8")
                setRequestProperty("Accept", "application/json")
                setFixedLengthStreamingMode(bodyBytes.size)
            }
            conn.outputStream.use { it.write(bodyBytes) }
            val status = conn.responseCode
            if (status != HttpURLConnection.HTTP_OK) {
                auditLog.record(GrimAuditKind.LAN_MESH_FALLBACK, url, bytes = 0L, detail = "http-$status")
                return@withContext null
            }
            val responseBytes = readBounded(conn.inputStream, MAX_MESH_RESPONSE_BYTES)
            val parsed = parseResponseReply(isOllama, String(responseBytes, Charsets.UTF_8))
            if (parsed.isNullOrBlank()) {
                auditLog.record(GrimAuditKind.LAN_MESH_FALLBACK, url, bytes = responseBytes.size.toLong(), detail = "empty-reply")
                return@withContext null
            }
            auditLog.record(GrimAuditKind.LAN_MESH_CALL, url, bytes = responseBytes.size.toLong(), detail = model)
            parsed.trim().grimTakeWellFormed(4800)
        } catch (e: Exception) {
            auditLog.record(GrimAuditKind.LAN_MESH_FALLBACK, url, bytes = 0L, detail = e.javaClass.simpleName)
            null
        } finally {
            conn?.disconnect()
        }
    }

    private fun buildRequestPayload(
        isOllama: Boolean,
        model: String,
        history: List<GrimExchange>,
        message: String,
        memory: String,
    ): String {
        val systemText = buildString {
            append("You are Grim, an offline-first private sourcing assistant. Be concise and exact.")
            if (memory.isNotBlank()) append("\nSaved user notes: ").append(memory)
        }
        return if (isOllama) {
            val prompt = buildString {
                appendLine(systemText)
                for (ex in history.takeLast(6)) {
                    appendLine("User: ${ex.message}")
                    appendLine("Grim: ${ex.reply}")
                }
                append("User: $message\nGrim:")
            }
            JSONObject()
                .put("model", model)
                .put("prompt", prompt)
                .put("stream", false)
                .toString()
        } else {
            val msgs = JSONArray()
            msgs.put(JSONObject().put("role", "system").put("content", systemText))
            for (ex in history.takeLast(6)) {
                msgs.put(JSONObject().put("role", "user").put("content", ex.message))
                msgs.put(JSONObject().put("role", "assistant").put("content", ex.reply))
            }
            msgs.put(JSONObject().put("role", "user").put("content", message))
            JSONObject()
                .put("model", model)
                .put("messages", msgs)
                .put("stream", false)
                .toString()
        }
    }

    private fun parseResponseReply(isOllama: Boolean, rawJson: String): String? = try {
        val root = JSONObject(rawJson)
        if (isOllama) {
            root.optString("response").takeIf { it.isNotBlank() }
        } else {
            root.optJSONArray("choices")
                ?.optJSONObject(0)
                ?.optJSONObject("message")
                ?.optString("content")
                ?.takeIf { it.isNotBlank() }
        }
    } catch (_: Exception) {
        null
    }

    private fun readBounded(stream: java.io.InputStream, maxBytes: Int): ByteArray = stream.use { input ->
        val out = ByteArrayOutputStream()
        val buf = ByteArray(4096)
        var total = 0
        while (true) {
            val n = input.read(buf)
            if (n < 0) break
            total += n
            if (total > maxBytes) throw IllegalStateException("Response exceeds $maxBytes bytes")
            out.write(buf, 0, n)
        }
        out.toByteArray()
    }

    @Synchronized
    fun resetForTest() {
        enabled = false
        endpointUrl = null
        modelTag = "llama3.2"
    }

    companion object {
        val session = GrimLanMeshRouter()
    }
}
