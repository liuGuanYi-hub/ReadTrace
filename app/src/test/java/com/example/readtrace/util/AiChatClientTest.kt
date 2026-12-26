package com.example.readtrace.util

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AiChatClientTest {

    @Test
    fun shouldUseCloudProxyRequiresToggleLoginAndBaseUrl() {
        assertTrue(AiChatClient.shouldUseCloudProxy(proxyEnabled = true, cloudLoggedIn = true, cloudBaseUrl = "https://readtrace-sync-server.onrender.com"))
        assertFalse(AiChatClient.shouldUseCloudProxy(proxyEnabled = false, cloudLoggedIn = true, cloudBaseUrl = "https://readtrace-sync-server.onrender.com"))
        assertFalse(AiChatClient.shouldUseCloudProxy(proxyEnabled = true, cloudLoggedIn = false, cloudBaseUrl = "https://readtrace-sync-server.onrender.com"))
        assertFalse(AiChatClient.shouldUseCloudProxy(proxyEnabled = true, cloudLoggedIn = true, cloudBaseUrl = ""))
    }
}
