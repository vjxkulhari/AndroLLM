package com.modelflow.core.analytics

import com.modelflow.core.database.AnalyticsDao
import com.modelflow.core.database.ModelDao
import com.modelflow.core.database.ModelPerformanceEntity
import com.modelflow.core.database.RequestLogEntity
import com.modelflow.core.model.RequestLog
import com.modelflow.core.model.RequestStatus
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.first
import com.modelflow.core.model.BudgetConfig
import javax.inject.Inject
import javax.inject.Singleton

data class AnalyticsSummary(
    val totalTokens: Long = 0L,
    val totalInputTokens: Long = 0L,
    val totalOutputTokens: Long = 0L,
    val totalRequests: Int = 0,
    val successfulRequests: Int = 0,
    val failedRequests: Int = 0,
    val estimatedTotalCostUsd: Double = 0.0,
    val avgResponseTimeMs: Long? = null,
    val avgTtftMs: Long? = null,
    val mostUsedModel: String? = null,
    val mostUsedProvider: String? = null,
    val fastestModel: String? = null,
    val tokensByProvider: Map<String, Long> = emptyMap(),
    val tokensByModel: Map<String, Long> = emptyMap(),
    val costByProvider: Map<String, Double> = emptyMap()
)

@Singleton
class AnalyticsRepository @Inject constructor(
    private val analyticsDao: AnalyticsDao,
    private val modelDao: ModelDao
) {
    suspend fun reachedHardLimit(budget: BudgetConfig): Boolean {
        if (!budget.hardLimitEnabled) return false
        suspend fun spent(days: Long) = analyticsDao.observeLogsSince(
            System.currentTimeMillis() - days * 86_400_000L
        ).first().sumOf { it.estimatedCostUsd ?: 0.0 }
        return budget.dailyBudgetUsd?.let { spent(1) >= it } == true ||
            budget.monthlyBudgetUsd?.let { spent(30) >= it } == true
    }

    fun observeRecentLogs(limit: Int = 200): Flow<List<RequestLogEntity>> =
        analyticsDao.observeRecentLogs(limit)

    fun observeSummarySince(sinceTimestamp: Long): Flow<AnalyticsSummary> {
        return analyticsDao.observeLogsSince(sinceTimestamp).map { logs ->
            if (logs.isEmpty()) return@map AnalyticsSummary()

            val totalIn = logs.sumOf { (it.inputTokens ?: 0).toLong() }
            val totalOut = logs.sumOf { (it.outputTokens ?: 0).toLong() }
            val totalTok = logs.sumOf { (it.totalTokens ?: ((it.inputTokens ?: 0) + (it.outputTokens ?: 0))).toLong() }
            val success = logs.count { it.status == RequestStatus.SUCCESS.name }
            val failed = logs.count { it.status == RequestStatus.FAILED.name }
            val totalCost = logs.sumOf { it.estimatedCostUsd ?: 0.0 }

            val durations = logs.mapNotNull { it.totalDurationMs }
            val ttfts = logs.mapNotNull { it.timeToFirstTokenMs }

            val byProvider = logs.groupBy { it.providerId }
                .mapValues { (_, list) -> list.sumOf { (it.totalTokens ?: 0).toLong() } }
            val byModel = logs.groupBy { it.modelId }
                .mapValues { (_, list) -> list.sumOf { (it.totalTokens ?: 0).toLong() } }
            val costByProvider = logs.groupBy { it.providerId }
                .mapValues { (_, list) -> list.sumOf { it.estimatedCostUsd ?: 0.0 } }

            val fastest = logs.filter { it.status == RequestStatus.SUCCESS.name && it.totalDurationMs != null }
                .minByOrNull { it.totalDurationMs!! }?.modelId

            AnalyticsSummary(
                totalTokens = totalTok,
                totalInputTokens = totalIn,
                totalOutputTokens = totalOut,
                totalRequests = logs.size,
                successfulRequests = success,
                failedRequests = failed,
                estimatedTotalCostUsd = totalCost,
                avgResponseTimeMs = if (durations.isNotEmpty()) durations.average().toLong() else null,
                avgTtftMs = if (ttfts.isNotEmpty()) ttfts.average().toLong() else null,
                mostUsedModel = byModel.maxByOrNull { it.value }?.key,
                mostUsedProvider = byProvider.maxByOrNull { it.value }?.key,
                fastestModel = fastest,
                tokensByProvider = byProvider,
                tokensByModel = byModel,
                costByProvider = costByProvider
            )
        }
    }

    suspend fun recordRequest(log: RequestLog) {
        analyticsDao.insertRequestLog(
            RequestLogEntity(
                requestId = log.requestId,
                conversationId = log.conversationId,
                messageId = log.messageId,
                providerId = log.providerId,
                modelId = log.modelId,
                apiKeyAlias = log.apiKeyAlias,
                requestTimestamp = log.requestTimestamp,
                completionTimestamp = log.completionTimestamp,
                inputTokens = log.inputTokens,
                outputTokens = log.outputTokens,
                totalTokens = log.totalTokens,
                cachedTokens = log.cachedTokens,
                reasoningTokens = log.reasoningTokens,
                isTokenUsageEstimated = log.isTokenUsageEstimated,
                timeToFirstTokenMs = log.timeToFirstTokenMs,
                totalDurationMs = log.totalDurationMs,
                tokensPerSecond = log.tokensPerSecond,
                estimatedCostUsd = log.estimatedCostUsd,
                status = log.status.name,
                errorCategory = log.errorCategory?.name,
                routingMode = log.routingMode.name,
                routingReason = log.routingReason,
                retryCount = log.retryCount,
                fallbackFromModelId = log.fallbackFromModelId
            )
        )

        val existing = analyticsDao.getModelPerformance(log.modelId, log.providerId)
        val total = (existing?.totalRequests ?: 0) + 1
        val successCount = (existing?.successfulRequests ?: 0) + if (log.status == RequestStatus.SUCCESS) 1 else 0
        val newLatency = log.totalDurationMs?.toDouble()
        val avgLat = when {
            existing == null -> newLatency ?: 3000.0
            newLatency == null -> existing.avgLatencyMs
            else -> (existing.avgLatencyMs * 0.8) + (newLatency * 0.2)
        }
        val newTtft = log.timeToFirstTokenMs?.toDouble()
        val avgTtft = when {
            existing == null -> newTtft ?: 800.0
            newTtft == null -> existing.avgTtftMs
            else -> (existing.avgTtftMs * 0.8) + (newTtft * 0.2)
        }
        val newTps = log.tokensPerSecond ?: existing?.avgTokensPerSecond ?: 0.0

        analyticsDao.upsertModelPerformance(
            ModelPerformanceEntity(
                modelId = log.modelId,
                providerId = log.providerId,
                totalRequests = total,
                successfulRequests = successCount,
                avgLatencyMs = avgLat,
                avgTtftMs = avgTtft,
                avgTokensPerSecond = newTps,
                lastUpdatedAt = System.currentTimeMillis()
            )
        )
        modelDao.recordUsage(log.modelId, log.providerId, avgLat.toLong())
    }

    suspend fun clearAll() {
        analyticsDao.clearLogs()
        analyticsDao.clearPerformance()
        analyticsDao.clearHealth()
    }
}
