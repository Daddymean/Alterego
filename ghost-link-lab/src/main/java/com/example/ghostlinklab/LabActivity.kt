package com.example.ghostlinklab

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.app.AlertDialog
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothDevice
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanFilter
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.os.ParcelUuid
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.provider.Settings
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import com.example.data.companion.CompanionAction
import com.example.data.companion.CompanionGate
import com.example.data.companion.ble.AndroidCompanionBleTransport
import com.example.data.companion.ble.CompanionBleSession
import com.example.data.companion.ble.CompanionDeviceAllowlist
import com.example.data.companion.ble.CompanionDownlinkMessage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collect
import com.example.data.companion.ble.COMPANION_SERVICE_UUID
import kotlinx.coroutines.launch

/** Isolated foreground-only synthetic loop. No network, storage, journals or model. */
class LabActivity : Activity() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var transport: AndroidCompanionBleTransport? = null
    private var gate = CompanionGate()
    private var candidate: String? = null
    private var linkGeneration = 0L
    private var accepted = 0
    private var stateJob: Job? = null
    private var outcomeJob: Job? = null
    private var scanJob: Job? = null
    private var stopScan: (() -> Unit)? = null
    private lateinit var status: TextView
    private lateinit var instructions: TextView
    private lateinit var bind: Button
    private val permissions = arrayOf(Manifest.permission.BLUETOOTH_CONNECT, Manifest.permission.BLUETOOTH_SCAN)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(28, 28, 28, 28)
        }
        fun button(label: String, action: () -> Unit): Button =
            Button(this).apply { text = label; setOnClickListener { action() }; layout.addView(this) }
        status = TextView(this).apply { text = "Disconnected"; textSize = 22f }
        instructions = TextView(this).apply { text = "Pair your own Waveshare in Android Bluetooth settings. Then select the bonded device. No daily Grim data is used." }
        layout.addView(status)
        layout.addView(instructions)
        button("Bluetooth settings") { startActivity(Intent(Settings.ACTION_BLUETOOTH_SETTINGS)) }
        button("Find and pair watch") {
            if (permissions.any { checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED }) requestPermissions(permissions, 2)
            else findUnbonded()
        }
        button("Select bonded watch") {
            if (permissions.any { checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED }) {
                requestPermissions(permissions, 1)
            } else selectBonded()
        }
        bind = button("Confirm physical test tap") {
            val active = transport
            val id = candidate
            if (active != null && id != null && active.state.value is CompanionBleSession.State.Connected && gate.bind(id)) {
                candidate = null
                bind.isEnabled = false
                instructions.text = "Bound for this session. Tap watch again: expected fixed LAB OK reply. Keep app open."
            }
        }
        bind.isEnabled = false
        button("Disconnect / forget lab selection") { stopLink(); status.text = "Disconnected" }
        setContentView(layout)
    }

    @SuppressLint("MissingPermission")
    private fun findUnbonded() {
        stopLink()
        val scanner = try { getSystemService(BluetoothManager::class.java)?.adapter?.bluetoothLeScanner } catch (_: SecurityException) { null }
        if (scanner == null) {
            instructions.text = "Enable Bluetooth and permissions first."
            return
        }
        val found = linkedMapOf<String, BluetoothDevice>()
        val callback = object : ScanCallback() {
            override fun onScanResult(callbackType: Int, result: ScanResult) {
                if (stopScan == null) return
                val device = result.device
                found[device.address] = device
            }
            override fun onScanFailed(errorCode: Int) {
                instructions.text = "Scan failed ($errorCode). Try Bluetooth settings."
            }
        }
        stopScan = { try { scanner.stopScan(callback) } catch (_: SecurityException) {} }
        try {
            scanner.startScan(
                listOf(ScanFilter.Builder().setServiceUuid(ParcelUuid(COMPANION_SERVICE_UUID)).build()),
                ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build(), callback
            )
        } catch (_: SecurityException) {
            stopScan = null
            return
        }
        instructions.text = "Scanning 8 seconds for Companion Protocol only."
        scanJob = scope.launch {
            delay(8000)
            stopScan?.invoke()
            stopScan = null
            val devices = found.values.toList()
            if (devices.isEmpty()) {
                instructions.text = "No watch found. Check firmware advertisement and pairing mode."
                return@launch
            }
            AlertDialog.Builder(this@LabActivity).setTitle("Choose your own watch to pair")
                .setItems(devices.map { (it.name ?: "Companion watch") + " (" + it.address + ")" }.toTypedArray()) { _, index ->
                    val device = devices[index]
                    if (device.bondState == BluetoothDevice.BOND_BONDED) connect(device.address)
                    else {
                        val started = try { device.createBond() } catch (_: SecurityException) { false }
                        instructions.text = if (started) "Complete system pairing, then Select bonded watch." else "Pairing did not start. Use Bluetooth settings."
                    }
                }.setNegativeButton("Cancel", null).show()
        }
    }

    @SuppressLint("MissingPermission")
    private fun selectBonded() {
        if (permissions.any { checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED }) return
        val adapter = getSystemService(BluetoothManager::class.java)?.adapter
        val devices = try { adapter?.bondedDevices?.toList().orEmpty() } catch (_: SecurityException) { emptyList() }
        if (devices.isEmpty()) {
            instructions.text = "No bonded devices. Pair your own watch in Bluetooth settings; no automatic pairing."
            return
        }
        val names = devices.map { (it.name ?: "Unnamed device") + " (" + it.address + ")" }.toTypedArray()
        AlertDialog.Builder(this).setTitle("Choose your own Waveshare")
            .setItems(names) { _, index -> connect(devices[index].address) }
            .setNegativeButton("Cancel", null).show()
    }

    private fun connect(address: String) {
        stopLink()
        val generation = ++linkGeneration
        val sessionGate = CompanionGate()
        gate = sessionGate
        val active = AndroidCompanionBleTransport(
            this, sessionGate, CompanionDeviceAllowlist(listOf(address)), scope,
            exposeLabBindingCandidate = true,
        )
        transport = active
        stateJob = scope.launch {
            active.state.collect { state ->
                if (generation != linkGeneration) return@collect
                status.text = when (state) {
                    is CompanionBleSession.State.Connected -> "Connected (MTU ${state.mtu})"
                    is CompanionBleSession.State.Backoff -> "Reconnect in ${state.delayMs} ms"
                    is CompanionBleSession.State.Unavailable -> "Unavailable: ${state.reason}"
                    else -> state::class.simpleName ?: "Connecting"
                }
                if (state !is CompanionBleSession.State.Connected) {
                    candidate = null
                    bind.isEnabled = false
                } else if (sessionGate.snapshot().boundDeviceId == null) {
                    instructions.text = "Tap your physically selected watch once, then confirm. First tap does not send a reply."
                } else {
                    instructions.text = "Reconnected to same bonded device. Tap to retry the synthetic round trip."
                }
            }
        }
        outcomeJob = scope.launch {
            active.outcomes.collect { outcome ->
                if (generation != linkGeneration || active.state.value !is CompanionBleSession.State.Connected) return@collect
                if (outcome !is CompanionBleSession.PacketOutcome.GateDecision) return@collect
                val id = outcome.labBindingCandidate
                if (id != null && sessionGate.snapshot().boundDeviceId == null) {
                    candidate = id
                    bind.isEnabled = true
                    instructions.text = "A test tap arrived. Confirm only if you just tapped your selected watch."
                    return@collect
                }
                val decision = outcome.decision
                if (decision is CompanionGate.Decision.Accepted &&
                    decision.action is CompanionAction.Tap &&
                    (decision.action.target == "lab" || decision.action.target == null)
                ) {
                    // The watch arms the exact TAP seq. No reply to drops, cancellations, ACKs or other targets.
                    val bound = decision.snapshot.boundDeviceId ?: return@collect
                    val sent = active.sendToWatch(bound, CompanionDownlinkMessage.Reply(decision.seq, "LAB OK", true))
                    if (sent) accepted++
                    instructions.text = if (sent) {
                        "Accepted test tap #$accepted; LAB OK queued. Verify actual watch display (not a delivery receipt)."
                    } else "Reply could not be queued. Retry with a new tap after reconnect."
                }
            }
        }
        active.start()
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (grantResults.isNotEmpty() && grantResults.all { it == PackageManager.PERMISSION_GRANTED }) {
            if (requestCode == 1) selectBonded()
            else if (requestCode == 2) findUnbonded()
        }
    }

    private fun stopLink() {
        ++linkGeneration
        scanJob?.cancel()
        stopScan?.invoke()
        stopScan = null
        stateJob?.cancel()
        outcomeJob?.cancel()
        transport?.stop()
        transport = null
        gate.unbind()
        candidate = null
        accepted = 0
        if (::bind.isInitialized) bind.isEnabled = false
    }
    override fun onStop() { stopLink(); super.onStop() }
    override fun onDestroy() { scope.cancel(); super.onDestroy() }
}
