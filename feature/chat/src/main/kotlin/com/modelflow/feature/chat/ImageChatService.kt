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

internal class ImageChoice(
    val provider: ProviderEntity, val credentialId: String, val base: String,
    val model: ImageOutputModel, val preferred: Boolean
) {
    val type get() = ProviderType.fromId(provider.type)
    val identity get() = model.id to provider.id
    val host get() = base.substringAfter("https://").substringBefore("/")
}

internal class ImagePicker(
    val prompt: String, val choices: List<ImageChoice>, val note: String?,
    val privateMode: Boolean, val routing: RoutingMode, val conversationId: String?
)

internal class ImageTurn(val conversationId: String, val transientMessages: List<ChatMessage>)

private val supported = setOf(ProviderType.OPENAI, ProviderType.GEMINI, ProviderType.OPENROUTER)

private fun BudgetConfig.needsPrice() = hardLimitEnabled && (dailyBudgetUsd != null || monthlyBudgetUsd != null)
private fun ModelEntity.allowed(mode: RoutingMode) =
    isEnabled && isAvailable && (mode == RoutingMode.MANUAL || !isExcludedFromAuto)

internal fun orderedChoices(
    choices: List<ImageChoice>, selected: Pair<String, String>?, previous: Pair<String, String>?,
    freeOnly: Boolean, budget: BudgetConfig
): List<ImageChoice> = choices.filter {
    it.model.verifiedFree || (!freeOnly && !budget.needsPrice())
}.sortedWith(
    compareByDescending<ImageChoice> { it.identity == selected }
        .thenByDescending { it.identity == previous }
        .thenByDescending { it.preferred }
        .thenByDescending { it.model.verifiedFree }
        .thenByDescending { it.provider.id == selected?.second }
        .thenBy { it.provider.displayName }.thenBy { it.model.id }
)

