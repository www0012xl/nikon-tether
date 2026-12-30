package com.tether.d7100.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.Canvas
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
import androidx.compose.material.icons.rounded.BatteryFull
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.FlashOff
import androidx.compose.material.icons.rounded.FlashOn
import androidx.compose.material.icons.rounded.PowerSettingsNew
import androidx.compose.material.icons.rounded.Videocam
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.tether.d7100.BuildConfig
import com.tether.d7100.camera.CameraSetting
import com.tether.d7100.camera.LensSpec
import com.tether.d7100.camera.LensState
import com.tether.d7100.ptp.PtpStorageInfo
import com.tether.d7100.util.Fmt
import kotlin.math.ln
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
    onSettingClick: (CameraSetting) -> Unit = {},
    onRefreshSettings: () -> Unit = {},
    modifier: Modifier = Modifier
) {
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
                .verticalScroll(scrollState, enabled = !stageTouching)
                .statusBarsPadding()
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

            Spacer(Modifier.height(14.dp))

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
                        .padding(start = 22.dp, end = 16.dp, top = 18.dp),
                    verticalAlignment = Alignment.Top
                ) {
                    Column(Modifier.weight(1f)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                text = brandText.uppercase(),
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = Color.White.copy(alpha = 0.45f),
                                letterSpacing = 2.2.sp
                            )
                            if (isDemo) {
                                Spacer(Modifier.width(8.dp))
                                Text(
                                    text = "演示",
                                    fontSize = 9.5.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = Color.White.copy(alpha = 0.62f),
                                    modifier = Modifier
                                        .background(Color.White.copy(alpha = 0.12f), RoundedCornerShape(4.dp))
                                        .padding(horizontal = 5.dp, vertical = 1.5.dp)
                                )
                            }
                        }
                        Spacer(Modifier.height(3.dp))
                        Text(
                            text = modelDisplay,
                            fontSize = 28.sp,
                            fontWeight = FontWeight.Bold,
                            color = Color.White,
                            letterSpacing = (-0.6).sp,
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
                    modifier = Modifier
                        .fillMaxWidth()
                        .aspectRatio(1.72f)
                )

                // hero footer: mounted lens (or body cap) + firmware
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 22.dp, end = 22.dp, top = 2.dp, bottom = 18.dp),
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
                    Spacer(Modifier.weight(1f))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        StatusDot(if (lens.hasLensData) Green else Sub.copy(alpha = 0.4f), size = 6.dp)
                        Spacer(Modifier.width(5.dp))
                        Text(
                            text = if (lens.hasLensData) "实时" else "等待数据",
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.Medium,
                            color = Sub
                        )
                    }
                }

                Spacer(Modifier.height(14.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    ApertureDial(
                        fNumber = lens.fNumber,
                        text = lens.apertureText ?: "—",
                        modifier = Modifier.padding(start = 2.dp)
                    )
                    SoftDivider(height = 98.dp)
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .padding(start = 22.dp)
                    ) {
                        ParamRow(
                            label = "焦距",
                            value = lens.focalLengthMm?.let { "${lens.focalText} mm" } ?: "—"
                        )
                        Spacer(Modifier.height(11.dp))
                        ParamRow(label = "快门", value = lens.shutterText ?: "—")
                        Spacer(Modifier.height(11.dp))
                        ParamRow(label = "ISO", value = lens.iso?.toString() ?: "—")
                        Spacer(Modifier.height(11.dp))
                        ParamRow(label = "曝光补偿", value = lens.biasText ?: "—")
                    }
                }
            }

            Spacer(Modifier.height(12.dp))

            // ============================================================ flash card
            TetherCard(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp),
                contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 17.dp, bottom = 18.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = "闪光灯",
                        fontSize = 16.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = Ink,
                        letterSpacing = (-0.2).sp
                    )
                    Spacer(Modifier.weight(1f))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        StatusDot(if (lens.hasFlashData) Green else Sub.copy(alpha = 0.4f), size = 6.dp)
                        Spacer(Modifier.width(5.dp))
                        Text(
                            text = if (lens.hasFlashData) "实时" else "等待数据",
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.Medium,
                            color = Sub
                        )
                    }
                }

                Spacer(Modifier.height(14.dp))

                val flashOn = lens.flashActive
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        modifier = Modifier
                            .size(58.dp)
                            .clip(RoundedCornerShape(18.dp))
                            .background(
                                if (flashOn) {
                                    Brush.linearGradient(
                                        listOf(Color(0xFFFFB84D), Color(0xFFFF8A00))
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
                            modifier = Modifier.size(30.dp)
                        )
                    }
                    Spacer(Modifier.width(16.dp))
                    Column(Modifier.weight(1f)) {
                        Text(
                            text = "闪光模式",
                            fontSize = 12.5.sp,
                            fontWeight = FontWeight.Medium,
                            color = Sub
                        )
                        Spacer(Modifier.height(1.dp))
                        AnimatedValueText(
                            text = lens.flashModeText ?: "—",
                            fontSize = 22.sp,
                            fontWeight = FontWeight.Bold,
                            color = Ink,
                            letterSpacing = (-0.4).sp
                        )
                        Spacer(Modifier.height(2.dp))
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

            // ============================================================ body settings card
            TetherCard(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp),
                contentPadding = PaddingValues(start = 20.dp, end = 14.dp, top = 17.dp, bottom = 10.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = "机身设置",
                        fontSize = 16.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = Ink,
                        letterSpacing = (-0.2).sp
                    )
                    Spacer(Modifier.weight(1f))
                    Pressable(onClick = onRefreshSettings, scaleDown = 0.9f) {
                        Text(
                            text = "刷新",
                            fontSize = 12.5.sp,
                            fontWeight = FontWeight.Medium,
                            color = Blue,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                        )
                    }
                }
                Spacer(Modifier.height(4.dp))
                if (settings.isEmpty()) {
                    Text(
                        text = "等待读取相机设置…",
                        fontSize = 12.5.sp,
                        color = Sub,
                        modifier = Modifier.padding(bottom = 8.dp)
                    )
                } else {
                    settings.forEach { st ->
                        val clickable = st.editable
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .then(
                                    if (clickable) Modifier.clickable(
                                        interactionSource = remember { MutableInteractionSource() },
                                        indication = null
                                    ) { onSettingClick(st) } else Modifier
                                )
                                .padding(horizontal = 6.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = st.label,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Medium,
                                color = Sub
                            )
                            Spacer(Modifier.weight(1f))
                            Text(
                                text = st.valueText,
                                fontSize = 15.5.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = if (clickable) Ink else Ink.copy(alpha = 0.72f),
                                letterSpacing = (-0.2).sp
                            )
                            if (clickable) {
                                Spacer(Modifier.width(2.dp))
                                Icon(
                                    imageVector = Icons.Rounded.ChevronRight,
                                    contentDescription = null,
                                    tint = Sub.copy(alpha = 0.7f),
                                    modifier = Modifier.size(18.dp)
                                )
                            } else {
                                Spacer(Modifier.width(20.dp))
                            }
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

@Composable
private fun SoftDivider(height: Dp) {
    Box(
        Modifier
            .width(1.dp)
            .height(height)
            .background(Hair.copy(alpha = 0.75f))
    )
}

/** Label on the left, live value right-aligned (tabular feel), one line each. */
@Composable
private fun ParamRow(label: String, value: String) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = label,
            fontSize = 12.5.sp,
            fontWeight = FontWeight.Medium,
            color = Sub,
            maxLines = 1
        )
        Spacer(Modifier.weight(1f))
        AnimatedValueText(
            text = value,
            fontSize = 16.5.sp,
            fontWeight = FontWeight.SemiBold,
            color = Ink,
            letterSpacing = (-0.2).sp
        )
    }
}

