package com.example.data.companion.ble

import android.Manifest
import android.content.Context
import android.os.Build
import androidx.test.core.app.ApplicationProvider
import com.example.data.companion.CompanionGate
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [Build.VERSION_CODES.UPSIDE_DOWN_CAKE])
class CompanionBlePermissionsTest {

    @Test
    fun runtimePermissionsNeverRequestLocationOnAnyApiLevel() {
        val api31Plus = CompanionBlePermissions.requiredRuntimePermissions(Build.VERSION_CODES.S)
        assertEquals(
            listOf(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT),
            api31Plus,
        )
        assertFalse(Manifest.permission.ACCESS_FINE_LOCATION in api31Plus)
        assertFalse(Manifest.permission.ACCESS_COARSE_LOCATION in api31Plus)

        val api30 = CompanionBlePermissions.requiredRuntimePermissions(Build.VERSION_CODES.R)
        assertTrue(api30.isEmpty())
    }

    @Test
    fun androidTransportFailsClosedWhenPermissionsOrBleUnavailableAndStopIsIdempotent() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val gate = CompanionGate().apply { bind("watch-01") }
            val transport = AndroidCompanionBleTransport(
                context = context,
                gate = gate,
                allowlist = CompanionDeviceAllowlist(listOf("AA:BB:CC:DD:EE:01")),
                scope = scope,
            )

            assertFalse(CompanionBlePermissions.hasConnectPermission(context, Build.VERSION_CODES.S))
            assertFalse(CompanionBlePermissions.hasScanPermission(context, Build.VERSION_CODES.S))

            transport.start()
            val state = transport.state.value
            assertTrue(state is CompanionBleSession.State.Unavailable)
            val reason = (state as CompanionBleSession.State.Unavailable).reason
            assertTrue(
                reason == CompanionBleSession.UnavailableReason.BLE_UNSUPPORTED ||
                    reason == CompanionBleSession.UnavailableReason.PERMISSION_DENIED,
            )

            transport.stop()
            transport.stop()
            assertEquals(CompanionBleSession.State.Stopped, transport.state.value)
        } finally {
            scope.cancel()
        }
    }
}
