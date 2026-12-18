package com.modelflow.core.network

import com.modelflow.core.model.ModelInfo
import com.modelflow.core.model.ModelCapability
import com.modelflow.core.model.ProviderType
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.*
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import java.io.IOException
import java.net.SocketTimeoutException
import java.util.Base64
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.resumeWithException

// Output protocols are deliberately separate from the text catalog and VISION input support.
enum class ImageProtocol { OPENAI_IMAGES, ROUTER_IMAGES, GEMINI_CONTENT }

data class ImageOutputModel(val id: String, val protocol: ImageProtocol, val zeroCostUntil: Long = 0) {
    fun asModelInfo(providerId: String) = ModelInfo(id, providerId, id,
        capabilities = setOf(ModelCapability.IMAGE_GENERATION),
        operation = ModelCapability.IMAGE_GENERATION, zeroCostUntil = zeroCostUntil)
    val verifiedFree get() = zeroCostUntil > System.currentTimeMillis()
}

class GeneratedImage(val bytes: ByteArray, val costUsd: Double?)

enum class ImageProblem(val hint: String) {
    OFFLINE("Image generation requires Online Mode. Nothing was sent."),
    ENDPOINT("Check the HTTPS address saved with this key."),
    KEY("Check the active API key and image access in Providers."),
    QUOTA("Image quota or rate limit reached. Check the provider plan or try again later."),
    CREDITS("The provider reports insufficient credits."),
    UNAVAILABLE("This image model or endpoint is unavailable. Refresh the list or choose another model."),
    REJECTED("The provider declined this image request. Check the prompt and model access."),
    TIMEOUT("The image request timed out. Check provider usage before retrying."),
    NETWORK("Could not reach the image provider. Check your connection."),
    INVALID("The provider returned no usable image. Try a different prompt or model."),
    TOO_LARGE("The returned image is too large to display safely."),
    CHANGED("Provider, model, key or privacy settings changed. Send the request again."),
    STORAGE("Could not store this image. Check free storage before retrying.")
}

// Never attach the request, a remote error body, a URL or the original exception.
class ImageFailure(val problem: ImageProblem, val retryMs: Long? = null) : Exception(problem.hint)

private fun JsonObject.string(key: String) = (this[key] as? JsonPrimitive)?.contentOrNull
private fun JsonObject.objects(key: String) = (this[key] as? JsonArray)?.filterIsInstance<JsonObject>().orEmpty()
private fun JsonObject.strings(key: String) = (this[key] as? JsonArray)?.mapNotNull {
    (it as? JsonPrimitive)?.contentOrNull ?: (it as? JsonObject)?.string("type")
}.orEmpty()
private fun JsonObject.child(key: String) = this[key] as? JsonObject ?: JsonObject(emptyMap())

@Singleton
class ImageGenerationClient @Inject constructor(client: OkHttpClient, private val json: Json) {
    // No redirects (including the custom Gemini API key header), cookies, disk cache or paid retries.
    private val http = client.newBuilder()
        .followRedirects(false).followSslRedirects(false).retryOnConnectionFailure(false)
        .cache(null).cookieJar(okhttp3.CookieJar.NO_COOKIES)
        .readTimeout(180, TimeUnit.SECONDS).callTimeout(200, TimeUnit.SECONDS).build()

    fun endpoint(type: ProviderType, providerBase: String, keyBase: String?): String {
        val explicit = keyBase?.trim()?.takeIf { it.isNotEmpty() }
        val raw = explicit ?: providerBase.ifBlank { type.defaultBaseUrl }
        val url = raw.trim().toHttpUrlOrNull() ?: throw ImageFailure(ImageProblem.ENDPOINT)
        if (!url.isHttps || url.username.isNotEmpty() || url.password.isNotEmpty() ||
            url.query != null || url.fragment != null) throw ImageFailure(ImageProblem.ENDPOINT)
        // A provider row may retain an old custom host from another credential.
        val standard = type.defaultBaseUrl.toHttpUrlOrNull() ?: throw ImageFailure(ImageProblem.ENDPOINT)
        if (explicit == null && (url.host != standard.host || url.port != standard.port)) {
            throw ImageFailure(ImageProblem.ENDPOINT)
        }
        return url.toString().trimEnd('/') + "/"
    }

