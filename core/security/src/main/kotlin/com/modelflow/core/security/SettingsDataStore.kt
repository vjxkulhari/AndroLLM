package com.modelflow.core.security

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.doublePreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.modelflow.core.model.AppSettings
import com.modelflow.core.model.AutoSwitchTimeoutPreset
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
        val FREE_ONLY = booleanPreferencesKey("free_only_enabled")
        val DEFAULT_ROUTING_MODE = stringPreferencesKey("default_routing_mode")
        val TEMPERATURE = floatPreferencesKey("temperature")
        val TOP_P = floatPreferencesKey("top_p")
        val MAX_OUTPUT_TOKENS = intPreferencesKey("max_output_tokens")
        val DEFAULT_SYSTEM_PROMPT = stringPreferencesKey("default_system_prompt")
        val STREAMING_ENABLED = booleanPreferencesKey("streaming_enabled")
        val AUTO_SWITCH_TIMEOUT_PRESET = stringPreferencesKey("auto_switch_timeout_preset")
        val CUSTOM_AUTO_SWITCH_TIMEOUT_MS = longPreferencesKey("custom_auto_switch_timeout_ms")
        val MAX_AUTO_FALLBACK_ATTEMPTS = intPreferencesKey("max_auto_fallback_attempts")
        val REQUEST_TIMEOUT_SECONDS = intPreferencesKey("request_timeout_seconds")
        val PRIVACY_MODE = booleanPreferencesKey("privacy_mode")
        val tokenMode = stringPreferencesKey("smart_tokenMode")
        val tokenBudget = intPreferencesKey("smart_tokenBudget")
        val tokenReserve = intPreferencesKey("smart_tokenReserve")
        val tokenRecent = intPreferencesKey("smart_tokenRecent")
        val tokenSummary = booleanPreferencesKey("smart_tokenSummary")
        val tokenThreshold = intPreferencesKey("smart_tokenThreshold")
        val tokenAdaptive = booleanPreferencesKey("smart_tokenAdaptive")
        val tokenVisible = booleanPreferencesKey("smart_tokenVisible")
        val BLOCK_SCREENSHOTS = booleanPreferencesKey("block_screenshots")
        val BIOMETRIC_LOCK = booleanPreferencesKey("biometric_lock")
        val ONBOARDING_COMPLETED = booleanPreferencesKey("onboarding_completed")
        val PROVIDERS_INITIALIZED = booleanPreferencesKey("providers_initialized")
        val PLAYGROUND_WEB_SEARCH_ENABLED = booleanPreferencesKey("playground_web_search_enabled")
        val PLAYGROUND_SEARCH_PROVIDER_ID = stringPreferencesKey("playground_search_provider_id")
        val PARALLEL_SEARCH_ENABLED = booleanPreferencesKey("parallel_search_enabled")
        val KEENABLE_SEARCH_ENABLED = booleanPreferencesKey("keenable_search_enabled")
        val DELETED_DEFAULT_PROVIDER_IDS = stringSetPreferencesKey("deleted_default_provider_ids")
        val IS_OFFLINE_MODE = booleanPreferencesKey("is_offline_mode")
        val SELECTED_OFFLINE_MODEL_ID = stringPreferencesKey("selected_offline_model_id")

        val DAILY_BUDGET_USD = doublePreferencesKey("daily_budget_usd")
        val MONTHLY_BUDGET_USD = doublePreferencesKey("monthly_budget_usd")
        val PER_REQ_MAX_TOKENS = intPreferencesKey("per_req_max_tokens")
        val HARD_LIMIT_ENABLED = booleanPreferencesKey("hard_limit_enabled")
        val WARNING_THRESHOLD = intPreferencesKey("warning_threshold")
        val USD_TO_INR_RATE = doublePreferencesKey("usd_to_inr_rate")
        val SHOW_INR = booleanPreferencesKey("show_inr")
    }

    val settingsFlow: Flow<AppSettings> = context.settingsDataStore.data.map { it.toAppSettings() }

    private fun Preferences.toAppSettings(): AppSettings = AppSettings(
        themeMode = this[Keys.THEME_MODE]?.let { runCatching { ThemeMode.valueOf(it) }.getOrNull() } ?: ThemeMode.SYSTEM,
        glassIntensity = this[Keys.GLASS_INTENSITY]?.let { runCatching { GlassIntensity.valueOf(it) }.getOrNull() } ?: GlassIntensity.BALANCED,
        animationsEnabled = this[Keys.ANIMATIONS_ENABLED] ?: true,
        hapticFeedbackEnabled = this[Keys.HAPTICS_ENABLED] ?: true,
        freeOnlyEnabled = this[Keys.FREE_ONLY] ?: false,
        defaultRoutingMode = this[Keys.DEFAULT_ROUTING_MODE]?.let { runCatching { RoutingMode.valueOf(it) }.getOrNull() } ?: RoutingMode.SMART,
        temperature = this[Keys.TEMPERATURE] ?: 0.7f,
        topP = this[Keys.TOP_P] ?: 1.0f,
        maxOutputTokens = this[Keys.MAX_OUTPUT_TOKENS] ?: 4096,
        defaultSystemPrompt = this[Keys.DEFAULT_SYSTEM_PROMPT] ?: "",
        streamingEnabled = this[Keys.STREAMING_ENABLED] ?: true,
        autoSwitchTimeoutPreset = this[Keys.AUTO_SWITCH_TIMEOUT_PRESET]
            ?.let { runCatching { AutoSwitchTimeoutPreset.valueOf(it) }.getOrNull() }
            ?: AutoSwitchTimeoutPreset.FAST,
        customAutoSwitchTimeoutMs = (this[Keys.CUSTOM_AUTO_SWITCH_TIMEOUT_MS] ?: 4_000L).coerceIn(1_000L, 60_000L),
        maxAutoFallbackAttempts = (this[Keys.MAX_AUTO_FALLBACK_ATTEMPTS] ?: 3).coerceIn(1, 6),
        requestTimeoutSeconds = this[Keys.REQUEST_TIMEOUT_SECONDS] ?: 60,
        privacyModeEnabled = this[Keys.PRIVACY_MODE] ?: false,
        tokenMode = this[Keys.tokenMode] ?: "Balanced",
        tokenBudget = this[Keys.tokenBudget] ?: 8192,
        tokenReserve = this[Keys.tokenReserve] ?: 1024,
        tokenRecent = this[Keys.tokenRecent] ?: 12,
        tokenSummary = this[Keys.tokenSummary] ?: true,
        tokenThreshold = this[Keys.tokenThreshold] ?: 75,
        tokenAdaptive = this[Keys.tokenAdaptive] ?: true,
        tokenVisible = this[Keys.tokenVisible] ?: true,
        blockScreenshots = this[Keys.BLOCK_SCREENSHOTS] ?: false,
        biometricLockEnabled = this[Keys.BIOMETRIC_LOCK] ?: false,
        onboardingCompleted = this[Keys.ONBOARDING_COMPLETED] ?: false,
        providersInitialized = this[Keys.PROVIDERS_INITIALIZED] ?: false,
        playgroundWebSearchEnabled = this[Keys.PLAYGROUND_WEB_SEARCH_ENABLED] ?: false,
        playgroundSearchProviderId = this[Keys.PLAYGROUND_SEARCH_PROVIDER_ID]
            ?.takeUnless { it == "none" } ?: "auto",
        parallelSearchEnabled = this[Keys.PARALLEL_SEARCH_ENABLED] ?: true,
        keenableSearchEnabled = this[Keys.KEENABLE_SEARCH_ENABLED] ?: true,
        deletedDefaultProviderIds = this[Keys.DELETED_DEFAULT_PROVIDER_IDS] ?: emptySet(),
        isOfflineMode = this[Keys.IS_OFFLINE_MODE] ?: false,
        selectedOfflineModelId = this[Keys.SELECTED_OFFLINE_MODEL_ID]
    )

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
            val current = prefs.toAppSettings()
            val updated = transform(current)
            prefs[Keys.THEME_MODE] = updated.themeMode.name
            prefs[Keys.GLASS_INTENSITY] = updated.glassIntensity.name
            prefs[Keys.ANIMATIONS_ENABLED] = updated.animationsEnabled
            prefs[Keys.HAPTICS_ENABLED] = updated.hapticFeedbackEnabled
            prefs[Keys.FREE_ONLY] = updated.freeOnlyEnabled
            prefs[Keys.DEFAULT_ROUTING_MODE] = updated.defaultRoutingMode.name
            prefs[Keys.TEMPERATURE] = updated.temperature
            prefs[Keys.TOP_P] = updated.topP
            prefs[Keys.MAX_OUTPUT_TOKENS] = updated.maxOutputTokens
            prefs[Keys.DEFAULT_SYSTEM_PROMPT] = updated.defaultSystemPrompt
            prefs[Keys.STREAMING_ENABLED] = updated.streamingEnabled
            prefs[Keys.AUTO_SWITCH_TIMEOUT_PRESET] = updated.autoSwitchTimeoutPreset.name
            prefs[Keys.CUSTOM_AUTO_SWITCH_TIMEOUT_MS] = updated.customAutoSwitchTimeoutMs.coerceIn(1_000L, 60_000L)
            prefs[Keys.MAX_AUTO_FALLBACK_ATTEMPTS] = updated.maxAutoFallbackAttempts.coerceIn(1, 6)
            prefs[Keys.REQUEST_TIMEOUT_SECONDS] = updated.requestTimeoutSeconds
            prefs[Keys.PRIVACY_MODE] = updated.privacyModeEnabled
            prefs[Keys.tokenMode] = updated.tokenMode
            prefs[Keys.tokenBudget] = updated.tokenBudget
            prefs[Keys.tokenReserve] = updated.tokenReserve
            prefs[Keys.tokenRecent] = updated.tokenRecent
            prefs[Keys.tokenSummary] = updated.tokenSummary
            prefs[Keys.tokenThreshold] = updated.tokenThreshold
            prefs[Keys.tokenAdaptive] = updated.tokenAdaptive
            prefs[Keys.tokenVisible] = updated.tokenVisible
            prefs[Keys.BLOCK_SCREENSHOTS] = updated.blockScreenshots
            prefs[Keys.BIOMETRIC_LOCK] = updated.biometricLockEnabled
            prefs[Keys.ONBOARDING_COMPLETED] = updated.onboardingCompleted
            prefs[Keys.PROVIDERS_INITIALIZED] = updated.providersInitialized
            prefs[Keys.PLAYGROUND_WEB_SEARCH_ENABLED] = updated.playgroundWebSearchEnabled
            prefs[Keys.PLAYGROUND_SEARCH_PROVIDER_ID] = updated.playgroundSearchProviderId
            prefs[Keys.PARALLEL_SEARCH_ENABLED] = updated.parallelSearchEnabled
            prefs[Keys.KEENABLE_SEARCH_ENABLED] = updated.keenableSearchEnabled
            prefs[Keys.DELETED_DEFAULT_PROVIDER_IDS] = updated.deletedDefaultProviderIds
            prefs[Keys.IS_OFFLINE_MODE] = updated.isOfflineMode
            updated.selectedOfflineModelId?.let { prefs[Keys.SELECTED_OFFLINE_MODEL_ID] = it }
                ?: prefs.remove(Keys.SELECTED_OFFLINE_MODEL_ID)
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
