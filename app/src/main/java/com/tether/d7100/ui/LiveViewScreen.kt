package com.tether.d7100.ui

import com.tether.d7100.util.GlDiag
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.fadeOut
import androidx.compose.animation.fadeIn
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import kotlin.math.roundToInt
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.draw.shadow
import androidx.compose.foundation.layout.offset
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.animateColorAsState
import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.pm.ActivityInfo
import android.os.SystemClock
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.keyframes
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowBack
import androidx.compose.material.icons.rounded.CenterFocusStrong
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Fullscreen
import androidx.compose.material.icons.rounded.FullscreenExit
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.tether.d7100.camera.CameraRepository
import com.tether.d7100.camera.CameraSetting
import com.tether.d7100.camera.CaptureState
import com.tether.d7100.camera.LensState
import com.tether.d7100.camera.LiveViewPhase
import com.tether.d7100.camera.LiveViewState
import com.tether.d7100.camera.SettingOption
import com.tether.d7100.ptp.Ptp
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val LiveBg = Color(0xFF0B0C0F)
private val LiveGreen = Color(0xFF32D74B)
private val LiveAmber = Color(0xFFFF9F0A)

/** Parameters that are adjusted by dragging up / down on their box. */
private val NUMERIC_PARAM_CODES = listOf(
    Ptp.PROP_FNUMBER,
    Ptp.PROP_EXPOSURE_TIME,
    Ptp.PROP_EXPOSURE_INDEX,
    Ptp.PROP_EXPOSURE_BIAS
)

/** Discrete settings that cycle to the next option when tapped. */
private val MODE_PARAM_CODES = listOf(
    Ptp.PROP_EXPOSURE_PROGRAM,
    Ptp.PROP_METERING_MODE,
    Ptp.PROP_FOCUS_MODE
)

private data class ParamWrite(val code: Int, val value: Any?)

/**
 * Full-screen Nikon live view.
 *
 *  - Frame comes from GetLiveViewImg (0x9203); failures are explained in Chinese with a retry.
 *  - All body parameters are laid out as boxes under the frame: numeric ones (aperture, shutter,
 *    ISO, exposure compensation) pop with a jelly bounce and grow when tapped, then a vertical
 *    drag changes their value; mode ones (exposure program, metering, focus) bounce and cycle on
 *    tap. Tapping anywhere else shrinks the active box back.
 *  - Portrait follows the sensor via requestedOrientation=SENSOR; the top-right button forces
 *    landscape fullscreen (system bars hidden), and rotating the phone to landscape does the same.
 */
