package com.auralis.music.ui.components

import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.PlaylistAdd
import androidx.compose.material.icons.automirrored.rounded.QueueMusic
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.FavoriteBorder
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import android.content.Context
import android.graphics.Bitmap
import android.os.Build
import coil3.SingletonImageLoader
import coil3.compose.AsyncImage
import coil3.request.CachePolicy
import coil3.request.ImageRequest
import coil3.request.crossfade
import coil3.request.transformations
import coil3.size.Precision
import coil3.size.Size as CoilSize
import coil3.transform.Transformation
import java.util.Collections
import com.auralis.music.data.model.PlaylistSummary
import com.auralis.music.data.model.Track
import com.auralis.music.data.model.TrackSource
import com.auralis.music.ui.effects.AuroraEqualizerBars
import com.auralis.music.ui.effects.SpringPressable
import com.auralis.music.ui.theme.LocalAuralisColors

private val GOOGLE_IMG_HOST_REGEX =
    Regex("""https?://[a-z0-9-]+\.(?:googleusercontent\.com|ggpht\.com)/.*""", RegexOption.IGNORE_CASE)
private val GOOGLE_SIZE_PARAM_REGEX = Regex("""=(?:w\d+-h\d+|s\d+)[^?&#\s]*""")
private val YTIMG_REGEX =
    Regex("""(https?://(?:i\d?\.ytimg\.com|img\.youtube\.com)/vi(?:_webp)?/[^/]+/)[^/?#]+(\?.*)?$""", RegexOption.IGNORE_CASE)

/**
 * Upgrades ALL Google/YouTube low-res cover URLs (yt3.googleusercontent.com, lh*.googleusercontent.com,
 * yt3.ggpht.com w60/w120/w226/s192, and i.ytimg.com hqdefault.jpg?sqp=...) to razor-sharp studio
 * resolution (1200x1200 for Google CDN, progressive maxresdefault -> hq720 -> sddefault -> hqdefault
 * -> original for ytimg).
 */
fun highResArtworkUrl(url: String?, targetPx: Int = 1200, fallbackLevel: Int = 0): String? {
    if (url.isNullOrBlank()) return null
    val sz = targetPx.coerceIn(320, 1200)
    if (GOOGLE_IMG_HOST_REGEX.matches(url)) {
        if (fallbackLevel > 0) return url
        return when {
            GOOGLE_SIZE_PARAM_REGEX.containsMatchIn(url) ->
                GOOGLE_SIZE_PARAM_REGEX.replace(url, "=w$sz-h$sz-l90-rj")
            !url.contains("?") ->
                "${url.substringBefore("=")}=w$sz-h$sz-l90-rj"
            else -> url
        }
    }
    if (url.contains("ytimg.com/vi", ignoreCase = true) || url.contains("img.youtube.com/vi", ignoreCase = true)) {
        val match = YTIMG_REGEX.find(url)
        if (match != null) {
            val rawPrefix = match.groupValues[1].replace("/vi_webp/", "/vi/", ignoreCase = true)
            return when (fallbackLevel) {
                0 -> "${rawPrefix}maxresdefault.jpg"
                1 -> "${rawPrefix}hq720.jpg"
                2 -> "${rawPrefix}sddefault.jpg"
                3 -> "${rawPrefix}hqdefault.jpg"
                else -> url
            }
        }
    }
    return url
}

private val HERO_BANNER_DECODE_SIZE = CoilSize(1280, 1280)

internal data class LetterboxCropBounds(
    val left: Int,
    val top: Int,
    val width: Int,
    val height: Int
)

/**
 * Pure detector for black pillarbox/letterbox frames and baked corner watermarks
 * (such as "uploaded in HD @ TunesToTube.com") on YouTube thumbnails.
 * Returns null for full-bleed artwork or pitch-black minimalist covers.
 */
