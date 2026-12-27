package com.example.readtrace.auth

import android.app.Application
import android.content.Context
import com.example.readtrace.model.AuthStatus
import com.example.readtrace.model.LoginType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class CloudAuthManagerTest {

    private lateinit var context: Context

    @Before
    fun setUp() {
        context = RuntimeEnvironment.getApplication()
        context.getSharedPreferences("readtrace_cloud_prefs", Context.MODE_PRIVATE).edit().clear().commit()
        context.getSharedPreferences("curator_account_prefs", Context.MODE_PRIVATE).edit().clear().commit()
        CuratorAccountManager.getInstance(context).logout()
    }

    private fun seedStaleCloudPass(userId: String = "CLOUD-1") {
        val manager = CuratorAccountManager.getInstance(context)
        manager.login(
            email = "demo@example.com",
            nickname = "测试馆长",
            loginType = LoginType.MANUAL,
            curatorTitle = "云端同步账号",
        ) { created ->
            manager.updateAccount(created.copy(userId = userId))
        }
        CloudAuthManager.updateSyncStats(context, cursor = 2859L, summary = "ok", error = null, timestampMs = 123456L)
    }

    @Test
    fun `isSameServerUrl ignores case and trailing slash`() {
        assertTrue(CloudAuthManager.isSameServerUrl("https://Example.com/", "https://example.com"))
        assertFalse(CloudAuthManager.isSameServerUrl("http://10.0.2.2:18080", "https://example.com"))
    }

    @Test
    fun `activeBaseUrl defaults to production Render backend without override`() {
        assertEquals("https://readtrace-sync-server.onrender.com", CloudAuthManager.activeBaseUrl(context))
    }

    @Test
    fun `friendlyCloudNetworkError translates timeout and stream errors into readable Chinese`() {
        val timeoutMsg = com.example.readtrace.util.NetClient.friendlyCloudNetworkError("timeout")
        assertTrue(timeoutMsg.contains("超时") && timeoutMsg.contains("30～60"))
        val eofMsg = com.example.readtrace.util.NetClient.friendlyCloudNetworkError("unexpected end of stream on Address@123")
        assertTrue(eofMsg.contains("中断"))
        val hostMsg = com.example.readtrace.util.NetClient.friendlyCloudNetworkError("Unable to resolve host")
        assertTrue(hostMsg.contains("域名"))
    }

    @Test
    fun `reconcileStaleCloudPass resets orphaned CLOUD pass to guest and clears sync meta`() {
        seedStaleCloudPass("CLOUD-1")
        assertEquals(AuthStatus.AUTHENTICATED, CuratorAccountManager.getInstance(context).authStatus)
        assertEquals(2859L, CloudAuthManager.lastCursor(context))

        val cleaned = CloudAuthManager.reconcileStaleCloudPass(context)
        assertTrue(cleaned)
        assertEquals(AuthStatus.GUEST, CuratorAccountManager.getInstance(context).authStatus)
        assertEquals(0L, CloudAuthManager.lastCursor(context))
        assertEquals(0L, CloudAuthManager.lastSyncAt(context))
    }

    @Test
    fun `reconcileStaleCloudPass preserves local non-cloud account`() {
        val manager = CuratorAccountManager.getInstance(context)
        manager.login(email = "local@example.com", nickname = "本地馆长", loginType = LoginType.MANUAL) { created ->
            manager.updateAccount(created.copy(userId = "RT-1234-2026"))
        }

        val cleaned = CloudAuthManager.reconcileStaleCloudPass(context)
        assertFalse(cleaned)
        assertEquals(AuthStatus.AUTHENTICATED, manager.authStatus)
        assertEquals("RT-1234-2026", manager.currentAccount?.userId)
    }

    @Test
    fun `saveBaseUrlOverride clears stale cloud pass when switching to another server`() {
        assertTrue(CloudAuthManager.saveBaseUrlOverride(context, "https://server-a.example.com"))
        seedStaleCloudPass("CLOUD-1")

        // 同一地址仅差斜杠：不误清
        assertTrue(CloudAuthManager.saveBaseUrlOverride(context, "https://server-a.example.com/"))
        assertEquals(AuthStatus.AUTHENTICATED, CuratorAccountManager.getInstance(context).authStatus)
        assertEquals(2859L, CloudAuthManager.lastCursor(context))

        // 切换不同地址：立即清理残留 CLOUD-* 通行卡与游标
        assertTrue(CloudAuthManager.saveBaseUrlOverride(context, "https://server-b.example.com"))
        assertEquals(AuthStatus.GUEST, CuratorAccountManager.getInstance(context).authStatus)
        assertEquals(0L, CloudAuthManager.lastCursor(context))
    }

    @Test
    fun `cloud auth connection label and retry classification reflect real server state`() {
        val url = "https://readtrace-sync-server.onrender.com"
        assertEquals("配置后端", com.example.readtrace.ui.CloudAuthActivity.resolveConnStateLabel(com.example.readtrace.ui.CloudAuthActivity.ConnState.CHECKING, "", isDebug = false))
        assertEquals("唤醒中…", com.example.readtrace.ui.CloudAuthActivity.resolveConnStateLabel(com.example.readtrace.ui.CloudAuthActivity.ConnState.CHECKING, url, isDebug = false))
        assertEquals("唤醒中 12s", com.example.readtrace.ui.CloudAuthActivity.resolveConnStateLabel(com.example.readtrace.ui.CloudAuthActivity.ConnState.CHECKING, url, isDebug = false, elapsedSec = 12))
        assertEquals("云端在线", com.example.readtrace.ui.CloudAuthActivity.resolveConnStateLabel(com.example.readtrace.ui.CloudAuthActivity.ConnState.ONLINE, url, isDebug = false))
        assertEquals("暂未连通", com.example.readtrace.ui.CloudAuthActivity.resolveConnStateLabel(com.example.readtrace.ui.CloudAuthActivity.ConnState.OFFLINE, url, isDebug = false))
        assertEquals("readtrace-sync-server.onrender.com", com.example.readtrace.ui.CloudAuthActivity.resolveConnStateLabel(com.example.readtrace.ui.CloudAuthActivity.ConnState.ONLINE, url, isDebug = true))

        assertTrue(com.example.readtrace.ui.CloudAuthActivity.isRetryableCloudError("NETWORK_ERROR", "连接失败"))
        assertTrue(com.example.readtrace.ui.CloudAuthActivity.isRetryableCloudError("HTTP_503", "Service Unavailable"))
        assertTrue(com.example.readtrace.ui.CloudAuthActivity.isRetryableCloudError(null, "云端服务响应超时（免费实例刚唤醒可能需 30～60 秒）"))
        assertFalse(com.example.readtrace.ui.CloudAuthActivity.isRetryableCloudError("HTTP_401", "邮箱或密码错误"))

        assertEquals(1, com.example.readtrace.ui.CloudAuthActivity.wakeProgressSeconds(200L))
        assertEquals(15, com.example.readtrace.ui.CloudAuthActivity.wakeProgressSeconds(15_400L))
        assertEquals(65, com.example.readtrace.ui.CloudAuthActivity.wakeProgressSeconds(99_000L))
    }
}
