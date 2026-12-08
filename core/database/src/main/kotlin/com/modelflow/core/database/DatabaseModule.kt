package com.modelflow.core.database

import android.content.Context
import androidx.room.Room
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
object DatabaseModule {

    @Provides
    @Singleton
    fun provideDatabase(@ApplicationContext context: Context): ModelFlowDatabase {
        return Room.databaseBuilder(
            context,
            ModelFlowDatabase::class.java,
            "modelflow.db"
        ).fallbackToDestructiveMigration().build()
    }

    @Provides fun provideProviderDao(db: ModelFlowDatabase): ProviderDao = db.providerDao()
    @Provides fun provideApiCredentialDao(db: ModelFlowDatabase): ApiCredentialDao = db.apiCredentialDao()
    @Provides fun provideModelDao(db: ModelFlowDatabase): ModelDao = db.modelDao()
    @Provides fun provideChatDao(db: ModelFlowDatabase): ChatDao = db.chatDao()
    @Provides fun provideAnalyticsDao(db: ModelFlowDatabase): AnalyticsDao = db.analyticsDao()
    @Provides fun providePromptTemplateDao(db: ModelFlowDatabase): PromptTemplateDao = db.promptTemplateDao()
}