internal fun detectLetterboxCropBounds(
    pixels: IntArray,
    width: Int,
    height: Int
): LetterboxCropBounds? {
    if (width < 64 || height < 64 || pixels.size < width * height) return null

    fun isDarkPx(x: Int, y: Int): Boolean {
        val c = pixels[y * width + x]
        val r = (c shr 16) and 0xFF
        val g = (c shr 8) and 0xFF
        val b = c and 0xFF
        return r < 26 && g < 26 && b < 26
    }

    fun isDarkCol(x: Int, y0: Int, y1: Int): Boolean {
        var dark = 0
        var total = 0
        var y = y0
        while (y <= y1) {
            if (isDarkPx(x, y)) dark++
            total++
            y += 4
        }
        return total > 0 && dark.toFloat() / total.toFloat() >= 0.78f
    }

    fun isDarkRow(y: Int, x0: Int, x1: Int): Boolean {
        var dark = 0
        var total = 0
        var x = x0
        while (x <= x1) {
            if (isDarkPx(x, y)) dark++
            total++
            x += 4
        }
        return total > 0 && dark.toFloat() / total.toFloat() >= 0.72f
    }

    val midY0 = (height * 0.20f).toInt()
    val midY1 = (height * 0.80f).toInt()
    val maxSide = (width * 0.34f).toInt()
    var left = 0
    while (left < maxSide && isDarkCol(left, midY0, midY1)) left++
    var right = width - 1
    while ((width - 1 - right) < maxSide && right > left && isDarkCol(right, midY0, midY1)) right--

    val maxTB = (height * 0.18f).toInt()
    var top = 0
    while (top < maxTB && isDarkRow(top, left, right)) top++
    var bottom = height - 1
    while ((height - 1 - bottom) < maxTB && bottom > top && isDarkRow(bottom, left, right)) bottom--

    val trimmedHoriz = left > width * 0.02f || (width - 1 - right) > width * 0.02f
    val trimmedVert = top > height * 0.02f || (height - 1 - bottom) > height * 0.02f
    if (!trimmedHoriz && !trimmedVert) return null

    val insetX = maxOf(3, (width * 0.004f).toInt())
    val insetY = maxOf(3, (height * 0.006f).toInt())
    if (left > 0) left = minOf(right - 16, left + insetX)
    if (right < width - 1) right = maxOf(left + 16, right - insetX)
    if (top > 0) top = minOf(bottom - 16, top + insetY)
    if (bottom < height - 1) bottom = maxOf(top + 16, bottom - insetY)

    val cw = right - left + 1
    val ch = bottom - top + 1
    if (cw < width * 0.36f || ch < height * 0.50f) return null

    var lumaSum = 0.0
    var lumaCnt = 0
    val stepX = maxOf(4, cw / 24)
    val stepY = maxOf(4, ch / 24)
    var y = top
    while (y <= bottom) {
        var x = left
        while (x <= right) {
            val c = pixels[y * width + x]
            val r = (c shr 16) and 0xFF
            val g = (c shr 8) and 0xFF
            val b = c and 0xFF
            lumaSum += 0.299 * r + 0.587 * g + 0.114 * b
            lumaCnt++
            x += stepX
        }
        y += stepY
    }
    if (lumaCnt > 0 && lumaSum / lumaCnt < 20.0) return null

    return LetterboxCropBounds(left = left, top = top, width = cw, height = ch)
}

private object YouTubeLetterboxTrimTransformation : Transformation() {
    override val cacheKey: String = "auralis_yt_letterbox_trim_v1"

    override suspend fun transform(input: Bitmap, size: CoilSize): Bitmap {
        val w = input.width
        val h = input.height
        if (w < 64 || h < 64) return input
        val isHardware = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && input.config == Bitmap.Config.HARDWARE
        val readable = if (isHardware) input.copy(Bitmap.Config.ARGB_8888, false) ?: return input else input
        val pixels = IntArray(w * h)
        readable.getPixels(pixels, 0, w, 0, 0, w, h)
        val bounds = detectLetterboxCropBounds(pixels, w, h)
        if (bounds == null) {
            if (readable !== input) readable.recycle()
            return input
        }
        val cropped = Bitmap.createBitmap(readable, bounds.left, bounds.top, bounds.width, bounds.height)
        if (readable !== input) readable.recycle()
        return cropped
    }
}

