package com.modelflow.feature.home

import android.Manifest
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognitionService
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.EditNote
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.Menu
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.RadioButtonChecked
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Send
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.rememberDrawerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.modelflow.core.designsystem.components.LiquidGlassBackground
import com.modelflow.core.designsystem.components.LiquidGlassCard
import com.modelflow.core.designsystem.components.LiquidGlassChip
import com.modelflow.core.designsystem.components.LiquidGlassPillButton
import com.modelflow.core.designsystem.theme.LocalLiquidGlassPalette
import com.modelflow.core.designsystem.theme.ModelFlowColors
import com.modelflow.core.model.GroupedChatModel
import com.modelflow.core.model.MessageRole
import com.modelflow.core.model.SearchProviderType
import com.modelflow.core.ui.MarkdownText
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(
    onStartChat: () -> Unit = {},
    onOpenProviders: () -> Unit = {},
    onOpenModels: () -> Unit = {},
    onOpenPlayground: () -> Unit = {},
    onOpenConversation: (String) -> Unit = {},
    viewModel: HomeViewModel = hiltViewModel()
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val palette = LocalLiquidGlassPalette.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val drawerState = rememberDrawerState(initialValue = DrawerValue.Closed)
    val listState = rememberLazyListState()

    var inputText by remember { mutableStateOf("") }
    var attachedUri by remember { mutableStateOf<Uri?>(null) }
    var showSettingsPanel by remember { mutableStateOf(false) }
    var isRecordingVoice by remember { mutableStateOf(false) }
    var baseTextBeforeVoice by remember { mutableStateOf("") }

    val mediaPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.GetContent()
    ) { uri -> if (uri != null) attachedUri = uri }

    val speechRecognizer = remember(context) {
        val services = context.packageManager.queryIntentServices(
            Intent(RecognitionService.SERVICE_INTERFACE),
            0
        )
        val googleTts = services.firstOrNull { it.serviceInfo.packageName == "com.google.android.tts" }
        when {
            googleTts != null -> SpeechRecognizer.createSpeechRecognizer(
                context,
                ComponentName(googleTts.serviceInfo.packageName, googleTts.serviceInfo.name)
            )
            SpeechRecognizer.isRecognitionAvailable(context) -> SpeechRecognizer.createSpeechRecognizer(context)
            else -> null
        }
    }

    DisposableEffect(speechRecognizer) {
        onDispose { speechRecognizer?.destroy() }
    }

    fun startInlineVoice() {
        val recognizer = speechRecognizer ?: return
        baseTextBeforeVoice = inputText
        recognizer.setRecognitionListener(object : RecognitionListener {
            override fun onReadyForSpeech(params: Bundle?) { isRecordingVoice = true }
            override fun onBeginningOfSpeech() {}
            override fun onRmsChanged(rmsdB: Float) {}
            override fun onBufferReceived(buffer: ByteArray?) {}
            override fun onEndOfSpeech() { isRecordingVoice = false }
            override fun onError(error: Int) { isRecordingVoice = false }
            override fun onResults(results: Bundle?) {
                val text = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()
                if (!text.isNullOrBlank()) {
                    inputText = if (baseTextBeforeVoice.isBlank()) text else "$baseTextBeforeVoice $text"
                }
                isRecordingVoice = false
            }
            override fun onPartialResults(partialResults: Bundle?) {
                val partial = partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()
                if (!partial.isNullOrBlank()) {
                    inputText = if (baseTextBeforeVoice.isBlank()) partial else "$baseTextBeforeVoice $partial"
                }
            }
            override fun onEvent(eventType: Int, params: Bundle?) {}
        })
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, context.packageName)
        }
        isRecordingVoice = true
        recognizer.startListening(intent)
    }

    val audioPermLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted -> if (granted) startInlineVoice() }

    LaunchedEffect(state.messages.size, state.streamingContent) {
        if (state.messages.isNotEmpty() || state.streamingContent.isNotEmpty()) {
            listState.animateScrollToItem(
                (state.messages.size + (if (state.isStreaming) 1 else 0) - 1).coerceAtLeast(0)
            )
        }
    }

    ModalNavigationDrawer(
        drawerState = drawerState,
        drawerContent = {
            ModalDrawerSheet(drawerContainerColor = palette.secondaryBackground) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .statusBarsPadding()
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    LiquidGlassPillButton(
                        onClick = {
                            viewModel.startNewChat()
                            scope.launch { drawerState.close() }
                        },
                        isPrimary = false,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Spacer(modifier = Modifier.weight(1f))
                        Icon(Icons.Rounded.EditNote, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.size(6.dp))
                        Text("New chat", fontWeight = FontWeight.Medium)
                        Spacer(modifier = Modifier.weight(1f))
                    }

                    if (state.conversations.isEmpty()) {
                        Text(
                            text = "No saved conversations yet.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = palette.secondaryText
                        )
                    } else {
                        LazyColumn(
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.weight(1f)
                        ) {
                            items(state.conversations, key = { it.id }) { conv ->
                                LiquidGlassCard(
                                    onClick = {
                                        viewModel.selectConversation(conv.id)
                                        scope.launch { drawerState.close() }
                                    }
                                ) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.SpaceBetween
                                    ) {
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(
                                                conv.title,
                                                fontWeight = FontWeight.SemiBold,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                                color = palette.primaryText
                                            )
                                            Text(
                                                conv.lastMessagePreview,
                                                style = MaterialTheme.typography.bodySmall,
                                                color = palette.secondaryText,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                        IconButton(onClick = { viewModel.deleteConversation(conv.id) }) {
                                            Icon(
                                                imageVector = Icons.Rounded.Delete,
                                                contentDescription = "Delete conversation",
                                                tint = ModelFlowColors.Error,
                                                modifier = Modifier.size(18.dp)
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    ) {
        LiquidGlassBackground {
            val isImeVisible = WindowInsets.ime.getBottom(LocalDensity.current) > 0
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .statusBarsPadding()
                    .windowInsetsPadding(WindowInsets.ime.union(WindowInsets.navigationBars))
                    .padding(bottom = if (isImeVisible) 6.dp else 96.dp)
            ) {
                // Playground Top Bar
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    IconButton(onClick = { scope.launch { drawerState.open() } }) {
                        Icon(Icons.Rounded.Menu, contentDescription = "Conversations", tint = palette.primaryText)
                    }
                    Text(
                        text = state.config.selectedModel?.displayName ?: "Auto (fallback chain)",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = palette.primaryText,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                        textAlign = TextAlign.Center
                    )
                    IconButton(onClick = { showSettingsPanel = true }) {
                        Icon(Icons.Rounded.Tune, contentDescription = "Playground Settings", tint = palette.primaryText)
                    }
                }

                state.errorBanner?.let { error ->
                    LiquidGlassCard(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 4.dp),
                        contentPadding = PaddingValues(12.dp)
                    ) {
                        Text(error, style = MaterialTheme.typography.bodyMedium, color = ModelFlowColors.Error)
                    }
                }

                // Center Playground Messages
                LazyColumn(
                    state = listState,
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth(),
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    if (state.messages.isEmpty() && !state.isStreaming) {
                        item {
                            Box(
                                modifier = Modifier
                                    .fillParentMaxSize()
                                    .padding(24.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                    Text(
                                        text = "Send a message to get started.",
                                        style = MaterialTheme.typography.titleMedium,
                                        fontWeight = FontWeight.SemiBold,
                                        color = palette.primaryText,
                                        textAlign = TextAlign.Center
                                    )
                                    Spacer(modifier = Modifier.height(6.dp))
                                    Text(
                                        text = "Using ${state.config.selectedModel?.displayName ?: "Auto (fallback chain)"}. Switch models in Settings.",
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = palette.secondaryText,
                                        textAlign = TextAlign.Center
                                    )
                                }
                            }
                        }
                    }

                    items(state.messages, key = { it.id }) { msg ->
                        val isUser = msg.role == MessageRole.USER
                        Column(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalAlignment = if (isUser) Alignment.End else Alignment.Start
                        ) {
                            LiquidGlassCard(
                                elevated = !isUser,
                                shape = RoundedCornerShape(20.dp),
                                modifier = Modifier.fillMaxWidth(if (isUser) 0.85f else 0.96f)
                            ) {
                                if (isUser) {
                                    Text(msg.content, style = MaterialTheme.typography.bodyLarge, color = palette.primaryText)
                                } else {
                                    MarkdownText(markdown = msg.content)
                                }
                            }
                        }
                    }

                    if (state.isStreaming) {
                        item(key = "streaming") {
                            LiquidGlassCard(elevated = true) {
                                MarkdownText(markdown = state.streamingContent.ifEmpty { "Thinking..." })
                            }
                        }
                    }
                }

                // Bottom Composer
                LiquidGlassCard(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 6.dp),
                    shape = RoundedCornerShape(26.dp),
                    elevated = true,
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp)
                ) {
                    Column(modifier = Modifier.fillMaxWidth()) {
                        attachedUri?.let { uri ->
                            Row(
                                modifier = Modifier
                                    .padding(horizontal = 4.dp, vertical = 4.dp)
                                    .clip(CircleShape)
                                    .background(palette.accent.copy(alpha = 0.14f))
                                    .padding(horizontal = 10.dp, vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = uri.lastPathSegment ?: "Attached media",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = palette.accent,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Spacer(modifier = Modifier.size(6.dp))
                                Icon(
                                    imageVector = Icons.Rounded.Close,
                                    contentDescription = "Remove",
                                    tint = palette.accent,
                                    modifier = Modifier
                                        .size(14.dp)
                                        .clickable { attachedUri = null }
                                )
                            }
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            IconButton(
                                onClick = { mediaPickerLauncher.launch("image/*") },
                                modifier = Modifier.size(36.dp)
                            ) {
                                Icon(Icons.Rounded.Add, contentDescription = "Attach", tint = palette.primaryText)
                            }
                            OutlinedTextField(
                                value = inputText,
                                onValueChange = { inputText = it },
                                placeholder = { Text("Type a message...", color = palette.secondaryText) },
                                modifier = Modifier.weight(1f),
                                maxLines = 4,
                                colors = OutlinedTextFieldDefaults.colors(
                                    focusedBorderColor = Color.Transparent,
                                    unfocusedBorderColor = Color.Transparent
                                )
                            )
                            IconButton(
                                onClick = {
                                    if (isRecordingVoice) {
                                        speechRecognizer?.stopListening()
                                        isRecordingVoice = false
                                    } else {
                                        val hasPerm = ContextCompat.checkSelfPermission(
                                            context,
                                            Manifest.permission.RECORD_AUDIO
                                        ) == PackageManager.PERMISSION_GRANTED
                                        if (hasPerm) startInlineVoice()
                                        else audioPermLauncher.launch(Manifest.permission.RECORD_AUDIO)
                                    }
                                },
                                modifier = Modifier
                                    .size(36.dp)
                                    .clip(CircleShape)
                                    .background(if (isRecordingVoice) ModelFlowColors.Error.copy(alpha = 0.18f) else Color.Transparent)
                            ) {
                                Icon(
                                    imageVector = if (isRecordingVoice) Icons.Rounded.RadioButtonChecked else Icons.Rounded.Mic,
                                    contentDescription = "Voice input",
                                    tint = if (isRecordingVoice) ModelFlowColors.Error else palette.secondaryText
                                )
                            }
                            Spacer(modifier = Modifier.size(4.dp))
                            if (state.isStreaming) {
                                IconButton(
                                    onClick = { viewModel.stopGeneration() },
                                    modifier = Modifier
                                        .size(38.dp)
                                        .clip(CircleShape)
                                        .background(ModelFlowColors.Error.copy(alpha = 0.15f))
                                ) {
                                    Icon(Icons.Rounded.Stop, contentDescription = "Stop", tint = ModelFlowColors.Error)
                                }
                            } else if (inputText.isNotBlank()) {
                                IconButton(
                                    onClick = {
                                        val text = inputText
                                        inputText = ""
                                        attachedUri = null
                                        viewModel.sendMessage(text)
                                    },
                                    modifier = Modifier
                                        .size(38.dp)
                                        .clip(CircleShape)
                                        .background(palette.accent)
                                ) {
                                    Icon(Icons.Rounded.Send, contentDescription = "Send", tint = Color.White, modifier = Modifier.size(18.dp))
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (showSettingsPanel) {
        ModalBottomSheet(
            onDismissRequest = { showSettingsPanel = false },
            containerColor = palette.secondaryBackground
        ) {
            PlaygroundSettingsPanel(
                config = state.config,
                groupedModels = state.groupedModels,
                onUpdateConfig = viewModel::updateConfig
            )
        }
    }
}

@Composable
private fun PlaygroundSettingsPanel(
    config: PlaygroundConfig,
    groupedModels: List<GroupedChatModel>,
    onUpdateConfig: ((PlaygroundConfig) -> PlaygroundConfig) -> Unit
) {
    val palette = LocalLiquidGlassPalette.current
    var showModelMenu by remember { mutableStateOf(false) }
    var modelSearchQuery by remember { mutableStateOf("") }
    var showModelSuggestions by remember { mutableStateOf(false) }
    var showDictationMenu by remember { mutableStateOf(false) }
    var dictationSearchQuery by remember { mutableStateOf("") }
    var showDictationSuggestions by remember { mutableStateOf(false) }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Text("Settings", style = MaterialTheme.typography.titleLarge, color = palette.primaryText)

        // Model selector
        Text("Model", style = MaterialTheme.typography.labelLarge, color = palette.primaryText)
        Box {
            LiquidGlassPillButton(
                onClick = { showModelMenu = true },
                isPrimary = false,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    text = config.selectedModel?.displayName ?: "Auto (fallback chain)",
                    modifier = Modifier.weight(1f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Icon(Icons.Rounded.ExpandMore, contentDescription = null)
            }
            DropdownMenu(
                expanded = showModelMenu,
                onDismissRequest = {
                    showModelMenu = false
                    modelSearchQuery = ""
                    showModelSuggestions = false
                }
            ) {
                OutlinedTextField(
                    value = modelSearchQuery,
                    onValueChange = {
                        modelSearchQuery = it
                        showModelSuggestions = true
                    },
                    placeholder = { Text("Search model...") },
                    leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null, modifier = Modifier.size(18.dp)) },
                    shape = RoundedCornerShape(16.dp),
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 8.dp, vertical = 4.dp)
                        .onFocusChanged { if (it.isFocused) showModelSuggestions = true }
                )
                DropdownMenuItem(
                    text = { Text("Auto (fallback chain)") },
                    onClick = {
                        onUpdateConfig { it.copy(selectedModel = null) }
                        showModelMenu = false
                        modelSearchQuery = ""
                        showModelSuggestions = false
                    }
                )
                if (showModelSuggestions || modelSearchQuery.isNotBlank()) {
                    val q = modelSearchQuery.trim().lowercase()
                    val filteredGroups = groupedModels.filter {
                        q.isEmpty() ||
                            it.representative.displayName.lowercase().contains(q) ||
                            it.representative.id.lowercase().contains(q)
                    }
                    filteredGroups.forEach { group ->
                        val label = if (group.providerCount > 1) {
                            "${group.representative.displayName} (${group.providerCount} providers)"
                        } else {
                            group.representative.displayName
                        }
                        DropdownMenuItem(
                            text = { Text(label) },
                            onClick = {
                                onUpdateConfig { it.copy(selectedModel = group.representative) }
                                showModelMenu = false
                                modelSearchQuery = ""
                                showModelSuggestions = false
                            }
                        )
                    }
                    if (filteredGroups.isEmpty() && q.isNotEmpty()) {
                        DropdownMenuItem(
                            text = { Text("No models match \"$modelSearchQuery\"") },
                            onClick = {}
                        )
                    }
                }
            }
        }

        // Dictation model selector
        Text("Dictation model", style = MaterialTheme.typography.labelLarge, color = palette.primaryText)
        Box {
            LiquidGlassPillButton(
                onClick = { showDictationMenu = true },
                isPrimary = false,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    text = config.dictationModel?.displayName ?: "Auto (fallback chain)",
                    modifier = Modifier.weight(1f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Icon(Icons.Rounded.ExpandMore, contentDescription = null)
            }
            DropdownMenu(
                expanded = showDictationMenu,
                onDismissRequest = {
                    showDictationMenu = false
                    dictationSearchQuery = ""
                    showDictationSuggestions = false
                }
            ) {
                OutlinedTextField(
                    value = dictationSearchQuery,
                    onValueChange = {
                        dictationSearchQuery = it
                        showDictationSuggestions = true
                    },
                    placeholder = { Text("Search model...") },
                    leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null, modifier = Modifier.size(18.dp)) },
                    shape = RoundedCornerShape(16.dp),
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 8.dp, vertical = 4.dp)
                        .onFocusChanged { if (it.isFocused) showDictationSuggestions = true }
                )
                DropdownMenuItem(
                    text = { Text("Auto (fallback chain)") },
                    onClick = {
                        onUpdateConfig { it.copy(dictationModel = null) }
                        showDictationMenu = false
                        dictationSearchQuery = ""
                        showDictationSuggestions = false
                    }
                )
                if (showDictationSuggestions || dictationSearchQuery.isNotBlank()) {
                    val dq = dictationSearchQuery.trim().lowercase()
                    val filteredDictGroups = groupedModels.filter {
                        dq.isEmpty() ||
                            it.representative.displayName.lowercase().contains(dq) ||
                            it.representative.id.lowercase().contains(dq)
                    }
                    filteredDictGroups.forEach { group ->
                        val label = if (group.providerCount > 1) {
                            "${group.representative.displayName} (${group.providerCount} providers)"
                        } else {
                            group.representative.displayName
                        }
                        DropdownMenuItem(
                            text = { Text(label) },
                            onClick = {
                                onUpdateConfig { it.copy(dictationModel = group.representative) }
                                showDictationMenu = false
                                dictationSearchQuery = ""
                                showDictationSuggestions = false
                            }
                        )
                    }
                    if (filteredDictGroups.isEmpty() && dq.isNotEmpty()) {
                        DropdownMenuItem(
                            text = { Text("No models match \"$dictationSearchQuery\"") },
                            onClick = {}
                        )
                    }
                }
            }
        }

        // System prompt
        Text("System prompt", style = MaterialTheme.typography.labelLarge, color = palette.primaryText)
        OutlinedTextField(
            value = config.systemPrompt,
            onValueChange = { text -> onUpdateConfig { it.copy(systemPrompt = text) } },
            placeholder = { Text("Optional. Sent as a system message before your chat.") },
            minLines = 3,
            modifier = Modifier.fillMaxWidth()
        )

        // Sampling
        Column {
            Text("Sampling", style = MaterialTheme.typography.titleMedium, color = palette.primaryText)
            Text(
                "Switched off, the provider's own default applies. Only the controls you switch on are sent.",
                style = MaterialTheme.typography.bodySmall,
                color = palette.secondaryText
            )
        }

        // Temperature
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = if (config.useCustomTemperature) "Temperature (${"%.2f".format(config.temperature)})" else "Temperature",
                style = MaterialTheme.typography.bodyMedium,
                color = palette.primaryText
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Default", style = MaterialTheme.typography.labelMedium, color = palette.secondaryText)
                Spacer(modifier = Modifier.size(6.dp))
                Switch(
                    checked = config.useCustomTemperature,
                    onCheckedChange = { on -> onUpdateConfig { it.copy(useCustomTemperature = on) } }
                )
            }
        }
        Slider(
            value = config.temperature,
            onValueChange = { v -> onUpdateConfig { it.copy(temperature = v) } },
            enabled = config.useCustomTemperature,
            valueRange = 0f..2f
        )

        // Top P
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = if (config.useCustomTopP) "Top P (${"%.2f".format(config.topP)})" else "Top P",
                style = MaterialTheme.typography.bodyMedium,
                color = palette.primaryText
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Default", style = MaterialTheme.typography.labelMedium, color = palette.secondaryText)
                Spacer(modifier = Modifier.size(6.dp))
                Switch(
                    checked = config.useCustomTopP,
                    onCheckedChange = { on -> onUpdateConfig { it.copy(useCustomTopP = on) } }
                )
            }
        }
        Slider(
            value = config.topP,
            onValueChange = { v -> onUpdateConfig { it.copy(topP = v) } },
            enabled = config.useCustomTopP,
            valueRange = 0f..1f
        )

        // Max tokens
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text("Max tokens", style = MaterialTheme.typography.bodyMedium, color = palette.primaryText)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Default", style = MaterialTheme.typography.labelMedium, color = palette.secondaryText)
                Spacer(modifier = Modifier.size(6.dp))
                Switch(
                    checked = config.useCustomMaxTokens,
                    onCheckedChange = { on -> onUpdateConfig { it.copy(useCustomMaxTokens = on) } }
                )
            }
        }
        OutlinedTextField(
            value = config.maxTokens.toString(),
            onValueChange = { v ->
                v.toIntOrNull()?.let { parsed -> onUpdateConfig { it.copy(maxTokens = parsed) } }
            },
            enabled = config.useCustomMaxTokens,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            singleLine = true,
            modifier = Modifier.fillMaxWidth()
        )

        // Web search
        Column {
            Text("Web search", style = MaterialTheme.typography.titleMedium, color = palette.primaryText)
            Text(
                "Looks things up with your search keys before answering, and lists sources.",
                style = MaterialTheme.typography.bodySmall,
                color = palette.secondaryText
            )
        }
        val enginesSubtitle = when (config.searchEngineId) {
            SearchProviderType.PARALLEL.id -> "Engines: Parallel Search"
            SearchProviderType.KEENABLE.id -> "Engines: Keenable Search"
            else -> "Engines: Parallel Search/Keenable Search"
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                Text("Search the web", style = MaterialTheme.typography.bodyMedium, color = palette.primaryText)
                Text(enginesSubtitle, style = MaterialTheme.typography.bodySmall, color = palette.secondaryText)
            }
            Switch(
                checked = config.webSearchEnabled,
                onCheckedChange = { on -> onUpdateConfig { it.copy(webSearchEnabled = on) } }
            )
        }
        AnimatedVisibility(visible = config.webSearchEnabled) {
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                item(key = "home_search_auto") {
                    LiquidGlassChip(
                        selected = config.searchEngineId == "auto",
                        onClick = { onUpdateConfig { it.copy(searchEngineId = "auto") } }
                    ) {
                        Text("Parallel / Keenable")
                    }
                }
                items(SearchProviderType.entries, key = { it.id }) { sp ->
                    LiquidGlassChip(
                        selected = config.searchEngineId == sp.id,
                        onClick = { onUpdateConfig { it.copy(searchEngineId = sp.id) } }
                    ) {
                        Text("${sp.shortName} Search")
                    }
                }
            }
        }

        Spacer(modifier = Modifier.height(24.dp))
    }
}
