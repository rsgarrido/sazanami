package io.github.rsgarrido.sazanami.ui.tageditor

import android.R as AndroidR
import android.net.Uri
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import io.github.rsgarrido.sazanami.R
import io.github.rsgarrido.sazanami.data.EditableSongTags
import io.github.rsgarrido.sazanami.data.EditableMetadataField
import io.github.rsgarrido.sazanami.data.Song
import io.github.rsgarrido.sazanami.data.isValidMetadataBpm

internal const val TagEditorCancelTag = "metadata_editor_cancel"
internal const val TagEditorSaveTag = "metadata_editor_save"
internal const val TagEditorDoneTag = "metadata_editor_done"

@Composable
fun TagEditorScreen(
    song: Song,
    initialTags: EditableSongTags,
    currentTags: EditableSongTags,
    onTagsChanged: (EditableSongTags) -> Unit,
    isAdvancedMetadataExpanded: Boolean,
    onAdvancedMetadataExpandedChanged: (Boolean) -> Unit,
    selectedArtworkUri: Uri?,
    isSaving: Boolean,
    unsupportedMessage: String?,
    isCurrentSong: Boolean,
    onBackClick: () -> Unit,
    onChangeArtworkClick: () -> Unit,
    onSaveClick: () -> Unit,
    modifier: Modifier = Modifier,
    /** The file is no longer the one [initialTags] were read from: nothing is saved until it is reloaded. */
    isStale: Boolean = false,
    isArtworkChoiceLost: Boolean = false,
    onReloadClick: () -> Unit = {},
    /** [initialTags] hold metadata just written to the file, and nothing was changed since: there is nothing to save or cancel. */
    showsAppliedMetadata: Boolean = false,
    /** Other ways to fill in the fields below, given whether these can be edited; nothing where there are none. */
    fieldSources: @Composable (enabled: Boolean) -> Unit = {}
) {
    val hasUnsavedTagChanges = currentTags != initialTags

    val artworkPreviewUri = selectedArtworkUri ?: song.albumArtUri

    val titleError = currentTags.title.trim().isBlank()
    val artistError = currentTags.artist.trim().isBlank()
    val albumError = currentTags.album.trim().isBlank()
    val bpmError = hasInvalidChangedBpm(
        originalBpm = initialTags.bpm,
        editedBpm = currentTags.bpm
    )

    val hasValidationError = titleError || artistError || albumError || bpmError
    val canEditFields = !isSaving && unsupportedMessage == null
    val canSave =
        canEditFields &&
                !isStale &&
                !hasValidationError &&
                (hasUnsavedTagChanges || selectedArtworkUri != null)

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(
                onClick = onBackClick,
                enabled = !isSaving
            ) {
                Icon(
                    imageVector = Icons.Filled.ArrowBack,
                    contentDescription = stringResource(R.string.metadata_back)
                )
            }

            Text(
                text = stringResource(R.string.metadata_edit_tags),
                style = MaterialTheme.typography.headlineSmall
            )
        }

        if (isStale) {
            Spacer(modifier = Modifier.height(16.dp))
            ChangedFileCard(
                message = stringResource(R.string.metadata_file_changed_reload_body),
                onReload = onReloadClick,
                enabled = !isSaving
            )
        }

        if (showsAppliedMetadata) {
            Spacer(modifier = Modifier.height(16.dp))
            AppliedMetadataCard()
        }

        Spacer(modifier = Modifier.height(16.dp))

        Row(
            verticalAlignment = Alignment.CenterVertically
        ) {
            AsyncImage(
                model = artworkPreviewUri,
                contentDescription = stringResource(R.string.metadata_artwork_for_song, song.title),
                modifier = Modifier
                    .size(96.dp)
                    .clip(RoundedCornerShape(16.dp)),
                contentScale = ContentScale.Crop,
                error = painterResource(AndroidR.drawable.ic_media_play),
                placeholder = painterResource(AndroidR.drawable.ic_media_play)
            )

            Spacer(modifier = Modifier.width(16.dp))

            Column(
                modifier = Modifier.weight(1f)
            ) {
                Text(
                    text = song.title.ifBlank { stringResource(R.string.metadata_unknown_title) },
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 2
                )

                Spacer(modifier = Modifier.height(4.dp))

                Text(
                    text = song.artist.ifBlank { stringResource(R.string.metadata_unknown_artist) },
                    style = MaterialTheme.typography.bodyMedium,
                    maxLines = 1,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                Spacer(modifier = Modifier.height(12.dp))

                OutlinedButton(
                    onClick = onChangeArtworkClick,
                    enabled = canEditFields
                ) {
                    Text(
                        text = stringResource(if (selectedArtworkUri == null)
                            R.string.metadata_change_artwork else R.string.metadata_choose_different_artwork)
                    )
                }
            }
        }

        if (selectedArtworkUri != null) {
            Spacer(modifier = Modifier.height(8.dp))

            Text(
                text = stringResource(R.string.metadata_new_artwork_selected),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }

        if (isArtworkChoiceLost) {
            Spacer(modifier = Modifier.height(8.dp))
            ArtworkChoiceLostNote()
        }

        Spacer(modifier = Modifier.height(12.dp))

        Text(
            text = song.filePath,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )

        if (unsupportedMessage != null) {
            Spacer(modifier = Modifier.height(16.dp))

            Text(
                text = unsupportedMessage,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.error
            )
        }

        if (isCurrentSong) {
            Spacer(modifier = Modifier.height(16.dp))

            Text(
                text = stringResource(R.string.metadata_current_song_warning),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }

        fieldSources(canEditFields)

        Spacer(modifier = Modifier.height(24.dp))

        OutlinedTextField(
            value = currentTags.title,
            onValueChange = { value ->
                onTagsChanged(currentTags.copy(title = value))
            },
            label = {
                Text(text = stringResource(R.string.metadata_title))
            },
            singleLine = true,
            enabled = canEditFields,
            isError = titleError,
            supportingText = {
                if (titleError) {
                    Text(text = stringResource(R.string.metadata_title_required))
                }
            },
            modifier = Modifier.fillMaxWidth()
        )

        Spacer(modifier = Modifier.height(12.dp))

        OutlinedTextField(
            value = currentTags.artist,
            onValueChange = { value ->
                onTagsChanged(currentTags.copy(artist = value))
            },
            label = {
                Text(text = stringResource(R.string.metadata_artist))
            },
            singleLine = true,
            enabled = canEditFields,
            isError = artistError,
            supportingText = {
                if (artistError) {
                    Text(text = stringResource(R.string.metadata_artist_required))
                } else {
                    Text(text = stringResource(R.string.metadata_multi_value_help))
                }
            },
            modifier = Modifier.fillMaxWidth()
        )

        Spacer(modifier = Modifier.height(12.dp))

        OutlinedTextField(
            value = currentTags.album,
            onValueChange = { value ->
                onTagsChanged(currentTags.copy(album = value))
            },
            label = {
                Text(text = stringResource(R.string.metadata_album))
            },
            singleLine = true,
            enabled = canEditFields,
            isError = albumError,
            supportingText = {
                if (albumError) {
                    Text(text = stringResource(R.string.metadata_album_required))
                }
            },
            modifier = Modifier.fillMaxWidth()
        )

        Spacer(modifier = Modifier.height(12.dp))

        OutlinedTextField(
            value = currentTags.trackNumber,
            onValueChange = { value ->
                onTagsChanged(currentTags.copy(trackNumber = value))
            },
            label = {
                Text(text = stringResource(R.string.metadata_track_number))
            },
            singleLine = true,
            enabled = canEditFields,
            keyboardOptions = KeyboardOptions(
                keyboardType = KeyboardType.Number
            ),
            modifier = Modifier.fillMaxWidth()
        )

        Spacer(modifier = Modifier.height(12.dp))

        OutlinedTextField(
            value = currentTags.year,
            onValueChange = { value ->
                onTagsChanged(currentTags.copy(year = value))
            },
            label = {
                Text(text = stringResource(R.string.metadata_date_year))
            },
            singleLine = true,
            enabled = canEditFields,
            keyboardOptions = KeyboardOptions(
                keyboardType = KeyboardType.Text
            ),
            modifier = Modifier.fillMaxWidth()
        )

        Spacer(modifier = Modifier.height(20.dp))

        OutlinedButton(
            onClick = {
                onAdvancedMetadataExpandedChanged(!isAdvancedMetadataExpanded)
            },
            enabled = !isSaving,
            modifier = Modifier.fillMaxWidth()
        ) {
            Text(
                text = stringResource(R.string.metadata_advanced),
                modifier = Modifier.weight(1f)
            )
            Icon(
                imageVector = if (isAdvancedMetadataExpanded) {
                    Icons.Filled.KeyboardArrowUp
                } else {
                    Icons.Filled.KeyboardArrowDown
                },
                contentDescription = stringResource(if (isAdvancedMetadataExpanded)
                    R.string.metadata_collapse_advanced else R.string.metadata_expand_advanced)
            )
        }

        if (isAdvancedMetadataExpanded) {
            Spacer(modifier = Modifier.height(16.dp))

            AdvancedMetadataFields(
                tags = currentTags,
                canEditFields = canEditFields,
                bpmError = bpmError,
                onTagsChanged = onTagsChanged
            )
        }

        Spacer(modifier = Modifier.height(24.dp))

        if (showsAppliedMetadata) {
            Button(
                onClick = onBackClick,
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag(TagEditorDoneTag)
            ) {
                Text(text = stringResource(R.string.metadata_done))
            }
        } else Row {
            OutlinedButton(
                onClick = onBackClick,
                enabled = !isSaving,
                modifier = Modifier.weight(1f).testTag(TagEditorCancelTag)
            ) {
                Text(text = stringResource(R.string.metadata_cancel))
            }

            Spacer(modifier = Modifier.width(12.dp))

            Button(
                onClick = onSaveClick,
                enabled = canSave,
                modifier = Modifier.weight(1f).testTag(TagEditorSaveTag)
            ) {
                if (isSaving) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(18.dp),
                        strokeWidth = 2.dp
                    )

                    Spacer(modifier = Modifier.width(8.dp))

                    Text(text = stringResource(R.string.metadata_saving))
                } else {
                    Text(text = stringResource(R.string.metadata_save))
                }
            }
        }
    }
}

