package com.modelflow.feature.analytics

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.displayCutoutPadding
import androidx.compose.foundation.layout.statusBarsPadding
import com.modelflow.core.designsystem.topSafeAreaPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.modelflow.core.analytics.AnalyticsRepository
import com.modelflow.core.analytics.AnalyticsSummary
import com.modelflow.core.analytics.CostCalculator
import com.modelflow.core.database.RequestLogEntity
import com.modelflow.core.designsystem.components.LiquidGlassBackground
import com.modelflow.core.designsystem.components.LiquidGlassCard
import com.modelflow.core.designsystem.components.LiquidGlassChip
import com.modelflow.core.designsystem.theme.LocalLiquidGlassPalette
import com.modelflow.core.designsystem.theme.ModelFlowColors
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.stateIn
import javax.inject.Inject

enum class TimeFilter(val label: String, val days: Int) {
    TODAY("Today", 1),
    WEEK("7 Days", 7),
    MONTH("30 Days", 30)
}

data class AnalyticsUiState(
    val filter: TimeFilter = TimeFilter.WEEK,
    val summary: AnalyticsSummary = AnalyticsSummary(),
    val recentLogs: List<RequestLogEntity> = emptyList()
)

@HiltViewModel
class AnalyticsViewModel @Inject constructor(
    private val analyticsRepository: AnalyticsRepository,
    val costCalculator: CostCalculator
) : ViewModel() {

    private val selectedFilter = MutableStateFlow(TimeFilter.WEEK)

    val uiState: StateFlow<AnalyticsUiState> = combine(
        selectedFilter,
        selectedFilter.flatMapLatest { filter ->
            val since = System.currentTimeMillis() - filter.days * 86_400_000L
            analyticsRepository.observeSummarySince(since)
        },
        analyticsRepository.observeRecentLogs(50)
    ) { filter, summary, logs ->
        AnalyticsUiState(filter, summary, logs)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), AnalyticsUiState())

    fun setFilter(filter: TimeFilter) {
        selectedFilter.value = filter
    }
}

@Composable
fun AnalyticsScreen(
    viewModel: AnalyticsViewModel = hiltViewModel()
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val palette = LocalLiquidGlassPalette.current
    var showLogs by remember { mutableStateOf(false) }

    LiquidGlassBackground {
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .topSafeAreaPadding(),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 110.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            item {
                Text("Analytics", style = MaterialTheme.typography.headlineMedium, color = palette.primaryText)
                Spacer(modifier = Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TimeFilter.entries.forEach { filter ->
                        LiquidGlassChip(
                            selected = state.filter == filter,
                            onClick = { viewModel.setFilter(filter) }
                        ) {
                            Text(filter.label)
                        }
                    }
                    LiquidGlassChip(
                        selected = showLogs,
                        onClick = { showLogs = !showLogs }
                    ) {
                        Text(if (showLogs) "Overview" else "Logs")
                    }
                }
            }

            if (state.summary.totalRequests == 0) {
                item {
                    LiquidGlassCard(elevated = true) {
                        Text("No usage data yet", style = MaterialTheme.typography.titleMedium, color = palette.primaryText)
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            "Send a message in Chat or Playground to see real token usage, latency, and cost analytics.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = palette.secondaryText
                        )
                    }
                }
            } else if (!showLogs) {
                item {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        LiquidGlassCard(modifier = Modifier.weight(1f)) {
                            Text("Total Tokens", style = MaterialTheme.typography.labelLarge, color = palette.secondaryText)
                            Text("${state.summary.totalTokens}", style = MaterialTheme.typography.headlineMedium, color = palette.primaryText)
                            Text("${state.summary.totalInputTokens} in / ${state.summary.totalOutputTokens} out", style = MaterialTheme.typography.labelSmall, color = palette.secondaryText)
                        }
                        LiquidGlassCard(modifier = Modifier.weight(1f)) {
                            Text("Est. Cost", style = MaterialTheme.typography.labelLarge, color = palette.secondaryText)
                            Text(
                                viewModel.costCalculator.formatCost(state.summary.estimatedTotalCostUsd, false, 84.5),
                                style = MaterialTheme.typography.headlineMedium,
                                color = palette.primaryText
                            )
                            Text("${state.summary.successfulRequests}/${state.summary.totalRequests} ok", style = MaterialTheme.typography.labelSmall, color = ModelFlowColors.Success)
                        }
                    }
                }

                item {
                    LiquidGlassCard {
                        Text("Performance", style = MaterialTheme.typography.titleMedium, color = palette.primaryText)
                        Spacer(modifier = Modifier.height(6.dp))
                        Text("Avg Latency: ${state.summary.avgResponseTimeMs ?: "-"} ms", color = palette.secondaryText)
                        Text("Avg TTFT: ${state.summary.avgTtftMs ?: "-"} ms", color = palette.secondaryText)
                        Text("Most Used Model: ${state.summary.mostUsedModel ?: "-"}", color = palette.secondaryText)
                        Text("Fastest Model: ${state.summary.fastestModel ?: "-"}", color = palette.secondaryText)
                    }
                }

                if (state.summary.tokensByProvider.isNotEmpty()) {
                    item {
                        LiquidGlassCard {
                            Text("Provider Token Distribution", style = MaterialTheme.typography.titleMedium, color = palette.primaryText)
                            Spacer(modifier = Modifier.height(10.dp))
                            val maxTokens = state.summary.tokensByProvider.values.maxOrNull()?.coerceAtLeast(1L) ?: 1L
                            state.summary.tokensByProvider.forEach { (provider, tokens) ->
                                val fraction = (tokens.toFloat() / maxTokens.toFloat()).coerceIn(0.05f, 1f)
                                Column(modifier = Modifier.padding(vertical = 4.dp)) {
                                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                        Text(provider.uppercase(), style = MaterialTheme.typography.labelLarge, color = palette.primaryText)
                                        Text("$tokens tok", style = MaterialTheme.typography.labelSmall, color = palette.secondaryText)
                                    }
                                    Spacer(modifier = Modifier.height(4.dp))
                                    Box(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .height(8.dp)
                                            .clip(CircleShape)
                                            .background(palette.glassBorder)
                                    ) {
                                        Box(
                                            modifier = Modifier
                                                .fillMaxWidth(fraction)
                                                .fillMaxHeight()
                                                .clip(CircleShape)
                                                .background(palette.accent)
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            } else {
                items(state.recentLogs, key = { it.requestId }) { log ->
                    LiquidGlassCard {
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text(log.modelId, fontWeight = FontWeight.SemiBold, color = palette.primaryText)
                            Text(
                                log.status,
                                style = MaterialTheme.typography.labelSmall,
                                color = if (log.status == "SUCCESS") ModelFlowColors.Success else ModelFlowColors.Error
                            )
                        }
                        Text(
                            "${log.providerId.uppercase()} • ${log.totalTokens ?: 0} tok • ${log.totalDurationMs ?: 0} ms",
                            style = MaterialTheme.typography.labelSmall,
                            color = palette.secondaryText
                        )
                    }
                }
            }
        }
    }
}
