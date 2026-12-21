package com.auralis.music.ui.screens

import android.Manifest
import android.net.Uri
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.DarkMode
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.LightMode
import androidx.compose.material.icons.rounded.NotificationsActive
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.SkipPrevious
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.animation.core.withInfiniteAnimationFrameNanos
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import com.auralis.music.ui.theme.AuralisInterFont
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import com.auralis.music.R
import com.auralis.music.data.model.BlurStyle
import com.auralis.music.data.model.ThemeMode
import com.auralis.music.data.remote.ImportDestination
import com.auralis.music.data.remote.ImportPlatform
import com.auralis.music.data.remote.ImportProgressState
import com.auralis.music.ui.components.AuralisCardAspect
import com.auralis.music.ui.components.AuralisMemberCard
import com.auralis.music.ui.components.MusicImportDeckContent
import com.auralis.music.ui.components.auralisDotMatrix
import com.auralis.music.ui.effects.HapticCue
import com.auralis.music.ui.effects.LocalAuralisHaptics
import com.auralis.music.ui.effects.SpringPressable
import com.auralis.music.ui.theme.LocalAuralisColors
import kotlinx.coroutines.launch
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.sin
import kotlin.random.Random

/**
 * Emochy / Mochy-grade Floating Sheet Onboarding Deck for Auralis:
 * 0: Welcome Splash with original Auralis Mascot (tap anywhere to continue)
 * 1: "Trước đó..." (New to Auralis vs Already used before)
 * 2: "Hãy tạo hồ sơ của bạn!" + Live Member Pass Ticket Card & Photo Picker
 * 3: "Xin chào!" Celebratory 3D Brushed-Silver Metallic Card Reveal
 * 4: "Phong cách hiển thị" (Obsidian Dark / Porcelain Light / Blur Style)
 * 5: "Hướng dẫn · 1/3 trình phát & giao diện" (Interactive Player Style Carousel)
 * 6: "Hướng dẫn · 2/3 cử chỉ & lời bài hát" (Animated Gesture & Lyrics Frame)
 * 7: "Hướng dẫn · 3/3 quyền truy cập & sẵn sàng"
 */
@Composable
fun OnboardingScreen(
    initialName: String,
    profilePicPath: String,
    memberNumber: String,
    joinedDateText: String,
    themeMode: ThemeMode,
    blurStyle: BlurStyle,
    squigglySeekBar: Boolean,
    hasAudioPermission: Boolean,
    importState: ImportProgressState = ImportProgressState(),
    onStartImport: (rawInput: String, customPlaylistName: String, destination: ImportDestination, platform: ImportPlatform) -> Unit = { _, _, _, _ -> },
    onResetImportState: () -> Unit = {},
    onPickProfilePhoto: (Uri) -> Unit,
    onSetThemeMode: (ThemeMode) -> Unit,
    onSetBlurStyle: (BlurStyle) -> Unit,
    onSetSquigglySeekBar: (Boolean) -> Unit,
    onRequestAudioPermission: () -> Unit,
    onFinish: (userName: String) -> Unit
) {
    val ext = LocalAuralisColors.current
    val haptics = LocalAuralisHaptics.current

    var step by rememberSaveable { mutableIntStateOf(0) }
    var userName by rememberSaveable { mutableStateOf(initialName) }
    var isExperienced by rememberSaveable { mutableStateOf(false) }
    var notifGranted by remember { mutableStateOf(Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) }

    val notifLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted -> notifGranted = granted }

    val photoPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { uri -> if (uri != null) onPickProfilePhoto(uri) }

    BackHandler(enabled = step > 0 && step != 3) {
        step = when (step) {
            4 -> 2
            else -> (step - 1).coerceAtLeast(0)
        }
    }

    val outerBg = if (ext.isDark) Color.Black else Color(0xFFE9E9F0)
    val sheetBg = if (ext.isDark) Color(0xFF18181A) else Color(0xFFFDFDFF)
    val handleColor = if (ext.isDark) Color.White.copy(alpha = 0.24f) else Color.Black.copy(alpha = 0.16f)

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(outerBg)
            .statusBarsPadding()
            .padding(top = 10.dp)
    ) {
        // Floating Rounded Sheet Container (Emochy / iOS Deck Signature)
        Box(
            modifier = Modifier
                .fillMaxSize()
                .clip(RoundedCornerShape(topStart = 32.dp, topEnd = 32.dp))
                .background(sheetBg)
                .imePadding()
        ) {
            AnimatedContent(
                targetState = step,
                transitionSpec = {
                    val forward = targetState >= initialState
                    (slideInHorizontally(
                        animationSpec = spring(dampingRatio = 0.86f, stiffness = 360f)
                    ) { if (forward) it / 2 else -it / 2 } + fadeIn(tween(240))) togetherWith
                        (slideOutHorizontally(tween(190)) { if (forward) -it / 3 else it / 3 } + fadeOut(tween(160)))
                },
                label = "onbDeckStep",
                modifier = Modifier.fillMaxSize()
            ) { current ->
                when (current) {
                    0 -> StepWelcomeMascotSheet(
                        onContinue = {
                            haptics.trigger(HapticCue.TAP)
                            step = 1
                        }
                    )

                    1 -> StepBeforeChoiceSheet(
                        onNewUser = {
                            haptics.trigger(HapticCue.TAP)
                            isExperienced = false
                            step = 2
                        },
                        onReturningUser = {
                            haptics.trigger(HapticCue.TAP)
                            isExperienced = true
                            step = 2
                        }
                    )

                    2 -> StepCreateProfileSheet(
                        userName = userName,
                        profilePicPath = profilePicPath,
                        memberNumber = memberNumber,
                        joinedDateText = joinedDateText,
                        onNameChange = { userName = it },
                        onPickPhoto = {
                            haptics.trigger(HapticCue.TAP)
                            photoPickerLauncher.launch(
                                PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                            )
                        },
                        onContinue = {
                            haptics.trigger(HapticCue.PLAY)
                            step = 3
                        }
                    )

                    3 -> StepHelloSilverCardMoment(
                        userName = userName,
                        profilePicPath = profilePicPath,
                        memberNumber = memberNumber,
                        joinedDateText = joinedDateText,
                        onFinished = {
                            // Ask BOTH new & returning users if they want to import playlists from Spotify/Apple Music/YT Music/Tidal!
                            step = 4
                        }
                    )

                    4 -> MusicImportDeckContent(
                        importState = importState,
                        isOnboarding = true,
                        onStartImport = onStartImport,
                        onResetImportState = onResetImportState,
                        onDismissOrSkip = {
                            onResetImportState()
                            if (isExperienced) onFinish(userName)
                            else step = 5
                        },
                        modifier = Modifier.fillMaxSize()
                    )

                    5 -> StepAppearanceSheet(
                        themeMode = themeMode,
                        blurStyle = blurStyle,
                        onSetThemeMode = {
                            haptics.trigger(HapticCue.TAP)
                            onSetThemeMode(it)
                        },
                        onSetBlurStyle = {
                            haptics.trigger(HapticCue.TAP)
                            onSetBlurStyle(it)
                        },
                        onNext = {
                            haptics.trigger(HapticCue.TAP)
                            step = 6
                        },
                        onSkip = { onFinish(userName) }
                    )

                    6 -> StepTutorialPlayerEditorSheet(
                        blurStyle = blurStyle,
                        squigglySeekBar = squigglySeekBar,
                        onSelectBlurStyle = {
                            haptics.trigger(HapticCue.TAP)
                            onSetBlurStyle(it)
                        },
                        onToggleSquiggly = {
                            haptics.trigger(HapticCue.TOGGLE)
                            onSetSquigglySeekBar(it)
                        },
                        onNext = {
                            haptics.trigger(HapticCue.TAP)
                            step = 7
                        },
                        onSkip = { onFinish(userName) }
                    )

                    7 -> StepTutorialGesturesSheet(
                        onNext = {
                            haptics.trigger(HapticCue.TAP)
                            step = 8
                        },
                        onSkip = { onFinish(userName) }
                    )

                    else -> StepPermissionsFinishSheet(
                        userName = userName,
                        notifGranted = notifGranted,
                        audioGranted = hasAudioPermission,
                        onGrantNotif = {
                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                                notifLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                            } else notifGranted = true
                        },
                        onGrantAudio = onRequestAudioPermission,
                        onFinish = {
                            haptics.trigger(HapticCue.PLAY)
                            onFinish(userName)
                        }
                    )
                }
            }

            // Signature top centered sheet handle pill (always clean on top)
            Box(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .padding(top = 12.dp)
                    .width(46.dp)
                    .height(4.dp)
                    .clip(CircleShape)
                    .background(handleColor)
            )
        }
    }
}

