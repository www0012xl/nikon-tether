package com.tether.d7100.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CenterFocusStrong
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.tether.d7100.camera.CameraRepository
import com.tether.d7100.camera.CameraSetting
import com.tether.d7100.camera.CaptureState
import com.tether.d7100.camera.LensState
import com.tether.d7100.camera.LiveViewPhase
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private val LiveBg = Color(0xFF0B0C0F)
private val LiveGreen = Color(0xFF32D74B)
private val LiveAmber = Color(0xFFFF9F0A)

/**
 * Full-screen Nikon live view: shows the JPEG stream fetched with GetLiveViewImg (0x9203), a
 * bottom strip of the current exposure values, and three controls — AF (Nikon AfDrive 0x90C1),
 * shutter (stops the stream, runs the normal capture pipeline, restarts the stream) and exit.
 * Failures are explained in plain Chinese with a retry button; the raw status code stays in the
 * small detail line only.
 */
@Composable
fun LiveViewScreen(
    repo: CameraRepository,
    lens: LensState,
    onClose: () -> Unit
) {
    val live by repo.liveView.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    var shotMsg by remember { mutableStateOf<String?>(null) }
    var shotOk by remember { mutableStateOf(true) }
    var shooting by remember { mutableStateOf(false) }
    val settings by repo.cameraSettings.collectAsStateWithLifecycle()
    var paramOpen by remember { mutableStateOf(false) }
    var pickerCode by remember { mutableStateOf<Int?>(null) }
    // lock the frame aspect to the first streamed frame so later frames never resize the stage
    var lockedAspect by remember { mutableStateOf(0f) }
    // keep the last frame on screen while the stream is briefly stopped for a still capture
    var lastFrame by remember { mutableStateOf<ImageBitmap?>(null) }
    LaunchedEffect(live.frame) {
        live.frame?.let { lastFrame = it }
    }

    DisposableEffect(Unit) {
        repo.startLiveView()
        onDispose { repo.stopLiveView() }
    }
    BackHandler { onClose() }

    fun takeShot() {
        if (shooting) return
        shooting = true
        shotMsg = null
        scope.launch {
            val res = repo.captureFromLiveView()
            when (res) {
                is CaptureState.Captured -> {
                    shotOk = true
                    shotMsg = "已拍摄 ${res.filename}"
                }
                is CaptureState.Error -> {
                    shotOk = false
                    shotMsg = res.message
                }
                else -> {}
            }
            shooting = false
            // resume the stream; cancelled automatically when the screen goes away
            repo.startLiveView()
            delay(2800)
            shotMsg = null
        }
    }

    val shownFrame = live.frame ?: lastFrame
    val streaming = live.phase == LiveViewPhase.STREAMING && live.frame != null
    val pill: String? = if (shooting && shotMsg == null) null else (shotMsg ?: live.focusMessage)
    val pillColor = when {
        shotMsg != null && !shotOk -> LiveAmber
        shotMsg != null -> LiveGreen
        live.focusMessage != null &&
            (live.focusMessage!!.contains("完成") || live.focusMessage!!.contains("合焦")) -> LiveGreen
        else -> LiveAmber
    }

    Box(
        Modifier
            .fillMaxSize()
            .background(LiveBg)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null
            ) { /* swallow taps so nothing under the overlay reacts */ }
    ) {
        Column(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .fillMaxHeight()
                .widthIn(max = 720.dp)
                .fillMaxWidth()
                .statusBarsPadding()
                .navigationBarsPadding()
        ) {
            // ---------------- top bar (fixed height; badge width is reserved so fps text changes
            // never reflow the title or resize the stage below)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(56.dp)
                    .padding(start = 14.dp, end = 14.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Pressable(onClick = onClose, scaleDown = 0.9f) {
                    Box(
                        modifier = Modifier
                            .size(40.dp)
                            .background(Color.White.copy(alpha = 0.08f), CircleShape)
                            .border(1.dp, Color.White.copy(alpha = 0.14f), CircleShape),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.KeyboardArrowDown,
                            contentDescription = "收起实时取景",
                            tint = Color.White,
                            modifier = Modifier.size(22.dp)
                        )
                    }
                }
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        text = "实时取景",
                        color = Color.White,
                        fontSize = 18.sp,
                        fontWeight = FontWeight.SemiBold,
                        letterSpacing = (-0.2).sp,
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis
                    )
                    Spacer(Modifier.height(1.dp))
                    Text(
                        text = when {
                            live.phase == LiveViewPhase.ERROR -> "未能启动取景"
                            shooting -> "快门工作中…"
                            live.phase == LiveViewPhase.STREAMING -> "Nikon 实时画面 · USB"
                            else -> "正在启动取景…"
                        },
                        color = Color.White.copy(alpha = 0.5f),
                        fontSize = 11.5.sp,
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                // always laid out with the same width so appearing / fps digits never shift layout
                Box(
                    modifier = Modifier
                        .width(146.dp)
                        .height(30.dp),
                    contentAlignment = Alignment.CenterEnd
                ) {
                    if (streaming || shooting) {
                        Row(
                            modifier = Modifier
                                .background(Color.White.copy(alpha = 0.08f), RoundedCornerShape(50))
                                .border(1.dp, Color.White.copy(alpha = 0.10f), RoundedCornerShape(50))
                                .padding(horizontal = 10.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            StatusDot(if (shooting) LiveAmber else LiveGreen, pulsing = true, size = 6.dp)
                            Spacer(Modifier.width(6.dp))
                            Text(
                                text = if (shooting) "拍摄中"
                                else String.format(java.util.Locale.US, "%.1f fps · %d×%d", live.fps, live.frameWidth, live.frameHeight),
                                style = TextStyle(
                                    color = Color.White.copy(alpha = 0.9f),
                                    fontSize = 11.5.sp,
                                    fontWeight = FontWeight.Medium,
                                    fontFeatureSettings = "tnum"
                                ),
                                maxLines = 1,
                                softWrap = false
                            )
                        }
                    }
                }
            }

            // ---------------- stage
            BoxWithConstraints(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp),
                contentAlignment = Alignment.Center
            ) {
                when {
                    live.phase == LiveViewPhase.ERROR -> {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            modifier = Modifier.padding(horizontal = 18.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(66.dp)
                                    .background(LiveAmber.copy(alpha = 0.12f), CircleShape),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.ErrorOutline,
                                    contentDescription = null,
                                    tint = LiveAmber,
                                    modifier = Modifier.size(34.dp)
                                )
                            }
                            Spacer(Modifier.height(16.dp))
                            Text(
                                text = live.error ?: "实时取景不可用",
                                color = Color.White,
                                fontSize = 16.5.sp,
                                fontWeight = FontWeight.SemiBold,
                                textAlign = TextAlign.Center
                            )
                            live.detail?.let { d ->
                                Spacer(Modifier.height(8.dp))
                                Text(
                                    text = d,
                                    color = Color.White.copy(alpha = 0.58f),
                                    fontSize = 12.5.sp,
                                    textAlign = TextAlign.Center,
                                    lineHeight = 18.sp
                                )
                            }
                            Spacer(Modifier.height(10.dp))
                            Text(
                                text = "请退出回放与菜单，把模式拨盘拨到 P/A/S/M，半按机身快门唤醒相机后再试。",
                                color = Color.White.copy(alpha = 0.42f),
                                fontSize = 11.5.sp,
                                textAlign = TextAlign.Center,
                                lineHeight = 16.sp
                            )
                            Spacer(Modifier.height(18.dp))
                            CapsuleButton(
                                text = "重试",
                                onClick = { repo.startLiveView() },
                                modifier = Modifier.width(168.dp)
                            )
                        }
                    }

                    shownFrame != null -> {
                        val aspect = if (live.frameHeight > 0 && live.frameWidth > 0) {
                            live.frameWidth.toFloat() / live.frameHeight
                        } else if (lastFrame != null) {
                            lastFrame!!.width.toFloat() / lastFrame!!.height.coerceAtLeast(1)
                        } else 3f / 2f
                        LaunchedEffect(aspect) {
                            if (lockedAspect == 0f && aspect > 0f) lockedAspect = aspect
                        }
                        // fit the frame inside the free area (landscape width is the limit on
                        // phones, height on wide windows — never let it overflow the column)
                        val safeAspect = (if (lockedAspect > 0f) lockedAspect else aspect).coerceIn(0.62f, 2.2f)
                        var frameW = maxWidth
                        var frameH = maxWidth / safeAspect
                        if (frameH > maxHeight) {
                            frameH = maxHeight
                            frameW = maxHeight * safeAspect
                        }
                        val shape = RoundedCornerShape(16.dp)
                        Box(
                            modifier = Modifier
                                .align(Alignment.Center)
                                .size(frameW, frameH)
                                .clip(shape)
                                .background(Color.Black)
                                .border(1.dp, Color.White.copy(alpha = 0.12f), shape)
                        ) {
                                Image(
                                    bitmap = shownFrame,
                                    contentDescription = "实时取景画面",
                                    contentScale = ContentScale.Fit,
                                    modifier = Modifier.fillMaxSize()
                                )
                                // retry after an error: last frame is still shown, mark it as stale
                                if (live.phase == LiveViewPhase.STARTING && !shooting) {
                                    Box(
                                        Modifier
                                            .fillMaxSize()
                                            .background(Color.Black.copy(alpha = 0.55f))
                                    )
                                    Row(
                                        modifier = Modifier.align(Alignment.Center),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        CircularProgressIndicator(
                                            color = Color.White,
                                            strokeWidth = 2.dp,
                                            modifier = Modifier.size(18.dp)
                                        )
                                        Spacer(Modifier.width(9.dp))
                                        Text(
                                            text = "正在重新启动取景…",
                                            color = Color.White.copy(alpha = 0.92f),
                                            fontSize = 12.5.sp,
                                            fontWeight = FontWeight.Medium
                                        )
                                    }
                                }
                                // subtle dim + spinner while a still is being captured (stream paused)
                                if (shooting) {
                                    Box(
                                        Modifier
                                            .fillMaxSize()
                                            .background(Color.Black.copy(alpha = 0.48f))
                                    )
                                    Column(
                                        modifier = Modifier.align(Alignment.Center),
                                        horizontalAlignment = Alignment.CenterHorizontally
                                    ) {
                                        CircularProgressIndicator(
                                            color = Color.White,
                                            strokeWidth = 2.4.dp,
                                            modifier = Modifier.size(30.dp)
                                        )
                                        Spacer(Modifier.height(10.dp))
                                        Text(
                                            text = "正在拍摄…",
                                            color = Color.White,
                                            fontSize = 13.sp,
                                            fontWeight = FontWeight.Medium
                                        )
                                    }
                                }
                        }
                    }

                    else -> {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            CircularProgressIndicator(
                                color = Color.White,
                                strokeWidth = 2.2.dp,
                                modifier = Modifier.size(30.dp)
                            )
                            Spacer(Modifier.height(14.dp))
                            Text(
                                text = "正在启动实时取景…",
                                color = Color.White.copy(alpha = 0.88f),
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Medium
                            )
                            Spacer(Modifier.height(6.dp))
                            Text(
                                text = "相机反光板会抬起，机身屏幕暂时黑屏",
                                color = Color.White.copy(alpha = 0.42f),
                                fontSize = 11.5.sp
                            )
                        }
                    }
                }
            }

            // ---------------- exposure strip (below the frame) in a fixed-height slot
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
                    .padding(horizontal = 12.dp),
                contentAlignment = Alignment.Center
            ) {
                if (shownFrame != null && live.phase != LiveViewPhase.ERROR) {
                    Row(
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        LiveValueChip(lens.apertureText ?: "—")
                        Spacer(Modifier.width(7.dp))
                        LiveValueChip(lens.shutterText ?: "—")
                        Spacer(Modifier.width(7.dp))
                        LiveValueChip(lens.iso?.let { "ISO $it" } ?: "—")
                        Spacer(Modifier.width(7.dp))
                        LiveValueChip(lens.focalLengthMm?.let { "${lens.focalText} mm" } ?: "—")
                        Spacer(Modifier.width(7.dp))
                        // opens the body-settings sheet (ISO / aperture / shutter / metering …)
                        Pressable(
                            onClick = {
                                paramOpen = true
                                repo.refreshCameraSettings()
                            },
                            scaleDown = 0.9f
                        ) {
                            Row(
                                modifier = Modifier
                                    .background(LiveGreen.copy(alpha = 0.16f), RoundedCornerShape(50))
                                    .border(1.dp, LiveGreen.copy(alpha = 0.42f), RoundedCornerShape(50))
                                    .padding(horizontal = 10.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Tune,
                                    contentDescription = "调整拍摄参数",
                                    tint = LiveGreen,
                                    modifier = Modifier.size(14.dp)
                                )
                                Spacer(Modifier.width(4.dp))
                                Text(
                                    text = "调参",
                                    color = LiveGreen,
                                    fontSize = 11.5.sp,
                                    fontWeight = FontWeight.SemiBold
                                )
                            }
                        }
                    }
                }
            }

            // ---------------- message pill (focus / capture result)
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(40.dp),
                contentAlignment = Alignment.Center
            ) {
                if (pill != null) {
                    Text(
                        text = pill,
                        color = pillColor,
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier
                            .background(Color(0xFF1B1D22).copy(alpha = 0.94f), RoundedCornerShape(50))
                            .border(1.dp, Color.White.copy(alpha = 0.12f), RoundedCornerShape(50))
                            .padding(horizontal = 14.dp, vertical = 7.dp)
                    )
                }
            }

            // ---------------- controls: AF · shutter · exit
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 36.dp, end = 36.dp, top = 2.dp, bottom = 16.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                // AF
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Pressable(
                        onClick = { if (!shooting) repo.liveViewFocus() },
                        scaleDown = 0.9f
                    ) {
                        Box(
                            modifier = Modifier
                                .size(58.dp)
                                .clip(CircleShape)
                                .background(
                                    if (live.focusing) Color.White.copy(alpha = 0.22f)
                                    else Color.White.copy(alpha = 0.08f)
                                )
                                .border(
                                    1.dp,
                                    Color.White.copy(alpha = if (live.focusing) 0.48f else 0.16f),
                                    CircleShape
                                ),
                            contentAlignment = Alignment.Center
                        ) {
                            if (live.focusing) {
                                CircularProgressIndicator(
                                    color = Color.White,
                                    strokeWidth = 2.dp,
                                    modifier = Modifier.size(22.dp)
                                )
                            } else {
                                Icon(
                                    imageVector = Icons.Rounded.CenterFocusStrong,
                                    contentDescription = "对焦",
                                    tint = Color.White,
                                    modifier = Modifier.size(26.dp)
                                )
                            }
                        }
                    }
                    Spacer(Modifier.height(7.dp))
                    Text(
                        text = if (live.focusing) "对焦中…" else "对焦",
                        color = Color.White.copy(alpha = 0.72f),
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.Medium
                    )
                }

                // Shutter
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Pressable(onClick = { takeShot() }, scaleDown = 0.9f) {
                        Box(
                            modifier = Modifier
                                .size(76.dp)
                                .clip(CircleShape)
                                .border(3.dp, Color.White.copy(alpha = 0.94f), CircleShape),
                            contentAlignment = Alignment.Center
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(58.dp)
                                    .clip(CircleShape)
                                    .background(
                                        if (shooting) Color.White.copy(alpha = 0.42f) else Color.White
                                    )
                            )
                        }
                    }
                    Spacer(Modifier.height(6.dp))
                    Text(
                        text = "快门",
                        color = Color.White.copy(alpha = 0.72f),
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.Medium
                    )
                }

                // Exit
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Pressable(onClick = onClose, scaleDown = 0.9f) {
                        Box(
                            modifier = Modifier
                                .size(58.dp)
                                .clip(CircleShape)
                                .background(Color.White.copy(alpha = 0.08f))
                                .border(1.dp, Color.White.copy(alpha = 0.16f), CircleShape),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Close,
                                contentDescription = "退出实时取景",
                                tint = Color.White,
                                modifier = Modifier.size(24.dp)
                            )
                        }
                    }
                    Spacer(Modifier.height(7.dp))
                    Text(
                        text = "退出",
                        color = Color.White.copy(alpha = 0.72f),
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.Medium
                    )
                }
            }
        }

        // ---- shooting-parameter sheet (dark variant for the live view)
        LiveParamsSheet(
            visible = paramOpen,
            settings = settings,
            onPick = { st -> pickerCode = st.code },
            onDismiss = { paramOpen = false }
        )

        // ---- value picker for the chosen setting (reuses the camera page's sheet)
        val picked = pickerCode?.let { code -> settings.firstOrNull { it.code == code } }
        if (picked != null) {
            SettingPickerSheet(
                visible = true,
                setting = picked,
                onDismiss = { pickerCode = null },
                onApply = { v -> repo.applyCameraSetting(picked.code, v) }
            )
        }
        LaunchedEffect(pickerCode, settings) {
            if (pickerCode != null && picked == null) pickerCode = null
        }
    }
}

