package com.modelflow.core.model

enum class SearchProviderType(
    val id: String,
    val displayName: String,
    val shortName: String,
    val endpointUrl: String,
    val description: String,
    val requiresApiKey: Boolean = false
) {
    PARALLEL(
        id = "parallel",
        displayName = "Parallel (Free)",
        shortName = "Parallel",
        endpointUrl = "https://search.parallel.ai/mcp",
        description = "Keyless MCP web search with rich excerpts"
    ),
    KEENABLE(
        id = "keenable",
        displayName = "Keenable (Free)",
        shortName = "Keenable",
        endpointUrl = "https://api.keenable.ai/v1/search/public",
        description = "Keyless public web search API (1,000 req/hr)"
    );

    companion object {
        fun fromId(id: String?): SearchProviderType? =
            entries.find { it.id == id }
    }
}

data class WebSearchResult(
    val title: String,
    val url: String,
    val snippet: String,
    val publishedAt: String? = null
)

data class WebSearchResponse(
    val provider: SearchProviderType,
    val query: String,
    val results: List<WebSearchResult>,
    val durationMs: Long
)
