package com.example.ui.auth

import androidx.test.core.app.ApplicationProvider
import android.content.Context
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class GoogleAuthConfigurationTest {
    @Test fun missingGoogleServicesResourceIsHandled() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        if (context.resources.getIdentifier("default_web_client_id", "string", context.packageName) == 0) {
            assertNull(context.googleWebClientId())
        }
    }
}
