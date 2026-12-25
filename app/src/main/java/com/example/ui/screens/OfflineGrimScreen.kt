package com.example.ui.screens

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
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.selection.SelectionContainer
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.heightIn
import com.example.data.grim.GrimPerformance
import com.example.data.grim.GrimStep
import com.example.data.grim.GrimContextOverflow
import com.example.data.grim.GrimReviewNeedsContext
import com.example.data.grim.preferenceDraft
import com.example.data.grim.GrimMemoryResult
import com.example.data.grim.GrimRecall
import com.example.data.grim.GrimCommand
import com.example.data.grim.GrimReplyGate
import com.example.data.grim.GrimEngine
import com.example.data.grim.GrimExchange
import com.example.data.grim.GrimModelStatus
import com.example.data.grim.createGrimEngine
import android.content.Context
import android.net.Uri
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.RequiresApi
import com.example.data.grim.AndroidOfflineVoiceDictationBridge
import com.example.data.grim.GrimActiveStores
import com.example.data.grim.GrimArchiveSummary
import com.example.data.grim.GrimFullStackBundle
import com.example.data.grim.GrimSomaticBridge
import com.example.data.grim.GrimSomaticCue
import com.example.data.grim.GrimSoulDeltaSummary
import com.example.data.grim.GrimSourcingSignal
import com.example.data.grim.GrimSovereignSoul
import com.example.data.grim.GrimVoiceDictationBridge
import com.example.data.grim.UriGrimDestination
import com.example.data.grim.grimLocalCommand
import com.example.data.grim.openGrimActiveStores
import androidx.compose.foundation.BorderStroke
import androidx.compose.material3.Surface
import androidx.compose.ui.graphics.Color
import java.util.Arrays
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

internal interface GrimRecoveryUiBridge {
    suspend fun exportShamirBundle(): GrimFullStackBundle
    suspend fun restoreShamirBundle(shares: List<String>): GrimArchiveSummary
    suspend fun exportDelta(sinceSeq: Long, passphrase: CharArray): GrimSoulDeltaSummary
    suspend fun importDelta(passphrase: CharArray): Int
}

@RequiresApi(Build.VERSION_CODES.O)
private fun createAndroidRecoveryUiBridge(
    context: Context,
    stores: GrimActiveStores,
    launchSave: (String, CompletableDeferred<Uri?>) -> Unit,
    launchOpen: (CompletableDeferred<Uri?>) -> Unit,
): GrimRecoveryUiBridge = object : GrimRecoveryUiBridge {
    private suspend fun pickSaveUri(suggestedName: String): Uri {
        val deferred = CompletableDeferred<Uri?>()
        launchSave(suggestedName, deferred)
        return deferred.await() ?: throw CancellationException("Backup destination cancelled.")
    }

    private suspend fun pickOpenUri(): Uri {
        val deferred = CompletableDeferred<Uri?>()
        launchOpen(deferred)
        return deferred.await() ?: throw CancellationException("Restore file selection cancelled.")
    }

    override suspend fun exportShamirBundle(): GrimFullStackBundle {
        val uri = pickSaveUri("grim_fullstack_backup.grimarc")
        val dest = UriGrimDestination(context.contentResolver, uri)
        return withContext(Dispatchers.IO) {
            stores.exportFullStackShamirTo(dest)
        }
    }

    override suspend fun restoreShamirBundle(shares: List<String>): GrimArchiveSummary {
        val uri = pickOpenUri()
        val dest = UriGrimDestination(context.contentResolver, uri)
        return withContext(Dispatchers.IO) {
            stores.restoreFullStackShamirFrom(dest, shares)
        }
    }

    override suspend fun exportDelta(sinceSeq: Long, passphrase: CharArray): GrimSoulDeltaSummary {
        return try {
            val uri = pickSaveUri("grim_soul_delta.grimsync")
            val dest = UriGrimDestination(context.contentResolver, uri)
            withContext(Dispatchers.IO) {
                stores.exportSoulDeltaTo(dest, sinceSeq, passphrase)
            }
        } finally {
            Arrays.fill(passphrase, '\u0000')
        }
    }

    override suspend fun importDelta(passphrase: CharArray): Int {
        return try {
            val uri = pickOpenUri()
            val dest = UriGrimDestination(context.contentResolver, uri)
            withContext(Dispatchers.IO) {
                stores.importSoulDeltaFrom(dest, passphrase)
            }
        } finally {
            Arrays.fill(passphrase, '\u0000')
        }
    }
}