@Composable
fun LiveViewScreen(
    repo: CameraRepository,
    lens: LensState,
    onClose: () -> Unit
) {
    val live by repo.liveView.collectAsStateWithLifecycle()
    val camVideo by repo.cameraVideoMode.collectAsStateWithLifecycle()
    val settings by repo.cameraSettings.collectAsStateWithLifecycle()
    val recording by repo.recording.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    val haptic = LocalHapticFeedback.current
    val context = LocalContext.current
    val activity = remember(context) { context.findActivity() }
    val landscape = LocalConfiguration.current.let { it.screenWidthDp > it.screenHeightDp }

    var shotMsg by remember { mutableStateOf<String?>(null) }
    var shotOk by remember { mutableStateOf(true) }
    var shooting by remember { mutableStateOf(false) }
    // iOS-style capture mode: photo shutter or red movie record button
    var videoMode by remember { mutableStateOf(false) }
    // follow the camera's physical photo/movie dial: whenever the body reports a change the
    // switch mirrors it (a manual tap on the in-app switch stays until the dial moves again)
    LaunchedEffect(camVideo) {
        camVideo?.let { videoMode = it }
    }
    // landscape: the bottom parameter strip auto-hides after 3.5 s without interaction and
    // comes back when the viewfinder is tapped
    var paramsVisible by remember { mutableStateOf(true) }
    var paramsTouch by remember { mutableIntStateOf(0) }
    LaunchedEffect(paramsVisible, paramsTouch) {
        if (paramsVisible) {
            delay(3500)
            paramsVisible = false
        }
    }
    LaunchedEffect(landscape) {
        if (landscape) {
            paramsVisible = true
            paramsTouch++
        }
    }
    var recElapsed by remember { mutableStateOf(0L) }
    LaunchedEffect(recording.active, recording.startedAt) {
        if (!recording.active) {
            recElapsed = 0L
            return@LaunchedEffect
        }
        videoMode = true
        while (isActive) {
            recElapsed = (SystemClock.elapsedRealtime() - recording.startedAt).coerceAtLeast(0L)
            delay(250)
        }
    }
    // keep the last frame on screen while the stream is briefly stopped for a still capture
    var lastFrame by remember { mutableStateOf<ImageBitmap?>(null) }
    LaunchedEffect(live.frame) {
        live.frame?.let { lastFrame = it }
    }
    // lock the frame aspect to the first streamed frame so later frames never resize the stage
    var lockedAspect by remember { mutableStateOf(0f) }

    // ---- parameter boxes
    var activeCode by remember { mutableStateOf<Int?>(null) }
    // long-press on a parameter box opens the full option list for that box
    var pickerCode by remember { mutableStateOf<Int?>(null) }
    fun lockedOf(code: Int): Boolean {
        val mode = (settings.firstOrNull { it.code == Ptp.PROP_EXPOSURE_PROGRAM }?.rawValue as? Number)?.toInt()
        return when (code) {
            // in P/S the body chooses the aperture; in P/A the body chooses the shutter; in M there
            // is no exposure compensation - lock those boxes instead of failing the write
            Ptp.PROP_FNUMBER -> mode == 2 || mode == 4
            Ptp.PROP_EXPOSURE_TIME -> mode == 2 || mode == 3
            Ptp.PROP_EXPOSURE_BIAS -> mode == 1
            else -> false
        }
    }
    val overrides = remember { mutableStateMapOf<Int, SettingOption>() }
    var paramMsg by remember { mutableStateOf<String?>(null) }
    val writeChannel = remember { Channel<ParamWrite>(Channel.CONFLATED) }

    // ---- lifecycle: start the stream, follow the sensor, restore everything on leave
    DisposableEffect(Unit) {
        GlDiag.log = { repo.note(it) }
        repo.note("进入实时取景")
        // make sure the body settings are loaded (the boxes fall back to a read-only row otherwise)
        repo.refreshCameraSettings()
        repo.startLiveView()
        val act = activity
        val prev = act?.requestedOrientation
        if (act != null) {
            runCatching { act.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR }
        }
        onDispose {
            repo.note("离开实时取景页面")
            repo.stopLiveView()
            if (act != null) {
                runCatching {
                    act.requestedOrientation = prev ?: ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
                }
            }
        }
    }
    // fullscreen: system bars are hidden whenever the viewfinder is in landscape
    DisposableEffect(landscape) {
        val w = activity?.window
        val ctrl = w?.let { WindowCompat.getInsetsController(it, it.decorView) }
        if (ctrl != null) {
            if (landscape) {
                ctrl.systemBarsBehavior =
                    WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                ctrl.hide(WindowInsetsCompat.Type.systemBars())
            } else {
                ctrl.show(WindowInsetsCompat.Type.systemBars())
            }
        }
        onDispose {
            if (landscape) runCatching { ctrl?.show(WindowInsetsCompat.Type.systemBars()) }
        }
    }
    BackHandler {
        if (landscape) {
            runCatching { activity?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_PORTRAIT }
        } else {
            onClose()
        }
    }

    fun toggleFullscreen() {
        val act = activity ?: return
        repo.note(if (landscape) "实时取景：退出横屏全屏" else "实时取景：进入横屏全屏")
        runCatching {
            act.requestedOrientation =
                if (landscape) ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
                else ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        }
    }

    // numeric values are written one at a time; the last dragged value always wins
    LaunchedEffect(Unit) {
        while (isActive) {
            val w = writeChannel.receiveCatching().getOrNull() ?: break
            val res = withContext(NonCancellable) { repo.applyCameraSetting(w.code, w.value) }
            // on success the override stays (it is the base for the next drag step); on failure
            // drop it so the box falls back to the value the camera actually reports
            res.exceptionOrNull()?.let { e ->
                val ov = overrides[w.code]
                if (ov != null && sameOptionValue(ov.value, w.value)) overrides.remove(w.code)
                paramMsg = e.message ?: "未能修改参数"
            }
        }
    }
    LaunchedEffect(paramMsg) {
        if (paramMsg != null) {
            delay(2600)
            paramMsg = null
        }
    }

    // every parameter box is shown; read-only properties (e.g. exposure program / metering /
    // focus mode on most bodies) are display-only — ParamChip ignores taps / drags for them
    val numeric = remember(settings) {
        NUMERIC_PARAM_CODES.mapNotNull { code -> settings.firstOrNull { it.code == code } }
    }
    val modes = remember(settings) {
        MODE_PARAM_CODES.mapNotNull { code -> settings.firstOrNull { it.code == code } }
    }
    // the camera was adjusted externally (physical dial / button): the repo polls the body
    // settings during live view, so when a setting's real value no longer matches the local
    // override, drop the override and let the box follow the new value from the camera
    LaunchedEffect(settings) {
        val byCode = settings.associateBy { it.code }
        for (code in overrides.keys.toList()) {
            val st = byCode[code] ?: continue
            val ov = overrides[code] ?: continue
            if (!sameOptionValue(ov.value, st.rawValue)) overrides.remove(code)
        }
    }
    fun labelOf(st: CameraSetting): String = overrides[st.code]?.label ?: st.valueText
    fun indexOf(st: CameraSetting): Int {
        val cur = overrides[st.code]?.value ?: st.rawValue
        val hit = st.options.indexOfFirst { sameOptionValue(it.value, cur) }
        if (hit >= 0) return hit
        val sel = st.options.indexOfFirst { it.selected }
        return if (sel >= 0) sel else 0
    }
    fun adjust(st: CameraSetting, dir: Int) {
        if (!st.editable || st.options.size < 2) return
        val i = indexOf(st)
        val n = (i + dir).coerceIn(0, st.options.lastIndex)
        if (n == i) return
        val opt = st.options[n]
        overrides[st.code] = opt
        writeChannel.trySend(ParamWrite(st.code, opt.value))
    }
    fun cycle(st: CameraSetting) {
        if (!st.editable || st.options.size < 2) return
        val opt = st.options[(indexOf(st) + 1) % st.options.size]
        overrides[st.code] = opt
        writeChannel.trySend(ParamWrite(st.code, opt.value))
    }
    fun activate(st: CameraSetting) {
        if (!st.editable || st.options.size < 2) return
        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
        activeCode = st.code
    }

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
            repo.startLiveView()
            delay(2800)
            shotMsg = null
        }
    }

    val shownFrame = live.frame ?: lastFrame
    val streaming = live.phase == LiveViewPhase.STREAMING && live.frame != null
    val recResult = recording.resultText
    val pill: String? = if (shooting && shotMsg == null) null
    else (shotMsg ?: recResult ?: paramMsg ?: live.focusMessage)
    val pillColor = when {
        shotMsg != null && !shotOk -> LiveAmber
        shotMsg != null -> LiveGreen
        recResult != null -> if (recording.resultOk) LiveGreen else LiveAmber
        paramMsg != null -> LiveAmber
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
            ) { activeCode = null }
    ) {
        if (landscape) {
            // ============================================================ landscape fullscreen
            // frame fills the screen behind translucent overlays
            Box(
                modifier = Modifier.fillMaxSize(),
                contentAlignment = Alignment.Center
            ) {
                when {
                    live.phase == LiveViewPhase.ERROR -> LiveErrorContent(
                        error = live.error,
                        detail = live.detail,
                        onRetry = { repo.startLiveView() }
                    )

                    shownFrame != null -> {
                        Image(
                            bitmap = shownFrame,
                            contentDescription = "实时取景画面",
                            contentScale = ContentScale.Fit,
                            modifier = Modifier
                                .fillMaxSize()
                                .pointerInput(Unit) {
                                    detectTapGestures {
                                        paramsVisible = !paramsVisible
                                        paramsTouch++
                                    }
                                }
                        )
                        FrameStatusOverlay(live, shooting)
                    }

                    else -> LiveStartingContent()
                }
            }
            // scrims keep the overlaid controls legible over bright frames
            Box(
                Modifier
                    .align(Alignment.TopCenter)
                    .fillMaxWidth()
                    .height(68.dp)
                    .background(
                        Brush.verticalGradient(
                            listOf(Color.Black.copy(alpha = 0.62f), Color.Transparent)
                        )
                    )
            )
            Box(
                Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .height(150.dp)
                    .background(
                        Brush.verticalGradient(
                            listOf(Color.Transparent, Color.Black.copy(alpha = 0.86f))
                        )
                    )
            )
            // right-edge scrim so the AF / shutter cluster stays legible over a bright frame
            Box(
                Modifier
                    .align(Alignment.CenterEnd)
                    .fillMaxHeight()
                    .width(104.dp)
                    .background(
                        Brush.horizontalGradient(
                            listOf(Color.Transparent, Color.Black.copy(alpha = 0.46f))
                        )
                    )
            )
            // top bar
            Row(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .fillMaxWidth()
                    .padding(start = 12.dp, end = 12.dp, top = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(Modifier.weight(1f)) {
                    Text(
                        text = "实时取景",
                        color = Color.White,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.SemiBold,
                        letterSpacing = (-0.2).sp,
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = liveSubtitle(live, shooting),
                        color = Color.White.copy(alpha = 0.55f),
                        fontSize = 10.5.sp,
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                if (recording.active) {
                    RecBadge(recElapsed)
                    Spacer(Modifier.width(8.dp))
                }
                LiveFpsBadge(live, streaming, shooting)
                Spacer(Modifier.width(8.dp))
                // exit live view: top-right corner
                LiveIconButton(
                    icon = Icons.Rounded.Close,
                    description = "退出实时取景",
                    size = 36.dp,
                    iconSize = 20.dp,
                    onClick = onClose
                )
            }
            // fullscreen toggle: bottom-right corner
            LiveIconButton(
                icon = Icons.Rounded.FullscreenExit,
                description = "退出全屏",
                size = 36.dp,
                iconSize = 20.dp,
                onClick = { toggleFullscreen() },
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(end = 12.dp, bottom = 10.dp)
            )
            // right-side AF + shutter
            Column(
                modifier = Modifier
                    .align(Alignment.CenterEnd)
                    .padding(end = 14.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                CaptureModeSwitch(
                    videoMode = videoMode,
                    enabled = !recording.active && !recording.busy && !shooting,
                    onChange = {
                        if (it != videoMode) repo.note("取景模式切换为：" + if (it) "视频" else "照片")
                        videoMode = it
                    }
                )
                LiveAfButton(
                    focusing = live.focusing,
                    size = 48.dp,
                    iconSize = 22.dp,
                    labelSize = 10.sp,
                    enabled = !shooting && !recording.active && !recording.busy,
                    onClick = {
                        repo.note("实时取景：对焦")
                        repo.liveViewFocus()
                    }
                )
                if (videoMode) {
                    LiveRecordButton(
                        active = recording.active,
                        busy = recording.busy,
                        outer = 64.dp,
                        inner = 48.dp,
                        stopSize = 24.dp,
                        labelSize = 10.sp,
                        onClick = {
                            if (recording.active) repo.stopLiveRecording()
                            else repo.startLiveRecording()
                        }
                    )
                } else {
                    LiveShutterButton(
                        shooting = shooting,
                        outer = 64.dp,
                        inner = 48.dp,
                        labelSize = 10.sp,
                        onClick = { takeShot() }
                    )
                }
            }
            // bottom: message pill + every adjustable parameter in one scrollable row
            Column(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(start = 10.dp, end = 10.dp, bottom = 8.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                LivePillSlot(pill, pillColor, 30.dp)
                // parameter strip: centred under the frame, auto-hides when idle, any touch on
                // the strip restarts the countdown
                AnimatedVisibility(
                    visible = paramsVisible,
                    enter = fadeIn(tween(180)) + slideInVertically(tween(220)) { it / 3 },
                    exit = fadeOut(tween(200)) + slideOutVertically(tween(220)) { it / 3 }
                ) {
                if (live.phase != LiveViewPhase.ERROR) {
                    if (numeric.isEmpty() && modes.isEmpty()) {
                        FallbackExposureRow(lens, compact = true)
                    } else {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(end = 44.dp)
                                .horizontalScroll(rememberScrollState())
                                .pointerInput(Unit) {
                                    awaitPointerEventScope {
                                        while (true) {
                                            awaitPointerEvent()
                                            paramsTouch++
                                        }
                                    }
                                }
                                .padding(horizontal = 4.dp, vertical = 5.dp),
                            horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally)
                        ) {
                            (numeric + modes).forEach { st ->
                                ParamChip(
                                    st = st,
                                    valueLabel = labelOf(st),
                                    active = activeCode == st.code,
                                    compact = true,
                                    enabled = !lockedOf(st.code),
                                    onLongPress = { pickerCode = st.code },
                                    onActivate = { activate(st) },
                                    onCycle = {
                                        activeCode = null
                                        cycle(st)
                                    },
                                    onAdjust = { dir -> adjust(st, dir) },
                                    modifier = Modifier.width(96.dp)
                                )
                            }
                        }
                    }
                }
                }
            }
        } else {
            // ============================================================ portrait
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .statusBarsPadding()
                    .navigationBarsPadding()
            ) {
                // ---- top bar: title block on the left, exit button on the right; fixed height
                // with badges keeping constant width
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(60.dp)
                        .padding(start = 20.dp, end = 14.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(Modifier.weight(1f).padding(end = 8.dp)) {
                        Text(
                            text = "实时取景",
                            color = Color.White,
                            fontSize = 20.sp,
                            fontWeight = FontWeight.Bold,
                            letterSpacing = (-0.3).sp,
                            maxLines = 1,
                            softWrap = false,
                            overflow = TextOverflow.Ellipsis
                        )
                        Spacer(Modifier.height(2.dp))
                        Text(
                            text = liveSubtitle(live, shooting),
                            color = Color.White.copy(alpha = 0.52f),
                            fontSize = 11.5.sp,
                            letterSpacing = 0.2.sp,
                            maxLines = 1,
                            softWrap = false,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    // exit live view: top-right corner (moved up from the bottom bar)
                    LiveIconButton(
                        icon = Icons.Rounded.Close,
                        description = "退出实时取景",
                        size = 38.dp,
                        iconSize = 21.dp,
                        onClick = onClose
                    )
                }

                // ---- stage
                BoxWithConstraints(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp),
                    contentAlignment = Alignment.Center
                ) {
                    when {
                        live.phase == LiveViewPhase.ERROR -> LiveErrorContent(
                            error = live.error,
                            detail = live.detail,
                            onRetry = { repo.startLiveView() }
                        )

                        shownFrame != null -> {
                            val aspect = frameAspect(live, lastFrame)
                            LaunchedEffect(aspect) {
                                if (lockedAspect == 0f && aspect > 0f) lockedAspect = aspect
                            }
                            val safeAspect =
                                (if (lockedAspect > 0f) lockedAspect else aspect).coerceIn(0.62f, 2.2f)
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
                                FrameStatusOverlay(live, shooting)
                            }
                        }

                        else -> LiveStartingContent()
                    }
                    if (recording.active) {
                        Box(
                            modifier = Modifier
                                .align(Alignment.TopStart)
                                .padding(top = 2.dp)
                        ) {
                            RecBadge(recElapsed)
                        }
                    }
                    Box(
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .padding(top = 2.dp)
                    ) {
                        LiveFpsBadge(live, streaming, shooting)
                    }
                }

                // ---- every adjustable parameter: numeric row + mode row
                if (live.phase != LiveViewPhase.ERROR) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        if (numeric.isEmpty() && modes.isEmpty()) {
                            FallbackExposureRow(lens, compact = false)
                        } else {
                            if (numeric.isNotEmpty()) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(7.dp)
                                ) {
                                    numeric.forEach { st ->
                                        ParamChip(
                                            st = st,
                                            valueLabel = labelOf(st),
                                            active = activeCode == st.code,
                                            compact = false,
                                            enabled = !lockedOf(st.code),
                                            onLongPress = { pickerCode = st.code },
                                            onActivate = { activate(st) },
                                            onCycle = {
                                                activeCode = null
                                                cycle(st)
                                            },
                                            onAdjust = { dir -> adjust(st, dir) },
                                            modifier = Modifier.weight(1f)
                                        )
                                    }
                                }
                            }
                            if (modes.isNotEmpty()) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(7.dp)
                                ) {
                                    modes.forEach { st ->
                                        ParamChip(
                                            st = st,
                                            valueLabel = labelOf(st),
                                            active = activeCode == st.code,
                                            compact = false,
                                            enabled = !lockedOf(st.code),
                                            onLongPress = { pickerCode = st.code },
                                            onActivate = { activate(st) },
                                            onCycle = {
                                                activeCode = null
                                                cycle(st)
                                            },
                                            onAdjust = { dir -> adjust(st, dir) },
                                            modifier = Modifier.weight(1f)
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                // ---- message pill (focus / capture / parameter result)
                Box(
                    modifier = Modifier
                        .padding(top = 8.dp)
                        .fillMaxWidth(),
                    contentAlignment = Alignment.Center
                ) {
                    LivePillSlot(pill, pillColor, 38.dp)
                }

                // ---- mode switch (照片 / 视频), iOS camera style
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 2.dp),
                    contentAlignment = Alignment.Center
                ) {
                    CaptureModeSwitch(
                        videoMode = videoMode,
                        enabled = !recording.active && !recording.busy && !shooting,
                        onChange = { videoMode = it }
                    )
                }

                // ---- controls: AF · shutter/record · exit
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 32.dp, end = 32.dp, top = 6.dp, bottom = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    LiveAfButton(
                        focusing = live.focusing,
                        size = 58.dp,
                        iconSize = 26.dp,
                        labelSize = 11.5.sp,
                        enabled = !shooting && !recording.active && !recording.busy,
                        onClick = {
                        repo.note("实时取景：对焦")
                        repo.liveViewFocus()
                    }
                    )
                    if (videoMode) {
                        LiveRecordButton(
                            active = recording.active,
                            busy = recording.busy,
                            outer = 76.dp,
                            inner = 56.dp,
                            stopSize = 26.dp,
                            labelSize = 11.5.sp,
                            onClick = {
                                if (recording.active) repo.stopLiveRecording()
                                else repo.startLiveRecording()
                            }
                        )
                    } else {
                        LiveShutterButton(
                            shooting = shooting,
                            outer = 76.dp,
                            inner = 58.dp,
                            labelSize = 11.5.sp,
                            onClick = { takeShot() }
                        )
                    }
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        LiveIconButton(
                            icon = Icons.Rounded.Fullscreen,
                            description = "全屏横屏",
                            size = 58.dp,
                            iconSize = 24.dp,
                            onClick = { toggleFullscreen() }
                        )
                        Spacer(Modifier.height(7.dp))
                        Text(
                            text = "全屏",
                            color = Color.White.copy(alpha = 0.72f),
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.Medium
                        )
                    }
                }
            }
        }
        // ---- long-press option picker: every mode/number box can pop its full choice list
        val pickerSt = pickerCode?.let { code -> settings.firstOrNull { it.code == code } }
        if (pickerSt != null) {
            ParamOptionsSheet(
                st = pickerSt,
                currentLabel = labelOf(pickerSt),
                onPick = { opt ->
                    overrides[pickerSt.code] = opt
                    writeChannel.trySend(ParamWrite(pickerSt.code, opt.value))
                    pickerCode = null
                },
                onDismiss = { pickerCode = null }
            )
        }
    }
}

