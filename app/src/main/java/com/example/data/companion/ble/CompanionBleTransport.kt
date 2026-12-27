package com.example.data.companion.ble

import com.example.data.companion.CompanionGate

/**
 * Pure-Kotlin BLE transport policy, rate limiter, and session state machine for
 * Companion Protocol v1 (Phase 1).
 *
 * No Android framework imports, no logging of packet/payload contents, deterministic on JVM.
 */

/** Default maximum accepted watch events per sliding 1-second monotonic window (spec target <= 10/s). */
internal const val COMPANION_MAX_EVENTS_PER_SECOND: Int = 10

/** Sliding window length in milliseconds for the transport rate limiter. */
internal const val COMPANION_RATE_LIMIT_WINDOW_MS: Long = 1_000L

/** Default initial reconnect backoff after a BLE disconnect or failure. */
internal const val COMPANION_INITIAL_BACKOFF_MS: Long = 1_000L

/** Hard ceiling for exponential reconnect backoff. */
internal const val COMPANION_MAX_BACKOFF_MS: Long = 30_000L

/**
 * Explicit allowlist of paired/bonded companion watch Bluetooth MAC addresses.
 *
 * Fail-closed: an empty allowlist rejects every device, and unbonded devices are always rejected.
 */
internal class CompanionDeviceAllowlist(addresses: Collection<String> = emptyList()) {

    private val allowed: Set<String> = addresses
        .mapNotNull { normalizeAddress(it) }
        .toSet()

    fun isEmpty(): Boolean = allowed.isEmpty()

    fun addresses(): Set<String> = allowed

    /**
     * True only when [address] is a valid MAC present in the allowlist AND [isBonded] is true.
     */
    fun isAllowed(address: String?, isBonded: Boolean): Boolean {
        if (!isBonded) return false
        val normalized = normalizeAddress(address) ?: return false
        return normalized in allowed
    }

    companion object {
        private val MAC_REGEX = Regex("^[0-9A-Fa-f]{2}(:[0-9A-Fa-f]{2}){5}$")

        fun normalizeAddress(address: String?): String? {
            if (address == null) return null
            val trimmed = address.trim()
            if (!MAC_REGEX.matches(trimmed)) return null
            return trimmed.uppercase()
        }
    }
}

/**
 * Sliding-window monotonic rate limiter for inbound companion events.
 *
 * Drops bursts above [maxEventsPerWindow] per [windowMs] before they reach [CompanionGate].
 */
internal class CompanionRateLimiter(
    private val maxEventsPerWindow: Int = COMPANION_MAX_EVENTS_PER_SECOND,
    private val windowMs: Long = COMPANION_RATE_LIMIT_WINDOW_MS,
) {
    init {
        require(maxEventsPerWindow >= 1) { "maxEventsPerWindow must be >= 1" }
        require(windowMs >= 1L) { "windowMs must be >= 1" }
    }

    private val timestamps = ArrayDeque<Long>(maxEventsPerWindow)

    @Synchronized
    fun reset() {
        timestamps.clear()
    }

    /** Returns true if an event at monotonic [nowMs] is within budget; false if rate-limited. */
    @Synchronized
    fun tryAcquire(nowMs: Long): Boolean {
        if (nowMs < 0L) return false
        while (timestamps.isNotEmpty() && nowMs - timestamps.first() >= windowMs) {
            timestamps.removeFirst()
        }
        // Guard against clock regression: drop entries recorded in the future relative to nowMs.
        while (timestamps.isNotEmpty() && timestamps.last() > nowMs) {
            timestamps.removeLast()
        }
        if (timestamps.size >= maxEventsPerWindow) return false
        timestamps.addLast(nowMs)
        return true
    }
}

/**
 * Deterministic BLE transport session state machine feeding [CompanionGate].
 *
 * Uses two clock domains matching Phase 0:
 * - [monotonicClock]: receipt timestamps, frame reassembly timeout, rate limit window, reconnect backoff.
 * - [wallClock]: passed exclusively to [CompanionGate.receive] for the future-skew check.
 */
