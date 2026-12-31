package com.tether.d7100.ui

import android.hardware.usb.UsbDevice
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.spring
import androidx.compose.foundation.layout.offset
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.unit.IntOffset
import kotlin.math.exp
import kotlin.math.roundToInt
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.tether.d7100.BuildConfig
import com.tether.d7100.camera.ConnectionState

@Composable
fun ConnectScreen(
    device: UsbDevice?,
    connection: ConnectionState,
    onConnect: () -> Unit,
    onRescan: () -> Unit,
    onDemo: () -> Unit = {},
    onOpenLogs: () -> Unit = {}
) {
    // Hidden entry: seven downward swipes in a row on the connect page open the operation log.
    // No counter is shown; the page itself rubber-bands down like a pull-to-refresh gesture.
    var downSwipeCount by remember { mutableIntStateOf(0) }
    var lastDownSwipeAt by remember { mutableLongStateOf(0L) }
    var pull by remember { mutableFloatStateOf(0f) }
    var springJob by remember { mutableStateOf<Job?>(null) }
    val scope = rememberCoroutineScope()

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Bg)
            .pointerInput(Unit) {
                val threshold = 64.dp.toPx()
                val maxPull = 150.dp.toPx()
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    springJob?.cancel()
                    var totalY = 0f
                    while (true) {
                        val event = awaitPointerEvent()
                        val change = event.changes.firstOrNull { it.id == down.id } ?: break
                        if (!change.pressed) break
                        totalY += change.position.y - change.previousPosition.y
                        // rubber band: only downward drags move the page, with growing resistance
                        pull = if (totalY > 0f) {
                            maxPull * (1f - exp(-totalY / (maxPull * 1.6f)))
                        } else 0f
                    }
                    if (totalY > threshold) {
                        val now = android.os.SystemClock.uptimeMillis()
                        if (now - lastDownSwipeAt > 2500L) downSwipeCount = 0
                        lastDownSwipeAt = now
                        downSwipeCount++
                        if (downSwipeCount >= 7) {
                            downSwipeCount = 0
                            onOpenLogs()
                        }
                    }
                    // release: spring back to rest like a normal pull-to-refresh rebound
                    springJob = scope.launch {
                        animate(
                            initialValue = pull,
                            targetValue = 0f,
                            animationSpec = spring(dampingRatio = 0.55f, stiffness = 300f)
                        ) { value, _ -> pull = value }
                    }
                }
            }
    ) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .offset { IntOffset(0, pull.roundToInt()) }
            .statusBarsPadding()
            .navigationBarsPadding()
            .padding(horizontal = 26.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Spacer(Modifier.weight(0.3f))

        CameraOrb(
            active = device != null,
            busy = connection is ConnectionState.Connecting,
            size = 200.dp
        )

        Spacer(Modifier.height(32.dp))
        Text(
            text = "Tether",
            fontSize = 44.sp,
            fontWeight = FontWeight.Bold,
            color = Ink,
            letterSpacing = (-1.5).sp
        )
        Spacer(Modifier.height(6.dp))
        Text(
            text = "Nikon D7100 · USB 直连",
            fontSize = 17.sp,
            color = Sub,
            letterSpacing = 0.2.sp
        )

        Spacer(Modifier.height(34.dp))

        val dotColor = when {
            device == null -> Color(0xFFB4B4BA)
            connection is ConnectionState.Connecting -> Blue
            connection is ConnectionState.Failed -> Orange
            else -> Green
        }
        val title = when {
            connection is ConnectionState.Failed -> "连接失败"
            connection is ConnectionState.Connecting -> "正在连接"
            device != null -> "已检测到相机"
            else -> "等待相机连接"
        }
        val subtitle = when {
            device == null -> "用 OTG 线把 D7100 接到手机，并在相机菜单「设置 → USB」中选择 PTP / MTP"
            connection is ConnectionState.Connecting -> connection.message
            connection is ConnectionState.Failed -> "${connection.message} · 可重新点击下方按钮"
            else -> "VID %04X · PID %04X · 点击下方按钮建立 PTP 会话".format(device.vendorId, device.productId)
        }

        TetherCard(modifier = Modifier.fillMaxWidth(), contentPadding = PaddingValues(18.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                StatusDot(color = dotColor, pulsing = connection is ConnectionState.Connecting)
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(title, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = Ink)
                    Spacer(Modifier.height(3.dp))
                    Text(subtitle, fontSize = 13.sp, color = Sub, lineHeight = 18.sp)
                }
            }
        }

        Spacer(Modifier.height(20.dp))

        if (device != null) {
            CapsuleButton(
                text = when (connection) {
                    is ConnectionState.Connecting -> connection.message
                    is ConnectionState.Failed -> "重新连接"
                    else -> "连接相机"
                },
                onClick = onConnect,
                enabled = connection !is ConnectionState.Connecting,
                loading = connection is ConnectionState.Connecting,
                modifier = Modifier.fillMaxWidth()
            )
        } else {
            CapsuleButton(
                text = "重新扫描",
                onClick = onRescan,
                style = CapsuleStyle.SECONDARY,
                modifier = Modifier.fillMaxWidth()
            )
        }

        if (BuildConfig.DEBUG && device == null) {
            Spacer(Modifier.height(8.dp))
            Text(
                text = "进入演示模式（模拟相机）",
                fontSize = 14.sp,
                fontWeight = FontWeight.Medium,
                color = Blue,
                modifier = Modifier
                    .clip(RoundedCornerShape(50))
                    .clickable { onDemo() }
                    .padding(horizontal = 16.dp, vertical = 10.dp)
            )
        }

        Spacer(Modifier.weight(0.42f))

        Text(
            text = "RAW (NEF) · JPEG · MOV",
            fontSize = 12.sp,
            color = Sub.copy(alpha = 0.85f),
            letterSpacing = 0.6.sp,
            textAlign = TextAlign.Center
        )
        Spacer(Modifier.height(18.dp))
    }
    }
}

