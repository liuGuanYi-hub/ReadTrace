package com.example.readtrace.sync

import com.example.readtrace.BackupActivity
import com.example.readtrace.auth.CloudAuthManager
import com.example.readtrace.auth.HttpRemoteAuthProvider
import com.example.readtrace.auth.LocalOnlyRemoteAuthProvider
import com.example.readtrace.auth.RemoteAuthProvider
import com.example.readtrace.auth.RemoteAuthProviders
import com.example.readtrace.model.AuthStatus
import com.sun.net.httpserver.HttpServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.net.InetSocketAddress
import java.nio.charset.StandardCharsets

class RemoteAuthAndSyncClientTest {

    private lateinit var server: HttpServer
    private lateinit var baseUrl: String

    @Before
    fun setUp() {
        server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/auth/otp/send") { ex ->
            val body = """{"sent":true,"cooldownSeconds":60,"expiresInSeconds":300}""".toByteArray(StandardCharsets.UTF_8)
            ex.sendResponseHeaders(200, body.size.toLong())
            ex.responseBody.use { it.write(body) }
            ex.close()
        }
        server.createContext("/auth/otp/verify") { ex ->
            val body = """{"accessToken":"acc-1","refreshToken":"ref-1","expiresInSeconds":604800,"refreshExpiresInSeconds":2592000,"user":{"id":7,"email":"u@example.com","nickname":"小阅","bio":"记书人","hasPassword":true,"createdAtEpochMs":1000}}"""
                .toByteArray(StandardCharsets.UTF_8)
            ex.sendResponseHeaders(200, body.size.toLong())
            ex.responseBody.use { it.write(body) }
            ex.close()
        }
        server.createContext("/auth/login/password") { ex ->
            val body = """{"accessToken":"acc-pw","refreshToken":"ref-pw","expiresInSeconds":604800,"refreshExpiresInSeconds":2592000,"user":{"id":7,"email":"u@example.com","nickname":"小阅","avatarKey":"ink_moss","bio":"记书人","hasPassword":true,"createdAtEpochMs":1000}}"""
                .toByteArray(StandardCharsets.UTF_8)
            ex.sendResponseHeaders(200, body.size.toLong())
            ex.responseBody.use { it.write(body) }
            ex.close()
        }
        server.createContext("/auth/profile") { ex ->
            assertEquals("PUT", ex.requestMethod)
            val body = """{"id":7,"email":"u@example.com","nickname":"新昵称","avatarKey":"time_capsule","bio":"新简介","hasPassword":true,"profileUpdatedAtEpochMs":2000}"""
                .toByteArray(StandardCharsets.UTF_8)
            ex.sendResponseHeaders(200, body.size.toLong())
            ex.responseBody.use { it.write(body) }
            ex.close()
        }
        server.createContext("/auth/sessions") { ex ->
            val body = if (ex.requestMethod == "DELETE") {
                """{"revoked":true}"""
            } else {
                """{"sessions":[{"id":1,"deviceName":"Pixel 9","createdAtEpochMs":1000,"expiresAtEpochMs":5000,"current":true},{"id":2,"deviceName":"ReadTrace-Web","createdAtEpochMs":2000,"expiresAtEpochMs":6000,"current":false}]}"""
            }.toByteArray(StandardCharsets.UTF_8)
            ex.sendResponseHeaders(200, body.size.toLong())
            ex.responseBody.use { it.write(body) }
            ex.close()
        }
        server.createContext("/auth/account") { ex ->
            assertEquals("DELETE", ex.requestMethod)
            assertEquals("Bearer acc-1", ex.requestHeaders.getFirst("Authorization"))
            val body = """{"deleted":true}""".toByteArray(StandardCharsets.UTF_8)
            ex.sendResponseHeaders(200, body.size.toLong())
            ex.responseBody.use { it.write(body) }
            ex.close()
        }
        server.createContext("/sync/push") { ex ->
            assertEquals("Bearer acc-1", ex.requestHeaders.getFirst("Authorization"))
            val body = """
                {
                  "accepted":[{"entityType":"books","syncId":"b-1","rev":2,"seq":10,"updatedAtEpochMs":2000,"deletedAtEpochMs":null,"payload":{"title":"沙丘"}}],
                  "conflicts":[{"reason":"REV_MISMATCH","serverRecord":{"entityType":"notes","syncId":"n-1","rev":4,"seq":9,"updatedAtEpochMs":3000,"deletedAtEpochMs":3000,"payload":{}}}],
                  "serverCursor":10
                }
            """.trimIndent().toByteArray(StandardCharsets.UTF_8)
            ex.sendResponseHeaders(200, body.size.toLong())
            ex.responseBody.use { it.write(body) }
            ex.close()
        }
        server.createContext("/sync/pull") { ex ->
            val body = """
                {
                  "changes":[{"entityType":"books","syncId":"b-1","rev":2,"seq":10,"updatedAtEpochMs":2000,"deletedAtEpochMs":null,"payload":{"title":"沙丘"}}],
                  "nextCursor":10,
                  "hasMore":false
                }
            """.trimIndent().toByteArray(StandardCharsets.UTF_8)
            ex.sendResponseHeaders(200, body.size.toLong())
            ex.responseBody.use { it.write(body) }
            ex.close()
        }
        server.createContext("/sync/snapshots/42") { ex ->
            assertEquals("GET", ex.requestMethod)
            val body = """
                {
                  "id":42,
                  "label":"改版前备份",
                  "cursorSeq":120,
                  "recordCount":18,
                  "sizeBytes":2048,
                  "createdAtEpochMs":5000,
                  "entityCounts":{"books":5,"notes":10,"book_mindprints":3},
                  "currentEntityCounts":{"books":6,"notes":12,"book_mindprints":3},
                  "addedSinceSnapshot":3,
                  "removedSinceSnapshot":0,
                  "modifiedSinceSnapshot":1,
                  "sampleAddedBooks":["三体"],
                  "sampleRemovedBooks":[],
                  "sampleModifiedBooks":["沙丘"]
                }
            """.trimIndent().toByteArray(StandardCharsets.UTF_8)
            ex.sendResponseHeaders(200, body.size.toLong())
            ex.responseBody.use { it.write(body) }
            ex.close()
        }
        server.start()
        baseUrl = "http://127.0.0.1:${server.address.port}"
    }

    @After
    fun tearDown() {
        server.stop(0)
    }

    @Test
    fun authProviderHandlesOtpVerifyAndDeleteAccount() {
        val provider = HttpRemoteAuthProvider(baseUrl)
        val otp = provider.requestEmailOtp("u@example.com") as RemoteAuthProvider.Result.Success
        assertTrue(otp.data.sent)
        assertEquals(60L, otp.data.cooldownSeconds)

        val session = provider.verifyEmailOtp("u@example.com", "123456", "TestDevice") as RemoteAuthProvider.Result.Success
        assertEquals(AuthStatus.AUTHENTICATED, session.data.status)
        assertEquals("acc-1", session.data.token)
        assertEquals("CLOUD-7", session.data.account?.userId)

        val del = provider.deleteAccount("acc-1")
        assertTrue(del is RemoteAuthProvider.Result.Success)
    }

    @Test
    fun authProviderHandlesPasswordLoginProfileAndSessions() {
        val provider = HttpRemoteAuthProvider(baseUrl)
        val login = provider.loginWithPassword("u@example.com", "StrongPass123", "Pixel 9") as RemoteAuthProvider.Result.Success
        assertEquals("小阅", login.data.profile.nickname)
        assertEquals("ink_moss", login.data.profile.avatarKey)
        assertTrue(login.data.profile.hasPassword)

        val updated = provider.updateProfile("acc-pw", "新昵称", "time_capsule", "新简介") as RemoteAuthProvider.Result.Success
        assertEquals("新昵称", updated.data.nickname)
        assertEquals("time_capsule", updated.data.avatarKey)

        val sessions = provider.listSessions("acc-pw") as RemoteAuthProvider.Result.Success
        assertEquals(2, sessions.data.size)
        assertTrue(sessions.data[0].current)
        assertFalse(sessions.data[1].current)

        val revoked = provider.revokeSession("acc-pw", 2L)
        assertTrue(revoked is RemoteAuthProvider.Result.Success)
    }

    @Test
    fun syncClientParsesAcceptedConflictsAndPullPagination() {
        val client = RemoteSyncClient(baseUrl)
        val push = client.push(
            "acc-1",
            cursor = 8L,
            changes = listOf(
                RemoteSyncClient.PushChange("books", "b-1", 1L, 2000L, null, """{"title":"沙丘"}"""),
            ),
        ) as RemoteSyncClient.Result.Success
        assertEquals(10L, push.data.serverCursor)
        assertEquals(1, push.data.accepted.size)
        assertEquals(2L, push.data.accepted[0].record.rev)
        assertEquals(1, push.data.conflicts.size)
        assertTrue(push.data.conflicts[0].serverRecord.record.isTombstone)

        val pull = client.pull("acc-1", cursor = 0L, limit = 100) as RemoteSyncClient.Result.Success
        assertFalse(pull.data.hasMore)
        assertEquals(10L, pull.data.nextCursor)
        assertEquals("b-1", pull.data.changes.first().record.syncId)
    }

    @Test
    fun providersSwitchCleanlyBasedOnCloudBaseUrl() {
        assertTrue(RemoteAuthProviders.resolve("") === LocalOnlyRemoteAuthProvider)
        assertTrue(RemoteAuthProviders.resolve("   ") === LocalOnlyRemoteAuthProvider)
        assertTrue(RemoteAuthProviders.resolve("ftp://bad.example") === LocalOnlyRemoteAuthProvider)
        assertEquals(null, RemoteAuthProviders.syncClient(""))
        assertFalse(RemoteAuthProviders.isCloudConfigured(""))

        assertTrue(RemoteAuthProviders.resolve(baseUrl) is HttpRemoteAuthProvider)
        assertTrue(RemoteAuthProviders.syncClient(baseUrl) != null)
        assertTrue(RemoteAuthProviders.isCloudConfigured(baseUrl))
    }

    @Test
    fun authManagerMatchesServerErrorCodesForRefreshAndExpiry() {
        assertTrue(CloudAuthManager.shouldRefreshForErrorCode("HTTP_401"))
        assertTrue(CloudAuthManager.shouldRefreshForErrorCode("UNAUTHORIZED"))
        assertTrue(CloudAuthManager.shouldRefreshForErrorCode("TOKEN_EXPIRED"))
        assertFalse(CloudAuthManager.shouldRefreshForErrorCode("INVALID_OTP"))
        assertFalse(CloudAuthManager.shouldRefreshForErrorCode(null))

        assertTrue(CloudAuthManager.isRefreshTokenInvalid("INVALID_REFRESH_TOKEN"))
        assertTrue(CloudAuthManager.isRefreshTokenInvalid("REFRESH_TOKEN_EXPIRED"))
        assertTrue(CloudAuthManager.isRefreshTokenInvalid("UNAUTHORIZED"))
        assertTrue(CloudAuthManager.isRefreshTokenInvalid("HTTP_401"))
        assertFalse(CloudAuthManager.isRefreshTokenInvalid("NETWORK_ERROR"))
    }

    @Test
    fun authProviderPreservesServerErrorCodeOn401Json() {
        server.createContext("/auth/me") { ex ->
            val body = """{"error":"TOKEN_EXPIRED","message":"登录已过期"}""".toByteArray(StandardCharsets.UTF_8)
            ex.sendResponseHeaders(401, body.size.toLong())
            ex.responseBody.use { it.write(body) }
            ex.close()
        }
        val provider = HttpRemoteAuthProvider(baseUrl)
        val res = provider.getProfile("expired-token") as RemoteAuthProvider.Result.Failure
        assertEquals("TOKEN_EXPIRED", res.errorCode)
        assertTrue(CloudAuthManager.shouldRefreshForErrorCode(res.errorCode))
    }

    @Test
    fun syncClientParsesSnapshotDetailAndBackupHelpersWork() {
        val client = RemoteSyncClient(baseUrl)
        val detail = client.getSnapshotDetail("acc-1", 42L) as RemoteSyncClient.Result.Success
        assertEquals(42L, detail.data.id)
        assertEquals(5, detail.data.entityCounts["books"])
        assertEquals(6, detail.data.currentEntityCounts["books"])
        assertEquals(3, detail.data.addedSinceSnapshot)
        assertEquals(1, detail.data.modifiedSinceSnapshot)
        assertEquals(listOf("三体"), detail.data.sampleAddedBooks)
        assertEquals(listOf("沙丘"), detail.data.sampleModifiedBooks)

        assertTrue(BackupActivity.shouldAutoRetrySnapshotError(-1))
        assertTrue(BackupActivity.shouldAutoRetrySnapshotError(502))
        assertTrue(BackupActivity.shouldAutoRetrySnapshotError(503))
        assertTrue(BackupActivity.shouldAutoRetrySnapshotError(429))
        assertFalse(BackupActivity.shouldAutoRetrySnapshotError(401))
        assertFalse(BackupActivity.shouldAutoRetrySnapshotError(404))

        assertEquals("作品", BackupActivity.entityTypeDisplayName("books"))
        assertEquals("跨端偏好", BackupActivity.entityTypeDisplayName("user_settings"))

        val summary = BackupActivity.formatArchiveSummary(
            totalWorks = 12,
            totalNotes = 34,
            finishedCount = 7,
            ongoingCount = 2,
            wishlistCount = 3,
            avgRating = 8.65,
            mediaBreakdown = listOf("书籍 8", "电影 4"),
            topTags = listOf("科幻", "文学"),
            snapshotLine = "改版前备份",
        )
        assertTrue(summary.contains("12 部"))
        assertTrue(summary.contains("34 条"))
        assertTrue(summary.contains("8.7 / 10"))
        assertTrue(summary.contains("书籍 8 · 电影 4"))
        assertTrue(summary.contains("改版前备份"))
    }
}