private fun isYouTubeThumbnailUrl(url: String?): Boolean =
    url?.contains("ytimg.com", true) == true || url?.contains("img.youtube.com", true) == true

private val resolvedArtworkFallbackCache: MutableMap<String, Int> = Collections.synchronizedMap(
    object : LinkedHashMap<String, Int>(128, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Int>?): Boolean = size > 192
    }
)

private fun maxFallbackForArtwork(url: String?): Int =
    if (isYouTubeThumbnailUrl(url)) 4 else 1

private fun buildHighResBannerRequest(
    context: Context,
    resolvedUrl: String,
    crossfadeMs: Int
): ImageRequest = ImageRequest.Builder(context)
    .data(resolvedUrl)
    .memoryCacheKey(resolvedUrl)
    .diskCacheKey(resolvedUrl)
    .memoryCachePolicy(CachePolicy.ENABLED)
    .diskCachePolicy(CachePolicy.ENABLED)
    .size(HERO_BANNER_DECODE_SIZE)
    .precision(Precision.INEXACT)
    .apply {
        if (isYouTubeThumbnailUrl(resolvedUrl)) {
            transformations(YouTubeLetterboxTrimTransformation)
        }
        if (crossfadeMs > 0) crossfade(crossfadeMs) else crossfade(false)
    }
    .build()

/**
 * Pre-warms a 1200px hero / cover artwork directly into Coil's RAM & disk cache ahead of swipes.
 * Automatically resolves and caches working ytimg fallback resolutions (maxresdefault -> hq720 -> ...)
 * so swiping onto the slide paints on Frame 0 with zero decode hitch and zero 404 pop.
 */
fun preloadHighResArtwork(context: Context, artworkUrl: String?, fallbackLevel: Int = -1) {
    if (artworkUrl.isNullOrBlank()) return
    val startLevel = if (fallbackLevel >= 0) fallbackLevel else (resolvedArtworkFallbackCache[artworkUrl] ?: 0)
    val maxFallback = maxFallbackForArtwork(artworkUrl)
    val resolvedUrl = highResArtworkUrl(artworkUrl, targetPx = 1200, fallbackLevel = startLevel) ?: return
    val loader = SingletonImageLoader.get(context)
    val request = ImageRequest.Builder(context)
        .data(resolvedUrl)
        .memoryCacheKey(resolvedUrl)
        .diskCacheKey(resolvedUrl)
        .memoryCachePolicy(CachePolicy.ENABLED)
        .diskCachePolicy(CachePolicy.ENABLED)
        .size(HERO_BANNER_DECODE_SIZE)
        .precision(Precision.INEXACT)
        .apply {
            if (isYouTubeThumbnailUrl(resolvedUrl)) {
                transformations(YouTubeLetterboxTrimTransformation)
            }
        }
        .listener(
            onSuccess = { _, _ ->
                resolvedArtworkFallbackCache[artworkUrl] = startLevel
            },
            onError = { _, _ ->
                if (startLevel < maxFallback) {
                    val nextLevel = startLevel + 1
                    resolvedArtworkFallbackCache[artworkUrl] = nextLevel
                    preloadHighResArtwork(context, artworkUrl, nextLevel)
                }
            }
        )
        .build()
    loader.enqueue(request)
}

/**
 * Full-bleed HD banner artwork image with automatic progressive HD fallback
 * (1200px Google CDN -> original; maxresdefault -> hq720 -> sddefault -> hqdefault -> original)
 * so Hero banners and Now Playing covers are razor-sharp and NEVER blurry or blank.
 */
