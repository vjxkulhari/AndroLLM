package com.modelflow.feature.models

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material.icons.rounded.StarBorder
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.modelflow.core.database.ModelDao
import com.modelflow.core.database.ModelHealth
import com.modelflow.core.database.onlineReady
import com.modelflow.core.model.ModelInfo
import com.modelflow.core.security.SettingsDataStore
import kotlinx.coroutines.flow.combine
import com.modelflow.core.designsystem.components.LiquidGlassBackground
import com.modelflow.core.designsystem.components.LiquidGlassCard
import com.modelflow.core.designsystem.theme.LocalLiquidGlassPalette
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltViewModel
class ModelsViewModel @Inject constructor(
    private val modelDao: ModelDao, health: ModelHealth, settings: SettingsDataStore
) : ViewModel() {
    val models: StateFlow<List<ModelInfo>> = combine(health.catalog, settings.settingsFlow) { models, prefs ->
        models.onlineReady(prefs.freeOnly)
    }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    fun toggleFavorite(model: ModelInfo) {
        viewModelScope.launch {
            modelDao.setFavorite(model.id, model.providerId, !model.isFavorite)
        }
    }

    fun toggleEnabled(model: ModelInfo) {
        viewModelScope.launch {
            modelDao.setEnabledByUser(model.id, model.providerId, !model.isEnabled)
        }
    }
}

@Composable
fun ModelsScreen(
    viewModel: ModelsViewModel = hiltViewModel()
) {
    val models by viewModel.models.collectAsStateWithLifecycle()
    val palette = LocalLiquidGlassPalette.current
    var query by remember { mutableStateOf("") }

    val filtered = remember(models, query) {
        if (query.isBlank()) models
        else models.filter {
            it.displayName.contains(query, ignoreCase = true) ||
                it.providerId.contains(query, ignoreCase = true)
        }
    }

    LiquidGlassBackground {
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding(),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 110.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            item {
                Text("ONLINE · Ready models", style = MaterialTheme.typography.headlineMedium, color = palette.primaryText)
                Spacer(modifier = Modifier.height(8.dp))
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    placeholder = { Text("Search models or providers...") },
                    leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            }

            if (filtered.isEmpty()) {
                item {
                    LiquidGlassCard {
                        Text(
                            text = "No ready models yet. Try Auto in chat or refresh Providers.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = palette.secondaryText
                        )
                    }
                }
            }

            items(filtered, key = { "${it.providerId}_${it.id}_${it.operation}" }) { model ->
                LiquidGlassCard {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(model.availabilityLabel(), style = MaterialTheme.typography.labelSmall, color = palette.accent)
                            Text(model.displayName + " · " + model.operation.name.lowercase().replace('_', ' '), fontWeight = FontWeight.SemiBold, color = palette.primaryText)
                            Text(
                                text = "${model.providerId.uppercase()} • Context: ${model.contextWindow ?: "Unknown"}",
                                style = MaterialTheme.typography.labelSmall,
                                color = palette.secondaryText
                            )
                        }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            IconButton(onClick = { viewModel.toggleFavorite(model) }) {
                                Icon(
                                    imageVector = if (model.isFavorite) Icons.Rounded.Star else Icons.Rounded.StarBorder,
                                    contentDescription = "Favorite",
                                    tint = if (model.isFavorite) palette.accent else palette.secondaryText
                                )
                            }
                            Switch(
                                checked = model.isEnabled,
                                onCheckedChange = { viewModel.toggleEnabled(model) }
                            )
                        }
                    }
                }
            }
        }
    }
}
