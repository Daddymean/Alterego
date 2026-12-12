package com.example.ui.screens

import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.imePadding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.TextButton
import java.text.DateFormat
import java.util.Date
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.example.data.database.OfflineJournalStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@Composable
internal fun OfflineJournalScreen(onExit: () -> Unit) {
    val context = LocalContext.current.applicationContext
    val store = remember(context) { OfflineJournalStore.getInstance(context) }
    val entries by store.entries.collectAsState(initial = emptyList())
    val scope = rememberCoroutineScope()
    var title by rememberSaveable { mutableStateOf("") }
    var body by rememberSaveable { mutableStateOf("") }
    var status by remember { mutableStateOf("") }
    var saving by remember { mutableStateOf(false) }

    val list = rememberLazyListState()
    var query by rememberSaveable { mutableStateOf("") }
    var editing by rememberSaveable { mutableStateOf<Int?>(null) }
    var deleting by remember { mutableStateOf<Int?>(null) }
    var discarding by rememberSaveable { mutableStateOf(false) }
    val hasDraft = title.isNotEmpty() || body.isNotEmpty() || editing != null
    val exit: () -> Unit = { if (hasDraft) discarding = true else onExit() }
    val visible = remember(entries, query) {
        val term = query.trim()
        if (term.isEmpty()) entries else entries.filter {
            it.title.contains(term, ignoreCase = true) || it.content.contains(term, ignoreCase = true)
        }
    }
    val dateFormat = remember { DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT) }

    BackHandler { if (!saving) exit() }

    if (discarding) {
        AlertDialog(
            onDismissRequest = { discarding = false },
            title = { Text("Discard unsaved changes?") },
            text = { Text("Leaving will lose this draft. Saved reflections stay on this device.") },
            dismissButton = { TextButton(onClick = { discarding = false }) { Text("Keep writing") } },
            confirmButton = { TextButton(onClick = onExit) { Text("Discard and leave") } }
        )
    }
    deleting?.let { id ->
        AlertDialog(
            onDismissRequest = { deleting = null },
            title = { Text("Delete this reflection?") },
            text = { Text("This removes the saved entry from this device and cannot be undone.") },
            dismissButton = { TextButton(onClick = { deleting = null }) { Text("Cancel") } },
            confirmButton = {
                TextButton(onClick = {
                    deleting = null
                    saving = true
                    scope.launch {
                        try {
                            store.delete(id)
                            status = "Reflection deleted."
                        } catch (e: CancellationException) {
                            throw e
                        } catch (_: Exception) {
                            status = "Could not delete the reflection."
                        } finally {
                            saving = false
                        }
                        list.scrollToItem(0)
                    }
                }) { Text("Delete permanently") }
            }
        )
    }

    LazyColumn(
        state = list,
        modifier = Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing).imePadding()
            .padding(horizontal = 20.dp).testTag("offline_journal_screen"),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Offline journal", style = MaterialTheme.typography.headlineMedium)
                Text("Device-local, separate from signed-in records. No AI, cloud backup or overlay in this mode. Database-level encryption is not enabled.")
                OutlinedButton(onClick = exit, enabled = !saving, modifier = Modifier.testTag("offline_journal_exit")) {
                    Text("Back")
                }
                OutlinedTextField(value = title, onValueChange = { title = it; status = "" }, maxLines = 2, label = { Text("Title") },
                    enabled = !saving, modifier = Modifier.fillMaxWidth().testTag("offline_journal_title"))
                OutlinedTextField(value = body, onValueChange = { body = it; status = "" }, maxLines = 8, label = { Text("Reflection") },
                    enabled = !saving, minLines = 4, modifier = Modifier.fillMaxWidth().testTag("offline_journal_body"))
                Button(enabled = body.isNotBlank() && !saving, onClick = {
                    saving = true
                    status = ""
                    scope.launch {
                        try {
                            val id = editing
                            if (id == null) store.save(title, body) else store.update(id, title, body)
                            editing = null
                            title = ""
                            body = ""
                            status = "Saved on this device."
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            status = "Could not save. Your draft is still here."
                        } finally {
                            saving = false
                        }
                    }
                }, modifier = Modifier.testTag("offline_journal_save")) { Text(if (editing == null) "Save reflection" else "Save changes") }
                if (editing != null) {
                    TextButton(enabled = !saving, onClick = {
                        editing = null
                        title = ""
                        body = ""
                        status = "Changes discarded."
                    }) { Text("Discard edits") }
                }
                if (status.isNotEmpty()) Text(status, modifier = Modifier.testTag("offline_journal_status"))
                Text("Saved reflections", style = MaterialTheme.typography.titleLarge)
                if (entries.isNotEmpty() || query.isNotEmpty()) {
                    OutlinedTextField(
                        value = query, onValueChange = { query = it }, singleLine = true,
                        label = { Text("Search titles and reflections") },
                        modifier = Modifier.fillMaxWidth().testTag("offline_journal_search")
                    )
                    if (visible.isEmpty()) Text("No matching reflections.")
                    if (hasDraft) Text("Save or discard your draft before editing another entry.")
                }
            }
        }
        items(visible, key = { it.id }) { entry ->
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(entry.title, style = MaterialTheme.typography.titleMedium)
                    Text(dateFormat.format(Date(entry.timestamp)), style = MaterialTheme.typography.bodySmall)
                    Text(entry.content)
                    Row {
                        TextButton(enabled = !saving && !hasDraft, onClick = {
                            editing = entry.id
                            title = entry.title
                            body = entry.content
                            status = ""
                            scope.launch { list.scrollToItem(0) }
                        }) { Text("Edit") }
                        TextButton(enabled = !saving && editing != entry.id, onClick = {
                            deleting = entry.id
                        }) { Text("Delete") }
                    }
                }
            }
        }
    }
}
