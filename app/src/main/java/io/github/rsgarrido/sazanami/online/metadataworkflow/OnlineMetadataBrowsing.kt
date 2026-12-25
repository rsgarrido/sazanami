package io.github.rsgarrido.sazanami.online.metadataworkflow

import io.github.rsgarrido.sazanami.online.catalog.MusicBrainzId
import io.github.rsgarrido.sazanami.online.metadatasearch.OnlineMetadataSearchController
import io.github.rsgarrido.sazanami.online.metadatasearch.OnlineMetadataStep

/** Choosing the recording that is already chosen returns to its releases instead of asking again. */
internal fun OnlineMetadataSearchController.chooseRecording(recording: MusicBrainzId) {
    val current = state.value
    if (current.selectedRecording?.candidate?.recording?.id == recording && current.releases.isAnswered) clearRelease() else selectRecording(recording)
}

/** Likewise for the tracks of the release that is already chosen. */
internal fun OnlineMetadataSearchController.chooseRelease(release: MusicBrainzId) {
    val current = state.value
    if (current.selectedRelease?.release?.id == release && current.tracks.isAnswered) clearTrack() else selectRelease(release)
}

/** On its way, or here. */
private val OnlineMetadataStep<*>.isAnswered: Boolean
    get() = this is OnlineMetadataStep.Running || this is OnlineMetadataStep.Done