/**
 * Bottom sheet listing every option of one parameter box. Opened by long-pressing the box; the
 * plain tap still cycles to the next choice and numeric boxes still drag.
 */
@Composable
private fun ParamOptionsSheet(
    st: CameraSetting,
    currentLabel: String,
    onPick: (com.tether.d7100.camera.SettingOption) -> Unit,
    onDismiss: () -> Unit
) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.55f))
            .clickable(
                interactionSource = remember { androidx.compose.foundation.interaction.MutableInteractionSource() },
                indication = null,
                onClick = onDismiss
            )
    ) {
        Column(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .fillMaxHeight(0.62f)
                .clip(RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp))
                .background(Color(0xFF1C1D21))
                .clickable(
                    interactionSource = remember { androidx.compose.foundation.interaction.MutableInteractionSource() },
                    indication = null,
                    onClick = {}
                )
                .navigationBarsPadding()
                .padding(horizontal = 18.dp, vertical = 14.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(
                        text = st.label,
                        color = Color.White,
                        fontSize = 17.sp,
                        fontWeight = FontWeight.Bold
                    )
                    Spacer(Modifier.height(2.dp))
                    Text(
                        text = "当前：$currentLabel · 共 ${st.options.size} 个选项",
                        color = Color.White.copy(alpha = 0.55f),
                        fontSize = 12.sp
                    )
                }
                Pressable(onClick = onDismiss, scaleDown = 0.9f) {
                    Box(
                        modifier = Modifier
                            .size(34.dp)
                            .background(Color.White.copy(alpha = 0.10f), CircleShape),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Close,
                            contentDescription = "关闭",
                            tint = Color.White,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
            }
            Spacer(Modifier.height(10.dp))
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .verticalScroll(rememberScrollState())
            ) {
                st.options.forEach { opt ->
                    val selected = opt.selected
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 3.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(if (selected) LiveGreen.copy(alpha = 0.22f) else Color.White.copy(alpha = 0.06f))
                            .clickable { onPick(opt) }
                            .padding(horizontal = 14.dp, vertical = 11.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = opt.label,
                            color = if (selected) LiveGreen else Color.White,
                            fontSize = 15.sp,
                            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                            modifier = Modifier.weight(1f)
                        )
                        if (selected) {
                            Text(
                                text = "当前",
                                color = LiveGreen,
                                fontSize = 11.5.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    }
                }
            }
        }
    }
}

