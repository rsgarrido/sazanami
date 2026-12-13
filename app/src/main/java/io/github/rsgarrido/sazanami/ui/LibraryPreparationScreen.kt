package io.github.rsgarrido.sazanami.ui

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import io.github.rsgarrido.sazanami.R
import kotlin.math.PI
import kotlin.math.sin

@Composable
internal fun LibraryPreparationScreen(animateWaveform: Boolean, modifier: Modifier = Modifier) {
    CenteredStartupContent(modifier) {
        Image(
            painter = painterResource(R.drawable.sazanami_about_icon),
            contentDescription = null,
            modifier = Modifier.size(64.dp)
        )
        Spacer(Modifier.size(20.dp))
        Text(
            text = stringResource(R.string.startup_getting_music_ready),
            modifier = Modifier.semantics { heading() },
            style = MaterialTheme.typography.headlineSmall,
            textAlign = TextAlign.Center
        )
        Spacer(Modifier.size(16.dp))
        PreparationWaveform(animateWaveform)
        Spacer(Modifier.size(12.dp))
        Text(
            text = stringResource(R.string.onboarding_music_preparing),
            modifier = Modifier.semantics {
                liveRegion = LiveRegionMode.Polite
                progressBarRangeInfo = ProgressBarRangeInfo.Indeterminate
            },
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center
        )
    }
}

private val WaveformHeights = floatArrayOf(0.34f, 0.58f, 0.82f, 1f, 0.82f, 0.58f, 0.34f)

@Composable
private fun PreparationWaveform(animate: Boolean) {
    val phase = if (animate) {
        rememberInfiniteTransition(label = "Preparation waveform").animateFloat(
            initialValue = 0f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(tween(durationMillis = 1400, easing = LinearEasing)),
            label = "Waveform phase"
        )
    } else {
        null
    }
    val color = MaterialTheme.colorScheme.primary
    Canvas(
        Modifier.size(width = 88.dp, height = 36.dp)
            .testTag(if (animate) "preparation_waveform_animated" else "preparation_waveform_static")
    ) {
        // Read the animated state only in the draw pass to keep composition and layout stable.
        val cycle = phase?.value
        val barWidth = size.width / (WaveformHeights.size * 2 - 1)
        WaveformHeights.forEachIndexed { index, fraction ->
            val amplitude = if (cycle == null) 1f else {
                0.78f + 0.22f * sin((cycle - index * 0.12) * 2 * PI).toFloat()
            }
            val height = size.height * fraction * amplitude
            drawRoundRect(
                color = color,
                topLeft = Offset(index * barWidth * 2, (size.height - height) / 2),
                size = Size(barWidth, height),
                cornerRadius = CornerRadius(barWidth / 2)
            )
        }
    }
}