@Composable
private fun AdvancedMetadataFields(
    tags: EditableSongTags,
    canEditFields: Boolean,
    bpmError: Boolean,
    onTagsChanged: (EditableSongTags) -> Unit
) {
    AdvancedMetadataTextField(
        value = tags.albumArtist,
        onValueChange = { onTagsChanged(tags.copy(albumArtist = it)) },
        label = stringResource(R.string.metadata_album_artist),
        field = EditableMetadataField.ALBUM_ARTIST,
        tags = tags,
        canEditFields = canEditFields,
        supportingMessage = stringResource(R.string.metadata_multi_value_help)
    )

    Spacer(modifier = Modifier.height(12.dp))

    Row(modifier = Modifier.fillMaxWidth()) {
        AdvancedMetadataTextField(
            value = tags.trackTotal,
            onValueChange = { onTagsChanged(tags.copy(trackTotal = it)) },
            label = stringResource(R.string.metadata_track_total),
            field = EditableMetadataField.TRACK_TOTAL,
            tags = tags,
            canEditFields = canEditFields,
            keyboardType = KeyboardType.Number,
            modifier = Modifier.weight(1f)
        )

        Spacer(modifier = Modifier.width(12.dp))

        AdvancedMetadataTextField(
            value = tags.discNumber,
            onValueChange = { onTagsChanged(tags.copy(discNumber = it)) },
            label = stringResource(R.string.metadata_disc_number),
            field = EditableMetadataField.DISC_NUMBER,
            tags = tags,
            canEditFields = canEditFields,
            keyboardType = KeyboardType.Number,
            modifier = Modifier.weight(1f)
        )
    }

    Spacer(modifier = Modifier.height(12.dp))

    AdvancedMetadataTextField(
        value = tags.discTotal,
        onValueChange = { onTagsChanged(tags.copy(discTotal = it)) },
        label = stringResource(R.string.metadata_disc_total),
        field = EditableMetadataField.DISC_TOTAL,
        tags = tags,
        canEditFields = canEditFields,
        keyboardType = KeyboardType.Number
    )

    Spacer(modifier = Modifier.height(12.dp))

    AdvancedMetadataTextField(
        value = tags.genre,
        onValueChange = { onTagsChanged(tags.copy(genre = it)) },
        label = stringResource(R.string.metadata_genre),
        field = EditableMetadataField.GENRE,
        tags = tags,
        canEditFields = canEditFields,
        supportingMessage = stringResource(R.string.metadata_multi_value_help)
    )

    Spacer(modifier = Modifier.height(12.dp))

    AdvancedMetadataTextField(
        value = tags.composer,
        onValueChange = { onTagsChanged(tags.copy(composer = it)) },
        label = stringResource(R.string.metadata_composer),
        field = EditableMetadataField.COMPOSER,
        tags = tags,
        canEditFields = canEditFields,
        supportingMessage = stringResource(R.string.metadata_multi_value_help)
    )

    Spacer(modifier = Modifier.height(12.dp))

    AdvancedMetadataTextField(
        value = tags.comment,
        onValueChange = { onTagsChanged(tags.copy(comment = it)) },
        label = stringResource(R.string.metadata_comment),
        field = EditableMetadataField.COMMENT,
        tags = tags,
        canEditFields = canEditFields,
        singleLine = false,
        minLines = 3
    )

    Spacer(modifier = Modifier.height(12.dp))

    AdvancedMetadataTextField(
        value = tags.publisher,
        onValueChange = { onTagsChanged(tags.copy(publisher = it)) },
        label = stringResource(R.string.metadata_publisher),
        field = EditableMetadataField.PUBLISHER,
        tags = tags,
        canEditFields = canEditFields
    )

    Spacer(modifier = Modifier.height(12.dp))

    AdvancedMetadataTextField(
        value = tags.copyright,
        onValueChange = { onTagsChanged(tags.copy(copyright = it)) },
        label = stringResource(R.string.metadata_copyright),
        field = EditableMetadataField.COPYRIGHT,
        tags = tags,
        canEditFields = canEditFields
    )

    Spacer(modifier = Modifier.height(12.dp))

    AdvancedMetadataTextField(
        value = tags.bpm,
        onValueChange = { onTagsChanged(tags.copy(bpm = it)) },
        label = stringResource(R.string.metadata_bpm),
        field = EditableMetadataField.BPM,
        tags = tags,
        canEditFields = canEditFields,
        keyboardType = KeyboardType.Number,
        isError = bpmError,
        supportingMessage = if (bpmError) stringResource(R.string.metadata_bpm_error) else null
    )
}

@Composable
private fun AdvancedMetadataTextField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    field: EditableMetadataField,
    tags: EditableSongTags,
    canEditFields: Boolean,
    modifier: Modifier = Modifier.fillMaxWidth(),
    keyboardType: KeyboardType = KeyboardType.Text,
    singleLine: Boolean = true,
    minLines: Int = 1,
    isError: Boolean = false,
    supportingMessage: String? = null
) {
    val isSupported = tags.capabilities.supports(field)
    val message = if (isSupported) supportingMessage
        else stringResource(R.string.metadata_unsupported_field)

    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        label = { Text(text = label) },
        enabled = canEditFields && isSupported,
        singleLine = singleLine,
        minLines = minLines,
        isError = isError,
        keyboardOptions = KeyboardOptions(keyboardType = keyboardType),
        supportingText = message?.let { text ->
            { Text(text = text) }
        },
        modifier = modifier
    )
}

internal fun isValidEditableBpm(value: String): Boolean {
    return value.isValidMetadataBpm()
}

internal fun hasInvalidChangedBpm(originalBpm: String, editedBpm: String): Boolean {
    return originalBpm.trim() != editedBpm.trim() && !isValidEditableBpm(editedBpm)
}
