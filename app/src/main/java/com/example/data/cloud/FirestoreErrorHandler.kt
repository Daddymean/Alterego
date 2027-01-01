package com.example.data.cloud

import android.util.Log
import com.google.firebase.firestore.FirebaseFirestoreException
import kotlinx.coroutines.CancellationException
import org.json.JSONObject

enum class OperationType(val value: String) {
    CREATE("create"),
    UPDATE("update"),
    DELETE("delete"),
    LIST("list"),
    GET("get"),
    WRITE("write"),
}

/** Keeps known collection names; document IDs, including the user's UID, are never logged. */
internal fun redactFirestorePath(path: String?): String? {
    if (path == null) return null
    val parts = path.split('/').filter { it.isNotEmpty() }
    if (parts.isEmpty()) return ""
    if (parts[0] != "users") return "[redacted]"
    val collections = setOf("journalEntries", "moodLogs", "memories")
    return parts.mapIndexed { i, part ->
        when {
            i == 0 -> "users"
            i % 2 == 0 && part in collections -> part
            else -> "[redacted]"
        }
    }.joinToString("/")
}

fun handleFirestoreError(
    exception: Throwable,
    operationType: OperationType,
    path: String?
): String {
    val causes = generateSequence(exception) { it.cause }
    val rootError = causes.firstOrNull { it is FirebaseFirestoreException }
        ?: causes.firstOrNull { it !is CancellationException }
        ?: exception

    var message = rootError.message ?: rootError.toString()
    // Exception messages may also contain the document path.
    if (path != null) {
        val parts = path.split('/').filter { it.isNotEmpty() }
        parts.forEachIndexed { i, part ->
            if (i % 2 == 1 || parts[0] != "users") {
                message = message.replace(part, "[redacted]")
            }
        }
    }

    val errorInfoJson = JSONObject().apply {
        put("error", message)
        put("operationType", operationType.value)
        put("path", redactFirestorePath(path))
    }

    val jsonString = errorInfoJson.toString()
    Log.e("FirestoreError", "Firestore Error: $jsonString")
    return jsonString
}
