package io.github.rsgarrido.sazanami.ui.player.modern

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

internal val DefaultPlayerUtilityActionSize = 48.dp
internal val LegacyUtilityRowHeight = 42.dp

internal const val DefaultPlayerUtilityRowTag = "default_player_vertical_utility_row"

internal fun verticalUtilityActionHeight(width: Dp): Dp =
    if (width < DefaultPlayerUtilityActionSize * 2) DefaultPlayerUtilityActionSize * 2 else DefaultPlayerUtilityActionSize

@Composable
internal fun DefaultPlayerVerticalUtilityRow(
    height: Dp,
    style: ModernPlayerStyle,
    onOpenMoreClick: (() -> Unit)?,
    onOpenQueueClick: () -> Unit,
    modifier: Modifier = Modifier,
    moreEnabled: Boolean = true,
    moreAlpha: Float = 1f,
    queueEnabled: Boolean = true
) {
    val separateActions = height > DefaultPlayerUtilityActionSize
    Box(modifier.fillMaxWidth().height(height).testTag(DefaultPlayerUtilityRowTag)) {
        ModernQueueHubButton(
            onClick = onOpenQueueClick,
            enabled = queueEnabled,
            tint = style.contentColor,
            modifier = Modifier.align(if (separateActions) Alignment.TopStart else Alignment.CenterStart),
            size = DefaultPlayerUtilityActionSize
        )
        if (onOpenMoreClick != null) ModernMoreButton(
            onClick = onOpenMoreClick,
            enabled = moreEnabled,
            tint = style.contentColor,
            modifier = Modifier.align(if (separateActions) Alignment.BottomEnd else Alignment.CenterEnd),
            visualAlpha = moreAlpha,
            slotHeight = DefaultPlayerUtilityActionSize
        )
    }
}