private fun Context.findActivity(): Activity? {
    var c: Context? = this
    while (c is ContextWrapper) {
        if (c is Activity) return c
        c = c.baseContext
    }
    return null
}

private fun sameOptionValue(a: Any?, b: Any?): Boolean {
    if (a == null || b == null) return a == b
    if (a is Number && b is Number) return kotlin.math.abs(a.toDouble() - b.toDouble()) < 1e-6
    return a == b
}

private fun liveSubtitle(live: LiveViewState, shooting: Boolean): String = when {
    live.phase == LiveViewPhase.ERROR -> "未能启动取景"
    shooting -> "快门工作中…"
    live.phase == LiveViewPhase.STREAMING -> "Nikon 实时画面 · USB"
    else -> "正在启动取景…"
}

private fun frameAspect(live: LiveViewState, lastFrame: ImageBitmap?): Float = when {
    live.frameHeight > 0 && live.frameWidth > 0 -> live.frameWidth.toFloat() / live.frameHeight
    lastFrame != null -> lastFrame.width.toFloat() / lastFrame.height.coerceAtLeast(1)
    else -> 3f / 2f
}

@Composable
private fun LiveIconButton(
    icon: ImageVector,
    description: String,
    size: Dp,
    iconSize: Dp,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Pressable(modifier = modifier, onClick = onClick, scaleDown = 0.9f) {
        Box(
            modifier = Modifier
                .size(size)
                .background(Color.White.copy(alpha = 0.08f), CircleShape)
                .border(1.dp, Color.White.copy(alpha = 0.14f), CircleShape),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = icon,
                contentDescription = description,
                tint = Color.White,
                modifier = Modifier.size(iconSize)
            )
        }
    }
}

