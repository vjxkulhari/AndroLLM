package com.modelflow.core.database

import com.modelflow.core.model.*
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.net.URI
import java.security.MessageDigest
import javax.inject.Inject
import javax.inject.Singleton

const val EVIDENCE_TTL = 6 * 60 * 60_000L
const val CATALOG_TTL = 15 * 60_000L

// Key IDs are unique vault handles, never aliases or actual secrets. Keep path case significant.
fun accountScope(providerId: String, credentialId: String?, base: String): String {
    val uri = URI(base.trim()).normalize()
    require(uri.scheme.equals("https", true) && uri.host != null && uri.userInfo == null &&
        uri.query == null && uri.fragment == null)
    val port = if (uri.port < 0) 443 else uri.port
    val input = listOf(providerId, credentialId.orEmpty(), uri.host.lowercase(), port.toString(),
        uri.rawPath.trimEnd('/')).joinToString("\u0000")
    return java.util.Base64.getUrlEncoder().withoutPadding()
        .encodeToString(MessageDigest.getInstance("SHA-256").digest(input.toByteArray()))
}

fun ProviderEntity.effectiveEndpoint(key: ApiCredentialMetadataEntity?): String {
    val type = ProviderType.fromId(this.type)
    val explicit = key?.customBaseUrl?.trim()?.takeIf { it.isNotEmpty() }
    if (explicit != null) return explicit
    // A provider row may still refer to a previous key's custom host.
    if (type.requiresApiKey && type.defaultBaseUrl.isNotBlank()) {
        val saved = runCatching { URI(baseUrl) }.getOrNull()
        val standard = URI(type.defaultBaseUrl)
        if (saved?.host != standard.host || saved.port !in setOf(-1, 443)) return type.defaultBaseUrl
    }
    return baseUrl.ifBlank { type.defaultBaseUrl }
}

private fun ModelHealthEntity.recentSuccess(now: Long) =
    lastSuccessAt?.let { now - it in 0 until EVIDENCE_TTL } == true

fun ModelHealthEntity.status(now: Long): Readiness =
    if (now < observedAt) Readiness.UNVERIFIED
    else if (now >= validUntil) {
        if ((state == Readiness.TEMPORARY.name || state == Readiness.RATE_LIMITED.name) && recentSuccess(now)) Readiness.READY
        else Readiness.UNVERIFIED
    }
    else runCatching { Readiness.valueOf(state) }.getOrDefault(Readiness.UNVERIFIED)

fun ModelHealthEntity.outcome(
    failure: ErrorCategory?, duration: Long, now: Long, retryMs: Long? = null
): ModelHealthEntity {
    val (result, ttl) = when (failure) {
        null -> Readiness.READY to EVIDENCE_TTL
        ErrorCategory.CANCELLED, ErrorCategory.CONTEXT_LIMIT_EXCEEDED -> return this
        ErrorCategory.INVALID_API_KEY, ErrorCategory.MODEL_UNAVAILABLE -> Readiness.DENIED to EVIDENCE_TTL
        ErrorCategory.UNSUPPORTED_ATTACHMENT -> Readiness.UNSUPPORTED to EVIDENCE_TTL
        ErrorCategory.INSUFFICIENT_CREDITS -> Readiness.DENIED to CATALOG_TTL
        ErrorCategory.RATE_LIMIT_EXCEEDED -> Readiness.RATE_LIMITED to (retryMs ?: 60_000L)
        else -> Readiness.TEMPORARY to 30_000L
    }
    val recent = now - observedAt in 0..EVIDENCE_TTL
    val count = if (recent) attempts.coerceAtMost(19) else 0
    val good = if (count == 0) 0 else (successes * count + attempts / 2) / attempts
    val latency = if (failure != null) latencyMs else if (good == 0) duration
        else (latencyMs * 2 + duration) / 3
    return copy(state = result.name, observedAt = now, validUntil = now + ttl.coerceIn(1000L, Long.MAX_VALUE - now),
        successes = good + if (failure == null) 1 else 0, attempts = count + 1, latencyMs = latency,
        lastSuccessAt = when (result) {
            Readiness.READY -> now
            Readiness.TEMPORARY, Readiness.RATE_LIMITED -> lastSuccessAt
            else -> null
        })
}

