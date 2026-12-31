package com.example.readtrace.update

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.util.Log
import androidx.core.content.FileProvider
import com.example.readtrace.data.UserPreferencesManager
import com.example.readtrace.util.ContentRepoClient
import com.example.readtrace.util.NetClient
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import java.security.MessageDigest
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean

/**
 * 应用内版本检测、SHA-256 校验与 APK 下载安装管理器。
 *
 * 双通道版本源（零额外付费组件、免 GitHub API 限流）：
 * 1. 首选：`readtrace-content/version.json`（走 jsDelivr 四镜像 + raw，零 API 限流、国内可达性更好）；
 * 2. 回退：GitHub Releases API（`releases/latest` + `sha256sums.txt`）。
 *
 * 安全约束：
 * - 静默自动检查严格受 [UserPreferencesManager.isPrivacyConsentAccepted] 门控，同意前绝不联网；
 * - 仅允许 `https://` 且命中白名单域名的下载链接（手动逐跳校验 302 重定向目标）；
 * - 若清单或 `sha256sums.txt` 提供 SHA-256，下载后强制校验，不匹配立即删除并报错；
 * - 安装通过 `FileProvider` 授权 `content://` URI，适配 Android 7.0+。
 */
object AppUpdateManager {

    private const val TAG = "AppUpdateManager"

    const val GITHUB_OWNER_REPO = "liuGuanYi-hub/ReadTrace"
    const val GITHUB_LATEST_VERSION_JSON = "https://github.com/$GITHUB_OWNER_REPO/releases/latest/download/version.json"
    const val GITHUB_RELEASES_API = "https://api.github.com/repos/$GITHUB_OWNER_REPO/releases/latest"
    const val GITHUB_RELEASES_PAGE = "https://github.com/$GITHUB_OWNER_REPO/releases/latest"

    private const val PREFS_NAME = "readtrace_app_update"
    private const val KEY_LAST_CHECK_AT = "last_check_at_ms"
    private const val KEY_IGNORED_VERSION_NAME = "ignored_version_name"
    private const val KEY_IGNORED_VERSION_CODE = "ignored_version_code"
    private const val KEY_CACHED_LATEST_NAME = "cached_latest_version_name"
    private const val KEY_CACHED_LATEST_CODE = "cached_latest_version_code"
    private const val KEY_LAST_SEEN_VERSION_CODE = "last_seen_version_code"

    const val CHECK_INTERVAL_MS = 24L * 60 * 60 * 1000
    private const val UPDATE_DIR_NAME = "updates"
    private const val MAX_REDIRECTS = 5
    private const val UA = "ReadTrace-Updater/1.0 (+https://github.com/$GITHUB_OWNER_REPO)"
    private const val DOWNLOAD_CONNECT_TIMEOUT_MS = 15_000
    private const val DOWNLOAD_READ_TIMEOUT_MS = 30_000

    val ALLOWED_DOWNLOAD_HOSTS: Set<String> = setOf(
        "github.com",
        "objects.githubusercontent.com",
        "release-assets.githubusercontent.com",
        "cdn.jsdelivr.net",
        "gcore.jsdelivr.net",
        "fastly.jsdelivr.net",
        "testingcf.jsdelivr.net",
    )

    data class UpdateInfo(
        val versionName: String,
        val versionCode: Long,
        val releaseDate: String,
        val title: String,
        val notes: List<String>,
        val apkUrl: String,
        val sha256: String,
        val sizeBytes: Long,
        val releasePageUrl: String,
        val source: String,
    ) {
        val displayVersion: String get() = "v${normalizeVersionName(versionName)}"
    }

    sealed class CheckResult {
        data class UpdateAvailable(val info: UpdateInfo) : CheckResult()
        data class UpToDate(val currentVersionName: String, val currentVersionCode: Long) : CheckResult()
        data class Failure(val message: String, val rateLimited: Boolean = false) : CheckResult()
    }

    sealed class DownloadResult {
        data class Success(val apkFile: File) : DownloadResult()
        data object Cancelled : DownloadResult()
        data class Failure(val message: String) : DownloadResult()
    }

    sealed class InstallResult {
        data object Launched : InstallResult()
        data object NeedsPermission : InstallResult()
        data class Failure(val message: String) : InstallResult()
    }

