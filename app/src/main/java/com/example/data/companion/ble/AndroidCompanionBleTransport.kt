package com.example.data.companion.ble

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.bluetooth.BluetoothStatusCodes
import android.bluetooth.le.BluetoothLeScanner
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanFilter
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.os.Build
import android.os.ParcelUuid
import android.os.SystemClock
import androidx.core.content.ContextCompat
import com.example.data.companion.CompanionGate
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * Least-privilege Android Bluetooth permission helpers for Companion Protocol Phase 1.
 *
 * - API 31+ (Android 12+, including Pixel 10 Pro): BLUETOOTH_CONNECT (and BLUETOOTH_SCAN with
 *   neverForLocation when scanning). No location permissions are requested.
 * - API 24-30: legacy install-time BLUETOOTH and BLUETOOTH_ADMIN for connecting directly to
 *   bonded devices; BLE scanning is disabled rather than requesting ACCESS_FINE_LOCATION.
 */
@SuppressLint("InlinedApi")
internal object CompanionBlePermissions {

    fun requiredRuntimePermissions(sdkInt: Int = Build.VERSION.SDK_INT): List<String> =
        if (sdkInt >= Build.VERSION_CODES.S) {
            listOf(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT)
        } else {
            emptyList()
        }

    fun hasConnectPermission(context: Context, sdkInt: Int = Build.VERSION.SDK_INT): Boolean =
        if (sdkInt >= Build.VERSION_CODES.S) {
            ContextCompat.checkSelfPermission(context, Manifest.permission.BLUETOOTH_CONNECT) ==
                PackageManager.PERMISSION_GRANTED
        } else {
            ContextCompat.checkSelfPermission(context, Manifest.permission.BLUETOOTH) ==
                PackageManager.PERMISSION_GRANTED
        }

    /**
     * Scanning requires BLUETOOTH_SCAN (neverForLocation) on API 31+.
     * On API 24-30 we deliberately return false so we never request location permissions;
     * bonded allowlisted devices still connect directly via [BluetoothAdapter.getBondedDevices].
     */
    fun hasScanPermission(context: Context, sdkInt: Int = Build.VERSION.SDK_INT): Boolean =
        if (sdkInt >= Build.VERSION_CODES.S) {
            ContextCompat.checkSelfPermission(context, Manifest.permission.BLUETOOTH_SCAN) ==
                PackageManager.PERMISSION_GRANTED
        } else {
            false
        }
}

/**
 * Android BLE GATT client adapter for Companion Protocol Phase 1.
 *
 * Bridges [BluetoothLeScanner] / [BluetoothGatt] to [CompanionBleSession] and [CompanionGate].
 * Enforces bonded+allowlisted device filtering, fail-closed permission and adapter handling,
 * bounded scan/reconnect windows, clean GATT [BluetoothGatt.close] lifecycle, and zero
 * logging of watch payloads or personal data.
 */
