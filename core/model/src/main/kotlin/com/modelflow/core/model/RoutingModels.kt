package com.modelflow.core.model

enum class RoutingMode(val displayName: String, val description: String) {
    MANUAL("Manual", "Use your explicitly selected provider and model"),
    FASTEST("Fastest", "Select the eligible model with lowest predicted latency"),
    SMART("Smart", "Analyze prompt task category and match the best model"),
    FREE_ONLY("Free Only", "Select only verified zero-cost models; never fall back to paid"),
    ECONOMICAL("Economical", "Select the eligible model with lowest estimated cost"),
    RELIABLE("Reliable", "Prioritize models with the highest historical success rate"),
    BALANCED("Balanced", "Balance quality, speed, cost, and reliability")
}

enum class TaskCategory(val displayName: String) {
    GENERAL("General Conversation"),
    CODING("Coding"),
    MATHEMATICS("Mathematics"),
    REASONING("Logical Reasoning"),
    CREATIVE_WRITING("Creative Writing"),
    SUMMARIZATION("Summarization"),
    TRANSLATION("Translation"),
    IMAGE_UNDERSTANDING("Image Understanding"),
    LONG_CONTEXT("Long-Context Processing"),
    DOCUMENT_ANALYSIS("Document Analysis")
}

data class RoutingWeights(
    val speedWeight: Float = 0.25f,
    val costWeight: Float = 0.25f,
    val capabilityWeight: Float = 0.35f,
    val reliabilityWeight: Float = 0.15f
)

data class RoutingDecision(
    val selectedModel: ModelInfo,
    val selectedProvider: ProviderInfo,
    val mode: RoutingMode,
    val taskCategory: TaskCategory,
    val reason: String,
    val isUncertainEstimate: Boolean = false,
    val fallbackCandidates: List<Pair<ModelInfo, ProviderInfo>> = emptyList()
)