@Composable
private fun StepWelcomeMascotSheet(
    onContinue: () -> Unit
) {
    val ext = LocalAuralisColors.current
    val sheetBg = if (ext.isDark) Color(0xFF18181A) else Color(0xFFFDFDFF)
    val dotColor = if (ext.isDark) Color.White.copy(alpha = 0.055f) else Color.Black.copy(alpha = 0.06f)
    val outlineColor = if (ext.isDark) Color.White.copy(alpha = 0.11f) else Color.Black.copy(alpha = 0.10f)
    val ink = MaterialTheme.colorScheme.onBackground
    val muted = ext.subtleText

    val inf = rememberInfiniteTransition(label = "welcomeFloat")
    val floatY by inf.animateFloat(
        initialValue = -6f,
        targetValue = 6f,
        animationSpec = infiniteRepeatable(tween(2600, easing = FastOutSlowInEasing), RepeatMode.Reverse),
        label = "mascotFloat"
    )

    // Smooth continuous frame-clock progress for the 4 alternating kinetic outline typography bands
    var marqueeOffset by remember { mutableFloatStateOf(0f) }
    LaunchedEffect(Unit) {
        var last = 0L
        while (true) {
            withInfiniteAnimationFrameNanos { now ->
                if (last != 0L) {
                    val dtSec = (now - last) / 1_000_000_000f
                    marqueeOffset = (marqueeOffset + dtSec * 44f) % 10_000f
                }
                last = now
            }
        }
    }

    val measurer = rememberTextMeasurer()
    val outlineStyle = remember(outlineColor) {
        TextStyle(
            fontFamily = AuralisInterFont,
            fontSize = 86.sp,
            fontWeight = FontWeight.ExtraBold,
            letterSpacing = (-0.04).em,
            color = outlineColor,
            drawStyle = Stroke(width = 3.2f)
        )
    }
    val rowTexts = remember {
        listOf(
            "SOUND · FLOW · ",
            "AURALIS · HI-FI · ",
            "PURE · RHYTHM · ",
            "LISTEN · VIBE · "
        )
    }
    val rowLayouts = remember(outlineStyle) {
        rowTexts.map { measurer.measure(it, outlineStyle) }
    }

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .auralisDotMatrix(dotColor, spacingDp = 18f)
            .clickable(onClick = onContinue)
    ) {
        val totalH = maxHeight

        // Kinetic continuously-scrolling hollow outline typography behind the mascot (Emochy poster energy!)
        Canvas(modifier = Modifier.fillMaxSize()) {
            val startY = size.height * 0.24f
            val lineGap = 94.dp.toPx()
            rowLayouts.forEachIndexed { idx, layout ->
                val stepW = layout.size.width.toFloat().coerceAtLeast(1f)
                val direction = if (idx % 2 == 0) -1f else 1f
                val speedMul = 0.85f + (idx % 3) * 0.22f
                val rawShift = (marqueeOffset * speedMul * direction) % stepW
                var x = if (rawShift > 0f) rawShift - stepW else rawShift
                val y = startY + idx * lineGap
                while (x < size.width + stepW) {
                    drawText(layout, topLeft = Offset(x, y))
                    x += stepW
                }
            }
        }

        // Top editorial Welcome Title
        Column(
            modifier = Modifier
                .align(Alignment.TopStart)
                .padding(start = 28.dp, end = 28.dp, top = 50.dp)
        ) {
            Text(
                text = "Chào mừng đến với",
                style = MaterialTheme.typography.titleLarge.copy(
                    fontSize = 22.sp,
                    fontWeight = FontWeight.SemiBold,
                    letterSpacing = (-0.03).em
                ),
                color = muted
            )
            Text(
                text = "Auralis",
                style = MaterialTheme.typography.displaySmall.copy(
                    fontSize = 48.sp,
                    lineHeight = 52.sp,
                    fontWeight = FontWeight.ExtraBold,
                    letterSpacing = (-0.05).em
                ),
                color = ink
            )
        }

        // Large Dramatic Hero Auralis Mascot filling ~76% of the sheet height (Emochy scale!)
        Image(
            painter = painterResource(id = R.drawable.auralis_mascot_welcome),
            contentDescription = "Auralis Mascot",
            contentScale = ContentScale.Crop,
            alignment = Alignment.TopCenter,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .height(totalH * 0.78f)
                .graphicsLayer {
                    scaleX = 1.18f
                    scaleY = 1.18f
                    translationY = 18.dp.toPx() + floatY
                }
        )

        // Smooth bottom veil so prompt text sits cleanly over jacket bottom
        Box(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .height(170.dp)
                .background(
                    Brush.verticalGradient(
                        0f to Color.Transparent,
                        0.45f to sheetBg.copy(alpha = 0.86f),
                        1f to sheetBg
                    )
                )
        )

        // Bottom Prompt ("Hãy bắt đầu lắng nghe! / Nhấn vào bất cứ đâu để tiếp tục")
        Column(
            modifier = Modifier
                .align(Alignment.BottomStart)
                .navigationBarsPadding()
                .padding(start = 28.dp, end = 28.dp, bottom = 32.dp)
        ) {
            Text(
                text = "Hãy bắt đầu lắng nghe!",
                style = MaterialTheme.typography.headlineMedium.copy(
                    fontSize = 24.sp,
                    fontWeight = FontWeight.Bold
                ),
                color = ink
            )
            Spacer(Modifier.height(3.dp))
            Text(
                text = "Nhấn vào bất cứ đâu để tiếp tục",
                style = MaterialTheme.typography.bodyMedium.copy(fontSize = 14.sp),
                color = muted
            )
        }
    }
}

