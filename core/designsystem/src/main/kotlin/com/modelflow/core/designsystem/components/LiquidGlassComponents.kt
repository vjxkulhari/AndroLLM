package com.modelflow.core.designsystem.components

import android.os.Build
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.modelflow.core.designsystem.theme.LocalAnimationsEnabled
import com.modelflow.core.designsystem.theme.LocalGlassIntensity
import com.modelflow.core.designsystem.theme.LocalLiquidGlassPalette

@Composable
fun LiquidGlassBackground(
    modifier: Modifier = Modifier,
    content: @Composable BoxScope.() -> Unit
) {
    val palette = LocalLiquidGlassPalette.current
    val animationsEnabled = LocalAnimationsEnabled.current

    val shift = if (animationsEnabled) {
        val infiniteTransition = rememberInfiniteTransition(label = "glass_bg")
        val animated by infiniteTransition.animateFloat(
            initialValue = 0f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 16000, easing = LinearEasing),
                repeatMode = RepeatMode.Reverse
            ),
            label = "bg_shift"
        )
        animated
    } else {
        0.35f
    }

    val accentGlow = if (palette.isDark) {
        palette.secondaryAccent.copy(alpha = 0.14f)
    } else {
        palette.accent.copy(alpha = 0.08f)
    }
    val secondaryGlow = if (palette.isDark) {
        palette.background
    } else {
        palette.secondaryAccent.copy(alpha = 0.07f)
    }

    val blurModifier = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        Modifier.blur(48.dp)
    } else {
        Modifier
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(palette.background)
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .then(blurModifier)
                .background(
                    Brush.radialGradient(
                        colors = listOf(accentGlow.copy(alpha = accentGlow.alpha * 1.35f), Color.Transparent),
                        center = Offset(200f + shift * 350f, 180f + shift * 220f),
                        radius = 900f
                    )
                )
                .background(
                    Brush.radialGradient(
                        colors = listOf(secondaryGlow.copy(alpha = secondaryGlow.alpha * 1.35f), Color.Transparent),
                        center = Offset(850f - shift * 250f, 1250f - shift * 300f),
                        radius = 950f
                    )
                )
        )
        content()
    }
}

@Composable
fun LiquidGlassCard(
    modifier: Modifier = Modifier,
    shape: Shape = RoundedCornerShape(24.dp),
    elevated: Boolean = false,
    onClick: (() -> Unit)? = null,
    contentPadding: PaddingValues = PaddingValues(16.dp),
    content: @Composable ColumnScope.() -> Unit
) {
    val palette = LocalLiquidGlassPalette.current
    val intensity = LocalGlassIntensity.current
    val baseColor = if (elevated) palette.glassSurfaceElevated else palette.glassSurface
    // BitChord-matched Apple Liquid Glass translucency & specular rim
    val glassAlpha = ((if (elevated) 0.52f else 0.38f) * intensity.alphaMultiplier).coerceIn(0.28f, 0.72f)
    val adjustedSurface = baseColor.copy(alpha = glassAlpha)
    val rimBrush = Brush.linearGradient(
        colors = listOf(
            palette.specularHighlight.copy(alpha = if (palette.isDark) 0.38f else 0.75f),
            palette.glassBorder,
            palette.specularHighlight.copy(alpha = if (palette.isDark) 0.14f else 0.35f)
        )
    )

    val cardModifier = modifier
        .shadow(
            elevation = if (elevated) 14.dp else 6.dp,
            shape = shape,
            ambientColor = palette.accent.copy(alpha = 0.10f),
            spotColor = palette.accent.copy(alpha = 0.16f)
        )
        .clip(shape)
        .background(
            Brush.verticalGradient(
                colors = listOf(
                    palette.specularHighlight.copy(alpha = if (palette.isDark) 0.14f else 0.45f),
                    adjustedSurface,
                    adjustedSurface.copy(alpha = (glassAlpha * 0.85f))
                )
            )
        )
        .border(
            BorderStroke(1.dp, rimBrush),
            shape = shape
        )
        .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
        .padding(contentPadding)

    Column(modifier = cardModifier, content = content)
}

@Composable
fun LiquidGlassPillButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    isPrimary: Boolean = true,
    contentPadding: PaddingValues = PaddingValues(horizontal = 20.dp, vertical = 12.dp),
    content: @Composable RowScope.() -> Unit
) {
    val palette = LocalLiquidGlassPalette.current
    val backgroundColor = when {
        !enabled -> palette.glassSurface.copy(alpha = 0.35f)
        isPrimary -> palette.accent
        else -> palette.glassSurfaceElevated
    }
    val contentColor = when {
        !enabled -> palette.secondaryText
        isPrimary -> Color.White
        else -> palette.primaryText
    }

    Surface(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier,
        shape = CircleShape,
        color = backgroundColor,
        contentColor = contentColor,
        border = if (isPrimary) null else BorderStroke(1.dp, palette.glassBorder),
        shadowElevation = if (isPrimary && enabled) 6.dp else 0.dp
    ) {
        Row(
            modifier = Modifier.padding(contentPadding),
            verticalAlignment = Alignment.CenterVertically,
            content = content
        )
    }
}

@Composable
fun LiquidGlassChip(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    selected: Boolean = false,
    content: @Composable RowScope.() -> Unit
) {
    val palette = LocalLiquidGlassPalette.current
    val bg = if (selected) palette.accent.copy(alpha = 0.18f) else palette.glassSurface
    val border = if (selected) palette.accent else palette.glassBorder

    Surface(
        onClick = onClick,
        modifier = modifier,
        shape = CircleShape,
        color = bg,
        contentColor = if (selected) palette.accent else palette.primaryText,
        border = BorderStroke(1.dp, border)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            content = content
        )
    }
}