@Composable
internal fun OfflineGrimScreen(onExit: () -> Unit) {
    val context = LocalContext.current.applicationContext
    var opened by remember { mutableStateOf<Result<GrimActiveStores>?>(null) }
    LaunchedEffect(Unit) {
        opened = try {
            withContext(Dispatchers.IO) { Result.success(openGrimActiveStores(context)) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }
    val stores = opened?.getOrNull()
    if (stores == null) {
        GrimStorageUnavailable(
            onExit,
            opened?.exceptionOrNull()?.message ?: "Opening encrypted local storage…"
        )
        return
    }
    val history = stores.history
    val memory = stores.memory
    val engine = remember { createGrimEngine() }
    val bridgeScope = rememberCoroutineScope()
    var pendingSaveUri by remember { mutableStateOf<CompletableDeferred<Uri?>?>(null) }
    var pendingOpenUri by remember { mutableStateOf<CompletableDeferred<Uri?>?>(null) }
    val createDocLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/octet-stream")
    ) { uri ->
        pendingSaveUri?.complete(uri)
        pendingSaveUri = null
    }
    val openDocLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        pendingOpenUri?.complete(uri)
        pendingOpenUri = null
    }
    val voiceBridge = remember(context) { AndroidOfflineVoiceDictationBridge(context) }
    DisposableEffect(voiceBridge) {
        onDispose { voiceBridge.stopListening() }
    }
    val recoveryBridge: GrimRecoveryUiBridge? = remember(context, stores, createDocLauncher, openDocLauncher) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            createAndroidRecoveryUiBridge(
                context = context,
                stores = stores,
                launchSave = { suggestedName, deferred ->
                    pendingSaveUri = deferred
                    createDocLauncher.launch(suggestedName)
                },
                launchOpen = { deferred ->
                    pendingOpenUri = deferred
                    openDocLauncher.launch(arrayOf("application/octet-stream", "*/*"))
                },
            )
        } else {
            null
        }
    }
    DisposableEffect(context) {
        val coordinator = com.example.data.companion.GrimWatchBridgeCoordinator.session
        coordinator.attachAndroidLinkFactory { gate, allowlist, onDecision ->
            com.example.data.companion.AndroidWatchBleLinkAdapter(
                context = context,
                gate = gate,
                allowlist = allowlist,
                scope = bridgeScope,
                onGateDecision = onDecision,
            )
        }
        onDispose { coordinator.detachAndroidLinkFactory() }
    }
    val dependencies = remember(history, memory, engine, recoveryBridge, voiceBridge) {
        GrimScreenDependencies(
            engine = engine,
            loadHistory = history::load,
            saveHistory = history::save,
            recall = memory::recall,
            runMemoryCommand = memory::execute,
            companionBridge = com.example.data.companion.GrimWatchBridgeCoordinator.session,
            recoveryBridge = recoveryBridge,
            voiceBridge = voiceBridge,
        )
    }
    OfflineGrimScreen(dependencies, onExit)
}

internal interface GrimCompanionUiBridge {
    fun bindCancelHandler(onCancel: () -> Unit) {}
    fun unbindCancelHandler() {}
    fun onTurnStarted() {}
    fun onTurnCommitted(turnSeq: Long, reply: String) {}
}

// The Android UI test supplies synthetic history, notes and inference here;
// production and replay then use the same submit, cancel, save and display path.
internal data class GrimScreenDependencies(
    val engine: GrimEngine,
    val loadHistory: suspend () -> List<GrimExchange>,
    val saveHistory: suspend (List<GrimExchange>) -> Unit,
    val recall: suspend (String) -> GrimRecall,
    val runMemoryCommand: suspend (String) -> GrimMemoryResult,
    val companionBridge: GrimCompanionUiBridge? = null,
    val recoveryBridge: GrimRecoveryUiBridge? = null,
    val voiceBridge: GrimVoiceDictationBridge? = null,
)

