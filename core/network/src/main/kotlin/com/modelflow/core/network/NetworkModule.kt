package com.modelflow.core.network

import com.modelflow.core.model.ProviderType
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import kotlinx.serialization.json.Json
import okhttp3.ConnectionPool
import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class ProviderAdapterRegistry @Inject constructor(
    private val openAiAdapter: OpenAiCompatibleAdapter,
    private val geminiAdapter: GeminiProviderAdapter,
    private val anthropicAdapter: AnthropicProviderAdapter,
    private val aiHordeAdapter: AiHordeProviderAdapter,
    private val decisionAdapter: DecisionProviderAdapter
) {
    fun adapterFor(providerType: ProviderType): AiProviderAdapter {
        return when {
            geminiAdapter.supports(providerType) -> geminiAdapter
            anthropicAdapter.supports(providerType) -> anthropicAdapter
            aiHordeAdapter.supports(providerType) -> aiHordeAdapter
            decisionAdapter.supports(providerType) -> decisionAdapter
            else -> openAiAdapter
        }
    }
}

@Module
@InstallIn(SingletonComponent::class)
object NetworkModule {

    @Provides
    @Singleton
    fun provideJson(): Json = Json {
        ignoreUnknownKeys = true
        isLenient = true
    }

    @Provides
    @Singleton
    fun provideOkHttpClient(): OkHttpClient {
        return OkHttpClient.Builder()
            .followRedirects(false).followSslRedirects(false)
            .connectionPool(ConnectionPool(5, 5, TimeUnit.MINUTES))
            .retryOnConnectionFailure(true)
            .connectTimeout(20, TimeUnit.SECONDS)
            .readTimeout(60, TimeUnit.SECONDS)
            .writeTimeout(30, TimeUnit.SECONDS)
            .build()
    }
}