@Composable
private fun LiveAfButton(
    focusing: Boolean,
    size: Dp,
    iconSize: Dp,
    labelSize: TextUnit,
    enabled: Boolean,
    onClick: () -> Unit
) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Pressable(onClick = { if (enabled) onClick() }, scaleDown = 0.9f) {
            Box(
                modifier = Modifier
                    .size(size)
                    .clip(CircleShape)
                    .background(
                        if (focusing) Color.White.copy(alpha = 0.22f)
                        else Color.White.copy(alpha = 0.08f)
                    )
                    .border(
                        1.dp,
                        Color.White.copy(alpha = if (focusing) 0.48f else 0.16f),
                        CircleShape
                    ),
                contentAlignment = Alignment.Center
            ) {
                if (focusing) {
                    CircularProgressIndicator(
                        color = Color.White,
                        strokeWidth = 2.dp,
                        modifier = Modifier.size(size * 0.38f)
                    )
                } else {
                    Icon(
                        imageVector = Icons.Rounded.CenterFocusStrong,
                        contentDescription = "对焦",
                        tint = Color.White,
                        modifier = Modifier.size(iconSize)
                    )
                }
            }
        }
        Spacer(Modifier.height(7.dp))
        Text(
            text = if (focusing) "对焦中…" else "对焦",
            color = Color.White.copy(alpha = 0.72f),
            fontSize = labelSize,
            fontWeight = FontWeight.Medium
        )
    }
}

