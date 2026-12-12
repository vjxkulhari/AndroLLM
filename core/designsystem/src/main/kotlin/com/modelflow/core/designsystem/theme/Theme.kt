package com.modelflow.core.designsystem.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import com.modelflow.core.designsystem.R
import com.modelflow.core.model.GlassIntensity
import com.modelflow.core.model.ThemeMode

val SFProDisplay = FontFamily(
    Font(R.font.sf_pro_display_regular, FontWeight.Normal),
    Font(R.font.sf_pro_display_medium, FontWeight.Medium),
    Font(R.font.sf_pro_display_semibold, FontWeight.SemiBold),
    Font(R.font.sf_pro_display_bold, FontWeight.Bold)
)

@Immutable
data class LiquidGlassPalette(
    val isDark: Boolean,
    val background: Color,
    val secondaryBackground: Color,
    val primaryText: Color,
    val secondaryText: Color,
    val accent: Color,
    val secondaryAccent: Color = ModelFlowColors.LightSecondaryAccent,
    val purpleContainer: Color = ModelFlowColors.LightPurpleContainer,
    val glassSurface: Color,
    val glassSurfaceElevated: Color,
    val glassBorder: Color,
    val specularHighlight: Color
)

val LocalLiquidGlassPalette = staticCompositionLocalOf {
    LiquidGlassPalette(
        isDark = false,
        background = ModelFlowColors.LightBackground,
        secondaryBackground = ModelFlowColors.LightSecondaryBackground,
        primaryText = ModelFlowColors.LightPrimaryText,
        secondaryText = ModelFlowColors.LightSecondaryText,
        accent = ModelFlowColors.LightAccent,
        secondaryAccent = ModelFlowColors.LightSecondaryAccent,
        purpleContainer = ModelFlowColors.LightPurpleContainer,
        glassSurface = ModelFlowColors.LightGlassSurface,
        glassSurfaceElevated = ModelFlowColors.LightGlassSurfaceElevated,
        glassBorder = ModelFlowColors.LightGlassBorder,
        specularHighlight = ModelFlowColors.LightSpecularHighlight
    )
}

val LocalGlassIntensity = staticCompositionLocalOf { GlassIntensity.BALANCED }
val LocalAnimationsEnabled = staticCompositionLocalOf { true }

private val LightColorScheme = lightColorScheme(
    primary = ModelFlowColors.LightAccent,
    onPrimary = Color.White,
    primaryContainer = ModelFlowColors.LightAccentMuted,
    onPrimaryContainer = ModelFlowColors.LightAccent,
    secondary = ModelFlowColors.LightSecondaryAccent,
    secondaryContainer = ModelFlowColors.LightPurpleContainer,
    background = ModelFlowColors.LightBackground,
    onBackground = ModelFlowColors.LightPrimaryText,
    surface = ModelFlowColors.LightGlassSurface,
    onSurface = ModelFlowColors.LightPrimaryText,
    surfaceVariant = ModelFlowColors.LightSecondaryBackground,
    onSurfaceVariant = ModelFlowColors.LightSecondaryText,
    outline = ModelFlowColors.LightGlassBorder,
    error = ModelFlowColors.Error
)

private val DarkColorScheme = darkColorScheme(
    primary = ModelFlowColors.DarkAccent,
    onPrimary = Color(0xFFF4F3EE),
    primaryContainer = ModelFlowColors.DarkAccentMuted,
    onPrimaryContainer = ModelFlowColors.DarkAccent,
    secondary = ModelFlowColors.DarkSecondaryAccent,
    secondaryContainer = ModelFlowColors.DarkPurpleContainer,
    background = ModelFlowColors.DarkBackground,
    onBackground = ModelFlowColors.DarkPrimaryText,
    surface = ModelFlowColors.DarkGlassSurface,
    onSurface = ModelFlowColors.DarkPrimaryText,
    surfaceVariant = ModelFlowColors.DarkSecondaryBackground,
    onSurfaceVariant = ModelFlowColors.DarkSecondaryText,
    outline = ModelFlowColors.DarkGlassBorder,
    error = ModelFlowColors.Error
)

