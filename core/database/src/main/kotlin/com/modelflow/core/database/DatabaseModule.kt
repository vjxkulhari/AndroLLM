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

internal val MIGRATION_4_5 = object : Migration(4, 5) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE model_health ADD COLUMN lastSuccessAt INTEGER")
    }
}

internal val MIGRATION_3_4 = object : Migration(3, 4) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL(
            "CREATE TABLE model_health (scope TEXT NOT NULL, modelId TEXT NOT NULL, " +
                "operation TEXT NOT NULL, state TEXT NOT NULL, observedAt INTEGER NOT NULL, " +
                "validUntil INTEGER NOT NULL, zeroCostUntil INTEGER NOT NULL, " +
                "successes INTEGER NOT NULL, attempts INTEGER NOT NULL, latencyMs INTEGER NOT NULL, " +
                "PRIMARY KEY(scope, modelId, operation))"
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
        ).addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5).build()
    }

    @Provides fun provideProviderDao(db: ModelFlowDatabase): ProviderDao = db.providerDao()
    @Provides fun provideApiCredentialDao(db: ModelFlowDatabase): ApiCredentialDao = db.apiCredentialDao()
    @Provides fun provideModelDao(db: ModelFlowDatabase): ModelDao = db.modelDao()
    @Provides fun provideChatDao(db: ModelFlowDatabase): ChatDao = db.chatDao()
    @Provides fun provideAnalyticsDao(db: ModelFlowDatabase): AnalyticsDao = db.analyticsDao()
    @Provides fun providePromptTemplateDao(db: ModelFlowDatabase): PromptTemplateDao = db.promptTemplateDao()
}
