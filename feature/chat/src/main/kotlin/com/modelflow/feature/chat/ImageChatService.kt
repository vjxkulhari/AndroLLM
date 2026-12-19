package com.modelflow.feature.chat

import com.modelflow.core.analytics.AnalyticsRepository
import com.modelflow.core.database.*
import com.modelflow.core.model.*
import com.modelflow.core.network.*
import com.modelflow.core.security.ApiKeyVault
import com.modelflow.core.security.SettingsDataStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.first
import java.util.UUID
import javax.inject.Inject

internal val imageOp = ModelCapability.IMAGE_GENERATION

internal class ImageChoice(
    val provider: ProviderEntity, val credentialId: String, val base: String,
    val model: ImageOutputModel, val preferred: Boolean,
    val evidence: ModelHealthEntity, val readiness: Readiness, val excluded: Boolean = false
) {
    val type get() = ProviderType.fromId(provider.type)
    val identity get() = model.id to provider.id
    val expectedTime get() = evidence.latencyMs.coerceAtLeast(1) *
        (evidence.attempts + 1.0) / (evidence.successes + 1.0)
}

internal class ImageTurn(val conversationId: String, val transientMessages: List<ChatMessage>)
private class ImageRequest(
    val prompt: String, val conversationId: String?, val privateMode: Boolean, val routing: RoutingMode
)

private val supported = setOf(ProviderType.OPENAI, ProviderType.GEMINI, ProviderType.OPENROUTER)
private fun BudgetConfig.needsPrice() = hardLimitEnabled && (dailyBudgetUsd != null || monthlyBudgetUsd != null)
private fun ModelEntity.allowed(explicit: Boolean) = isEnabled && isAvailable && (explicit || !isExcludedFromAuto)

internal fun orderedChoices(
    choices: List<ImageChoice>, selected: Pair<String, String>?, freeOnly: Boolean, budget: BudgetConfig
): List<ImageChoice> = choices.filter {
    it.readiness.canTry && (it.model.verifiedFree || (!freeOnly && !budget.needsPrice()))
}.sortedWith(
    compareByDescending<ImageChoice> { it.readiness == Readiness.READY }
        .thenBy { if (it.readiness == Readiness.READY) it.expectedTime else Double.MAX_VALUE }
        .thenByDescending { it.model.verifiedFree }
        .thenByDescending { it.identity == selected }
        .thenByDescending { it.preferred }
        .thenByDescending { it.provider.id == selected?.second }
        .thenBy { it.provider.displayName }.thenBy { it.model.id }
).distinctBy { it.model.id }

private fun ImageProblem.category() = when (this) {
    ImageProblem.UNAVAILABLE -> ErrorCategory.MODEL_UNAVAILABLE
    ImageProblem.KEY -> ErrorCategory.INVALID_API_KEY
    ImageProblem.CREDITS -> ErrorCategory.INSUFFICIENT_CREDITS
    ImageProblem.QUOTA -> ErrorCategory.RATE_LIMIT_EXCEEDED
    ImageProblem.TIMEOUT -> ErrorCategory.TIMEOUT
    ImageProblem.NETWORK -> ErrorCategory.NETWORK_UNAVAILABLE
    else -> ErrorCategory.UNKNOWN
}