    suspend fun discover(type: ProviderType, base: String, key: String): List<ImageOutputModel> = safe {
        val models = mutableListOf<ImageOutputModel>()
        val visited = mutableSetOf<String?>()
        var page: String? = null
        do {
            if (!visited.add(page)) break
            val url = path(base, if (type == ProviderType.OPENROUTER) "images/models" else "models")
                .newBuilder().apply {
                    if (type == ProviderType.GEMINI) addQueryParameter("pageSize", "100")
                    page?.let { addQueryParameter("pageToken", it) }
                }.build()
            val root = exchange(url, type, key)
            val items = root.objects(if (type == ProviderType.GEMINI) "models" else "data")
            for (item in items) {
                if (item.string("active") == "false" || item.string("deprecated") == "true" ||
                    item.string("status")?.lowercase() in blockedStatuses ||
                    listOf("available", "is_available", "enabled", "has_access").any { item.string(it) == "false" } ||
                    item.string("deprecationTime") != null) continue
                val id = if (type == ProviderType.GEMINI) item.string("name")?.removePrefix("models/")
                    else item.string("id")
                if (id == null || !validId.matches(id)) continue
                val protocol = when (type) {
                    ProviderType.OPENAI -> if (openAiIds.matches(id)) ImageProtocol.OPENAI_IMAGES else continue
                    ProviderType.GEMINI -> if (id in geminiIds &&
                        "generateContent" in item.strings("supportedGenerationMethods")) {
                        ImageProtocol.GEMINI_CONTENT
                    } else continue
                    ProviderType.OPENROUTER -> {
                        val arch = item.child("architecture")
                        val inputs = arch.strings("input_modalities").ifEmpty { item.strings("input_modalities") }
                        val outputs = arch.strings("output_modalities").ifEmpty { item.strings("output_modalities") }
                        val minRefs = item.child("supported_parameters").child("input_references").string("min")
                        val needsImage = item.objects("input_modalities").any {
                            (it.child("supported_inputs").child("references").string("min")?.toIntOrNull() ?: 0) > 0
                        }
                        if ("text" !in inputs || "image" !in outputs || needsImage ||
                            (minRefs?.toIntOrNull() ?: 0) > 0) continue
                        ImageProtocol.ROUTER_IMAGES
                    }
                    else -> continue
                }
                val until = if (type == ProviderType.OPENROUTER)
                    routerZeroCost(base, id, item["pricing"] as? JsonObject, imageOutput = true) else 0L
                models.add(ImageOutputModel(id, protocol, until))
            }
            page = if (type == ProviderType.GEMINI) root.string("nextPageToken")?.takeIf { it.isNotBlank() } else null
        } while (page != null)
        models.distinct()
    }

    suspend fun generate(type: ProviderType, base: String, key: String, model: ImageOutputModel,
                         prompt: String): GeneratedImage = safe {
        val id = model.id
        if (!validId.matches(id) || prompt.isBlank()) throw ImageFailure(ImageProblem.REJECTED)
        val route = when {
            type == ProviderType.OPENAI && model.protocol == ImageProtocol.OPENAI_IMAGES &&
                openAiIds.matches(id) -> "images/generations"
            type == ProviderType.OPENROUTER && model.protocol == ImageProtocol.ROUTER_IMAGES -> "images"
            type == ProviderType.GEMINI && model.protocol == ImageProtocol.GEMINI_CONTENT &&
                id in geminiIds -> "models/$id:generateContent"
            else -> throw ImageFailure(ImageProblem.UNAVAILABLE)
        }
        val payload = buildJsonObject {
            if (type == ProviderType.GEMINI) {
                putJsonArray("contents") {
                    addJsonObject { putJsonArray("parts") { addJsonObject { put("text", prompt) } } }
                }
                putJsonObject("generationConfig") {
                    putJsonArray("responseModalities") { add("TEXT"); add("IMAGE") }
                }
            } else {
                put("model", id)
                put("prompt", prompt)
                if (type == ProviderType.OPENROUTER) put("response_format", "b64_json")
            }
        }
        val root = exchange(path(base, route), type, key, payload)
        val encoded = if (type == ProviderType.GEMINI) {
            if (root.child("promptFeedback").string("blockReason") != null) throw ImageFailure(ImageProblem.REJECTED)
            root.objects("candidates").firstOrNull()?.child("content")?.objects("parts")
                ?.firstNotNullOfOrNull { part ->
                    if (part.string("thought") == "true") null
                    else (part["inlineData"] ?: part["inline_data"])?.let { (it as? JsonObject)?.string("data") }
                }
        } else root.objects("data").firstOrNull()?.string("b64_json")
        // Never fetch a remote URL or forward any authentication to an image host.
        if (encoded.isNullOrBlank()) throw ImageFailure(ImageProblem.INVALID)
        val bytes = Base64.getDecoder().decode(encoded)
        val cost = root.child("usage").string("cost")?.toDoubleOrNull()?.takeIf { it.isFinite() && it >= 0 }
        GeneratedImage(bytes, cost)
    }

