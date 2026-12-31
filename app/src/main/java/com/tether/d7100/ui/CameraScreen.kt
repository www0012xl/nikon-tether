package com.tether.d7100.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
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
import androidx.compose.material.icons.rounded.BatteryFull
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Brightness6
import androidx.compose.material.icons.rounded.Camera
import androidx.compose.material.icons.rounded.CenterFocusStrong
import androidx.compose.material.icons.rounded.Exposure
import androidx.compose.material.icons.rounded.FlashOff
import androidx.compose.material.icons.rounded.FlashOn
import androidx.compose.material.icons.rounded.Iso
import androidx.compose.material.icons.rounded.PowerSettingsNew
import androidx.compose.material.icons.rounded.Timer
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.Videocam
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.tether.d7100.BuildConfig
import com.tether.d7100.R
import com.tether.d7100.camera.CameraSetting
import com.tether.d7100.camera.LensSpec
import com.tether.d7100.camera.LensState
import com.tether.d7100.ptp.Ptp
import com.tether.d7100.ptp.PtpStorageInfo
import com.tether.d7100.util.Fmt
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.sin
import kotlin.math.sqrt
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private val HeroBg = Color(0xFF0C0D10)
private val BrightGreen = Color(0xFF32D74B)

/**
 * Camera home — a dark studio hero + two calm light cards:
 *  1. hero: brand / model / battery inside a dark card with the 3D camera on a slate spotlight
 *     and the mounted lens (or body cap) as its footer;
 *  2. exposure card: big focal / aperture numerals and a shutter / ISO / bias strip;
 *  3. storage card: free space, shots left, usage bar and legend;
 * plus a full-width disconnect bar at the very bottom.
 */