// A single unaffordable model does not imply an exhausted account.
internal fun shouldSwitchOff(providerId: String, failure: ErrorCategory?, accountRequest: Boolean): Boolean {
    val type = ProviderType.fromId(providerId)
    return failure == ErrorCategory.INVALID_API_KEY ||
        (accountRequest && failure == ErrorCategory.INSUFFICIENT_CREDITS &&
            type.requiresApiKey && type != ProviderType.OPENROUTER && type != ProviderType.CUSTOM)
}

class AccountHealth(val scope: String, records: List<ModelHealthEntity>) {
    private val entries = records.filter { it.scope == scope }.associateBy { it.modelId to it.operation }
    fun entry(id: String, op: ModelCapability) =
        entries[id to op.name] ?: ModelHealthEntity(scope, id, op.name)

    fun status(id: String, op: ModelCapability, now: Long,
               free: Boolean = entry(id, op).zeroCostUntil > now): Readiness {
        if (!free && entries["" to "BUDGET"]?.status(now) == Readiness.DENIED) return Readiness.DENIED
        val account = entries["" to "*"]
        val model = entry(id, op)
        if (account != null) {
            val block = account.status(now)
            if (!block.canTry) return block
            if (account.state != Readiness.RATE_LIMITED.name && model.observedAt <= account.observedAt && model.status(now) == Readiness.READY)
                return Readiness.UNVERIFIED
        }
        return model.status(now)
    }

    fun projected(provider: ProviderEntity, rows: List<ModelEntity>, now: Long): List<ModelInfo> {
        val known = rows.associateBy { it.id }
        val result = mutableListOf<ModelInfo>()
        fun add(id: String, op: ModelCapability, capabilities: Set<ModelCapability>) {
            val row = known[id]
            val item = entry(id, op)
            val enabled = row?.isEnabled != false
            val available = op == ModelCapability.IMAGE_GENERATION || row?.isAvailable == true
            val readiness = when {
                !enabled -> Readiness.DISABLED
                !available -> Readiness.UNSUPPORTED
                else -> status(id, op, now)
            }
            result += ModelInfo(id, provider.id, row?.displayName ?: id, capabilities,
                row?.contextWindow, row?.maxOutputTokens, row?.inputPricePerMillionUsd,
                row?.outputPricePerMillionUsd, enabled, row?.isFavorite == true,
                row?.isExcludedFromAuto == true, row?.isDefault == true,
                row?.averageLatencyMs, row?.usageCount ?: 0, available, readiness,
                if (now >= item.observedAt && now < item.zeroCostUntil) item.zeroCostUntil else 0, scope, op,
                readiness == Readiness.READY && item.recentSuccess(now) &&
                    (item.lastSuccessAt ?: 0) > (entries["" to "*"]?.takeIf {
                        it.state == Readiness.DENIED.name
                    }?.observedAt ?: 0))
        }
        val decision = ProviderType.fromId(provider.type) in setOf(ProviderType.HAL_X, ProviderType.AI_SENSE)
        for (row in rows) {
            val caps = row.capabilitiesCsv.split(",").mapNotNull { name ->
                ModelCapability.entries.find { it.name == name.trim() }
            }.toSet()
            if (decision) add(row.id, ModelCapability.DECISION, setOf(ModelCapability.DECISION))
            else {
                if (ModelCapability.CHAT in caps) add(row.id, ModelCapability.CHAT, caps)
                if (ModelCapability.VISION in caps) add(row.id, ModelCapability.VISION, caps)
            }
        }
        entries.values.filter { it.operation == ModelCapability.IMAGE_GENERATION.name }.forEach {
            add(it.modelId, ModelCapability.IMAGE_GENERATION, setOf(ModelCapability.IMAGE_GENERATION))
        }
        return result
    }
}

