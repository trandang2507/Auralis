package com.auralis.music.ui.effects

import android.graphics.Bitmap
import android.net.Uri
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.palette.graphics.Palette
import coil3.imageLoader
import coil3.request.ImageRequest
import coil3.request.allowHardware
import coil3.size.Scale
import coil3.toBitmap
import com.auralis.music.ui.theme.AuroraCyan
import com.auralis.music.ui.theme.AuroraRose
import com.auralis.music.ui.theme.AuroraViolet
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.concurrent.ConcurrentHashMap

@Immutable
data class ArtworkVisuals(
    val blurredBitmap: ImageBitmap? = null,
    val primaryGlow: Color = AuroraCyan,
    val secondaryGlow: Color = AuroraViolet,
    val tertiaryGlow: Color = AuroraRose
)

object ArtworkBlurEngine {
    private const val BLUR_TARGET_PX = 144
    private const val BLUR_RADIUS = 11
    private const val BLUR_PASSES = 3

    private val cache = ConcurrentHashMap<String, ArtworkVisuals>()

    fun getCached(url: String?): ArtworkVisuals? = url?.let { cache[it] }

    fun blurBitmapSoftware(src: Bitmap, radius: Int = BLUR_RADIUS, passes: Int = BLUR_PASSES): Bitmap {
        val w = src.width.coerceAtLeast(1)
        val h = src.height.coerceAtLeast(1)
        if (w < 2 || h < 2) return src

        val sw = if (src.config == Bitmap.Config.HARDWARE) {
            src.copy(Bitmap.Config.ARGB_8888, false)
        } else src

        val targetW = minOf(w, BLUR_TARGET_PX)
        val targetH = (h * targetW / w.toFloat()).toInt().coerceAtLeast(4)
        val scaled = Bitmap.createScaledBitmap(sw, targetW, targetH, true)

        val pixels = IntArray(targetW * targetH)
        scaled.getPixels(pixels, 0, targetW, 0, 0, targetW, targetH)

        repeat(passes) {
            boxBlurPass(pixels, targetW, targetH, radius, horizontal = true)
            boxBlurPass(pixels, targetW, targetH, radius, horizontal = false)
        }

        return Bitmap.createBitmap(pixels, targetW, targetH, Bitmap.Config.ARGB_8888)
    }

    internal fun boxBlurPass(
        pixels: IntArray,
        width: Int,
        height: Int,
        radius: Int,
        horizontal: Boolean
    ) {
        val lines = if (horizontal) height else width
        val length = if (horizontal) width else height
        if (length <= 1 || radius <= 0) return

        val line = IntArray(length)
        val window = radius * 2 + 1

        for (l in 0 until lines) {
            fun idx(i: Int) = if (horizontal) l * width + i else i * width + l

            for (i in 0 until length) {
                line[i] = pixels[idx(i)]
            }

            var r = 0
            var g = 0
            var b = 0
            for (k in -radius..radius) {
                val p = line[k.coerceIn(0, length - 1)]
                r += (p shr 16) and 0xFF
                g += (p shr 8) and 0xFF
                b += p and 0xFF
            }

            for (i in 0 until length) {
                pixels[idx(i)] = (0xFF shl 24) or
                    ((r / window) shl 16) or
                    ((g / window) shl 8) or
                    (b / window)

                val outP = line[(i - radius).coerceIn(0, length - 1)]
                val inP = line[(i + radius + 1).coerceIn(0, length - 1)]

                r += ((inP shr 16) and 0xFF) - ((outP shr 16) and 0xFF)
                g += ((inP shr 8) and 0xFF) - ((outP shr 8) and 0xFF)
                b += (inP and 0xFF) - (outP and 0xFF)
            }
        }
    }

    fun extractPaletteColors(bitmap: Bitmap): Triple<Color, Color, Color> {
        val palette = runCatching { Palette.from(bitmap).maximumColorCount(16).generate() }.getOrNull()
        val primary = palette?.vibrantSwatch?.rgb
            ?: palette?.lightVibrantSwatch?.rgb
            ?: palette?.dominantSwatch?.rgb
        val secondary = palette?.darkVibrantSwatch?.rgb
            ?: palette?.mutedSwatch?.rgb
            ?: palette?.darkMutedSwatch?.rgb
        val tertiary = palette?.lightMutedSwatch?.rgb
            ?: palette?.lightVibrantSwatch?.rgb

        return Triple(
            primary?.let { Color(it) } ?: AuroraCyan,
            secondary?.let { Color(it) } ?: AuroraViolet,
            tertiary?.let { Color(it) } ?: AuroraRose
        )
    }

    internal fun putCache(url: String, visuals: ArtworkVisuals) {
        if (cache.size > 40) cache.clear()
        cache[url] = visuals
    }
}

@Composable
fun rememberArtworkVisuals(artworkUrl: String?): ArtworkVisuals {
    val context = LocalContext.current
    var visuals by remember {
        mutableStateOf(ArtworkBlurEngine.getCached(artworkUrl) ?: ArtworkVisuals())
    }

    LaunchedEffect(artworkUrl) {
        if (artworkUrl.isNullOrBlank()) {
            visuals = ArtworkVisuals()
            return@LaunchedEffect
        }
        ArtworkBlurEngine.getCached(artworkUrl)?.let {
            visuals = it
            return@LaunchedEffect
        }

        val computed = withContext(Dispatchers.IO) {
            val request = ImageRequest.Builder(context)
                .data(Uri.parse(artworkUrl))
                .size(160, 160)
                .scale(Scale.FILL)
                .allowHardware(false)
                .build()
            val bmp = runCatching {
                context.imageLoader.execute(request).image?.toBitmap()
            }.getOrNull() ?: return@withContext null

            withContext(Dispatchers.Default) {
                val (c1, c2, c3) = ArtworkBlurEngine.extractPaletteColors(bmp)
                val blurred = ArtworkBlurEngine.blurBitmapSoftware(bmp).asImageBitmap()
                ArtworkVisuals(
                    blurredBitmap = blurred,
                    primaryGlow = c1,
                    secondaryGlow = c2,
                    tertiaryGlow = c3
                )
            }
        }

        if (computed != null) {
            ArtworkBlurEngine.putCache(artworkUrl, computed)
            visuals = computed
        }
    }

    return visuals
}
