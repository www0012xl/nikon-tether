package com.tether.d7100.ui

import android.os.StatFs
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DoneAll
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.Movie
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Storage
import androidx.compose.material.icons.rounded.SwapVert
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.tether.d7100.camera.SavedTotals
import com.tether.d7100.camera.TransferItem
import com.tether.d7100.camera.TransferState
import com.tether.d7100.util.Fmt
import kotlin.math.roundToInt

@Composable
fun TransfersScreen(
    transfers: List<TransferItem>,
    savedTotals: SavedTotals,
    onCancel: (Int) -> Unit,
    onRetry: (Int) -> Unit,
    onRetryAll: () -> Unit,
    onDismiss: (Int) -> Unit,
    onClearFailed: () -> Unit,
    onClearFinished: () -> Unit,
    modifier: Modifier = Modifier
) {
    val ordered = remember(transfers) {
        transfers.sortedWith(
            compareBy<TransferItem> {
                when (it.state) {
                    TransferState.RUNNING -> 0
                    TransferState.QUEUED -> 1
                    TransferState.FAILED -> 2
                    TransferState.DONE -> 3
                    TransferState.CANCELLED -> 4
                }
            }.thenByDescending { it.startedAt }
        )
    }
    val active = ordered.filter { it.isActive }
    val failed = ordered.filter { it.state == TransferState.FAILED }
    val finished = ordered.filter { it.state == TransferState.DONE || it.state == TransferState.CANCELLED }
    val done = ordered.filter { it.state == TransferState.DONE }
    val doneBytes = done.sumOf { it.total }

    val activeTotal = active.sumOf { it.total }.coerceAtLeast(1L)
    val activeDone = active.sumOf { if (it.state == TransferState.RUNNING) it.transferred else 0L }
    val overall = (activeDone.toDouble() / activeTotal.toDouble()).coerceIn(0.0, 1.0).toFloat()
    val totalSpeed = transfers.filter { it.state == TransferState.RUNNING }.sumOf { it.speedBps }
    val phone = rememberPhoneStorage()

    val subtitle = when {
        active.isNotEmpty() -> "正在保存 ${active.size} 个文件"
        transfers.isEmpty() -> "从相机保存到手机相册"
        else -> "本次已保存 ${done.size} 个 · ${Fmt.bytes(doneBytes)}"
    }

    Box(modifier.fillMaxSize()) {
    Column(
        modifier = Modifier
            .align(Alignment.TopCenter)
            .widthIn(max = ContentMaxWidth)
            .fillMaxWidth()
            .fillMaxHeight()
            .statusBarsPadding()
    ) {
        Spacer(Modifier.height(10.dp))

        // ---------------- header
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 22.dp)
        ) {
            Text(
                text = "传输",
                fontSize = 34.sp,
                fontWeight = FontWeight.Bold,
                color = Ink,
                letterSpacing = (-0.8).sp
            )
            Spacer(Modifier.height(3.dp))
            Text(subtitle, fontSize = 13.5.sp, color = Sub)
        }

        Spacer(Modifier.height(14.dp))

        LazyColumn(
            modifier = Modifier.weight(1f),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 2.dp, bottom = 128.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // ---------------- summary hero
            item(key = "hero") {
                if (active.isNotEmpty()) {
                    ActiveHero(
                        count = active.size,
                        running = active.count { it.state == TransferState.RUNNING },
                        queued = active.count { it.state == TransferState.QUEUED },
                        overall = overall,
                        doneBytes = activeDone,
                        totalBytes = activeTotal,
                        speed = totalSpeed,
                        remainBytes = (activeTotal - activeDone).coerceAtLeast(0L),
                        failedCount = failed.size
                    )
                } else {
                    IdleHero(
                        doneCount = done.size,
                        doneBytes = doneBytes,
                        totals = savedTotals,
                        failedCount = failed.size
                    )
                }
            }

            if (active.isNotEmpty()) {
                item(key = "h-active") {
                    SectionHeader("进行中与排队", "${active.size} 个文件")
                }
                items(active, key = { "a-${it.handle}" }) { item ->
                    TransferCard(item = item, onCancel = onCancel)
                }
            }

            if (failed.isNotEmpty()) {
                item(key = "h-failed") {
                    SectionHeader(
                        title = "需要处理",
                        meta = "${failed.size} 个失败",
                        actionText = "全部重试",
                        onAction = onRetryAll,
                        secondaryActionText = "清除",
                        onSecondaryAction = onClearFailed
                    )
                }
                items(failed, key = { "f-${it.handle}" }) { item ->
                    TransferCard(
                        item = item,
                        onCancel = onCancel,
                        onRetry = onRetry,
                        onDismiss = onDismiss
                    )
                }
            }

            if (finished.isNotEmpty()) {
                item(key = "h-done") {
                    SectionHeader(
                        title = "已完成",
                        meta = "本次 ${done.size} 个 · ${Fmt.bytes(doneBytes)}",
                        actionText = "清除已完成",
                        onAction = onClearFinished
                    )
                }
                items(finished, key = { "d-${it.handle}" }) { item ->
                    TransferCard(item = item, onCancel = onCancel)
                }
            }

            item(key = "locations") { SaveLocationCard() }

            if (phone != null) {
                item(key = "phone") { PhoneStorageCard(phone) }
            }
        }
    }
    }
}