fun List<ModelInfo>.onlineReady(freeOnly: Boolean) = filter {
    it.readiness == Readiness.READY && it.isEnabled && it.isAvailable &&
        (!freeOnly || it.isVerifiedFree(ProviderType.fromId(it.providerId)))
}

@Singleton
class ModelHealth @Inject constructor(
    private val dao: AnalyticsDao, private val models: ModelDao,
    private val providers: ProviderDao, private val keys: ApiCredentialDao
) {
    private val mutex = Mutex()
    private val clock = flow {
        while (true) {
            emit(System.currentTimeMillis())
            delay(15_000)
        }
    }

    val catalog: Flow<List<ModelInfo>> = combine(
        models.observeAllModels(), providers.observeProviders(), keys.observeAllCredentials(),
        dao.observeHealth(), clock
    ) { rows, sources, credentials, records, _ ->
        val now = System.currentTimeMillis()
        val scoped = records.groupBy { it.scope }
        val byProvider = rows.groupBy { it.providerId }
        sources.filter { it.isEnabled }.flatMap { provider ->
            val key = credentials.filter { it.isEnabled && it.providerId == provider.id }
                .maxWithOrNull(compareBy<ApiCredentialMetadataEntity> { it.isPreferred }.thenBy { it.createdAt })
            if (key == null && ProviderType.fromId(provider.type).requiresApiKey) return@flatMap emptyList()
            val scope = runCatching {
                accountScope(provider.id, key?.id, provider.effectiveEndpoint(key))
            }.getOrNull() ?: return@flatMap emptyList()
            AccountHealth(scope, scoped[scope].orEmpty()).projected(provider, byProvider[provider.id].orEmpty(), now)
        }
    }.distinctUntilChanged()

    // The provider's shared model rows may have been replaced by another credential.
    // Reuse a sync only when both scope and the provider's last sync timestamp match.
    suspend fun rememberSync(scope: String, timestamp: Long, refreshAt: Long) {
        dao.upsertHealth(listOf(ModelHealthEntity(scope, "", "SYNC",
            observedAt = timestamp, validUntil = refreshAt)))
    }

    suspend fun cachedRefreshAt(scope: String, timestamp: Long, now: Long): Long? =
        dao.syncMarker(scope)?.takeIf {
            it.observedAt == timestamp && now in timestamp until it.validUntil
        }?.validUntil

    suspend fun updateBudget(scope: String, available: Boolean) = mutex.withLock {
        val now = System.currentTimeMillis()
        dao.upsertHealth(listOf(ModelHealthEntity(scope, "", "BUDGET",
            if (available) Readiness.UNVERIFIED.name else Readiness.DENIED.name,
            now, now + CATALOG_TTL)))
    }

    suspend fun snapshot(scope: String) = AccountHealth(scope, dao.scopedHealth(scope))

    suspend fun currentEndpoint(model: ModelInfo, key: ApiCredentialMetadataEntity?,
                                freeOnly: Boolean, automatic: Boolean): String? {
        val provider = providers.getProvider(model.providerId)?.takeIf { it.isEnabled } ?: return null
        val base = provider.effectiveEndpoint(key)
        val scope = runCatching { accountScope(provider.id, key?.id, base) }.getOrNull() ?: return null
        if (scope != model.scope) return null
        val row = models.getModelsForProvider(provider.id).find { it.id == model.id } ?: return null
        if (!row.isEnabled || !row.isAvailable || (automatic && row.isExcludedFromAuto)) return null
        val account = snapshot(scope)
        val now = System.currentTimeMillis()
        if (!account.status(model.id, model.operation, now).canTry) return null
        if (freeOnly && (!model.isVerifiedFree(ProviderType.fromId(provider.type), now) ||
                account.entry(model.id, model.operation).zeroCostUntil <= now)) return null
        return base
    }

    suspend fun observeResult(model: ModelInfo, failure: ErrorCategory?, duration: Long, privateMode: Boolean, retryMs: Long? = null) {
        // The current composer passes an attachment flag but no image bytes to text adapters.
        // A text-only completion cannot prove that vision input actually works.
        if (privateMode || (model.operation == ModelCapability.VISION && failure == null)) return
        try {
            record(model.providerId, model.scope, model.id, model.operation, failure, duration, retryMs)
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (_: Exception) { /* Health storage must never trigger a second completion. */ }
    }

    suspend fun record(
        providerId: String, scope: String, id: String, op: ModelCapability, failure: ErrorCategory?,
        duration: Long, retryMs: Long? = null
    ) = mutex.withLock {
        val now = System.currentTimeMillis()
        val updated = snapshot(scope).entry(id, op).outcome(failure, duration, now, retryMs)
        val changes = mutableListOf(updated)
        if (failure == ErrorCategory.INVALID_API_KEY || failure == ErrorCategory.INSUFFICIENT_CREDITS ||
            (id.isEmpty() && failure == ErrorCategory.RATE_LIMIT_EXCEEDED)) {
            changes += updated.copy(modelId = "", operation = "*", zeroCostUntil = 0)
        }
        dao.upsertHealth(changes)
        if (shouldSwitchOff(providerId, failure, id.isEmpty())) providers.switchOffIfCurrent(providerId, scope)
    }

    // Ordinary catalog membership never extends a previous success or clears a denial.
    suspend fun refresh(scope: String, discovery: List<ModelInfo>, imageOnly: Boolean = false) = mutex.withLock {
        val now = System.currentTimeMillis()
        if (imageOnly && discovery.isNotEmpty()) {
            models.addImageModels(discovery.map {
                ModelEntity(it.id, it.providerId, it.displayName, ModelCapability.IMAGE_GENERATION.name,
                    null, null, null, null, true, false, false, false, null, 0, true)
            })
        }
        val previous = dao.scopedHealth(scope)
        val account = AccountHealth(scope, previous)
        val expanded = discovery.flatMap {
            if (ModelCapability.VISION in it.capabilities) listOf(it, it.copy(operation = ModelCapability.VISION,
                readiness = Readiness.UNVERIFIED, zeroCostUntil = 0))
            else listOf(it)
        }
        val next = expanded.associateBy { it.id to it.operation.name }
        val updates = mutableListOf<ModelHealthEntity>()
        for (old in previous) {
            if (old.modelId.isEmpty() || (old.operation == ModelCapability.IMAGE_GENERATION.name) != imageOnly) continue
            if ((old.modelId to old.operation) !in next) {
                updates += old.copy(state = Readiness.UNSUPPORTED.name, observedAt = now,
                    validUntil = now + CATALOG_TTL, zeroCostUntil = 0, lastSuccessAt = null)
            }
        }
        for (model in expanded) {
            val old = account.entry(model.id, model.operation)
            val current = old.status(now)
            val price = model.zeroCostUntil.coerceAtMost(now + CATALOG_TTL)
            val refreshed = when {
                model.readiness == Readiness.READY && current.canTry ->
                    old.copy(state = Readiness.READY.name, observedAt = now,
                        validUntil = maxOf(now + CATALOG_TTL, (old.lastSuccessAt ?: 0) + EVIDENCE_TTL))
                old.state == Readiness.UNSUPPORTED.name && old.validUntil - old.observedAt == CATALOG_TTL ->
                    old.copy(state = Readiness.UNVERIFIED.name, validUntil = 0)
                else -> old
            }.copy(zeroCostUntil = price)
            if (refreshed != old) updates += refreshed
        }
        if (updates.isNotEmpty()) dao.upsertHealth(updates)
    }
}
