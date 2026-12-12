package io.github.rsgarrido.sazanami.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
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
import androidx.compose.material3.OutlinedButton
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
import io.github.rsgarrido.sazanami.R
import io.github.rsgarrido.sazanami.mediaaccess.MediaAccessState
import io.github.rsgarrido.sazanami.mediaaccess.PermissionAccess

@Composable
internal fun LibraryStartupScreen(
    mediaAccessState: MediaAccessState,
    initialLibraryReady: Boolean,
    folderArtworkOnboardingComplete: Boolean,
    onRequestAudioAccess: () -> Unit,
    onOpenAppSettings: () -> Unit,
    onChooseFolderArtwork: () -> Unit,
    onSkipFolderArtwork: () -> Unit,
    modifier: Modifier = Modifier
) {
    if (!mediaAccessState.hasAudioAccess) {
        MusicAccessWelcome(
            audioAccess = mediaAccessState.audioAccess,
            onRequestAudioAccess = onRequestAudioAccess,
            onOpenAppSettings = onOpenAppSettings,
            modifier = modifier
        )
        return
    }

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

        when {
            !initialLibraryReady -> {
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

            !folderArtworkOnboardingComplete -> {
                Text(
                    text = stringResource(R.string.startup_optional_folder_artwork),
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.SemiBold
                )
                Spacer(Modifier.size(10.dp))
                Text(
                    text = stringResource(R.string.startup_folder_artwork_explanation),
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.size(22.dp))
                Button(onClick = onChooseFolderArtwork) {
                    Text(stringResource(R.string.startup_allow_folder_artwork))
                }
                Spacer(Modifier.size(10.dp))
                OutlinedButton(onClick = onSkipFolderArtwork) { Text(stringResource(R.string.folder_selection_not_now)) }
            }
        }
    }
}

@Composable
private fun MusicAccessWelcome(
    audioAccess: PermissionAccess,
    onRequestAudioAccess: () -> Unit,
    onOpenAppSettings: () -> Unit,
    modifier: Modifier = Modifier
) {
    val explanation = when (audioAccess) {
        PermissionAccess.DENIED -> R.string.startup_audio_denied
        PermissionAccess.PERMANENTLY_DENIED -> R.string.startup_audio_settings
        else -> R.string.startup_audio_explanation
    }
    val actionLabel = when (audioAccess) {
        PermissionAccess.DENIED -> R.string.startup_retry_music_access
        PermissionAccess.PERMANENTLY_DENIED -> R.string.settings_open_app_settings
        else -> R.string.startup_grant_music_access
    }
    val onAction = if (audioAccess == PermissionAccess.PERMANENTLY_DENIED) {
        onOpenAppSettings
    } else {
        onRequestAudioAccess
    }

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
            verticalArrangement = Arrangement.Center
        ) {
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
}
