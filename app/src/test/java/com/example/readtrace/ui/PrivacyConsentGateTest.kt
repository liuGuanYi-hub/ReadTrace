package com.example.readtrace.ui

import android.app.Application
import android.content.Context
import com.example.readtrace.data.UserPreferencesManager
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class PrivacyConsentGateTest {

    @Test
    fun startupNetworkIsBlockedUntilPrivacyConsentAccepted() {
        val context: Context = RuntimeEnvironment.getApplication()
        UserPreferencesManager.setPrivacyConsentAccepted(context, false)

        assertFalse(UserPreferencesManager.isPrivacyConsentAccepted(context))
        assertFalse(PrivacyConsentDialog.shouldAllowStartupNetwork(UserPreferencesManager.isPrivacyConsentAccepted(context)))

        UserPreferencesManager.setPrivacyConsentAccepted(context, true)
        assertTrue(UserPreferencesManager.isPrivacyConsentAccepted(context))
        assertTrue(PrivacyConsentDialog.shouldAllowStartupNetwork(UserPreferencesManager.isPrivacyConsentAccepted(context)))
    }
}