@Composable
private fun StepBeforeChoiceSheet(
    onNewUser: () -> Unit,
    onReturningUser: () -> Unit
) {
    val ext = LocalAuralisColors.current
    val cardBg = if (ext.isDark) Color(0xFF242428) else Color(0xFFF2F2F7)

    OnbSheetScaffold(
        badgeIcon = Icons.Rounded.Person,
        title = "Trước đó..."
    ) {
        Spacer(Modifier.height(6.dp))
        ChoiceDeckCard(
            icon = Icons.Rounded.AutoAwesome,
            title = "Tôi mới làm quen với Auralis",
            subtitle = "Chúng tôi sẽ hướng dẫn bạn thiết lập thẻ hồ sơ, giao diện và các cử chỉ hay nhất.",
            cardBg = cardBg,
            onClick = onNewUser
        )
        Spacer(Modifier.height(16.dp))
        ChoiceDeckCard(
            icon = Icons.Rounded.History,
            title = "Tôi đã từng sử dụng Auralis trước đây",
            subtitle = "Tạo nhanh tên hiển thị và vào thẳng không gian nghe nhạc của bạn.",
            cardBg = cardBg,
            onClick = onReturningUser
        )
    }
}

@Composable
private fun ChoiceDeckCard(
    icon: ImageVector,
    title: String,
    subtitle: String,
    cardBg: Color,
    onClick: () -> Unit
) {
    val ext = LocalAuralisColors.current
    SpringPressable(onClick = onClick, shape = RoundedCornerShape(26.dp), pressedScale = 0.97f) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(26.dp))
                .background(cardBg)
                .border(0.65.dp, ext.chromeHairline, RoundedCornerShape(26.dp))
                .padding(22.dp)
        ) {
            OnbCircleBadge(icon = icon, size = 44.dp)
            Spacer(Modifier.height(22.dp))
            Text(
                text = title,
                style = MaterialTheme.typography.titleLarge.copy(
                    fontSize = 20.sp,
                    lineHeight = 25.sp,
                    fontWeight = FontWeight.Bold
                ),
                color = MaterialTheme.colorScheme.onSurface
            )
            Spacer(Modifier.height(6.dp))
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodyMedium.copy(fontSize = 14.sp, lineHeight = 20.sp),
                color = ext.subtleText
            )
        }
    }
}

