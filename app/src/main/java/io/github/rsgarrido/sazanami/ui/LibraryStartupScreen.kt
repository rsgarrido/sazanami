package io.github.rsgarrido.sazanami.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.currentStateAsState
import io.github.rsgarrido.sazanami.R
import io.github.rsgarrido.sazanami.mediaaccess.MediaAccessState
import io.github.rsgarrido.sazanami.mediaaccess.PermissionAccess
import io.github.rsgarrido.sazanami.ui.player.rememberArtworkViewerMotionPolicy

@Composable
internal fun LibraryStartupScreen(
    stage: LibraryStartupStage,
    mediaAccessState: MediaAccessState,
    onRequestAudioAccess: () -> Unit,
    onOpenAppSettings: () -> Unit,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier
) {
    when (stage) {
        LibraryStartupStage.PERMISSION -> MusicAccessWelcome(
            mediaAccessState, onRequestAudioAccess, onOpenAppSettings, modifier
        )
        LibraryStartupStage.FOLDER_DISCOVERY_ERROR, LibraryStartupStage.LIBRARY_ERROR -> {
            StartupFailureScreen(
                discoveryFailed = stage == LibraryStartupStage.FOLDER_DISCOVERY_ERROR,
                onRetry = onRetry,
                modifier = modifier
            )
        }
        LibraryStartupStage.PREPARING_LIBRARY -> {
            val lifecycleState = LocalLifecycleOwner.current.lifecycle.currentStateAsState().value
            val motion = rememberArtworkViewerMotionPolicy()
            LibraryPreparationScreen(
                animateWaveform = lifecycleState.isAtLeast(Lifecycle.State.STARTED) &&
                    motion.animationsEnabled && !motion.touchExploration,
                modifier = modifier
            )
        }
        LibraryStartupStage.LIBRARY_LOADING -> ConfiguredLibraryLoading(modifier)
        LibraryStartupStage.FOLDER_SELECTION, LibraryStartupStage.COMPLETE -> Unit
    }
}

@Composable
private fun ConfiguredLibraryLoading(modifier: Modifier) {
    Column(
        modifier = modifier
            .fillMaxSize()
            .statusBarsPadding()
            .navigationBarsPadding()
            .padding(horizontal = 30.dp, vertical = 40.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Text(
            text = stringResource(R.string.app_name),
            style = MaterialTheme.typography.headlineLarge,
            fontWeight = FontWeight.Bold
        )
        Spacer(Modifier.size(24.dp))

        CircularProgressIndicator()
        Spacer(Modifier.size(18.dp))
        Text(
            text = stringResource(R.string.startup_finding_music),
            style = MaterialTheme.typography.titleMedium
        )
        Spacer(Modifier.size(6.dp))
        Text(
            text = stringResource(R.string.startup_index_explanation),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@Composable
private fun StartupFailureScreen(discoveryFailed: Boolean, onRetry: () -> Unit, modifier: Modifier) {
    val headingText = if (discoveryFailed) R.string.startup_discovery_failed else R.string.startup_preparation_failed
    CenteredStartupContent(modifier) {
        Text(
            text = stringResource(headingText),
            modifier = Modifier.semantics { heading() },
            style = MaterialTheme.typography.headlineSmall,
            textAlign = TextAlign.Center
        )
        Spacer(Modifier.size(20.dp))
        Button(onClick = onRetry, modifier = Modifier.heightIn(min = 48.dp)) {
            Text(stringResource(R.string.startup_try_again))
        }
    }
}

@Composable
private fun MusicAccessWelcome(
    access: MediaAccessState,
    onRequestAudioAccess: () -> Unit,
    onOpenAppSettings: () -> Unit,
    modifier: Modifier = Modifier
) {
    val audioAccess = access.audioAccess
    val explanation = when {
        audioAccess == PermissionAccess.PERMANENTLY_DENIED -> R.string.startup_audio_settings
        access.audioPermissionWasGranted -> R.string.startup_audio_revoked
        audioAccess == PermissionAccess.DENIED -> R.string.startup_audio_denied
        else -> R.string.startup_audio_explanation
    }
    val actionLabel = when (audioAccess) {
        PermissionAccess.DENIED -> R.string.startup_try_again
        PermissionAccess.PERMANENTLY_DENIED -> R.string.settings_open_app_settings
        else -> R.string.startup_grant_music_access
    }
    val onAction = if (audioAccess == PermissionAccess.PERMANENTLY_DENIED) {
        onOpenAppSettings
    } else {
        onRequestAudioAccess
    }

    CenteredStartupContent(modifier) {
        Image(
            painter = painterResource(R.drawable.sazanami_about_icon),
            contentDescription = null,
            modifier = Modifier.size(72.dp)
        )
        Spacer(Modifier.size(12.dp))
        Text(
            text = stringResource(R.string.app_name),
            modifier = Modifier.semantics { heading() },
            style = MaterialTheme.typography.headlineLarge,
            fontWeight = FontWeight.Bold,
            textAlign = TextAlign.Center
        )
        Text(
            text = stringResource(R.string.startup_tagline),
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center
        )
        Spacer(Modifier.size(22.dp))
        Text(
            text = stringResource(explanation),
            style = MaterialTheme.typography.bodyLarge,
            textAlign = TextAlign.Center
        )
        Spacer(Modifier.size(6.dp))
        Text(
            text = stringResource(R.string.startup_audio_privacy),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center
        )
        Spacer(Modifier.size(20.dp))
        Button(onClick = onAction, modifier = Modifier.heightIn(min = 48.dp)) {
            Text(text = stringResource(actionLabel), textAlign = TextAlign.Center)
        }
    }
}

@Composable
internal fun CenteredStartupContent(modifier: Modifier, content: @Composable ColumnScope.() -> Unit) {
    BoxWithConstraints(modifier.fillMaxSize().safeDrawingPadding()) {
        Column(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .widthIn(max = 440.dp)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .heightIn(min = maxHeight)
                .padding(horizontal = 24.dp, vertical = 20.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
            content = content
        )
    }
}
