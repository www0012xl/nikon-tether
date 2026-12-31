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
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.graphicsLayer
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
                        Spacer(Modifier.height(7.dp))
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
                        text = lens.apertureText ?: "—"
                    )
                    Spacer(Modifier.width(12.dp))
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            ParamTile(
                                label = "焦距",
                                value = lens.focalLengthMm?.let { "${lens.focalText} mm" } ?: "—",
                                modifier = Modifier.weight(1f)
                            )
                            ParamTile(
                                label = "快门",
                                value = lens.shutterText ?: "—",
                                modifier = Modifier.weight(1f)
                            )
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            ParamTile(
                                label = "ISO",
                                value = lens.iso?.toString() ?: "—",
                                modifier = Modifier.weight(1f)
                            )
                            ParamTile(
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

            // ============================================================ body settings card (view only)
            TetherCard(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp),
                contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 17.dp, bottom = 18.dp)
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
                        fontSize = 10.5.sp,
                        fontWeight = FontWeight.Medium,
                        color = Sub.copy(alpha = 0.85f),
                        modifier = Modifier
                            .background(Field, RoundedCornerShape(50))
                            .padding(horizontal = 7.dp, vertical = 2.dp)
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
                Spacer(Modifier.height(12.dp))
                if (settings.isEmpty()) {
                    Text(
                        text = "等待读取相机设置…",
                        fontSize = 12.5.sp,
                        color = Sub
                    )
                } else {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        settings.chunked(2).forEach { pair ->
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                pair.forEach { st ->
                                    ParamTile(
                                        label = st.label,
                                        value = st.valueText,
                                        modifier = Modifier.weight(1f)
                                    )
                                }
                                if (pair.size == 1) Spacer(Modifier.weight(1f))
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

/** Compact read-only value tile: small caption above a bold number, in a soft field pill. */
@Composable
private fun ParamTile(label: String, value: String, modifier: Modifier = Modifier) {
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(14.dp))
            .background(Field)
            .padding(horizontal = 11.dp, vertical = 9.dp)
    ) {
        Text(
            text = label,
            fontSize = 11.sp,
            fontWeight = FontWeight.Medium,
            color = Sub,
            maxLines = 1
        )
        Spacer(Modifier.height(2.dp))
        AnimatedValueText(
            text = value,
            fontSize = 15.5.sp,
            fontWeight = FontWeight.SemiBold,
            color = Ink,
            letterSpacing = (-0.2).sp
        )
    }
}

/**
 * Realistic aperture dial: a 7-blade iris whose polygonal opening closes as the f-number grows
 * (f/1.8 wide open … f/22 a tiny hole). The blades are drawn as overlapping half-planes rotated
 * around the centre, which is exactly how a mechanical iris produces its pinwheel pattern.
 */
@Composable
private fun ApertureDial(
    fNumber: Double?,
    text: String,
    modifier: Modifier = Modifier
) {
    val stops = remember { doubleArrayOf(1.8, 2.8, 4.0, 5.6, 8.0, 11.0, 16.0, 22.0) }
    val targetOpen = remember(fNumber) {
        val f = fNumber?.takeIf { it > 0.0 } ?: return@remember -1f
        val frac = when {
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
        1f - frac // small f-number = wide open
    }
    val hasValue = targetOpen >= 0f
    val open by animateFloatAsState(
        targetValue = if (hasValue) targetOpen else 0.62f,
        animationSpec = spring(dampingRatio = 0.72f, stiffness = 190f),
        label = "apertureIris"
    )

    Box(
        modifier = modifier.size(width = 112.dp, height = 132.dp),
        contentAlignment = Alignment.TopCenter
    ) {
        Canvas(Modifier.fillMaxSize()) {
            val cx = size.width / 2f
            val cy = 46.dp.toPx()
            val R = 40.dp.toPx()
            val center = Offset(cx, cy)
            val blades = 7

            // soft bezel + dark barrel interior
            drawCircle(color = Color(0xFFDDE0E8), radius = R + 5.dp.toPx(), center = center)
            drawCircle(color = Color(0xFFF7F8FB), radius = R + 3.6.dp.toPx(), center = center)
            drawCircle(color = Color(0xFF121418), radius = R, center = center)

            // opening: apothem of the blade polygon, shrinks as the lens stops down
            val apothem = R * (0.10f + 0.74f * open)
            val circleClip = Path().apply {
                addOval(androidx.compose.ui.geometry.Rect(center, R))
            }
            clipPath(circleClip) {
                val step = 360f / blades
                val h = sqrt((R * R - apothem * apothem).coerceAtLeast(0f))
                for (k in 0 until blades) {
                    rotate(degrees = k * step, pivot = center) {
                        val path = Path().apply {
                            moveTo(cx + apothem, cy - h)
                            lineTo(cx + R + 1f, cy - R)
                            lineTo(cx + R + 1f, cy + R)
                            lineTo(cx + apothem, cy + h)
                            close()
                        }
                        drawPath(
                            path = path,
                            color = if (k % 2 == 0) Color(0xFF49505D) else Color(0xFF383E49)
                        )
                        // bright bevel along the blade edge, plus a lighter inner streak
                        drawLine(
                            color = Color.White.copy(alpha = 0.24f),
                            start = Offset(cx + apothem, cy - h),
                            end = Offset(cx + apothem, cy + h),
                            strokeWidth = 1.3.dp.toPx()
                        )
                        drawLine(
                            color = Color.Black.copy(alpha = 0.35f),
                            start = Offset(cx + apothem + 2.dp.toPx(), cy - h),
                            end = Offset(cx + apothem + 2.dp.toPx(), cy + h),
                            strokeWidth = 1.6.dp.toPx()
                        )
                    }
                }
                // deep dark interior seen through the opening
                val hole = Path().apply {
                    val vertexR = apothem / cos(Math.PI / blades).toFloat()
                    for (k in 0 until blades) {
                        val a = Math.toRadians((k * step - 90f + step / 2f).toDouble())
                        val x = cx + cos(a).toFloat() * vertexR
                        val y = cy + sin(a).toFloat() * vertexR
                        if (k == 0) moveTo(x, y) else lineTo(x, y)
                    }
                    close()
                }
                drawPath(hole, color = Color(0xFF040507))
                drawPath(
                    hole,
                    color = Color(0xFF7FB2FF).copy(alpha = 0.22f),
                    style = Stroke(width = 1.3.dp.toPx())
                )
                // depth: darken the outer rim of the barrel
                drawCircle(
                    brush = androidx.compose.ui.graphics.Brush.radialGradient(
                        colors = listOf(
                            Color.Transparent,
                            Color.Black.copy(alpha = 0.42f)
                        ),
                        center = center,
                        radius = R
                    ),
                    radius = R,
                    center = center
                )
            }
            // glassy highlight over the top-left of the barrel
            drawArc(
                color = Color.White.copy(alpha = 0.10f),
                startAngle = 205f,
                sweepAngle = 70f,
                useCenter = false,
                topLeft = Offset(cx - R * 0.86f, cy - R * 0.86f),
                size = Size(R * 1.72f, R * 1.72f),
                style = Stroke(width = 2.2.dp.toPx(), cap = StrokeCap.Round)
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