@Composable
fun HighResBannerImage(
    artworkUrl: String?,
    contentDescription: String?,
    crossfadeMs: Int = 180,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    var fallbackLevel by remember(artworkUrl) {
        mutableStateOf(artworkUrl?.let { resolvedArtworkFallbackCache[it] } ?: 0)
    }
    val resolvedUrl = remember(artworkUrl, fallbackLevel) {
        highResArtworkUrl(artworkUrl, targetPx = 1200, fallbackLevel = fallbackLevel)
    }
    val maxFallback = remember(artworkUrl) { maxFallbackForArtwork(artworkUrl) }
    if (!resolvedUrl.isNullOrBlank()) {
        val request = remember(resolvedUrl, crossfadeMs) {
            buildHighResBannerRequest(context, resolvedUrl, crossfadeMs)
        }
        AsyncImage(
            model = request,
            contentDescription = contentDescription,
            contentScale = ContentScale.Crop,
            filterQuality = FilterQuality.High,
            onSuccess = {
                if (!artworkUrl.isNullOrBlank()) {
                    resolvedArtworkFallbackCache[artworkUrl] = fallbackLevel
                }
            },
            onError = {
                if (fallbackLevel < maxFallback) {
                    val nextLevel = fallbackLevel + 1
                    if (!artworkUrl.isNullOrBlank()) {
                        resolvedArtworkFallbackCache[artworkUrl] = nextLevel
                    }
                    fallbackLevel = nextLevel
                }
            },
            modifier = modifier
        )
    } else {
        Box(modifier = modifier.background(Color(0xFF16161B)))
    }
}

@Composable
fun TrackArtwork(
    artworkUrl: String?,
    contentDescription: String?,
    size: Dp = 52.dp,
    cornerRadius: Dp = 10.dp,
    highRes: Boolean = false,
    modifier: Modifier = Modifier
) {
    val ext = LocalAuralisColors.current
    val context = LocalContext.current
    var fallbackLevel by remember(artworkUrl) { mutableStateOf(0) }
    val useFullRes = highRes || size >= 110.dp
    val targetPx = if (useFullRes) 1200 else 544
    val resolvedUrl = remember(artworkUrl, targetPx, fallbackLevel) {
        highResArtworkUrl(artworkUrl, targetPx = targetPx, fallbackLevel = fallbackLevel)
    }
    val maxFallback = remember(artworkUrl) {
        if (artworkUrl?.contains("ytimg.com", true) == true || artworkUrl?.contains("img.youtube.com", true) == true) 4 else 1
    }

    val placeholderBg = if (ext.isDark) {
        Brush.linearGradient(listOf(Color(0xFF1A1A20), Color(0xFF24242D)))
    } else {
        Brush.linearGradient(listOf(Color(0xFFE6E6EE), Color(0xFFDCDCE6)))
    }
    Box(
        modifier = modifier
            .size(size)
            .clip(RoundedCornerShape(cornerRadius))
            .background(placeholderBg),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            imageVector = Icons.Rounded.MusicNote,
            contentDescription = null,
            tint = if (ext.isDark) Color.White.copy(alpha = 0.30f) else Color.Black.copy(alpha = 0.22f),
            modifier = Modifier.size(size * 0.36f)
        )
        if (!resolvedUrl.isNullOrBlank()) {
            val request = remember(resolvedUrl, useFullRes) {
                ImageRequest.Builder(context)
                    .data(resolvedUrl)
                    .crossfade(220)
                    .apply {
                        if (useFullRes) size(HERO_BANNER_DECODE_SIZE)
                        if (isYouTubeThumbnailUrl(resolvedUrl)) {
                            transformations(YouTubeLetterboxTrimTransformation)
                        }
                    }
                    .build()
            }
            AsyncImage(
                model = request,
                contentDescription = contentDescription,
                contentScale = ContentScale.Crop,
                filterQuality = FilterQuality.High,
                onError = {
                    if (fallbackLevel < maxFallback) {
                        fallbackLevel++
                    }
                },
                modifier = Modifier.fillMaxSize()
            )
        }
    }
}

/**
 * Clean borderless editorial track row modeled after Emochy / Mochy-Music.
 */