    // ---------------------------------------------------------------- 纯函数（供单测覆盖）

    fun normalizeVersionName(raw: String?): String =
        raw?.trim().orEmpty().removePrefix("v").removePrefix("V").trim()

    /**
     * 语义版本号比较：提取各段前导整数逐段对比。
     * 返回 > 0 表示 [a] > [b]，0 表示相等，< 0 表示 [a] < [b]。
     */
    fun compareSemver(a: String?, b: String?): Int {
        val partsA = normalizeVersionName(a).split('.', '-', '+').mapNotNull { seg ->
            seg.takeWhile { it.isDigit() }.toLongOrNull()
        }
        val partsB = normalizeVersionName(b).split('.', '-', '+').mapNotNull { seg ->
            seg.takeWhile { it.isDigit() }.toLongOrNull()
        }
        val maxLen = maxOf(partsA.size, partsB.size)
        for (i in 0 until maxLen) {
            val va = partsA.getOrElse(i) { 0L }
            val vb = partsB.getOrElse(i) { 0L }
            if (va != vb) return va.compareTo(vb)
        }
        return 0
    }

    /**
     * 判断远端版本是否高于当前版本：
     * - 双方 `versionCode > 0` 时优先比 `versionCode`，相等再比 semver；
     * - 任一方缺失 `versionCode` 时直接比 semver。
     */
    fun isUpdateAvailable(
        currentVersionName: String,
        currentVersionCode: Long,
        remoteVersionName: String,
        remoteVersionCode: Long,
    ): Boolean {
        if (remoteVersionCode > 0L && currentVersionCode > 0L && remoteVersionCode != currentVersionCode) {
            return remoteVersionCode > currentVersionCode
        }
        return compareSemver(remoteVersionName, currentVersionName) > 0
    }

    fun isAllowedDownloadUrl(rawUrl: String?): Boolean {
        val url = rawUrl?.trim().orEmpty()
        if (url.isEmpty()) return false
        return runCatching {
            val uri = URI(url)
            val scheme = uri.scheme?.lowercase(Locale.ROOT)
            val host = uri.host?.lowercase(Locale.ROOT)
            scheme == "https" && host != null && host in ALLOWED_DOWNLOAD_HOSTS
        }.getOrDefault(false)
    }

    fun isSafeExternalPageUrl(rawUrl: String?): Boolean {
        val url = rawUrl?.trim().orEmpty()
        return runCatching {
            val uri = URI(url)
            uri.scheme?.lowercase(Locale.ROOT) == "https" && !uri.host.isNullOrBlank()
        }.getOrDefault(false)
    }

    fun parseSha256Sums(content: String?, targetFileName: String): String {
        if (content.isNullOrBlank() || targetFileName.isBlank()) return ""
        for (rawLine in content.lineSequence()) {
            val line = rawLine.trim()
            if (line.isEmpty() || line.startsWith("#")) continue
            val parts = line.split(Regex("\\s+"), limit = 2)
            if (parts.size < 2) continue
            val hash = parts[0].lowercase(Locale.ROOT)
            val name = parts[1].trim().removePrefix("*").substringAfterLast('/')
            if (name == targetFileName && hash.length == 64 && hash.all { it in '0'..'9' || it in 'a'..'f' }) {
                return hash
            }
        }
        return ""
    }

    /** 将底层网络异常翻译为面向更新下载场景的准确中文提示 */
    fun friendlyUpdateNetworkError(rawMessage: String?): String {
        val msg = rawMessage?.trim().orEmpty()
        val lower = msg.lowercase(Locale.ROOT)
        return when {
            lower.contains("timeout") || lower.contains("timed out") ->
                "连接更新服务器超时，请稍后重试或改用浏览器下载"
            lower.contains("unexpected end of stream") || lower.contains("eofexception") ->
                "下载连接意外中断，请重试或改用浏览器下载"
            lower.contains("unable to resolve host") || lower.contains("unknownhost") ->
                "无法解析更新服务器域名，请检查网络连接"
            lower.contains("failed to connect") || lower.contains("connection refused") ->
                "暂无法连接更新服务器，请稍后重试或改用浏览器下载"
            lower.contains("no such file") || lower.contains("filenotfound") ->
                "安装包临时文件不可用，请检查可用存储空间后重试"
            msg.isNotEmpty() -> msg
            else -> "下载失败，请稍后重试"
        }
    }