/**
 * Aperture-ring dial: a 270° arc with the even f-stop ticks (1.8 … 22), a blue active arc and a
 * knob that glides to the current f-number (log-interpolated between neighbouring stops).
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

    Box(
        modifier = modifier.size(124.dp),
        contentAlignment = Alignment.Center
    ) {
        Canvas(Modifier.fillMaxSize()) {
            val center = Offset(size.width / 2f, size.height / 2f)
            val stroke = 8.dp.toPx()
            val r = 44.dp.toPx()
            val start = 135f
            val sweep = 270f
            val arcTopLeft = Offset(center.x - r, center.y - r)
            val arcSize = Size(r * 2f, r * 2f)

            // track
            drawArc(
                color = Color(0xFFE5E7ED),
                startAngle = start,
                sweepAngle = sweep,
                useCenter = false,
                topLeft = arcTopLeft,
                size = arcSize,
                style = Stroke(width = stroke, cap = StrokeCap.Round)
            )
            // active arc up to the current f-stop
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
            // f-stop tick marks just outside the arc
            val tickColor = Sub.copy(alpha = 0.38f)
            val tickStroke = 1.6.dp.toPx()
            for (i in stops.indices) {
                val t = i / (stops.size - 1f)
                val rad = Math.toRadians((start + sweep * t).toDouble())
                val cos = kotlin.math.cos(rad).toFloat()
                val sin = kotlin.math.sin(rad).toFloat()
                val r0 = 52.dp.toPx()
                val r1 = 57.dp.toPx()
                drawLine(
                    color = tickColor,
                    start = Offset(center.x + cos * r0, center.y + sin * r0),
                    end = Offset(center.x + cos * r1, center.y + sin * r1),
                    strokeWidth = tickStroke,
                    cap = StrokeCap.Round
                )
            }
            // knob riding the active arc
            if (hasValue) {
                val rad = Math.toRadians((start + sweep * fraction).toDouble())
                val pos = Offset(
                    center.x + kotlin.math.cos(rad).toFloat() * r,
                    center.y + kotlin.math.sin(rad).toFloat() * r
                )
                val knob = 8.dp.toPx()
                drawCircle(color = Color.White, radius = knob, center = pos)
                drawCircle(color = Blue, radius = knob, center = pos, style = Stroke(width = 2.4.dp.toPx()))
                drawCircle(color = Blue, radius = 2.6.dp.toPx(), center = pos)
            }
        }
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            AnimatedValueText(
                text = text,
                fontSize = 21.sp,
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

/**
 * Bottom sheet listing the allowed values of one camera setting. Tapping a value writes it to the
 * body (SetDevicePropValue, re-read afterwards) and the highlighted row moves; a failure shows a
 * short line instead of raw error codes.
 */