@Composable
private fun StepCreateProfileSheet(
    userName: String,
    profilePicPath: String,
    memberNumber: String,
    joinedDateText: String,
    onNameChange: (String) -> Unit,
    onPickPhoto: () -> Unit,
    onContinue: () -> Unit
) {
    val ext = LocalAuralisColors.current
    val fieldBg = if (ext.isDark) Color(0xFF26262A) else Color(0xFFEEEEF4)

    OnbSheetScaffold(
        badgeIcon = Icons.Rounded.Person,
        title = "Hãy tạo hồ sơ của bạn!",
        footer = {
            Text(
                text = "Auralis không bao giờ lưu dữ liệu của bạn trực tuyến!",
                style = MaterialTheme.typography.bodyMedium.copy(fontSize = 13.sp),
                color = ext.subtleText,
                textAlign = TextAlign.Center,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 8.dp)
            )
            OnbPillButton(
                text = "Tiếp",
                primary = true,
                onClick = onContinue
            )
        }
    ) {
        Text(
            text = "tên người dùng của bạn là gì?",
            style = MaterialTheme.typography.titleMedium.copy(fontSize = 16.sp),
            color = ext.subtleText
        )
        Spacer(Modifier.height(10.dp))

        // Rounded Pill Username Field
        BasicTextField(
            value = userName,
            onValueChange = { if (it.length <= 24) onNameChange(it) },
            singleLine = true,
            textStyle = MaterialTheme.typography.titleMedium.copy(
                fontSize = 16.sp,
                color = MaterialTheme.colorScheme.onSurface
            ),
            cursorBrush = SolidColor(MaterialTheme.colorScheme.onSurface),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = { onContinue() }),
            decorationBox = { inner ->
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 52.dp)
                        .clip(CircleShape)
                        .background(fieldBg)
                        .padding(horizontal = 20.dp, vertical = 14.dp),
                    contentAlignment = Alignment.CenterStart
                ) {
                    if (userName.isEmpty()) {
                        Text(
                            text = "tên người dùng",
                            style = MaterialTheme.typography.bodyLarge,
                            color = ext.subtleText.copy(alpha = 0.65f)
                        )
                    }
                    inner()
                }
            }
        )

        Spacer(Modifier.height(22.dp))
        Text(
            text = "Đặt ảnh hồ sơ tại đây!",
            style = MaterialTheme.typography.titleMedium.copy(fontSize = 16.sp),
            color = ext.subtleText
        )
        Spacer(Modifier.height(12.dp))

        // Live Scalloped Auralis Member Pass Ticket Card
        AuralisMemberCard(
            username = userName,
            profilePicPath = profilePicPath,
            memberNumber = memberNumber,
            joinedDateText = joinedDateText,
            silver = false,
            onAvatarClick = onPickPhoto
        )
    }
}

