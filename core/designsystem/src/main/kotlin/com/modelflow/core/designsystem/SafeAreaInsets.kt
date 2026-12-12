package com.modelflow.core.designsystem

import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.navigationBarsIgnoringVisibility
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsIgnoringVisibility
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * Returns the top safe-area spacing, using at least 32dp or the larger of the
 * status bar / display cutout insets (even when system bars are hidden in immersive mode).
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun rememberTopSafeAreaPadding(extraPadding: Dp = 4.dp): Dp {
    val density = LocalDensity.current
    val topSystemInsetDp = with(density) {
        maxOf(
            WindowInsets.statusBarsIgnoringVisibility.getTop(density),
            WindowInsets.displayCutout.getTop(density),
        ).toDp()
    }
    return topSystemInsetDp + extraPadding
}

/**
 * Returns the bottom safe-area spacing for the floating bottom navbar:
 * the system navigation bar inset (even when hidden) plus a 4dp margin.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun rememberBottomSafeAreaPadding(extraPadding: Dp = 4.dp): Dp {
    val density = LocalDensity.current
    val navBarInsetDp = with(density) {
        WindowInsets.navigationBarsIgnoringVisibility.getBottom(density).toDp()
    }
    return navBarInsetDp + extraPadding
}

@Composable
fun Modifier.topSafeAreaPadding(extraPadding: Dp = 4.dp): Modifier =
    this.padding(top = rememberTopSafeAreaPadding(extraPadding))

@Composable
fun Modifier.bottomSafeAreaPadding(extraPadding: Dp = 4.dp): Modifier =
    this.padding(bottom = rememberBottomSafeAreaPadding(extraPadding))
