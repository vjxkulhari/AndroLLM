package com.modelflow.feature.chat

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
import androidx.core.content.ContextCompat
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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.RadioButtonChecked
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Send
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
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
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.modelflow.core.designsystem.components.LiquidGlassBackground
import com.modelflow.core.designsystem.components.LiquidGlassCard
import com.modelflow.core.designsystem.components.LiquidGlassChip
import com.modelflow.core.designsystem.theme.LocalLiquidGlassPalette
import com.modelflow.core.designsystem.theme.ModelFlowColors
import com.modelflow.core.model.ChatMessage
import com.modelflow.core.model.MessageRole
import com.modelflow.core.model.RoutingMode
import kotlinx.coroutines.launch
import com.modelflow.core.ui.MarkdownText

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ChatScreen(
    viewModel: ChatViewModel = hiltViewModel()
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val palette = LocalLiquidGlassPalette.current
    val clipboard = LocalClipboardManager.current
    val context = LocalContext.current
    val listState = rememberLazyListState()

    var inputText by remember { mutableStateOf("") }
    var attachedUri by remember { mutableStateOf<Uri?>(null) }
    var showModelMenu by remember { mutableStateOf(false) }
    val drawerState = rememberDrawerState(initialValue = DrawerValue.Closed)
    val scope = rememberCoroutineScope()
    var isRecordingVoice by remember { mutableStateOf(false) }
    var baseTextBeforeVoice by remember { mutableStateOf("") }

    val mediaPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.GetContent()
    ) { uri ->
        if (uri != null) {
            attachedUri = uri
        }
    }

    val speechRecognizer = remember(context) {
        val services = context.packageManager.queryIntentServices(
            Intent(RecognitionService.SERVICE_INTERFACE),
            0
        )
        val googleTtsService = services.firstOrNull {
            it.serviceInfo.packageName == "com.google.android.tts"
        }
        when {
            googleTtsService != null -> SpeechRecognizer.createSpeechRecognizer(
                context,
                ComponentName(googleTtsService.serviceInfo.packageName, googleTtsService.serviceInfo.name)
            )
            SpeechRecognizer.isRecognitionAvailable(context) -> SpeechRecognizer.createSpeechRecognizer(context)
            else -> null
        }
    }

    DisposableEffect(speechRecognizer) {
        onDispose {
            speechRecognizer?.destroy()
        }
    }

    fun startInlineVoiceRecognition() {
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

    val audioPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            startInlineVoiceRecognition()
        }
    }

    LaunchedEffect(state.messages.size, state.streamingContent) {
        if (state.messages.isNotEmpty() || state.streamingContent.isNotEmpty()) {
            listState.animateScrollToItem(
                (state.messages.size + if (state.isStreaming) 1 else 0 - 1).coerceAtLeast(0)
            )
        }
    }

    ModalNavigationDrawer(
        drawerState = drawerState,
        drawerContent = {
            ModalDrawerSheet(
                drawerContainerColor = palette.secondaryBackground
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .statusBarsPadding()
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text(
                        text = "Chat History",
                        style = MaterialTheme.typography.titleLarge,
                        color = palette.primaryText
                    )
                    if (state.conversations.isEmpty()) {
                        Text("No saved conversations yet.", color = palette.secondaryText)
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
            // Minimal Chat Header (History + Title + New Chat)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                IconButton(onClick = { scope.launch { drawerState.open() } }) {
                    Icon(Icons.Rounded.History, contentDescription = "Chat History", tint = palette.primaryText)
                }
                Text(
                    text = "Chat",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = palette.primaryText
                )
                IconButton(onClick = { viewModel.startNewChat() }) {
                    Icon(Icons.Rounded.Add, contentDescription = "New Chat", tint = palette.primaryText)
                }
            }

            // Error Banner
            state.errorBanner?.let { error ->
                LiquidGlassCard(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 4.dp),
                    contentPadding = PaddingValues(12.dp)
                ) {
                    Text(
                        text = error,
                        style = MaterialTheme.typography.bodyMedium,
                        color = ModelFlowColors.Error
                    )
                }
            }

            // Messages List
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
                                Icon(
                                    imageVector = Icons.Rounded.AutoAwesome,
                                    contentDescription = null,
                                    tint = palette.accent,
                                    modifier = Modifier.size(44.dp)
                                )
                                Spacer(modifier = Modifier.height(12.dp))
                                Text(
                                    text = "Start a conversation",
                                    style = MaterialTheme.typography.titleLarge,
                                    color = palette.primaryText
                                )
                                Spacer(modifier = Modifier.height(6.dp))
                                Text(
                                    text = "AndroLLM routes your prompt to the best connected model automatically.",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = palette.secondaryText
                                )
                            }
                        }
                    }
                }

                items(state.messages, key = { it.id }) { msg ->
                    ChatMessageBubble(
                        message = msg,
                        onCopy = { clipboard.setText(AnnotatedString(msg.content)) }
                    )
                }

                if (state.isStreaming) {
                    item(key = "streaming_bubble") {
                        LiquidGlassCard(elevated = true) {
                            state.autoSwitchStatus?.let { statusText ->
                                Text(
                                    text = statusText,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = palette.accent,
                                    modifier = Modifier.padding(bottom = 6.dp)
                                )
                            }
                            MarkdownText(
                                markdown = state.streamingContent.ifEmpty { "Thinking..." }
                            )
                        }
                    }
                }
            }

            // Floating Liquid Glass Composer (Input on top, + / Model / Auto / Mic / Send on bottom)
            LiquidGlassCard(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 6.dp),
                shape = RoundedCornerShape(26.dp),
                elevated = true,
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp)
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
                                contentDescription = "Remove attachment",
                                tint = palette.accent,
                                modifier = Modifier
                                    .size(14.dp)
                                    .clickable { attachedUri = null }
                            )
                        }
                    }

                    OutlinedTextField(
                        value = inputText,
                        onValueChange = { inputText = it },
                        placeholder = { Text("Ask anything...", color = palette.secondaryText) },
                        modifier = Modifier.fillMaxWidth(),
                        maxLines = 5,
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = Color.Transparent,
                            unfocusedBorderColor = Color.Transparent
                        )
                    )

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 2.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        // + Add image/media
                        IconButton(
                            onClick = { mediaPickerLauncher.launch("image/*") },
                            modifier = Modifier.size(36.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Add,
                                contentDescription = "Add image or media",
                                tint = palette.primaryText,
                                modifier = Modifier.size(20.dp)
                            )
                        }

                        val isAuto = state.routingMode != RoutingMode.MANUAL

                        // Language Model selector (constrained with weight(1f) so Auto, Mic, Send never overflow)
                        Box(modifier = Modifier.weight(1f)) {
                            Row(
                                modifier = Modifier
                                    .clip(CircleShape)
                                    .clickable(enabled = !isAuto) { showModelMenu = true }
                                    .padding(horizontal = 8.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.AutoAwesome,
                                    contentDescription = null,
                                    tint = if (isAuto) palette.secondaryText.copy(alpha = 0.45f) else palette.accent,
                                    modifier = Modifier.size(16.dp)
                                )
                                Spacer(modifier = Modifier.size(5.dp))
                                Text(
                                    text = if (isAuto) "Auto Model" else (state.selectedModel?.displayName ?: "Select Model"),
                                    style = MaterialTheme.typography.labelLarge,
                                    color = if (isAuto) palette.secondaryText.copy(alpha = 0.5f) else palette.primaryText,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f, fill = false)
                                )
                                Icon(
                                    imageVector = Icons.Rounded.ExpandMore,
                                    contentDescription = null,
                                    tint = if (isAuto) palette.secondaryText.copy(alpha = 0.4f) else palette.secondaryText,
                                    modifier = Modifier.size(16.dp)
                                )
                            }

                            var chatModelSearch by remember { mutableStateOf("") }
                            var showChatModelSuggestions by remember { mutableStateOf(false) }
                            DropdownMenu(
                                expanded = showModelMenu,
                                onDismissRequest = {
                                    showModelMenu = false
                                    chatModelSearch = ""
                                    showChatModelSuggestions = false
                                }
                            ) {
                                if (state.groupedModels.isEmpty()) {
                                    DropdownMenuItem(
                                        text = { Text("No models synced yet") },
                                        onClick = { showModelMenu = false }
                                    )
                                } else {
                                    OutlinedTextField(
                                        value = chatModelSearch,
                                        onValueChange = {
                                            chatModelSearch = it
                                            showChatModelSuggestions = true
                                        },
                                        placeholder = { Text("Search model...") },
                                        leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null, modifier = Modifier.size(18.dp)) },
                                        shape = RoundedCornerShape(16.dp),
                                        singleLine = true,
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(horizontal = 8.dp, vertical = 4.dp)
                                            .onFocusChanged { if (it.isFocused) showChatModelSuggestions = true }
                                    )
                                    if (showChatModelSuggestions || chatModelSearch.isNotBlank()) {
                                        val cq = chatModelSearch.trim().lowercase()
                                        val filteredChatModels = state.groupedModels.filter {
                                            cq.isEmpty() ||
                                                it.representative.displayName.lowercase().contains(cq) ||
                                                it.representative.id.lowercase().contains(cq)
                                        }
                                        filteredChatModels.forEach { group ->
                                            val label = if (group.providerCount > 1) {
                                                "${group.representative.displayName} (${group.providerCount} providers)"
                                            } else {
                                                group.representative.displayName
                                            }
                                            DropdownMenuItem(
                                                text = { Text(label) },
                                                onClick = {
                                                    viewModel.selectManualModel(group.representative)
                                                    showModelMenu = false
                                                    chatModelSearch = ""
                                                    showChatModelSuggestions = false
                                                }
                                            )
                                        }
                                    }
                                }
                            }
                        }

                        // Single Auto toggle button (best & fastest model)
                        Row(
                            modifier = Modifier
                                .clip(CircleShape)
                                .background(if (isAuto) palette.accent.copy(alpha = 0.18f) else palette.glassSurface)
                                .clickable {
                                    viewModel.setRoutingMode(
                                        if (isAuto) RoutingMode.MANUAL else RoutingMode.BALANCED
                                    )
                                }
                                .padding(horizontal = 12.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "Auto",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = if (isAuto) FontWeight.SemiBold else FontWeight.Medium,
                                color = if (isAuto) palette.accent else palette.secondaryText
                            )
                        }

                        // Inline Voice command button (no separate popup screen)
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
                                    if (hasPerm) {
                                        startInlineVoiceRecognition()
                                    } else {
                                        audioPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                                    }
                                }
                            },
                            modifier = Modifier
                                .size(36.dp)
                                .clip(CircleShape)
                                .background(
                                    if (isRecordingVoice) ModelFlowColors.Error.copy(alpha = 0.18f)
                                    else Color.Transparent
                                )
                        ) {
                            Icon(
                                imageVector = if (isRecordingVoice) Icons.Rounded.RadioButtonChecked else Icons.Rounded.Mic,
                                contentDescription = if (isRecordingVoice) "Stop recording" else "Voice command",
                                tint = if (isRecordingVoice) ModelFlowColors.Error else palette.secondaryText,
                                modifier = Modifier.size(20.dp)
                            )
                        }

                        Spacer(modifier = Modifier.size(4.dp))

                        // Send / Stop button
                        if (state.isStreaming) {
                            IconButton(
                                onClick = { viewModel.stopGeneration() },
                                modifier = Modifier
                                    .size(38.dp)
                                    .clip(CircleShape)
                                    .background(ModelFlowColors.Error.copy(alpha = 0.15f))
                            ) {
                                Icon(Icons.Rounded.Stop, contentDescription = "Stop", tint = ModelFlowColors.Error, modifier = Modifier.size(20.dp))
                            }
                        } else {
                            IconButton(
                                onClick = {
                                    val text = inputText
                                    inputText = ""
                                    attachedUri = null
                                    viewModel.sendMessage(text)
                                },
                                enabled = inputText.isNotBlank(),
                                modifier = Modifier
                                    .size(38.dp)
                                    .clip(CircleShape)
                                    .background(if (inputText.isNotBlank()) palette.accent else palette.glassBorder)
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
}

@Composable
private fun ChatMessageBubble(
    message: ChatMessage,
    onCopy: () -> Unit
) {
    val palette = LocalLiquidGlassPalette.current
    val isUser = message.role == MessageRole.USER
    var showMetadata by remember { mutableStateOf(false) }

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
                Text(
                    text = message.content,
                    style = MaterialTheme.typography.bodyLarge,
                    color = palette.primaryText
                )
            } else {
                MarkdownText(markdown = message.content)
                Spacer(modifier = Modifier.height(8.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    message.metadata?.let { meta ->
                        Text(
                            text = meta.modelName,
                            style = MaterialTheme.typography.labelSmall,
                            color = palette.secondaryText,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                    } ?: Spacer(modifier = Modifier.weight(1f))

                    IconButton(onClick = onCopy, modifier = Modifier.size(28.dp)) {
                        Icon(
                            imageVector = Icons.Rounded.ContentCopy,
                            contentDescription = "Copy",
                            tint = palette.secondaryText,
                            modifier = Modifier.size(16.dp)
                        )
                    }
                }
            }
        }
    }
}