    fun parseVersionJson(jsonText: String, source: String = "content-repo"): UpdateInfo? {
        val obj = runCatching { JSONObject(jsonText) }.getOrNull() ?: return null
        val rawVersion = obj.optString("versionName").ifBlank { obj.optString("version") }
        val versionName = normalizeVersionName(rawVersion)
        if (versionName.isBlank()) return null

        val notesList = buildList {
            val notesArr = obj.optJSONArray("notes") ?: obj.optJSONArray("highlights")
            if (notesArr != null) {
                for (i in 0 until notesArr.length()) {
                    val item = notesArr.optString(i).trim()
                    if (item.isNotEmpty()) add(item)
                }
            } else {
                val notesText = obj.optString("notes").ifBlank { obj.optString("changelog") }
                notesText.lineSequence()
                    .map { it.trim().removePrefix("- ").removePrefix("• ").trim() }
                    .filter { it.isNotEmpty() }
                    .forEach { add(it) }
            }
        }

        val apkUrl = obj.optString("apkUrl").ifBlank { obj.optString("downloadUrl") }.trim()
        val sha256Raw = obj.optString("sha256").trim().lowercase(Locale.ROOT)
        val sha256 = if (sha256Raw.length == 64 && sha256Raw.all { it in '0'..'9' || it in 'a'..'f' }) sha256Raw else ""
        val pageUrl = obj.optString("releasePageUrl")
            .ifBlank { obj.optString("htmlUrl") }
            .ifBlank { GITHUB_RELEASES_PAGE }
            .trim()

        return UpdateInfo(
            versionName = versionName,
            versionCode = obj.optLong("versionCode", 0L),
            releaseDate = obj.optString("releaseDate").trim(),
            title = obj.optString("title").ifBlank { "发现新版本 v$versionName" }.trim(),
            notes = notesList,
            apkUrl = apkUrl,
            sha256 = sha256,
            sizeBytes = obj.optLong("sizeBytes", 0L).coerceAtLeast(0L),
            releasePageUrl = pageUrl,
            source = source,
        )
    }

    fun parseGitHubReleaseJson(jsonText: String, sha256SumsText: String? = null): UpdateInfo? {
        val obj = runCatching { JSONObject(jsonText) }.getOrNull() ?: return null
        if (obj.optBoolean("draft", false)) return null
        val tagName = obj.optString("tag_name").trim()
        val versionName = normalizeVersionName(tagName)
        if (versionName.isBlank()) return null

        val assets = obj.optJSONArray("assets")
        var chosenName = ""
        var chosenUrl = ""
        var chosenSize = 0L
        var fallbackName = ""
        var fallbackUrl = ""
        var fallbackSize = 0L

        if (assets != null) {
            for (i in 0 until assets.length()) {
                val asset = assets.optJSONObject(i) ?: continue
                val name = asset.optString("name").trim()
                val url = asset.optString("browser_download_url").trim()
                val size = asset.optLong("size", 0L).coerceAtLeast(0L)
                if (!name.lowercase(Locale.ROOT).endsWith(".apk") || url.isEmpty()) continue
                if (name.contains("universal-release", ignoreCase = true)) {
                    chosenName = name
                    chosenUrl = url
                    chosenSize = size
                    break
                }
                if (!name.contains("debug", ignoreCase = true) && fallbackUrl.isEmpty()) {
                    fallbackName = name
                    fallbackUrl = url
                    fallbackSize = size
                }
            }
        }

        if (chosenUrl.isEmpty()) {
            chosenName = fallbackName
            chosenUrl = fallbackUrl
            chosenSize = fallbackSize
        }

        val sha256 = parseSha256Sums(sha256SumsText, chosenName)
        val bodyLines = obj.optString("body").lineSequence()
            .map { it.trim().removePrefix("- ").removePrefix("* ").trim() }
            .filter { it.isNotEmpty() && !it.startsWith("<!--") && !it.startsWith("## ") }
            .take(8)
            .toList()

        return UpdateInfo(
            versionName = versionName,
            versionCode = 0L,
            releaseDate = obj.optString("published_at").take(10),
            title = obj.optString("name").ifBlank { "阅痕 ReadTrace v$versionName" }.trim(),
            notes = bodyLines,
            apkUrl = chosenUrl,
            sha256 = sha256,
            sizeBytes = chosenSize,
            releasePageUrl = obj.optString("html_url").ifBlank { GITHUB_RELEASES_PAGE }.trim(),
            source = "github-releases",
        )
    }