/**
 * Bottom sheet listing the body settings the camera exposes (ISO, aperture, shutter, exposure
 * compensation, metering, focus mode, exposure program …). Editable rows open the shared
 * SettingPickerSheet; read-only rows are dimmed.
 */
@Composable
private fun LiveParamsSheet(
    visible: Boolean,
    settings: List<CameraSetting>,
    onPick: (CameraSetting) -> Unit,
    onDismiss: () -> Unit
) {
    val scrim by animateFloatAsState(
        targetValue = if (visible) 1f else 0f,
        animationSpec = tween(200),
        label = "liveParamsScrim"
    )
    Box(Modifier.fillMaxSize()) {
        Box(
            Modifier
                .fillMaxSize()
                .graphicsLayer { alpha = scrim }
                .background(Color.Black.copy(alpha = 0.46f))
                .then(
                    if (visible && settings.isNotEmpty()) Modifier.clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null
                    ) { onDismiss() } else Modifier
                )
        )
        Box(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
        ) {
            AnimatedVisibility(
                visible = visible,
                enter = slideInVertically(
                    animationSpec = spring(
                        dampingRatio = 0.86f,
                        stiffness = 380f
                    )
                ) { it } + fadeIn(tween(160)),
                exit = slideOutVertically(
                    tween(220)
                ) { it } + fadeOut(tween(140))
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .widthIn(max = 720.dp)
                        .clip(RoundedCornerShape(topStart = 30.dp, topEnd = 30.dp))
                        .background(Color(0xFF17191E))
                        .navigationBarsPadding()
                        .padding(start = 18.dp, end = 18.dp, top = 12.dp, bottom = 16.dp)
                ) {
                    Box(
                        Modifier
                            .align(Alignment.CenterHorizontally)
                            .size(38.dp, 4.dp)
                            .background(Color.White.copy(alpha = 0.24f), RoundedCornerShape(50))
                    )
                    Spacer(Modifier.height(14.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(
                                text = "拍摄参数",
                                color = Color.White,
                                fontSize = 18.sp,
                                fontWeight = FontWeight.Bold
                            )
                            Spacer(Modifier.height(2.dp))
                            Text(
                                text = "直接写入机身 · 被拒时会给出原因",
                                color = Color.White.copy(alpha = 0.5f),
                                fontSize = 11.5.sp
                            )
                        }
                        Pressable(onClick = onDismiss, scaleDown = 0.9f) {
                            Box(
                                modifier = Modifier
                                    .size(32.dp)
                                    .background(Color.White.copy(alpha = 0.08f), CircleShape),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Close,
                                    contentDescription = "关闭",
                                    tint = Color.White.copy(alpha = 0.8f),
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }
                    }
                    Spacer(Modifier.height(12.dp))
                    if (settings.isEmpty()) {
                        Text(
                            text = "还没有读取到机身参数，请稍后重试",
                            color = Color.White.copy(alpha = 0.55f),
                            fontSize = 13.sp,
                            modifier = Modifier.padding(vertical = 18.dp)
                        )
                    } else {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(max = 360.dp)
                                .verticalScroll(rememberScrollState()),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            settings.forEach { st ->
                                val editable = st.editable
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(14.dp))
                                        .background(Color.White.copy(alpha = if (editable) 0.07f else 0.035f))
                                        .then(
                                            if (editable) Modifier.clickable(
                                                interactionSource = remember { MutableInteractionSource() },
                                                indication = null
                                            ) { onPick(st) } else Modifier
                                        )
                                        .padding(horizontal = 14.dp, vertical = 13.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = st.label,
                                        color = Color.White.copy(alpha = 0.62f),
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.Medium
                                    )
                                    Spacer(Modifier.weight(1f))
                                    Text(
                                        text = st.valueText,
                                        color = if (editable) Color.White else Color.White.copy(alpha = 0.62f),
                                        fontSize = 15.5.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.widthIn(max = 190.dp)
                                    )
                                    if (editable) {
                                        Spacer(Modifier.width(4.dp))
                                        Icon(
                                            imageVector = Icons.Rounded.ChevronRight,
                                            contentDescription = null,
                                            tint = LiveGreen,
                                            modifier = Modifier.size(18.dp)
                                        )
                                    } else {
                                        Spacer(Modifier.width(22.dp))
                                    }
                                }
                            }
                        }
                    }
                    Spacer(Modifier.height(6.dp))
                }
            }
        }
    }
}

@Composable
private fun LiveValueChip(text: String) {
    Box(
        modifier = Modifier
            .background(Color.White.copy(alpha = 0.07f), RoundedCornerShape(50))
            .border(1.dp, Color.White.copy(alpha = 0.09f), RoundedCornerShape(50))
            .padding(horizontal = 11.dp, vertical = 5.dp)
    ) {
        Text(
            text = text,
            color = Color.White.copy(alpha = 0.88f),
            fontSize = 11.5.sp,
            fontWeight = FontWeight.Medium,
            maxLines = 1
        )
    }
}
