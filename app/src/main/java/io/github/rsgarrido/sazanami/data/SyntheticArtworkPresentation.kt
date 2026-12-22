package io.github.rsgarrido.sazanami.data

import io.github.rsgarrido.sazanami.data.backup.SyntheticArtworkPolicy

/**
 * Whether this build displays the image of a saved artwork assignment. Synthetic images of a debug
 * build are not displayed by any other build ([SyntheticArtworkPolicy.PRESENTS_SYNTHETIC]): every
 * surface then shows what it would without the assignment. That is only about what is displayed;
 * the assignment itself is left as it is and stays listed where artwork is managed.
 */
internal fun AlbumArtworkAssignment.isPresentable(
    presentsSynthetic: Boolean = SyntheticArtworkPolicy.PRESENTS_SYNTHETIC
): Boolean = presentsSynthetic || provenance?.isSynthetic != true

/** As for album artwork. */
internal fun ArtistPictureAssignment.isPresentable(
    presentsSynthetic: Boolean = SyntheticArtworkPolicy.PRESENTS_SYNTHETIC
): Boolean = presentsSynthetic || provenance?.isSynthetic != true

/** The artist pictures of [this] list that this build displays, by artist key. */
internal fun List<ArtistPictureAssignment>.presentableByArtistKey(
    presentsSynthetic: Boolean = SyntheticArtworkPolicy.PRESENTS_SYNTHETIC
): Map<String, ArtistPictureAssignment> =
    filter { it.isPresentable(presentsSynthetic) }.associateBy(ArtistPictureAssignment::artistKey)
