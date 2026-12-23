package com.phoneuse.network

import android.util.Base64
import com.phoneuse.model.OpenCodeGateway
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.util.concurrent.TimeUnit

enum class AiDialect {
    GEMINI_AI_STUDIO,
    ANTHROPIC_CLAUDE,
    OPENAI_COMPATIBLE,
}

data class AiImagePayload(
    val jpegBytes: ByteArray,
    val mimeType: String = "image/jpeg",
)

data class AiStreamResult(
    val content: String,
    val reasoning: String,
    val inputTokens: Int,
    val outputTokens: Int,
    val modelUsed: String,
    val baseUrlUsed: String,
)

class UniversalAiException(
    val statusCode: Int?,
    override val message: String,
) : Exception(message)

/**
 * Universal Multi-Provider Adapter supporting:
 * - Google Gemini AI Studio (googleapis.com -> :streamGenerateContent?alt=sse&key=... with inlineData JPEG)
 * - Anthropic Claude (anthropic.com -> /messages with x-api-key and base64 image blocks)
 * - OpenRouter, NVIDIA NIM, OpenCode Zen (1-click free presets), Groq, Ollama, Custom URL/Bridge
 *   via OpenAI-compatible /chat/completions (blank API key allowed for local servers).
 *
 * Enforces:
 * - Strict 15-second OkHttp socket read timeout so no model ever hangs silently.
 * - Strict text-only stripping when [textOnly] = true (Main Solver safety rule).
 */
