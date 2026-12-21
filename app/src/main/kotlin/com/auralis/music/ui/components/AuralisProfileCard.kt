package com.auralis.music.ui.components

import androidx.compose.animation.core.withInfiniteAnimationFrameNanos
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import com.auralis.music.BuildConfig
import com.auralis.music.R
import com.auralis.music.ui.theme.AuralisInterFont
import com.auralis.music.ui.theme.LocalAuralisColors
import java.io.File

const val AuralisCardAspect = 1.89f
private const val MarqueePeriodNanos = 5_400_000_000f

/**
 * Signature Auralis Member Pass Ticket Card inspired by Emochy/Mochy's ProfileIdCard:
 * - Matte Obsidian / Porcelain finish OR gleaming Brushed Silver Metallic finish with live sheen
 * - Scalloped wavy perforated ticket stub on the right with smoothly scrolling vertical "AURALIS" strip
 * - Interactive avatar picker slot + live username + join date + monospace member ID
 */
@Composable
fun AuralisMemberCard(
    username: String,
    profilePicPath: String,
    memberNumber: String,
    joinedDateText: String,
    modifier: Modifier = Modifier,
    silver: Boolean = false,
    showCardOfLabel: Boolean = silver,
    sheen: () -> Float = { 0.5f },
    onAvatarClick: (() -> Unit)? = null
) {
    val ext = LocalAuralisColors.current
    val displayName = username.trim().ifEmpty { "{tên của bạn}" }
    val shape = RoundedCornerShape(24.dp)

    val isDarkCard = !silver && ext.isDark
    val bodyText = when {
        silver -> Color(0xFF111115)
        isDarkCard -> Color(0xFFF2F2F5)
        else -> Color(0xFF111115)
    }
    val mutedText = when {
        silver -> Color(0xFF3E3E46)
        isDarkCard -> Color(0xFF8A8A94)
        else -> Color(0xFF6B6B76)
    }
    val cardBg = if (isDarkCard) Color(0xFF17171A) else Color(0xFFFFFFFF)
    val stubBg = when {
        silver -> Color.Black.copy(alpha = 0.14f)
        isDarkCard -> Color(0xFF232328)
        else -> Color(0xFFEAEAF0)
    }
    val stubText = when {
        silver -> Color(0xFF26262C).copy(alpha = 0.78f)
        isDarkCard -> Color(0xFFDCDCE2)
        else -> Color(0xFF3A3A44)
    }
    val avatarBg = when {
        silver -> Color(0xFF55555E)
        isDarkCard -> Color(0xFFD4D4DA)
        else -> Color(0xFFE2E2EA)
    }
    val photoModel: Any? = remember(profilePicPath) {
        if (profilePicPath.isBlank()) null
        else if (profilePicPath.startsWith("content://") || profilePicPath.startsWith("http")) profilePicPath
        else File(profilePicPath).takeIf { it.exists() }
    }

    BoxWithConstraints(
        modifier = modifier
            .fillMaxWidth()
            .aspectRatio(AuralisCardAspect)
            .clip(shape)
            .then(
                if (silver) Modifier.brushedSilverSurface(sheen)
                else Modifier
                    .background(cardBg)
                    .border(0.75.dp, ext.chromeHairline, shape)
            )
    ) {
        val unit = maxWidth / 332f
        Row(modifier = Modifier.fillMaxSize()) {
            Column(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .padding(start = unit * 20f, top = unit * 15f, end = unit * 10f, bottom = unit * 14f)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        painter = painterResource(R.drawable.ic_auralis_notification),
                        contentDescription = "Auralis",
                        tint = mutedText,
                        modifier = Modifier.size(unit * 16f)
                    )
                    Spacer(Modifier.weight(1f))
                    Text(
                        text = "v${BuildConfig.VERSION_NAME}",
                        color = mutedText.copy(alpha = 0.85f),
                        fontFamily = FontFamily.Monospace,
                        fontSize = (unit.value * 10f).sp,
                        fontWeight = FontWeight.SemiBold,
                        letterSpacing = 0.4.sp
                    )
                }

                Spacer(Modifier.weight(1f))

                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        modifier = Modifier
                            .size(unit * 82f)
                            .clip(CircleShape)
                            .background(avatarBg)
                            .then(if (onAvatarClick != null) Modifier.clickable(onClick = onAvatarClick) else Modifier),
                        contentAlignment = Alignment.Center
                    ) {
                        if (photoModel != null) {
                            AsyncImage(
                                model = photoModel,
                                contentDescription = "Ảnh hồ sơ",
                                contentScale = ContentScale.Crop,
                                modifier = Modifier.fillMaxSize()
                            )
                        } else if (onAvatarClick != null) {
                            Icon(
                                imageVector = Icons.Rounded.Add,
                                contentDescription = "Thêm ảnh hồ sơ",
                                tint = if (isDarkCard) Color(0xFF17171A) else Color(0xFF555562),
                                modifier = Modifier.size(unit * 30f)
                            )
                        } else {
                            Icon(
                                imageVector = Icons.Rounded.Person,
                                contentDescription = null,
                                tint = if (silver) Color.White.copy(alpha = 0.72f) else Color(0xFF17171A).copy(alpha = 0.55f),
                                modifier = Modifier.size(unit * 36f)
                            )
                        }
                    }

                    Spacer(Modifier.width(unit * 16f))

                    Column(modifier = Modifier.weight(1f)) {
                        if (showCardOfLabel) {
                            Text(
                                text = "THẺ CỦA",
                                color = mutedText,
                                fontFamily = FontFamily.Monospace,
                                fontSize = (unit.value * 9.5f).sp,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                        Text(
                            text = displayName,
                            color = bodyText,
                            fontFamily = AuralisInterFont,
                            fontSize = (unit.value * 25f).sp,
                            lineHeight = (unit.value * 27f).sp,
                            fontWeight = FontWeight.Bold,
                            letterSpacing = (-0.6).sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Spacer(Modifier.height(unit * 2f))
                        Text(
                            text = "tham gia vào $joinedDateText",
                            color = mutedText,
                            fontFamily = AuralisInterFont,
                            fontSize = (unit.value * 10.8f).sp,
                            fontWeight = FontWeight.Medium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }

                Spacer(Modifier.weight(1f))

                Text(
                    text = "USR #$memberNumber",
                    color = mutedText,
                    fontFamily = FontFamily.Monospace,
                    fontSize = (unit.value * 10.2f).sp,
                    maxLines = 1,
                    modifier = Modifier.align(Alignment.End)
                )
            }

            ScallopedMarqueeStub(
                text = "AURALIS",
                textColor = stubText,
                background = stubBg,
                fontSizeSp = unit.value * 15.5f,
                modifier = Modifier
                    .width(unit * 42f)
                    .fillMaxHeight()
            )
        }
    }
}

@Composable
private fun ScallopedMarqueeStub(
    text: String,
    textColor: Color,
    background: Color,
    fontSizeSp: Float,
    modifier: Modifier = Modifier
) {
    val measurer = rememberTextMeasurer()
    val style = remember(textColor, fontSizeSp) {
        TextStyle(
            color = textColor,
            fontFamily = AuralisInterFont,
            fontSize = fontSizeSp.sp,
            fontWeight = FontWeight.Bold,
            letterSpacing = 0.8.sp
        )
    }
    val layout = remember(text, style) { measurer.measure("$text   ", style) }
    var progress by remember { mutableFloatStateOf(0f) }

    LaunchedEffect(Unit) {
        var last = 0L
        while (true) {
            withInfiniteAnimationFrameNanos { now ->
                if (last != 0L) {
                    progress = (progress + (now - last) / MarqueePeriodNanos) % 1f
                }
                last = now
            }
        }
    }

    Canvas(modifier = modifier.scallopedStripBg(background)) {
        val step = layout.size.width.toFloat().coerceAtLeast(1f)
        val waveInset = size.width * 0.14f
        val bandCenterX = waveInset + (size.width - waveInset) / 2f
        rotate(-90f, pivot = Offset.Zero) {
            val textTop = bandCenterX - layout.size.height / 2f
            var x = -size.height - step + progress * step
            while (x < step) {
                drawText(layout, topLeft = Offset(x, textTop))
                x += step
            }
        }
    }
}

private fun Modifier.scallopedStripBg(color: Color): Modifier = drawWithCache {
    val waves = 6
    val waveH = size.height / waves
    val amp = (size.width * 0.16f).coerceAtMost(7f * density)
    val c = waveH * 0.18f
    val path = Path().apply {
        moveTo(amp, 0f)
        for (i in 0 until waves) {
            val y0 = i * waveH
            val yMid = y0 + waveH * 0.5f
            val y1 = (i + 1) * waveH
            cubicTo(amp, y0 + c, 0f, yMid - c, 0f, yMid)
            cubicTo(0f, yMid + c, amp, y1 - c, amp, y1)
        }
        lineTo(size.width, size.height)
        lineTo(size.width, 0f)
        close()
    }
    onDrawBehind {
        drawPath(path, color = color)
    }
}

private fun Modifier.brushedSilverSurface(sheen: () -> Float): Modifier = drawWithCache {
    val base = Brush.linearGradient(
        0f to Color(0xFFC3C6CC),
        0.34f to Color(0xFFECEEF2),
        0.54f to Color(0xFFAAADB5),
        0.78f to Color(0xFFDADCE2),
        1f to Color(0xFF9EA1A9),
        start = Offset.Zero,
        end = Offset(size.width, size.height)
    )
    val lines = (size.height / 3f).toInt()
    onDrawBehind {
        drawRect(base)
        for (i in 0 until lines) {
            val y = i * 3f
            drawLine(
                color = Color.White.copy(alpha = if (i % 2 == 0) 0.055f else 0.025f),
                start = Offset(0f, y),
                end = Offset(size.width, y),
                strokeWidth = 1f
            )
        }
        val center = sheen().coerceIn(-0.2f, 1.2f) * size.width
        drawRect(
            brush = Brush.linearGradient(
                0f to Color.Transparent,
                0.5f to Color.White.copy(alpha = 0.58f),
                1f to Color.Transparent,
                start = Offset(center - size.width * 0.35f, 0f),
                end = Offset(center + size.width * 0.15f, size.height)
            ),
            blendMode = BlendMode.Screen
        )
    }
}

/**
 * Subtle studio dot-matrix texture used on Onboarding sheets & Personal Hub header (Emochy craft).
 */
fun Modifier.auralisDotMatrix(dotColor: Color, spacingDp: Float = 18f): Modifier = drawWithCache {
    val step = spacingDp * density
    val r = 1.15f * density
    onDrawBehind {
        var y = step * 0.5f
        while (y < size.height) {
            var x = step * 0.5f
            while (x < size.width) {
                drawCircle(color = dotColor, radius = r, center = Offset(x, y))
                x += step
            }
            y += step
        }
    }
}