@Composable
fun CameraScreen(
    model: String,
    brand: String,
    lens: LensState,
    storage: PtpStorageInfo?,
    objectCount: Int,
    firmware: String,
    onDisconnect: () -> Unit,
    onDemoCycleLens: () -> Unit = {},
    onOpenLiveView: () -> Unit = {},
    settings: List<CameraSetting> = emptyList(),
    onHomeVisible: (Boolean) -> Unit = {},
    onOpenLogs: () -> Unit = {},
    playStageIntro: Boolean = true,
    onStageIntroPlayed: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    // Polling of lens / flash / body-setting values only runs while this screen is visible and
    // the app is in the foreground (no USB traffic in the background or on other tabs).
    LifecycleEventEffect(Lifecycle.Event.ON_START) { onHomeVisible(true) }
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { onHomeVisible(false) }
    DisposableEffect(Unit) { onDispose { onHomeVisible(false) } }
    // triple tap (within 0.7 s between taps) on the "connected" pill opens the operation log
    var logTapCount by remember { mutableIntStateOf(0) }
    var logTapAt by remember { mutableLongStateOf(0L) }

    val battery = lens.battery
    val brandText = brand.trim().removeSuffix(" CORPORATION").removeSuffix(" Corporation").ifBlank { "—" }
    val modelText = model.trim().let { m ->
        if (brandText != "—" && m.startsWith(brandText, ignoreCase = true)) {
            m.substring(brandText.length).trim().ifBlank { m }
        } else m.ifBlank { "—" }
    }
    val isDemo = modelText.contains("演示")
    val modelDisplay = modelText.replace(" (演示)", "").replace("（演示）", "").trim().ifBlank { modelText }

    val scrollState = rememberScrollState()
    // While a finger is on the 3D stage the page must not steal vertical drags; otherwise the
    // orbit gesture and page scrolling fight each other and the rotation looks jumpy.
    var stageTouching by remember { mutableStateOf(false) }

    Box(modifier.fillMaxSize()) {
        Column(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .widthIn(max = ContentMaxWidth)
                .fillMaxWidth()
                // status bar padding sits OUTSIDE the scroll so scrolled content is clipped below
                // the status bar instead of sliding underneath the clock / icons
                .statusBarsPadding()
                .verticalScroll(scrollState, enabled = !stageTouching)
                .padding(bottom = 112.dp)
        ) {
            Spacer(Modifier.height(8.dp))

            // ---------------- page header
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 24.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "相机",
                    fontSize = 32.sp,
                    fontWeight = FontWeight.Bold,
                    color = Ink,
                    letterSpacing = (-0.7).sp,
                    modifier = Modifier.weight(1f)
                )
                // triple-tapping the "connected" pill opens the unified operation log
                Pressable(
                    onClick = {
                        val now = android.os.SystemClock.uptimeMillis()
                        if (now - logTapAt > 700L) logTapCount = 0
                        logTapAt = now
                        logTapCount++
                        if (logTapCount >= 3) {
                            logTapCount = 0
                            onOpenLogs()
                        }
                    },
                    scaleDown = 0.92f
                ) {
                    Row(
                        modifier = Modifier
                            .background(Green.copy(alpha = 0.12f), RoundedCornerShape(50))
                            .padding(horizontal = 11.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        StatusDot(Green, size = 7.dp)
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = "已连接",
                            fontSize = 12.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = Color(0xFF1E8E3E)
                        )
                    }
                }
            }

            Spacer(Modifier.height(18.dp))

            // ============================================================ hero: dark studio card
            val heroShape = RoundedCornerShape(30.dp)
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp)
                    .shadow(
                        elevation = 18.dp,
                        shape = heroShape,
                        clip = false,
                        ambientColor = Color.Black.copy(alpha = 0.16f),
                        spotColor = Color.Black.copy(alpha = 0.22f)
                    )
                    .clip(heroShape)
                    .background(HeroBg)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 22.dp, end = 16.dp, top = 20.dp),
                    verticalAlignment = Alignment.Top
                ) {
                    Column(Modifier.weight(1f)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            if (brandText.uppercase().contains("NIKON")) {
                                Image(
                                    painter = painterResource(R.drawable.nikon_logo),
                                    contentDescription = "Nikon",
                                    modifier = Modifier
                                        .size(40.dp)
                                        .clip(RoundedCornerShape(9.dp))
                                )
                            } else {
                                Text(
                                    text = brandText.uppercase(),
                                    fontSize = 15.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = Color(0xFFFADF3C),
                                    letterSpacing = 1.6.sp
                                )
                            }
                            if (isDemo) {
                                Spacer(Modifier.width(8.dp))
                                Text(
                                    text = "演示",
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = Color.White.copy(alpha = 0.68f),
                                    modifier = Modifier
                                        .background(Color.White.copy(alpha = 0.12f), RoundedCornerShape(5.dp))
                                        .padding(horizontal = 6.dp, vertical = 2.dp)
                                )
                            }
                        }
                        Spacer(Modifier.height(9.dp))
                        Text(
                            text = modelDisplay,
                            fontSize = 36.sp,
                            fontWeight = FontWeight.Bold,
                            color = Color.White,
                            letterSpacing = (-0.9).sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    Spacer(Modifier.width(10.dp))
                    Row(
                        modifier = Modifier
                            .background(Color.White.copy(alpha = 0.10f), RoundedCornerShape(50))
                            .padding(horizontal = 11.dp, vertical = 7.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.BatteryFull,
                            contentDescription = null,
                            tint = batteryOnDark(battery),
                            modifier = Modifier.size(15.dp)
                        )
                        Spacer(Modifier.width(5.dp))
                        Text(
                            text = battery?.let { "$it%" } ?: "—",
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = Color.White
                        )
                    }
                }

                CameraStage3D(
                    lensSpec = lens.lensSpec,
                    lensGeneration = lens.lensGeneration,
                    showDemoCycle = BuildConfig.DEBUG && model.contains("演示"),
                    onCycleLens = onDemoCycleLens,
                    onTouchActive = { stageTouching = it },
                    playEntrance = playStageIntro,
                    onEntranceFinished = onStageIntroPlayed,
                    modifier = Modifier
                        .fillMaxWidth()
                        .aspectRatio(1.68f)
                )

                // hero footer: mounted lens (or body cap) + firmware
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 22.dp, end = 22.dp, top = 6.dp, bottom = 20.dp),
                    verticalAlignment = Alignment.Bottom
                ) {
                    Column(Modifier.weight(1f)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            StatusDot(
                                if (lens.lensSpec != null) BrightGreen else Color.White.copy(alpha = 0.35f),
                                size = 6.dp
                            )
                            Spacer(Modifier.width(6.dp))
                            Text(
                                text = if (lens.lensSpec != null) "已识别镜头" else "未识别到镜头",
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Medium,
                                color = Color.White.copy(alpha = 0.5f),
                                letterSpacing = 0.5.sp
                            )
                        }
                        Spacer(Modifier.height(3.dp))
                        Text(
                            text = lens.lensSpec?.name ?: "机身盖已装上",
                            fontSize = 14.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = Color.White.copy(alpha = 0.94f),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    if (firmware.isNotBlank()) {
                        Spacer(Modifier.width(12.dp))
                        Text(
                            text = "FW $firmware",
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Medium,
                            color = Color.White.copy(alpha = 0.38f),
                            modifier = Modifier.padding(bottom = 1.dp)
                        )
                    }
                }
            }

            Spacer(Modifier.height(12.dp))

            // ============================================================ live view entry
            Pressable(
                onClick = onOpenLiveView,
                scaleDown = 0.98f,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp)
            ) {
                TetherCard(
                    modifier = Modifier.fillMaxWidth(),
                    contentPadding = PaddingValues(start = 16.dp, end = 12.dp, top = 14.dp, bottom = 14.dp)
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            modifier = Modifier
                                .size(42.dp)
                                .clip(RoundedCornerShape(13.dp))
                                .background(HeroBg),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Videocam,
                                contentDescription = null,
                                tint = Color.White,
                                modifier = Modifier.size(22.dp)
                            )
                        }
                        Spacer(Modifier.width(14.dp))
                        Column(Modifier.weight(1f)) {
                            Text(
                                text = "实时取景",
                                fontSize = 15.5.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = Ink,
                                letterSpacing = (-0.2).sp
                            )
                            Spacer(Modifier.height(2.dp))
                            Text(
                                text = "手机上看取景画面 · 对焦 · 快门",
                                fontSize = 12.sp,
                                color = Sub
                            )
                        }
                        Icon(
                            imageVector = Icons.Rounded.ChevronRight,
                            contentDescription = null,
                            tint = Sub.copy(alpha = 0.7f),
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }
            }

            Spacer(Modifier.height(12.dp))

            // ============================================================ exposure card
            TetherCard(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp),
                contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 17.dp, bottom = 18.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = "拍摄参数",
                        fontSize = 16.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = Ink,
                        letterSpacing = (-0.2).sp
                    )
                }

                Spacer(Modifier.height(14.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    ApertureDial(
                        fNumber = lens.fNumber,
                        text = lens.apertureText ?: "—"
                    )
                    Spacer(Modifier.width(4.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            StatCell(
                                label = "焦距",
                                value = lens.focalLengthMm?.let { "${lens.focalText} mm" } ?: "—",
                                modifier = Modifier.weight(1f)
                            )
                            Box(
                                Modifier
                                    .width(1.dp)
                                    .height(34.dp)
                                    .background(Hair)
                            )
                            StatCell(
                                label = "快门",
                                value = lens.shutterText ?: "—",
                                modifier = Modifier.weight(1f)
                            )
                        }
                        Box(
                            Modifier
                                .padding(horizontal = 4.dp)
                                .fillMaxWidth()
                                .height(1.dp)
                                .background(Hair)
                        )
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            StatCell(
                                label = "ISO",
                                value = lens.iso?.toString() ?: "—",
                                modifier = Modifier.weight(1f)
                            )
                            Box(
                                Modifier
                                    .width(1.dp)
                                    .height(34.dp)
                                    .background(Hair)
                            )
                            StatCell(
                                label = "曝光补偿",
                                value = lens.biasText ?: "—",
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }
                }
            }

            Spacer(Modifier.height(12.dp))

            // ============================================================ flash card
            TetherCard(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp),
                contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 17.dp, bottom = 17.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = "闪光灯",
                        fontSize = 16.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = Ink,
                        letterSpacing = (-0.2).sp
                    )
                }

                Spacer(Modifier.height(13.dp))

                val flashOn = lens.flashActive
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        modifier = Modifier
                            .size(44.dp)
                            .clip(RoundedCornerShape(13.dp))
                            .background(
                                if (flashOn) {
                                    Brush.linearGradient(
                                        listOf(Color(0xFFFFB340), Color(0xFFFF9500))
                                    )
                                } else {
                                    Brush.linearGradient(listOf(Field, Field))
                                }
                            ),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = if (flashOn) Icons.Rounded.FlashOn else Icons.Rounded.FlashOff,
                            contentDescription = null,
                            tint = if (flashOn) Color.White else Sub.copy(alpha = 0.62f),
                            modifier = Modifier.size(24.dp)
                        )
                    }
                    Spacer(Modifier.width(13.dp))
                    Column(Modifier.weight(1f)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                text = "闪光模式",
                                fontSize = 15.sp,
                                color = Ink,
                                modifier = Modifier.weight(1f)
                            )
                            AnimatedValueText(
                                text = lens.flashModeText ?: "—",
                                fontSize = 15.5.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = if (lens.hasFlashData) Ink else Sub,
                                letterSpacing = (-0.2).sp
                            )
                        }
                        Spacer(Modifier.height(3.dp))
                        Text(
                            text = lens.flashModeDesc
                                ?: if (lens.hasFlashData) "相机报告了未知的闪光模式" else "相机未提供闪光灯状态",
                            fontSize = 12.5.sp,
                            color = Sub,
                            lineHeight = 17.sp
                        )
                    }
                }
            }

            Spacer(Modifier.height(12.dp))

            // ============================================================ body settings card (view only, iOS grouped list)
            TetherCard(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp),
                contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 17.dp, bottom = 16.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = "机身设置",
                        fontSize = 16.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = Ink,
                        letterSpacing = (-0.2).sp
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = "仅查看",
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Medium,
                        color = Sub.copy(alpha = 0.8f)
                    )
                }
                if (settings.isEmpty()) {
                    Text(
                        text = "等待读取相机设置…",
                        fontSize = 12.5.sp,
                        color = Sub,
                        modifier = Modifier.padding(top = 12.dp, bottom = 8.dp)
                    )
                } else {
                    // Exposure card above already shows aperture / shutter / ISO / bias, so the
                    // body-settings card only lists the remaining (non-duplicate) properties.
                    val extra = settings.filterNot {
                        it.code == Ptp.PROP_FNUMBER ||
                            it.code == Ptp.PROP_EXPOSURE_TIME ||
                            it.code == Ptp.PROP_EXPOSURE_INDEX ||
                            it.code == Ptp.PROP_EXPOSURE_BIAS
                    }.ifEmpty { settings }
                    Spacer(Modifier.height(11.dp))
                    extra.chunked(3).forEachIndexed { rowIdx, tri ->
                        if (rowIdx > 0) {
                            Spacer(Modifier.height(2.dp))
                            Box(
                                Modifier
                                    .fillMaxWidth()
                                    .height(1.dp)
                                    .background(Hair)
                            )
                            Spacer(Modifier.height(2.dp))
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            tri.forEachIndexed { colIdx, st ->
                                if (colIdx > 0) {
                                    Box(
                                        Modifier
                                            .width(1.dp)
                                            .height(30.dp)
                                            .background(Hair)
                                    )
                                }
                                SettingCell(
                                    label = st.label,
                                    value = st.valueText,
                                    first = colIdx == 0,
                                    compact = tri.size > 2,
                                    modifier = Modifier.weight(1f)
                                )
                            }
                            repeat(3 - tri.size) { Spacer(Modifier.weight(1f)) }
                        }
                    }
                }
            }

            Spacer(Modifier.height(12.dp))

            // ============================================================ storage card
            TetherCard(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp),
                contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 17.dp, bottom = 18.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = "存储卡",
                        fontSize = 16.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = Ink,
                        letterSpacing = (-0.2).sp
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = storage?.description?.takeIf { it.isNotBlank() } ?: "未检测到",
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Medium,
                        color = Sub
                    )
                    Spacer(Modifier.weight(1f))
                    Text(
                        text = "卡内 $objectCount 个文件",
                        fontSize = 12.sp,
                        color = Sub
                    )
                }

                Spacer(Modifier.height(15.dp))
                Row(verticalAlignment = Alignment.Bottom) {
                    Column(Modifier.weight(1f)) {
                        Text("可用空间", fontSize = 12.sp, fontWeight = FontWeight.Medium, color = Sub)
                        Spacer(Modifier.height(2.dp))
                        val freeText = storage?.let { Fmt.bytes(it.freeSpace) } ?: "—"
                        val num = freeText.substringBefore(' ')
                        val unit = freeText.substringAfter(' ', "")
                        Row(verticalAlignment = Alignment.Bottom) {
                            AnimatedValueText(
                                text = num,
                                fontSize = 32.sp,
                                fontWeight = FontWeight.Bold,
                                color = Ink,
                                letterSpacing = (-0.8).sp
                            )
                            if (unit.isNotBlank()) {
                                Spacer(Modifier.width(5.dp))
                                Text(
                                    text = unit,
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.Medium,
                                    color = Sub,
                                    modifier = Modifier.padding(bottom = 5.dp)
                                )
                            }
                        }
                    }
                    Column(horizontalAlignment = Alignment.End) {
                        Row(verticalAlignment = Alignment.Bottom) {
                            Text(
                                text = storage?.freeImages?.takeIf { it in 0..9_999_999 }?.toString() ?: "—",
                                fontSize = 20.sp,
                                fontWeight = FontWeight.Bold,
                                color = Ink,
                                letterSpacing = (-0.3).sp
                            )
                            Spacer(Modifier.width(3.dp))
                            Text(
                                text = "张",
                                fontSize = 12.sp,
                                color = Sub,
                                modifier = Modifier.padding(bottom = 2.dp)
                            )
                        }
                        Spacer(Modifier.height(1.dp))
                        Text("可拍张数", fontSize = 12.sp, fontWeight = FontWeight.Medium, color = Sub)
                    }
                }

                Spacer(Modifier.height(14.dp))
                val total = storage?.maxCapacity ?: 0L
                val free = storage?.freeSpace ?: 0L
                val used = (total - free).coerceAtLeast(0L)
                val usedFraction = if (total > 0L) (used.toDouble() / total.toDouble()).toFloat().coerceIn(0f, 1f) else 0f
                ThinProgressBar(
                    progress = usedFraction,
                    color = if (usedFraction > 0.9f) Red else Ink.copy(alpha = 0.86f),
                    height = 8.dp
                )
                Spacer(Modifier.height(9.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = if (total > 0L) "已用 ${Fmt.bytes(used)}" else "已用 —",
                        fontSize = 11.5.sp,
                        color = Sub,
                        modifier = Modifier.weight(1f)
                    )
                    Text(
                        text = if (total > 0L) "共 ${Fmt.bytes(total)}" else "共 —",
                        fontSize = 11.5.sp,
                        color = Sub
                    )
                }
            }

            Spacer(Modifier.height(16.dp))

            // ============================================================ disconnect: long bar at the bottom
            Pressable(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp),
                scaleDown = 0.975f,
                onClick = onDisconnect
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(52.dp)
                        .background(Card, RoundedCornerShape(26.dp))
                        .border(1.dp, Hair.copy(alpha = 0.9f), RoundedCornerShape(26.dp)),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = Icons.Rounded.PowerSettingsNew,
                        contentDescription = null,
                        tint = Red,
                        modifier = Modifier.size(17.dp)
                    )
                    Spacer(Modifier.width(7.dp))
                    Text(
                        text = "断开相机",
                        fontSize = 16.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = Red
                    )
                }
            }

            Spacer(Modifier.height(14.dp))
        }
    }
}