    fun sha256Hex(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        BufferedInputStream(FileInputStream(file), 16 * 1024).use { input ->
            val buf = ByteArray(16 * 1024)
            while (true) {
                val n = input.read(buf)
                if (n <= 0) break
                digest.update(buf, 0, n)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    internal fun shouldAutoCheck(
        consentAccepted: Boolean,
        nowMs: Long,
        lastCheckAtMs: Long,
        intervalMs: Long = CHECK_INTERVAL_MS,
    ): Boolean {
        if (!consentAccepted) return false
        return lastCheckAtMs <= 0L || (nowMs - lastCheckAtMs) >= intervalMs
    }

    fun formatBytes(bytes: Long): String {
        if (bytes <= 0L) return "未知大小"
        val mb = bytes / (1024.0 * 1024.0)
        return if (mb >= 1.0) String.format(Locale.ROOT, "%.1f MB", mb)
        else String.format(Locale.ROOT, "%.0f KB", bytes / 1024.0)
    }

    // ---------------------------------------------------------------- 状态与偏好

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun currentVersionInfo(context: Context): Pair<String, Long> = runCatching {
        val pInfo = context.packageManager.getPackageInfo(context.packageName, 0)
        val vName = normalizeVersionName(pInfo.versionName)
        val vCode = pInfo.longVersionCode
        vName to vCode
    }.getOrDefault("0.0.0" to 0L)

    fun isAutoCheckDue(context: Context): Boolean = shouldAutoCheck(
        consentAccepted = UserPreferencesManager.isPrivacyConsentAccepted(context),
        nowMs = System.currentTimeMillis(),
        lastCheckAtMs = prefs(context).getLong(KEY_LAST_CHECK_AT, 0L),
    )

    fun isVersionIgnored(context: Context, info: UpdateInfo): Boolean {
        val p = prefs(context)
        val ignoredName = p.getString(KEY_IGNORED_VERSION_NAME, "").orEmpty()
        val ignoredCode = p.getLong(KEY_IGNORED_VERSION_CODE, 0L)
        if (info.versionCode > 0L && ignoredCode > 0L) {
            return info.versionCode == ignoredCode
        }
        return ignoredName.isNotBlank() && normalizeVersionName(ignoredName) == normalizeVersionName(info.versionName)
    }

    fun ignoreVersion(context: Context, info: UpdateInfo) {
        prefs(context).edit()
            .putString(KEY_IGNORED_VERSION_NAME, normalizeVersionName(info.versionName))
            .putLong(KEY_IGNORED_VERSION_CODE, info.versionCode)
            .apply()
    }

    /** 若缓存中存在高于当前安装版本的新版本，返回展示版本号（如 "v1.0.22"），否则返回 null */
    fun getCachedNewVersionLabel(context: Context): String? {
        val p = prefs(context)
        val cachedName = p.getString(KEY_CACHED_LATEST_NAME, "").orEmpty()
        val cachedCode = p.getLong(KEY_CACHED_LATEST_CODE, 0L)
        if (cachedName.isBlank()) return null
        val (curName, curCode) = currentVersionInfo(context)
        return if (isUpdateAvailable(curName, curCode, cachedName, cachedCode)) {
            "v${normalizeVersionName(cachedName)}"
        } else {
            null
        }
    }

    fun getLastCheckAtMs(context: Context): Long = prefs(context).getLong(KEY_LAST_CHECK_AT, 0L)

    private fun recordCheckResult(context: Context, latest: UpdateInfo?) {
        val editor = prefs(context).edit()
            .putLong(KEY_LAST_CHECK_AT, System.currentTimeMillis())
        if (latest != null) {
            editor.putString(KEY_CACHED_LATEST_NAME, normalizeVersionName(latest.versionName))
            editor.putLong(KEY_CACHED_LATEST_CODE, latest.versionCode)
        }
        editor.apply()
    }

    // ---------------------------------------------------------------- 三通道免限流检查

    /** 阻塞式检查更新（必须在后台线程调用） */
    fun checkForUpdateSync(context: Context): CheckResult {
        val appCtx = context.applicationContext
        val (curName, curCode) = currentVersionInfo(appCtx)

        // 通道 1：readtrace-content/version.json（jsDelivr 四镜像 + raw，零限流；不因单节点 404 中止）
        val contentInfo = ContentRepoClient.fetchFreshTextSync(
            path = ContentRepoClient.PATH_VERSION,
            connectTimeoutMs = 5_000,
            readTimeoutMs = 6_000,
            stopOnNotFound = false,
        )?.let { parseVersionJson(it, source = "content-repo") }

        val candidate: UpdateInfo?
        var rateLimited = false
        if (contentInfo != null) {
            candidate = contentInfo
        } else {
            // 通道 2：GitHub Release 静态直链 version.json（不走 api.github.com，零 60 次/小时 API 限流）
            val staticInfo = fetchLatestVersionJsonDirect()
            if (staticInfo != null) {
                candidate = staticInfo
            } else {
                // 通道 3：最终兜底 GitHub Releases API
                val resp = NetClient.get(
                    url = GITHUB_RELEASES_API,
                    headers = mapOf(
                        "User-Agent" to UA,
                        "Accept" to "application/vnd.github+json",
                        "Cache-Control" to "no-cache",
                    ),
                    connectTimeoutMs = 8_000,
                    readTimeoutMs = 12_000,
                    readErrorBody = true,
                )
                if (resp.code == 403 || resp.code == 429) {
                    rateLimited = true
                    candidate = null
                } else if (resp.code == 200) {
                    val shaText = fetchSha256SumsIfPresent(resp.bodyText)
                    candidate = parseGitHubReleaseJson(resp.bodyText, shaText)
                } else {
                    candidate = null
                }
            }
        }

        if (candidate == null) {
            val msg = if (rateLimited) {
                "镜像与直链暂不可达，且 GitHub API 触发频率限制，请稍后再试或前往发布页下载"
            } else {
                "暂时无法获取最新版本信息，请检查网络或前往发布页查看"
            }
            return CheckResult.Failure(msg, rateLimited = rateLimited)
        }

        recordCheckResult(appCtx, candidate)
        return if (isUpdateAvailable(curName, curCode, candidate.versionName, candidate.versionCode)) {
            CheckResult.UpdateAvailable(candidate)
        } else {
            cleanupStaleApks(appCtx)
            CheckResult.UpToDate(curName, curCode)
        }
    }

    /** 通过 releases/latest/download/version.json 静态直链拉取版本清单（零 GitHub API 配额消耗） */
    private fun fetchLatestVersionJsonDirect(): UpdateInfo? {
        val resp = NetClient.get(
            url = GITHUB_LATEST_VERSION_JSON,
            headers = mapOf(
                "User-Agent" to UA,
                "Accept" to "application/json",
                "Cache-Control" to "no-cache",
            ),
            connectTimeoutMs = 8_000,
            readTimeoutMs = 10_000,
        )
        return if (resp.code == 200) {
            parseVersionJson(resp.bodyText, source = "github-release-static")
        } else {
            null
        }
    }

    private fun fetchSha256SumsIfPresent(releaseJsonText: String): String? {
        val obj = runCatching { JSONObject(releaseJsonText) }.getOrNull() ?: return null
        val assets = obj.optJSONArray("assets") ?: return null
        for (i in 0 until assets.length()) {
            val asset = assets.optJSONObject(i) ?: continue
            val name = asset.optString("name").trim()
            val url = asset.optString("browser_download_url").trim()
            if (name.equals("sha256sums.txt", ignoreCase = true) && isAllowedDownloadUrl(url)) {
                val resp = NetClient.get(
                    url = url,
                    headers = mapOf("User-Agent" to UA),
                    connectTimeoutMs = 6_000,
                    readTimeoutMs = 8_000,
                )
                return if (resp.code == 200) resp.bodyText else null
            }
        }
        return null
    }

    // ---------------------------------------------------------------- 安全下载与校验

    /**
     * 更新包存储于应用私有 `filesDir/updates`（对应 `file_paths.xml` 中的 `<files-path>`）：
     * 避免放入 `externalCacheDir` 在低存储设备上被系统 `installd` 定时清扫删除（如切去授予安装权限期间）。
     */
    private fun updatesDir(context: Context): File =
        File(context.filesDir, UPDATE_DIR_NAME).apply { if (!exists()) mkdirs() }

    /** 清理当前及历史缓存目录中的旧 APK / 临时 `.part` 文件 */
    fun cleanupStaleApks(context: Context) {
        val dirs = listOfNotNull(
            File(context.filesDir, UPDATE_DIR_NAME),
            context.externalCacheDir?.let { File(it, UPDATE_DIR_NAME) },
            File(context.cacheDir, UPDATE_DIR_NAME),
        )
        runCatching {
            dirs.forEach { dir ->
                dir.listFiles()?.forEach { file ->
                    if (file.isFile && (file.name.endsWith(".apk") || file.name.endsWith(".part"))) {
                        file.delete()
                    }
                }
            }
        }
    }

    /** 版本变更（如刚刚原地覆盖升级完成）后首次启动立即清理残留安装包，无需等待 24h 检查周期 */
    fun cleanupStaleApksIfVersionChanged(context: Context): Boolean {
        val p = prefs(context)
        val (_, curCode) = currentVersionInfo(context)
        val lastSeen = p.getLong(KEY_LAST_SEEN_VERSION_CODE, -1L)
        if (lastSeen == curCode) return false
        p.edit().putLong(KEY_LAST_SEEN_VERSION_CODE, curCode).apply()
        cleanupStaleApks(context)
        return lastSeen > 0L
    }

    private fun expandDownloadCandidates(primaryUrl: String): List<String> = buildList {
        add(primaryUrl)
        if (primaryUrl.contains("cdn.jsdelivr.net", ignoreCase = true)) {
            add(primaryUrl.replace("cdn.jsdelivr.net", "gcore.jsdelivr.net", ignoreCase = true))
            add(primaryUrl.replace("cdn.jsdelivr.net", "fastly.jsdelivr.net", ignoreCase = true))
            add(primaryUrl.replace("cdn.jsdelivr.net", "testingcf.jsdelivr.net", ignoreCase = true))
        }
    }

    /**
     * 安全流式下载 APK（必须在后台线程调用）：
     * - 校验起始 URL 与每一跳 302 重定向 URL 均符合 HTTPS + 白名单域名；
     * - 若 `info.sha256` 非空，强制核对文件 SHA-256，不一致立即删除并报错。
     */
    fun downloadApkSync(
        context: Context,
        info: UpdateInfo,
        isCancelled: AtomicBoolean,
        onProgress: (downloadedBytes: Long, totalBytes: Long, verifying: Boolean) -> Unit,
    ): DownloadResult {
        if (!isAllowedDownloadUrl(info.apkUrl)) {
            return DownloadResult.Failure("安装包地址不受信任或为空，已阻止应用内下载")
        }

        val dir = updatesDir(context)
        val safeVer = normalizeVersionName(info.versionName).replace(Regex("[^0-9A-Za-z._-]"), "_")
        val finalFile = File(dir, "readtrace-update-$safeVer.apk")
        val partFile = File(dir, "readtrace-update-$safeVer.apk.part")

        var lastError = "下载失败，请稍后重试"
        for (candidateUrl in expandDownloadCandidates(info.apkUrl)) {
            if (isCancelled.get()) return DownloadResult.Cancelled
            val res = downloadSingleUrl(candidateUrl, info, partFile, finalFile, isCancelled, onProgress)
            when (res) {
                is DownloadResult.Success, DownloadResult.Cancelled -> return res
                is DownloadResult.Failure -> {
                    lastError = res.message
                    Log.w(TAG, "下载源失败 ($candidateUrl): ${res.message}")
                }
            }
        }
        return DownloadResult.Failure(lastError)
    }

    private fun downloadSingleUrl(
        startUrl: String,
        info: UpdateInfo,
        partFile: File,
        finalFile: File,
        isCancelled: AtomicBoolean,
        onProgress: (Long, Long, Boolean) -> Unit,
    ): DownloadResult {
        var currentUrl = startUrl
        var conn: HttpURLConnection? = null
        try {
            var redirectCount = 0
            while (true) {
                if (isCancelled.get()) return DownloadResult.Cancelled
                if (!isAllowedDownloadUrl(currentUrl)) {
                    return DownloadResult.Failure("下载重定向指向不受信任的地址，已中止")
                }
                conn?.disconnect()
                conn = (URL(currentUrl).openConnection() as HttpURLConnection).apply {
                    requestMethod = "GET"
                    connectTimeout = DOWNLOAD_CONNECT_TIMEOUT_MS
                    readTimeout = DOWNLOAD_READ_TIMEOUT_MS
                    instanceFollowRedirects = false
                    useCaches = false
                    setRequestProperty("User-Agent", UA)
                }
                val code = conn.responseCode
                if (code in listOf(301, 302, 303, 307, 308)) {
                    val location = conn.getHeaderField("Location")?.trim().orEmpty()
                    if (location.isEmpty() || ++redirectCount > MAX_REDIRECTS) {
                        return DownloadResult.Failure("下载重定向异常（HTTP $code）")
                    }
                    currentUrl = URL(URL(currentUrl), location).toString()
                    continue
                }
                if (code !in 200..299) {
                    return DownloadResult.Failure("下载失败（HTTP $code）")
                }
                break
            }

            val total = conn.contentLengthLong.takeIf { it > 0L } ?: info.sizeBytes
            if (partFile.exists()) partFile.delete()

            var downloaded = 0L
            var lastNotifyAt = 0L
            conn.inputStream.use { input ->
                FileOutputStream(partFile).use { output ->
                    val buf = ByteArray(16 * 1024)
                    while (true) {
                        if (isCancelled.get()) {
                            partFile.delete()
                            return DownloadResult.Cancelled
                        }
                        val n = input.read(buf)
                        if (n <= 0) break
                        output.write(buf, 0, n)
                        downloaded += n
                        val now = System.currentTimeMillis()
                        if (now - lastNotifyAt >= 120L || (total > 0L && downloaded >= total)) {
                            lastNotifyAt = now
                            onProgress(downloaded, total, false)
                        }
                    }
                    output.flush()
                }
            }

            if (downloaded <= 0L) {
                partFile.delete()
                return DownloadResult.Failure("下载文件为空")
            }

            if (info.sha256.isNotBlank()) {
                onProgress(downloaded, total, true)
                val actual = sha256Hex(partFile)
                if (!actual.equals(info.sha256, ignoreCase = true)) {
                    partFile.delete()
                    return DownloadResult.Failure("安装包 SHA-256 校验未通过，已自动删除以策安全")
                }
            }

            if (finalFile.exists()) finalFile.delete()
            if (!partFile.renameTo(finalFile)) {
                partFile.copyTo(finalFile, overwrite = true)
                partFile.delete()
            }
            return DownloadResult.Success(finalFile)
        } catch (e: Exception) {
            runCatching { if (partFile.exists()) partFile.delete() }
            return DownloadResult.Failure(friendlyUpdateNetworkError(e.message))
        } finally {
            conn?.disconnect()
        }
    }

    // ---------------------------------------------------------------- 安装与外跳

    fun canInstallPackages(context: Context): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.O || context.packageManager.canRequestPackageInstalls()

    fun openInstallPermissionSettings(activity: Activity) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val intent = Intent(
                Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                Uri.parse("package:${activity.packageName}"),
            )
            runCatching { activity.startActivity(intent) }
        }
    }

    fun installApk(activity: Activity, apkFile: File): InstallResult {
        if (!apkFile.exists() || apkFile.length() <= 0L) {
            return InstallResult.Failure("安装包文件不存在或已损坏")
        }
        if (!canInstallPackages(activity)) {
            return InstallResult.NeedsPermission
        }
        return runCatching {
            val uri = FileProvider.getUriForFile(
                activity,
                "${activity.packageName}.fileprovider",
                apkFile,
            )
            val intent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, "application/vnd.android.package-archive")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            activity.startActivity(intent)
            InstallResult.Launched
        }.getOrElse { e ->
            InstallResult.Failure("无法拉起系统安装器：${e.message ?: "未知错误"}")
        }
    }

    fun openInBrowser(context: Context, rawUrl: String?): Boolean {
        val target = rawUrl?.takeIf { isSafeExternalPageUrl(it) } ?: GITHUB_RELEASES_PAGE
        return runCatching {
            val intent = Intent(Intent.ACTION_VIEW, Uri.parse(target)).apply {
                if (context !is Activity) addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
            true
        }.getOrDefault(false)
    }
}
