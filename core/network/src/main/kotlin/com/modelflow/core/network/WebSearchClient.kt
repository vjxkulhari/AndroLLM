package com.modelflow.core.network

import com.modelflow.core.model.SearchProviderType
import com.modelflow.core.model.WebSearchResponse
import com.modelflow.core.model.WebSearchResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Executes keyless web searches against supported free search providers
 * (Parallel MCP and Keenable public API).
 */
@Singleton
class WebSearchClient @Inject constructor(
    private val okHttpClient: OkHttpClient,
    private val json: Json
) {
    private val jsonMediaType = "application/json; charset=utf-8".toMediaType()

    suspend fun search(
        provider: SearchProviderType,
        query: String,
        maxResults: Int = 5
    ): Result<WebSearchResponse> = withContext(Dispatchers.IO) {
        runCatching {
            val trimmed = query.trim()
            require(trimmed.isNotEmpty()) { "Search query cannot be empty" }
            val start = System.currentTimeMillis()
            val results = when (provider) {
                SearchProviderType.KEENABLE -> searchKeenable(trimmed, maxResults)
                SearchProviderType.PARALLEL -> searchParallel(trimmed, maxResults)
            }
            WebSearchResponse(
                provider = provider,
                query = trimmed,
                results = results,
                durationMs = System.currentTimeMillis() - start
            )
        }
    }

    fun buildGroundedPrompt(userPrompt: String, response: WebSearchResponse): String {
        if (response.results.isEmpty()) return userPrompt
        val sourcesBlock = response.results.mapIndexed { index, item ->
            val cleanSnippet = item.snippet.replace(Regex("\\s+"), " ").trim().take(700)
            buildString {
                append("[${index + 1}] ${item.title}\n")
                append("URL: ${item.url}\n")
                if (!item.publishedAt.isNullOrBlank()) {
                    append("Published: ${item.publishedAt}\n")
                }
                if (cleanSnippet.isNotBlank()) {
                    append("Excerpt: $cleanSnippet")
                }
            }
        }.joinToString("\n\n")

        return buildString {
            append("Web search results from ${response.provider.shortName} for query: \"${response.query}\"\n\n")
            append(sourcesBlock)
            append("\n\n---\nUse the web search results above when relevant and cite source numbers like [1], [2] where helpful.\n\n")
            append("User prompt:\n")
            append(userPrompt)
        }
    }

    private fun searchKeenable(query: String, maxResults: Int): List<WebSearchResult> {
        val payload = buildJsonObject {
            put("query", query)
        }.toString()

        val request = Request.Builder()
            .url(SearchProviderType.KEENABLE.endpointUrl)
            .addHeader("X-Keenable-Title", "AndroLLM")
            .addHeader("Content-Type", "application/json")
            .post(payload.toRequestBody(jsonMediaType))
            .build()

        okHttpClient.newCall(request).execute().use { response ->
            val body = response.body?.string().orEmpty()
            if (!response.isSuccessful) {
                error("Keenable search failed (${response.code}): ${body.take(200)}")
            }
            val root = json.parseToJsonElement(body).jsonObject
            val arr = root["results"]?.jsonArray ?: return emptyList()
            return arr.take(maxResults).mapNotNull { elem ->
                val obj = elem.jsonObject
                val title = obj["title"]?.jsonPrimitive?.contentOrNull.orEmpty().trim()
                val url = obj["url"]?.jsonPrimitive?.contentOrNull.orEmpty().trim()
                if (url.isBlank()) return@mapNotNull null
                val snippet = obj["snippet"]?.jsonPrimitive?.contentOrNull
                    ?.takeIf { it.isNotBlank() }
                    ?: obj["description"]?.jsonPrimitive?.contentOrNull.orEmpty()
                val publishedAt = obj["published_at"]?.jsonPrimitive?.contentOrNull
                WebSearchResult(
                    title = title.ifBlank { url },
                    url = url,
                    snippet = snippet.trim(),
                    publishedAt = publishedAt
                )
            }
        }
    }

    private fun searchParallel(query: String, maxResults: Int): List<WebSearchResult> {
        val initPayload = buildJsonObject {
            put("jsonrpc", "2.0")
            put("id", 1)
            put("method", "initialize")
            put("params", buildJsonObject {
                put("protocolVersion", "2024-11-05")
                put("capabilities", buildJsonObject {})
                put("clientInfo", buildJsonObject {
                    put("name", "AndroLLM")
                    put("version", "1.0.1")
                })
            })
        }.toString()

        val initReq = Request.Builder()
            .url(SearchProviderType.PARALLEL.endpointUrl)
            .addHeader("Content-Type", "application/json")
            .addHeader("Accept", "application/json, text/event-stream")
            .post(initPayload.toRequestBody(jsonMediaType))
            .build()

        val sessionId: String?
        okHttpClient.newCall(initReq).execute().use { resp ->
            val body = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) {
                error("Parallel MCP init failed (${resp.code}): ${body.take(200)}")
            }
            sessionId = resp.header("Mcp-Session-Id")
        }

        val callPayload = buildJsonObject {
            put("jsonrpc", "2.0")
            put("id", 2)
            put("method", "tools/call")
            put("params", buildJsonObject {
                put("name", "web_search")
                put("arguments", buildJsonObject {
                    put("objective", query)
                    put("search_queries", buildJsonArray {
                        add(kotlinx.serialization.json.JsonPrimitive(query))
                    })
                })
            })
        }.toString()

        val callReqBuilder = Request.Builder()
            .url(SearchProviderType.PARALLEL.endpointUrl)
            .addHeader("Content-Type", "application/json")
            .addHeader("Accept", "application/json, text/event-stream")
            .post(callPayload.toRequestBody(jsonMediaType))
        if (!sessionId.isNullOrBlank()) {
            callReqBuilder.addHeader("Mcp-Session-Id", sessionId)
        }

        okHttpClient.newCall(callReqBuilder.build()).execute().use { resp ->
            val rawBody = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) {
                error("Parallel search failed (${resp.code}): ${rawBody.take(200)}")
            }

            val jsonPayload = extractJsonFromMcpResponse(rawBody)
            val root = json.parseToJsonElement(jsonPayload).jsonObject
            root["error"]?.let { errObj ->
                val msg = (errObj as? JsonObject)?.get("message")?.jsonPrimitive?.contentOrNull
                    ?: errObj.toString()
                error("Parallel search error: $msg")
            }

            val contentArr = root["result"]?.jsonObject?.get("content")?.jsonArray ?: return emptyList()
            val textJson = contentArr.firstOrNull()?.jsonObject?.get("text")?.jsonPrimitive?.contentOrNull
                ?: return emptyList()
            val innerRoot = json.parseToJsonElement(textJson).jsonObject
            val resultsArr = innerRoot["results"]?.jsonArray ?: return emptyList()

            return resultsArr.take(maxResults).mapNotNull { elem ->
                val obj = elem.jsonObject
                val url = obj["url"]?.jsonPrimitive?.contentOrNull.orEmpty().trim()
                if (url.isBlank()) return@mapNotNull null
                val title = obj["title"]?.jsonPrimitive?.contentOrNull.orEmpty().trim()
                val publishedAt = obj["publish_date"]?.jsonPrimitive?.contentOrNull
                val excerpts = obj["excerpts"]?.jsonArray
                    ?.mapNotNull { it.jsonPrimitive.contentOrNull?.trim() }
                    ?.filter { it.isNotBlank() }
                    .orEmpty()
                WebSearchResult(
                    title = title.ifBlank { url },
                    url = url,
                    snippet = excerpts.joinToString("\n").trim(),
                    publishedAt = publishedAt
                )
            }
        }
    }

    private fun extractJsonFromMcpResponse(raw: String): String {
        val trimmed = raw.trim()
        if (trimmed.startsWith("{")) return trimmed
        // Handle SSE responses (`event: message\ndata: {...}`)
        val dataLines = trimmed.lines()
            .filter { it.startsWith("data:") }
            .map { it.removePrefix("data:").trim() }
            .filter { it.startsWith("{") }
        return dataLines.lastOrNull() ?: trimmed
    }
}