@Composable
fun SettingPickerSheet(
    visible: Boolean,
    setting: CameraSetting,
    onDismiss: () -> Unit,
    onApply: suspend (Any?) -> Result<String>
) {
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    var failed by remember { mutableStateOf(false) }
    LaunchedEffect(setting.code, visible) {
        message = null
        failed = false
        busy = false
    }
    val scrim by animateFloatAsState(
        targetValue = if (visible) 1f else 0f,
        animationSpec = tween(200),
        label = "settingScrim"
    )
    Box(Modifier.fillMaxSize()) {
        Box(
            Modifier
                .fillMaxSize()
                .graphicsLayer { alpha = scrim }
                .background(Color.Black.copy(alpha = 0.42f))
                .then(
                    if (visible && !busy) Modifier.clickable(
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
                    animationSpec = spring(dampingRatio = 0.86f, stiffness = Spring.StiffnessMediumLow)
                ) { it } + fadeIn(tween(160)),
                exit = slideOutVertically(tween(220)) { it } + fadeOut(tween(140))
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(topStart = 30.dp, topEnd = 30.dp))
                        .background(Card)
                        .navigationBarsPadding()
                        .padding(start = 18.dp, end = 18.dp, top = 12.dp, bottom = 16.dp)
                ) {
                    Box(
                        Modifier
                            .align(Alignment.CenterHorizontally)
                            .size(38.dp, 4.dp)
                            .background(Hair, RoundedCornerShape(50))
                    )
                    Spacer(Modifier.height(14.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(
                                text = setting.label,
                                fontSize = 18.sp,
                                fontWeight = FontWeight.Bold,
                                color = Ink
                            )
                            Spacer(Modifier.height(2.dp))
                            Text(
                                text = "当前 ${setting.valueText}",
                                fontSize = 12.sp,
                                color = Sub
                            )
                        }
                        Pressable(onClick = { if (!busy) onDismiss() }, scaleDown = 0.9f) {
                            Box(
                                modifier = Modifier
                                    .size(32.dp)
                                    .background(Field, CircleShape),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Close,
                                    contentDescription = "关闭",
                                    tint = Sub,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }
                    }
                    Spacer(Modifier.height(10.dp))
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 340.dp)
                            .verticalScroll(rememberScrollState())
                    ) {
                        setting.options.forEach { opt ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(14.dp))
                                    .background(
                                        if (opt.selected) Field else Color.Transparent,
                                        RoundedCornerShape(14.dp)
                                    )
                                    .clickable(
                                        interactionSource = remember { MutableInteractionSource() },
                                        indication = null,
                                        enabled = !busy && !opt.selected
                                    ) {
                                        busy = true
                                        message = null
                                        scope.launch {
                                            val res = onApply(opt.value)
                                            busy = false
                                            failed = res.isFailure
                                            message = res.getOrElse { e -> "未能修改：${e.message ?: "请重试"}" }
                                        }
                                    }
                                    .padding(horizontal = 14.dp, vertical = 13.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = opt.label,
                                    fontSize = 15.sp,
                                    fontWeight = if (opt.selected) FontWeight.SemiBold else FontWeight.Normal,
                                    color = Ink,
                                    modifier = Modifier.weight(1f)
                                )
                                if (opt.selected) {
                                    Icon(
                                        imageVector = Icons.Rounded.Check,
                                        contentDescription = "当前值",
                                        tint = Blue,
                                        modifier = Modifier.size(19.dp)
                                    )
                                }
                            }
                        }
                    }
                    if (message != null) {
                        Spacer(Modifier.height(8.dp))
                        Text(
                            text = message!!,
                            fontSize = 12.5.sp,
                            color = if (failed) Red else Color(0xFF1E8E3E),
                            modifier = Modifier.padding(horizontal = 6.dp)
                        )
                    }
                    Spacer(Modifier.height(12.dp))
                    CapsuleButton(
                        text = if (busy) "正在设置…" else "关闭",
                        onClick = { if (!busy) onDismiss() },
                        enabled = !busy,
                        loading = busy,
                        style = CapsuleStyle.SECONDARY,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }
        }
    }
}
