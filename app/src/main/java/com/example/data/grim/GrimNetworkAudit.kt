package com.example.data.grim

import android.os.Build
import androidx.annotation.RequiresApi
import java.io.File
import java.net.URI
import java.text.SimpleDateFormat
import java.util.Arrays
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import javax.crypto.SecretKey
import org.json.JSONArray
import org.json.JSONObject

// Nido-inspired append-only network & radio audit log.
// Records sanitized endpoints only (never query strings, tokens, credentials,
// raw Bluetooth MAC addresses, or user prompts/content). Sealed at rest with
// domain-separated AES-GCM (GRIMAUD1) when backed by Keystore storage.

internal const val GRIM_NETWORK_AUDIT_FILE = "grim_network_audit.grimaud"
internal const val GRIM_NETWORK_AUDIT_MAX_ENTRIES = 256

private const val AUDIT_MAGIC = "GRIMAUD1"
private val AUDIT_MAGIC_BYTES = AUDIT_MAGIC.toByteArray(Charsets.US_ASCII)
private const val AUDIT_VERSION: Byte = 1
private val AUDIT_AAD = "$AUDIT_MAGIC\u0000$AUDIT_VERSION\u0000grim_network_audit".toByteArray(Charsets.UTF_8)
private const val MAX_AUDIT_SEALED_BYTES = 512 * 1024

private val MAC_PATTERN = Regex("^[0-9A-Fa-f]{2}(:[0-9A-Fa-f]{2}){5}$")

internal enum class GrimAuditScope { WAN, LOCAL_BLE, LOCAL_LAN, WAN_GUARD }

internal enum class GrimAuditKind(val scope: GrimAuditScope) {
    MODEL_DOWNLOAD_START(GrimAuditScope.WAN),
    MODEL_DOWNLOAD_COMPLETE(GrimAuditScope.WAN),
    MODEL_DOWNLOAD_FAILED(GrimAuditScope.WAN),
    BLE_SESSION_START(GrimAuditScope.LOCAL_BLE),
    BLE_CONNECTED(GrimAuditScope.LOCAL_BLE),
    BLE_DISCONNECTED(GrimAuditScope.LOCAL_BLE),
    BLE_DOWNLINK_SENT(GrimAuditScope.LOCAL_BLE),
    BLE_SECURITY_DROP(GrimAuditScope.LOCAL_BLE),
    LAN_MESH_CALL(GrimAuditScope.LOCAL_LAN),
    LAN_MESH_FALLBACK(GrimAuditScope.LOCAL_LAN),
    MCP_LOOPBACK_START(GrimAuditScope.LOCAL_LAN),
    MCP_LOOPBACK_STOP(GrimAuditScope.LOCAL_LAN),
    MCP_LOOPBACK_CALL(GrimAuditScope.LOCAL_LAN),
    MCP_AUTH_REJECT(GrimAuditScope.LOCAL_LAN),
    WAN_BLOCKED(GrimAuditScope.WAN_GUARD),
}

internal data class GrimNetworkAuditEntry(
    val id: Long,
    val timestampMs: Long,
    val kind: GrimAuditKind,
    val endpoint: String,
    val bytes: Long,
    val detail: String = "",
)

internal fun sanitizeGrimAuditEndpoint(raw: String): String {
    val trimmed = raw.trim()
    if (trimmed.isEmpty()) return "(empty)"
    if (MAC_PATTERN.matches(trimmed)) {
        val parts = trimmed.uppercase(Locale.ROOT).split(':')
        return "bt:..:${parts[4]}:${parts[5]}"
    }
    return try {
        val uri = URI(trimmed)
        val scheme = uri.scheme?.lowercase(Locale.ROOT)
        val host = uri.host
        val path = uri.rawPath.orEmpty()
        when {
            scheme == "aicore" -> "aicore://${host.orEmpty()}$path"
            host != null -> "$host$path"
            else -> trimmed.substringBefore('?').substringBefore('#').take(120)
        }
    } catch (_: Exception) {
        trimmed.substringBefore('?').substringBefore('#').take(120)
    }
}