@Composable
private fun StepHelloSilverCardMoment(
    userName: String,
    profilePicPath: String,
    memberNumber: String,
    joinedDateText: String,
    onFinished: () -> Unit
) {
    val scope = rememberCoroutineScope()
    var time by remember { mutableFloatStateOf(0f) }
    val tiltX = remember { Animatable(0f) }
    val tiltY = remember { Animatable(0f) }

    val confettiSeeds = remember(memberNumber) {
        val rng = Random(memberNumber.hashCode())
        List(44) {
            val angle = rng.nextFloat() * 6.28318f
            val speed = 180f + rng.nextFloat() * 440f
            val size = 3.5f + rng.nextFloat() * 5.5f
            Triple(angle, speed, size)
        }
    }

    LaunchedEffect(Unit) {
        var start = 0L
        while (time < 3.0f) {
            withFrameNanos { now ->
                if (start == 0L) start = now
                time = (now - start) / 1_000_000_000f
            }
        }
        onFinished()
    }

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .background(
                Brush.radialGradient(
                    colors = listOf(Color(0xFF2C2C32), Color(0xFF101013)),
                    radius = 1350f
                )
            )
            .pointerInput(Unit) {
                detectTapGestures { onFinished() }
            }
            .pointerInput(Unit) {
                detectDragGestures(
                    onDragEnd = {
                        scope.launch { tiltX.animateTo(0f, spring(dampingRatio = 0.45f, stiffness = Spring.StiffnessLow)) }
                        scope.launch { tiltY.animateTo(0f, spring(dampingRatio = 0.45f, stiffness = Spring.StiffnessLow)) }
                    }
                ) { change, drag ->
                    change.consume()
                    scope.launch { tiltY.snapTo((tiltY.value + drag.x * 0.12f).coerceIn(-32f, 32f)) }
                    scope.launch { tiltX.snapTo((tiltX.value - drag.y * 0.12f).coerceIn(-32f, 32f)) }
                }
            }
    ) {
        val cardW = min(maxWidth.value * 0.86f, 400f).dp
        val cardCenterFrac = 0.41f

        // Shockwave ring & minimalist monochrome confetti burst
        Canvas(modifier = Modifier.fillMaxSize()) {
            val c = Offset(size.width / 2f, size.height * cardCenterFrac)
            val far = hypot(size.width, size.height)
            val ring = ((time - 0.08f) / 1.05f).coerceIn(0f, 1f)
            val easedRing = 1f - (1f - ring) * (1f - ring) * (1f - ring)
            if (easedRing in 0.01f..0.99f) {
                drawCircle(
                    color = Color.White.copy(alpha = 0.30f * (1f - easedRing)),
                    radius = far * 0.65f * easedRing,
                    center = c,
                    style = Stroke(width = 2.5.dp.toPx() * (1f - easedRing) + 1f)
                )
            }
            val ct = (time - 0.12f).coerceAtLeast(0f)
            if (ct > 0f && ct < 2.2f) {
                val fade = (1f - ct / 2.2f).coerceIn(0f, 1f)
                confettiSeeds.forEach { (angle, speed, radius) ->
                    val dist = speed * ct * (1f - 0.28f * ct).coerceAtLeast(0.1f)
                    val x = c.x + cos(angle) * dist
                    val y = c.y + sin(angle) * dist + 140f * ct * ct
                    drawCircle(
                        color = Color.White.copy(alpha = fade * 0.72f),
                        radius = radius,
                        center = Offset(x, y)
                    )
                }
            }
        }

        // Gleaming Brushed-Silver 3D Tilted Auralis Member Pass Card
        val enterT = (time / 0.70f).coerceIn(0f, 1f)
        val overshoot = 1f + 1.8f * (enterT - 1f) * (enterT - 1f) * (enterT - 1f) + 0.8f * (enterT - 1f) * (enterT - 1f)
        AuralisMemberCard(
            username = userName,
            profilePicPath = profilePicPath,
            memberNumber = memberNumber,
            joinedDateText = joinedDateText,
            silver = true,
            showCardOfLabel = true,
            sheen = { 0.5f + (tiltY.value + cos(time * 1.5f) * 9f) / 42f },
            modifier = Modifier
                .align(Alignment.TopCenter)
                .padding(top = (maxHeight * cardCenterFrac - (cardW / AuralisCardAspect) / 2).coerceAtLeast(24.dp))
                .width(cardW)
                .graphicsLayer {
                    val s = 0.64f + 0.36f * overshoot
                    scaleX = s
                    scaleY = s
                    alpha = (time / 0.25f).coerceIn(0f, 1f)
                    rotationZ = -8f * enterT
                    rotationY = (1f - enterT) * -52f + tiltY.value + cos(time * 1.5f) * 7f
                    rotationX = tiltX.value + sin(time * 1.1f) * 4f
                    cameraDistance = 14f * density
                }
        )

        // Bottom-left giant "Xin chào!" celebration typography
        val textP = ((time - 0.28f) / 0.55f).coerceIn(0f, 1f)
        val easedText = 1f - (1f - textP) * (1f - textP) * (1f - textP)
        Column(
            modifier = Modifier
                .align(Alignment.BottomStart)
                .navigationBarsPadding()
                .padding(start = 28.dp, end = 28.dp, bottom = 36.dp)
                .graphicsLayer {
                    alpha = easedText
                    translationY = (1f - easedText) * 34.dp.toPx()
                }
        ) {
            Text(
                text = "Xin chào!",
                style = MaterialTheme.typography.displaySmall.copy(
                    fontSize = 54.sp,
                    lineHeight = 58.sp,
                    fontWeight = FontWeight.ExtraBold,
                    letterSpacing = (-0.05).em
                ),
                color = Color.White
            )
            Spacer(Modifier.height(4.dp))
            Text(
                text = "chào mừng đến với Auralis!",
                style = MaterialTheme.typography.titleMedium.copy(fontSize = 16.sp, fontWeight = FontWeight.Bold),
                color = Color.White.copy(alpha = 0.88f)
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun StepAppearanceSheet(
    themeMode: ThemeMode,
    blurStyle: BlurStyle,
    onSetThemeMode: (ThemeMode) -> Unit,
    onSetBlurStyle: (BlurStyle) -> Unit,
    onNext: () -> Unit,
    onSkip: () -> Unit
) {
    val ext = LocalAuralisColors.current
    val cardBg = if (ext.isDark) Color(0xFF242428) else Color(0xFFF2F2F7)

    OnbSheetScaffold(
        badgeIcon = Icons.Rounded.Palette,
        title = "Phong cách hiển thị",
        subtitle = "Chọn chế độ Sáng / Tối và hiệu ứng nền Blur theo gu của bạn",
        footer = {
            OnbPillButton(text = "Tiếp tục", primary = true, onClick = onNext)
            OnbPillButton(text = "Bỏ qua", primary = false, onClick = onSkip)
        }
    ) {
        Text("Chế độ màu", style = MaterialTheme.typography.labelLarge, color = ext.subtleText)
        Spacer(Modifier.height(10.dp))
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            listOf(
                Triple(ThemeMode.DARK, Icons.Rounded.DarkMode, "Tối"),
                Triple(ThemeMode.LIGHT, Icons.Rounded.LightMode, "Sáng"),
                Triple(ThemeMode.SYSTEM, Icons.Rounded.AutoAwesome, "Hệ thống")
            ).forEach { (mode, icon, label) ->
                val selected = themeMode == mode
                SpringPressable(
                    onClick = { onSetThemeMode(mode) },
                    shape = RoundedCornerShape(18.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(18.dp))
                            .background(if (selected) ext.chipSelectedBg else cardBg)
                            .padding(vertical = 18.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Icon(
                            icon,
                            null,
                            tint = if (selected) ext.chipSelectedFg else MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.size(25.dp)
                        )
                        Spacer(Modifier.height(8.dp))
                        Text(
                            label,
                            style = MaterialTheme.typography.labelLarge,
                            color = if (selected) ext.chipSelectedFg else MaterialTheme.colorScheme.onSurface
                        )
                    }
                }
            }
        }

        Spacer(Modifier.height(22.dp))
        Text("Hiệu ứng Blur màn hình phát nhạc", style = MaterialTheme.typography.labelLarge, color = ext.subtleText)
        Spacer(Modifier.height(10.dp))
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            BlurStyle.entries.forEach { style ->
                val selected = blurStyle == style
                Box(
                    modifier = Modifier
                        .clip(CircleShape)
                        .background(if (selected) ext.chipSelectedBg else cardBg)
                        .clickable { onSetBlurStyle(style) }
                        .padding(horizontal = 16.dp, vertical = 11.dp)
                ) {
                    Text(
                        text = style.labelVi,
                        style = MaterialTheme.typography.labelLarge,
                        color = if (selected) ext.chipSelectedFg else MaterialTheme.colorScheme.onSurface
                    )
                }
            }
        }
    }
}

@Composable
private fun StepTutorialPlayerEditorSheet(
    blurStyle: BlurStyle,
    squigglySeekBar: Boolean,
    onSelectBlurStyle: (BlurStyle) -> Unit,
    onToggleSquiggly: (Boolean) -> Unit,
    onNext: () -> Unit,
    onSkip: () -> Unit
) {
    val ext = LocalAuralisColors.current
    val styles = BlurStyle.entries
    val pagerState = rememberPagerState(
        initialPage = styles.indexOf(blurStyle).coerceAtLeast(0),
        pageCount = { styles.size }
    )

    LaunchedEffect(pagerState.currentPage) {
        onSelectBlurStyle(styles[pagerState.currentPage])
    }

    OnbTutorialScaffold(
        stepTag = "1/3 · trình phát & giao diện",
        subtitle = "Những điều cơ bản khi sử dụng Auralis",
        onSkip = onSkip,
        onNext = onNext
    ) {
        val frameBg = if (ext.isDark) Color(0xFF101013) else Color(0xFFECECF2)
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(28.dp))
                .background(frameBg)
                .border(2.dp, ext.chromeHairline, RoundedCornerShape(28.dp))
                .padding(14.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            HorizontalPager(
                state = pagerState,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(255.dp)
            ) { page ->
                val s = styles[page]
                val previewGrad = when (s) {
                    BlurStyle.LIQUID_MESH -> Brush.linearGradient(listOf(Color(0xFF172536), Color(0xFF251A36), Color(0xFF111116)))
                    BlurStyle.ALBUM_BLUR -> Brush.verticalGradient(listOf(Color(0xFF282022), Color(0xFF16161B), Color(0xFF0A0A0D)))
                    BlurStyle.AURORA_GLOW -> Brush.linearGradient(listOf(Color(0xFF0E2934), Color(0xFF1E1D3A), Color(0xFF141118)))
                }
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(horizontal = 4.dp)
                        .clip(RoundedCornerShape(22.dp))
                        .background(previewGrad)
                        .padding(16.dp)
                ) {
                    Column(
                        modifier = Modifier.fillMaxSize(),
                        verticalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column {
                                Text("Midnight Echo", style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold), color = Color.White)
                                Text(s.labelVi, style = MaterialTheme.typography.bodyMedium, color = Color.White.copy(alpha = 0.7f))
                            }
                            Box(
                                modifier = Modifier
                                    .size(32.dp)
                                    .clip(CircleShape)
                                    .background(Color.White.copy(alpha = 0.16f)),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(Icons.Rounded.Favorite, null, tint = Color.White, modifier = Modifier.size(16.dp))
                            }
                        }

                        // Mock sleek progress track
                        Column {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(5.dp)
                                    .clip(CircleShape)
                                    .background(Color.White.copy(alpha = 0.2f))
                            ) {
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth(0.45f)
                                        .height(5.dp)
                                        .clip(CircleShape)
                                        .background(Color.White)
                                )
                            }
                            Spacer(Modifier.height(6.dp))
                            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                Text("1:12", style = MaterialTheme.typography.labelSmall, color = Color.White.copy(alpha = 0.65f))
                                Text("-2:04", style = MaterialTheme.typography.labelSmall, color = Color.White.copy(alpha = 0.65f))
                            }
                        }

                        // Mock Apple/Emochy borderless transport controls
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceEvenly,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(Icons.Rounded.SkipPrevious, null, tint = Color.White, modifier = Modifier.size(32.dp))
                            Icon(Icons.Rounded.Pause, null, tint = Color.White, modifier = Modifier.size(44.dp))
                            Icon(Icons.Rounded.SkipNext, null, tint = Color.White, modifier = Modifier.size(32.dp))
                        }

                        // Mini lyrics preview bar
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .background(Color.White.copy(alpha = 0.10f))
                                .padding(horizontal = 12.dp, vertical = 7.dp)
                        ) {
                            Text(
                                text = "Giai điệu vang lên không gián đoạn...",
                                style = MaterialTheme.typography.labelSmall,
                                color = Color.White.copy(alpha = 0.88f)
                            )
                        }
                    }
                }
            }

            Spacer(Modifier.height(12.dp))

            // Pager dots
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                repeat(styles.size) { i ->
                    val active = i == pagerState.currentPage
                    val w by animateDpAsState(if (active) 16.dp else 6.dp, label = "tutDot")
                    Box(
                        modifier = Modifier
                            .height(6.dp)
                            .width(w)
                            .clip(CircleShape)
                            .background(MaterialTheme.colorScheme.onSurface.copy(alpha = if (active) 0.9f else 0.25f))
                    )
                }
            }

            Spacer(Modifier.height(12.dp))

            // Live Seekbar mode switch pills (matching Emochy's "Sửa | Đặt" two-pill action row)
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                val pillBg = if (ext.isDark) Color(0xFF232327) else Color(0xFFE0E0E8)
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .clip(CircleShape)
                        .background(if (squigglySeekBar) ext.chipSelectedBg else pillBg)
                        .clickable { onToggleSquiggly(true) }
                        .padding(vertical = 10.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text("Thanh sóng", style = MaterialTheme.typography.labelLarge, color = if (squigglySeekBar) ext.chipSelectedFg else MaterialTheme.colorScheme.onSurface)
                }
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .clip(CircleShape)
                        .background(if (!squigglySeekBar) ext.chipSelectedBg else pillBg)
                        .clickable { onToggleSquiggly(false) }
                        .padding(vertical = 10.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text("Thanh phẳng", style = MaterialTheme.typography.labelLarge, color = if (!squigglySeekBar) ext.chipSelectedFg else MaterialTheme.colorScheme.onSurface)
                }
            }
        }
    }
}

