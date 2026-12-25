package com.example.data.grim

import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class GrimLoopbackMcpServerTest {

    private lateinit var audit: GrimNetworkAuditLog
    private lateinit var server: GrimLoopbackMcpServer

    @Before
    fun setUp() {
        GrimFieldSourcing.resetForTest()
        GrimSovereignSoul.session.resetForTest()
        audit = GrimNetworkAuditLog(store = InMemoryGrimNetworkAuditStore(), clock = { 1_766_600_000_000L })
        server = GrimLoopbackMcpServer(auditLog = audit)
    }

    @After
    fun tearDown() {
        server.stop()
        GrimLoopbackMcpServer.session.stop()
        GrimFieldSourcing.resetForTest()
        GrimSovereignSoul.session.resetForTest()
    }

    private fun http(
        method: String,
        port: Int,
        path: String,
        token: String? = null,
        jsonBody: String? = null,
    ): Pair<Int, String> {
        val conn = (URL("http://127.0.0.1:$port$path").openConnection() as HttpURLConnection).apply {
            requestMethod = method
            instanceFollowRedirects = false
            connectTimeout = 2_000
            readTimeout = 2_000
            if (token != null) setRequestProperty("Authorization", "Bearer $token")
            if (jsonBody != null) {
                doOutput = true
                val bytes = jsonBody.toByteArray(Charsets.UTF_8)
                setRequestProperty("Content-Type", "application/json")
                setFixedLengthStreamingMode(bytes.size)
                outputStream.use { it.write(bytes) }
            }
        }
        val code = conn.responseCode
        val stream = if (code in 200..299) conn.inputStream else conn.errorStream
        val out = ByteArrayOutputStream()
        stream?.use { it.copyTo(out) }
        conn.disconnect()
        return code to out.toString(Charsets.UTF_8.name())
    }

    @Test
    fun compSeedIsIdempotentAndLoopbackMcpRequiresBearerTokenAndServesRpcAndDealCheck() {
        assertFalse(server.isRunning())
        assertTrue(server.statusLine().contains("OFF"))

        val firstSeed = grimLocalCommand("/comp seed")!!
        assertTrue("Expected 6 seeded fixtures: $firstSeed", firstSeed.contains("Seeded 6"))
        val secondSeed = grimLocalCommand("/comp seed")!!
        assertTrue("Expected idempotent 0 newly added: $secondSeed", secondSeed.contains("Seeded 0"))
        assertTrue(secondSeed.contains("6 total"))

        grimLocalCommand("/soul note Sony Walkman TPS-L2 sold for \$650 clean hinge")

        val startMsg = server.executeCommand("on 0")
        assertTrue(startMsg.contains("127.0.0.1:"))
        val port = server.port()
        val token = server.token()!!
        assertTrue(port > 0)

        // /health works without token and advertises 127.0.0.1-only scope.
        val (hCode, hBody) = http("GET", port, "/health")
        assertEquals(200, hCode)
        assertTrue(hBody.contains("127.0.0.1-only"))

        // Missing or wrong Bearer token returns 401 and logs MCP_AUTH_REJECT.
        val (uCode, _) = http("POST", port, "/deal-check", token = null, jsonBody = """{"query":"Walkman","ask":280}""")
        assertEquals(401, uCode)
        val (wCode, _) = http("POST", port, "/mcp", token = "deadbeef", jsonBody = """{"jsonrpc":"2.0","id":1,"method":"tools/list"}""")
        assertEquals(401, wCode)
        assertTrue(audit.entries().any { it.kind == GrimAuditKind.MCP_AUTH_REJECT })

        // JSON-RPC 2.0 initialize -> tools/list -> tools/call (deal_check + soul_hybrid_search).
        val (initCode, initBody) = http("POST", port, "/mcp", token, """{"jsonrpc":"2.0","id":1,"method":"initialize"}""")
        assertEquals(200, initCode)
        assertTrue(initBody.contains("grim-sovereign-mcp"))

        val (listCode, listBody) = http("POST", port, "/mcp", token, """{"jsonrpc":"2.0","id":2,"method":"tools/list"}""")
        assertEquals(200, listCode)
        val toolNames = JSONObject(listBody).getJSONObject("result").getJSONArray("tools").toString()
        assertTrue(toolNames.contains("comp_search") && toolNames.contains("deal_check") && toolNames.contains("soul_hybrid_search"))

        val callDeal = """{"jsonrpc":"2.0","id":3,"method":"tools/call","params":{"name":"deal_check","arguments":{"query":"Sony Walkman","ask":"280"}}}"""
        val (callCode, callBody) = http("POST", port, "/mcp", token, callDeal)
        assertEquals(200, callCode)
        assertTrue("Expected BUY AT \$280: $callBody", callBody.contains("BUY AT \$280"))

        val callSoul = """{"jsonrpc":"2.0","id":4,"method":"tools/call","params":{"name":"soul_hybrid_search","arguments":{"query":"wlkman tpsl2"}}}"""
        val (soulCode, soulBody) = http("POST", port, "/mcp", token, callSoul)
        assertEquals(200, soulCode)
        assertTrue("Expected hybrid Soul hit: $soulBody", soulBody.contains("TPS-L2"))

        // REST /deal-check classifies BUY / PASS cleanly.
        val (dCode, dBody) = http("POST", port, "/deal-check", token, """{"query":"Walkman TPS-L2","ask":280}""")
        assertEquals(200, dCode)
        assertEquals("BUY", JSONObject(dBody).getString("verdict"))

        val (pCode, pBody) = http("POST", port, "/deal-check", token, """{"query":"Walkman TPS-L2","ask":900}""")
        assertEquals(200, pCode)
        assertEquals("PASS", JSONObject(pBody).getString("verdict"))

        assertEquals("Loopback MCP server OFF.", server.executeCommand("off"))
        assertFalse(server.isRunning())
        assertTrue(audit.summaryLine().contains("0 WAN events"))
    }
}
