package com.modelflow.core.database

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import kotlinx.coroutines.flow.Flow

@Dao
interface ProviderDao {
    @Query("SELECT * FROM providers ORDER BY displayName ASC")
    fun observeProviders(): Flow<List<ProviderEntity>>

    @Query("SELECT * FROM providers")
    suspend fun getAllProviders(): List<ProviderEntity>

    @Query("SELECT * FROM providers WHERE id = :id")
    suspend fun getProvider(id: String): ProviderEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertProvider(provider: ProviderEntity)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertProvidersIfAbsent(providers: List<ProviderEntity>)

    @Query("UPDATE providers SET isEnabled = :enabled WHERE id = :id")
    suspend fun setProviderEnabled(id: String, enabled: Boolean)

    @Query("SELECT * FROM api_credential_metadata WHERE providerId = :id AND isEnabled = 1 ORDER BY isPreferred DESC, createdAt DESC LIMIT 1")
    suspend fun activeKeyForSwitch(id: String): ApiCredentialMetadataEntity?

    @Query("UPDATE providers SET isEnabled = 0, connectionStatus = 'DISCONNECTED', lastSuccessfulRequestAt = NULL WHERE id = :id")
    suspend fun markProviderOff(id: String)

    // Ignore failures from a previous credential or endpoint.
    @Transaction
    suspend fun switchOffIfCurrent(id: String, scope: String) {
        val provider = getProvider(id)?.takeIf { it.isEnabled } ?: return
        val key = activeKeyForSwitch(id)
        if (accountScope(id, key?.id, provider.effectiveEndpoint(key)) == scope) markProviderOff(id)
    }

    @Query("UPDATE model_health SET state = 'UNVERIFIED', validUntil = 0 WHERE scope = :scope AND state = 'DENIED' " +
        "AND observedAt = (SELECT observedAt FROM model_health WHERE scope = :scope AND modelId = '' AND operation = '*' AND state = 'DENIED')")
    suspend fun resetAccountDenial(scope: String)

    @Transaction
    suspend fun retryProvider(id: String) {
        val provider = getProvider(id) ?: return
        val key = activeKeyForSwitch(id)
        val scope = runCatching { accountScope(id, key?.id, provider.effectiveEndpoint(key)) }.getOrNull()
        if (scope != null) resetAccountDenial(scope)
        setProviderEnabled(id, true)
    }

    @Query("UPDATE providers SET connectionStatus = :status, availableModelsCount = :modelsCount, lastSuccessfulRequestAt = :lastSuccess WHERE id = :id")
    suspend fun updateConnectionStatus(id: String, status: String, modelsCount: Int, lastSuccess: Long?)

    @Query("DELETE FROM providers WHERE id = :id")
    suspend fun deleteProvider(id: String)
}

@Dao
interface ApiCredentialDao {
    @Query("SELECT * FROM api_credential_metadata WHERE providerId = :providerId ORDER BY isPreferred DESC, createdAt DESC")
    fun observeCredentialsForProvider(providerId: String): Flow<List<ApiCredentialMetadataEntity>>

    @Query("SELECT * FROM api_credential_metadata")
    fun observeAllCredentials(): Flow<List<ApiCredentialMetadataEntity>>

    @Query("SELECT * FROM api_credential_metadata WHERE providerId = :providerId AND isEnabled = 1 ORDER BY isPreferred DESC, createdAt DESC LIMIT 1")
    suspend fun getPreferredActiveCredential(providerId: String): ApiCredentialMetadataEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertCredential(credential: ApiCredentialMetadataEntity)

    @Query("UPDATE api_credential_metadata SET isPreferred = (id = :credentialId) WHERE providerId = :providerId")
    suspend fun setPreferredCredential(providerId: String, credentialId: String)

    @Query("UPDATE api_credential_metadata SET isEnabled = :enabled WHERE id = :credentialId")
    suspend fun setCredentialEnabled(credentialId: String, enabled: Boolean)

    @Query("UPDATE api_credential_metadata SET lastUsedAt = :timestamp WHERE id = :credentialId")
    suspend fun updateLastUsed(credentialId: String, timestamp: Long)

    @Query("DELETE FROM api_credential_metadata WHERE id = :credentialId")
    suspend fun deleteCredential(credentialId: String)

    @Query("DELETE FROM api_credential_metadata")
    suspend fun deleteAllCredentials()
}

@Dao
interface ModelDao {
    @Query("SELECT * FROM models ORDER BY isFavorite DESC, displayName ASC")
    fun observeAllModels(): Flow<List<ModelEntity>>

    @Query("SELECT * FROM models WHERE providerId = :providerId ORDER BY displayName ASC")
    fun observeModelsForProvider(providerId: String): Flow<List<ModelEntity>>