private fun batteryOnDark(battery: Int?): Color = when {
    battery == null -> Color.White.copy(alpha = 0.5f)
    battery <= 15 -> Color(0xFFFF453A)
    battery <= 35 -> Color(0xFFFF9F0A)
    else -> BrightGreen
}

/** iOS-style metric cell: small grey caption above a bold value, separated by hairlines. */
@Composable
private fun StatCell(label: String, value: String, modifier: Modifier = Modifier) {
    Column(
        modifier = modifier.padding(horizontal = 12.dp, vertical = 10.dp)
    ) {
        Text(
            text = label,
            fontSize = 11.5.sp,
            fontWeight = FontWeight.Medium,
            color = Sub,
            maxLines = 1
        )
        Spacer(Modifier.height(3.dp))
        AnimatedValueText(
            text = value,
            fontSize = 17.sp,
            fontWeight = FontWeight.SemiBold,
            color = Ink,
            letterSpacing = (-0.3).sp
        )
    }
}

/** One cell of the read-only settings grid: hairline-separated caption + bold value, no fill. */
@Composable
private fun SettingCell(
    label: String,
    value: String,
    first: Boolean,
    modifier: Modifier = Modifier,
    compact: Boolean = false
) {
    Column(
        modifier = modifier.padding(
            start = if (first) 0.dp else if (compact) 12.dp else 14.dp,
            end = if (compact) 8.dp else 14.dp,
            top = if (compact) 10.dp else 11.dp,
            bottom = if (compact) 10.dp else 11.dp
        )
    ) {
        Text(
            text = label,
            fontSize = if (compact) 11.sp else 11.5.sp,
            fontWeight = FontWeight.Medium,
            color = Sub,
            maxLines = 1
        )
        Spacer(Modifier.height(if (compact) 2.dp else 3.dp))
        AnimatedValueText(
            text = value,
            fontSize = if (compact) 15.sp else 16.sp,
            fontWeight = FontWeight.SemiBold,
            color = Ink,
            letterSpacing = (-0.3).sp
        )
    }
}