internal class CompanionBleSession(
    private val gate: CompanionGate,
    private val allowlist: CompanionDeviceAllowlist,
    private val assembler: CompanionFrameAssembler = CompanionFrameAssembler(),
    private val rateLimiter: CompanionRateLimiter = CompanionRateLimiter(),
    private val monotonicClock: () -> Long = { 0L },
    private val wallClock: () -> Long = { 0L },
    private val initialBackoffMs: Long = COMPANION_INITIAL_BACKOFF_MS,
    private val maxBackoffMs: Long = COMPANION_MAX_BACKOFF_MS,
    private val exposeLabBindingCandidate: Boolean = false,
) {
    init {
        require(initialBackoffMs >= 1L) { "initialBackoffMs must be >= 1" }
        require(maxBackoffMs >= initialBackoffMs) { "maxBackoffMs must be >= initialBackoffMs" }
    }

    enum class UnavailableReason {
        BLE_UNSUPPORTED,
        ADAPTER_OFF,
        PERMISSION_DENIED,
        NO_ALLOWLISTED_DEVICE,
    }

    sealed interface State {
        data object Stopped : State
        data class Unavailable(val reason: UnavailableReason) : State
        data object Scanning : State
        data class Connecting(val address: String) : State
        data class DiscoveringServices(val address: String) : State
        data class Subscribing(val address: String) : State
        data class Connected(val address: String, val mtu: Int) : State
        data class Backoff(val attempt: Int, val delayMs: Long, val retryAtMs: Long) : State
    }

    sealed interface StartDirective {
        data class Unavailable(val reason: UnavailableReason) : StartDirective
        data class ConnectOrScan(val canScan: Boolean) : StartDirective
    }

    sealed interface PacketOutcome {
        data object AwaitingMoreChunks : PacketOutcome
        data object UnexpectedSource : PacketOutcome
        data object RateLimited : PacketOutcome
        data class FrameError(val reason: CompanionFrameAssembler.ErrorReason) : PacketOutcome
        data class DecodeError(
            val reason: CompanionWireCodec.DecodeErrorReason,
            val rejectReason: com.example.data.companion.CompanionRejectReason? = null,
        ) : PacketOutcome
        data class GateDecision(val decision: CompanionGate.Decision, val labBindingCandidate: String? = null) : PacketOutcome
    }

    private var started: Boolean = false
    private var state: State = State.Stopped
    private var activeAddress: String? = null
    private var negotiatedMtu: Int = COMPANION_BLE_MIN_MTU
    private var consecutiveFailures: Int = 0

    @Synchronized
    fun state(): State = state

    @Synchronized
    fun isStarted(): Boolean = started

    @Synchronized
    fun start(
        bleSupported: Boolean,
        adapterEnabled: Boolean,
        hasConnectPermission: Boolean,
        hasScanPermission: Boolean,
    ): StartDirective {
        if (!bleSupported) {
            return failUnavailable(UnavailableReason.BLE_UNSUPPORTED, keepStarted = false)
        }
        if (!hasConnectPermission) {
            return failUnavailable(UnavailableReason.PERMISSION_DENIED, keepStarted = false)
        }
        if (!adapterEnabled) {
            started = true
            resetActiveLinkState()
            state = State.Unavailable(UnavailableReason.ADAPTER_OFF)
            return StartDirective.Unavailable(UnavailableReason.ADAPTER_OFF)
        }
        if (allowlist.isEmpty()) {
            return failUnavailable(UnavailableReason.NO_ALLOWLISTED_DEVICE, keepStarted = false)
        }
        started = true
        consecutiveFailures = 0
        resetActiveLinkState()
        state = State.Scanning
        return StartDirective.ConnectOrScan(canScan = hasScanPermission)
    }

    /**
     * Checks whether a discovered or bonded device is permitted to initiate a GATT connection.
     */
    @Synchronized
    fun canConnectCandidate(
        address: String?,
        isBonded: Boolean,
        advertisesCompanionService: Boolean = true,
    ): Boolean {
        if (!started) return false
        if (activeAddress != null) return false
        if (!advertisesCompanionService) return false
        return allowlist.isAllowed(address, isBonded)
    }

    @Synchronized
    fun onConnecting(address: String, isBonded: Boolean): Boolean {
        if (!started || !allowlist.isAllowed(address, isBonded)) return false
        val normalized = CompanionDeviceAllowlist.normalizeAddress(address) ?: return false
        activeAddress = normalized
        negotiatedMtu = COMPANION_BLE_MIN_MTU
        assembler.reset()
        rateLimiter.reset()
        state = State.Connecting(normalized)
        return true
    }

    @Synchronized
    fun onGattConnected(address: String): Boolean {
        val normalized = CompanionDeviceAllowlist.normalizeAddress(address) ?: return false
        if (!started || activeAddress != normalized) return false
        state = State.DiscoveringServices(normalized)
        return true
    }

    @Synchronized
    fun onMtuNegotiated(address: String, mtu: Int): Int {
        val normalized = CompanionDeviceAllowlist.normalizeAddress(address)
        if (normalized != null && activeAddress == normalized) {
            negotiatedMtu = mtu.coerceIn(COMPANION_BLE_MIN_MTU, COMPANION_BLE_MAX_MTU)
            if (state is State.Connected) {
                state = State.Connected(normalized, negotiatedMtu)
            }
        }
        return negotiatedMtu
    }

    @Synchronized
    fun onServicesDiscovered(address: String, hasEventCharacteristic: Boolean): Boolean {
        val normalized = CompanionDeviceAllowlist.normalizeAddress(address) ?: return false
        if (!started || activeAddress != normalized) return false
        if (!hasEventCharacteristic) {
            return false
        }
        state = State.Subscribing(normalized)
        return true
    }

    @Synchronized
    fun onSubscribed(address: String): Boolean {
        val normalized = CompanionDeviceAllowlist.normalizeAddress(address) ?: return false
        if (!started || activeAddress != normalized) return false
        consecutiveFailures = 0
        state = State.Connected(normalized, negotiatedMtu)
        return true
    }

    /**
     * Handles a raw BLE characteristic notification from [address].
     *
     * Runs frame reassembly -> rate limit -> strict wire decode -> [CompanionGate.receive].
     */
    @Synchronized
    fun onCharacteristicNotification(
        address: String?,
        bytes: ByteArray,
        receivedAtMs: Long = monotonicClock(),
        nowWallMs: Long = wallClock(),
    ): PacketOutcome {
        val currentState = state
        val normalized = CompanionDeviceAllowlist.normalizeAddress(address)
        if (currentState !is State.Connected || normalized == null || currentState.address != normalized) {
            return PacketOutcome.UnexpectedSource
        }

        val payload = when (val frame = assembler.onChunk(bytes, receivedAtMs)) {
            is CompanionFrameAssembler.Result.Incomplete -> return PacketOutcome.AwaitingMoreChunks
            is CompanionFrameAssembler.Result.Error -> return PacketOutcome.FrameError(frame.reason)
            is CompanionFrameAssembler.Result.Complete -> frame.payload
        }

        if (!rateLimiter.tryAcquire(receivedAtMs)) {
            return PacketOutcome.RateLimited
        }

        val envelope = when (val decoded = CompanionWireCodec.decode(payload)) {
            is CompanionWireCodec.DecodeResult.Error ->
                return PacketOutcome.DecodeError(decoded.reason, decoded.rejectReason)
            is CompanionWireCodec.DecodeResult.Ok -> decoded.envelope
        }

        val decision = gate.receive(
            envelope = envelope,
            receivedAtMs = receivedAtMs,
            nowMs = receivedAtMs,
            nowWallMs = nowWallMs,
        )
        val candidate = if (exposeLabBindingCandidate &&
            decision is CompanionGate.Decision.Dropped &&
            decision.reason == CompanionGate.DropReason.NO_DEVICE_BOUND &&
            envelope.action is com.example.data.companion.CompanionAction.Tap &&
            (envelope.action.target == "lab" || envelope.action.target == null) &&
            envelope.timestampMs - nowWallMs <= com.example.data.companion.COMPANION_MAX_FUTURE_SKEW_MS
        ) envelope.deviceId else null
        return PacketOutcome.GateDecision(decision, candidate)
    }

    /**
     * Handles a disconnect, scan timeout, or GATT error.
     *
     * @return reconnect backoff delay in milliseconds if still started, or null if stopped.
     */
    @Synchronized
    fun onDisconnectedOrFailed(): Long? {
        resetActiveLinkState()
        if (!started) {
            state = State.Stopped
            return null
        }
        return scheduleBackoff()
    }

    /**
     * Transitions from [State.Backoff] back into [State.Scanning] when the backoff timer fires.
     */
    @Synchronized
    fun onBackoffElapsed(): Boolean {
        if (!started || state !is State.Backoff) return false
        state = State.Scanning
        return true
    }

    /**
     * Handles Bluetooth adapter power transitions.
     *
     * @return true if the session was started and should resume connecting/scanning now that the adapter is on.
     */
    @Synchronized
    fun onAdapterStateChanged(enabled: Boolean): Boolean {
        if (!enabled) {
            resetActiveLinkState()
            if (started) {
                state = State.Unavailable(UnavailableReason.ADAPTER_OFF)
            }
            return false
        }
        if (started && state == State.Unavailable(UnavailableReason.ADAPTER_OFF)) {
            consecutiveFailures = 0
            state = State.Scanning
            return true
        }
        return false
    }

    @Synchronized
    fun onPermissionRevoked() {
        started = false
        resetActiveLinkState()
        state = State.Unavailable(UnavailableReason.PERMISSION_DENIED)
    }

    @Synchronized
    fun stop() {
        started = false
        consecutiveFailures = 0
        resetActiveLinkState()
        state = State.Stopped
    }

    private fun failUnavailable(
        reason: UnavailableReason,
        keepStarted: Boolean,
    ): StartDirective.Unavailable {
        started = keepStarted
        resetActiveLinkState()
        state = State.Unavailable(reason)
        return StartDirective.Unavailable(reason)
    }

    private fun scheduleBackoff(): Long {
        resetActiveLinkState()
        consecutiveFailures++
        val shift = (consecutiveFailures - 1).coerceAtMost(10)
        val rawDelay = initialBackoffMs.shl(shift)
        val delayMs = if (rawDelay <= 0L || rawDelay > maxBackoffMs) maxBackoffMs else rawDelay
        val retryAtMs = monotonicClock() + delayMs
        state = State.Backoff(attempt = consecutiveFailures, delayMs = delayMs, retryAtMs = retryAtMs)
        return delayMs
    }

    private fun resetActiveLinkState() {
        activeAddress = null
        negotiatedMtu = COMPANION_BLE_MIN_MTU
        assembler.reset()
        rateLimiter.reset()
    }
}
