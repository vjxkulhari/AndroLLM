package com.modelflow.feature.chat

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Surface
import androidx.compose.material3.TextButton
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.modelflow.core.designsystem.components.LiquidGlassPillButton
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.displayCutoutPadding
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
import androidx.compose.animation.animateContentSize
import androidx.compose.material.icons.outlined.Inventory2
import androidx.compose.material.icons.rounded.Cloud
import androidx.compose.material.icons.rounded.CloudOff
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.RadioButtonChecked
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Send
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.Wifi
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.WifiOff
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Memory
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
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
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
import com.modelflow.core.designsystem.rememberBottomSafeAreaPadding
import com.modelflow.core.designsystem.rememberTopSafeAreaPadding
import com.modelflow.core.designsystem.topSafeAreaPadding

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ChatScreen(
    onOpenHistory: () -> Unit = {},
    viewModel: ChatViewModel = hiltViewModel()
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val palette = LocalLiquidGlassPalette.current
    val clipboard = LocalClipboardManager.current
    val context = LocalContext.current
    val listState = rememberLazyListState()

    var inputText by remember { mutableStateOf("") }
    var attachedUri by remember { mutableStateOf<Uri?>(null) }
    val imagePicker by viewModel.imagePicker.collectAsStateWithLifecycle()
    val imagePrompt = remember(inputText, attachedUri) { ImageIntent.prompt(inputText, attachedUri != null) }
    imagePicker?.let { ImageModelDialog(it, viewModel::generateImage, viewModel::cancelImage) }
    LaunchedEffect(viewModel) {
        viewModel.imageCompleted.collect { prompt ->
            if (ImageIntent.prompt(inputText, attachedUri != null) == prompt) inputText = ""
        }
    }
    var showModelMenu by remember { mutableStateOf(false) }
    var showOfflineCatalogOverlay by remember { mutableStateOf(false) }
    val hasDownloadedOfflineModel = state.offlineModels.any { it.isDownloaded }
    val showOfflineCatalog = state.isOfflineMode && showOfflineCatalogOverlay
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

    val voiceActivityLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult()
    ) { result ->
        isRecordingVoice = false
        val text = result.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()
        if (!text.isNullOrBlank()) {
            inputText = if (baseTextBeforeVoice.isBlank()) text else "$baseTextBeforeVoice $text"
        }
    }

    fun startInlineVoiceRecognition() {
        baseTextBeforeVoice = inputText.trim()
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, java.util.Locale.getDefault().toLanguageTag())
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, context.packageName)
        }
        if (!SpeechRecognizer.isRecognitionAvailable(context)) {
            runCatching { voiceActivityLauncher.launch(intent) }
            return
        }
        val recognizer = SpeechRecognizer.createSpeechRecognizer(context)
        recognizer.setRecognitionListener(object : RecognitionListener {
            override fun onReadyForSpeech(params: Bundle?) {}
            override fun onBeginningOfSpeech() {}
            override fun onRmsChanged(rmsdB: Float) {}
            override fun onBufferReceived(buffer: ByteArray?) {}
            override fun onEndOfSpeech() {}
            override fun onError(error: Int) {
                isRecordingVoice = false
                runCatching { recognizer.destroy() }
                // Fallback to system speech dialog if inline recognizer fails
                runCatching { voiceActivityLauncher.launch(intent) }
            }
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

    LaunchedEffect(state.messages.size, state.streamingContent, state.isStreaming) {
        if (state.messages.isNotEmpty() || state.streamingContent.isNotEmpty()) {
            listState.animateScrollToItem(
                (state.messages.size + (if (state.isStreaming) 1 else 0) - 1).coerceAtLeast(0)
            )
        }
    }

    LiquidGlassBackground {
        val isImeVisible = WindowInsets.ime.getBottom(LocalDensity.current) > 0
        val bottomNavSafeArea = rememberBottomSafeAreaPadding()
        val topSafeArea = rememberTopSafeAreaPadding()
        Box(modifier = Modifier.fillMaxSize()) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .then(
                        if ((showOfflineCatalogOverlay || showModelMenu) && android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.S) {
                            Modifier.blur(12.dp)
                        } else {
                            Modifier
                        }
                    )
                    .windowInsetsPadding(WindowInsets.ime)
                    .padding(bottom = if (isImeVisible) 4.dp else 64.dp + bottomNavSafeArea)
            ) {
            // ChatGPT-style Top Gradient Fade + 3 Independent Floating Liquid Glass Buttons
            Box(
                modifier = Modifier.fillMaxWidth()
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(topSafeArea + 76.dp)
                        .background(
                            Brush.verticalGradient(
                                colors = if (palette.isDark) {
                                    listOf(
                                        Color.Black.copy(alpha = 0.82f),
                                        Color.Black.copy(alpha = 0.42f),
                                        Color.Transparent
                                    )
                                } else {
                                    listOf(
                                        palette.background.copy(alpha = 0.90f),
                                        palette.background.copy(alpha = 0.48f),
                                        Color.Transparent
                                    )
                                }
                            )
                        )
                )

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .topSafeAreaPadding()
                        .padding(horizontal = 14.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Surface(
                        onClick = onOpenHistory,
                        shape = CircleShape,
                        color = palette.glassSurface.copy(alpha = 0.72f),
                        border = BorderStroke(0.75.dp, palette.glassBorder),
                        shadowElevation = 4.dp,
                        modifier = Modifier.size(42.dp)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                Icons.Rounded.History,
                                contentDescription = "Chat History",
                                tint = palette.primaryText,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                    }

                    Surface(
                        onClick = {
                            showOfflineCatalogOverlay = false
                            viewModel.setOfflineMode(!state.isOfflineMode)
                        },
                        shape = RoundedCornerShape(24.dp),
                        color = palette.glassSurface.copy(alpha = 0.72f),
                        border = BorderStroke(0.75.dp, palette.glassBorder),
                        shadowElevation = 4.dp
                    ) {
                        Column(
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(5.dp)
                            ) {
                                Icon(
                                    imageVector = if (state.isOfflineMode) Icons.Rounded.CloudOff else Icons.Rounded.Cloud,
                                    contentDescription = if (state.isOfflineMode) "Offline Mode" else "Online Mode",
                                    tint = if (palette.isDark) Color.White else palette.accent,
                                    modifier = Modifier.size(15.dp)
                                )
                                Text(
                                    text = if (state.isOfflineMode) "Offline Mode" else "Online Mode",
                                    style = MaterialTheme.typography.labelLarge,
                                    fontWeight = FontWeight.SemiBold,
                                    color = if (palette.isDark) Color.White else palette.accent,
                                    maxLines = 1,
                                    softWrap = false
                                )
                            }
                            Text(
                                text = "Tap to change",
                                style = MaterialTheme.typography.labelSmall,
                                color = palette.secondaryText,
                                maxLines = 1,
                                softWrap = false
                            )
                        }
                    }

                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        if (state.isOfflineMode) {
                            Surface(
                                onClick = { showOfflineCatalogOverlay = !showOfflineCatalogOverlay },
                                shape = CircleShape,
                                color = if (showOfflineCatalogOverlay) palette.purpleContainer else palette.glassSurface.copy(alpha = 0.72f),
                                border = BorderStroke(0.75.dp, if (showOfflineCatalogOverlay) palette.secondaryAccent else palette.glassBorder),
                                shadowElevation = 4.dp,
                                modifier = Modifier.size(42.dp)
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Icon(
                                        imageVector = Icons.Rounded.Download,
                                        contentDescription = "Add Model",
                                        tint = if (showOfflineCatalogOverlay) palette.secondaryAccent else palette.primaryText,
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                            }
                        }

                        Surface(
                            onClick = {
                                showOfflineCatalogOverlay = false
                                viewModel.startNewChat()
                            },
                            shape = CircleShape,
                            color = if (palette.isDark) Color.White.copy(alpha = 0.14f) else palette.accent.copy(alpha = 0.14f),
                            border = BorderStroke(0.75.dp, if (palette.isDark) Color.White.copy(alpha = 0.30f) else palette.accent.copy(alpha = 0.50f)),
                            shadowElevation = 4.dp,
                            modifier = Modifier.size(42.dp)
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    Icons.Rounded.Add,
                                    contentDescription = "New Chat",
                                    tint = if (palette.isDark) Color.White else palette.accent,
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                        }
                    }
                }
            }

            state.optimizationStats?.let { stats ->
                var showTokenBreakdown by remember { mutableStateOf(false) }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 2.dp),
                    horizontalArrangement = Arrangement.Center
                ) {
                    Surface(
                        onClick = { showTokenBreakdown = true },
                        shape = RoundedCornerShape(12.dp),
                        color = palette.glassSurface.copy(alpha = 0.65f),
                        border = BorderStroke(0.5.dp, palette.glassBorder)
                    ) {
                        Text(
                            text = buildString {
                                append("Ctx ${stats.contextUsagePercent.toInt()}%")
                                append(" · In ${stats.inputTokens}")
                                append(" · Out ${stats.outputTokens}")
                                if (stats.cachedPrefixTokens > 0) append(" · KV ${stats.cachedPrefixTokens}")
                                if (stats.tokensPerSecond > 0f) append(" · ${"%.1f".format(stats.tokensPerSecond)} t/s")
                                if (stats.isEstimated) append(" (est)")
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = palette.secondaryText,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                        )
                    }
                }
                if (showTokenBreakdown) {
                    AlertDialog(
                        onDismissRequest = { showTokenBreakdown = false },
                        title = { Text("Token Optimization Stats") },
                        text = {
                            Text(
                                text = buildString {
                                    appendLine("Context Usage: ${"%.1f".format(stats.contextUsagePercent)}% (${stats.inputTokens + stats.outputTokens}/${stats.contextSize})")
                                    appendLine("Input Tokens: ${stats.inputTokens}${if (stats.isEstimated) " (estimated)" else " (exact)"}")
                                    appendLine("Output Tokens: ${stats.outputTokens}")
                                    appendLine("Original prompt (est.): ${stats.originalCandidateTokens}")
                                    appendLine("Optimized prompt (est.): ${stats.optimizedPromptTokens + stats.summarizationOverheadTokens}")
                                    appendLine("Input tokens avoided (est.): ${stats.inputTokensAvoided}")
                                    
                                    
                                    appendLine("Included summary (est.): ${stats.summarizationOverheadTokens}")
                                    if (stats.ttftMs > 0L) appendLine("Time to First Token: ${stats.ttftMs} ms")
                                    if (stats.tokensPerSecond > 0f) appendLine("Speed: ${"%.1f".format(stats.tokensPerSecond)} tok/s")
                                }
                            )
                        },
                        confirmButton = {
                            TextButton(onClick = { showTokenBreakdown = false }) { Text("Close") }
                        }
                    )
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
                                    text = if (state.isOfflineMode) "Chat with a model on this device."
                                        else "Ask a question or type /image followed by a description to create an image.",
                                    textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = palette.secondaryText
                                )
                                if (!state.isOfflineMode && attachedUri == null && imagePrompt == null && !isImeVisible) {
                                    Spacer(Modifier.height(12.dp))
                                    LiquidGlassChip(selected = false, onClick = { inputText = "/image " + inputText }) {
                                        Text("Create image")
                                    }
                                }
                            }
                        }
                    }
                }

                items(state.messages, key = { it.id }) { msg ->
                    if (msg.image != null) {
                        ImageReply(msg, viewModel.imageMedia, !state.isStreaming && !state.isOfflineMode) {
                            viewModel.regenerateImage(msg)
                        }
                    } else ChatMessageBubble(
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

            if (showOfflineCatalog) {
                val ggufImportLauncher = rememberLauncherForActivityResult(
                    contract = ActivityResultContracts.OpenDocument()
                ) { uri ->
                    if (uri != null) {
                        val fileName = uri.lastPathSegment?.substringAfterLast('/')?.ifBlank { "custom-model.gguf" } ?: "custom-model.gguf"
                        android.widget.Toast.makeText(context, "Selected GGUF: $fileName", android.widget.Toast.LENGTH_SHORT).show()
                    }
                }
                Dialog(
                    onDismissRequest = { showOfflineCatalogOverlay = false },
                    properties = DialogProperties(usePlatformDefaultWidth = false)
                ) {
                    Surface(
                        modifier = Modifier
                            .fillMaxWidth(0.92f)
                            .heightIn(max = LocalConfiguration.current.screenHeightDp.dp * 0.80f),
                        shape = RoundedCornerShape(20.dp),
                        color = palette.glassSurface.copy(alpha = 0.95f),
                        border = BorderStroke(1.dp, palette.glassBorder),
                        shadowElevation = 12.dp
                    ) {
                        Column(modifier = Modifier.padding(14.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = "Model Download Manager",
                                    style = MaterialTheme.typography.titleMedium,
                                    color = palette.primaryText
                                )
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    TextButton(onClick = { ggufImportLauncher.launch(arrayOf("*/*")) }) {
                                        Text("Import Model")
                                    }
                                    TextButton(onClick = { showOfflineCatalogOverlay = false }) {
                                        Text("Close")
                                    }
                                }
                            }
                            Spacer(modifier = Modifier.height(8.dp))
                            OfflineCatalogSection(
                                models = state.offlineModels,
                                onDownload = { viewModel.downloadOfflineModel(it) },
                                onUseModel = {
                                    viewModel.selectOfflineModel(it)
                                    showOfflineCatalogOverlay = false
                                },
                                onDeleteModel = { viewModel.deleteOfflineModel(it) },
                                modifier = Modifier.weight(1f, fill = false)
                            )
                        }
                    }
                }
            }

            if (!showOfflineCatalog) {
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

                    if (imagePrompt != null) {
                        Text(
                            if (state.isOfflineMode) "Images require Online Mode" else "Image · Choose a model on send",
                            style = MaterialTheme.typography.labelSmall,
                            color = palette.accent,
                            modifier = Modifier.padding(horizontal = 12.dp)
                        )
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

                        if (state.isOfflineMode) {
                            val downloadedModels = state.offlineModels.filter { it.isDownloaded }
                            var showLocalMenu by remember { mutableStateOf(false) }
                            Box(modifier = Modifier.weight(1f)) {
                                Row(
                                    modifier = Modifier
                                        .clip(CircleShape)
                                        .clickable { showLocalMenu = true }
                                        .padding(horizontal = 8.dp, vertical = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.Memory,
                                        contentDescription = null,
                                        tint = palette.accent,
                                        modifier = Modifier.size(16.dp)
                                    )
                                    Spacer(modifier = Modifier.size(5.dp))
                                    Text(
                                        text = state.selectedOfflineModel?.name ?: "Select Local Model",
                                        style = MaterialTheme.typography.labelLarge,
                                        color = palette.primaryText,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f, fill = false)
                                    )
                                    Icon(
                                        imageVector = Icons.Rounded.ExpandMore,
                                        contentDescription = null,
                                        tint = palette.secondaryText,
                                        modifier = Modifier.size(16.dp)
                                    )
                                }
                                DropdownMenu(
                                    expanded = showLocalMenu,
                                    onDismissRequest = { showLocalMenu = false }
                                ) {
                                    if (downloadedModels.isEmpty()) {
                                        DropdownMenuItem(
                                            text = { Text("Download Models") },
                                            onClick = {
                                                showLocalMenu = false
                                                showOfflineCatalogOverlay = true
                                            }
                                        )
                                    } else {
                                        downloadedModels.forEach { item ->
                                            val isSelected = state.selectedOfflineModel?.id == item.model.id
                                            val sizeMb = (item.model.downloadSizeBytes / (1024.0 * 1024.0)).toInt()
                                            DropdownMenuItem(
                                                text = {
                                                    Text(
                                                        text = if (isSelected) "âœ“ ${item.model.name} ($sizeMb MB)" else "${item.model.name} ($sizeMb MB)",
                                                        fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal
                                                    )
                                                },
                                                onClick = {
                                                    viewModel.selectOfflineModel(item.model)
                                                    showLocalMenu = false
                                                }
                                            )
                                        }
                                    }
                                }
                            }
                        } else {
                        val isAuto = state.routingMode != RoutingMode.MANUAL

                        // Language Model selector (tapping switches to MANUAL and opens constrained picker)
                        Box(modifier = Modifier.weight(1f)) {
                            Row(
                                modifier = Modifier
                                    .clip(CircleShape)
                                    .clickable {
                                        if (isAuto) {
                                            viewModel.setRoutingMode(RoutingMode.MANUAL)
                                        }
                                        showModelMenu = true
                                    }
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

                            if (showModelMenu) {
                                val maxSheetHeight = LocalConfiguration.current.screenHeightDp.dp * 0.50f
                                var chatModelSearch by remember { mutableStateOf("") }
                                Dialog(
                                    onDismissRequest = {
                                        showModelMenu = false
                                        chatModelSearch = ""
                                    },
                                    properties = DialogProperties(usePlatformDefaultWidth = false)
                                ) {
                                    Surface(
                                        modifier = Modifier
                                            .fillMaxWidth(0.90f)
                                            .heightIn(max = maxSheetHeight),
                                        shape = RoundedCornerShape(20.dp),
                                        color = palette.glassSurface.copy(alpha = 0.90f),
                                        border = BorderStroke(1.dp, palette.glassBorder),
                                        shadowElevation = 12.dp
                                    ) {
                                        Column(modifier = Modifier.padding(12.dp)) {
                                            OutlinedTextField(
                                                value = chatModelSearch,
                                                onValueChange = { chatModelSearch = it },
                                                placeholder = { Text("Search model...") },
                                                leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null, modifier = Modifier.size(18.dp)) },
                                                trailingIcon = {
                                                    if (chatModelSearch.isNotEmpty()) {
                                                        IconButton(onClick = { chatModelSearch = "" }) {
                                                            Icon(Icons.Rounded.Close, contentDescription = "Clear", modifier = Modifier.size(16.dp))
                                                        }
                                                    }
                                                },
                                                shape = RoundedCornerShape(16.dp),
                                                singleLine = true,
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .background(palette.glassSurface.copy(alpha = 0.90f), RoundedCornerShape(16.dp))
                                            )
                                            Spacer(modifier = Modifier.height(8.dp))
                                            val cq = chatModelSearch.trim().lowercase()
                                            val filteredChatModels = state.groupedModels.filter {
                                                cq.isEmpty() ||
                                                    it.representative.displayName.lowercase().contains(cq) ||
                                                    it.representative.id.lowercase().contains(cq)
                                            }
                                            if (filteredChatModels.isEmpty()) {
                                                Text(
                                                    text = if (state.groupedModels.isEmpty()) "No models synced yet" else "No models match \"$chatModelSearch\"",
                                                    style = MaterialTheme.typography.bodySmall,
                                                    color = palette.secondaryText,
                                                    modifier = Modifier.padding(vertical = 12.dp, horizontal = 8.dp)
                                                )
                                            } else {
                                                LazyColumn(
                                                    modifier = Modifier
                                                        .fillMaxWidth()
                                                        .weight(1f, fill = false),
                                                    verticalArrangement = Arrangement.spacedBy(4.dp)
                                                ) {
                                                    items(filteredChatModels, key = { it.representative.id + it.representative.providerId }) { group ->
                                                        val isSelected = state.selectedModel?.id == group.representative.id &&
                                                            state.selectedModel?.providerId == group.representative.providerId
                                                        val label = if (group.providerCount > 1) {
                                                            "${group.representative.displayName} (${group.providerCount} providers)"
                                                        } else {
                                                            group.representative.displayName
                                                        }
                                                        Row(
                                                            modifier = Modifier
                                                                .fillMaxWidth()
                                                                .clip(RoundedCornerShape(12.dp))
                                                                .background(
                                                                    if (isSelected) palette.accent.copy(alpha = 0.18f)
                                                                    else Color.Transparent
                                                                )
                                                                .clickable {
                                                                    viewModel.selectManualModel(group.representative)
                                                                    showModelMenu = false
                                                                    chatModelSearch = ""
                                                                }
                                                                .padding(horizontal = 12.dp, vertical = 10.dp),
                                                            verticalAlignment = Alignment.CenterVertically
                                                        ) {
                                                            Text(
                                                                text = label,
                                                                style = MaterialTheme.typography.bodyMedium,
                                                                fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
                                                                color = if (isSelected) palette.accent else palette.primaryText,
                                                                maxLines = 2,
                                                                overflow = TextOverflow.Ellipsis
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
                        val canSend = inputText.isNotBlank() &&
                            (!state.isOfflineMode || (state.selectedOfflineModel != null && !state.isLoadingOfflineModel))
                        if (state.isStreaming) {
                            IconButton(
                                onClick = { viewModel.stopGeneration() },
                                modifier = Modifier
                                    .size(38.dp)
                                    .clip(CircleShape)
                                    .background(ModelFlowColors.Error.copy(alpha = 0.15f))
                            ) {
                                Icon(Icons.Rounded.Stop, contentDescription = "Cancel generation", tint = ModelFlowColors.Error, modifier = Modifier.size(20.dp))
                            }
                        } else {
                            IconButton(
                                onClick = {
                                    val text = inputText
                                    viewModel.sendMessage(text, hasAttachment = attachedUri != null)
                                    if (imagePrompt == null) inputText = ""
                                    attachedUri = null
                                },
                                enabled = canSend,
                                modifier = Modifier
                                    .size(38.dp)
                                    .clip(CircleShape)
                                    .background(
                                        if (canSend) {
                                            if (palette.isDark) Color(0xFF7054B5) else Color(0xFF6750A4)
                                        } else {
                                            (if (palette.isDark) Color(0xFF7054B5) else Color(0xFF6750A4)).copy(alpha = 0.38f)
                                        }
                                    )
                            ) {
                                Icon(
                                    Icons.Rounded.Send,
                                    contentDescription = "Send",
                                    tint = Color.White,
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
}
@Composable
private fun ChatMessageBubble(
    message: ChatMessage,
    onCopy: () -> Unit
) {
    val palette = LocalLiquidGlassPalette.current
    val isUser = message.role == MessageRole.USER
    var showMetadata by remember { mutableStateOf(false) }

    val maxBubbleWidth = androidx.compose.ui.platform.LocalConfiguration.current.screenWidthDp.dp * 0.85f
    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = if (isUser) Alignment.End else Alignment.Start
    ) {
        if (isUser) {
            Surface(
                shape = RoundedCornerShape(20.dp),
                color = Color(0xFF673AB7),
                modifier = Modifier.widthIn(max = maxBubbleWidth)
            ) {
                Text(
                    text = message.content,
                    style = MaterialTheme.typography.bodyLarge,
                    color = Color.White,
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp)
                )
            }
        } else {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 4.dp, vertical = 4.dp)
            ) {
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

@Composable
private fun OnlineOfflineSegmentedSlider(
    isOffline: Boolean,
    onToggle: (Boolean) -> Unit
) {
    val palette = LocalLiquidGlassPalette.current
    Surface(
        shape = CircleShape,
        color = palette.glassSurface,
        border = BorderStroke(1.dp, palette.glassBorder)
    ) {
        Row(
            modifier = Modifier.padding(3.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            listOf(false to "Online", true to "Offline").forEach { (offlineOption, label) ->
                val selected = isOffline == offlineOption
                Surface(
                    onClick = { onToggle(offlineOption) },
                    shape = CircleShape,
                    color = if (selected) palette.purpleContainer else Color.Transparent,
                    border = if (selected) BorderStroke(1.dp, palette.secondaryAccent.copy(alpha = 0.6f)) else null
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp)
                    ) {
                        Icon(
                            imageVector = if (offlineOption) Icons.Rounded.WifiOff else Icons.Rounded.Wifi,
                            contentDescription = label,
                            tint = if (selected) palette.primaryText else palette.secondaryText,
                            modifier = Modifier.size(14.dp)
                        )
                        Text(
                            text = label,
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                            color = if (selected) palette.primaryText else palette.secondaryText
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun OfflineCatalogSection(
    models: List<OfflineModelUiItem>,
    onDownload: (com.modelflow.core.locallm.OfflineCatalogModel) -> Unit,
    onUseModel: (com.modelflow.core.locallm.OfflineCatalogModel) -> Unit,
    onDeleteModel: (com.modelflow.core.locallm.OfflineCatalogModel) -> Unit,
    modifier: Modifier = Modifier
) {
    val palette = LocalLiquidGlassPalette.current
    var detailsItem by remember { mutableStateOf<OfflineModelUiItem?>(null) }

    LazyColumn(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        items(models, key = { it.model.id }) { item ->
            val m = item.model
            val a = item.assessment
            val sizeMb = (m.downloadSizeBytes / (1024.0 * 1024.0)).toInt()
            val isRecommended = a.status == com.modelflow.core.locallm.CompatibilityStatus.RECOMMENDED
            LiquidGlassCard(
                elevated = isRecommended,
                contentPadding = PaddingValues(12.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Text(
                                text = m.name,
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold,
                                color = palette.primaryText,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            IconButton(
                                onClick = { detailsItem = item },
                                modifier = Modifier.size(22.dp)
                            ) {
                                Icon(
                                    Icons.Rounded.Info,
                                    contentDescription = "Model details",
                                    tint = palette.secondaryText,
                                    modifier = Modifier.size(15.dp)
                                )
                            }
                        }
                        Spacer(modifier = Modifier.height(2.dp))
                        Text(
                            text = "RAM: ${m.recommendedTotalRamGb} GB Â· Size: $sizeMb MB",
                            style = MaterialTheme.typography.bodySmall,
                            color = palette.secondaryText,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        if (isRecommended) {
                            Spacer(modifier = Modifier.height(6.dp))
                            Surface(
                                shape = CircleShape,
                                color = ModelFlowColors.Success.copy(alpha = 0.16f)
                            ) {
                                Text(
                                    text = "Recommended",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = ModelFlowColors.Success,
                                    maxLines = 1,
                                    softWrap = false,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                                )
                            }
                        }
                    }
                    Spacer(modifier = Modifier.size(8.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        IconButton(onClick = { detailsItem = item }, modifier = Modifier.size(32.dp)) {
                            Icon(
                                Icons.Rounded.Info,
                                contentDescription = "Model details",
                                tint = palette.secondaryText,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                        val progress = item.downloadProgress
                        if (progress != null && progress.status == com.modelflow.core.locallm.DownloadStatus.DOWNLOADING) {
                            val pct = if (progress.totalBytes > 0) (progress.downloadedBytes * 100 / progress.totalBytes).toInt() else 0
                            Text("$pct%", style = MaterialTheme.typography.labelMedium, color = palette.accent)
                        } else if (item.isDownloaded) {
                            LiquidGlassPillButton(onClick = { onUseModel(m) }) {
                                Text("Use Model")
                            }
                            IconButton(onClick = { onDeleteModel(m) }, modifier = Modifier.size(32.dp)) {
                                Icon(Icons.Rounded.Delete, contentDescription = "Delete", tint = ModelFlowColors.Error, modifier = Modifier.size(18.dp))
                            }
                        } else {
                            LiquidGlassPillButton(onClick = { onDownload(m) }, isPrimary = false) {
                                Text("Download")
                            }
                        }
                    }
                }
            }
        }
    }

    detailsItem?.let { item ->
        val m = item.model
        val a = item.assessment
        AlertDialog(
            onDismissRequest = { detailsItem = null },
            title = {
                Column {
                    Text(m.name, fontWeight = FontWeight.Bold)
                    Text(m.developer, style = MaterialTheme.typography.labelMedium, color = palette.secondaryText)
                }
            },
            text = {
                Column(
                    modifier = Modifier
                        .heightIn(max = 360.dp)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(m.description, style = MaterialTheme.typography.bodySmall, color = palette.primaryText)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        m.capabilities.take(4).forEach { cap ->
                            Surface(shape = CircleShape, color = palette.accent.copy(alpha = 0.16f)) {
                                Text(
                                    text = cap,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = palette.accent,
                                    maxLines = 1,
                                    softWrap = false,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                                )
                            }
                        }
                    }
                    Text(
                        text = String.format(
                            "Use Cases: %s\nParameters: %s Â· Quantization: %s\nDownload Size: %.0f MB Â· Required Storage: %.0f MB\nEstimated Min RAM: %.1f GB Â· Recommended RAM: %d GB\nContext Window: %d tokens Â· Architecture: %s\nLimitations: %s\nSource: %s",
                            m.recommendedUseCases,
                            m.parameterCount,
                            m.quantization,
                            m.downloadSizeBytes / (1024.0 * 1024.0),
                            m.requiredFreeStorageBytes / (1024.0 * 1024.0),
                            a.estimatedMinRamBytes / (1024.0 * 1024.0 * 1024.0),
                            m.recommendedTotalRamGb,
                            a.recommendedContextLength,
                            m.architecture,
                            m.knownLimitations,
                            m.officialSource
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = palette.secondaryText
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = { detailsItem = null }) { Text("Close") }
            }
        )
    }
}