@Composable
private fun StepTutorialGesturesSheet(
    onNext: () -> Unit,
    onSkip: () -> Unit
) {
    val ext = LocalAuralisColors.current
    val inf = rememberInfiniteTransition(label = "lyricTut")
    val highlight by inf.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(2200, easing = FastOutSlowInEasing), RepeatMode.Reverse),
        label = "tutLyricGlow"
    )

    OnbTutorialScaffold(
        stepTag = "2/3 · cử chỉ & lời bài hát",
        subtitle = "Chạm câu hát để tua, chạm đúp bìa để thả tim",
        onSkip = onSkip,
        onNext = onNext
    ) {
        val frameBg = if (ext.isDark) Color(0xFF1F2024) else Color(0xFFEEEEF4)
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(28.dp))
                .background(
                    Brush.verticalGradient(
                        listOf(frameBg, if (ext.isDark) Color(0xFF141417) else Color(0xFFE4E4EC))
                    )
                )
                .border(2.dp, ext.chromeHairline, RoundedCornerShape(28.dp))
                .padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Image(
                    painter = painterResource(id = R.drawable.auralis_brand_logo),
                    contentDescription = null,
                    modifier = Modifier
                        .size(44.dp)
                        .clip(RoundedCornerShape(10.dp))
                )
                Column {
                    Text("Auralis Hi-Fi Stage", style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold), color = MaterialTheme.colorScheme.onSurface)
                    Text("Lời bài hát sắc nét chuẩn Apple Music", style = MaterialTheme.typography.bodyMedium, color = ext.subtleText)
                }
            }

            Spacer(Modifier.height(4.dp))

            Text(
                text = "Âm nhạc chạm khẽ từng nhịp tim",
                style = MaterialTheme.typography.headlineMedium.copy(fontSize = 23.sp, fontWeight = FontWeight.ExtraBold),
                color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.78f + 0.22f * highlight)
            )
            Box(
                modifier = Modifier
                    .fillMaxWidth(0.84f)
                    .height(14.dp)
                    .clip(RoundedCornerShape(6.dp))
                    .background(MaterialTheme.colorScheme.onSurface.copy(alpha = 0.14f))
            )
            Box(
                modifier = Modifier
                    .fillMaxWidth(0.62f)
                    .height(14.dp)
                    .clip(RoundedCornerShape(6.dp))
                    .background(MaterialTheme.colorScheme.onSurface.copy(alpha = 0.10f))
            )

            Spacer(Modifier.height(10.dp))

            // Animated scrubbing bar preview
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(6.dp)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.onSurface.copy(alpha = 0.16f))
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth(0.28f + 0.34f * highlight)
                        .height(6.dp)
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.onSurface)
                )
            }

            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text("Vuốt ngang đổi bài", style = MaterialTheme.typography.labelSmall, color = ext.subtleText)
                Text("Kéo thanh dưới chỉnh âm lượng", style = MaterialTheme.typography.labelSmall, color = ext.subtleText)
            }
        }
    }
}