private val ModelFlowTypography = Typography(
    displaySmall = TextStyle(
        fontFamily = SFProDisplay,
        fontWeight = FontWeight.SemiBold,
        fontSize = 30.sp,
        lineHeight = 36.sp,
        letterSpacing = (-0.5).sp
    ),
    headlineMedium = TextStyle(
        fontFamily = SFProDisplay,
        fontWeight = FontWeight.SemiBold,
        fontSize = 24.sp,
        lineHeight = 30.sp,
        letterSpacing = (-0.25).sp
    ),
    titleLarge = TextStyle(
        fontFamily = SFProDisplay,
        fontWeight = FontWeight.SemiBold,
        fontSize = 19.sp,
        lineHeight = 25.sp
    ),
    titleMedium = TextStyle(
        fontFamily = SFProDisplay,
        fontWeight = FontWeight.Medium,
        fontSize = 16.sp,
        lineHeight = 22.sp
    ),
    bodyLarge = TextStyle(
        fontFamily = SFProDisplay,
        fontWeight = FontWeight.Normal,
        fontSize = 15.sp,
        lineHeight = 22.sp
    ),
    bodyMedium = TextStyle(
        fontFamily = SFProDisplay,
        fontWeight = FontWeight.Normal,
        fontSize = 14.sp,
        lineHeight = 20.sp
    ),
    labelLarge = TextStyle(
        fontFamily = SFProDisplay,
        fontWeight = FontWeight.Medium,
        fontSize = 13.sp,
        lineHeight = 18.sp
    ),
    labelSmall = TextStyle(
        fontFamily = SFProDisplay,
        fontWeight = FontWeight.Medium,
        fontSize = 11.sp,
        lineHeight = 14.sp
    )
)

@Composable
fun ModelFlowTheme(
    themeMode: ThemeMode = ThemeMode.SYSTEM,
    glassIntensity: GlassIntensity = GlassIntensity.BALANCED,
    animationsEnabled: Boolean = true,
    content: @Composable () -> Unit
) {
    val isDark = when (themeMode) {
        ThemeMode.SYSTEM -> isSystemInDarkTheme()
        ThemeMode.LIGHT -> false
        ThemeMode.DARK -> true
    }

    val palette = if (isDark) {
        LiquidGlassPalette(
            isDark = true,
            background = ModelFlowColors.DarkBackground,
            secondaryBackground = ModelFlowColors.DarkSecondaryBackground,
            primaryText = ModelFlowColors.DarkPrimaryText,
            secondaryText = ModelFlowColors.DarkSecondaryText,
            accent = ModelFlowColors.DarkAccent,
            glassSurface = ModelFlowColors.DarkGlassSurface,
            glassSurfaceElevated = ModelFlowColors.DarkGlassSurfaceElevated,
            glassBorder = ModelFlowColors.DarkGlassBorder,
            specularHighlight = ModelFlowColors.DarkSpecularHighlight
        )
    } else {
        LiquidGlassPalette(
            isDark = false,
            background = ModelFlowColors.LightBackground,
            secondaryBackground = ModelFlowColors.LightSecondaryBackground,
            primaryText = ModelFlowColors.LightPrimaryText,
            secondaryText = ModelFlowColors.LightSecondaryText,
            accent = ModelFlowColors.LightAccent,
            glassSurface = ModelFlowColors.LightGlassSurface,
            glassSurfaceElevated = ModelFlowColors.LightGlassSurfaceElevated,
            glassBorder = ModelFlowColors.LightGlassBorder,
            specularHighlight = ModelFlowColors.LightSpecularHighlight
        )
    }

    CompositionLocalProvider(
        LocalLiquidGlassPalette provides palette,
        LocalGlassIntensity provides glassIntensity,
        LocalAnimationsEnabled provides animationsEnabled
    ) {
        MaterialTheme(
            colorScheme = if (isDark) DarkColorScheme else LightColorScheme,
            typography = ModelFlowTypography,
            content = content
        )
    }
}
