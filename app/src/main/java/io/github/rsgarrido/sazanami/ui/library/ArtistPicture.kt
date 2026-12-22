package io.github.rsgarrido.sazanami.ui.library

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import coil.Coil
import coil.request.ImageRequest
import io.github.rsgarrido.sazanami.data.ArtistIdentity
import io.github.rsgarrido.sazanami.data.ArtistPictureAssignment
import io.github.rsgarrido.sazanami.data.LocalArtistArtwork
import io.github.rsgarrido.sazanami.data.backup.SyntheticArtworkPolicy
import io.github.rsgarrido.sazanami.data.isPresentable
import io.github.rsgarrido.sazanami.data.visual.VisualAssetIdentity
import io.github.rsgarrido.sazanami.data.visual.VisualAssetOwnerType
import io.github.rsgarrido.sazanami.data.visual.VisualAssetStore
import io.github.rsgarrido.sazanami.data.visual.VisualAssetVariant
import io.github.rsgarrido.sazanami.data.visual.requestPolicy
import io.github.rsgarrido.sazanami.ui.AppShellIcons

@Immutable
data class ArtistPictureUiEnvironment(
    val assignments: Map<String, ArtistPictureAssignment> = emptyMap(),
    val localArtwork: Map<String, LocalArtistArtwork> = emptyMap(),
    val onChoosePicture: (ArtistIdentity) -> Unit = {},
    val onRemovePicture: (ArtistIdentity) -> Unit = {},
    /** Decided by the build type; only tests pass another value. */
    val presentsSynthetic: Boolean = SyntheticArtworkPolicy.PRESENTS_SYNTHETIC
) {
    /**
     * The assignment whose picture is displayed for [artistKey]. [assignments] stays complete for
     * managing pictures: a synthetic one that this build does not display can still be removed.
     */
    internal fun displayedAssignment(artistKey: String): ArtistPictureAssignment? =
        assignments[artistKey]?.takeIf { it.isPresentable(presentsSynthetic) }

    /** Whether [artistKey] has a picture to display, other than its album artwork. */
    internal fun hasDisplayedPicture(artistKey: String): Boolean =
        displayedAssignment(artistKey) != null || artistKey in localArtwork
}

val LocalArtistPictureUi = staticCompositionLocalOf { ArtistPictureUiEnvironment() }

@Composable
fun ArtistPicture(
    identity: ArtistIdentity,
    fallbackModel: Any?,
    contentDescription: String,
    modifier: Modifier = Modifier,
    variant: VisualAssetVariant = VisualAssetVariant.THUMBNAIL,
    unresolvedFallbackArtwork: Boolean = false,
    neutralWhileLoading: Boolean = false
) {
    val context = LocalContext.current
    val assignment = LocalArtistPictureUi.current.displayedAssignment(identity.key)
    val localArtwork = LocalArtistPictureUi.current.localArtwork[identity.key]
    val assetIdentity = remember(identity.key, assignment?.assetReference) {
        assignment?.let {
            VisualAssetIdentity(
                ownerType = VisualAssetOwnerType.ARTIST_IMAGE,
                ownerKey = identity.key,
                revision = it.assetReference
            )
        }
    }
    val store = remember(context) { VisualAssetStore(context) }
    val managedFile = remember(identity.key, assignment?.assetReference, variant) {
        assignment?.let {
            store.file(
                ownerType = VisualAssetOwnerType.ARTIST_IMAGE,
                ownerKey = identity.key,
                reference = it.assetReference,
                variant = variant
            )
        }
    }
    val displayFile = remember(identity.key, assignment?.assetReference) {
        assignment?.let {
            store.file(
                ownerType = VisualAssetOwnerType.ARTIST_IMAGE,
                ownerKey = identity.key,
                reference = it.assetReference,
                variant = VisualAssetVariant.DISPLAY
            )
        }
    }
    val model = preferredArtistPictureModel(managedFile, localArtwork?.uri, fallbackModel)
    val modelIdentity = if (managedFile == null && localArtwork != null && localArtwork.uri == model) {
        "${localArtwork.uri}:${localArtwork.revision}"
    } else model?.toString()
    val fallbackRequestPolicy = remember(identity.key, modelIdentity, assetIdentity, variant) {
        if (managedFile == null) {
            libraryArtworkRequestPolicy(
                ownerType = LibraryArtworkOwnerType.ARTIST_FALLBACK,
                ownerKey = identity.key,
                modelIdentity = modelIdentity,
                variant = variant
            )
        } else {
            null
        }
    }
    val request = remember(model, assetIdentity, fallbackRequestPolicy, variant) {
        if (model == null) null else ImageRequest.Builder(context)
            .data(model)
            .apply {
                if (managedFile != null) {
                    assetIdentity?.requestPolicy(variant)?.let { policy ->
                        memoryCacheKey(policy.cacheKey)
                        diskCacheKey(policy.cacheKey)
                        policy.placeholderMemoryCacheKey?.let(::placeholderMemoryCacheKey)
                    }
                } else {
                    fallbackRequestPolicy?.let { policy ->
                        memoryCacheKey(policy.cacheKey)
                        if (localArtwork?.uri == model) diskCacheKey(policy.cacheKey)
                        policy.placeholderMemoryCacheKey?.let(::placeholderMemoryCacheKey)
                    }
                }
            }
            .crossfade(false)
            .build()
    }

    ArtistDisplayPrefetchEffect(
        model = displayFile,
        identity = assetIdentity,
        enabled = variant == VisualAssetVariant.THUMBNAIL
    )

    LibraryArtworkImage(
        model = request,
        unresolvedNull = managedFile == null && localArtwork == null && unresolvedFallbackArtwork,
        contentDescription = if (model != null) contentDescription else null,
        modifier = modifier,
        neutralWhileLoading = neutralWhileLoading
    ) {
        Icon(
            imageVector = AppShellIcons.AlbumStack,
            contentDescription = if (model == null) contentDescription else null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier
                .align(Alignment.Center)
                .fillMaxSize(0.42f)
        )
    }
}

internal fun preferredArtistPictureModel(
    managedModel: Any?, localModel: Any?, fallbackModel: Any?
): Any? = managedModel ?: localModel ?: fallbackModel

@Composable
private fun ArtistDisplayPrefetchEffect(
    model: Any?,
    identity: VisualAssetIdentity?,
    enabled: Boolean
) {
    val context = LocalContext.current
    DisposableEffect(model, identity, enabled) {
        val disposable = if (enabled && model != null && identity != null) {
            val policy = identity.requestPolicy(VisualAssetVariant.DISPLAY)
            Coil.imageLoader(context).enqueue(
                ImageRequest.Builder(context)
                    .data(model)
                    .size(1024)
                    .memoryCacheKey(policy.cacheKey)
                    .diskCacheKey(policy.cacheKey)
                    .crossfade(false)
                    .build()
            )
        } else {
            null
        }
        onDispose { disposable?.dispose() }
    }
}