@Composable
internal fun OfflineGrimScreen(dependencies: GrimScreenDependencies, onExit: () -> Unit) {
    val engine = dependencies.engine
    DisposableEffect(engine) { onDispose { runCatching { engine.close() } } }
    val scope = rememberCoroutineScope()
    var exchanges by remember { mutableStateOf(emptyList<GrimExchange>()) }
    var activeSignal by remember { mutableStateOf<GrimSourcingSignal?>(null) }
    DisposableEffect(Unit) {
        val listener: (GrimSourcingSignal) -> Unit = { signal -> activeSignal = signal }
        GrimSomaticBridge.subscribe(listener)
        onDispose { GrimSomaticBridge.unsubscribe(listener) }
    }
    val list = rememberLazyListState()
    var readFailed by remember { mutableStateOf(false) }
    var reload by remember { mutableStateOf(0) }
    var discarding by rememberSaveable { mutableStateOf(false) }
    var committing by remember { mutableStateOf(false) }
    var loaded by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var draft by rememberSaveable { mutableStateOf("") }
    var clearDialog by rememberSaveable { mutableStateOf(false) }
    var vaultDialog by rememberSaveable { mutableStateOf(false) }
    var sharesInput by rememberSaveable { mutableStateOf("") }
    var syncSecretInput by rememberSaveable { mutableStateOf("") }
    var syncSinceInput by rememberSaveable { mutableStateOf("0") }
    var displayedShamirShares by remember { mutableStateOf<List<String>?>(null) }
    var listeningVoice by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf("") }
    var modelStatus by remember { mutableStateOf(GrimModelStatus.CHECKING) }

    LaunchedEffect(dependencies, reload) {
        readFailed = false
        message = ""
        val saved = try {
            dependencies.loadHistory()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            readFailed = true
            message = "Local chat could not be read. Nothing has been overwritten."
            null
        }
        if (saved != null) {
            exchanges = saved
            loaded = true
        }
    }

    var modelRequested by remember { mutableStateOf(false) }
    val command = remember(draft) { GrimCommand.parse(draft) }
    val fastPathCommand = remember(draft) { com.example.data.grim.GrimSpokenSourcingParser.toDeterministicCommand(draft) }
    val local = (draft.trimStart().startsWith('/') && draft.trim() != "/review") || fastPathCommand != null
    val needsModel = draft.isNotBlank() && !local
    LaunchedEffect(needsModel, modelRequested) {
        if (needsModel && !modelRequested) modelRequested = true
    }
    LaunchedEffect(engine, modelRequested) {
        if (modelRequested) modelStatus = engine.checkSafely()
    }

    var modelJob by remember { mutableStateOf<Job?>(null) }
    val gate = remember(dependencies) { GrimReplyGate() }
    var pending by remember { mutableStateOf<GrimReplyGate.Ticket?>(null) }
    var replyJob by remember { mutableStateOf<Job?>(null) }
    fun cancelReply() {
        if (committing) return
        pending?.let { gate.cancel(it) }
        replyJob?.cancel()
    }
    DisposableEffect(dependencies.companionBridge) {
        dependencies.companionBridge?.bindCancelHandler {
            if (!committing) {
                cancelReply()
                message = "Reply cancelled from watch. Your draft is still here."
            }
        }
        onDispose { dependencies.companionBridge?.unbindCancelHandler() }
    }
    val leave = {
        modelJob?.cancel()
        cancelReply()
        onExit()
    }
    val exit: () -> Unit = {
        if (!committing) {
            if (draft.isNotEmpty()) discarding = true else leave()
        }
    }
    BackHandler { exit() }

    if (discarding) {
        AlertDialog(
            onDismissRequest = { discarding = false },
            title = { Text("Discard this message?") },
            text = { Text("Leaving removes your draft and stops any pending reply.") },
            dismissButton = { TextButton(onClick = { discarding = false }) { Text("Stay") } },
            confirmButton = { TextButton(onClick = leave, enabled = !committing) { Text("Discard and leave") } }
        )
    }

    if (clearDialog) {
        AlertDialog(
            onDismissRequest = { clearDialog = false },
            title = { Text("Clear local Grim chat?") },
            text = { Text("This permanently removes saved chat history, including any unreadable messages. Saved memories and your journal stay intact. Use /forget topic to erase a memory.") },
            dismissButton = { TextButton(onClick = { clearDialog = false }) { Text("Cancel") } },
            confirmButton = {
                TextButton(onClick = {
                    clearDialog = false
                    busy = true
                    committing = true
                    scope.launch {
                        try {
                            dependencies.saveHistory(emptyList())
                            exchanges = emptyList()
                            loaded = true
                            readFailed = false
                            message = "Chat cleared."
                        } catch (e: CancellationException) {
                            throw e
                        } catch (_: Exception) {
                            message = "Unable to clear chat."
                        } finally {
                            committing = false
                            busy = false
                        }
                    }
                }) { Text("Clear chat") }
            }
        )
    }

    if (vaultDialog && dependencies.recoveryBridge != null) {
        val bridge = dependencies.recoveryBridge
        AlertDialog(
            onDismissRequest = { if (!busy) vaultDialog = false },
            modifier = Modifier.testTag("grim_vault_dialog"),
            title = { Text("Encrypted Vault & Sync") },
            text = {
                Column(
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        "Exports stay on content:// destinations you pick. Zero cloud upload.",
                        style = MaterialTheme.typography.bodySmall,
                    )
                    TextButton(
                        enabled = !busy,
                        modifier = Modifier.testTag("grim_vault_export_shamir"),
                        onClick = {
                            busy = true
                            scope.launch {
                                try {
                                    val bundle = bridge.exportShamirBundle()
                                    vaultDialog = false
                                    displayedShamirShares = bundle.shares
                                    message = "Exported full-stack backup (${bundle.summary.recordCount} records: ${bundle.soulRecordCount} Soul, ${bundle.compCount} comps, ${bundle.draftCount} drafts)."
                                } catch (e: CancellationException) {
                                    message = "Backup cancelled."
                                } catch (e: Exception) {
                                    message = e.message ?: "Could not export backup."
                                } finally {
                                    busy = false
                                }
                            }
                        },
                    ) { Text("Export 2-of-3 Shamir backup") }
                    OutlinedTextField(
                        value = sharesInput,
                        onValueChange = { sharesInput = it },
                        label = { Text("Paste 2+ GRIM1 share codes") },
                        maxLines = 4,
                        enabled = !busy,
                        modifier = Modifier.fillMaxWidth().testTag("grim_vault_shares_input"),
                    )
                    TextButton(
                        enabled = !busy && sharesInput.isNotBlank(),
                        modifier = Modifier.testTag("grim_vault_restore_shamir"),
                        onClick = {
                            val parsedShares = sharesInput.split(Regex("[\\s,]+")).filter { it.isNotBlank() }
                            busy = true
                            scope.launch {
                                try {
                                    val summary = bridge.restoreShamirBundle(parsedShares)
                                    sharesInput = ""
                                    vaultDialog = false
                                    try {
                                        exchanges = dependencies.loadHistory()
                                        loaded = true
                                        readFailed = false
                                    } catch (e: CancellationException) {
                                        throw e
                                    } catch (_: Exception) {
                                        readFailed = true
                                    }
                                    message = "Restored ${summary.recordCount} records (sha256 ${summary.recordsSha256.take(12)})."
                                } catch (e: CancellationException) {
                                    message = "Restore cancelled."
                                } catch (e: Exception) {
                                    message = e.message ?: "Could not restore backup."
                                } finally {
                                    busy = false
                                }
                            }
                        },
                    ) { Text("Restore from Shamir shares") }
                    OutlinedTextField(
                        value = syncSinceInput,
                        onValueChange = { syncSinceInput = it.filter(Char::isDigit).take(12) },
                        label = { Text("Delta since seq") },
                        singleLine = true,
                        enabled = !busy,
                        modifier = Modifier.fillMaxWidth().testTag("grim_vault_sync_since"),
                    )
                    OutlinedTextField(
                        value = syncSecretInput,
                        onValueChange = { syncSecretInput = it },
                        label = { Text("GRIMSYNC1 passphrase (12+ chars)") },
                        singleLine = true,
                        enabled = !busy,
                        modifier = Modifier.fillMaxWidth().testTag("grim_vault_sync_secret"),
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        TextButton(
                            enabled = !busy && syncSecretInput.length >= 12,
                            modifier = Modifier.testTag("grim_vault_export_delta"),
                            onClick = {
                                val since = syncSinceInput.toLongOrNull() ?: 0L
                                val secret = syncSecretInput.toCharArray()
                                syncSecretInput = ""
                                busy = true
                                scope.launch {
                                    try {
                                        val summary = bridge.exportDelta(since, secret)
                                        vaultDialog = false
                                        message = "Exported ${summary.exportedCount} delta record(s) (head #${summary.headSeq})."
                                    } catch (e: CancellationException) {
                                        message = "Delta export cancelled."
                                    } catch (e: Exception) {
                                        message = e.message ?: "Could not export delta."
                                    } finally {
                                        Arrays.fill(secret, '\u0000')
                                        busy = false
                                    }
                                }
                            },
                        ) { Text("Export delta") }
                        TextButton(
                            enabled = !busy && syncSecretInput.length >= 12,
                            modifier = Modifier.testTag("grim_vault_import_delta"),
                            onClick = {
                                val secret = syncSecretInput.toCharArray()
                                syncSecretInput = ""
                                busy = true
                                scope.launch {
                                    try {
                                        val imported = bridge.importDelta(secret)
                                        vaultDialog = false
                                        message = "Imported $imported new delta record(s)."
                                    } catch (e: CancellationException) {
                                        message = "Delta import cancelled."
                                    } catch (e: Exception) {
                                        message = e.message ?: "Could not import delta."
                                    } finally {
                                        Arrays.fill(secret, '\u0000')
                                        busy = false
                                    }
                                }
                            },
                        ) { Text("Import delta") }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { vaultDialog = false }, enabled = !busy) { Text("Close") }
            },
        )
    }

    displayedShamirShares?.let { shares ->
        AlertDialog(
            onDismissRequest = {},
            modifier = Modifier.testTag("grim_shamir_shares_dialog"),
            title = { Text("Record your 2-of-3 recovery shares") },
            text = {
                SelectionContainer {
                    Column(
                        modifier = Modifier.verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            "Store these shares separately offline. Any 2 restore the archive; they are not saved on this device.",
                            style = MaterialTheme.typography.bodySmall,
                        )
                        shares.forEachIndexed { idx, share ->
                            Text("Share ${idx + 1}: $share", style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(
                    modifier = Modifier.testTag("grim_shamir_shares_done"),
                    onClick = { displayedShamirShares = null },
                ) { Text("I recorded these shares") }
            },
        )
    }

    Column(
        modifier = Modifier.fillMaxSize().testTag("offline_grim_screen")
            .windowInsetsPadding(WindowInsets.safeDrawing).imePadding().padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TextButton(onClick = exit, enabled = !committing, modifier = Modifier.testTag("offline_grim_exit")) { Text("Back") }
            if (readFailed) TextButton(onClick = { reload++ }, enabled = !busy) { Text("Retry") }
            if (readFailed || exchanges.isNotEmpty()) TextButton(onClick = { clearDialog = true }, enabled = !busy) { Text("Clear chat") }
            if (dependencies.recoveryBridge != null) {
                TextButton(onClick = { vaultDialog = true }, enabled = !busy, modifier = Modifier.testTag("offline_grim_vault")) {
                    Text("Vault")
                }
            }
            val voice = dependencies.voiceBridge
            if (voice != null && voice.isAvailable) {
                TextButton(
                    enabled = !busy && loaded,
                    modifier = Modifier.testTag("offline_grim_voice"),
                    onClick = {
                        if (listeningVoice) {
                            voice.stopListening()
                            listeningVoice = false
                        } else {
                            listeningVoice = true
                            voice.startListening(
                                onTranscript = { polished ->
                                    listeningVoice = false
                                    draft = polished.take(GRIM_MESSAGE_LIMIT)
                                    message = "Voice draft ready. Review or tap Send."
                                },
                                onError = { err ->
                                    listeningVoice = false
                                    message = err
                                },
                            )
                        }
                    },
                ) { Text(if (listeningVoice) "Stop mic" else "Voice") }
            }
        }
        activeSignal?.let { signal ->
            val accent = when (signal.cue) {
                GrimSomaticCue.BUY -> Color(0xFF43A96E)
                GrimSomaticCue.NEGOTIATE -> Color(0xFFD6A11E)
                GrimSomaticCue.PASS -> Color(0xFFD64545)
                GrimSomaticCue.CAUTION -> Color(0xFF4299DC)
            }
            Surface(
                modifier = Modifier.fillMaxWidth().testTag("grim_somatic_banner"),
                shape = MaterialTheme.shapes.small,
                color = accent.copy(alpha = 0.14f),
                border = BorderStroke(1.dp, accent),
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(signal.hudLabel.ifBlank { signal.ceilingLabel }, style = MaterialTheme.typography.labelLarge, color = accent)
                        Text(signal.ceilingLabel, style = MaterialTheme.typography.bodySmall)
                    }
                    TextButton(
                        onClick = { message = grimLocalCommand("/draft confirm").orEmpty() },
                        modifier = Modifier.testTag("grim_somatic_stage_draft"),
                    ) { Text("Stage draft") }
                    TextButton(
                        onClick = { activeSignal = null },
                        modifier = Modifier.testTag("grim_somatic_dismiss"),
                    ) { Text("Dismiss") }
                }
            }
        }
        if (!modelRequested) {
            TextButton(onClick = { modelRequested = true }) { Text("Check on-device model") }
        } else if (modelStatus != GrimModelStatus.READY) Text(modelStatus.label)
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
        if (!committing && busy && replyJob?.isActive == true) {
            TextButton(onClick = {
                if (!committing) {
                    cancelReply()
                    message = "Reply cancelled. Your draft is still here."
                }
            }) { Text("Cancel reply") }
        }
        LazyColumn(
            state = list,
            modifier = Modifier.weight(1f).fillMaxWidth(),
            reverseLayout = true,
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            itemsIndexed(exchanges.asReversed()) { index, turn ->
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("You: " + turn.message)
                    SelectionContainer { Text("Grim: " + turn.reply) }
                    if (turn.memoryTopics.isNotEmpty()) {
                        Text("Notes supplied • " + turn.memoryTopics.joinToString(),
                            style = MaterialTheme.typography.bodySmall)
                    }
                    if (index == 0 && !busy && draft.isEmpty()) {
                        preferenceDraft(turn.message)?.let { suggestion ->
                            TextButton(onClick = {
                                draft = suggestion
                                message = "Edit before saving. The always topic applies to every chat when recall is on."
                            }) { Text("Review memory suggestion") }
                        }
                    }
                }
            }
            item {
                Text("Grim • On-device only. Chat and memories are encrypted on this device. No cloud upload or journal access. The latest $GRIM_HISTORY_LIMIT exchanges are saved here. Type /help for local commands.")
            }
        }
        if (message.isNotBlank()) {
            val scroll = rememberScrollState()
            LaunchedEffect(message) { scroll.scrollTo(0) }
            Text(message, modifier = Modifier.heightIn(max = 132.dp).verticalScroll(scroll))
        }
        OutlinedTextField(
            value = draft,
            onValueChange = {
                if (it.length <= GRIM_MESSAGE_LIMIT) {
                    draft = it
                    message = ""
                } else message = "Message too long. Limit: $GRIM_MESSAGE_LIMIT characters."
            },
            label = { Text("Message Grim (${draft.length}/$GRIM_MESSAGE_LIMIT)") },
            enabled = !busy && loaded,
            maxLines = 3,
            modifier = Modifier.fillMaxWidth().testTag("offline_grim_input")
        )
        Button(
            enabled = !busy && loaded && draft.isNotBlank() &&
                (local || modelStatus == GrimModelStatus.READY),
            onClick = send@{
                if (busy || !loaded || draft.isBlank()) return@send
                if (command != null) {
                    message = command.result(exchanges.size)
                    draft = ""
                    return@send
                }
                val prompt = draft.trim()
                // Exact arithmetic and deterministic natural-language fast-paths run in code: no model call, no history write.
                val localResult = grimLocalCommand(fastPathCommand ?: prompt)
                if (localResult != null) {
                    message = localResult
                    draft = ""
                    return@send
                }
                if (local) {
                    busy = true
                    committing = true
                    scope.launch {
                        try {
                            val result = dependencies.runMemoryCommand(prompt)
                            message = result.message
                            draft = result.draft
                        } catch (e: CancellationException) {
                            throw e
                        } catch (_: Exception) {
                            message = "Memory operation failed. Check /memory before retrying."
                        } finally {
                            committing = false
                            busy = false
                        }
                    }
                    return@send
                }
                val review = prompt == "/review"
                val subject = if (review) exchanges.lastOrNull { it.message != "/review" }?.message else prompt
                if (subject == null) {
                    message = "Send a question first so there is an answer to review."
                    return@send
                }
                busy = true
                message = if (review) "Reviewing and revising…" else "Grim is thinking…"
                val ticket = gate.begin()
                pending = ticket
                val history = exchanges
                dependencies.companionBridge?.onTurnStarted()
                replyJob = scope.launch {
                    try {
                        val (reply, topics) = withTimeoutOrNull(if (review) 120_000L else 60_000L) {
                            val notes = GrimPerformance.session.measure(GrimStep.MEMORY) { dependencies.recall(subject) }
                            engine.reply(history, prompt, notes.json) to notes.topics
                        }
                            ?: run {
                                message = "Grim timed out. Your draft is still here."
                                return@launch
                            }
                        ensureActive()
                        if (review && reply == history.last().reply) {
                            draft = ""
                            discarding = false
                            message = "Review found no change. " + GrimPerformance.session.report()
                            return@launch
                        }
                        val turn = GrimExchange(prompt, reply, topics)
                        val delivered = gate.deliver(
                            ticket, turn, history,
                            save = { updated ->
                                committing = true
                                message = "Saving reply…"
                                GrimPerformance.session.measure(GrimStep.SAVE) { dependencies.saveHistory(updated) }
                            },
                            publish = {
                                exchanges = it
                                GrimSovereignSoul.session.appendExchange(turn)
                                dependencies.companionBridge?.onTurnCommitted(ticket.sequence, reply)
                            },
                        )
                        if (!delivered) return@launch
                        discarding = false
                        draft = ""
                        message = if (review) "Most elapsed time: ${GrimPerformance.session.slowest()}. Use /stats for details." else ""
                        scope.launch { list.scrollToItem(0) }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: GrimReviewNeedsContext) {
                        message = "Grim needs the original facts to review this. Restate the relevant details in chat, then try again."
                    } catch (_: GrimContextOverflow) {
                        message = if (review) "The answer and its source details don’t fit the model window. Restate the key facts and ask for a shorter answer."
                        else "This request exceeds the model window. Shorten it or pause notes with /memory off."
                    } catch (_: Exception) {
                        message = if (committing) "Could not save the reply. Your draft is still here."
                        else "No reply received. Your draft is still here. Try again."
                        if (!committing) modelStatus = engine.checkSafely()
                    } finally {
                        gate.cancel(ticket)
                        if (pending === ticket) {
                            pending = null
                            committing = false
                            busy = false
                        }
                    }
                }
            },
            modifier = Modifier.testTag("offline_grim_send")
        ) { Text(if (local) "Run locally" else "Send") }
    }
}

@Composable
private fun GrimStorageUnavailable(onExit: () -> Unit, detail: String?) {
    Column(
        modifier = Modifier.fillMaxSize().testTag("offline_grim_screen")
            .windowInsetsPadding(WindowInsets.safeDrawing).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        TextButton(onClick = onExit, modifier = Modifier.testTag("offline_grim_exit")) { Text("Back") }
        Text(detail ?: "Encrypted local storage is unavailable. Existing memories were not changed.")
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