internal class AndroidCompanionBleTransport(
    context: Context,
    private val gate: CompanionGate,
    private val allowlist: CompanionDeviceAllowlist,
    private val scope: CoroutineScope,
    private val scanWindowMs: Long = DEFAULT_SCAN_WINDOW_MS,
    exposeLabBindingCandidate: Boolean = false,
) {
    private val appContext: Context = context.applicationContext
    private val session = CompanionBleSession(
        gate = gate,
        allowlist = allowlist,
        monotonicClock = { SystemClock.elapsedRealtime() },
        wallClock = { System.currentTimeMillis() },
        exposeLabBindingCandidate = exposeLabBindingCandidate,
    )

    private val _state = MutableStateFlow<CompanionBleSession.State>(CompanionBleSession.State.Stopped)
    val state: StateFlow<CompanionBleSession.State> = _state.asStateFlow()

    private val _outcomes = MutableSharedFlow<CompanionBleSession.PacketOutcome>(
        replay = 0,
        extraBufferCapacity = 64,
        onBufferOverflow = BufferOverflow.DROP_OLDEST,
    )
    val outcomes: SharedFlow<CompanionBleSession.PacketOutcome> = _outcomes.asSharedFlow()

    private val lock = Any()
    private var activeGatt: BluetoothGatt? = null
    private var activeScanner: BluetoothLeScanner? = null
    private var isScanning: Boolean = false
    private var receiverRegistered: Boolean = false
    private var scanTimeoutJob: Job? = null
    private var reconnectJob: Job? = null
    private var phoneCharWritable: Boolean = false
    private val downlinkWriter = CompanionDownlinkWriter(epoch = 1L)
    private val downlinkQueue = CompanionDownlinkWriteQueue()
    private var writeTimeoutJob: Job? = null
    /** Generation of the in-flight write; a timeout only acts on the generation it was armed for. */
    private val downlinkGuard = CompanionDownlinkLinkGuard<BluetoothGatt>()

    private val adapterStateReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action != BluetoothAdapter.ACTION_STATE_CHANGED) return
            val btState = intent.getIntExtra(BluetoothAdapter.EXTRA_STATE, BluetoothAdapter.ERROR)
            when (btState) {
                BluetoothAdapter.STATE_OFF, BluetoothAdapter.STATE_TURNING_OFF -> {
                    teardownLinkAndJobs()
                    session.onAdapterStateChanged(enabled = false)
                    publishState()
                }
                BluetoothAdapter.STATE_ON -> {
                    val shouldResume = session.onAdapterStateChanged(enabled = true)
                    publishState()
                    if (shouldResume) {
                        initiateConnectOrScan()
                    }
                }
            }
        }
    }

    private val scanCallback = object : ScanCallback() {
        override fun onScanResult(callbackType: Int, result: ScanResult) {
            handleScanResult(result)
        }

        override fun onBatchScanResults(results: MutableList<ScanResult>) {
            for (result in results) {
                handleScanResult(result)
            }
        }

        override fun onScanFailed(errorCode: Int) {
            stopScanLocked()
            val delayMs = session.onDisconnectedOrFailed()
            publishState()
            if (delayMs != null) scheduleReconnect(delayMs)
        }
    }

    private val gattCallback = object : BluetoothGattCallback() {
        override fun onConnectionStateChange(gatt: BluetoothGatt, status: Int, newState: Int) {
            val address = gatt.device?.address
            if (status == BluetoothGatt.GATT_SUCCESS && newState == BluetoothProfile.STATE_CONNECTED) {
                if (address == null || !session.onGattConnected(address)) {
                    closeGattSafely(gatt)
                    return
                }
                publishState()
                requestMtuOrDiscover(gatt)
            } else {
                if (downlinkGuard.isStale(gatt)) {
                    closeGattSafely(gatt)
                    return
                }
                resetDownlink()
                closeGattSafely(gatt)
                val delayMs = session.onDisconnectedOrFailed()
                publishState()
                if (delayMs != null) scheduleReconnect(delayMs)
            }
        }

        override fun onMtuChanged(gatt: BluetoothGatt, mtu: Int, status: Int) {
            val address = gatt.device?.address ?: return
            if (status == BluetoothGatt.GATT_SUCCESS) {
                session.onMtuNegotiated(address, mtu)
                publishState()
            }
            discoverServicesSafely(gatt)
        }

        override fun onServicesDiscovered(gatt: BluetoothGatt, status: Int) {
            val address = gatt.device?.address
            if (status != BluetoothGatt.GATT_SUCCESS || address == null) {
                handleGattFailure(gatt)
                return
            }
            val service = gatt.getService(COMPANION_SERVICE_UUID)
            val characteristic = service?.getCharacteristic(COMPANION_EVENT_CHAR_UUID)
            val hasNotify = characteristic != null &&
                (characteristic.properties and BluetoothGattCharacteristic.PROPERTY_NOTIFY) != 0
            val phoneChar = service?.getCharacteristic(COMPANION_PHONE_CHAR_UUID)
            synchronized(lock) {
                phoneCharWritable = phoneChar != null &&
                    (phoneChar.properties and BluetoothGattCharacteristic.PROPERTY_WRITE) != 0
            }

            if (!session.onServicesDiscovered(address, hasNotify) || characteristic == null) {
                handleGattFailure(gatt)
                return
            }
            publishState()
            if (!enableNotificationsSafely(gatt, characteristic)) {
                handleGattFailure(gatt)
            }
        }

        override fun onDescriptorWrite(
            gatt: BluetoothGatt,
            descriptor: BluetoothGattDescriptor,
            status: Int,
        ) {
            val address = gatt.device?.address
            if (status != BluetoothGatt.GATT_SUCCESS || address == null || descriptor.uuid != COMPANION_CCCD_UUID) {
                handleGattFailure(gatt)
                return
            }
            if (!session.onSubscribed(address)) {
                handleGattFailure(gatt)
                return
            }
            publishState()
        }

        override fun onCharacteristicChanged(
            gatt: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic,
            value: ByteArray,
        ) {
            if (characteristic.uuid != COMPANION_EVENT_CHAR_UUID || !downlinkGuard.isCurrent(gatt)) return
            val outcome = session.onCharacteristicNotification(
                address = gatt.device?.address,
                bytes = value.copyOf(),
            )
            _outcomes.tryEmit(outcome)
        }

        @Deprecated("Deprecated in API 33; kept for API 24-32 compatibility")
        @Suppress("DEPRECATION")
        override fun onCharacteristicChanged(
            gatt: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic,
        ) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) return
            if (characteristic.uuid != COMPANION_EVENT_CHAR_UUID || !downlinkGuard.isCurrent(gatt)) return
            val raw = characteristic.value ?: return
            val outcome = session.onCharacteristicNotification(
                address = gatt.device?.address,
                bytes = raw.copyOf(),
            )
            _outcomes.tryEmit(outcome)
        }
        @Suppress("DEPRECATION")
        override fun onCharacteristicWrite(
            gatt: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic,
            status: Int,
        ) {
            if (characteristic.uuid != COMPANION_PHONE_CHAR_UUID) return
            synchronized(lock) {
                // Ignore callbacks from a closed GATT handle of an older connection.
                if (!downlinkGuard.isCurrent(gatt)) return
            }
            cancelWriteTimeout()
            val more = downlinkQueue.onWriteComplete(status == BluetoothGatt.GATT_SUCCESS)
            if (more) writeNextDownlinkChunk()
        }
    }

    /** Starts the BLE companion transport, failing closed if BLE, adapter, permissions or allowlist are missing. */
    fun start() {
        val bleSupported = appContext.packageManager.hasSystemFeature(PackageManager.FEATURE_BLUETOOTH_LE)
        val adapter = getBluetoothAdapter()
        val adapterEnabled = adapter?.isEnabled == true
        val hasConnect = CompanionBlePermissions.hasConnectPermission(appContext)
        val hasScan = CompanionBlePermissions.hasScanPermission(appContext)

        val directive = session.start(
            bleSupported = bleSupported && adapter != null,
            adapterEnabled = adapterEnabled,
            hasConnectPermission = hasConnect,
            hasScanPermission = hasScan,
        )
        publishState()

        if (session.isStarted()) {
            registerAdapterReceiverIfNeeded()
        } else {
            unregisterAdapterReceiverIfNeeded()
        }

        if (directive is CompanionBleSession.StartDirective.ConnectOrScan) {
            initiateConnectOrScan()
        }
    }

    /** Stops scanning, cancels pending reconnects, disconnects and closes any active GATT handle. */
    fun stop() {
        unregisterAdapterReceiverIfNeeded()
        teardownLinkAndJobs()
        session.stop()
        publishState()
    }

    private fun getBluetoothAdapter(): BluetoothAdapter? {
        val manager = appContext.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
        return manager?.adapter
    }

    private fun initiateConnectOrScan() {
        if (!session.isStarted()) return
        val adapter = getBluetoothAdapter()
        if (adapter == null || !adapter.isEnabled) {
            session.onAdapterStateChanged(enabled = false)
            publishState()
            return
        }
        if (!CompanionBlePermissions.hasConnectPermission(appContext)) {
            handlePermissionRevoked()
            return
        }

        // Fast path: connect directly to an already-bonded allowlisted watch without scanning.
        val bondedTarget = findBondedAllowlistedDevice(adapter)
        if (bondedTarget != null) {
            connectToDevice(bondedTarget)
            return
        }

        // Fallback on API 31+ when BLUETOOTH_SCAN (neverForLocation) is granted: bounded filtered scan.
        if (CompanionBlePermissions.hasScanPermission(appContext)) {
            startFilteredScan(adapter)
        } else {
            val delayMs = session.onDisconnectedOrFailed()
            publishState()
            if (delayMs != null) scheduleReconnect(delayMs)
        }
    }

    @SuppressLint("MissingPermission")
    private fun findBondedAllowlistedDevice(adapter: BluetoothAdapter): BluetoothDevice? {
        if (!CompanionBlePermissions.hasConnectPermission(appContext)) return null
        return try {
            adapter.bondedDevices
                ?.firstOrNull { device ->
                    device.bondState == BluetoothDevice.BOND_BONDED &&
                        session.canConnectCandidate(device.address, isBonded = true)
                }
        } catch (_: SecurityException) {
            handlePermissionRevoked()
            null
        }
    }

    @SuppressLint("MissingPermission")
    private fun startFilteredScan(adapter: BluetoothAdapter) {
        if (!CompanionBlePermissions.hasScanPermission(appContext)) return
        val scanner = adapter.bluetoothLeScanner
        if (scanner == null) {
            val delayMs = session.onDisconnectedOrFailed()
            publishState()
            if (delayMs != null) scheduleReconnect(delayMs)
            return
        }

        val filter = ScanFilter.Builder()
            .setServiceUuid(ParcelUuid(COMPANION_SERVICE_UUID))
            .build()
        val settings = ScanSettings.Builder()
            .setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY)
            .build()

        synchronized(lock) {
            stopScanLocked()
            try {
                scanner.startScan(listOf(filter), settings, scanCallback)
                activeScanner = scanner
                isScanning = true
            } catch (_: SecurityException) {
                handlePermissionRevoked()
                return
            }
        }

        scanTimeoutJob?.cancel()
        scanTimeoutJob = scope.launch {
            delay(scanWindowMs)
            val wasScanning = synchronized(lock) {
                val active = isScanning
                stopScanLocked()
                active
            }
            if (wasScanning && session.state() is CompanionBleSession.State.Scanning) {
                val delayMs = session.onDisconnectedOrFailed()
                publishState()
                if (delayMs != null) scheduleReconnect(delayMs)
            }
        }
    }

    @SuppressLint("MissingPermission")
    private fun handleScanResult(result: ScanResult) {
        if (!CompanionBlePermissions.hasConnectPermission(appContext)) {
            handlePermissionRevoked()
            return
        }
        val device = result.device ?: return
        val isBonded = try {
            device.bondState == BluetoothDevice.BOND_BONDED
        } catch (_: SecurityException) {
            handlePermissionRevoked()
            return
        }
        val advertisesService = result.scanRecord?.serviceUuids
            ?.any { it.uuid == COMPANION_SERVICE_UUID } ?: false

        if (!session.canConnectCandidate(device.address, isBonded = isBonded, advertisesCompanionService = advertisesService)) {
            return
        }
        synchronized(lock) {
            stopScanLocked()
        }
        scanTimeoutJob?.cancel()
        scanTimeoutJob = null
        connectToDevice(device)
    }

    @SuppressLint("MissingPermission")
    private fun connectToDevice(device: BluetoothDevice) {
        if (!CompanionBlePermissions.hasConnectPermission(appContext)) {
            handlePermissionRevoked()
            return
        }
        val isBonded = try {
            device.bondState == BluetoothDevice.BOND_BONDED
        } catch (_: SecurityException) {
            handlePermissionRevoked()
            return
        }
        if (!session.onConnecting(device.address, isBonded)) return
        publishState()

        val gatt = try {
            device.connectGatt(appContext, false, gattCallback, BluetoothDevice.TRANSPORT_LE)
        } catch (_: SecurityException) {
            handlePermissionRevoked()
            return
        }

        if (gatt == null) {
            val delayMs = session.onDisconnectedOrFailed()
            publishState()
            if (delayMs != null) scheduleReconnect(delayMs)
            return
        }

        synchronized(lock) {
            activeGatt?.let { closeGattInternalLocked(it) }
            activeGatt = gatt
            downlinkGuard.setActive(gatt)
        }
    }

    @SuppressLint("MissingPermission")
    private fun requestMtuOrDiscover(gatt: BluetoothGatt) {
        if (!CompanionBlePermissions.hasConnectPermission(appContext)) {
            handlePermissionRevoked()
            return
        }
        try {
            val requested = gatt.requestMtu(COMPANION_BLE_REQUESTED_MTU)
            if (!requested) {
                discoverServicesSafely(gatt)
            }
        } catch (_: SecurityException) {
            handlePermissionRevoked()
        }
    }

    @SuppressLint("MissingPermission")
    private fun discoverServicesSafely(gatt: BluetoothGatt) {
        if (!CompanionBlePermissions.hasConnectPermission(appContext)) {
            handlePermissionRevoked()
            return
        }
        try {
            if (!gatt.discoverServices()) {
                handleGattFailure(gatt)
            }
        } catch (_: SecurityException) {
            handlePermissionRevoked()
        }
    }

    @SuppressLint("MissingPermission")
    private fun enableNotificationsSafely(
        gatt: BluetoothGatt,
        characteristic: BluetoothGattCharacteristic,
    ): Boolean {
        if (!CompanionBlePermissions.hasConnectPermission(appContext)) {
            handlePermissionRevoked()
            return false
        }
        return try {
            if (!gatt.setCharacteristicNotification(characteristic, true)) return false
            val cccd = characteristic.getDescriptor(COMPANION_CCCD_UUID) ?: return false
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                gatt.writeDescriptor(cccd, BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE) ==
                    android.bluetooth.BluetoothStatusCodes.SUCCESS
            } else {
                @Suppress("DEPRECATION")
                cccd.value = BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
                @Suppress("DEPRECATION")
                gatt.writeDescriptor(cccd)
            }
        } catch (_: SecurityException) {
            handlePermissionRevoked()
            false
        }
    }

    /**
     * Queues a phone-to-watch message (state / reply / supersede) for the connected watch.
     * [watchDeviceId] is the watch's pairing-scoped device id (learned from its events).
     * Returns false if not connected, the phone characteristic is missing, the message is invalid,
     * the queue is full, or the first chunk of this message could not be started (the frame is
     * then dropped). Returns true if the message was started or is queued behind a write in flight.
     * Uses BLUETOOTH_CONNECT only (already declared); no new permissions.
     */
    fun sendToWatch(watchDeviceId: String, message: CompanionDownlinkMessage): Boolean {
        val st = session.state()
        if (st !is CompanionBleSession.State.Connected) return false
        synchronized(lock) {
            if (!phoneCharWritable || activeGatt == null) return false
        }
        val packets = downlinkWriter.build(watchDeviceId, message, System.currentTimeMillis(), st.mtu) ?: return false
        if (!downlinkQueue.enqueue(packets)) return false
        return companionDownlinkSendAccepted(writeNextDownlinkChunk())
    }

    @SuppressLint("MissingPermission")
    @Suppress("DEPRECATION")
    private fun writeNextDownlinkChunk(): CompanionWriteStart {
        val packet = downlinkQueue.nextToWrite() ?: return CompanionWriteStart.BUSY_OR_IDLE
        val gatt: BluetoothGatt?
        synchronized(lock) { gatt = activeGatt }
        val chr = gatt?.getService(COMPANION_SERVICE_UUID)?.getCharacteristic(COMPANION_PHONE_CHAR_UUID)
        if (gatt == null || chr == null || !CompanionBlePermissions.hasConnectPermission(appContext)) {
            downlinkQueue.onWriteComplete(false)
            return CompanionWriteStart.FAILED
        }
        val started = try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                gatt.writeCharacteristic(chr, packet, BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT) ==
                    BluetoothStatusCodes.SUCCESS
            } else {
                chr.writeType = BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
                chr.value = packet
                gatt.writeCharacteristic(chr)
            }
        } catch (_: SecurityException) {
            false
        }
        if (!started) {
            downlinkQueue.onWriteComplete(false)
            return CompanionWriteStart.FAILED
        }
        armWriteTimeout()
        return CompanionWriteStart.STARTED
    }

    /**
     * If onCharacteristicWrite never arrives for an in-flight chunk, abort the downlink queue so
     * later messages are not stuck behind it until a disconnect.
     */
    private fun armWriteTimeout() {
        synchronized(lock) { writeTimeoutJob?.cancel() }
        val gen = downlinkGuard.armTimeout()
        val job = scope.launch {
            delay(DOWNLINK_WRITE_TIMEOUT_MS)
            if (downlinkGuard.timeoutIsCurrent(gen)) {
                downlinkQueue.reset()
            }
        }
        synchronized(lock) { writeTimeoutJob = job }
    }

    private fun cancelWriteTimeout() {
        downlinkGuard.cancelTimeout()
        synchronized(lock) {
            writeTimeoutJob?.cancel()
            writeTimeoutJob = null
        }
    }

    private fun resetDownlink() {
        cancelWriteTimeout()
        downlinkQueue.reset()
        synchronized(lock) { phoneCharWritable = false }
    }

    private fun handleGattFailure(gatt: BluetoothGatt) {
        if (downlinkGuard.isStale(gatt)) {
            closeGattSafely(gatt)
            return
        }
        resetDownlink()
        closeGattSafely(gatt)
        val delayMs = session.onDisconnectedOrFailed()
        publishState()
        if (delayMs != null) scheduleReconnect(delayMs)
    }

    private fun handlePermissionRevoked() {
        teardownLinkAndJobs()
        session.onPermissionRevoked()
        publishState()
    }

    private fun scheduleReconnect(delayMs: Long) {
        reconnectJob?.cancel()
        reconnectJob = scope.launch {
            delay(delayMs)
            if (session.onBackoffElapsed()) {
                publishState()
                initiateConnectOrScan()
            }
        }
    }

    private fun teardownLinkAndJobs() {
        resetDownlink()
        scanTimeoutJob?.cancel()
        scanTimeoutJob = null
        reconnectJob?.cancel()
        reconnectJob = null
        synchronized(lock) {
            stopScanLocked()
            activeGatt?.let { closeGattInternalLocked(it) }
            activeGatt = null
            downlinkGuard.setActive(null)
        }
    }

    @SuppressLint("MissingPermission")
    private fun stopScanLocked() {
        if (!isScanning) return
        val scanner = activeScanner
        isScanning = false
        activeScanner = null
        if (scanner != null && CompanionBlePermissions.hasScanPermission(appContext)) {
            try {
                scanner.stopScan(scanCallback)
            } catch (_: SecurityException) {
                // Fail-closed: scan handle already cleared.
            }
        }
    }

    private fun closeGattSafely(gatt: BluetoothGatt) {
        synchronized(lock) {
            if (activeGatt === gatt) {
                activeGatt = null
                downlinkGuard.setActive(null)
            }
            closeGattInternalLocked(gatt)
        }
    }

    @SuppressLint("MissingPermission")
    private fun closeGattInternalLocked(gatt: BluetoothGatt) {
        try {
            if (CompanionBlePermissions.hasConnectPermission(appContext)) {
                gatt.disconnect()
            }
        } catch (_: SecurityException) {
            // Proceed to close().
        }
        try {
            gatt.close()
        } catch (_: SecurityException) {
            // Best-effort cleanup; handle reference dropped.
        }
    }

    private fun registerAdapterReceiverIfNeeded() {
        synchronized(lock) {
            if (receiverRegistered) return
            ContextCompat.registerReceiver(
                appContext,
                adapterStateReceiver,
                IntentFilter(BluetoothAdapter.ACTION_STATE_CHANGED),
                ContextCompat.RECEIVER_NOT_EXPORTED,
            )
            receiverRegistered = true
        }
    }

    private fun unregisterAdapterReceiverIfNeeded() {
        synchronized(lock) {
            if (!receiverRegistered) return
            try {
                appContext.unregisterReceiver(adapterStateReceiver)
            } catch (_: IllegalArgumentException) {
                // Already unregistered.
            }
            receiverRegistered = false
        }
    }

    private fun publishState() {
        _state.value = session.state()
    }

    companion object {
        internal const val DEFAULT_SCAN_WINDOW_MS: Long = 10_000L

        /** Max time to wait for onCharacteristicWrite of one phone-to-watch chunk. */
        internal const val DOWNLINK_WRITE_TIMEOUT_MS: Long = 5_000L
    }
}
