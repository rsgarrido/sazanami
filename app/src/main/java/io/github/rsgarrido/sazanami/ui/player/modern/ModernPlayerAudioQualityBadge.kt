package io.github.rsgarrido.sazanami.ui.player.modern

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.res.stringResource
import io.github.rsgarrido.sazanami.R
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.rsgarrido.sazanami.player.audioquality.AudioQualityInfo
import io.github.rsgarrido.sazanami.player.audioquality.toDisplayText
import java.util.Locale

@Composable
internal fun ModernPlayerAudioQualityBadge(
    audioQualityInfo: AudioQualityInfo?,
    style: ModernPlayerStyle,
    modifier: Modifier = Modifier,
    onTrackInfoClick: (() -> Unit)? = null
) {
    val locale = LocalConfiguration.current.locales[0] ?: Locale.ROOT
    val displayText = audioQualityInfo?.toDisplayText(locale)
    val badgeShape = RoundedCornerShape(percent = 50)
    val verticalPadding = 5.dp
    val labelStyle = MaterialTheme.typography.labelSmall.copy(
        fontSize = 10.sp,
        fontWeight = FontWeight.SemiBold,
        letterSpacing = 0.15.sp
    )
    // Badge labels use one line of ASCII text. Measure it with the pill's typography so
    // non-linear font scaling and rounding match the populated pill.
    val lineHeightPx = rememberTextMeasurer().measure("0", style = labelStyle, maxLines = 1).size.height
    val reservedHeight = with(LocalDensity.current) {
        val measured = (lineHeightPx + 2 * verticalPadding.roundToPx()).toDp()
        maxOf(measured, labelStyle.lineHeight.toDp() + verticalPadding * 2)
    }

    Box(modifier.heightIn(min = reservedHeight)) {
        AnimatedContent(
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
            if (displayedText != null) {
                Box(
                    modifier = Modifier
                        .background(
                            color = style.contentColor.copy(alpha = 0.10f),
                            shape = badgeShape
                        )
                        .border(
                            width = 1.dp,
                            color = style.contentColor.copy(alpha = 0.14f),
                            shape = badgeShape
                        )
                        .then(if (onTrackInfoClick != null && displayedText == displayText) {
                            Modifier.clickable(
                                role = Role.Button,
                                onClickLabel = stringResource(R.string.player_open_track_information),
                                onClick = onTrackInfoClick
                            )
                        } else Modifier)
                        .padding(horizontal = 10.dp, vertical = verticalPadding)
                ) {
                    Text(
                        text = displayedText,
                        style = labelStyle,
                        color = style.contentColor.copy(alpha = 0.82f),
                        maxLines = 1
                    )
                }
            }
        }
    }
}
