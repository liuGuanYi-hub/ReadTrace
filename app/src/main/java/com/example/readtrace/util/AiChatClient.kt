package com.example.readtrace.util

import android.content.Context
import com.example.readtrace.auth.CloudAuthManager
import com.example.readtrace.data.UserPreferencesManager
import org.json.JSONArray
import org.json.JSONObject
import java.nio.charset.StandardCharsets

/**
 * 🔌 AI 对话接口客户端 (AiChatClient)
 *
 * 统一封装 OpenAI 兼容的 /chat/completions 调用，供角色大纲分析、元数据补全、
 * 个性化推荐等多处 AI 能力共用，避免各引擎重复实现网络层与超时策略。
 *
 * 为什么强制走 SSE 流式：生成类请求动辄百秒（推理模型尤甚），非流式连接在模型
 * 生成期间完全空闲，会被代理或 CDN 在约 100 秒时强制掐断
 * （curl 56: server closed abruptly）。流式下连接持续有数据流动，不会被回收。
 */
object AiChatClient {

    private const val CONNECT_TIMEOUT_MS = 20_000
    private const val READ_TIMEOUT_MS = 300_000

    /** 推理模型的思考 token 也计入输出预算，预算过低会在可见文本产出前就被截断 */
    private const val MAX_OUTPUT_TOKENS = 8192

    /** 免费额度上游会间歇性返回 429，退避重试可显著提高成功率 */
    private const val MAX_ATTEMPTS = 3
    private const val RETRY_BACKOFF_MS = 5_000L

    /** 纯判定：是否应路由至云端安全代理（仅在用户开启开关且已登录云端时启用） */
    internal fun shouldUseCloudProxy(proxyEnabled: Boolean, cloudLoggedIn: Boolean, cloudBaseUrl: String): Boolean =
        proxyEnabled && cloudLoggedIn && cloudBaseUrl.isNotBlank()

    fun hasAvailableAi(context: Context): Boolean {
        val useProxy = shouldUseCloudProxy(
            proxyEnabled = UserPreferencesManager.isAiCloudProxyEnabled(context),
            cloudLoggedIn = CloudAuthManager.isLoggedIn(context),
            cloudBaseUrl = CloudAuthManager.activeBaseUrl(context),
        )
        return useProxy || UserPreferencesManager.getAiApiKey(context).isNotBlank()
    }

    /** 探测云端 AI 安全代理开关状态（/ai/status），调用方须在子线程执行 */
    fun checkCloudProxyStatus(context: Context): Pair<Boolean, String> {
        val baseUrl = CloudAuthManager.activeBaseUrl(context)
        if (!CloudAuthManager.isLoggedIn(context) || baseUrl.isBlank()) {
            return false to "请先登录云端账号"
        }
        val resp = NetClient.get(
            url = "$baseUrl/ai/status",
            headers = mapOf(
                "Authorization" to "Bearer ${CloudAuthManager.accessToken(context)}",
                "Accept" to "application/json",
            ),
            readErrorBody = true,
        )
        if (!resp.isSuccess) return false to "状态检测失败 (HTTP ${resp.code})"
        return runCatching {
            val json = JSONObject(resp.bodyText)
            val enabled = json.optBoolean("enabled", false)
            val configured = json.optBoolean("configured", false)
            when {
                !enabled -> false to "服务端默认关闭 AI 代理（需在 Render 开启 AI_PROXY_ENABLED=true）"
                !configured -> false to "服务端未配置 AI_API_KEY"
                else -> true to "云端安全代理已就绪（模型：${json.optString("defaultModel", "默认")}）"
            }
        }.getOrElse { false to "代理状态解析失败" }
    }

    /**
     * 按当前用户偏好自动路由：开启「云端安全代理」且已登录时仅携 Bearer Token 调用 `/ai/chat/completions`；
     * 否则使用本机配置的 OpenAI 兼容 API Key。失败时返回 null 供上层平滑降级离线知识库。
     */
    fun requestChatCompletion(
        context: Context,
        systemPrompt: String,
        userPrompt: String,
        temperature: Double,
    ): String? {
        val cloudBase = CloudAuthManager.activeBaseUrl(context)
        val useProxy = shouldUseCloudProxy(
            proxyEnabled = UserPreferencesManager.isAiCloudProxyEnabled(context),
            cloudLoggedIn = CloudAuthManager.isLoggedIn(context),
            cloudBaseUrl = cloudBase,
        )
        if (useProxy) {
            return requestViaCloudProxy(context, cloudBase, systemPrompt, userPrompt, temperature)
        }
        return requestChatCompletion(
            baseUrl = UserPreferencesManager.getAiBaseUrl(context),
            apiKey = UserPreferencesManager.getAiApiKey(context),
            model = UserPreferencesManager.getAiModel(context),
            systemPrompt = systemPrompt,
            userPrompt = userPrompt,
            temperature = temperature,
        )
    }