@Composable
fun TrackRowItem(
    track: Track,
    isActive: Boolean,
    isPlaying: Boolean,
    downloadProgress: Float? = null,
    onClick: () -> Unit,
    onMoreClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val ext = LocalAuralisColors.current
    val highlightBg = if (isActive) {
        if (ext.isDark) Color.White.copy(alpha = 0.08f) else Color.Black.copy(alpha = 0.05f)
    } else Color.Transparent
    val rowInteraction = remember { MutableInteractionSource() }
    val rowPressed by rowInteraction.collectIsPressedAsState()
    val rowScale by animateFloatAsState(
        targetValue = if (rowPressed) 0.968f else 1f,
        animationSpec = spring(dampingRatio = 0.60f, stiffness = 560f),
        label = "trackRowPressScale"
    )

    Row(
        modifier = modifier
            .fillMaxWidth()
            .graphicsLayer {
                scaleX = rowScale
                scaleY = rowScale
            }
            .clip(RoundedCornerShape(14.dp))
            .background(highlightBg)
            .clickable(interactionSource = rowInteraction, indication = null, onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(contentAlignment = Alignment.Center) {
            TrackArtwork(artworkUrl = track.artworkUrl, contentDescription = track.title, size = 50.dp, cornerRadius = 10.dp)
            if (isActive) {
                Box(
                    modifier = Modifier
                        .size(50.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(Color.Black.copy(alpha = 0.52f)),
                    contentAlignment = Alignment.Center
                ) {
                    AuroraEqualizerBars(isPlaying = isPlaying, tint = Color.White)
                }
            }
        }

        Spacer(Modifier.width(13.dp))

        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = track.title,
                style = MaterialTheme.typography.titleMedium.copy(
                    fontWeight = if (isActive) FontWeight.Bold else FontWeight.SemiBold
                ),
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(Modifier.height(2.dp))
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                if (track.source == TrackSource.DOWNLOADED || !track.localDownloadPath.isNullOrBlank()) {
                    Icon(
                        imageVector = Icons.Rounded.CheckCircle,
                        contentDescription = "Offline",
                        tint = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.72f),
                        modifier = Modifier.size(13.dp)
                    )
                }
                Text(
                    text = buildString {
                        append(track.displayArtist)
                        if (track.album.startsWith("Mới • ")) {
                            append(" · ")
                            append(track.album)
                        } else if (track.durationMs > 0L) {
                            append(" · ")
                            append(track.formattedDuration)
                        }
                    },
                    style = MaterialTheme.typography.bodyMedium,
                    color = ext.subtleText,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }

        if (downloadProgress != null) {
            CircularProgressIndicator(
                progress = { downloadProgress },
                modifier = Modifier
                    .padding(end = 6.dp)
                    .size(18.dp),
                strokeWidth = 2.dp,
                color = MaterialTheme.colorScheme.onSurface
            )
        }

        IconButton(onClick = onMoreClick, modifier = Modifier.size(36.dp)) {
            Icon(
                imageVector = Icons.Rounded.MoreVert,
                contentDescription = "Tùy chọn bài hát",
                tint = ext.subtleText.copy(alpha = 0.75f),
                modifier = Modifier.size(19.dp)
            )
        }
    }
}

/**
 * Pure borderless square cover card (Mochy Figma 140dp cover + clean 2-line caption, zero corner clutter).
 */
@Composable
fun TrackSquareCard(
    track: Track,
    isActive: Boolean,
    isPlaying: Boolean,
    onClick: () -> Unit,
    onMoreClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val ext = LocalAuralisColors.current
    SpringPressable(
        onClick = onClick,
        shape = RoundedCornerShape(14.dp),
        pressedScale = 0.94f,
        modifier = modifier.width(140.dp)
    ) {
        Column {
            Box(
                modifier = Modifier
                    .size(140.dp)
                    .clip(RoundedCornerShape(14.dp))
            ) {
                TrackArtwork(
                    artworkUrl = track.artworkUrl,
                    contentDescription = track.title,
                    size = 140.dp,
                    cornerRadius = 14.dp
                )
                if (isActive) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(Color.Black.copy(alpha = 0.42f)),
                        contentAlignment = Alignment.Center
                    ) {
                        AuroraEqualizerBars(isPlaying = isPlaying, tint = Color.White)
                    }
                }
            }
            Spacer(Modifier.height(8.dp))
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = track.title,
                        style = MaterialTheme.typography.labelLarge.copy(
                            fontSize = 13.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            letterSpacing = (-0.03).em
                        ),
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Spacer(Modifier.height(1.dp))
                    val cardSubtitle = if (track.album.startsWith("Mới • ")) {
                        "${track.displayArtist} · ${track.album}"
                    } else {
                        track.displayArtist
                    }
                    Text(
                        text = cardSubtitle,
                        style = MaterialTheme.typography.bodyMedium.copy(fontSize = 12.sp),
                        color = ext.subtleText,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Icon(
                    imageVector = Icons.Rounded.MoreVert,
                    contentDescription = "Thêm",
                    tint = ext.subtleText.copy(alpha = 0.65f),
                    modifier = Modifier
                        .size(18.dp)
                        .clip(CircleShape)
                        .clickable(onClick = onMoreClick)
                )
            }
        }
    }
}