@Composable
private fun StepPermissionsFinishSheet(
    userName: String,
    notifGranted: Boolean,
    audioGranted: Boolean,
    onGrantNotif: () -> Unit,
    onGrantAudio: () -> Unit,
    onFinish: () -> Unit
) {
    val ext = LocalAuralisColors.current
    val cardBg = if (ext.isDark) Color(0xFF242428) else Color(0xFFF2F2F7)

    OnbSheetScaffold(
        badgeContent = {
            Image(
                painter = painterResource(id = R.drawable.auralis_mascot_chibi),
                contentDescription = "Auralis Chibi",
                modifier = Modifier.size(64.dp)
            )
        },
        title = "Sẵn sàng nghe nhạc!",
        subtitle = "Cấp nhanh 2 quyền cơ bản để hiện trình phát trên màn hình khóa & đọc nhạc trong máy.",
        footer = {
            OnbPillButton(
                text = if (userName.isNotBlank()) "Bắt đầu, ${userName.trim()}!" else "Bắt đầu nghe nhạc",
                primary = true,
                onClick = onFinish
            )
        }
    ) {
        PermissionRowCard(
            icon = Icons.Rounded.NotificationsActive,
            title = "Điều khiển màn hình khóa",
            subtitle = "Hiện thẻ nhạc & nút phát trên thanh trạng thái",
            granted = notifGranted,
            cardBg = cardBg,
            onClick = onGrantNotif
        )
        Spacer(Modifier.height(12.dp))
        PermissionRowCard(
            icon = Icons.Rounded.FolderOpen,
            title = "Kho nhạc trên thiết bị",
            subtitle = "Tự động quét tệp MP3, FLAC, M4A, WAV",
            granted = audioGranted,
            cardBg = cardBg,
            onClick = onGrantAudio
        )
    }
}

@Composable
private fun PermissionRowCard(
    icon: ImageVector,
    title: String,
    subtitle: String,
    granted: Boolean,
    cardBg: Color,
    onClick: () -> Unit
) {
    val ext = LocalAuralisColors.current
    SpringPressable(onClick = { if (!granted) onClick() }, shape = RoundedCornerShape(20.dp)) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(20.dp))
                .background(cardBg)
                .padding(16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Icon(icon, null, tint = MaterialTheme.colorScheme.onSurface, modifier = Modifier.size(24.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurface)
                Text(subtitle, style = MaterialTheme.typography.bodyMedium, color = ext.subtleText)
            }
            if (granted) {
                Icon(Icons.Rounded.CheckCircle, "Đã bật", tint = MaterialTheme.colorScheme.onSurface)
            } else {
                Box(
                    modifier = Modifier
                        .clip(CircleShape)
                        .background(ext.chipSelectedBg)
                        .padding(horizontal = 14.dp, vertical = 6.dp)
                ) {
                    Text("Bật", style = MaterialTheme.typography.labelLarge, color = ext.chipSelectedFg)
                }
            }
        }
    }
}