// =============================================================================================
// Summary hero
// =============================================================================================

@Composable
private fun ActiveHero(
    count: Int,
    running: Int,
    queued: Int,
    overall: Float,
    doneBytes: Long,
    totalBytes: Long,
    speed: Long,
    remainBytes: Long,
    failedCount: Int
) {
    val pct by animateFloatAsState(
        targetValue = overall.coerceIn(0f, 1f),
        animationSpec = tween(260),
        label = "overallProgress"
    )
    val shape = RoundedCornerShape(28.dp)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(
                Brush.linearGradient(listOf(Color(0xFF26262A), Color(0xFF101012)))
            )
            .padding(20.dp)
    ) {
        Row(verticalAlignment = Alignment.Top) {
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    StatusDot(Green, pulsing = true, size = 7.dp)
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = "正在保存到相册",
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = Color.White.copy(alpha = 0.72f),
                        letterSpacing = 1.0.sp
                    )
                }
                Spacer(Modifier.height(10.dp))
                Row(verticalAlignment = Alignment.Bottom) {
                    Text(
                        text = "${(pct * 100).roundToInt().coerceIn(0, 100)}%",
                        fontSize = 38.sp,
                        fontWeight = FontWeight.Bold,
                        color = Color.White,
                        letterSpacing = (-1).sp
                    )
                    Spacer(Modifier.width(9.dp))
                    Text(
                        text = "${Fmt.bytes(doneBytes)} / ${Fmt.bytes(totalBytes)}",
                        fontSize = 12.sp,
                        color = Color.White.copy(alpha = 0.58f),
                        modifier = Modifier.padding(bottom = 7.dp)
                    )
                }
            }
            Column(horizontalAlignment = Alignment.End) {
                Text(
                    text = "$count 个文件",
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = Color.White,
                    modifier = Modifier
                        .background(Color.White.copy(alpha = 0.13f), RoundedCornerShape(50))
                        .padding(horizontal = 10.dp, vertical = 6.dp)
                )
                Spacer(Modifier.height(8.dp))
                Text(
                    text = if (queued > 0) "$running 进行中 · $queued 排队" else "$running 进行中",
                    fontSize = 11.5.sp,
                    color = Color.White.copy(alpha = 0.55f)
                )
            }
        }

        Spacer(Modifier.height(16.dp))
        Box(
            Modifier
                .fillMaxWidth()
                .height(7.dp)
                .background(Color.White.copy(alpha = 0.16f), CircleShape)
        ) {
            Box(
                Modifier
                    .fillMaxWidth(pct)
                    .height(7.dp)
                    .background(Color.White, CircleShape)
            )
        }
        Spacer(Modifier.height(12.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = "总速度 ${if (speed > 0) Fmt.speed(speed) else "—"}",
                fontSize = 12.sp,
                color = Color.White.copy(alpha = 0.72f),
                modifier = Modifier.weight(1f)
            )
            Text(
                text = "剩余约 ${etaText(remainBytes, speed) ?: "—"}",
                fontSize = 12.sp,
                color = Color.White.copy(alpha = 0.72f)
            )
        }
        if (failedCount > 0) {
            Spacer(Modifier.height(8.dp))
            Text(
                text = "$failedCount 个文件失败，可在下方列表查看原因",
                fontSize = 11.5.sp,
                color = Color(0xFFFF9F0A)
            )
        }
    }
}