@Composable
private fun LiveShutterButton(
    shooting: Boolean,
    outer: Dp,
    inner: Dp,
    labelSize: TextUnit,
    onClick: () -> Unit
) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Pressable(onClick = onClick, scaleDown = 0.9f) {
            Box(
                modifier = Modifier
                    .size(outer)
                    .clip(CircleShape)
                    .border(3.dp, Color.White.copy(alpha = 0.94f), CircleShape),
                contentAlignment = Alignment.Center
            ) {
                Box(
                    modifier = Modifier
                        .size(inner)
                        .clip(CircleShape)
                        .background(if (shooting) Color.White.copy(alpha = 0.42f) else Color.White)
                )
            }
        }
        Spacer(Modifier.height(6.dp))
        Text(
            text = "快门",
            color = Color.White.copy(alpha = 0.72f),
            fontSize = labelSize,
            fontWeight = FontWeight.Medium
        )
    }
}

private fun formatRecordElapsed(ms: Long): String {
    val total = (ms / 1000).coerceAtLeast(0)
    return "%02d:%02d".format(total / 60, total % 60)
}

/** Red pulsing dot + REC + elapsed time shown while the camera is recording a movie. */
@Composable
private fun RecBadge(elapsedMs: Long) {
    Row(
        modifier = Modifier
            .background(Color.Black.copy(alpha = 0.58f), RoundedCornerShape(50))
            .border(1.dp, Color.White.copy(alpha = 0.16f), RoundedCornerShape(50))
            .padding(horizontal = 10.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        StatusDot(Color(0xFFFF453A), pulsing = true, size = 7.dp)
        Spacer(Modifier.width(6.dp))
        Text(
            text = "REC ${formatRecordElapsed(elapsedMs)}",
            style = TextStyle(
                color = Color.White,
                fontSize = 11.5.sp,
                fontWeight = FontWeight.Bold,
                fontFeatureSettings = "tnum"
            ),
            maxLines = 1,
            softWrap = false
        )
    }
}

/**
 * iOS-style segmented switch between photo and movie modes: the white thumb slides to the
 * selected side with a soft spring, label colours cross-fade and a short scale bounce marks the
 * change. Used both in portrait and in the landscape side rail.
 */
@Composable
private fun CaptureModeSwitch(
    videoMode: Boolean,
    enabled: Boolean,
    onChange: (Boolean) -> Unit
) {
    val optionW = 58.dp
    val optionH = 28.dp
    val thumbOffset by animateDpAsState(
        targetValue = if (videoMode) optionW else 0.dp,
        animationSpec = spring(dampingRatio = 0.68f, stiffness = 420f),
        label = "modeThumb"
    )
    val photoColor by animateColorAsState(
        targetValue = if (videoMode) Color.White.copy(alpha = 0.66f) else Color(0xFF111113),
        animationSpec = tween(200),
        label = "modePhoto"
    )
    val videoColor by animateColorAsState(
        targetValue = if (videoMode) Color(0xFF111113) else Color.White.copy(alpha = 0.66f),
        animationSpec = tween(200),
        label = "modeVideo"
    )
    // small pop when the selection changes
    var bounce by remember { mutableIntStateOf(0) }
    var lastVideo by remember { mutableStateOf(videoMode) }
    LaunchedEffect(videoMode) {
        if (videoMode != lastVideo) {
            lastVideo = videoMode
            bounce++
        }
    }
    val pop = remember { Animatable(1f) }
    LaunchedEffect(bounce) {
        if (bounce == 0) return@LaunchedEffect
        pop.snapTo(0.94f)
        pop.animateTo(
            targetValue = 1f,
            animationSpec = spring(dampingRatio = 0.45f, stiffness = 520f)
        )
    }
    Box(
        modifier = Modifier
            .graphicsLayer {
                scaleX = pop.value
                scaleY = pop.value
            }
            .clip(RoundedCornerShape(50))
            .background(Color.White.copy(alpha = 0.10f))
            .border(1.dp, Color.White.copy(alpha = 0.12f), RoundedCornerShape(50))
            .padding(3.dp)
    ) {
        // sliding white thumb
        Box(
            modifier = Modifier
                .offset { IntOffset(thumbOffset.roundToPx(), 0) }
                .width(optionW)
                .height(optionH)
                .shadow(2.dp, RoundedCornerShape(50))
                .clip(RoundedCornerShape(50))
                .background(Color.White)
        )
        Row(verticalAlignment = Alignment.CenterVertically) {
            listOf(false to "照片", true to "视频").forEach { (isVideo, label) ->
                val selected = videoMode == isVideo
                Box(
                    modifier = Modifier
                        .width(optionW)
                        .height(optionH)
                        .clip(RoundedCornerShape(50))
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                            enabled = enabled && !selected
                        ) { onChange(isVideo) },
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = label,
                        color = if (isVideo) videoColor else photoColor,
                        fontSize = 12.5.sp,
                        fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                        maxLines = 1
                    )
                }
            }
        }
    }
}