class ImageChatService @Inject constructor(
    private val providers: ProviderDao,
    private val credentials: ApiCredentialDao,
    private val models: ModelDao,
    private val vault: ApiKeyVault,
    private val settings: SettingsDataStore,
    private val client: ImageGenerationClient,
    private val chat: ChatDao,
    private val media: ChatImageMedia,
    private val analytics: AnalyticsRepository,
    private val health: ModelHealth,
    private val cooldown: com.modelflow.core.routing.ProviderCooldownTracker
) {
    private class Report(val choices: List<ImageChoice>, val issue: String? = null)

    private suspend fun discover(provider: ProviderEntity, privateMode: Boolean): Report? {
        val type = ProviderType.fromId(provider.type)
        val credential = credentials.getPreferredActiveCredential(provider.id)
            ?.takeIf { it.isEnabled && it.providerId == provider.id } ?: return null
        try {
            val base = client.endpoint(type, provider.baseUrl, credential.customBaseUrl)
            val scope = accountScope(provider.id, credential.id, base)
            val key = vault.getKey(credential.id) ?: throw ImageFailure(ImageProblem.KEY)
            val known = models.getModelsForProvider(provider.id).associateBy { it.id }
            val found = try {
                client.discover(type, base, key).filter {
                    com.modelflow.core.model.ProviderModelAllowlist.isAllowed(type, it.id,
                        com.modelflow.core.model.ModelCapabilityCategory.IMAGE_GENERATION)
                }
            } catch (e: ImageFailure) {
                if (e.problem in setOf(ImageProblem.KEY, ImageProblem.CREDITS))
                    record(privateMode, provider.id, scope, "", e.problem, 0, e.retryMs)
                throw e
            }
            if (!privateMode && !settings.settingsFlow.first().privacyModeEnabled) {
                health.refresh(scope, found.map { it.asModelInfo(provider.id) }, imageOnly = true)
            }
            val history = health.snapshot(scope)
            return Report(found.map { model ->
                val stored = known[model.id]
                val state = when {
                    stored != null && !stored.allowed(true) -> Readiness.DISABLED
                    cooldown.isInCooldown(scope) -> Readiness.TEMPORARY
                    else -> history.status(model.id, imageOp, System.currentTimeMillis(), model.verifiedFree)
                }
                ImageChoice(provider, credential.id, base, model,
                    stored?.isDefault == true || stored?.isFavorite == true,
                    history.entry(model.id, imageOp), state, stored?.isExcludedFromAuto == true)
            })
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            val issue = (e as? ImageFailure)?.problem ?: ImageProblem.NETWORK
            return Report(emptyList(), type.displayName + " · " + issue.hint)
        }
    }

    internal suspend fun generate(
        prompt: String, conversationId: String?, mode: RoutingMode, selected: Pair<String, String>?,
        privateMode: Boolean, progress: (String) -> Unit
    ): ImageTurn = coroutineScope {
        val prefs = settings.settingsFlow.first()
        if (prefs.isOfflineMode) throw ImageFailure(ImageProblem.OFFLINE)
        if (prefs.privacyModeEnabled != privateMode) throw ImageFailure(ImageProblem.CHANGED)
        val request = ImageRequest(prompt, conversationId, privateMode, mode)
        val budget = settings.budgetFlow.first()
        val freeOnly = mode == RoutingMode.FREE_ONLY || prefs.freeOnly
        val reports = providers.getAllProviders().filter {
            it.isEnabled && ProviderType.fromId(it.type) in supported
        }.map { provider -> async { discover(provider, privateMode) } }.awaitAll().filterNotNull()
        val all = reports.flatMap { it.choices }
        val pin = ImageModelRequest.resolve(prompt, all.map { it.model.id })
        val matching = all.filter { pin == null || it.model.id == pin }
        val eligible = matching.filter { option ->
            option.readiness.canTry && (pin != null || !option.excluded)
        }
        val choices = orderedChoices(eligible, selected, freeOnly, budget)
        if (choices.isEmpty()) throw ImageRouteError(when {
            reports.isEmpty() -> "Enable OpenAI, OpenRouter or Gemini with an active saved key in Providers."
            all.isEmpty() -> reports.firstNotNullOfOrNull { it.issue }
                ?: "No enabled image model found. Check Providers and image access."
            eligible.isEmpty() && matching.any { it.readiness == Readiness.RATE_LIMITED ||
                it.readiness == Readiness.TEMPORARY } -> "Image model temporarily unavailable. Wait before retrying."
            eligible.isEmpty() -> "No enabled image model is eligible. Check access, credits and model settings in Providers."
            freeOnly -> "No verified free image model is available in Free Only mode."
            else -> "Your hard budget requires a verified price. No verified free image model is available."
        })
        if (pin != null && eligible.size > 1)
            throw ImageRouteError("More than one provider offers that ID. Enable only the intended provider and retry.")
        val attempts = if (pin != null) 1 else 1 + prefs.maxAutoFallbackAttempts.coerceIn(0, 5)
        val rejected = mutableSetOf<String>()
        var last: ImageFailure? = null
        var count = 0
        for (choice in choices) {
            ensureActive()
            if (count >= attempts) break
            if (choice.evidence.scope in rejected) continue
            val key = revalidate(request, choice, pin != null)
            val label = choice.type.displayName + " · " + choice.model.id
            progress(if (count == 0) "Generating image · $label…" else "Previous request declined. Trying $label…")
            val start = System.currentTimeMillis()
            ensureActive()
            count++
            // The retry boundary is the provider rejection only. Never retry an ambiguous
            // transport result, successful response, decoder, storage, or telemetry failure.
            val result = try {
                client.generate(choice.type, choice.base, key, choice.model, ImageModelRequest.description(prompt))
            } catch (e: ImageFailure) {
                ensureActive()
                if (e.problem != ImageProblem.REJECTED)
                    record(privateMode, choice.provider.id, choice.evidence.scope, choice.model.id, e.problem,
                        System.currentTimeMillis() - start, e.retryMs)
                if (pin != null) throw ImageRouteError("$label · " + e.problem.hint)
                when (e.problem) {
                    ImageProblem.KEY, ImageProblem.CREDITS -> rejected += choice.evidence.scope
                    ImageProblem.QUOTA, ImageProblem.UNAVAILABLE -> Unit
                    else -> throw e
                }
                last = e
                continue
            }
            ensureActive()
            return@coroutineScope finish(request, choice, result, start)
        }
        throw last ?: ImageFailure(ImageProblem.UNAVAILABLE)
    }

    private suspend fun record(privateMode: Boolean, providerId: String, scope: String, id: String, problem: ImageProblem?,
                               duration: Long, retry: Long? = null) {
        if (privateMode) return
        try {
            if (!settings.settingsFlow.first().privacyModeEnabled)
                health.record(providerId, scope, id, imageOp, problem?.category(), duration, retry)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) { /* Never retry due to telemetry. */ }
    }

    private suspend fun revalidate(request: ImageRequest, choice: ImageChoice, explicit: Boolean): String {
        val prefs = settings.settingsFlow.first()
        if (prefs.isOfflineMode || prefs.privacyModeEnabled != request.privateMode ||
            cooldown.isInCooldown(choice.evidence.scope)) throw ImageFailure(ImageProblem.CHANGED)
        val provider = providers.getProvider(choice.provider.id)
            ?.takeIf { it.isEnabled && it.type == choice.provider.type } ?: throw ImageFailure(ImageProblem.CHANGED)
        val credential = credentials.getPreferredActiveCredential(provider.id)
            ?.takeIf { it.isEnabled && it.providerId == provider.id && it.id == choice.credentialId }
            ?: throw ImageFailure(ImageProblem.CHANGED)
        val base = client.endpoint(choice.type, provider.baseUrl, credential.customBaseUrl)
        if (base != choice.base || !health.snapshot(choice.evidence.scope)
                .status(choice.model.id, imageOp, System.currentTimeMillis(), choice.model.verifiedFree).canTry)
            throw ImageFailure(ImageProblem.CHANGED)
        val stored = models.getModelsForProvider(provider.id).find { it.id == choice.model.id }
        if (stored != null && !stored.allowed(explicit)) throw ImageFailure(ImageProblem.CHANGED)
        if (!choice.model.verifiedFree && (request.routing == RoutingMode.FREE_ONLY ||
                prefs.freeOnly || settings.budgetFlow.first().needsPrice()))
            throw ImageFailure(ImageProblem.CHANGED)
        return vault.getKey(credential.id) ?: throw ImageFailure(ImageProblem.KEY)
    }

    private suspend fun finish(request: ImageRequest, choice: ImageChoice, result: GeneratedImage, start: Long): ImageTurn {
        val provider = choice.provider
        val credential = credentials.getPreferredActiveCredential(provider.id)?.takeIf { it.id == choice.credentialId }
        val mime = media.validate(result.bytes)
        val now = System.currentTimeMillis().coerceAtLeast(start + 1)
        currentCoroutineContext().ensureActive()
        record(request.privateMode, choice.provider.id, choice.evidence.scope, choice.model.id, null, now - start)
        val id = request.conversationId ?: UUID.randomUUID().toString()
        val user = ChatMessage(UUID.randomUUID().toString(), id, MessageRole.USER, request.prompt, start)
        val meta = MessageMetadata(
            choice.model.id, choice.model.id, provider.id, provider.displayName,
            responseTimeMs = now - start, routingMode = request.routing, estimatedCostUsd = result.costUsd
        )
        val reply = ChatMessage(
            UUID.randomUUID().toString(), id, MessageRole.ASSISTANT, "Generated image", now,
            metadata = meta, image = ChatImage(request.prompt, mime, if (request.privateMode) result.bytes else null)
        )
        if (request.privateMode) return ImageTurn(id, listOf(user, reply))
        if (settings.settingsFlow.first().privacyModeEnabled) throw ImageFailure(ImageProblem.CHANGED)
        val newConversation = if (request.conversationId == null)
            ConversationEntity(id, request.prompt.take(48), start, start, "", null, null, request.routing.name, 0)
        else null
        try {
            chat.storeImageTurn(newConversation, user.toEntity(), reply.toEntity(), result.bytes)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            throw ImageFailure(ImageProblem.STORAGE)
        }
        // A telemetry failure must never turn a completed paid request into a retry.
        try {
            credentials.updateLastUsed(choice.credentialId, now)
            analytics.recordRequest(RequestLog(
                requestId = UUID.randomUUID().toString(), conversationId = id, messageId = reply.id,
                providerId = provider.id, modelId = choice.model.id, apiKeyAlias = credential?.alias.orEmpty(),
                requestTimestamp = start, completionTimestamp = now, inputTokens = null,
                outputTokens = null, totalTokens = null, totalDurationMs = now - start,
                estimatedCostUsd = result.costUsd, status = RequestStatus.SUCCESS,
                routingMode = request.routing, routingReason = "Image generation"
            ))
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) { /* The message is already committed. */ }
        return ImageTurn(id, emptyList())
    }

    private fun ChatMessage.toEntity() = MessageEntity(
        id = id, conversationId = conversationId, role = role.name, content = content, timestamp = timestamp,
        modelId = metadata?.modelId, modelName = metadata?.modelName, providerId = metadata?.providerId,
        providerName = metadata?.providerName, inputTokens = null, outputTokens = null, totalTokens = null,
        cachedTokens = null, reasoningTokens = null, isTokenUsageEstimated = false,
        responseTimeMs = metadata?.responseTimeMs, timeToFirstTokenMs = null, tokensPerSecond = null,
        estimatedCostUsd = metadata?.estimatedCostUsd, routingMode = metadata?.routingMode?.name,
        routingReason = null, isError = false, errorMessage = null,
        imagePrompt = image?.prompt, imageMimeType = image?.mimeType
    )
}