class ImageChatService @Inject constructor(
    private val providers: ProviderDao,
    private val credentials: ApiCredentialDao,
    private val models: ModelDao,
    private val vault: ApiKeyVault,
    private val settings: SettingsDataStore,
    private val client: ImageGenerationClient,
    private val chat: ChatDao,
    private val media: ChatImageMedia,
    private val analytics: AnalyticsRepository
) {
    internal suspend fun prepare(
        prompt: String, conversationId: String?, mode: RoutingMode, selected: Pair<String, String>?,
        previous: Pair<String, String>?
    ): ImagePicker = coroutineScope {
        val prefs = settings.settingsFlow.first()
        if (prefs.isOfflineMode) throw ImageFailure(ImageProblem.OFFLINE)
        val budget = settings.budgetFlow.first()
        val freeOnly = mode == RoutingMode.FREE_ONLY || prefs.defaultRoutingMode == RoutingMode.FREE_ONLY
        val reports = providers.getAllProviders().filter {
            it.isEnabled && ProviderType.fromId(it.type) in supported
        }.map { provider ->
            async {
                val type = ProviderType.fromId(provider.type)
                try {
                    val credential = credentials.getPreferredActiveCredential(provider.id)
                        ?.takeIf { it.isEnabled && it.providerId == provider.id } ?: return@async null
                    val base = client.endpoint(type, provider.baseUrl, credential.customBaseUrl)
                    val key = vault.getKey(credential.id) ?: throw ImageFailure(ImageProblem.KEY)
                    val known = models.getModelsForProvider(provider.id).associateBy { it.id }
                    val choices = client.discover(type, base, key).mapNotNull { model ->
                        val stored = known[model.id]
                        if (stored != null && !stored.allowed(mode)) return@mapNotNull null
                        ImageChoice(provider, credential.id, base, model,
                            stored?.isDefault == true || stored?.isFavorite == true)
                    }
                    choices to null
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    val issue = (e as? ImageFailure)?.problem ?: ImageProblem.NETWORK
                    emptyList<ImageChoice>() to (type.displayName + " · " + issue.hint)
                }
            }
        }.awaitAll().filterNotNull()
        val all = reports.flatMap { it.first }
        val choices = orderedChoices(all, selected, previous, freeOnly, budget)
        val note = when {
            reports.isEmpty() -> "Enable OpenAI, OpenRouter or Gemini with an active saved key in Providers."
            all.isEmpty() -> reports.firstNotNullOfOrNull { it.second }
                ?: "No enabled text-to-image model was found for your active keys."
            choices.isEmpty() && freeOnly -> "No verified free image model is available in Free Only mode."
            choices.isEmpty() -> "Your hard budget requires a verified price. No verified free image model is available."
            else -> reports.firstNotNullOfOrNull { it.second }
        }
        ImagePicker(prompt, choices, note, prefs.privacyModeEnabled, mode, conversationId)
    }

    internal suspend fun generate(picker: ImagePicker, choice: ImageChoice): ImageTurn {
        // Revalidate after user selection. Never try another credential or provider on failure.
        val prefs = settings.settingsFlow.first()
        if (choice !in picker.choices || prefs.isOfflineMode || prefs.privacyModeEnabled != picker.privateMode)
            throw ImageFailure(ImageProblem.CHANGED)
        val provider = providers.getProvider(choice.provider.id)
            ?.takeIf { it.isEnabled && it.type == choice.provider.type } ?: throw ImageFailure(ImageProblem.CHANGED)
        val credential = credentials.getPreferredActiveCredential(provider.id)
            ?.takeIf { it.isEnabled && it.providerId == provider.id && it.id == choice.credentialId }
            ?: throw ImageFailure(ImageProblem.CHANGED)
        val base = client.endpoint(choice.type, provider.baseUrl, credential.customBaseUrl)
        if (base != choice.base) throw ImageFailure(ImageProblem.CHANGED)
        val stored = models.getModelsForProvider(provider.id).find { it.id == choice.model.id }
        if (stored != null && !stored.allowed(picker.routing)) throw ImageFailure(ImageProblem.CHANGED)
        // Token prices do not bound image charges. With a hard spending cap fail closed.
        if (!choice.model.verifiedFree && (picker.routing == RoutingMode.FREE_ONLY ||
                prefs.defaultRoutingMode == RoutingMode.FREE_ONLY || settings.budgetFlow.first().needsPrice()))
            throw ImageFailure(ImageProblem.CHANGED)
        val key = vault.getKey(credential.id) ?: throw ImageFailure(ImageProblem.KEY)
        val start = System.currentTimeMillis()
        val result = client.generate(choice.type, base, key, choice.model, picker.prompt)
        currentCoroutineContext().ensureActive()
        val mime = media.validate(result.bytes)
        val now = System.currentTimeMillis().coerceAtLeast(start + 1)
        val id = picker.conversationId ?: UUID.randomUUID().toString()
        val user = ChatMessage(UUID.randomUUID().toString(), id, MessageRole.USER, picker.prompt, start)
        val meta = MessageMetadata(
            choice.model.id, choice.model.id, provider.id, provider.displayName,
            responseTimeMs = now - start, routingMode = picker.routing, estimatedCostUsd = result.costUsd
        )
        val reply = ChatMessage(
            UUID.randomUUID().toString(), id, MessageRole.ASSISTANT, "Generated image", now,
            metadata = meta, image = ChatImage(picker.prompt, mime, if (picker.privateMode) result.bytes else null)
        )
        if (picker.privateMode) return ImageTurn(id, listOf(user, reply))
        if (settings.settingsFlow.first().privacyModeEnabled) throw ImageFailure(ImageProblem.CHANGED)
        val newConversation = if (picker.conversationId == null)
            ConversationEntity(id, picker.prompt.take(48), start, start, "", null, null, picker.routing.name, 0)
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
            credentials.updateLastUsed(credential.id, now)
            analytics.recordRequest(RequestLog(
                requestId = UUID.randomUUID().toString(), conversationId = id, messageId = reply.id,
                providerId = provider.id, modelId = choice.model.id, apiKeyAlias = credential.alias,
                requestTimestamp = start, completionTimestamp = now, inputTokens = null,
                outputTokens = null, totalTokens = null, totalDurationMs = now - start,
                estimatedCostUsd = result.costUsd, status = RequestStatus.SUCCESS,
                routingMode = picker.routing, routingReason = "Image generation"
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