@Composable
private fun IdleHero(
    doneCount: Int,
    doneBytes: Long,
    totals: SavedTotals,
    failedCount: Int
) {
    TetherCard(
        modifier = Modifier.fillMaxWidth(),
        contentPadding = PaddingValues(20.dp)
    ) {
        val hasAny = doneCount > 0 || totals.files > 0
        val accent = if (doneCount > 0) Green else Blue
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                modifier = Modifier
                    .size(48.dp)
                    .background(accent.copy(alpha = 0.12f), RoundedCornerShape(16.dp)),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = if (hasAny) Icons.Rounded.DoneAll else Icons.Rounded.SwapVert,
                    contentDescription = null,
                    tint = accent,
                    modifier = Modifier.size(24.dp)
                )
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    text = when {
                        doneCount > 0 -> "本次已保存 $doneCount 个文件"
                        totals.files > 0 -> "已累计保存 ${totals.files} 个文件"
                        else -> "还没有传输任务"
                    },
                    fontSize = 17.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = Ink
                )
                Spacer(Modifier.height(3.dp))
                Text(
                    text = when {
                        doneCount > 0 -> "共 ${Fmt.bytes(doneBytes)}，已全部写入系统相册"
                        failedCount > 0 -> "有 $failedCount 个文件传输失败，可在下方查看并重新保存"
                        else -> "在图库勾选照片后点底部保存条，即可批量存入相册"
                    },
                    fontSize = 12.5.sp,
                    color = Sub,
                    lineHeight = 17.sp
                )
            }
        }

        Spacer(Modifier.height(16.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            HeroStat(
                label = "累计已保存",
                value = "${totals.files} 个",
                tint = accent,
                modifier = Modifier.weight(1f)
            )
            HeroStat(
                label = "累计大小",
                value = if (totals.bytes > 0) Fmt.bytes(totals.bytes) else "0 B",
                tint = Purple,
                modifier = Modifier.weight(1f)
            )
        }
    }
}

@Composable
private fun HeroStat(label: String, value: String, tint: Color, modifier: Modifier = Modifier) {
    Column(
        modifier = modifier
            .background(Field, RoundedCornerShape(16.dp))
            .padding(horizontal = 14.dp, vertical = 12.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(6.dp).background(tint, CircleShape))
            Spacer(Modifier.width(5.dp))
            Text(label, fontSize = 11.sp, fontWeight = FontWeight.Medium, color = Sub)
        }
        Spacer(Modifier.height(5.dp))
        Text(
            text = value,
            fontSize = 18.sp,
            fontWeight = FontWeight.Bold,
            color = Ink,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

// =============================================================================================
// Info cards
// =============================================================================================

@Composable
private fun SaveLocationCard() {
    TetherCard(
        modifier = Modifier.fillMaxWidth(),
        contentPadding = PaddingValues(20.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            TransferIconBadge(icon = Icons.Rounded.FolderOpen, tint = Blue)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text("保存位置", fontSize = 16.5.sp, fontWeight = FontWeight.SemiBold, color = Ink)
                Spacer(Modifier.height(2.dp))
                Text("写入系统相册 · 无需存储权限", fontSize = 12.sp, color = Sub)
            }
        }
        Spacer(Modifier.height(10.dp))
        LocationRow(icon = Icons.Rounded.Image, tint = Blue, label = "照片 JPG / NEF", path = "Pictures/Tether")
        Hairline()
        LocationRow(icon = Icons.Rounded.Movie, tint = Purple, label = "视频 MOV", path = "Movies/Tether")
        Hairline()
        LocationRow(icon = Icons.Rounded.FolderOpen, tint = Orange, label = "其它文件", path = "Download/Tether")
    }
}

@Composable
private fun LocationRow(icon: ImageVector, tint: Color, label: String, path: String) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .size(32.dp)
                .background(tint.copy(alpha = 0.12f), RoundedCornerShape(10.dp)),
            contentAlignment = Alignment.Center
        ) {
            Icon(icon, null, tint = tint, modifier = Modifier.size(16.dp))
        }
        Spacer(Modifier.width(10.dp))
        Text(
            text = label,
            fontSize = 14.sp,
            fontWeight = FontWeight.Medium,
            color = Ink,
            modifier = Modifier.weight(1f)
        )
        Text(
            text = path,
            fontSize = 11.sp,
            fontWeight = FontWeight.Medium,
            color = Sub,
            modifier = Modifier
                .background(Field, RoundedCornerShape(50))
                .padding(horizontal = 9.dp, vertical = 4.dp)
        )
    }
}

private data class PhoneStorage(val total: Long, val free: Long)

@Composable
private fun rememberPhoneStorage(): PhoneStorage? {
    val context = LocalContext.current
    return remember {
        runCatching {
            val path = context.getExternalFilesDir(null)?.absolutePath ?: context.filesDir.absolutePath
            val stat = StatFs(path)
            PhoneStorage(stat.totalBytes, stat.availableBytes)
        }.getOrNull()?.takeIf { it.total > 0L }
    }
}

