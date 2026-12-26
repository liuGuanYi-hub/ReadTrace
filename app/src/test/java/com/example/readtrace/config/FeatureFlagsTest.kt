package com.example.readtrace.config

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FeatureFlagsTest {

    @Test
    fun shouldShowCommunityPublishEntry_respectsBuildFlagWhenNoOverride() {
        assertTrue(FeatureFlags.shouldShowCommunityPublishEntry(buildEnabled = true, preferenceOverride = null))
        assertFalse(FeatureFlags.shouldShowCommunityPublishEntry(buildEnabled = false, preferenceOverride = null))
    }

    @Test
    fun shouldShowCommunityPublishEntry_preferenceOverrideTakesPrecedence() {
        assertFalse(FeatureFlags.shouldShowCommunityPublishEntry(buildEnabled = true, preferenceOverride = false))
        assertTrue(FeatureFlags.shouldShowCommunityPublishEntry(buildEnabled = false, preferenceOverride = true))
    }
}