private fun settingGlyph(code: Int): Pair<ImageVector, Color> = when (code) {
    Ptp.PROP_FNUMBER -> Icons.Rounded.Camera to Color(0xFFFF9500)
    Ptp.PROP_EXPOSURE_TIME -> Icons.Rounded.Timer to Color(0xFF5856D6)
    Ptp.PROP_EXPOSURE_INDEX -> Icons.Rounded.Iso to Color(0xFF007AFF)
    Ptp.PROP_EXPOSURE_BIAS -> Icons.Rounded.Exposure to Color(0xFFAF52DE)
    Ptp.PROP_EXPOSURE_PROGRAM -> Icons.Rounded.Tune to Color(0xFF30B0C7)
    Ptp.PROP_METERING_MODE -> Icons.Rounded.Brightness6 to Color(0xFF34C759)
    Ptp.PROP_FOCUS_MODE -> Icons.Rounded.CenterFocusStrong to Color(0xFFFF3B30)
    else -> Icons.Rounded.Tune to Color(0xFF8E8E93)
}

/**
 * Aperture gauge: keeps the original 270° ring (f/1.8…f/22 tick marks, blue progress arc and
 * blue knob riding it) and adds a flat grey fan-blade iris inside the ring, drawn like a
 * mechanical aperture diagram — the heptagonal opening closes as the f-number grows.
 */