@Composable
private fun PhoneStorageCard(storage: PhoneStorage) {
    val used = (storage.total - storage.free).coerceAtLeast(0L)
    val usedFraction = (used.toDouble() / storage.total.toDouble()).coerceIn(0.0, 1.0).toFloat()
    TetherCard(
        modifier = Modifier.fillMaxWidth(),
        contentPadding = PaddingValues(20.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            TransferIconBadge(icon = Icons.Rounded.Storage, tint = Purple)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text("手机存储", fontSize = 16.5.sp, fontWeight = FontWeight.SemiBold, color = Ink)
                Spacer(Modifier.height(2.dp))
                Text("保存照片与视频所用的共享存储空间", fontSize = 12.sp, color = Sub)
            }
            Text(
                text = "${(usedFraction * 100).roundToInt()}% 已用",
                fontSize = 11.5.sp,
                fontWeight = FontWeight.Medium,
                color = if (usedFraction > 0.9f) Red else Sub,
                modifier = Modifier
                    .background(Field, RoundedCornerShape(50))
                    .padding(horizontal = 9.dp, vertical = 5.dp)
            )
        }
        Spacer(Modifier.height(14.dp))
        Row(verticalAlignment = Alignment.Bottom) {
            Column(Modifier.weight(1f)) {
                Text("可用空间", fontSize = 11.sp, fontWeight = FontWeight.Medium, color = Sub)
                Spacer(Modifier.height(2.dp))
                Text(
                    text = Fmt.bytes(storage.free),
                    fontSize = 25.sp,
                    fontWeight = FontWeight.Bold,
                    color = Ink,
                    letterSpacing = (-0.5).sp
                )
            }
            Column(horizontalAlignment = Alignment.End) {
                Text("总容量", fontSize = 11.sp, color = Sub)
                Spacer(Modifier.height(2.dp))
                Text(
                    text = Fmt.bytes(storage.total),
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = Ink
                )
            }
        }
        Spacer(Modifier.height(12.dp))
        ThinProgressBar(
            progress = usedFraction,
            color = if (usedFraction > 0.9f) Red else Blue,
            height = 6.dp
        )
        Spacer(Modifier.height(8.dp))
        Row {
            Text("已用 ${Fmt.bytes(used)}", fontSize = 11.sp, color = Sub, modifier = Modifier.weight(1f))
            Text("共 ${Fmt.bytes(storage.total)}", fontSize = 11.sp, color = Sub)
        }
    }
}

@Composable
private fun TransferIconBadge(icon: ImageVector, tint: Color) {
    Box(
        modifier = Modifier
            .size(38.dp)
            .background(tint.copy(alpha = 0.12f), RoundedCornerShape(12.dp)),
        contentAlignment = Alignment.Center
    ) {
        Icon(icon, null, tint = tint, modifier = Modifier.size(19.dp))
    }
}

@Composable
private fun SectionHeader(
    title: String,
    meta: String,
    actionText: String? = null,
    onAction: (() -> Unit)? = null,
    secondaryActionText: String? = null,
    onSecondaryAction: (() -> Unit)? = null
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 4.dp, start = 4.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = title,
            fontSize = 13.sp,
            fontWeight = FontWeight.SemiBold,
            color = Ink,
            modifier = Modifier.weight(1f)
        )
        Text(text = meta, fontSize = 12.sp, color = Sub)
        if (actionText != null && onAction != null) {
            Spacer(Modifier.width(6.dp))
            Text(
                text = actionText,
                fontSize = 12.5.sp,
                fontWeight = FontWeight.Medium,
                color = Blue,
                modifier = Modifier
                    .clip(RoundedCornerShape(50))
                    .clickable { onAction() }
                    .padding(horizontal = 8.dp, vertical = 4.dp)
            )
        }
        if (secondaryActionText != null && onSecondaryAction != null) {
            Spacer(Modifier.width(2.dp))
            Text(
                text = secondaryActionText,
                fontSize = 12.5.sp,
                fontWeight = FontWeight.Medium,
                color = Sub,
                modifier = Modifier
                    .clip(RoundedCornerShape(50))
                    .clickable { onSecondaryAction() }
                    .padding(horizontal = 8.dp, vertical = 4.dp)
            )
        }
    }
}

// =============================================================================================
// Transfer item card
// =============================================================================================

