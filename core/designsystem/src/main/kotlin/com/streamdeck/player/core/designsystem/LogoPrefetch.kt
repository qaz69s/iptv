package com.streamdeck.player.core.designsystem

import android.graphics.drawable.BitmapDrawable
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import coil.imageLoader
import coil.request.ImageRequest
import coil.request.SuccessResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext

/**
 * Loads channel logos (and works out their plate colour) before they scroll into view, with the exact request
 * [ChannelLogo] makes at [size]. A card that then appears finds its logo in the memory cache and shows it at once,
 * instead of decoding, sampling colours and fading in while the row is still scrolling (which makes a TV stutter).
 */
@Composable
fun PrefetchChannelLogos(urls: List<String>, size: Dp) {
    val ctx = LocalContext.current
    val density = LocalDensity.current
    val width = logoTileWidth(size)
    LaunchedEffect(urls, width, size) {
        val w = with(density) { width.roundToPx() }
        val h = with(density) { size.roundToPx() }
        val loader = ctx.imageLoader
        val gate = Semaphore(PREFETCH_PARALLEL)
        coroutineScope {
            urls.asSequence().filter { it.isNotBlank() && LogoPlateCache.get(it) == null }.distinct().toList().map { url ->
                async(Dispatchers.IO) {
                    gate.withPermit {
                        val request = ImageRequest.Builder(ctx).data(url).size(w, h).allowHardware(false).crossfade(false).build()
                        val bmp = ((loader.execute(request) as? SuccessResult)?.drawable as? BitmapDrawable)?.bitmap ?: return@withPermit
                        if (LogoPlateCache.get(url) != null) return@withPermit
                        val plate = withContext(Dispatchers.Default) { runCatching { computeLogoPlate(bmp) }.getOrNull() } ?: LogoPlate.Neutral
                        LogoPlateCache.put(url, plate)
                    }
                }
            }.awaitAll()
        }
    }
}

private const val PREFETCH_PARALLEL = 3
