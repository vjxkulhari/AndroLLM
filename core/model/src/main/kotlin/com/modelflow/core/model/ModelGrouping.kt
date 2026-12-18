package com.modelflow.core.model

data class GroupedChatModel(
    val canonicalKey: String,
    val representative: ModelInfo,
    val variants: List<ModelInfo>
) {
    val providerCount: Int get() = variants.map { it.providerId }.distinct().size
}

object ModelGrouping {

    private val NON_CHAT_MARKERS = listOf(
        "whisper", "tts", "guard", "embed", "allam",
        "orpheus", "canopylabs", "playai", "moderation"
    )

    fun isChatEligible(model: ModelInfo): Boolean {
        val lower = model.id.lowercase()
        return model.operation in setOf(ModelCapability.CHAT, ModelCapability.VISION) && NON_CHAT_MARKERS.none { lower.contains(it) }
    }

    fun canonicalKey(model: ModelInfo): String {
        var s = model.id.trim().lowercase()
        if ('/' in s) s = s.substringAfterLast('/')
        s = s.substringBefore(':').substringBefore('@')
        s = s.replace(Regex("-(free|online|preview|latest)$"), "")
        val normalized = s.replace(Regex("[^a-z0-9]"), "")
        return normalized.ifBlank {
            model.displayName.lowercase().replace(Regex("[^a-z0-9]"), "")
        }
    }

    fun groupUniqueModels(models: List<ModelInfo>): List<GroupedChatModel> {
        return models
            .filter { it.readiness.canTry && it.isEnabled && it.isAvailable && isChatEligible(it) }
            .groupBy { canonicalKey(it) }
            .entries
            .map { (key, group) ->
                val sortedVariants = group.sortedWith(
                    compareByDescending<ModelInfo> { it.isFavorite }
                        .thenByDescending { it.isDefault }
                        .thenBy { it.averageLatencyMs ?: Long.MAX_VALUE }
                        .thenBy { it.displayName.length }
                )
                GroupedChatModel(
                    canonicalKey = key,
                    representative = sortedVariants.first(),
                    variants = sortedVariants
                )
            }
            .sortedWith(
                compareByDescending<GroupedChatModel> { it.representative.isFavorite }
                    .thenBy { it.representative.displayName.lowercase() }
            )
    }

    fun sameModelCandidates(
        selected: ModelInfo,
        allModels: List<ModelInfo>,
        providersById: Map<String, ProviderInfo>,
        isInCooldown: (String) -> Boolean
    ): List<Pair<ModelInfo, ProviderInfo>> {
        val targetKey = canonicalKey(selected)
        val matching = allModels.filter { model ->
            model.isEnabled &&
                model.isAvailable && model.readiness.canTry && model.operation == selected.operation &&
                !isInCooldown(model.scope.ifBlank { model.providerId }) &&
                (!model.isExcludedFromAuto || (selected.providerId == model.providerId && selected.id == model.id)) &&
                canonicalKey(model) == targetKey &&
                providersById[model.providerId]?.isEnabled == true
        }
        val orderedModels = matching.sortedWith(
            compareByDescending<ModelInfo> {
                it.id == selected.id && it.providerId == selected.providerId
            }
                .thenByDescending { it.readiness == Readiness.READY }
                .thenBy { it.averageLatencyMs ?: Long.MAX_VALUE }
        )
        return orderedModels.mapNotNull { model ->
            providersById[model.providerId]?.let { provider -> model to provider }
        }
    }
}
