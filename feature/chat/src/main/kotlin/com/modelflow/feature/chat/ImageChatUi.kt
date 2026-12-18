package com.modelflow.feature.chat

import android.graphics.Bitmap
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.modelflow.core.designsystem.components.LiquidGlassCard
import com.modelflow.core.designsystem.theme.LocalLiquidGlassPalette
import com.modelflow.core.model.ChatMessage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
internal fun ImageReply(
    message: ChatMessage, media: ChatImageMedia, canRegenerate: Boolean, regenerate: () -> Unit
) {
    val picture = message.image ?: return
    val palette = LocalLiquidGlassPalette.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var preview by remember(message.id) { mutableStateOf<Bitmap?>(null) }
    var unavailable by remember(message.id) { mutableStateOf(false) }
    LaunchedEffect(message.id) {
        try {
            preview = media.preview(message)
            unavailable = preview == null
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            unavailable = true
        }
    }
    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument(picture.mimeType)) { uri ->
        if (uri != null) scope.launch {
            val saved = try {
                withContext(Dispatchers.IO) {
                    val bytes = media.original(message)
                    context.contentResolver.openOutputStream(uri)?.use { it.write(bytes) } != null
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) { false }
            Toast.makeText(context, if (saved) "Image saved" else "Could not save image", Toast.LENGTH_SHORT).show()
        }
    }
    LiquidGlassCard(modifier = Modifier.fillMaxWidth(), contentPadding = PaddingValues(10.dp)) {
        Column {
            val bitmap = preview
            when {
                bitmap != null -> Image(
                    bitmap.asImageBitmap(), contentDescription = "Generated image · " + picture.prompt.take(100),
                    modifier = Modifier.fillMaxWidth().heightIn(max = 420.dp)
                        .aspectRatio(bitmap.width.toFloat() / bitmap.height).clip(RoundedCornerShape(16.dp))
                )
                unavailable -> Text("Preview unavailable", color = palette.secondaryText)
                else -> LinearProgressIndicator(Modifier.fillMaxWidth())
            }
            Text(
                message.metadata?.let { it.providerName + " · " + it.modelName }.orEmpty(),
                style = MaterialTheme.typography.labelSmall, color = palette.secondaryText,
                modifier = Modifier.padding(top = 8.dp)
            )
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                TextButton(onClick = {
                    val extension = if (picture.mimeType == "image/jpeg") "jpg" else picture.mimeType.substringAfter('/')
                    save.launch("AndroLLM-" + message.timestamp + "." + extension)
                }) { Text("Save") }
                TextButton(onClick = regenerate, enabled = canRegenerate) { Text("Regenerate") }
            }
        }
    }
}