internal interface GrimNetworkAuditStore {
    fun load(): List<GrimNetworkAuditEntry>
    fun save(entries: List<GrimNetworkAuditEntry>)
}

internal class InMemoryGrimNetworkAuditStore : GrimNetworkAuditStore {
    private var snapshot: List<GrimNetworkAuditEntry> = emptyList()

    @Synchronized
    override fun load(): List<GrimNetworkAuditEntry> = snapshot

    @Synchronized
    override fun save(entries: List<GrimNetworkAuditEntry>) {
        snapshot = entries.toList()
    }
}

@RequiresApi(Build.VERSION_CODES.O)
internal class EncryptedFileGrimNetworkAuditStore(
    private val directory: File,
    private val keyProvider: () -> SecretKey,
    private val writer: GrimDurableWriter = GrimDurableWriter(),
) : GrimNetworkAuditStore {
    private val file = File(directory, GRIM_NETWORK_AUDIT_FILE)

    @Synchronized
    override fun load(): List<GrimNetworkAuditEntry> {
        if (!file.isFile) return emptyList()
        val plaintext = grimOpenDomain(
            key = keyProvider(),
            magic = AUDIT_MAGIC_BYTES,
            version = AUDIT_VERSION,
            aad = AUDIT_AAD,
            sealed = file.readBytes(),
            maxSealedBytes = MAX_AUDIT_SEALED_BYTES,
            storeLabel = "Network audit log",
            magicLabel = "a Grim network audit log",
        )
        return try {
            val array = JSONArray(String(plaintext, Charsets.UTF_8))
            buildList(array.length()) {
                for (i in 0 until array.length()) {
                    val obj = array.getJSONObject(i)
                    val kind = runCatching { GrimAuditKind.valueOf(obj.getString("kind")) }.getOrNull() ?: continue
                    add(
                        GrimNetworkAuditEntry(
                            id = obj.getLong("id"),
                            timestampMs = obj.getLong("ts"),
                            kind = kind,
                            endpoint = obj.getString("endpoint"),
                            bytes = obj.optLong("bytes", 0L),
                            detail = obj.optString("detail", ""),
                        )
                    )
                }
            }
        } finally {
            Arrays.fill(plaintext, 0)
        }
    }

    @Synchronized
    override fun save(entries: List<GrimNetworkAuditEntry>) {
        val array = JSONArray()
        for (entry in entries) {
            val obj = JSONObject()
                .put("id", entry.id)
                .put("ts", entry.timestampMs)
                .put("kind", entry.kind.name)
                .put("endpoint", entry.endpoint)
                .put("bytes", entry.bytes)
            if (entry.detail.isNotEmpty()) obj.put("detail", entry.detail)
            array.put(obj)
        }
        val plaintext = array.toString().toByteArray(Charsets.UTF_8)
        val sealed = try {
            grimSealDomain(
                key = keyProvider(),
                magic = AUDIT_MAGIC_BYTES,
                version = AUDIT_VERSION,
                aad = AUDIT_AAD,
                plaintext = plaintext,
                maxSealedBytes = MAX_AUDIT_SEALED_BYTES,
                storeLabel = "Network audit log",
            )
        } finally {
            Arrays.fill(plaintext, 0)
        }
        writer.write(file, sealed)
    }
}