/**
 * Minimal camera orb: a rotating arc, a breathing body and a lens glyph.
 * All motion is driven by one infinite transition so it stays on the render thread.
 */
@Composable
fun CameraOrb(
    active: Boolean,
    busy: Boolean,
    modifier: Modifier = Modifier,
    size: Dp = 200.dp
) {
    val transition = rememberInfiniteTransition(label = "orb")
    val rotation by transition.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(tween(9000, easing = LinearEasing)),
        label = "rotation"
    )
    val pulse by transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(1800, easing = FastOutSlowInEasing), RepeatMode.Reverse),
        label = "pulse"
    )
    val halo by transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(2400, easing = LinearEasing)),
        label = "halo"
    )

    Canvas(modifier = modifier.size(size)) {
        val c = center
        val r = this.size.minDimension / 2f

        // expanding halo ring when a camera is attached
        if (active) {
            val haloRadius = r * (0.64f + halo * 0.34f)
            drawCircle(
                color = Blue.copy(alpha = 0.22f * (1f - halo)),
                radius = haloRadius,
                center = c,
                style = Stroke(width = 2.dp.toPx())
            )
        }

        // faint track
        drawArc(
            color = Ink.copy(alpha = 0.05f),
            startAngle = 0f,
            sweepAngle = 360f,
            useCenter = false,
            topLeft = Offset(c.x - r, c.y - r),
            size = Size(r * 2f, r * 2f),
            style = Stroke(width = 1.dp.toPx())
        )

        // rotating accent arc
        val ringColor = when {
            busy -> Blue
            active -> Ink
            else -> Color(0xFFC7C7CC)
        }
        val arcR = r * 0.93f
        drawArc(
            color = ringColor,
            startAngle = rotation,
            sweepAngle = if (busy) 140f else 64f,
            useCenter = false,
            topLeft = Offset(c.x - arcR, c.y - arcR),
            size = Size(arcR * 2f, arcR * 2f),
            style = Stroke(width = 3.dp.toPx(), cap = StrokeCap.Round)
        )

        // body
        val bodyR = r * (0.60f + pulse * 0.02f)
        drawCircle(color = Ink, radius = bodyR, center = c)

        // lens rings
        val lensR = bodyR * 0.46f
        drawCircle(
            color = Color.White.copy(alpha = 0.92f),
            radius = lensR,
            center = c,
            style = Stroke(width = 3.5.dp.toPx())
        )
        drawCircle(color = Color.White.copy(alpha = 0.16f), radius = bodyR * 0.30f, center = c)
        drawCircle(color = Color.White, radius = bodyR * 0.115f, center = c)

        // glint
        drawArc(
            color = Color.White.copy(alpha = 0.95f),
            startAngle = 200f,
            sweepAngle = 52f,
            useCenter = false,
            topLeft = Offset(c.x - lensR, c.y - lensR),
            size = Size(lensR * 2f, lensR * 2f),
            style = Stroke(width = 3.5.dp.toPx(), cap = StrokeCap.Round)
        )
    }
}
