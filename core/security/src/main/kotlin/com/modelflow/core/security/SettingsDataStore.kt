package com.modelflow.core.security

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.doublePreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.modelflow.core.model.AppSettings
import com.modelflow.core.model.BudgetConfig
import com.modelflow.core.model.GlassIntensity
import com.modelflow.core.model.RoutingMode
import com.modelflow.core.model.ThemeMode
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import javax.inject.Inject
import javax.inject.Singleton

private val Context.settingsDataStore: DataStore<Preferences> by preferencesDataStore(name = "modelflow_settings")

@Singleton
class SettingsDataStore @Inject constructor(
    @ApplicationContext private val context: Context
) {
    private object Keys {
        val THEME_MODE = stringPreferencesKey("theme_mode")
        val GLASS_INTENSITY = stringPreferencesKey("glass_intensity")
        val ANIMATIONS_ENABLED = booleanPreferencesKey("animations_enabled")
        val HAPTICS_ENABLED = booleanPreferencesKey("haptics_enabled")
        val DEFAULT_ROUTING_MODE = stringPreferencesKey("default_routing_mode")
        val TEMPERATURE = floatPreferencesKey("temperature")
        val TOP_P = floatPreferencesKey("top_p")
        val MAX_OUTPUT_TOKENS = intPreferencesKey("max_output_tokens")
        val DEFAULT_SYSTEM_PROMPT = stringPreferencesKey("default_system_prompt")
        val STREAMING_ENABLED = booleanPreferencesKey("streaming_enabled")
        val AUTO_FALLBACK_ENABLED = booleanPreferencesKey("auto_fallback_enabled")
        val REQUEST_TIMEOUT_SECONDS = intPreferencesKey("request_timeout_seconds")
        val PRIVACY_MODE = booleanPreferencesKey("privacy_mode")
        val BLOCK_SCREENSHOTS = booleanPreferencesKey("block_screenshots")
        val BIOMETRIC_LOCK = booleanPreferencesKey("biometric_lock")
        val ONBOARDING_COMPLETED = booleanPreferencesKey("onboarding_completed")
        val PLAYGROUND_WEB_SEARCH_ENABLED = booleanPreferencesKey("playground_web_search_enabled")
        val PLAYGROUND_SEARCH_PROVIDER_ID = stringPreferencesKey("playground_search_provider_id")
        val PARALLEL_SEARCH_ENABLED = booleanPreferencesKey("parallel_search_enabled")
        val KEENABLE_SEARCH_ENABLED = booleanPreferencesKey("keenable_search_enabled")
        val DELETED_DEFAULT_PROVIDER_IDS = stringSetPreferencesKey("deleted_default_provider_ids")

        val DAILY_BUDGET_USD = doublePreferencesKey("daily_budget_usd")
        val MONTHLY_BUDGET_USD = doublePreferencesKey("monthly_budget_usd")
        val PER_REQ_MAX_TOKENS = intPreferencesKey("per_req_max_tokens")
        val HARD_LIMIT_ENABLED = booleanPreferencesKey("hard_limit_enabled")
        val WARNING_THRESHOLD = intPreferencesKey("warning_threshold")
        val USD_TO_INR_RATE = doublePreferencesKey("usd_to_inr_rate")
        val SHOW_INR = booleanPreferencesKey("show_inr")
    }

    val settingsFlow: Flow<AppSettings> = context.settingsDataStore.data.map { prefs ->
        AppSettings(
            themeMode = prefs[Keys.THEME_MODE]?.let { runCatching { ThemeMode.valueOf(it) }.getOrNull() } ?: ThemeMode.SYSTEM,
            glassIntensity = prefs[Keys.GLASS_INTENSITY]?.let { runCatching { GlassIntensity.valueOf(it) }.getOrNull() } ?: GlassIntensity.BALANCED,
            animationsEnabled = prefs[Keys.ANIMATIONS_ENABLED] ?: true,
            hapticFeedbackEnabled = prefs[Keys.HAPTICS_ENABLED] ?: true,
            defaultRoutingMode = prefs[Keys.DEFAULT_ROUTING_MODE]?.let { runCatching { RoutingMode.valueOf(it) }.getOrNull() } ?: RoutingMode.SMART,
            temperature = prefs[Keys.TEMPERATURE] ?: 0.7f,
            topP = prefs[Keys.TOP_P] ?: 1.0f,
            maxOutputTokens = prefs[Keys.MAX_OUTPUT_TOKENS] ?: 4096,
            defaultSystemPrompt = prefs[Keys.DEFAULT_SYSTEM_PROMPT] ?: "",
            streamingEnabled = prefs[Keys.STREAMING_ENABLED] ?: true,
            autoFallbackEnabled = prefs[Keys.AUTO_FALLBACK_ENABLED] ?: true,
            requestTimeoutSeconds = prefs[Keys.REQUEST_TIMEOUT_SECONDS] ?: 60,
            privacyModeEnabled = prefs[Keys.PRIVACY_MODE] ?: false,
            blockScreenshots = prefs[Keys.BLOCK_SCREENSHOTS] ?: false,
            biometricLockEnabled = prefs[Keys.BIOMETRIC_LOCK] ?: false,
            onboardingCompleted = prefs[Keys.ONBOARDING_COMPLETED] ?: false,
            playgroundWebSearchEnabled = prefs[Keys.PLAYGROUND_WEB_SEARCH_ENABLED] ?: false,
            playgroundSearchProviderId = prefs[Keys.PLAYGROUND_SEARCH_PROVIDER_ID]
                ?.takeUnless { it == "none" } ?: "auto",
            parallelSearchEnabled = prefs[Keys.PARALLEL_SEARCH_ENABLED] ?: true,
            keenableSearchEnabled = prefs[Keys.KEENABLE_SEARCH_ENABLED] ?: true,
            deletedDefaultProviderIds = prefs[Keys.DELETED_DEFAULT_PROVIDER_IDS] ?: emptySet()
        )
    }

    val budgetFlow: Flow<BudgetConfig> = context.settingsDataStore.data.map { prefs ->
        BudgetConfig(
            dailyBudgetUsd = prefs[Keys.DAILY_BUDGET_USD],
            monthlyBudgetUsd = prefs[Keys.MONTHLY_BUDGET_USD],
            perRequestMaxOutputTokens = prefs[Keys.PER_REQ_MAX_TOKENS] ?: 4096,
            hardLimitEnabled = prefs[Keys.HARD_LIMIT_ENABLED] ?: false,
            warningThresholdPercent = prefs[Keys.WARNING_THRESHOLD] ?: 80,
            usdToInrRate = prefs[Keys.USD_TO_INR_RATE] ?: 84.5,
            showInr = prefs[Keys.SHOW_INR] ?: false
        )
    }

    suspend fun updateSettings(transform: (AppSettings) -> AppSettings) {
        context.settingsDataStore.edit { prefs ->
            val current = AppSettings(
                themeMode = prefs[Keys.THEME_MODE]?.let { runCatching { ThemeMode.valueOf(it) }.getOrNull() } ?: ThemeMode.SYSTEM,
                glassIntensity = prefs[Keys.GLASS_INTENSITY]?.let { runCatching { GlassIntensity.valueOf(it) }.getOrNull() } ?: GlassIntensity.BALANCED,
                animationsEnabled = prefs[Keys.ANIMATIONS_ENABLED] ?: true,
                hapticFeedbackEnabled = prefs[Keys.HAPTICS_ENABLED] ?: true,
                defaultRoutingMode = prefs[Keys.DEFAULT_ROUTING_MODE]?.let { runCatching { RoutingMode.valueOf(it) }.getOrNull() } ?: RoutingMode.SMART,
                temperature = prefs[Keys.TEMPERATURE] ?: 0.7f,
                topP = prefs[Keys.TOP_P] ?: 1.0f,
                maxOutputTokens = prefs[Keys.MAX_OUTPUT_TOKENS] ?: 4096,
                defaultSystemPrompt = prefs[Keys.DEFAULT_SYSTEM_PROMPT] ?: "",
                streamingEnabled = prefs[Keys.STREAMING_ENABLED] ?: true,
                autoFallbackEnabled = prefs[Keys.AUTO_FALLBACK_ENABLED] ?: true,
                requestTimeoutSeconds = prefs[Keys.REQUEST_TIMEOUT_SECONDS] ?: 60,
                privacyModeEnabled = prefs[Keys.PRIVACY_MODE] ?: false,
                blockScreenshots = prefs[Keys.BLOCK_SCREENSHOTS] ?: false,
                biometricLockEnabled = prefs[Keys.BIOMETRIC_LOCK] ?: false,
                onboardingCompleted = prefs[Keys.ONBOARDING_COMPLETED] ?: false,
                playgroundWebSearchEnabled = prefs[Keys.PLAYGROUND_WEB_SEARCH_ENABLED] ?: false,
                playgroundSearchProviderId = prefs[Keys.PLAYGROUND_SEARCH_PROVIDER_ID]
                    ?.takeUnless { it == "none" } ?: "auto",
                parallelSearchEnabled = prefs[Keys.PARALLEL_SEARCH_ENABLED] ?: true,
                keenableSearchEnabled = prefs[Keys.KEENABLE_SEARCH_ENABLED] ?: true,
                deletedDefaultProviderIds = prefs[Keys.DELETED_DEFAULT_PROVIDER_IDS] ?: emptySet()
            )
            val updated = transform(current)
            prefs[Keys.THEME_MODE] = updated.themeMode.name
            prefs[Keys.GLASS_INTENSITY] = updated.glassIntensity.name
            prefs[Keys.ANIMATIONS_ENABLED] = updated.animationsEnabled
            prefs[Keys.HAPTICS_ENABLED] = updated.hapticFeedbackEnabled
            prefs[Keys.DEFAULT_ROUTING_MODE] = updated.defaultRoutingMode.name
            prefs[Keys.TEMPERATURE] = updated.temperature
            prefs[Keys.TOP_P] = updated.topP
            prefs[Keys.MAX_OUTPUT_TOKENS] = updated.maxOutputTokens
            prefs[Keys.DEFAULT_SYSTEM_PROMPT] = updated.defaultSystemPrompt
            prefs[Keys.STREAMING_ENABLED] = updated.streamingEnabled
            prefs[Keys.AUTO_FALLBACK_ENABLED] = updated.autoFallbackEnabled
            prefs[Keys.REQUEST_TIMEOUT_SECONDS] = updated.requestTimeoutSeconds
            prefs[Keys.PRIVACY_MODE] = updated.privacyModeEnabled
            prefs[Keys.BLOCK_SCREENSHOTS] = updated.blockScreenshots
            prefs[Keys.BIOMETRIC_LOCK] = updated.biometricLockEnabled
            prefs[Keys.ONBOARDING_COMPLETED] = updated.onboardingCompleted
            prefs[Keys.PLAYGROUND_WEB_SEARCH_ENABLED] = updated.playgroundWebSearchEnabled
            prefs[Keys.PLAYGROUND_SEARCH_PROVIDER_ID] = updated.playgroundSearchProviderId
            prefs[Keys.PARALLEL_SEARCH_ENABLED] = updated.parallelSearchEnabled
            prefs[Keys.KEENABLE_SEARCH_ENABLED] = updated.keenableSearchEnabled
            prefs[Keys.DELETED_DEFAULT_PROVIDER_IDS] = updated.deletedDefaultProviderIds
        }
    }

    suspend fun updateBudget(config: BudgetConfig) {
        context.settingsDataStore.edit { prefs ->
            config.dailyBudgetUsd?.let { prefs[Keys.DAILY_BUDGET_USD] = it } ?: prefs.remove(Keys.DAILY_BUDGET_USD)
            config.monthlyBudgetUsd?.let { prefs[Keys.MONTHLY_BUDGET_USD] = it } ?: prefs.remove(Keys.MONTHLY_BUDGET_USD)
            prefs[Keys.PER_REQ_MAX_TOKENS] = config.perRequestMaxOutputTokens
            prefs[Keys.HARD_LIMIT_ENABLED] = config.hardLimitEnabled
            prefs[Keys.WARNING_THRESHOLD] = config.warningThresholdPercent
            prefs[Keys.USD_TO_INR_RATE] = config.usdToInrRate
            prefs[Keys.SHOW_INR] = config.showInr
        }
    }

    suspend fun clearAll() {
        context.settingsDataStore.edit { it.clear() }
    }
}