@Composable
private fun TransferCard(
    item: TransferItem,
    onCancel: (Int) -> Unit,
    onRetry: (Int) -> Unit = {},
    onDismiss: (Int) -> Unit = {}
) {
    TetherCard(
        modifier = Modifier.fillMaxWidth(),
        contentPadding = PaddingValues(16.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            KindBadge(kind = item.kind, size = 42.dp)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    text = item.filename,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = Ink,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(Modifier.height(3.dp))
                Text(
                    text = statusLine(item),
                    fontSize = 12.sp,
                    color = when (item.state) {
                        TransferState.FAILED -> Red
                        TransferState.DONE -> Color(0xFF1E8E3E)
                        else -> Sub
                    },
                    maxLines = 2,
                    lineHeight = 16.sp
                )
            }
            Spacer(Modifier.width(8.dp))
            when (item.state) {
                TransferState.QUEUED, TransferState.RUNNING -> CircleIconButton(
                    icon = Icons.Rounded.Close,
                    onClick = { onCancel(item.handle) },
                    contentDescription = "取消传输",
                    size = 32.dp,
                    iconSize = 15.dp,
                    bg = Field,
                    tint = Sub,
                    bordered = false
                )

                TransferState.DONE -> Icon(
                    imageVector = Icons.Rounded.CheckCircle,
                    contentDescription = "已完成",
                    tint = Green,
                    modifier = Modifier.size(24.dp)
                )

                TransferState.FAILED -> Row(verticalAlignment = Alignment.CenterVertically) {
                    Pressable(onClick = { onRetry(item.handle) }, scaleDown = 0.92f) {
                        Row(
                            modifier = Modifier
                                .background(Blue.copy(alpha = 0.12f), RoundedCornerShape(50))
                                .padding(horizontal = 10.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Refresh,
                                contentDescription = null,
                                tint = Blue,
                                modifier = Modifier.size(14.dp)
                            )
                            Spacer(Modifier.width(4.dp))
                            Text(
                                text = "重试",
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = Blue
                            )
                        }
                    }
                    Spacer(Modifier.width(4.dp))
                    CircleIconButton(
                        icon = Icons.Rounded.Close,
                        onClick = { onDismiss(item.handle) },
                        contentDescription = "移除记录",
                        size = 30.dp,
                        iconSize = 15.dp,
                        bg = Field,
                        tint = Sub,
                        bordered = false
                    )
                }

                TransferState.CANCELLED -> Icon(
                    imageVector = Icons.Rounded.Close,
                    contentDescription = "已取消",
                    tint = Sub.copy(alpha = 0.5f),
                    modifier = Modifier.size(20.dp)
                )
            }
        }

        if (item.state == TransferState.RUNNING || item.state == TransferState.QUEUED) {
            Spacer(Modifier.height(12.dp))
            ThinProgressBar(
                progress = if (item.state == TransferState.RUNNING) item.progress else 0f,
                color = Ink,
                height = 5.dp
            )
        }

        if (item.state == TransferState.DONE && !item.savedName.isNullOrBlank()) {
            Spacer(Modifier.height(10.dp))
            Box(
                Modifier
                    .fillMaxWidth()
                    .background(Field, RoundedCornerShape(12.dp))
                    .padding(horizontal = 12.dp, vertical = 8.dp)
            ) {
                Text(
                    text = "${item.savedLocation ?: "Pictures/Tether"}/${item.savedName}",
                    fontSize = 11.5.sp,
                    color = Sub,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

private fun statusLine(item: TransferItem): String {
    return when (item.state) {
        TransferState.QUEUED -> "等待中 · ${Fmt.bytes(item.total)}"
        TransferState.RUNNING -> {
            val pct = (item.progress * 100).toInt().coerceIn(0, 100)
            val speed = if (item.speedBps > 0) " · ${Fmt.speed(item.speedBps)}" else ""
            val eta = etaText(item.total - item.transferred, item.speedBps)?.let { " · $it" } ?: ""
            "正在传输 $pct%$speed$eta"
        }
        TransferState.DONE -> "已保存到相册 · ${Fmt.bytes(item.total)}"
        TransferState.FAILED -> item.error ?: "传输失败"
        TransferState.CANCELLED -> "已取消"
    }
}

private fun etaText(remainBytes: Long, speedBps: Long): String? {
    if (speedBps <= 0 || remainBytes <= 0) return null
    val sec = (remainBytes / speedBps).coerceAtLeast(1)
    return when {
        sec <= 1 -> "1 秒内"
        sec < 60 -> "剩余 $sec 秒"
        else -> "剩余 ${sec / 60} 分 ${sec % 60} 秒"
    }
}