    private fun path(base: String, route: String): HttpUrl {
        val url = base.toHttpUrlOrNull() ?: throw ImageFailure(ImageProblem.ENDPOINT)
        if (!url.isHttps || url.username.isNotEmpty() || url.password.isNotEmpty() ||
            url.query != null || url.fragment != null) throw ImageFailure(ImageProblem.ENDPOINT)
        return url.newBuilder().addPathSegments(route).build()
    }

    private suspend fun <T> safe(block: suspend () -> T): T = withContext(Dispatchers.IO) {
        try { block() }
        catch (e: CancellationException) { throw e }
        catch (e: ImageFailure) { throw e }
        catch (_: SocketTimeoutException) { throw ImageFailure(ImageProblem.TIMEOUT) }
        catch (_: IOException) { throw ImageFailure(ImageProblem.NETWORK) }
        catch (_: Exception) { throw ImageFailure(ImageProblem.INVALID) }
    }

    private suspend fun exchange(url: HttpUrl, type: ProviderType, key: String, body: JsonObject? = null): JsonObject {
        if (key.isBlank() || key.any { it.code !in 33..126 }) throw ImageFailure(ImageProblem.KEY)
        val req = Request.Builder().url(url).apply {
            if (type == ProviderType.GEMINI) header("x-goog-api-key", key)
            else header("Authorization", "Bearer $key")
            body?.let {
                val content = it.toString().toRequestBody("application/json".toMediaType())
                post(object : okhttp3.RequestBody() {
                    override fun contentType() = content.contentType()
                    override fun contentLength() = content.contentLength()
                    override fun isOneShot() = true
                    override fun writeTo(sink: okio.BufferedSink) = content.writeTo(sink)
                })
            }
        }.build()
        val raw = suspendCancellableCoroutine<String> { continuation ->
            val call = http.newCall(req)
            if (body == null) call.timeout().timeout(12, TimeUnit.SECONDS)
            continuation.invokeOnCancellation { call.cancel() }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) = continuation.resumeWithException(e)
                override fun onResponse(call: Call, response: Response) {
                    val result = runCatching {
                        response.use {
                            if (!it.isSuccessful) throw rejection(it)
                            val source = it.body?.source() ?: throw ImageFailure(ImageProblem.INVALID)
                            val maxBytes = if (body == null) 8L shl 20 else 24L shl 20
                            if (source.request(maxBytes + 1)) throw ImageFailure(ImageProblem.TOO_LARGE)
                            source.readUtf8()
                        }
                    }
                    continuation.resumeWith(result)
                }
            })
        }
        return json.parseToJsonElement(raw).jsonObject
    }

    private fun rejection(response: Response): ImageFailure {
        // Inspect bounded error data locally only. A safety refusal always wins over HTTP status.
        val detail = response.peekBody(8192).string().lowercase()
        val code = response.code
        val problem = when {
            code in 300..399 -> ImageProblem.ENDPOINT
            code == 408 || code == 504 -> ImageProblem.TIMEOUT
            code >= 500 -> ImageProblem.NETWORK
            listOf("policy", "safety", "unsafe", "moderation", "harmful", "content_filter",
                "prohibited", "refusal", "blocked", "responsible_ai", "copyright", "content filter")
                .any { it in detail } -> ImageProblem.REJECTED
            code == 401 -> ImageProblem.KEY
            code == 402 -> ImageProblem.CREDITS
            code == 404 -> ImageProblem.UNAVAILABLE
            code !in listOf(400, 403, 429) -> ImageProblem.REJECTED
            "insufficient_quota" in detail || "insufficient credits" in detail ||
                "billing_hard_limit_reached" in detail -> ImageProblem.CREDITS
            code == 429 -> ImageProblem.QUOTA
            "invalid_api_key" in detail || "api_key_invalid" in detail -> ImageProblem.KEY
            listOf("model_not_found", "invalid_model", "model not found", "model is not supported",
                "does not have access to model", "permission_denied", "model_access_denied",
                "not authorized to access", "is not a valid model").any { it in detail } -> ImageProblem.UNAVAILABLE
            else -> ImageProblem.REJECTED
        }
        return ImageFailure(problem, response.retryDelayMs())
    }

    private companion object {
        val validId = Regex("[a-zA-Z0-9][a-zA-Z0-9._:/-]{0,159}")
        val openAiIds = Regex("gpt-image-(?:1(?:\\.5|-mini)?|2(?:\\.5-sunburst|\\.6-(?:flare|sunburst))?)(?:-\\d{4}-\\d{2}-\\d{2})?")
        val geminiIds = setOf(
            "gemini-2.5-flash-image", "gemini-2.5-flash-image-preview", "gemini-3-pro-image",
            "gemini-3-pro-image-preview", "gemini-3.1-flash-image", "gemini-3.1-flash-image-preview",
            "gemini-3.1-flash-lite-image", "gemini-nano-banana-3"
        )
    }
}