/**
 * Big red record button for the movie mode: a red dot starts recording, a red rounded square stops
 * it; while a start/stop command is being processed a spinner replaces the glyph.
 */
@Composable
private fun LiveRecordButton(
    active: Boolean,
    busy: Boolean,
    outer: Dp,
    inner: Dp,
    stopSize: Dp,
    labelSize: TextUnit,
    onClick: () -> Unit
) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Pressable(onClick = { if (!busy) onClick() }, scaleDown = 0.9f) {
            Box(
                modifier = Modifier
                    .size(outer)
                    .clip(CircleShape)
                    .border(3.dp, Color.White.copy(alpha = if (busy) 0.45f else 0.94f), CircleShape),
                contentAlignment = Alignment.Center
            ) {
                if (busy) {
                    CircularProgressIndicator(
                        color = Color.White,
                        strokeWidth = 2.4.dp,
                        modifier = Modifier.size(outer * 0.36f)
                    )
                } else if (active) {
                    Box(
                        modifier = Modifier
                            .size(stopSize)
                            .clip(RoundedCornerShape(6.dp))
                            .background(Color(0xFFFF3B30))
                    )
                } else {
                    Box(
                        modifier = Modifier
                            .size(inner)
                            .clip(CircleShape)
                            .background(Color(0xFFFF3B30))
                    )
                }
            }
        }
        Spacer(Modifier.height(6.dp))
        Text(
            text = when {
                busy && active -> "处理中…"
                busy -> "启动中…"
                active -> "停止"
                else -> "录像"
            },
            color = Color.White.copy(alpha = 0.72f),
            fontSize = labelSize,
            fontWeight = FontWeight.Medium
        )
    }
}

@Composable
private fun LiveFpsBadge(live: LiveViewState, streaming: Boolean, shooting: Boolean) {
    // fixed width container: appearing or changing digits never shifts neighbouring content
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
                    else String.format(
                        java.util.Locale.US,
                        "%.1f fps · %d×%d",
                        live.fps,
                        live.frameWidth,
                        live.frameHeight
                    ),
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

@Composable
private fun LivePillSlot(text: String?, color: Color, height: Dp) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(height),
        contentAlignment = Alignment.Center
    ) {
        if (text != null) {
            Text(
                text = text,
                color = color,
                fontSize = 12.5.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .background(Color(0xFF1B1D22).copy(alpha = 0.94f), RoundedCornerShape(50))
                    .border(1.dp, Color.White.copy(alpha = 0.12f), RoundedCornerShape(50))
                    .padding(horizontal = 14.dp, vertical = 7.dp)
            )
        }
    }
}