/**
 * Emochy / Mochy-Music signature Speed Dial square tile:
 * full-bleed 12dp-rounded artwork with velvety dark gradient only under the crisp title.
 */
@Composable
fun SpeedDialSquareTile(
    track: Track,
    isActive: Boolean,
    isPlaying: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    SpringPressable(
        onClick = onClick,
        shape = RoundedCornerShape(12.dp),
        pressedScale = 0.94f,
        modifier = modifier
            .fillMaxWidth()
            .aspectRatio(1f)
    ) {
        Box(modifier = Modifier.fillMaxSize()) {
            TrackArtwork(
                artworkUrl = track.artworkUrl,
                contentDescription = track.title,
                size = 140.dp,
                cornerRadius = 12.dp,
                modifier = Modifier.fillMaxSize()
            )
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(
                        Brush.verticalGradient(
                            0.34f to Color.Transparent,
                            0.68f to Color.Black.copy(alpha = 0.58f),
                            1.00f to Color.Black.copy(alpha = 0.92f)
                        )
                    )
            )
            if (isActive) {
                Box(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(7.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(Color.Black.copy(alpha = 0.56f))
                        .padding(horizontal = 6.dp, vertical = 4.dp)
                ) {
                    AuroraEqualizerBars(isPlaying = isPlaying, tint = Color.White)
                }
            }
            Text(
                text = track.title,
                style = MaterialTheme.typography.labelSmall.copy(
                    fontSize = 12.sp,
                    lineHeight = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                    letterSpacing = (-0.02).em,
                    shadow = Shadow(
                        color = Color.Black.copy(alpha = 0.72f),
                        offset = Offset(0f, 1f),
                        blurRadius = 6f
                    )
                ),
                color = Color.White,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .padding(horizontal = 8.dp, vertical = 7.dp)
            )
        }
    }
}

@Composable
fun ShimmerTrackRow(modifier: Modifier = Modifier) {
    val infinite = rememberInfiniteTransition(label = "shimmer")
    val alpha by infinite.animateFloat(
        initialValue = 0.12f,
        targetValue = 0.28f,
        animationSpec = infiniteRepeatable(tween(900), RepeatMode.Reverse),
        label = "shimmerAlpha"
    )
    val base = MaterialTheme.colorScheme.onSurface.copy(alpha = alpha)
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 18.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .size(50.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(base)
        )
        Spacer(Modifier.width(13.dp))
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(7.dp)) {
            Box(
                modifier = Modifier
                    .fillMaxWidth(0.68f)
                    .height(13.dp)
                    .clip(RoundedCornerShape(6.dp))
                    .background(base)
            )
            Box(
                modifier = Modifier
                    .fillMaxWidth(0.42f)
                    .height(10.dp)
                    .clip(RoundedCornerShape(5.dp))
                    .background(base)
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TrackOptionsBottomSheet(
    track: Track,
    isFavorite: Boolean,
    isDownloaded: Boolean,
    onDismiss: () -> Unit,
    onPlayNext: () -> Unit,
    onToggleFavorite: () -> Unit,
    onAddToPlaylist: () -> Unit,
    onDownloadOrDelete: () -> Unit
) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surface
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = 28.dp)
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                TrackArtwork(artworkUrl = track.artworkUrl, contentDescription = track.title, size = 54.dp, cornerRadius = 11.dp)
                Spacer(Modifier.width(14.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = track.title,
                        style = MaterialTheme.typography.titleMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = track.displayArtist,
                        style = MaterialTheme.typography.bodyMedium,
                        color = LocalAuralisColors.current.subtleText,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
            HorizontalDivider(modifier = Modifier.padding(vertical = 8.dp), color = MaterialTheme.colorScheme.outlineVariant)

            SheetOptionRow(
                icon = Icons.AutoMirrored.Rounded.QueueMusic,
                label = "Phát kế tiếp",
                onClick = { onPlayNext(); onDismiss() }
            )
            SheetOptionRow(
                icon = if (isFavorite) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder,
                label = if (isFavorite) "Bỏ khỏi Yêu thích" else "Thêm vào Yêu thích",
                tint = if (isFavorite) LocalAuralisColors.current.accentRose else MaterialTheme.colorScheme.onSurface,
                onClick = { onToggleFavorite(); onDismiss() }
            )
            SheetOptionRow(
                icon = Icons.AutoMirrored.Rounded.PlaylistAdd,
                label = "Thêm vào Playlist",
                onClick = { onDismiss(); onAddToPlaylist() }
            )
            if (track.source != TrackSource.LOCAL) {
                SheetOptionRow(
                    icon = if (isDownloaded) Icons.Rounded.DeleteOutline else Icons.Rounded.Download,
                    label = if (isDownloaded) "Xóa bản tải offline" else "Tải về nghe offline",
                    onClick = { onDownloadOrDelete(); onDismiss() }
                )
            }
        }
    }
}

