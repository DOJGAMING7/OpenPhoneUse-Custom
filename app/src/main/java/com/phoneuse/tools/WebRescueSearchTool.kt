package com.phoneuse.tools

import com.phoneuse.agent.ToolContext
import com.phoneuse.agent.ToolModule
import com.phoneuse.agent.ToolResult
import com.phoneuse.memory.AppMemoryStore
import com.phoneuse.model.ToolSpec
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.util.concurrent.TimeUnit

/**
 * Auto-Web Search Rescue tool (`web_search`), supporting Tavily Search API or OpenRouter `:online`
 * models. Also triggered automatically at `stuckCount == 2`, saving winning fixes to [AppMemoryStore].
 */
class WebRescueSearchTool(
    private val appMemoryStore: AppMemoryStore? = null,
    private val tavilyKeyProvider: () -> String = { "" },
    private val openRouterKeyProvider: () -> String = { "" },
    baseHttp: OkHttpClient? = null,
) : ToolModule {

    private val json = Json { ignoreUnknownKeys = true }
    private val http = (baseHttp?.newBuilder() ?: OkHttpClient.Builder())
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .build()

    override val specs: List<ToolSpec> = listOf(
        ToolSpec(
            name = TOOL_NAME,
            description = "Search the web for solutions, app workarounds, or game tips when stuck. Saves useful fixes to app memory.",
            parameters = buildJsonObject {
                put("type", "object")
                put("properties", buildJsonObject {
                    put("query", buildJsonObject {
                        put("type", "string")
                        put("description", "Web search query to resolve the current issue.")
                    })
                    put("package_name", buildJsonObject {
                        put("type", "string")
                        put("description", "Optional app package name to associate the fix with.")
                    })
                })
                put("required", kotlinx.serialization.json.buildJsonArray { add(JsonPrimitive("query")) })
            },
        ),
    )

    override suspend fun run(name: String, args: JsonObject, context: ToolContext): ToolResult {
        val query = (args["query"] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
        val pkg = (args["package_name"] as? JsonPrimitive)?.contentOrNull?.trim()
            ?: context.screen?.packageName.orEmpty()
        if (query.isEmpty()) {
            return ToolResult("ERROR: query is required", context.screen, null, null)
        }
        val text = searchAndRemember(pkg, query)
        return ToolResult(text, context.screen, null, null)
    }

    suspend fun searchAndRemember(packageName: String, query: String): String = withContext(Dispatchers.IO) {
        val tavilyKey = tavilyKeyProvider().trim()
        val openRouterKey = openRouterKeyProvider().trim()
        val result = when {
            tavilyKey.isNotBlank() -> searchTavily(tavilyKey, query)
            openRouterKey.isNotBlank() -> searchOpenRouterOnline(openRouterKey, query)
            else -> "Web rescue unavailable: configure a Tavily API key or OpenRouter API key in Settings → OpenPhoneUse Custom."
        }
        if (result.isNotBlank() && !result.startsWith("Web rescue unavailable") && !result.startsWith("ERROR:")) {
            appMemoryStore?.saveRule(packageName, "Web rescue ($query): ${result.take(220)}")
        }
        result
    }

    private fun searchTavily(apiKey: String, query: String): String {
        val body = buildJsonObject {
            put("api_key", apiKey)
            put("query", query)
            put("search_depth", "basic")
            put("max_results", 3)
            put("include_answer", true)
        }.toString()
        val req = Request.Builder()
            .url("https://api.tavily.com/search")
            .post(body.toRequestBody(JSON_TYPE))
            .build()
        return runCatching {
            http.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return "ERROR: Tavily HTTP ${resp.code}"
                val root = json.parseToJsonElement(resp.body?.string().orEmpty()).jsonObject
                val answer = (root["answer"] as? JsonPrimitive)?.contentOrNull.orEmpty()
                val snippets = (root["results"] as? JsonArray).orEmpty().take(3).mapNotNull { el ->
                    val o = el as? JsonObject ?: return@mapNotNull null
                    val title = (o["title"] as? JsonPrimitive)?.contentOrNull.orEmpty()
                    val content = (o["content"] as? JsonPrimitive)?.contentOrNull.orEmpty()
                    val url = (o["url"] as? JsonPrimitive)?.contentOrNull.orEmpty()
                    "- $title: ${content.take(200)} ($url)"
                }
                buildString {
                    if (answer.isNotBlank()) appendLine(answer)
                    snippets.forEach { appendLine(it) }
                }.trim().ifBlank { "No web results found." }
            }
        }.getOrElse { "ERROR: Tavily search failed: ${it.message}" }
    }

    private fun searchOpenRouterOnline(apiKey: String, query: String): String {
        val body = buildJsonObject {
            put("model", "openai/gpt-4o-mini:online")
            put("messages", kotlinx.serialization.json.buildJsonArray {
                add(buildJsonObject {
                    put("role", "user")
                    put("content", "Find a concise practical fix or workaround for: $query")
                })
            })
        }.toString()
        val req = Request.Builder()
            .url("https://openrouter.ai/api/v1/chat/completions")
            .header("Authorization", "Bearer $apiKey")
            .post(body.toRequestBody(JSON_TYPE))
            .build()
        return runCatching {
            http.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return "ERROR: OpenRouter :online HTTP ${resp.code}"
                val root = json.parseToJsonElement(resp.body?.string().orEmpty()).jsonObject
                val choice = (root["choices"] as? JsonArray)?.firstOrNull() as? JsonObject
                val msg = (choice?.get("message") as? JsonObject)
                (msg?.get("content") as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
                    .ifBlank { "No answer returned." }
            }
        }.getOrElse { "ERROR: OpenRouter :online failed: ${it.message}" }
    }

    companion object {
        const val TOOL_NAME = "web_search"
        private val JSON_TYPE = "application/json".toMediaType()
    }
}
