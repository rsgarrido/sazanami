package io.github.rsgarrido.sazanami.ui.settings.editor

import androidx.annotation.StringRes
import androidx.compose.foundation.clickable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import io.github.rsgarrido.sazanami.R
import io.github.rsgarrido.sazanami.player.customization.DefaultPlayerElement
import io.github.rsgarrido.sazanami.ui.player.modern.DefaultPlayerArrangement
import io.github.rsgarrido.sazanami.ui.player.modern.DefaultPlayerConfigurationSnapshot
import io.github.rsgarrido.sazanami.ui.player.modern.ModernImmersiveTrackDetailsPlacement
import io.github.rsgarrido.sazanami.ui.settings.DefaultPlayerArtworkControls
import io.github.rsgarrido.sazanami.ui.settings.DefaultPlayerBackgroundControls
import io.github.rsgarrido.sazanami.ui.settings.DefaultPlayerPlaybackControls
import io.github.rsgarrido.sazanami.ui.settings.DefaultPlayerSeekbarControls
import io.github.rsgarrido.sazanami.ui.settings.DefaultPlayerSpacingControls
import io.github.rsgarrido.sazanami.ui.settings.DefaultPlayerTrackDetailsControls

internal enum class DefaultPlayerAppearanceGroup(val id: String, @get:StringRes val title: Int) {
    ARTWORK("artwork", R.string.modern_artwork),
    BACKGROUND("background", R.string.modern_background),
    SEEK_BAR("seekbar", R.string.modern_seekbar),
    PLAYBACK("playback", R.string.modern_playback_controls),
    TRACK_DETAILS("track_details", R.string.default_player_editor_section_metadata),
    SPACING("spacing", R.string.default_player_editor_appearance_spacing),
    SCREEN("screen", R.string.default_player_editor_appearance_screen)
}

@Composable
internal fun DefaultPlayerEditorAppearance(
    session: DefaultPlayerEditorSession,
    working: DefaultPlayerConfigurationSnapshot
) {
    val appearance = working.appearance
    Column {
        for (group in DefaultPlayerAppearanceGroup.entries) {
            AppearanceGroup(
                group = group,
                expanded = session.isAppearanceGroupExpanded(group),
                onToggle = { session.toggleAppearanceGroup(group) }
            ) {
                when (group) {
                    DefaultPlayerAppearanceGroup.ARTWORK -> {
                        if (!working.isVisible(DefaultPlayerElement.ARTWORK)) {
                            Text(
                                stringResource(R.string.default_player_editor_appearance_artwork_hidden),
                                Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        val previewChoice = session.previewArrangement
                        val placementHint = if (appearance.artwork.immersiveTrackDetailsPlacement ==
                            ModernImmersiveTrackDetailsPlacement.OVER_FADE) {
                            val profile = previewChoice.rememberProfile(working)
                            when {
                                profile.layout.arrangement != DefaultPlayerArrangement.Vertical -> null
                                !profile.plan.hasArtwork || !profile.plan.hasVisibleMetadataText ->
                                    R.string.default_player_editor_over_fade_visibility
                                !profile.plan.trackDetailsFollowArtwork -> R.string.default_player_editor_over_fade_order
                                profile.layout.immersiveTrackDetailsInset <= 0.dp ->
                                    R.string.default_player_editor_over_fade_fit
                                else -> R.string.default_player_editor_over_fade_help
                            }
                        } else null
                        DefaultPlayerArtworkControls(appearance, session::editAppearance, placementHint)
                    }
                    DefaultPlayerAppearanceGroup.BACKGROUND -> DefaultPlayerBackgroundControls(appearance, session::editAppearance)
                    DefaultPlayerAppearanceGroup.SEEK_BAR -> DefaultPlayerSeekbarControls(appearance, session::editAppearance)
                    DefaultPlayerAppearanceGroup.PLAYBACK -> DefaultPlayerPlaybackControls(appearance, session::editAppearance)
                    DefaultPlayerAppearanceGroup.TRACK_DETAILS -> DefaultPlayerTrackDetailsControls(appearance, session::editAppearance)
                    DefaultPlayerAppearanceGroup.SPACING -> DefaultPlayerSpacingControls(appearance, session::editAppearance)
                    DefaultPlayerAppearanceGroup.SCREEN -> {
                        Row(
                            Modifier.fillMaxWidth().heightIn(min = 48.dp)
                                .toggleable(appearance.showStatusBar, role = Role.Switch) { show ->
                                    session.editAppearance { it.copy(showStatusBar = show) }
                                }
                                .testTag("default_player_editor_show_status_bar")
                                .padding(vertical = 8.dp),
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text(stringResource(R.string.default_player_editor_show_status_bar),
                                    style = MaterialTheme.typography.bodyMedium)
                                Text(stringResource(R.string.default_player_editor_show_status_bar_description),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            Switch(checked = appearance.showStatusBar, onCheckedChange = null)
                        }
                    }
                }
            }
            HorizontalDivider()
        }
    }
    TextButton(onClick = session::resetAppearance, modifier = Modifier.testTag("default_player_editor_reset_appearance")) {
        Text(stringResource(R.string.default_player_editor_reset_appearance))
    }
}

@Composable
private fun AppearanceGroup(
    group: DefaultPlayerAppearanceGroup,
    expanded: Boolean,
    onToggle: () -> Unit,
    content: @Composable () -> Unit
) {
    val state = stringResource(
        if (expanded) R.string.default_player_editor_group_expanded else R.string.default_player_editor_group_collapsed
    )
    Row(
        Modifier.fillMaxWidth().heightIn(min = 48.dp)
            .clickable(
                onClickLabel = stringResource(
                    if (expanded) R.string.default_player_editor_collapse_group else R.string.default_player_editor_expand_group
                ),
                role = Role.Button,
                onClick = onToggle
            )
            .testTag("default_player_editor_appearance_group_${group.id}")
            .semantics {
                heading()
                stateDescription = state
            }
            .padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            stringResource(group.title),
            modifier = Modifier.weight(1f).padding(end = 8.dp),
            style = MaterialTheme.typography.titleMedium
        )
        Icon(if (expanded) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore, contentDescription = null)
    }
    if (expanded) content()
}
