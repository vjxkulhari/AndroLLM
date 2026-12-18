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

    @Test fun accountChecksAreReadOnlyAndBoundToTheOfficialProvider() = runBlocking {
        val calls = mutableListOf<String>()
        var body = """{"data":{"limit_remaining":10,"effective_budget":{"remaining_usd":0}}}"""
        val http = OkHttpClient.Builder().addInterceptor { chain ->
            val req = chain.request()
            assertEquals("GET", req.method)
            assertEquals("Bearer $key", req.header("Authorization"))
            calls.add(req.url.toString())
            Response.Builder().request(req).protocol(Protocol.HTTP_1_1).code(200).message("stub")
                .body(body.toResponseBody()).build()
        }.build()
        val api = OpenAiCompatibleAdapter(http, Json)
        val router = ProviderType.OPENROUTER
        val deep = ProviderType.DEEPSEEK
        assertNull(api.remainingBudget(router, base, key))
        assertNull(api.remainingBudget(deep, router.defaultBaseUrl, key))
        assertNull(api.remainingBudget(router, router.defaultBaseUrl, ""))
        assertTrue(calls.isEmpty())
        assertEquals(false, api.remainingBudget(router, router.defaultBaseUrl, key))
        body = """{"is_available":true}"""
        assertEquals(true, api.remainingBudget(deep, deep.defaultBaseUrl, key))
        assertEquals(listOf("https://openrouter.ai/api/v1/key", "https://api.deepseek.com/user/balance"), calls)
        body = """{"data":{"limit_remaining":null}}"""
        assertNull(api.remainingBudget(router, router.defaultBaseUrl, key))
    }

    @Test fun discoveryDistinguishesQuotaFromThrottling() = runBlocking {
        var body = "slow down"
        val http = OkHttpClient.Builder().addInterceptor { chain ->
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1)
                .code(429).message("stub").header("Retry-After", "129").body(body.toResponseBody()).build()
        }.build()
        val api = OpenAiCompatibleAdapter(http, Json)
        suspend fun failure() = api.discoverModels("custom", base, key).exceptionOrNull() as ApiHttpException
        assertEquals(129000L, failure().retryMs)
        assertEquals("RATE_LIMIT_EXCEEDED", failure().category.name)
        body = """{"error":{"code":"insufficient_quota"}}"""
        assertEquals("INSUFFICIENT_CREDITS", failure().category.name)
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
        assertFalse("A custom endpoint may bill even for :free", model.verifiedFree)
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

    @Test fun verifiedFreeRequiresOfficialEndpointAndNoConflictingCharge() {
        val official = ProviderType.OPENROUTER.defaultBaseUrl
        val zero = Json.parseToJsonElement("""{"prompt":"0","completion":"0","request":"0"}""").jsonObject
        val paid = Json.parseToJsonElement("""{"prompt":"0","completion":"0","request":"0.1"}""").jsonObject
        assertTrue(routerZeroCost(official, "x", zero) > System.currentTimeMillis())
        assertEquals(0, routerZeroCost(official, "x", zero, imageOutput = true))
        assertEquals(0, routerZeroCost(official, "x:free", paid))
        assertEquals(0, routerZeroCost(official, "x", null))
        assertEquals(0, routerZeroCost(base, "x:free", zero))
        assertTrue(routerZeroCost(official, "x:free", null) > System.currentTimeMillis())
    }

    @Test fun unavailableModelsAreExcludedEvenIfPresent() = runBlocking {
        val api = client {
            """{"data":[{"id":"gpt-image-1","status":"unavailable"},{"id":"gpt-image-2","has_access":false}]}"""
        }
        assertTrue(api.discover(ProviderType.OPENAI, base, key).isEmpty())
    }

    @Test fun kiloAndOvhDiscoverNewTextModelsWithoutAssumingAccess() = runBlocking {
        val http = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            assertEquals("GET", request.method)
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(200).message("ok")
                .body("""{"data":[{"id":"new-vendor/chat-42"},{"id":"retired","active":false},
                    {"id":"img","architecture":{"output_modalities":["image"]}},
                    {"id":"other","type":"embedding"}]}""".toResponseBody()).build()
        }.build()
        val adapter = OpenAiCompatibleAdapter(http, Json)
        for (type in listOf(ProviderType.KILO_GATEWAY, ProviderType.OVH_AI)) {
            val model = adapter.discoverModels(type.id, type.defaultBaseUrl, "mock-key").getOrThrow().single()
            assertEquals("new-vendor/chat-42", model.id)
            assertEquals(com.modelflow.core.model.Readiness.UNVERIFIED, model.readiness)
            assertFalse(model.isVerifiedFree(type))
        }
    }

    @Test fun hordeDiscoversNewLiveTextWorkers() = runBlocking {
        val http = OkHttpClient.Builder().addInterceptor { chain ->
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(200).message("ok")
                .body("""[{"name":"new/chat","count":2},{"name":"offline","count":0},
                    {"name":"other","count":3,"type":"image"}]""".toResponseBody()).build()
        }.build()
        val type = ProviderType.AI_HORDE
        val models = AiHordeProviderAdapter(http, Json).discoverModels(type.id, type.defaultBaseUrl, "").getOrThrow()
        assertEquals("new/chat", models.single().id)
    }

    @Test fun geminiDiscoversNewTextModelsAcrossPages() = runBlocking {
        val http = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            val result = if (request.url.queryParameter("pageToken") == "a/b") {
                """{"models":[{"name":"models/gemini-new-001","supportedGenerationMethods":["generateContent"]}]}"""
            } else {
                """{"models":[{"name":"models/new","supportedGenerationMethods":["generateContent"]},
                    {"name":"models/image","outputModalities":["IMAGE"],"supportedGenerationMethods":["generateContent"]},
                    {"name":"models/other","supportedGenerationMethods":["embedContent"]}],"nextPageToken":"a/b"}"""
            }
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(200).message("ok")
                .body(result.toResponseBody()).build()
        }.build()
        val type = ProviderType.GEMINI
        val models = GeminiProviderAdapter(http, Json).discoverModels(type.id, type.defaultBaseUrl, key).getOrThrow()
        assertEquals(setOf("new", "gemini-new-001"), models.map { it.id }.toSet())
    }

    @Test fun anonymousKiloRequiresOfficialFreeEvidenceAndNoCharges() = runBlocking {
        val http = OkHttpClient.Builder().addInterceptor { chain ->
            val req = chain.request()
            assertEquals("GET", req.method)
            assertNull(req.header("Authorization"))
            Response.Builder().request(req).protocol(Protocol.HTTP_1_1).code(200).message("ok")
                .body("""{"data":[
                    {"id":"new/text","isFree":true,"pricing":{"prompt":"0","completion":"0","request":0}},
                    {"id":"paid","isFree":false,"pricing":{"prompt":"0","completion":"0"}},
                    {"id":"unknown:free","pricing":{"prompt":"0","completion":"0"}},
                    {"id":"hidden-fee","isFree":true,"pricing":{"prompt":"0","completion":"0","request":"0.1"}},
                    {"id":"disabled","active":false,"isFree":true,"pricing":{"prompt":"0","completion":"0"}},
                    {"id":"no-price","isFree":true}
                ]}""".toResponseBody()).build()
        }.build()
        val api = OpenAiCompatibleAdapter(http, Json)
        val type = ProviderType.KILO_GATEWAY
        val model = api.discoverModels(type.id, type.defaultBaseUrl, "").getOrThrow().single()
        assertEquals("new/text", model.id)
        assertEquals(com.modelflow.core.model.Readiness.READY, model.readiness)
        assertTrue(model.isVerifiedFree(type))
        assertFalse(model.isVerifiedFree(type, model.zeroCostUntil))
        val custom = api.discoverModels(type.id, base, "").getOrThrow()
        assertTrue(custom.none { it.isVerifiedFree(type) || it.readiness == com.modelflow.core.model.Readiness.READY })
    }

    @Test fun anonymousOvhOnlyConfirmsExplicitZeroCostTextCompletions() = runBlocking {
        val http = OkHttpClient.Builder().addInterceptor { chain ->
            val req = chain.request()
            assertEquals("GET", req.method)
            val free = """{"currency_unit":"USD","prompt":"0","completion":"0","request":"0","image":"0","input_cache_reads":"0"}"""
            Response.Builder().request(req).protocol(Protocol.HTTP_1_1).code(200).message("ok")
                .body("""{"data":[
                    {"id":"Olala-v1.0-mini-7A1B","max_completion_tokens":16384,"pricing":$free},
                    {"id":"future-text","max_completion_tokens":8192,"pricing":$free},
                    {"id":"no-text","max_completion_tokens":0,"pricing":$free},
                    {"id":"missing-limit","pricing":$free},
                    {"id":"paid","max_completion_tokens":100,"pricing":{"prompt":"0.000001","completion":"0","request":"0"}},
                    {"id":"fee","max_completion_tokens":100,"pricing":{"prompt":0,"completion":0,"request":0,"extra":"0.01"}},
                    {"id":"denied","has_access":false,"max_completion_tokens":100,"pricing":$free},
                    {"id":"missing","max_completion_tokens":100,"pricing":{"prompt":"0","completion":"0"}}
                ]}""".toResponseBody()).build()
        }.build()
        val api = OpenAiCompatibleAdapter(http, Json)
        val type = ProviderType.OVH_AI
        val models = api.discoverModels(type.id, type.defaultBaseUrl, "").getOrThrow()
        assertEquals(setOf("Olala-v1.0-mini-7A1B", "future-text"), models.map { it.id }.toSet())
        assertTrue(models.all { it.readiness == com.modelflow.core.model.Readiness.READY &&
            it.isVerifiedFree(type) && !it.isVerifiedFree(type, it.zeroCostUntil) })
        for ((url, credential) in listOf(base to "", type.defaultBaseUrl to "mock-key")) {
            val others = api.discoverModels(type.id, url, credential).getOrThrow()
            assertTrue(others.none { it.isVerifiedFree(type) || it.readiness == com.modelflow.core.model.Readiness.READY })
        }
    }
}