    @Query("SELECT * FROM models WHERE isEnabled = 1 AND isAvailable = 1")
    suspend fun getEnabledModels(): List<ModelEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertModels(models: List<ModelEntity>)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun addImageModels(models: List<ModelEntity>)

    @Query("SELECT * FROM models WHERE providerId = :providerId")
    suspend fun getModelsForProvider(providerId: String): List<ModelEntity>

    @Query("DELETE FROM models WHERE providerId = :providerId")
    suspend fun deleteModelsForProvider(providerId: String)

    @Query("UPDATE models SET isAvailable = 0 WHERE providerId = :providerId AND capabilitiesCsv != 'IMAGE_GENERATION'")
    suspend fun markCatalogUnavailable(providerId: String)

    @Transaction
    suspend fun replaceModelsForProvider(providerId: String, newModels: List<ModelEntity>) {
        val existingById = getModelsForProvider(providerId).associateBy { it.id }
        // A refresh can hide a model, but must not erase user settings or prior history.
        markCatalogUnavailable(providerId)
        val merged = newModels.map { m ->
            val prev = existingById[m.id]
            if (prev != null) {
                m.copy(
                    isEnabled = prev.isEnabled,
                    isFavorite = prev.isFavorite,
                    isExcludedFromAuto = prev.isExcludedFromAuto,
                    isDefault = prev.isDefault,
                    averageLatencyMs = prev.averageLatencyMs,
                    usageCount = prev.usageCount,
                    autoDisableLocked = prev.autoDisableLocked
                )
            } else m
        }
        upsertModels(merged)
    }

    @Query("UPDATE models SET isFavorite = :favorite WHERE id = :modelId AND providerId = :providerId")
    suspend fun setFavorite(modelId: String, providerId: String, favorite: Boolean)

    @Query("UPDATE models SET isEnabled = :enabled WHERE id = :modelId AND providerId = :providerId")
    suspend fun setEnabled(modelId: String, providerId: String, enabled: Boolean)

    @Query(
        "UPDATE models SET isEnabled = :enabled, " +
            "autoDisableLocked = CASE WHEN :enabled = 1 THEN 1 ELSE autoDisableLocked END " +
            "WHERE id = :modelId AND providerId = :providerId"
    )
    suspend fun setEnabledByUser(modelId: String, providerId: String, enabled: Boolean)

    @Query("UPDATE models SET isEnabled = 0 WHERE id = :modelId AND providerId = :providerId AND autoDisableLocked = 0")
    suspend fun autoDisableIfNotLocked(modelId: String, providerId: String)

    @Query("UPDATE models SET isExcludedFromAuto = :excluded WHERE id = :modelId AND providerId = :providerId")
    suspend fun setExcludedFromAuto(modelId: String, providerId: String, excluded: Boolean)

    @Transaction
    suspend fun setDefaultModel(modelId: String, providerId: String) {
        clearDefaultModel()
        markDefaultModel(modelId, providerId)
    }

    @Query("UPDATE models SET isDefault = 0 WHERE isDefault = 1")
    suspend fun clearDefaultModel()

    @Query("UPDATE models SET isDefault = 1 WHERE id = :modelId AND providerId = :providerId")
    suspend fun markDefaultModel(modelId: String, providerId: String)

    @Query("UPDATE models SET usageCount = usageCount + 1, averageLatencyMs = :avgLatency WHERE id = :modelId AND providerId = :providerId")
    suspend fun recordUsage(modelId: String, providerId: String, avgLatency: Long?)
}

@Dao
interface ChatDao {
    @Query("SELECT * FROM conversations ORDER BY updatedAt DESC")
    fun observeConversations(): Flow<List<ConversationEntity>>

    @Query("SELECT * FROM conversations WHERE title LIKE '%' || :query || '%' OR lastMessagePreview LIKE '%' || :query || '%' ORDER BY updatedAt DESC")
    fun searchConversations(query: String): Flow<List<ConversationEntity>>

    @Query("SELECT * FROM conversations WHERE id = :id")
    suspend fun getConversation(id: String): ConversationEntity?

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertConversationIfAbsent(conversation: ConversationEntity): Long

    @Query(
        "UPDATE conversations SET title = :title, updatedAt = :updatedAt, lastMessagePreview = :lastMessagePreview, " +
            "selectedModelId = :selectedModelId, selectedProviderId = :selectedProviderId, " +
            "routingMode = :routingMode, messageCount = :messageCount WHERE id = :id"
    )
    suspend fun updateConversationMetadata(
        id: String,
        title: String,
        updatedAt: Long,
        lastMessagePreview: String,
        selectedModelId: String?,
        selectedProviderId: String?,
        routingMode: String,
        messageCount: Int
    )

