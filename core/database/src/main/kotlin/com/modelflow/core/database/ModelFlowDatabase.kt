package com.modelflow.core.database

import androidx.room.Database
import androidx.room.RoomDatabase

@Database(
    entities = [
        ProviderEntity::class,
        ApiCredentialMetadataEntity::class,
        ModelEntity::class,
        ModelHealthEntity::class,
        ConversationEntity::class,
        MessageEntity::class,
        ImageChunk::class,
        RequestLogEntity::class,
        ModelPerformanceEntity::class,
        PromptTemplateEntity::class
    ],
    version = 5,
    exportSchema = false
)
abstract class ModelFlowDatabase : RoomDatabase() {
    abstract fun providerDao(): ProviderDao
    abstract fun apiCredentialDao(): ApiCredentialDao
    abstract fun modelDao(): ModelDao
    abstract fun chatDao(): ChatDao
    abstract fun analyticsDao(): AnalyticsDao
    abstract fun promptTemplateDao(): PromptTemplateDao
}