    private fun requestViaCloudProxy(
        context: Context,
        cloudBaseUrl: String,
        systemPrompt: String,
        userPrompt: String,
        temperature: Double,
    ): String? {
        val endpoint = cloudBaseUrl.trimEnd('/') + "/ai/chat/completions"
        val bodyJson = JSONObject().apply {
            put("messages", JSONArray().apply {
                put(JSONObject().put("role", "system").put("content", systemPrompt))
                put(JSONObject().put("role", "user").put("content", userPrompt))
            })
            put("temperature", temperature)
            put("max_tokens", MAX_OUTPUT_TOKENS)
            put("stream", true)
        }
        val payloadBytes = bodyJson.toString().toByteArray(StandardCharsets.UTF_8)

        fun executeOnce(token: String): Pair<Int, String?> {
            val headers = mapOf(
                "Content-Type" to "application/json; charset=UTF-8",
                "Accept" to "text/event-stream",
                "Authorization" to "Bearer $token",
            )
            val sb = StringBuilder()
            val code = NetClient.postStreamLines(
                url = endpoint,
                bodyBytes = payloadBytes,
                headers = headers,
                connectTimeoutMs = CONNECT_TIMEOUT_MS,
                readTimeoutMs = READ_TIMEOUT_MS,
            ) { line ->
                val event = line.trim()
                if (!event.startsWith("data:")) return@postStreamLines true
                val data = event.removePrefix("data:").trim()
                if (data == "[DONE]") return@postStreamLines false
                runCatching {
                    val choice = JSONObject(data).getJSONArray("choices").getJSONObject(0)
                    val piece = choice.optJSONObject("delta")?.optString("content")
                        ?: choice.optJSONObject("message")?.optString("content")
                    if (!piece.isNullOrEmpty()) sb.append(piece)
                }
                true
            }
            return code to sb.toString().trim().takeIf { it.isNotBlank() }
        }

        val (code, text) = executeOnce(CloudAuthManager.accessToken(context))
        if (code == 401 && CloudAuthManager.refreshSessionSync(context)) {
            val (retryCode, retryText) = executeOnce(CloudAuthManager.accessToken(context))
            if (retryCode == 200) return retryText
            android.util.Log.w("AiChatClient", "云端 AI 安全代理重试失败 HTTP $retryCode")
            return null
        }
        if (code == 503) {
            android.util.Log.w("AiChatClient", "云端 AI 安全代理未开启或未配置密钥 (HTTP 503)")
            return null
        }
        if (code != 200) {
            android.util.Log.w("AiChatClient", "云端 AI 安全代理返回 HTTP $code")
            return null
        }
        return text
    }

    /**
     * 以流式 SSE 调用 OpenAI 兼容的 /chat/completions，返回拼接完成的助手文本。
     * 失败（超时 / 限流耗尽 / 解析异常）返回 null，由调用方降级至离线兜底数据。
     *
     * 注意：本方法为阻塞调用，耗时可达数分钟，必须在子线程执行。
     */
    fun requestChatCompletion(
        baseUrl: String,
        apiKey: String,
        model: String,
        systemPrompt: String,
        userPrompt: String,
        temperature: Double,
    ): String? {
        if (apiKey.isBlank()) return null

        val endpoint = baseUrl.trim().trimEnd('/') + "/chat/completions"
        val bodyJson = JSONObject().apply {
            put("model", model)
            put("messages", JSONArray().apply {
                put(JSONObject().apply {
                    put("role", "system")
                    put("content", systemPrompt)
                })
                put(JSONObject().apply {
                    put("role", "user")
                    put("content", userPrompt)
                })
            })
            put("temperature", temperature)
            put("max_tokens", MAX_OUTPUT_TOKENS)
            put("stream", true)
        }
        val payloadBytes = bodyJson.toString().toByteArray(StandardCharsets.UTF_8)
        val headers = mapOf(
            "Content-Type" to "application/json; charset=UTF-8",
            "Accept" to "text/event-stream",
            "Authorization" to "Bearer $apiKey",
        )

        for (attempt in 1..MAX_ATTEMPTS) {
            val sb = StringBuilder()
            val code = NetClient.postStreamLines(
                url = endpoint,
                bodyBytes = payloadBytes,
                headers = headers,
                connectTimeoutMs = CONNECT_TIMEOUT_MS,
                readTimeoutMs = READ_TIMEOUT_MS,
            ) { line ->
                val event = line.trim()
                if (!event.startsWith("data:")) return@postStreamLines true
                val data = event.removePrefix("data:").trim()
                if (data == "[DONE]") return@postStreamLines false
                runCatching {
                    val choice = JSONObject(data).getJSONArray("choices").getJSONObject(0)
                    // 主取流式 delta；若服务端忽略 stream 参数而回整包 message，同样兼容
                    val piece = choice.optJSONObject("delta")?.optString("content")
                        ?: choice.optJSONObject("message")?.optString("content")
                    if (!piece.isNullOrEmpty()) sb.append(piece)
                }
                true
            }
            if (code == 429 && attempt < MAX_ATTEMPTS) {
                runCatching { Thread.sleep(RETRY_BACKOFF_MS * attempt) }
                continue
            }
            if (code == -1) {
                android.util.Log.w("AiChatClient", "AI 流式请求失败 (attempt=$attempt)")
                if (attempt < MAX_ATTEMPTS) {
                    runCatching { Thread.sleep(RETRY_BACKOFF_MS * attempt) }
                }
                continue
            }
            if (code != 200) return null
            val result = sb.toString().trim()
            if (result.isNotBlank()) return result
        }
        return null
    }
}
