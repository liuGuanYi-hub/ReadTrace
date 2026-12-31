package com.example.readtrace.update

import android.app.Application
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class AppUpdateManagerTest {

    @Test
    fun semverAndVersionCodeComparisonWorksAccurately() {
        assertEquals("1.0.21", AppUpdateManager.normalizeVersionName(" v1.0.21 "))
        assertEquals(0, AppUpdateManager.compareSemver("v1.0.21", "1.0.21"))
        assertTrue(AppUpdateManager.compareSemver("1.0.22", "1.0.21") > 0)
        assertTrue(AppUpdateManager.compareSemver("1.0.9", "1.0.21") < 0)
        assertTrue(AppUpdateManager.compareSemver("1.1.0", "1.0.99") > 0)
        assertTrue(AppUpdateManager.compareSemver("2.0", "1.9.9") > 0)

        assertTrue(AppUpdateManager.isUpdateAvailable("1.0.21", 57, "1.0.22", 58))
        assertTrue(AppUpdateManager.isUpdateAvailable("1.0.21", 57, "1.0.21", 58))
        assertFalse(AppUpdateManager.isUpdateAvailable("1.0.21", 57, "1.0.21", 57))
        assertFalse(AppUpdateManager.isUpdateAvailable("1.0.22", 58, "1.0.21", 57))
        // GitHub Release 缺 versionCode 时退回 semver 比较
        assertTrue(AppUpdateManager.isUpdateAvailable("1.0.21", 57, "1.0.22", 0))
        assertFalse(AppUpdateManager.isUpdateAvailable("1.0.21", 57, "1.0.21", 0))
    }

    @Test
    fun downloadUrlAllowlistBlocksHttpAndUntrustedHosts() {
        assertTrue(AppUpdateManager.isAllowedDownloadUrl("https://github.com/liuGuanYi-hub/ReadTrace/releases/download/v1.0.22/ReadTrace-v1.0.22-universal-release.apk"))
        assertTrue(AppUpdateManager.isAllowedDownloadUrl("https://objects.githubusercontent.com/github-production-release-asset/abc"))
        assertTrue(AppUpdateManager.isAllowedDownloadUrl("https://cdn.jsdelivr.net/gh/liuGuanYi-hub/readtrace-content@main/app.apk"))
        assertTrue(AppUpdateManager.isAllowedDownloadUrl("https://gcore.jsdelivr.net/gh/liuGuanYi-hub/readtrace-content@main/app.apk"))
        assertTrue(AppUpdateManager.isAllowedDownloadUrl("https://testingcf.jsdelivr.net/gh/liuGuanYi-hub/readtrace-content@main/app.apk"))

        assertFalse(AppUpdateManager.isAllowedDownloadUrl("http://github.com/liuGuanYi-hub/ReadTrace/releases/download/v1.0.22/a.apk"))
        assertFalse(AppUpdateManager.isAllowedDownloadUrl("https://evil.example.com/a.apk"))
        assertFalse(AppUpdateManager.isAllowedDownloadUrl("https://github.com.evil.com/a.apk"))
        assertFalse(AppUpdateManager.isAllowedDownloadUrl(""))
    }

    @Test
    fun parsesVersionJsonAndGitHubReleaseWithSha256Sums() {
        val validSha = "a".repeat(64)
        val versionJson = """
            {
              "versionName": "v1.0.22",
              "versionCode": 58,
              "releaseDate": "2026-12-30",
              "title": "应用内更新上线",
              "notes": ["支持双通道版本检测", "支持 SHA-256 校验"],
              "apkUrl": "https://github.com/liuGuanYi-hub/ReadTrace/releases/download/v1.0.22/ReadTrace-v1.0.22-universal-release.apk",
              "sha256": "$validSha",
              "sizeBytes": 4854892
            }
        """.trimIndent()

        val parsed = AppUpdateManager.parseVersionJson(versionJson)
        assertNotNull(parsed)
        assertEquals("1.0.22", parsed!!.versionName)
        assertEquals(58L, parsed.versionCode)
        assertEquals(2, parsed.notes.size)
        assertEquals(validSha, parsed.sha256)
        assertEquals("content-repo", parsed.source)
        assertNull(AppUpdateManager.parseVersionJson("{invalid"))

        val ghJson = """
            {
              "tag_name": "v1.0.22",
              "name": "阅痕 ReadTrace v1.0.22",
              "published_at": "2026-12-30T10:00:00Z",
              "html_url": "https://github.com/liuGuanYi-hub/ReadTrace/releases/tag/v1.0.22",
              "draft": false,
              "body": "## 更新内容\n- 修复若干问题\n* 新增应用内更新",
              "assets": [
                {
                  "name": "ReadTrace-v1.0.22-debug.apk",
                  "size": 20000000,
                  "browser_download_url": "https://github.com/liuGuanYi-hub/ReadTrace/releases/download/v1.0.22/ReadTrace-v1.0.22-debug.apk"
                },
                {
                  "name": "ReadTrace-v1.0.22-universal-release.apk",
                  "size": 4854892,
                  "browser_download_url": "https://github.com/liuGuanYi-hub/ReadTrace/releases/download/v1.0.22/ReadTrace-v1.0.22-universal-release.apk"
                }
              ]
            }
        """.trimIndent()
        val shaFile = """
            $validSha  ReadTrace-v1.0.22-universal-release.apk
            ${"b".repeat(64)} *ReadTrace-v1.0.22-debug.apk
        """.trimIndent()

        val ghInfo = AppUpdateManager.parseGitHubReleaseJson(ghJson, shaFile)
        assertNotNull(ghInfo)
        assertEquals("1.0.22", ghInfo!!.versionName)
        assertTrue(ghInfo.apkUrl.endsWith("universal-release.apk"))
        assertEquals(validSha, ghInfo.sha256)
        assertEquals(listOf("修复若干问题", "新增应用内更新"), ghInfo.notes)
        assertEquals("github-releases", ghInfo.source)
    }

    @Test
    fun sha256HexMatchesKnownDigestAndPrivacyGateBlocksAutoCheck() {
        val tmp = File.createTempFile("rt_sha_test", ".bin")
        try {
            tmp.writeText("readtrace", Charsets.UTF_8)
            // echo -n "readtrace" | sha256sum
            val digest = AppUpdateManager.sha256Hex(tmp)
            assertEquals(64, digest.length)
            assertEquals(
                java.security.MessageDigest.getInstance("SHA-256")
                    .digest("readtrace".toByteArray(Charsets.UTF_8))
                    .joinToString("") { "%02x".format(it) },
                digest,
            )
        } finally {
            tmp.delete()
        }

        val now = 1_000_000_000L
        assertFalse(AppUpdateManager.shouldAutoCheck(consentAccepted = false, nowMs = now, lastCheckAtMs = 0L))
        assertTrue(AppUpdateManager.shouldAutoCheck(consentAccepted = true, nowMs = now, lastCheckAtMs = 0L))
        assertFalse(AppUpdateManager.shouldAutoCheck(consentAccepted = true, nowMs = now, lastCheckAtMs = now - 60_000L))
        assertTrue(
            AppUpdateManager.shouldAutoCheck(
                consentAccepted = true,
                nowMs = now,
                lastCheckAtMs = now - AppUpdateManager.CHECK_INTERVAL_MS,
            ),
        )
    }

    @Test
    fun ignoreVersionMatchesByCodeOrName() {
        val ctx = RuntimeEnvironment.getApplication()
        val info = AppUpdateManager.UpdateInfo(
            versionName = "1.0.22",
            versionCode = 58,
            releaseDate = "2026-12-30",
            title = "新版",
            notes = emptyList(),
            apkUrl = "",
            sha256 = "",
            sizeBytes = 0,
            releasePageUrl = AppUpdateManager.GITHUB_RELEASES_PAGE,
            source = "content-repo",
        )
        assertFalse(AppUpdateManager.isVersionIgnored(ctx, info))
        AppUpdateManager.ignoreVersion(ctx, info)
        assertTrue(AppUpdateManager.isVersionIgnored(ctx, info))
        assertFalse(AppUpdateManager.isVersionIgnored(ctx, info.copy(versionName = "1.0.23", versionCode = 59)))
    }

    @Test
    fun friendlyUpdateErrorAndVersionUpgradeCleanupWork() {
        assertTrue(AppUpdateManager.friendlyUpdateNetworkError("Unable to resolve host github.com").contains("更新服务器"))
        assertFalse(AppUpdateManager.friendlyUpdateNetworkError("Unable to resolve host github.com").contains("云端"))
        assertTrue(AppUpdateManager.friendlyUpdateNetworkError("SocketTimeoutException: timed out").contains("超时"))
        assertTrue(AppUpdateManager.friendlyUpdateNetworkError("FileNotFoundException: ENOENT").contains("存储空间"))

        val staticInfo = AppUpdateManager.parseVersionJson(
            """{"versionName":"1.0.23","versionCode":59,"apkUrl":"https://github.com/a/b/c.apk"}""",
            source = "github-release-static",
        )
        assertEquals("github-release-static", staticInfo?.source)

        val ctx = RuntimeEnvironment.getApplication()
        val updates = File(ctx.filesDir, "updates").apply { mkdirs() }
        val staleApk = File(updates, "readtrace-update-1.0.21.apk").apply { writeText("old") }
        val legacyDir = ctx.externalCacheDir?.let { File(it, "updates").apply { mkdirs() } }
        val legacyPart = legacyDir?.let { File(it, "old.apk.part").apply { writeText("part") } }

        // 首次记录版本时立即清掉历史残留，重复同版本调用不再重复清理
        AppUpdateManager.cleanupStaleApksIfVersionChanged(ctx)
        assertFalse(staleApk.exists())
        if (legacyPart != null) assertFalse(legacyPart.exists())
        val keep = File(updates, "keep.apk").apply { writeText("new") }
        assertFalse(AppUpdateManager.cleanupStaleApksIfVersionChanged(ctx))
        assertTrue(keep.exists())
        keep.delete()
    }
}
