package io.github.rsgarrido.sazanami.ui.player.modern

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import coil.imageLoader
import coil.request.ImageRequest
import coil.size.Precision
import io.github.rsgarrido.sazanami.data.Song
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

internal const val MODERN_MINI_ARTWORK_REFERENCE_DP = 52f
internal const val MAX_MODERN_ARTWORK_PRELOAD_TARGET_PX = 2_048
internal const val MAX_MODERN_ARTWORK_PRELOAD_COUNT = 3

internal data class ModernArtworkPreloadPolicy(
    val targetSizePx: Int?,
    val exactSize: Boolean
)

internal fun modernArtworkPreloadPolicy(
    viewportWidthPx: Int,
    viewportHeightPx: Int,
    density: Float,
    appearance: ModernPlayerAppearance,
    playerLayout: DefaultPlayerLayout? = null
): ModernArtworkPreloadPolicy {
    // An opt-in artwork-free layout has no expanded foreground request. Do not turn its
    // zero allocation into a 1 px preload. Mini, background/palette and morph images have
    // independent consumers; their live application policy stays with the later adapter.
    if (playerLayout != null && playerLayout.artworkSize <= 0.dp) {
        return ModernArtworkPreloadPolicy(targetSizePx = null, exactSize = false)
    }
    if (viewportWidthPx <= 1 || viewportHeightPx <= 1 || density <= 0f) {
        return ModernArtworkPreloadPolicy(targetSizePx = null, exactSize = false)
    }

    val targetDp = playerLayout?.let { maxOf(it.artworkSize, it.immersiveArtworkHeight ?: 0.dp).value }
        ?: verticalDefaultArtworkSize(
        width = (viewportWidthPx / density).dp,
        height = (viewportHeightPx / density).dp,
        appearance = appearance
    ).value
    val targetPx = (targetDp * density)
        .roundToInt()
        .coerceIn(1, MAX_MODERN_ARTWORK_PRELOAD_TARGET_PX)

    return ModernArtworkPreloadPolicy(
        targetSizePx = targetPx,
        exactSize = true
    )
}

internal fun modernExpandedArtworkMemoryCacheKey(
    artworkIdentity: String,
    targetSizePx: Int
): String = "modern-expanded:$targetSizePx:$artworkIdentity"

internal fun selectModernArtworkPreloadSongs(
    currentSong: Song,
    previousSong: Song?,
    nextSong: Song?,
    includeCurrentSong: Boolean = true
): List<Song> = listOfNotNull(
    currentSong.takeIf { includeCurrentSong },
    nextSong,
    previousSong
)
    .filter { modernArtworkPaletteCacheKey(it) != null }
    .distinctBy(::modernArtworkPaletteCacheKey)
    .take(MAX_MODERN_ARTWORK_PRELOAD_COUNT)

@Composable
internal fun ModernExpandedArtworkPreloader(
    currentSong: Song,
    previousSong: Song?,
    nextSong: Song?,
    targetSizePx: Int?,
    includeCurrentSong: Boolean
) {
    val context = LocalContext.current.applicationContext
    val imageLoader = context.imageLoader
    val preloadSongs = remember(
        currentSong.id,
        currentSong.displayArtworkUri,
        previousSong?.id,
        previousSong?.displayArtworkUri,
        nextSong?.id,
        nextSong?.displayArtworkUri,
        includeCurrentSong
    ) {
        selectModernArtworkPreloadSongs(
            currentSong = currentSong,
            previousSong = previousSong,
            nextSong = nextSong,
            includeCurrentSong = includeCurrentSong
        )
    }

    LaunchedEffect(imageLoader, targetSizePx, preloadSongs) {
        val target = targetSizePx?.takeIf { it > 0 } ?: return@LaunchedEffect
        withContext(Dispatchers.IO) {
            suspend fun preload(song: Song) {
                val artworkIdentity = modernArtworkPaletteCacheKey(song)
                    ?: return
                imageLoader.execute(
                    ImageRequest.Builder(context)
                        .data(song.displayArtworkUri)
                        .size(target)
                        .precision(Precision.EXACT)
                        .memoryCacheKey(
                            modernExpandedArtworkMemoryCacheKey(
                                artworkIdentity = artworkIdentity,
                                targetSizePx = target
                            )
                        )
                        .build()
                )
            }

            val currentIdentity = modernArtworkPaletteCacheKey(currentSong)
            val currentPreload = preloadSongs.firstOrNull { song ->
                modernArtworkPaletteCacheKey(song) == currentIdentity
            }
            currentPreload?.let { preload(it) }

            val neighbors = preloadSongs.filterNot { it === currentPreload }
            if (neighbors.isNotEmpty()) {
                delay(ModernPlayerDefaults.BackgroundTransitionDurationMillis.toLong())
                neighbors.forEach { preload(it) }
            }
        }
    }
}