@Composable
private fun ApertureDial(
    fNumber: Double?,
    text: String,
    modifier: Modifier = Modifier
) {
    val stops = remember { doubleArrayOf(1.8, 2.8, 4.0, 5.6, 8.0, 11.0, 16.0, 22.0) }
    val target = remember(fNumber) {
        val f = fNumber?.takeIf { it > 0.0 } ?: return@remember -1f
        when {
            f <= stops.first() -> 0f
            f >= stops.last() -> 1f
            else -> {
                var idx = 0
                while (idx < stops.lastIndex && f > stops[idx + 1]) idx++
                val a = stops[idx]
                val b = stops[idx + 1]
                val local = (ln(f / a) / ln(b / a)).coerceIn(0.0, 1.0).toFloat()
                (idx + local) / (stops.size - 1)
            }
        }
    }
    val hasValue = target >= 0f
    val fraction by animateFloatAsState(
        targetValue = if (hasValue) target else 0f,
        animationSpec = spring(dampingRatio = 0.70f, stiffness = 240f),
        label = "apertureDial"
    )
    val open by animateFloatAsState(
        // no lens / body cap: the iris closes completely
        targetValue = if (hasValue) 1f - target else 0f,
        animationSpec = spring(dampingRatio = 0.72f, stiffness = 190f),
        label = "apertureIris"
    )

    Box(
        modifier = modifier.size(width = 118.dp, height = 140.dp),
        contentAlignment = Alignment.TopCenter
    ) {
        Canvas(Modifier.fillMaxSize()) {
            val center = Offset(size.width / 2f, 48.dp.toPx())
            val stroke = 7.5.dp.toPx()
            val r = 43.dp.toPx()
            val start = 135f
            val sweep = 270f
            val arcTopLeft = Offset(center.x - r, center.y - r)
            val arcSize = Size(r * 2f, r * 2f)

            // ---- original gauge: track, active arc, f-stop ticks, knob
            drawArc(
                color = Color(0xFFE5E7ED),
                startAngle = start,
                sweepAngle = sweep,
                useCenter = false,
                topLeft = arcTopLeft,
                size = arcSize,
                style = Stroke(width = stroke, cap = StrokeCap.Round)
            )
            if (hasValue && fraction > 0.002f) {
                drawArc(
                    color = Blue,
                    startAngle = start,
                    sweepAngle = sweep * fraction,
                    useCenter = false,
                    topLeft = arcTopLeft,
                    size = arcSize,
                    style = Stroke(width = stroke, cap = StrokeCap.Round)
                )
            }
            val tickColor = Sub.copy(alpha = 0.38f)
            val tickStroke = 1.6.dp.toPx()
            for (i in stops.indices) {
                val t = i / (stops.size - 1f)
                val rad = Math.toRadians((start + sweep * t).toDouble())
                val cosA = cos(rad).toFloat()
                val sinA = sin(rad).toFloat()
                val r0 = 49.5.dp.toPx()
                val r1 = 54.5.dp.toPx()
                drawLine(
                    color = tickColor,
                    start = Offset(center.x + cosA * r0, center.y + sinA * r0),
                    end = Offset(center.x + cosA * r1, center.y + sinA * r1),
                    strokeWidth = tickStroke,
                    cap = StrokeCap.Round
                )
            }
            if (hasValue) {
                val rad = Math.toRadians((start + sweep * fraction).toDouble())
                val pos = Offset(
                    center.x + cos(rad).toFloat() * r,
                    center.y + sin(rad).toFloat() * r
                )
                val knob = 8.dp.toPx()
                drawCircle(color = Color.White, radius = knob, center = pos)
                drawCircle(color = Blue, radius = knob, center = pos, style = Stroke(width = 2.4.dp.toPx()))
                drawCircle(color = Blue, radius = 2.6.dp.toPx(), center = pos)
            }

            // ---- flat grey fan-blade iris inside the ring
            val irisR = 31.dp.toPx()
            val blades = 7
            val step = 360f / blades
            // closed shutter when there is no lens: blades meet at the centre (apothem 0)
            val apothem = if (hasValue) irisR * (0.10f + 0.74f * open) else 0f
            val irisClip = Path().apply { addOval(androidx.compose.ui.geometry.Rect(center, irisR)) }
            clipPath(irisClip) {
                drawCircle(color = Color(0xFFB7BBC3), radius = irisR, center = center)
                val h = sqrt((irisR * irisR - apothem * apothem).coerceAtLeast(0f))
                for (k in 0 until blades) {
                    rotate(degrees = k * step, pivot = center) {
                        val path = Path().apply {
                            moveTo(center.x + apothem, center.y - h)
                            lineTo(center.x + irisR + 1f, center.y - irisR)
                            lineTo(center.x + irisR + 1f, center.y + irisR)
                            lineTo(center.x + apothem, center.y + h)
                            close()
                        }
                        drawPath(
                            path = path,
                            color = if (k % 2 == 0) Color(0xFFBFC3CB) else Color(0xFFAEB2BA)
                        )
                        // diagram-like blade edges: dark seam with a thin light bevel beside it
                        drawLine(
                            color = Color(0xFF7D828C).copy(alpha = 0.80f),
                            start = Offset(center.x + apothem, center.y - h),
                            end = Offset(center.x + apothem, center.y + h),
                            strokeWidth = 1.1.dp.toPx()
                        )
                        drawLine(
                            color = Color.White.copy(alpha = 0.55f),
                            start = Offset(center.x + apothem + 1.2.dp.toPx(), center.y - h),
                            end = Offset(center.x + apothem + 1.2.dp.toPx(), center.y + h),
                            strokeWidth = 0.8.dp.toPx()
                        )
                    }
                }
                // the open hole shows the card through the blades (skip when fully closed)
                if (apothem > 0.4f) {
                val hole = Path().apply {
                    val vertexR = apothem / cos(Math.PI / blades).toFloat()
                    for (k in 0 until blades) {
                        val a = Math.toRadians((k * step - 90f + step / 2f).toDouble())
                        val x = center.x + cos(a).toFloat() * vertexR
                        val y = center.y + sin(a).toFloat() * vertexR
                        if (k == 0) moveTo(x, y) else lineTo(x, y)
                    }
                    close()
                }
                drawPath(hole, color = Color.White)
                drawPath(
                    hole,
                    color = Color(0xFF8B909A).copy(alpha = 0.85f),
                    style = Stroke(width = 1.dp.toPx())
                )
                }
            }
            drawCircle(
                color = Color(0xFFC7CBD3),
                radius = irisR,
                center = center,
                style = Stroke(width = 1.dp.toPx())
            )
        }
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(bottom = 2.dp)
        ) {
            AnimatedValueText(
                text = text,
                fontSize = 20.sp,
                fontWeight = FontWeight.Bold,
                color = Ink,
                letterSpacing = (-0.5).sp
            )
            Spacer(Modifier.height(1.dp))
            Text(
                text = "光圈",
                fontSize = 10.5.sp,
                fontWeight = FontWeight.Medium,
                color = Sub,
                letterSpacing = 0.4.sp
            )
        }
    }
}