@Composable
private fun SheetOptionRow(
    icon: ImageVector,
    label: String,
    tint: Color = MaterialTheme.colorScheme.onSurface,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 22.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        Icon(imageVector = icon, contentDescription = null, tint = tint, modifier = Modifier.size(22.dp))
        Text(text = label, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurface)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AddToPlaylistBottomSheet(
    track: Track,
    playlists: List<PlaylistSummary>,
    onDismiss: () -> Unit,
    onSelectPlaylist: (PlaylistSummary) -> Unit,
    onCreatePlaylist: (String) -> Unit
) {
    var showCreateDialog by remember { mutableStateOf(false) }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surface
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .padding(bottom = 28.dp)
        ) {
            Text(
                text = "Thêm vào Playlist",
                style = MaterialTheme.typography.titleLarge
            )
            Spacer(Modifier.height(4.dp))
            Text(
                text = track.title,
                style = MaterialTheme.typography.bodyMedium,
                color = LocalAuralisColors.current.subtleText,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(Modifier.height(14.dp))

            SheetOptionRow(
                icon = Icons.Rounded.Add,
                label = "Tạo playlist mới",
                tint = MaterialTheme.colorScheme.onSurface,
                onClick = { showCreateDialog = true }
            )

            playlists.forEach { pl ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .clickable {
                            onSelectPlaylist(pl)
                            onDismiss()
                        }
                        .padding(horizontal = 12.dp, vertical = 11.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    TrackArtwork(artworkUrl = pl.coverUrl, contentDescription = pl.name, size = 44.dp, cornerRadius = 10.dp)
                    Spacer(Modifier.width(12.dp))
                    Column {
                        Text(pl.name, style = MaterialTheme.typography.titleMedium)
                        Text(
                            "${pl.trackCount} bài hát",
                            style = MaterialTheme.typography.bodyMedium,
                            color = LocalAuralisColors.current.subtleText
                        )
                    }
                }
            }
        }
    }

    if (showCreateDialog) {
        CreatePlaylistDialog(
            onDismiss = { showCreateDialog = false },
            onConfirm = { name ->
                onCreatePlaylist(name)
                showCreateDialog = false
            }
        )
    }
}

@Composable
fun CreatePlaylistDialog(
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit
) {
    var name by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Tạo playlist mới") },
        text = {
            OutlinedTextField(
                value = name,
                onValueChange = { name = it },
                placeholder = { Text("Ví dụ: Chill đêm muộn") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
        },
        confirmButton = {
            TextButton(
                onClick = { if (name.isNotBlank()) onConfirm(name) },
                enabled = name.isNotBlank()
            ) {
                Text("Tạo")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Hủy") }
        }
    )
}
