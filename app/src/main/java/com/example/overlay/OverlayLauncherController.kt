package com.example.overlay

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Layers
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.R

data class OverlayControlState(
    val isOverlayRunning: Boolean,
    val onToggleOverlay: () -> Unit
)

/**
 * Coordinates the SYSTEM_ALERT_WINDOW, RECORD_AUDIO, and POST_NOTIFICATIONS permission flow
 * and starts/stops [PersonaOverlayService] cleanly from Jetpack Compose.
 */
@Composable
fun rememberOverlayController(personaName: String): OverlayControlState {
    val context = LocalContext.current
    val isRunning by PersonaOverlayService.isRunning.collectAsStateWithLifecycle()

    var showOverlayPermissionDialog by remember { mutableStateOf(false) }
    var awaitingOverlaySettingsReturn by remember { mutableStateOf(false) }

    val startOverlayService: () -> Unit = remember(context) {
        {
            if (PersonaOverlayService.canDrawOverlays(context)) {
                PersonaOverlayService.start(context)
            }
        }
    }

    val runtimePermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) { _ ->
        // Launch overlay immediately after runtime prompt completes;
        // voice recognition gracefully checks RECORD_AUDIO when the user taps the persona.
        startOverlayService()
    }

    val requestPermissionsAndStart: () -> Unit = remember(context, runtimePermissionLauncher, startOverlayService) {
        {
            val missingPermissions = buildList {
                if (ContextCompat.checkSelfPermission(
                        context,
                        Manifest.permission.RECORD_AUDIO
                    ) != PackageManager.PERMISSION_GRANTED
                ) {
                    add(Manifest.permission.RECORD_AUDIO)
                }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                    ContextCompat.checkSelfPermission(
                        context,
                        Manifest.permission.POST_NOTIFICATIONS
                    ) != PackageManager.PERMISSION_GRANTED
                ) {
                    add(Manifest.permission.POST_NOTIFICATIONS)
                }
            }

            if (missingPermissions.isNotEmpty()) {
                runtimePermissionLauncher.launch(missingPermissions.toTypedArray())
            } else {
                startOverlayService()
            }
        }
    }

    // Automatically launch once the user grants "Display over other apps" and returns to the app
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        if (awaitingOverlaySettingsReturn) {
            awaitingOverlaySettingsReturn = false
            if (PersonaOverlayService.canDrawOverlays(context)) {
                showOverlayPermissionDialog = false
                requestPermissionsAndStart()
            }
        }
    }

    val onToggleOverlay: () -> Unit = remember(isRunning, context, requestPermissionsAndStart) {
        {
            if (isRunning) {
                PersonaOverlayService.stop(context)
            } else if (!PersonaOverlayService.canDrawOverlays(context)) {
                showOverlayPermissionDialog = true
            } else {
                requestPermissionsAndStart()
            }
        }
    }

    if (showOverlayPermissionDialog) {
        AlertDialog(
            onDismissRequest = { showOverlayPermissionDialog = false },
            icon = {
                Icon(
                    imageVector = Icons.Filled.Layers,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(28.dp)
                )
            },
            title = {
                Text(
                    text = stringResource(R.string.overlay_permission_title, personaName),
                    style = MaterialTheme.typography.titleLarge
                )
            },
            text = {
                Text(
                    text = stringResource(R.string.overlay_permission_body, personaName),
                    style = MaterialTheme.typography.bodyMedium
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        showOverlayPermissionDialog = false
                        awaitingOverlaySettingsReturn = true
                        context.startActivity(
                            PersonaOverlayService.createOverlayPermissionIntent(context)
                        )
                    },
                    modifier = Modifier.testTag("overlay_permission_allow_button")
                ) {
                    Text(stringResource(R.string.overlay_permission_confirm))
                }
            },
            dismissButton = {
                TextButton(
                    onClick = { showOverlayPermissionDialog = false },
                    modifier = Modifier.testTag("overlay_permission_cancel_button")
                ) {
                    Text(stringResource(R.string.overlay_permission_cancel))
                }
            }
        )
    }

    return OverlayControlState(
        isOverlayRunning = isRunning,
        onToggleOverlay = onToggleOverlay
    )
}
