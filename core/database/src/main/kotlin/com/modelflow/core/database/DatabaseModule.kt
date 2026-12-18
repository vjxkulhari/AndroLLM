package com.modelflow.core.database

import android.content.Context
import androidx.room.Room
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

private val MIGRATION_1_2 = object : Migration(1, 2) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE models ADD COLUMN autoDisableLocked INTEGER NOT NULL DEFAULT 0")
    }
}

internal val MIGRATION_2_3 = object : Migration(2, 3) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE messages ADD COLUMN imagePrompt TEXT")
        db.execSQL("ALTER TABLE messages ADD COLUMN imageMimeType TEXT")
        db.execSQL(
            "CREATE TABLE image_chunks (messageId TEXT NOT NULL, part INTEGER NOT NULL, " +
                "bytes BLOB NOT NULL, PRIMARY KEY(messageId, part), " +
                "FOREIGN KEY(messageId) REFERENCES messages(id) ON UPDATE NO ACTION ON DELETE CASCADE)"
        )
    }
}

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
        ).addMigrations(MIGRATION_1_2, MIGRATION_2_3).build()
    }

    @Provides fun provideProviderDao(db: ModelFlowDatabase): ProviderDao = db.providerDao()
    @Provides fun provideApiCredentialDao(db: ModelFlowDatabase): ApiCredentialDao = db.apiCredentialDao()
    @Provides fun provideModelDao(db: ModelFlowDatabase): ModelDao = db.modelDao()
    @Provides fun provideChatDao(db: ModelFlowDatabase): ChatDao = db.chatDao()
    @Provides fun provideAnalyticsDao(db: ModelFlowDatabase): AnalyticsDao = db.analyticsDao()
    @Provides fun providePromptTemplateDao(db: ModelFlowDatabase): PromptTemplateDao = db.promptTemplateDao()
}