class UniversalAiAdapter(
    baseClient: OkHttpClient? = null,
) {
    private val json = Json { ignoreUnknownKeys = true }

    val httpClient: OkHttpClient = (baseClient?.newBuilder() ?: OkHttpClient.Builder())
        .connectTimeout(12, TimeUnit.SECONDS)
        .readTimeout(READ_TIMEOUT_SECONDS, TimeUnit.SECONDS)
        .writeTimeout(15, TimeUnit.SECONDS)
        .callTimeout(45, TimeUnit.SECONDS)
        .build()

    fun detectDialect(baseUrl: String): AiDialect {
        val lower = baseUrl.lowercase()
        return when {
            lower.contains("googleapis.com") && !lower.contains("/openai") -> AiDialect.GEMINI_AI_STUDIO
            lower.contains("anthropic.com") -> AiDialect.ANTHROPIC_CLAUDE
            else -> AiDialect.OPENAI_COMPATIBLE
        }
    }

    suspend fun streamWithFailover(
        chain: List<ModelRouteTarget>,
        systemPrompt: String,
        userPrompt: String,
        images: List<AiImagePayload> = emptyList(),
        textOnly: Boolean = false,
        onThoughtDelta: (String) -> Unit = {},
        onContentDelta: (String) -> Unit = {},
        onFailover: (failed: ModelRouteTarget, reason: String, next: ModelRouteTarget?) -> Unit = { _, _, _ -> },
    ): AiStreamResult {
        // Strict safety guardrail: strip ALL images when calling the Main Solver model.
        val safeImages = if (textOnly) emptyList() else images
        return ModelFailoverRouter.executeWithFailover(chain, onFailover = onFailover) { target ->
            streamSingle(
                target = target,
                systemPrompt = systemPrompt,
                userPrompt = userPrompt,
                images = safeImages,
                textOnly = textOnly,
                onThoughtDelta = onThoughtDelta,
                onContentDelta = onContentDelta,
            )
        }
    }

    suspend fun streamSingle(
        target: ModelRouteTarget,
        systemPrompt: String,
        userPrompt: String,
        images: List<AiImagePayload> = emptyList(),
        textOnly: Boolean = false,
        onThoughtDelta: (String) -> Unit = {},
        onContentDelta: (String) -> Unit = {},
    ): AiStreamResult = withContext(Dispatchers.IO) {
        val safeImages = if (textOnly) emptyList() else images
        when (detectDialect(target.baseUrl)) {
            AiDialect.GEMINI_AI_STUDIO -> streamGemini(target, systemPrompt, userPrompt, safeImages, onThoughtDelta, onContentDelta)
            AiDialect.ANTHROPIC_CLAUDE -> streamAnthropic(target, systemPrompt, userPrompt, safeImages, onThoughtDelta, onContentDelta)
            AiDialect.OPENAI_COMPATIBLE -> streamOpenAiCompatible(target, systemPrompt, userPrompt, safeImages, onThoughtDelta, onContentDelta)
        }
    }

    private fun streamGemini(
        target: ModelRouteTarget,
        systemPrompt: String,
        userPrompt: String,
        images: List<AiImagePayload>,
        onThoughtDelta: (String) -> Unit,
        onContentDelta: (String) -> Unit,
    ): AiStreamResult {
        val cleanBase = target.baseUrl.trimEnd('/')
        val model = target.modelId.removePrefix("models/")
        val url = "$cleanBase/models/$model:streamGenerateContent?alt=sse&key=${target.apiKey.trim()}"
        val body = buildJsonObject {
            if (systemPrompt.isNotBlank()) {
                put("system_instruction", buildJsonObject {
                    put("parts", buildJsonArray { add(buildJsonObject { put("text", systemPrompt) }) })
                })
            }
            put("contents", buildJsonArray {
                add(buildJsonObject {
                    put("role", "user")
                    put("parts", buildJsonArray {
                        add(buildJsonObject { put("text", userPrompt) })
                        images.forEach { img ->
                            add(buildJsonObject {
                                put("inlineData", buildJsonObject {
                                    put("mimeType", img.mimeType)
                                    put("data", Base64.encodeToString(img.jpegBytes, Base64.NO_WRAP))
                                })
                            })
                        }
                    })
                })
            })
        }.toString()

        val request = Request.Builder()
            .url(url)
            .post(body.toRequestBody(JSON_TYPE))
            .build()

        val content = StringBuilder()
        val thought = StringBuilder()
        var inTok = 0
        var outTok = 0

        try {
            httpClient.newCall(request).execute().use { resp ->
                if (!resp.isSuccessful) {
                    throw UniversalAiException(resp.code, resp.body?.string().orEmpty().take(400))
                }
                val source = resp.body?.source() ?: throw UniversalAiException(null, "Empty Gemini stream")
                while (true) {
                    val line = source.readUtf8Line() ?: break
                    if (!line.startsWith("data:")) continue
                    val data = line.removePrefix("data:").trim()
                    if (data.isEmpty() || data == "[DONE]") continue
                    val obj = runCatching { json.parseToJsonElement(data).jsonObject }.getOrNull() ?: continue
                    val usage = obj["usageMetadata"] as? JsonObject
                    if (usage != null) {
                        inTok = usage.int("promptTokenCount") ?: inTok
                        outTok = usage.int("candidatesTokenCount") ?: outTok
                    }
                    val candidates = obj["candidates"] as? JsonArray ?: continue
                    val parts = ((candidates.firstOrNull() as? JsonObject)?.get("content") as? JsonObject)?.get("parts") as? JsonArray ?: continue
                    for (p in parts) {
                        val po = p as? JsonObject ?: continue
                        val txt = po.str("text") ?: continue
                        val isThought = (po["thought"] as? JsonPrimitive)?.contentOrNull == "true"
                        if (isThought) {
                            thought.append(txt)
                            onThoughtDelta(txt)
                        } else {
                            content.append(txt)
                            onContentDelta(txt)
                        }
                    }
                }
            }
        } catch (e: IOException) {
            throw UniversalAiException(null, "Gemini timeout/network error: ${e.message}")
        }
        return AiStreamResult(content.toString(), thought.toString(), inTok, outTok, target.modelId, target.baseUrl)
    }

    private fun streamAnthropic(
        target: ModelRouteTarget,
        systemPrompt: String,
        userPrompt: String,
        images: List<AiImagePayload>,
        onThoughtDelta: (String) -> Unit,
        onContentDelta: (String) -> Unit,
    ): AiStreamResult {
        val cleanBase = target.baseUrl.trimEnd('/')
        val url = if (cleanBase.endsWith("/messages")) cleanBase else "$cleanBase/messages"
        val body = buildJsonObject {
            put("model", target.modelId)
            put("max_tokens", 1024)
            put("stream", true)
            if (systemPrompt.isNotBlank()) put("system", systemPrompt)
            put("messages", buildJsonArray {
                add(buildJsonObject {
                    put("role", "user")
                    put("content", buildJsonArray {
                        images.forEach { img ->
                            add(buildJsonObject {
                                put("type", "image")
                                put("source", buildJsonObject {
                                    put("type", "base64")
                                    put("media_type", img.mimeType)
                                    put("data", Base64.encodeToString(img.jpegBytes, Base64.NO_WRAP))
                                })
                            })
                        }
                        add(buildJsonObject {
                            put("type", "text")
                            put("text", userPrompt)
                        })
                    })
                })
            })
        }.toString()

        val request = Request.Builder()
            .url(url)
            .header("x-api-key", target.apiKey.trim())
            .header("anthropic-version", "2023-06-01")
            .post(body.toRequestBody(JSON_TYPE))
            .build()

        val content = StringBuilder()
        val thought = StringBuilder()
        var inTok = 0
        var outTok = 0

        try {
            httpClient.newCall(request).execute().use { resp ->
                if (!resp.isSuccessful) {
                    throw UniversalAiException(resp.code, resp.body?.string().orEmpty().take(400))
                }
                val source = resp.body?.source() ?: throw UniversalAiException(null, "Empty Claude stream")
                while (true) {
                    val line = source.readUtf8Line() ?: break
                    if (!line.startsWith("data:")) continue
                    val data = line.removePrefix("data:").trim()
                    if (data.isEmpty() || data == "[DONE]") continue
                    val obj = runCatching { json.parseToJsonElement(data).jsonObject }.getOrNull() ?: continue
                    val type = obj.str("type")
                    when (type) {
                        "message_start" -> {
                            val u = (obj["message"] as? JsonObject)?.get("usage") as? JsonObject
                            inTok = u?.int("input_tokens") ?: inTok
                        }
                        "message_delta" -> {
                            val u = obj["usage"] as? JsonObject
                            outTok = u?.int("output_tokens") ?: outTok
                        }
                        "content_block_delta" -> {
                            val delta = obj["delta"] as? JsonObject ?: continue
                            when (delta.str("type")) {
                                "thinking_delta" -> delta.str("thinking")?.let {
                                    thought.append(it)
                                    onThoughtDelta(it)
                                }
                                "text_delta" -> delta.str("text")?.let {
                                    content.append(it)
                                    onContentDelta(it)
                                }
                            }
                        }
                    }
                }
            }
        } catch (e: IOException) {
            throw UniversalAiException(null, "Claude timeout/network error: ${e.message}")
        }
        return AiStreamResult(content.toString(), thought.toString(), inTok, outTok, target.modelId, target.baseUrl)
    }

    private fun streamOpenAiCompatible(
        target: ModelRouteTarget,
        systemPrompt: String,
        userPrompt: String,
        images: List<AiImagePayload>,
        onThoughtDelta: (String) -> Unit,
        onContentDelta: (String) -> Unit,
    ): AiStreamResult {
        val cleanBase = target.baseUrl.trimEnd('/')
        val url = if (cleanBase.endsWith("/chat/completions")) cleanBase else "$cleanBase/chat/completions"
        val userContent = if (images.isEmpty()) {
            JsonPrimitive(userPrompt)
        } else {
            buildJsonArray {
                add(buildJsonObject {
                    put("type", "text")
                    put("text", userPrompt)
                })
                images.forEach { img ->
                    add(buildJsonObject {
                        put("type", "image_url")
                        put("image_url", buildJsonObject {
                            put("url", "data:${img.mimeType};base64,${Base64.encodeToString(img.jpegBytes, Base64.NO_WRAP)}")
                        })
                    })
                }
            }
        }

        val body = buildJsonObject {
            put("model", target.modelId)
            put("stream", true)
            put("stream_options", buildJsonObject { put("include_usage", true) })
            put("messages", buildJsonArray {
                if (systemPrompt.isNotBlank()) {
                    add(buildJsonObject {
                        put("role", "system")
                        put("content", systemPrompt)
                    })
                }
                add(buildJsonObject {
                    put("role", "user")
                    put("content", userContent)
                })
            })
        }.toString()

        val reqBuilder = Request.Builder()
            .url(url)
            .post(body.toRequestBody(JSON_TYPE))
        if (target.apiKey.isNotBlank()) {
            reqBuilder.header("Authorization", "Bearer ${target.apiKey.trim()}")
        }
        OpenCodeGateway.sessionId(target.baseUrl, null)?.let {
            reqBuilder.header("x-opencode-session", it)
        }

        val content = StringBuilder()
        val thought = StringBuilder()
        var inTok = 0
        var outTok = 0

        try {
            httpClient.newCall(reqBuilder.build()).execute().use { resp ->
                if (!resp.isSuccessful) {
                    throw UniversalAiException(resp.code, resp.body?.string().orEmpty().take(400))
                }
                val source = resp.body?.source() ?: throw UniversalAiException(null, "Empty SSE stream")
                while (true) {
                    val line = source.readUtf8Line() ?: break
                    if (!line.startsWith("data:")) continue
                    val data = line.removePrefix("data:").trim()
                    if (data == "[DONE]" || data.isEmpty()) continue
                    val obj = runCatching { json.parseToJsonElement(data).jsonObject }.getOrNull() ?: continue
                    (obj["usage"] as? JsonObject)?.let { u ->
                        inTok = u.int("prompt_tokens") ?: inTok
                        outTok = u.int("completion_tokens") ?: outTok
                    }
                    val choice = (obj["choices"] as? JsonArray)?.firstOrNull() as? JsonObject ?: continue
                    val delta = choice["delta"] as? JsonObject ?: choice["message"] as? JsonObject ?: continue
                    delta.str("reasoning_content")?.takeIf { it.isNotEmpty() }?.let {
                        thought.append(it)
                        onThoughtDelta(it)
                    }
                    delta.str("content")?.takeIf { it.isNotEmpty() }?.let {
                        content.append(it)
                        onContentDelta(it)
                    }
                }
            }
        } catch (e: IOException) {
            throw UniversalAiException(null, "Timeout/network error: ${e.message}")
        }
        return AiStreamResult(content.toString(), thought.toString(), inTok, outTok, target.modelId, target.baseUrl)
    }

    private fun JsonObject.str(key: String): String? = (this[key] as? JsonPrimitive)?.contentOrNull
    private fun JsonObject.int(key: String): Int? = (this[key] as? JsonPrimitive)?.intOrNull

    companion object {
        const val READ_TIMEOUT_SECONDS = 15L
        const val OPENCODE_ZEN_BASE_URL = "https://opencode.ai/zen/v1/"
        val OPENCODE_ZEN_FREE_PRESETS = listOf(
            "deepseek-v4-flash-free",
            "nemotron-3-ultra-free",
            "big-pickle",
            "mimo-v2.5-free",
        )
        private val JSON_TYPE = "application/json".toMediaType()
    }
}