    @Transaction
    suspend fun upsertConversation(conversation: ConversationEntity) {
        val inserted = insertConversationIfAbsent(conversation)
        if (inserted == -1L) {
            updateConversationMetadata(
                id = conversation.id,
                title = conversation.title,
                updatedAt = conversation.updatedAt,
                lastMessagePreview = conversation.lastMessagePreview,
                selectedModelId = conversation.selectedModelId,
                selectedProviderId = conversation.selectedProviderId,
                routingMode = conversation.routingMode,
                messageCount = conversation.messageCount
            )
        }
    }

    @Query("UPDATE conversations SET title = :title WHERE id = :id")
    suspend fun renameConversation(id: String, title: String)

    @Query("DELETE FROM conversations WHERE id = :id")
    suspend fun deleteConversation(id: String)

    @Query("DELETE FROM conversations")
    suspend fun deleteAllConversations()

    @Query("SELECT * FROM messages WHERE conversationId = :conversationId ORDER BY timestamp ASC")
    fun observeMessages(conversationId: String): Flow<List<MessageEntity>>

    @Query("SELECT * FROM messages WHERE conversationId = :conversationId ORDER BY timestamp ASC")
    suspend fun getMessages(conversationId: String): List<MessageEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertMessage(message: MessageEntity)

    @Insert
    suspend fun insertImageChunk(chunk: ImageChunk)

    @Query("SELECT * FROM image_chunks WHERE messageId = :messageId ORDER BY part")
    suspend fun imageChunks(messageId: String): List<ImageChunk>

    @Query("UPDATE conversations SET updatedAt = :now, lastMessagePreview = :preview, " +
        "messageCount = messageCount + 2 WHERE id = :id")
    suspend fun noteImageTurn(id: String, now: Long, preview: String)

    @Transaction
    suspend fun storeImageTurn(
        newConversation: ConversationEntity?, user: MessageEntity, reply: MessageEntity, bytes: ByteArray
    ) {
        if (newConversation != null) insertConversationIfAbsent(newConversation)
        upsertMessage(user)
        upsertMessage(reply)
        val size = 256 * 1024
        for (offset in bytes.indices step size) {
            insertImageChunk(ImageChunk(reply.id, offset / size, bytes.copyOfRange(offset, minOf(offset + size, bytes.size))))
        }
        noteImageTurn(reply.conversationId, reply.timestamp, reply.content)
    }

    @Query("DELETE FROM messages WHERE id = :messageId")
    suspend fun deleteMessage(messageId: String)
}

@Dao
interface AnalyticsDao {
    @Query("SELECT * FROM model_health")
    fun observeHealth(): Flow<List<ModelHealthEntity>>

    @Query("SELECT * FROM model_health WHERE scope = :scope")
    suspend fun scopedHealth(scope: String): List<ModelHealthEntity>

    @Query("SELECT * FROM model_health WHERE scope = :scope AND modelId = '' AND operation = 'SYNC'")
    suspend fun syncMarker(scope: String): ModelHealthEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertHealth(records: List<ModelHealthEntity>)

    @Query("DELETE FROM model_health")
    suspend fun clearHealth()

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertRequestLog(log: RequestLogEntity)

    @Query("SELECT * FROM request_logs ORDER BY requestTimestamp DESC LIMIT :limit")
    fun observeRecentLogs(limit: Int = 200): Flow<List<RequestLogEntity>>

    @Query("SELECT * FROM request_logs WHERE requestTimestamp >= :sinceTimestamp ORDER BY requestTimestamp DESC")
    fun observeLogsSince(sinceTimestamp: Long): Flow<List<RequestLogEntity>>

    @Query("DELETE FROM request_logs")
    suspend fun clearLogs()

    @Query("SELECT * FROM model_performance")
    fun observeModelPerformance(): Flow<List<ModelPerformanceEntity>>

    @Query("SELECT * FROM model_performance WHERE modelId = :modelId AND providerId = :providerId")
    suspend fun getModelPerformance(modelId: String, providerId: String): ModelPerformanceEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertModelPerformance(perf: ModelPerformanceEntity)

    @Query("DELETE FROM model_performance")
    suspend fun clearPerformance()
}

@Dao
interface PromptTemplateDao {
    @Query("SELECT * FROM prompt_templates ORDER BY isFavorite DESC, createdAt DESC")
    fun observePrompts(): Flow<List<PromptTemplateEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertPrompt(prompt: PromptTemplateEntity)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertPromptsIfAbsent(prompts: List<PromptTemplateEntity>)

    @Query("DELETE FROM prompt_templates WHERE id = :id")
    suspend fun deletePrompt(id: String)
}
