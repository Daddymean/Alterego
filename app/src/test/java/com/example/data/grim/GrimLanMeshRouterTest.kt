package com.example.data.grim

import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.InetAddress
import java.net.ServerSocket
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class GrimLanMeshRouterTest {

    @Test
    fun cidrGuardAcceptsOnlyPrivateLanLoopbackAndTailscaleLiteralsAndBlocksWanDnsAndMappedIpv6() {
        val allowed = listOf(
            "http://127.0.0.1:11434/api/generate",
            "http://10.0.0.5:8080/v1/chat/completions",
            "https://172.16.0.1:8443/v1/chat/completions",
            "http://172.31.255.254:11434/api/generate",
            "http://192.168.1.50:11434/api/generate",
            "http://100.64.0.1:11434/api/generate",
            "http://100.127.255.254:8080/v1/chat/completions",
            "http://[::1]:11434/api/generate",
            "http://[fd00::1]:11434/api/generate",
            "http://[fe80::1]:11434/api/generate",
            "http://[::ffff:192.168.1.10]:11434/api/generate",
        )
        for (url in allowed) {
            assertTrue("Expected allowed private/Tailscale endpoint: $url", isStrictlyPrivateOrTailscaleEndpoint(url))
        }

        val blocked = listOf(
            "https://8.8.8.8/v1/chat/completions",
            "http://1.1.1.1:11434/api/generate",
            "http://172.15.0.1:11434/api/generate",
            "http://172.32.0.1:11434/api/generate",
            "http://100.63.255.255:11434/api/generate",
            "http://100.128.0.1:11434/api/generate",
            "http://0.0.0.0:11434/api/generate",
            "http://169.254.169.254/latest/meta-data",
            "http://localhost:11434/api/generate",
            "http://ollama.local:11434/api/generate",
            "https://api.openai.com/v1/chat/completions",
            "http://[::ffff:8.8.8.8]:11434/api/generate",
            "http://[2001:4860:4860::8888]:11434/api/generate",
            "http://user:pass@192.168.1.10:11434/api/generate",
            "http://192.168.1.10:11434/api/generate?token=secret",
            "ftp://192.168.1.10/model",
            "http://010.0.0.1:11434/api/generate",
        )
        val audit = GrimNetworkAuditLog(store = InMemoryGrimNetworkAuditStore(), clock = { 1_766_400_000_000L })
        val router = GrimLanMeshRouter(auditLog = audit)
        assertFalse("Router must default to OFF", router.isEnabled())

        for (url in blocked) {
            assertFalse("Expected blocked endpoint: $url", isStrictlyPrivateOrTailscaleEndpoint(url))
            val msg = router.configureEndpoint(url)
            assertTrue("Expected refusal message for $url: $msg", msg.startsWith("Refused:"))
            assertFalse("Router must stay OFF after refused URL $url", router.isEnabled())
        }
        assertTrue(audit.summaryLine().contains("0 WAN events"))
        assertTrue(audit.summaryLine().contains("${blocked.size} WAN blocked"))
        assertTrue(audit.entries().all { it.kind == GrimAuditKind.WAN_BLOCKED })
    }

    @Test
    fun loopbackMeshServerCompletesOpenAiAndRedirectsFallbackToLocalEngine() = runBlocking {
        val audit = GrimNetworkAuditLog(store = InMemoryGrimNetworkAuditStore(), clock = { 1_766_400_000_000L })
        val router = GrimLanMeshRouter(auditLog = audit, connectTimeoutMs = 2_000, readTimeoutMs = 2_000)
        val localStub = object : GrimEngine {
            override suspend fun status() = GrimModelStatus.READY
            override suspend fun download() = Unit
            override suspend fun reply(history: List<GrimExchange>, message: String, memory: String) =
                "local-fallback-reply"
        }
        val engine = GrimMeshRoutingEngine(localEngine = localStub, meshRouter = router, auditLog = audit)

        val executor = Executors.newSingleThreadExecutor()
        val server = ServerSocket(0, 2, InetAddress.getByName("127.0.0.1"))
        try {
            val port = server.localPort
            executor.submit {
                // First request: HTTP 200 OpenAI-compatible JSON
                server.accept().use { sock ->
                    val reader = BufferedReader(InputStreamReader(sock.getInputStream(), Charsets.UTF_8))
                    var contentLength = 0
                    while (true) {
                        val line = reader.readLine() ?: break
                        if (line.isEmpty()) break
                        if (line.lowercase().startsWith("content-length:")) {
                            contentLength = line.substringAfter(':').trim().toInt()
                        }
                    }
                    repeat(contentLength) { reader.read() }
                    val json = """{"choices":[{"message":{"content":"Local mesh answer."}}]}"""
                    val body = json.toByteArray(Charsets.UTF_8)
                    val out = sock.getOutputStream()
                    out.write(
                        "HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nContent-Length: ${body.size}\r\nConnection: close\r\n\r\n"
                            .toByteArray(Charsets.US_ASCII)
                    )
                    out.write(body)
                    out.flush()
                }
                // Second request: HTTP 302 redirect to WAN must be refused without following
                server.accept().use { sock ->
                    val reader = BufferedReader(InputStreamReader(sock.getInputStream(), Charsets.UTF_8))
                    var contentLength = 0
                    while (true) {
                        val line = reader.readLine() ?: break
                        if (line.isEmpty()) break
                        if (line.lowercase().startsWith("content-length:")) {
                            contentLength = line.substringAfter(':').trim().toInt()
                        }
                    }
                    repeat(contentLength) { reader.read() }
                    val out = sock.getOutputStream()
                    out.write(
                        "HTTP/1.1 302 Found\r\nLocation: https://8.8.8.8/pwn\r\nContent-Length: 0\r\nConnection: close\r\n\r\n"
                            .toByteArray(Charsets.US_ASCII)
                    )
                    out.flush()
                }
            }

            val enabledMsg = router.configureEndpoint("http://127.0.0.1:$port/v1/chat/completions", model = "qwen-local")
            assertTrue(enabledMsg.contains("Sovereign LAN mesh ON"))

            val reply1 = engine.reply(emptyList(), "Check lot", "")
            assertEquals("Local mesh answer.", reply1)

            val reply2 = engine.reply(emptyList(), "Check redirect", "")
            assertEquals("local-fallback-reply", reply2)

            assertTrue(audit.summaryLine().contains("0 WAN events"))
            assertTrue(audit.entries().any { it.kind == GrimAuditKind.LAN_MESH_CALL })
            assertTrue(audit.entries().any { it.kind == GrimAuditKind.LAN_MESH_FALLBACK && it.detail == "http-302" })
        } finally {
            server.close()
            executor.shutdownNow()
            executor.awaitTermination(2, TimeUnit.SECONDS)
        }
    }
}
