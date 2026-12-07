package com.example.ui.screens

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

    BackHandler(enabled = true) { if (!saving) onExit() }

    LazyColumn(
        modifier = Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing)
            .padding(horizontal = 20.dp).testTag("offline_journal_screen"),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Offline journal", style = MaterialTheme.typography.headlineMedium)
                Text("Device-local, separate from signed-in records. No AI, cloud backup or overlay in this mode. Database-level encryption is not enabled.")
                OutlinedButton(onClick = onExit, enabled = !saving, modifier = Modifier.testTag("offline_journal_exit")) {
                    Text("Return to sign-in")
                }
                OutlinedTextField(value = title, onValueChange = { title = it }, label = { Text("Title") },
                    enabled = !saving, modifier = Modifier.fillMaxWidth().testTag("offline_journal_title"))
                OutlinedTextField(value = body, onValueChange = { body = it }, label = { Text("Reflection") },
                    enabled = !saving, minLines = 4, modifier = Modifier.fillMaxWidth().testTag("offline_journal_body"))
                Button(enabled = body.isNotBlank() && !saving, onClick = {
                    saving = true
                    status = ""
                    scope.launch {
                        try {
                            store.save(title, body)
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
                }, modifier = Modifier.testTag("offline_journal_save")) { Text("Save reflection") }
                if (status.isNotEmpty()) Text(status, modifier = Modifier.testTag("offline_journal_status"))
                Text("Saved reflections", style = MaterialTheme.typography.titleLarge)
            }
        }
        items(entries, key = { it.id }) { entry ->
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(entry.title, style = MaterialTheme.typography.titleMedium)
                    Text(entry.content)
                }
            }
        }
    }
}
