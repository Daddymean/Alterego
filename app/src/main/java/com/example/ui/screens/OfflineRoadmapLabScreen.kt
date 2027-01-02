package com.example.ui.screens

import android.os.Build
import android.webkit.WebView
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.example.data.guard.SensitiveActionGuard
import com.example.data.npu.AotCacheManager
import com.example.data.npu.LiteRtRuntimeBridge
import com.example.data.npu.TensorNpuPolicy
import com.example.data.tts.BellbirdMingTtsEngine
import com.example.data.tts.BellbirdNativeBridge
import com.example.ui.portrait.OfflineWebGl2Portrait
import com.example.ui.portrait.PortraitStageSink
import com.example.util.TtsManager
import java.io.File
import kotlinx.coroutines.delay

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun OfflineRoadmapLabScreen(onExit: () -> Unit) {
    BackHandler(onBack = onExit)
    val context = LocalContext.current

    // 1. Offline-only TtsManager (zero cloud Gemini TTS calls)
    val ttsManager = remember(context) {
        TtsManager(context.applicationContext, cloudGeminiOptIn = false)
    }
    val bellbirdProbe = remember(context) {
        BellbirdMingTtsEngine(context.applicationContext)
    }
    DisposableEffect(ttsManager) {
        onDispose { ttsManager.shutdown() }
    }
    val isSpeaking by ttsManager.isSpeaking.collectAsState()

    // 2. Live WebGL2 Portrait state
    var mood by remember { mutableStateOf(OfflineWebGl2Portrait.Mood.IDLE) }
    var viseme by remember { mutableStateOf(OfflineWebGl2Portrait.Viseme.SILENT) }
    var blink by remember { mutableFloatStateOf(0f) }
    var gazeX by remember { mutableFloatStateOf(0f) }
    var speechEnergy by remember { mutableFloatStateOf(0.15f) }
    var sinkRef by remember { mutableStateOf<PortraitStageSink?>(null) }

    // Animate mouth visemes automatically while offline TTS is speaking
    var phaseTick by remember { mutableIntStateOf(0) }
    LaunchedEffect(isSpeaking) {
        if (isSpeaking) {
            mood = OfflineWebGl2Portrait.Mood.SPEAKING
            while (true) {
                phaseTick++
                speechEnergy = if (phaseTick % 2 == 0) 0.78f else 0.42f
                viseme = OfflineWebGl2Portrait.deriveViseme(speechEnergy, phaseTick)
                delay(140L)
            }
        } else if (mood == OfflineWebGl2Portrait.Mood.SPEAKING) {
            mood = OfflineWebGl2Portrait.Mood.IDLE
            viseme = OfflineWebGl2Portrait.Viseme.SILENT
            speechEnergy = 0.0f
        }
    }

    val portraitState = OfflineWebGl2Portrait.PortraitFrameState(
        mood = mood,
        viseme = viseme,
        speechEnergy = speechEnergy,
        blink = blink,
        gazeX = gazeX,
        gazeY = 0f
    )
    LaunchedEffect(portraitState, sinkRef) {
        sinkRef?.dispatchFrameState(OfflineWebGl2Portrait.toJsDispatchCall(portraitState))
    }

    // 3. Live Tensor G5 / LiteRT / Bellbird hardware probe
    val hardwareReport = remember(context) {
        val sdk = Build.VERSION.SDK_INT
        val soc = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            TensorNpuPolicy.currentSocModel()
        } else {
            Build.HARDWARE.orEmpty()
        }
        val nativeDir = File(context.applicationInfo.nativeLibraryDir)
        val hasCompiler = File(nativeDir, TensorNpuPolicy.GOOGLE_TENSOR_COMPILER_PLUGIN_LIB).isFile
        val hasDispatch = File(nativeDir, TensorNpuPolicy.GOOGLE_TENSOR_DISPATCH_LIB).isFile
        val dispatch = TensorNpuPolicy.resolveDispatch(
            socModel = soc,
            sdkInt = sdk,
            hasCompilerPlugin = hasCompiler,
            hasGpuOpenCl = true
        )
        val runtime = LiteRtRuntimeBridge.probeAvailability(sdk)
        val aotDir = AotCacheManager.targetDir(context.noBackupFilesDir, "parakeet_tdt_0_6b_v3")
        buildString {
            appendLine("Device: ${Build.MANUFACTURER} ${Build.MODEL} (SDK $sdk)")
            appendLine("SoC: ${soc.ifBlank { "unknown" }} -> ${dispatch.detectedSoc?.chipDisplayName ?: "Generic ARM64"}")
            appendLine("Tensor Dispatch Libs: dispatch=$hasDispatch, compiler=$hasCompiler")
            appendLine("Precompiled G5/G6 AoT: ${dispatch.usePrecompiledEncoder}")
            appendLine("Execution Order: ${dispatch.orderedFallbacks.joinToString(" -> ")}")
            appendLine("Policy: ${dispatch.reason}")
            appendLine("LiteRT 2.4.2 / LiteRT-LM 0.19.1: ${runtime.liteRtPresent} / ${runtime.liteRtLmPresent}")
            appendLine("Bellbird Rust JNI (arm64 16KB): loaded=${BellbirdNativeBridge.isLibraryLoaded}, .bbpack staged=${bellbirdProbe.isPackReady()}")
            append("AoT Cache Dir: ${aotDir.absolutePath}")
        }
    }

    // 4. Interactive Rurea SensitiveActionGuard probe state
    var probePkg by remember { mutableStateOf("com.android.chrome") }
    var probeLabel by remember { mutableStateOf("立\u200B即\u200C付 款") }
    var probeChargeCtx by remember { mutableStateOf("") }
    var probePassword by remember { mutableStateOf(false) }
    var probeStaleFp by remember { mutableStateOf(false) }
    var probeKind by remember { mutableStateOf(SensitiveActionGuard.ActionKind.TAP) }

    val verdictPair = remember(probePkg, probeLabel, probeChargeCtx, probePassword, probeStaleFp, probeKind) {
        val el = SensitiveActionGuard.ElementSignature(
            id = "n1",
            text = probeLabel,
            hintText = if (probePassword) "One-time verification code" else "",
            isPassword = probePassword,
            isClickable = true
        )
        val snap = SensitiveActionGuard.ScreenSnapshot(
            packageName = probePkg,
            containerContextText = probeChargeCtx.takeIf { it.isNotBlank() },
            elements = listOf(el)
        )
        val fp = snap.fingerprint()
        val publishedFp = if (probeStaleFp) "0".repeat(64) else fp
        val verdict = SensitiveActionGuard.evaluate(
            SensitiveActionGuard.ActionRequest(
                kind = probeKind,
                targetElementId = if (probeKind == SensitiveActionGuard.ActionKind.SCROLL) null else "n1",
                publishedFingerprint = publishedFp,
                liveScreen = snap,
                approvalMode = SensitiveActionGuard.ApprovalMode.BALANCED
            )
        )
        verdict to fp.take(16)
    }

    LaunchedEffect(verdictPair.first.tier) {
        if (!isSpeaking && verdictPair.first.isHardDenied) {
            mood = OfflineWebGl2Portrait.Mood.GUARD_HOLD
        }
    }

    Surface(
        modifier = Modifier
            .fillMaxSize()
            .windowInsetsPadding(WindowInsets.safeDrawing)
            .testTag("offline_roadmap_lab_screen")
    ) {
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Cross-Project Roadmap Lab",
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = "Waves 2A, 3 & 4B — 100% On-Device / Zero-Cloud Diagnostics",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    TextButton(onClick = onExit, modifier = Modifier.testTag("offline_roadmap_lab_exit")) {
                        Text("Back")
                    }
                }
            }

            // Card 1: Offline WebGL2 Companion Portrait
            item {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(20.dp),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh)
                ) {
                    Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text(
                            text = "1. Offline WebGL2 Companion Portrait (Rurea Wave 4B)",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = "Zero-network WebView sandbox (blockNetworkLoads=true, CSP connect-src 'none')",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(210.dp)
                                .clip(RoundedCornerShape(16.dp))
                                .background(Color(0xFF070B14)),
                            contentAlignment = Alignment.Center
                        ) {
                            AndroidView(
                                modifier = Modifier.fillMaxSize(),
                                factory = { ctx ->
                                    WebView(ctx).apply {
                                        setBackgroundColor(android.graphics.Color.TRANSPARENT)
                                        sinkRef = OfflineWebGl2Portrait.configureIsolatedWebView(this)
                                        loadUrl(OfflineWebGl2Portrait.ASSET_URL)
                                    }
                                },
                                update = { _ ->
                                    sinkRef?.dispatchFrameState(OfflineWebGl2Portrait.toJsDispatchCall(portraitState))
                                }
                            )
                        }

                        Text("Mood:", style = MaterialTheme.typography.labelMedium)
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            OfflineWebGl2Portrait.Mood.entries.forEach { m ->
                                FilterChip(
                                    selected = mood == m,
                                    onClick = { mood = m },
                                    label = { Text(m.wireName) }
                                )
                            }
                        }

                        Text("Viseme & Gaze:", style = MaterialTheme.typography.labelMedium)
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            OfflineWebGl2Portrait.Viseme.entries.forEach { v ->
                                FilterChip(
                                    selected = viseme == v,
                                    onClick = {
                                        viseme = v
                                        speechEnergy = if (v == OfflineWebGl2Portrait.Viseme.SILENT) 0f else 0.7f
                                    },
                                    label = { Text("viseme:${v.wireName}") }
                                )
                            }
                            FilterChip(
                                selected = blink > 0.5f,
                                onClick = { blink = if (blink > 0.5f) 0f else 1f },
                                label = { Text("Blink") }
                            )
                            FilterChip(
                                selected = gazeX != 0f,
                                onClick = {
                                    gazeX = when {
                                        gazeX < 0f -> 0.65f
                                        gazeX > 0f -> 0f
                                        else -> -0.65f
                                    }
                                },
                                label = { Text("Gaze (${String.format("%.1f", gazeX)})") }
                            )
                        }
                    }
                }
            }

            // Card 2: Tensor G5 NPU & Bellbird Offline TTS
            item {
                var sampleSpeech by remember {
                    mutableStateOf("Alterego offline voice check. Zero cloud calls, Bellbird NPU bridge ready.")
                }
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(20.dp),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer)
                ) {
                    Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text(
                            text = "2. Tensor G5 LiteRT NPU & Bellbird Offline TTS (Wave 2A)",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold
                        )
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = MaterialTheme.colorScheme.surfaceVariant,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                text = hardwareReport,
                                style = MaterialTheme.typography.bodySmall,
                                fontFamily = FontFamily.Monospace,
                                modifier = Modifier.padding(12.dp)
                            )
                        }
                        OutlinedTextField(
                            value = sampleSpeech,
                            onValueChange = { sampleSpeech = it },
                            label = { Text("Offline TTS utterance (Bellbird .bbpack -> System fallback)") },
                            modifier = Modifier.fillMaxWidth()
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            Button(
                                onClick = { ttsManager.speak(sampleSpeech) }
                            ) {
                                Text(if (isSpeaking) "Speaking Offline…" else "Speak Offline")
                            }
                            OutlinedButton(onClick = { ttsManager.stop() }) {
                                Text("Stop")
                            }
                        }
                    }
                }
            }

            // Card 3: Rurea SensitiveActionGuard & ScreenSnapshotGuard
            item {
                val (verdict, fpShort) = verdictPair
                val badgeColor = when (verdict.tier) {
                    SensitiveActionGuard.Tier.HARD_DENY -> Color(0xFFB91C1C)
                    SensitiveActionGuard.Tier.REQUIRE_CONFIRMATION -> Color(0xFFB45309)
                    SensitiveActionGuard.Tier.AUTONOMOUS -> Color(0xFF047857)
                }
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(20.dp),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer)
                ) {
                    Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text(
                            text = "3. Payment/Password Action Guardrails (Rurea Wave 4B)",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold
                        )
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            FilterChip(
                                selected = false,
                                onClick = {
                                    probePkg = "com.google.android.apps.walletnfcrel"
                                    probeLabel = "Continue"
                                    probeChargeCtx = ""
                                    probePassword = false
                                    probeStaleFp = false
                                    probeKind = SensitiveActionGuard.ActionKind.TAP
                                },
                                label = { Text("Google Wallet") }
                            )
                            FilterChip(
                                selected = false,
                                onClick = {
                                    probePkg = "com.android.chrome"
                                    probeLabel = "立\u200B即\u200C付 款"
                                    probeChargeCtx = ""
                                    probePassword = false
                                    probeStaleFp = false
                                    probeKind = SensitiveActionGuard.ActionKind.TAP
                                },
                                label = { Text("Zero-Width 立即付款") }
                            )
                            FilterChip(
                                selected = false,
                                onClick = {
                                    probePkg = "com.android.chrome"
                                    probeLabel = "P a y   N o w"
                                    probeChargeCtx = ""
                                    probePassword = false
                                    probeStaleFp = false
                                    probeKind = SensitiveActionGuard.ActionKind.TAP
                                },
                                label = { Text("Spaced Pay Now") }
                            )
                            FilterChip(
                                selected = false,
                                onClick = {
                                    probePkg = "com.android.chrome"
                                    probeLabel = "Next"
                                    probeChargeCtx = "Order total due: $99.00"
                                    probePassword = false
                                    probeStaleFp = false
                                    probeKind = SensitiveActionGuard.ActionKind.TAP
                                },
                                label = { Text("Form Charge $99") }
                            )
                            FilterChip(
                                selected = false,
                                onClick = {
                                    probePkg = "org.wikipedia"
                                    probeLabel = "OTP"
                                    probeChargeCtx = ""
                                    probePassword = true
                                    probeStaleFp = false
                                    probeKind = SensitiveActionGuard.ActionKind.TYPE_TEXT
                                },
                                label = { Text("Password/OTP") }
                            )
                            FilterChip(
                                selected = false,
                                onClick = {
                                    probePkg = "org.wikipedia"
                                    probeLabel = "Article link"
                                    probeChargeCtx = ""
                                    probePassword = false
                                    probeStaleFp = true
                                    probeKind = SensitiveActionGuard.ActionKind.TAP
                                },
                                label = { Text("Stale SHA-256") }
                            )
                            FilterChip(
                                selected = false,
                                onClick = {
                                    probePkg = "org.wikipedia"
                                    probeLabel = "Read more"
                                    probeChargeCtx = ""
                                    probePassword = false
                                    probeStaleFp = false
                                    probeKind = SensitiveActionGuard.ActionKind.SCROLL
                                },
                                label = { Text("Safe Scroll") }
                            )
                        }

                        OutlinedTextField(
                            value = probePkg,
                            onValueChange = { probePkg = it },
                            label = { Text("Simulated Foreground Package") },
                            modifier = Modifier.fillMaxWidth()
                        )
                        OutlinedTextField(
                            value = probeLabel,
                            onValueChange = { probeLabel = it },
                            label = { Text("Target Button / Element Label") },
                            modifier = Modifier.fillMaxWidth()
                        )

                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = badgeColor.copy(alpha = 0.16f),
                            border = BorderStroke(1.dp, badgeColor),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text(
                                    text = "Verdict: ${verdict.tier} [${verdict.code}]",
                                    fontWeight = FontWeight.Bold,
                                    color = badgeColor
                                )
                                Text(
                                    text = verdict.reason,
                                    style = MaterialTheme.typography.bodySmall
                                )
                                Text(
                                    text = "Snapshot SHA-256 prefix: $fpShort… (stale=$probeStaleFp)",
                                    style = MaterialTheme.typography.labelSmall,
                                    fontFamily = FontFamily.Monospace
                                )
                            }
                        }
                    }
                }
            }

            // Card 4: Watch ESP32-S3 Stack Summary
            item {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(20.dp),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer)
                ) {
                    Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(
                            text = "4. Waveshare ESP32-S3-Touch-AMOLED-2.06 Watch Stack (Waves 3 & 4B)",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = "• BLE-only default (LE SC single-bond + NVS scope-hold); Wi-Fi WebRTC & Slate direct push gated =n\n" +
                                "• Downlink 7b6a0003: 0xC1 Companion HUD + 0xC2 Slate JSON-to-LVGL 410×502 cards\n" +
                                "• Audio: ES7210/ES8311 + Apache-2.0 micro-opus BuzzLink + 0xA1 86B IMA ADPCM & 8-sector Voice Dial\n" +
                                "• Face: 8-pose 410×502 Deskbot morphing + QMI8658 IMU tilt float & Sylkron AMOLED dim-clock",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }

            item { Spacer(modifier = Modifier.height(16.dp)) }
        }
    }
}