/**
 * 3D studio stage inside the dark hero card: GL model with the debug lens-cycle button and swap toast.
 */
@Composable
private fun CameraStage3D(
    lensSpec: LensSpec?,
    lensGeneration: Int,
    showDemoCycle: Boolean,
    onCycleLens: () -> Unit,
    onTouchActive: (Boolean) -> Unit,
    playEntrance: Boolean = false,
    onEntranceFinished: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    var toastVisible by remember { mutableStateOf(false) }
    var toastText by remember { mutableStateOf("") }
    // rememberSaveable so simply returning to the tab does not replay the "lens changed" toast
    var lastSeenGeneration by rememberSaveable { mutableIntStateOf(lensGeneration) }
    LaunchedEffect(lensGeneration, lensSpec?.id) {
        if (lensGeneration != lastSeenGeneration) {
            lastSeenGeneration = lensGeneration
            if (lensGeneration > 1) {
                toastText = lensSpec?.let { "镜头已更换 · ${it.name}" } ?: "未识别到镜头 · 已盖上机身盖"
                toastVisible = true
                delay(2100)
                toastVisible = false
            }
        }
    }

    Box(modifier = modifier) {
        Camera3DView(
            lensSpec = lensSpec,
            lensGeneration = lensGeneration,
            onTouchActive = onTouchActive,
            playEntrance = playEntrance,
            onEntranceFinished = onEntranceFinished,
            modifier = Modifier.fillMaxSize()
        )

        // debug: cycle between the two modelled lenses and the body cap
        if (showDemoCycle) {
            Pressable(
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(end = 14.dp, bottom = 8.dp),
                scaleDown = 0.92f,
                onClick = onCycleLens
            ) {
                Text(
                    text = "换镜头演示",
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = Color.White.copy(alpha = 0.86f),
                    modifier = Modifier
                        .background(Color.White.copy(alpha = 0.10f), RoundedCornerShape(50))
                        .border(1.dp, Color.White.copy(alpha = 0.18f), RoundedCornerShape(50))
                        .padding(horizontal = 10.dp, vertical = 6.dp)
                )
            }
        }

        // swap toast
        AnimatedVisibility(
            visible = toastVisible,
            enter = fadeIn(tween(200)) + scaleIn(initialScale = 0.9f),
            exit = fadeOut(tween(200)) + scaleOut(targetScale = 0.95f),
            modifier = Modifier.align(Alignment.Center)
        ) {
            Text(
                text = toastText,
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
                color = Color.White,
                modifier = Modifier
                    .background(Color(0xFF1C1D22).copy(alpha = 0.94f), RoundedCornerShape(50))
                    .border(1.dp, Color.White.copy(alpha = 0.14f), RoundedCornerShape(50))
                    .padding(horizontal = 16.dp, vertical = 9.dp)
            )
        }
    }
}