/** Dimmed last frame / capture spinner drawn over the viewfinder. */
@Composable
private fun BoxScope.FrameStatusOverlay(live: LiveViewState, shooting: Boolean) {
    if (live.phase == LiveViewPhase.STARTING && !shooting) {
        Box(
            Modifier
                .matchParentSize()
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
    if (shooting) {
        Box(
            Modifier
                .matchParentSize()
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

@Composable
private fun LiveErrorContent(error: String?, detail: String?, onRetry: () -> Unit) {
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
            text = error ?: "实时取景不可用",
            color = Color.White,
            fontSize = 16.5.sp,
            fontWeight = FontWeight.SemiBold,
            textAlign = TextAlign.Center
        )
        detail?.let { d ->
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
            onClick = onRetry,
            modifier = Modifier.width(168.dp)
        )
    }
}

@Composable
private fun LiveStartingContent() {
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

/** Shown while body settings are not available: the lens-reported exposure values, read only. */
@Composable
private fun FallbackExposureRow(lens: LensState, compact: Boolean) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = if (compact) 6.dp else 2.dp),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically
    ) {
        val values = listOf(
            lens.apertureText ?: "—",
            lens.shutterText ?: "—",
            lens.iso?.let { "ISO $it" } ?: "—",
            lens.focalLengthMm?.let { "${lens.focalText} mm" } ?: "—"
        )
        values.forEachIndexed { i, v ->
            if (i > 0) Spacer(Modifier.width(8.dp))
            Box(
                modifier = Modifier
                    .background(Color.White.copy(alpha = 0.07f), RoundedCornerShape(50))
                    .border(1.dp, Color.White.copy(alpha = 0.09f), RoundedCornerShape(50))
                    .padding(horizontal = 11.dp, vertical = 5.dp)
            ) {
                Text(
                    text = v,
                    color = Color.White.copy(alpha = 0.88f),
                    fontSize = 11.5.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1
                )
            }
        }
    }
}

/**
 * One parameter box. Numeric settings activate on tap (jelly bounce + grow, then vertical drag up
 * increases and drag down decreases the value); mode settings cycle their option on tap with the
 * same jelly bounce. Tapping the background collapses an active box (handled by the screen root).
 */
@Composable
private fun ParamChip(
    st: CameraSetting,
    valueLabel: String,
    active: Boolean,
    compact: Boolean,
    onActivate: () -> Unit,
    onCycle: () -> Unit,
    onAdjust: (Int) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    onLongPress: () -> Unit = {}
) {
    val numeric = st.code in NUMERIC_PARAM_CODES
    val hasOptions = st.editable && st.options.size > 1
    val interactive = hasOptions && enabled
    val shape = RoundedCornerShape(if (compact) 12.dp else 14.dp)
    val jellyX = remember { Animatable(1f) }
    val jellyY = remember { Animatable(1f) }
    var bounceTick by remember { mutableIntStateOf(0) }
    // pointerInput keeps its original coroutine across recompositions, so the callbacks are read
    // through rememberUpdatedState (otherwise a drag would stick to the first value it saw)
    val latestActivate by rememberUpdatedState(onActivate)
    val latestCycle by rememberUpdatedState(onCycle)
    val latestAdjust by rememberUpdatedState(onAdjust)
    val latestLongPress by rememberUpdatedState(onLongPress)

    LaunchedEffect(active, bounceTick) {
        val target = if (active) 1.15f else 1f
        coroutineScope {
            launch {
                jellyX.animateTo(
                    targetValue = target,
                    animationSpec = keyframes {
                        durationMillis = 600
                        (target + 0.08f) at 95
                        (target - 0.05f) at 210
                        (target + 0.04f) at 325
                        (target - 0.02f) at 460
                        target at 600
                    }
                )
            }
            launch {
                jellyY.animateTo(
                    targetValue = target,
                    animationSpec = keyframes {
                        durationMillis = 600
                        (target - 0.09f) at 95
                        (target + 0.06f) at 210
                        (target - 0.04f) at 325
                        (target + 0.02f) at 460
                        target at 600
                    }
                )
            }
        }
    }

    Box(
        modifier = modifier
            .zIndex(if (active) 2f else 0f)
            .graphicsLayer {
                scaleX = jellyX.value
                scaleY = jellyY.value
            }
            .clip(shape)
            .background(
                when {
                    active -> LiveGreen.copy(alpha = 0.20f)
                    interactive -> Color.White.copy(alpha = 0.09f)
                    else -> Color.White.copy(alpha = 0.035f)
                },
                shape
            )
            .border(
                width = 1.dp,
                color = if (active) LiveGreen.copy(alpha = 0.85f) else Color.White.copy(alpha = 0.10f),
                shape = shape
            )
            .then(
                when {
                    !interactive -> Modifier
                    numeric -> Modifier.pointerInput(st.code, active) {
                        if (active) {
                            var acc = 0f
                            detectVerticalDragGestures(
                                onDragStart = { acc = 0f },
                                onVerticalDrag = { change, dragAmount ->
                                    change.consume()
                                    acc += dragAmount
                                    val step = 13.dp.toPx()
                                    while (acc <= -step) {
                                        acc += step
                                        latestAdjust(1)
                                    }
                                    while (acc >= step) {
                                        acc -= step
                                        latestAdjust(-1)
                                    }
                                }
                            )
                        } else {
                            detectTapGestures(
                                onTap = { latestActivate() },
                                onLongPress = { latestLongPress() }
                            )
                        }
                    }

                    else -> Modifier.pointerInput(st.code) {
                        detectTapGestures(
                            onTap = {
                                bounceTick++
                                latestCycle()
                            },
                            onLongPress = { latestLongPress() }
                        )
                    }
                }
            )
            .padding(horizontal = 6.dp, vertical = if (compact) 6.dp else 7.dp),
        contentAlignment = Alignment.Center
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Center
            ) {
                Text(
                    text = st.label,
                    fontSize = if (compact) 9.5.sp else 10.5.sp,
                    fontWeight = FontWeight.Medium,
                    color = Color.White.copy(alpha = if (interactive) 0.55f else 0.32f),
                    maxLines = 1
                )
                if (active) {
                    Spacer(Modifier.width(3.dp))
                    Text(
                        text = "↕",
                        fontSize = if (compact) 9.5.sp else 10.5.sp,
                        fontWeight = FontWeight.Bold,
                        color = LiveGreen,
                        maxLines = 1
                    )
                } else if (!enabled && hasOptions) {
                    Spacer(Modifier.width(3.dp))
                    Text(
                        text = "锁定",
                        fontSize = if (compact) 8.sp else 9.sp,
                        fontWeight = FontWeight.Medium,
                        color = Color.White.copy(alpha = 0.45f),
                        maxLines = 1
                    )
                }
            }
            Spacer(Modifier.height(2.dp))
            Text(
                text = valueLabel,
                fontSize = if (compact) 13.sp else 14.5.sp,
                fontWeight = FontWeight.Bold,
                color = if (interactive) Color.White else Color.White.copy(alpha = 0.4f),
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}
