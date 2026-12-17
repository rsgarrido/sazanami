package io.github.rsgarrido.sazanami.ui.player.modern

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.rsgarrido.sazanami.R
import io.github.rsgarrido.sazanami.player.audioquality.AudioQualityInfo
import io.github.rsgarrido.sazanami.player.audioquality.toDisplayText
import java.util.Locale

private val pillHorizontalPadding = 10.dp
private val pillVerticalPadding = 5.dp
internal val AudioQualityPillMetadataTopGap = 12.dp
internal val VerticalAudioQualityPillTopGap = 4.dp
internal const val DefaultPlayerMetadataPillTag = "default_player_vertical_metadata_pill"

private fun TextStyle.audioQualityLabelStyle() = copy(
    fontSize = 10.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 0.15.sp
)

@Composable
internal fun modernAudioQualityPillHeight(fontScale: Float = LocalDensity.current.fontScale): Dp {
    val labelStyle = MaterialTheme.typography.labelSmall.audioQualityLabelStyle()
    val textMeasurer = rememberTextMeasurer()
    val localDensity = LocalDensity.current
    val density = if (localDensity.fontScale == fontScale) localDensity else Density(localDensity.density, fontScale)
    val lineHeight = textMeasurer.measure("0", style = labelStyle, maxLines = 1, density = density).size.height
    return with(density) {
        val measured = (lineHeight + 2 * pillVerticalPadding.roundToPx()).toDp()
        maxOf(measured, labelStyle.lineHeight.toDp() + pillVerticalPadding * 2)
    }
}

@Composable
internal fun ModernPlayerAudioQualityBadge(
    audioQualityInfo: AudioQualityInfo?,
    style: ModernPlayerStyle,
    modifier: Modifier = Modifier,
    onTrackInfoClick: (() -> Unit)? = null,
    verticalMetadata: Boolean = false
) {
    val locale = LocalConfiguration.current.locales[0] ?: Locale.ROOT
    val displayText = audioQualityInfo?.toDisplayText(locale)
    val badgeShape = RoundedCornerShape(percent = 50)
    val labelStyle = MaterialTheme.typography.labelSmall.audioQualityLabelStyle()
    val pill: @Composable (String) -> Unit = { displayedText ->
        Box(
            modifier = Modifier
                .then(if (verticalMetadata) Modifier.testTag(DefaultPlayerMetadataPillTag) else Modifier)
                .background(style.contentColor.copy(alpha = 0.10f), badgeShape)
                .border(1.dp, style.contentColor.copy(alpha = 0.14f), badgeShape)
                .then(if (onTrackInfoClick != null && displayedText == displayText) {
                    Modifier.clickable(
                        role = Role.Button,
                        onClickLabel = stringResource(R.string.player_open_track_information),
                        onClick = onTrackInfoClick
                    )
                } else Modifier)
                .padding(horizontal = pillHorizontalPadding, vertical = pillVerticalPadding)
        ) {
            Text(
                text = displayedText,
                style = labelStyle,
                color = style.contentColor.copy(alpha = 0.82f),
                maxLines = 1,
                overflow = if (verticalMetadata) TextOverflow.Ellipsis else TextOverflow.Clip
            )
        }
    }
    // Badge labels use one line of ASCII text. Measure it with the pill's typography so
    // non-linear font scaling and rounding match the populated pill.
    Box(modifier.heightIn(min = modernAudioQualityPillHeight())) {
        if (verticalMetadata) {
            // Retain the lane without animating outgoing quality or its action into the next track.
            if (displayText != null) pill(displayText)
        } else AnimatedContent(
            targetState = displayText,
            transitionSpec = {
                fadeIn(
                    animationSpec = tween(ModernPlayerDefaults.SongTransitionDurationMillis)
                ).togetherWith(
                    fadeOut(animationSpec = tween(140))
                )
            },
            contentKey = { text -> text },
            label = "modernPlayerAudioQuality"
        ) { displayedText ->
            if (displayedText != null) pill(displayedText)
        }
    }
}