@Composable
private fun OnbSheetScaffold(
    badgeIcon: ImageVector? = null,
    badgeContent: (@Composable () -> Unit)? = null,
    title: String,
    subtitle: String? = null,
    footer: @Composable ColumnScope.() -> Unit = {},
    content: @Composable ColumnScope.() -> Unit
) {
    val ext = LocalAuralisColors.current
    Column(modifier = Modifier.fillMaxSize()) {
        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 26.dp)
                .padding(top = 48.dp, bottom = 16.dp)
        ) {
            if (badgeContent != null) {
                badgeContent()
            } else if (badgeIcon != null) {
                OnbCircleBadge(icon = badgeIcon)
            }
            Spacer(Modifier.height(20.dp))
            Text(
                text = title,
                style = MaterialTheme.typography.displaySmall.copy(
                    fontSize = 33.sp,
                    lineHeight = 37.sp,
                    fontWeight = FontWeight.ExtraBold,
                    letterSpacing = (-0.045).em
                ),
                color = MaterialTheme.colorScheme.onBackground
            )
            if (subtitle != null) {
                Spacer(Modifier.height(8.dp))
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodyLarge.copy(fontSize = 15.5.sp),
                    color = ext.subtleText
                )
            }
            Spacer(Modifier.height(22.dp))
            content()
        }
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 26.dp)
                .padding(top = 6.dp, bottom = 20.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
            content = footer
        )
    }
}

@Composable
private fun OnbTutorialScaffold(
    stepTag: String,
    subtitle: String,
    onSkip: () -> Unit,
    onNext: () -> Unit,
    content: @Composable ColumnScope.() -> Unit
) {
    val ext = LocalAuralisColors.current
    val secondaryBg = if (ext.isDark) Color(0xFF2A2A2F) else Color(0xFFE8E8F0)

    Column(modifier = Modifier.fillMaxSize()) {
        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 24.dp)
                .padding(top = 46.dp, bottom = 12.dp)
        ) {
            Row(
                verticalAlignment = Alignment.Bottom,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    text = "Hướng dẫn",
                    style = MaterialTheme.typography.displaySmall.copy(
                        fontSize = 34.sp,
                        fontWeight = FontWeight.ExtraBold
                    ),
                    color = MaterialTheme.colorScheme.onBackground
                )
                Text(
                    text = stepTag,
                    style = MaterialTheme.typography.bodyMedium,
                    color = ext.subtleText,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(bottom = 5.dp)
                )
            }
            Spacer(Modifier.height(4.dp))
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodyMedium.copy(fontSize = 14.5.sp),
                color = ext.subtleText
            )
            Spacer(Modifier.height(20.dp))
            content()
        }

        // Emochy signature bottom bar: wide "Bỏ qua" pill + circular ">" next button
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 24.dp, vertical = 18.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            SpringPressable(
                onClick = onSkip,
                shape = CircleShape,
                modifier = Modifier.weight(1f)
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(52.dp)
                        .background(secondaryBg),
                    contentAlignment = Alignment.Center
                ) {
                    Text("Bỏ qua", style = MaterialTheme.typography.titleMedium, color = ext.subtleText)
                }
            }
            SpringPressable(onClick = onNext, shape = CircleShape) {
                Box(
                    modifier = Modifier
                        .size(52.dp)
                        .background(ext.chipSelectedBg),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                        contentDescription = "Tiếp theo",
                        tint = ext.chipSelectedFg,
                        modifier = Modifier.size(28.dp)
                    )
                }
            }
        }
    }
}

@Composable
private fun OnbCircleBadge(
    icon: ImageVector,
    size: androidx.compose.ui.unit.Dp = 42.dp
) {
    val ext = LocalAuralisColors.current
    val bg = if (ext.isDark) Color(0xFFDCDCE2) else Color(0xFF141418)
    val fg = if (ext.isDark) Color(0xFF16161A) else Color.White
    Box(
        modifier = Modifier
            .size(size)
            .clip(CircleShape)
            .background(bg),
        contentAlignment = Alignment.Center
    ) {
        Icon(icon, contentDescription = null, tint = fg, modifier = Modifier.size(size * 0.52f))
    }
}

@Composable
private fun OnbPillButton(
    text: String,
    primary: Boolean,
    onClick: () -> Unit
) {
    val ext = LocalAuralisColors.current
    val bg = when {
        primary && ext.isDark -> Color(0xFF5C5C62)
        primary && !ext.isDark -> Color(0xFF141418)
        ext.isDark -> Color(0xFF2C2C30)
        else -> Color(0xFFEAEAF2)
    }
    val fg = when {
        primary -> Color.White
        ext.isDark -> Color(0xFF9A9AA4)
        else -> Color(0xFF555562)
    }
    SpringPressable(onClick = onClick, shape = CircleShape, pressedScale = 0.97f, modifier = Modifier.fillMaxWidth()) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(52.dp)
                .background(bg),
            contentAlignment = Alignment.Center
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(text = text, style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold), color = fg)
                if (primary) {
                    Icon(Icons.AutoMirrored.Rounded.ArrowForward, null, tint = fg, modifier = Modifier.size(18.dp))
                }
            }
        }
    }
}
