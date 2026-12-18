package com.modelflow.core.network

import com.modelflow.core.model.ProviderType
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.single
import kotlinx.serialization.json.*
import okhttp3.*
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.junit.Assert.*
import org.junit.Test
import java.util.concurrent.atomic.AtomicInteger

class ImageGenerationClientTest {
    private val key = "dummy-test-key"
    private val prompt = "एक पोस्टर बनाओ"
    private val base = "https://provider.invalid/gateway/v1/"
    private val decoded = byteArrayOf(1, 2, 3)

    @Test fun hordeDnsFailureIsAnErrorEventInsteadOfACrash() = runBlocking {
        val client = OkHttpClient.Builder().addInterceptor { throw java.net.UnknownHostException("test") }.build()
        val provider = ProviderType.AI_HORDE
        val req = ChatCompletionRequest(provider, provider.id, provider.defaultBaseUrl, "", "test", emptyList())
        val events = AiHordeProviderAdapter(client, Json).streamChat(req)
        val error = events.single() as StreamEvent.Error
        assertEquals(com.modelflow.core.model.ErrorCategory.NETWORK_UNAVAILABLE, error.category)
        assertFalse(error.message.contains("test"))
    }
    private val image = """{"data":[{"b64_json":"AQID"}],"usage":{"cost":0.02}}"""
    private fun client(status: Int = 200, handler: (Request) -> String): ImageGenerationClient {
        val http = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            Response.Builder().request(request).code(status).message("stub").protocol(Protocol.HTTP_1_1)
                .header("Location", "https://other.invalid/steal")
                .body(handler(request).toResponseBody()).build()
        }.build()
        return ImageGenerationClient(http, Json)
    }

    private fun Request.payload(): JsonObject {
        val buffer = Buffer()
        body!!.writeTo(buffer)
        return Json.parseToJsonElement(buffer.readUtf8()).jsonObject
    }

    @Test fun openAiProtocolAndSanitizedInput() = runBlocking {
        val requests = mutableListOf<Request>()
        val api = client { r ->
            requests += r
            if (r.method == "GET") """{"data":[{"id":"gpt-4o"},{"id":"gpt-image-1"},{"id":"other-image"},{"id":"gpt-image-1-mini","active":false}]}"""
            else image
        }
        val type = ProviderType.OPENAI
        val model = api.discover(type, base, key).single()
        assertEquals("gpt-image-1", model.id)
        val result = api.generate(type, base, key, model, prompt)
        assertArrayEquals(decoded, result.bytes)
        assertEquals(listOf("/gateway/v1/models", "/gateway/v1/images/generations"), requests.map { it.url.encodedPath })
        assertTrue(requests.all { it.header("Authorization") == "Bearer $key" && it.url.host == "provider.invalid" })
        assertEquals(setOf("model", "prompt"), requests.last().payload().keys)
        assertEquals(prompt, requests.last().payload()["prompt"]!!.jsonPrimitive.content)
    }

    @Test fun openRouterNeedsTextInputAndImageOutput() = runBlocking {
        val requests = mutableListOf<Request>()
        val api = client { req ->
            requests += req
            if (req.method == "GET") """{"data":[
              {"id":"vision","architecture":{"input_modalities":["text","image"],"output_modalities":["text"]}},
              {"id":"edit","architecture":{"input_modalities":["text","image"],"output_modalities":["image"]},"supported_parameters":{"input_references":{"min":1}}},
              {"id":"vendor/art:free","architecture":{"input_modalities":["text"],"output_modalities":["image"]}},
              {"id":"embed","architecture":{"input_modalities":["image"],"output_modalities":["image"]}}
            ]}""" else image
        }
        val type = ProviderType.OPENROUTER
        val model = api.discover(type, base, key).single()
        assertTrue(model.verifiedFree)
        val result = api.generate(type, base, key, model, prompt)
        assertEquals(0.02, result.costUsd!!, 0.0001)
        assertArrayEquals(decoded, result.bytes)
        assertEquals(listOf("/gateway/v1/images/models", "/gateway/v1/images"), requests.map { it.url.encodedPath })
        assertEquals("b64_json", requests.last().payload()["response_format"]!!.jsonPrimitive.content)
    }

    @Test fun geminiPaginationKeyAndResponse() = runBlocking {
        val requests = mutableListOf<Request>()
        val api = client { r ->
            requests += r
            when {
                r.method == "POST" -> """{"candidates":[{"content":{"parts":[{"text":"OK"},{"inlineData":{"data":"AQID"}}]}}]}"""
                r.url.queryParameter("pageToken") == null -> """{"models":[{"name":"models/gemini-2.5-flash","supportedGenerationMethods":["generateContent"]}],"nextPageToken":"A/B"}"""
                else -> """{"models":[{"name":"models/gemini-2.5-flash-image","supportedGenerationMethods":["generateContent"]}]}"""
            }
        }
        val type = ProviderType.GEMINI
        val model = api.discover(type, base, key).single()
        assertArrayEquals(decoded, api.generate(type, base, key, model, prompt).bytes)
        assertEquals(3, requests.size)
        assertTrue(requests.all { key !in it.url.toString() && it.header("x-goog-api-key") == key })
        assertEquals("/gateway/v1/models/gemini-2.5-flash-image:generateContent", requests.last().url.encodedPath)
        assertTrue(requests.last().payload().toString().contains("IMAGE"))
    }

    @Test fun quotaRedirectsAndErrorsNeverExposeSecretsOrRetry() = runBlocking {
        for ((status, problem) in listOf(429 to ImageProblem.QUOTA, 302 to ImageProblem.ENDPOINT,
            402 to ImageProblem.CREDITS, 401 to ImageProblem.KEY, 503 to ImageProblem.NETWORK,
            200 to ImageProblem.INVALID)) {
            val calls = AtomicInteger()
            val api = client(status) {
                calls.incrementAndGet()
                """{"error":"$key","data":[{"url":"https://other.invalid"}]}"""
            }
            val e = try {
                api.generate(ProviderType.OPENAI, base, key, ImageOutputModel("gpt-image-1", ImageProtocol.OPENAI_IMAGES), prompt)
                error("expected error")
            } catch (e: ImageFailure) { e }
            assertEquals(problem, e.problem)
            assertFalse(e.toString().contains(key))
            assertEquals(1, calls.get())
        }
    }

    @Test fun rejectsForeignProviderBaseWithoutPerKeyOptIn() {
        val api = client { error("unexpected network") }
        val type = ProviderType.GEMINI
        assertEquals(base, api.endpoint(type, type.defaultBaseUrl, base))
        assertThrows(ImageFailure::class.java) { api.endpoint(type, base, null) }
        for (url in listOf("http://insecure.invalid", "https://user@proxy.invalid", base + "?key=abc", base + "#x")) {
            assertThrows(ImageFailure::class.java) { api.endpoint(type, base, url) }
        }
    }

    @Test fun cancellationStopsInFlightHttpCall() = runBlocking {
        val started = CompletableDeferred<Call>()
        val http = OkHttpClient.Builder().addInterceptor { chain ->
            started.complete(chain.call())
            while (!chain.call().isCanceled()) Thread.sleep(5)
            throw java.io.IOException("cancelled")
        }.build()
        val api = ImageGenerationClient(http, Json)
        val job = launch { api.discover(ProviderType.GEMINI, base, key) }
        val call = withTimeout(5000) { started.await() }
        job.cancelAndJoin()
        assertTrue(call.isCanceled())
    }
}
