package com.example.ui.screens

import android.content.Context
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.example.data.grim.GRIM_HISTORY_LIMIT
import com.example.data.grim.GRIM_MESSAGE_LIMIT
import com.example.data.grim.GrimEngine
import com.example.data.grim.GrimExchange
import com.example.data.grim.GrimHistory
import com.example.data.grim.GrimModelStatus
import com.example.data.grim.createGrimEngine
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

@Composable
internal fun OfflineGrimScreen(onExit: () -> Unit) {
    val context = LocalContext.current.applicationContext
    val history = remember(context) {
        GrimHistory(context.getSharedPreferences("grim_offline_chat", Context.MODE_PRIVATE))
    }
    val engine = remember { createGrimEngine() }
    DisposableEffect(engine) { onDispose { runCatching { engine.close() } } }
    val scope = rememberCoroutineScope()
    var exchanges by remember { mutableStateOf(emptyList<GrimExchange>()) }
    var loaded by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var draft by rememberSaveable { mutableStateOf("") }
    var clearDialog by rememberSaveable { mutableStateOf(false) }
    var message by remember { mutableStateOf("") }
    var modelStatus by remember { mutableStateOf(GrimModelStatus.CHECKING) }

    LaunchedEffect(history, engine) {
        val saved = try {
            history.load()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            message = "Local chat could not be read. Nothing has been overwritten."
            null
        }
        if (saved != null) {
            exchanges = saved
            loaded = true
        }
        modelStatus = engine.checkSafely()
    }

    var modelJob by remember { mutableStateOf<Job?>(null) }
    var replyJob by remember { mutableStateOf<Job?>(null) }
    val exit = {
        modelJob?.cancel()
        replyJob?.cancel()
        onExit()
    }
    BackHandler { exit() }

    if (clearDialog) {
        AlertDialog(
            onDismissRequest = { clearDialog = false },
            title = { Text("Clear local Grim chat?") },
            text = { Text("This removes the saved conversation. It does not touch your journal.") },
            dismissButton = { TextButton(onClick = { clearDialog = false }) { Text("Cancel") } },
            confirmButton = {
                TextButton(onClick = {
                    clearDialog = false
                    busy = true
                    scope.launch {
                        try {
                            history.save(emptyList())
                            exchanges = emptyList()
                            message = "Chat cleared."
                        } catch (e: CancellationException) {
                            throw e
                        } catch (_: Exception) {
                            message = "Unable to clear chat."
                        } finally {
                            busy = false
                        }
                    }
                }) { Text("Clear chat") }
            }
        )
    }

    Column(
        modifier = Modifier.fillMaxSize().testTag("offline_grim_screen")
            .windowInsetsPadding(WindowInsets.safeDrawing).imePadding().padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TextButton(onClick = exit, modifier = Modifier.testTag("offline_grim_exit")) { Text("Back") }
            if (exchanges.isNotEmpty()) TextButton(onClick = { clearDialog = true }, enabled = !busy) { Text("Clear chat") }
        }
        Text("Chat with Grim", style = MaterialTheme.typography.headlineMedium)
        Text("On-device text chat. No sign-in, cloud fallback, or journal access. Chat history is saved on this device.")
        Text(modelStatus.label)
        if (modelStatus != GrimModelStatus.READY && modelStatus != GrimModelStatus.CHECKING) {
            val download = modelStatus == GrimModelStatus.DOWNLOADABLE
            TextButton(enabled = !busy, onClick = {
                busy = true
                message = ""
                modelJob = scope.launch {
                    try {
                        if (download) {
                            modelStatus = GrimModelStatus.DOWNLOADING
                            engine.download()
                        }
                        modelStatus = engine.checkSafely()
                    } catch (e: CancellationException) {
                        modelStatus = GrimModelStatus.DOWNLOADING
                        throw e
                    } catch (_: Exception) {
                        modelStatus = GrimModelStatus.UNAVAILABLE
                        message = "Model download did not finish. Try again while online."
                    } finally {
                        busy = false
                    }
                }
            }) { Text(if (download) "Download model" else "Check again") }
        }
        if (busy && modelJob?.isActive == true) {
            TextButton(onClick = { modelJob?.cancel() }) { Text("Stop waiting for model") }
        }
        if (busy && replyJob?.isActive == true) {
            TextButton(onClick = { replyJob?.cancel(); message = "Reply cancelled. Your draft is still here." }) { Text("Cancel reply") }
        }
        LazyColumn(
            modifier = Modifier.weight(1f).fillMaxWidth(),
            reverseLayout = true,
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            items(exchanges.asReversed()) { turn ->
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("You: " + turn.message)
                    Text("Grim: " + turn.reply)
                }
            }
        }
        if (message.isNotBlank()) Text(message)
        OutlinedTextField(
            value = draft,
            onValueChange = { if (it.length <= GRIM_MESSAGE_LIMIT) draft = it },
            label = { Text("Message Grim") },
            enabled = !busy && loaded,
            maxLines = 3,
            modifier = Modifier.fillMaxWidth().testTag("offline_grim_input")
        )
        Button(
            enabled = !busy && loaded && draft.isNotBlank() && modelStatus == GrimModelStatus.READY,
            onClick = {
                val prompt = draft.trim()
                busy = true
                message = "Grim is thinking…"
                replyJob = scope.launch {
                    try {
                        val reply = withTimeoutOrNull(60_000) { engine.reply(exchanges, prompt) }
                            ?: error("Model timed out")
                        ensureActive()
                        val updated = (exchanges + GrimExchange(prompt, reply)).takeLast(GRIM_HISTORY_LIMIT)
                        history.save(updated)
                        exchanges = updated
                        draft = ""
                        message = ""
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        message = "No reply was saved. Your message is still here. Try again."
                    } finally {
                        busy = false
                    }
                }
            },
            modifier = Modifier.testTag("offline_grim_send")
        ) { Text("Send") }
    }
}

private suspend fun GrimEngine.checkSafely(): GrimModelStatus =
    try {
        withTimeoutOrNull(5_000) { status() } ?: GrimModelStatus.UNAVAILABLE
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        GrimModelStatus.UNAVAILABLE
    }