internal class GrimNetworkAuditLog(
    store: GrimNetworkAuditStore = InMemoryGrimNetworkAuditStore(),
    private val clock: () -> Long = { System.currentTimeMillis() },
) {
    private var backingStore: GrimNetworkAuditStore = store
    private val ring = ArrayDeque<GrimNetworkAuditEntry>()
    private var nextId = 1L
    private var offlineTurnsTotal = 0L
    private var offlineTurnsWindow = 0L
    private var wanWindow = 0L
    private var localBleWindow = 0L
    private var localLanWindow = 0L
    private var wanBlockedWindow = 0L

    init {
        hydrateLocked()
    }

    private fun hydrateLocked() {
        val loaded = try {
            backingStore.load()
        } catch (_: Exception) {
            emptyList()
        }
        ring.clear()
        loaded.takeLast(GRIM_NETWORK_AUDIT_MAX_ENTRIES).forEach { entry ->
            ring.addLast(entry)
            if (entry.id >= nextId) nextId = entry.id + 1L
        }
    }

    @Synchronized
    fun attachPersistentStore(store: GrimNetworkAuditStore) {
        val pending = ring.toList()
        backingStore = store
        hydrateLocked()
        if (pending.isNotEmpty()) {
            val merged = (ring + pending).distinctBy { "${it.timestampMs}:${it.kind}:${it.endpoint}:${it.bytes}:${it.detail}" }
                .takeLast(GRIM_NETWORK_AUDIT_MAX_ENTRIES)
            ring.clear()
            merged.forEach { entry ->
                ring.addLast(entry)
                if (entry.id >= nextId) nextId = entry.id + 1L
            }
            persistLocked()
        }
    }

    @Synchronized
    fun record(kind: GrimAuditKind, rawEndpoint: String, bytes: Long = 0L, detail: String = "") {
        val entry = GrimNetworkAuditEntry(
            id = nextId++,
            timestampMs = clock(),
            kind = kind,
            endpoint = sanitizeGrimAuditEndpoint(rawEndpoint),
            bytes = maxOf(0L, bytes),
            detail = detail.replace(Regex("[\\r\\n\\t]+"), " ").trim().take(64),
        )
        ring.addLast(entry)
        while (ring.size > GRIM_NETWORK_AUDIT_MAX_ENTRIES) ring.removeFirst()
        when (kind.scope) {
            GrimAuditScope.WAN -> wanWindow++
            GrimAuditScope.LOCAL_BLE -> localBleWindow++
            GrimAuditScope.LOCAL_LAN -> localLanWindow++
            GrimAuditScope.WAN_GUARD -> wanBlockedWindow++
        }
        persistLocked()
    }

    @Synchronized
    fun recordOfflineTurn() {
        offlineTurnsTotal++
        offlineTurnsWindow++
    }

    @Synchronized
    fun resetWindow() {
        offlineTurnsWindow = 0L
        wanWindow = 0L
        localBleWindow = 0L
        localLanWindow = 0L
        wanBlockedWindow = 0L
    }

    @Synchronized
    fun entries(): List<GrimNetworkAuditEntry> = ring.toList()

    @Synchronized
    fun summaryLine(): String {
        val extra = if (localLanWindow > 0L || wanBlockedWindow > 0L) {
            ", $localLanWindow local LAN events, $wanBlockedWindow WAN blocked"
        } else {
            ""
        }
        return "Network audit: $wanWindow WAN events across $offlineTurnsWindow offline turns ($localBleWindow local BLE events$extra; ${ring.size} durable entries)."
    }

    @Synchronized
    fun detailReport(limit: Int = 12): String {
        val fmt = SimpleDateFormat("yyyy-MM-dd HH:mm:ss'Z'", Locale.ROOT).apply {
            timeZone = TimeZone.getTimeZone("UTC")
        }
        return buildString {
            appendLine(summaryLine())
            appendLine("Proof: $wanWindow WAN requests recorded since window reset ($offlineTurnsTotal total offline turns this session).")
            val recent = ring.takeLast(limit.coerceIn(1, GRIM_NETWORK_AUDIT_MAX_ENTRIES))
            if (recent.isEmpty()) {
                append("No recorded outbound network or BLE events.")
            } else {
                appendLine("Recent sanitized events:")
                for (entry in recent.asReversed()) {
                    val suffix = if (entry.detail.isNotEmpty()) " (${entry.detail})" else ""
                    appendLine("#${entry.id} ${fmt.format(Date(entry.timestampMs))} ${entry.kind.name} ${entry.endpoint} ${entry.bytes}B$suffix")
                }
            }
        }.trim()
    }

    private fun persistLocked() {
        try {
            backingStore.save(ring.toList())
        } catch (_: Exception) {
            // Audit persistence must not crash interactive inference or BLE paths.
        }
    }

    companion object {
        val session = GrimNetworkAuditLog()
    }
}
