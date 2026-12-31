package com.tether.d7100.ui

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.tether.d7100.util.FrameSpec
import com.tether.d7100.util.FrameStyle
import com.tether.d7100.util.PhotoFrames
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.max

/**
 * Bottom panel for the frame watermark: live preview, three frame styles and editable text
 * lines (brand / model / exposure parameters / date). "保存" exports a framed copy to the gallery.
 */
@Composable
fun FramePanel(
    preview: ImageBitmap?,
    spec: FrameSpec,
    busy: Boolean,
    message: String?,
    onChange: (FrameSpec) -> Unit,
    onSave: () -> Unit,
    onClose: () -> Unit
) {
    val white = Color.White

    // live preview rendered at <= 520 px on a background thread, re-rendered on any edit
    var rendered by remember { mutableStateOf<ImageBitmap?>(null) }
    LaunchedEffect(preview, spec) {
        val src = preview ?: return@LaunchedEffect
        rendered = withContext(Dispatchers.Default) {
            runCatching {
                val maxEdge = 460f
                val scale = maxEdge / max(src.width, src.height).toFloat()
                val small = if (scale < 1f) {
                    Bitmap.createScaledBitmap(src.asAndroidBitmap(), (src.width * scale).toInt(), (src.height * scale).toInt(), true)
                } else src.asAndroidBitmap()
                val out = PhotoFrames.render(small, spec)
                if (small !== src.asAndroidBitmap()) small.recycle()
                out.asImageBitmap()
            }.getOrNull()
        }
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(topStart = 30.dp, topEnd = 30.dp))
            .background(Color(0xFF1B1B1E).copy(alpha = 0.97f))
            .navigationBarsPadding()
            .padding(start = 18.dp, end = 18.dp, top = 12.dp, bottom = 14.dp)
    ) {
        Box(
            Modifier
                .align(Alignment.CenterHorizontally)
                .size(38.dp, 4.dp)
                .background(white.copy(alpha = 0.28f), RoundedCornerShape(50))
        )
        Spacer(Modifier.height(12.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("边框水印", fontSize = 17.sp, fontWeight = FontWeight.Bold, color = white)
            Spacer(Modifier.width(8.dp))
            Text(
                text = "导出到相册，不改动相机文件",
                fontSize = 11.sp,
                color = white.copy(alpha = 0.45f),
                modifier = Modifier.weight(1f),
                maxLines = 1
            )
            Pressable(onClick = onSave, enabled = !busy, scaleDown = 0.94f) {
                Text(
                    text = if (busy) "保存中…" else "保存到相册",
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = if (busy) white.copy(alpha = 0.5f) else Color(0xFF1D1D1F),
                    modifier = Modifier
                        .clip(RoundedCornerShape(50))
                        .background(if (busy) white.copy(alpha = 0.14f) else white)
                        .padding(horizontal = 14.dp, vertical = 7.dp)
                )
            }
            Spacer(Modifier.width(8.dp))
            Pressable(onClick = onClose, scaleDown = 0.9f) {
                Text(
                    text = "收起",
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Medium,
                    color = white.copy(alpha = 0.75f),
                    modifier = Modifier.padding(horizontal = 4.dp, vertical = 6.dp)
                )
            }
        }
        Spacer(Modifier.height(10.dp))

        // ---- live preview
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(196.dp)
                .clip(RoundedCornerShape(16.dp))
                .background(Color.Black.copy(alpha = 0.45f)),
            contentAlignment = Alignment.Center
        ) {
            val img = rendered
            if (img != null) {
                Image(
                    bitmap = img,
                    contentDescription = "边框预览",
                    contentScale = ContentScale.Fit,
                    modifier = Modifier.fillMaxWidth()
                )
            } else {
                Text("预览生成中…", fontSize = 12.sp, color = white.copy(alpha = 0.5f))
            }
        }
        Spacer(Modifier.height(10.dp))

        // ---- frame styles
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FrameStyle.entries.forEach { st ->
                val selected = spec.style == st
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(50))
                        .background(if (selected) white else white.copy(alpha = 0.10f))
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null
                        ) { onChange(spec.copy(style = st)) },
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = st.label,
                        fontSize = 12.5.sp,
                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                        color = if (selected) Color(0xFF1D1D1F) else white.copy(alpha = 0.82f),
                        modifier = Modifier.padding(vertical = 8.dp)
                    )
                }
            }
        }
        Spacer(Modifier.height(10.dp))

        // ---- editable text lines
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FrameField("品牌", spec.brand, { onChange(spec.copy(brand = it)) }, Modifier.weight(1f))
            FrameField("型号", spec.model, { onChange(spec.copy(model = it)) }, Modifier.weight(1f))
        }
        Spacer(Modifier.height(8.dp))
        FrameField("参数（焦距 · 光圈 · 快门 · ISO）", spec.params, { onChange(spec.copy(params = it)) }, Modifier.fillMaxWidth())
        Spacer(Modifier.height(8.dp))
        FrameField("日期 · 地点", spec.date, { onChange(spec.copy(date = it)) }, Modifier.fillMaxWidth())

        if (message != null) {
            Spacer(Modifier.height(8.dp))
            Text(
                text = message,
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
                color = if (message.startsWith("保存失败")) Color(0xFFFF6B60) else Color(0xFF6BE39B),
                lineHeight = 17.sp
            )
        }
        Spacer(Modifier.height(4.dp))
    }
}

@Composable
private fun FrameField(
    label: String,
    value: String,
    onChange: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    Column(modifier) {
        Text(
            text = label,
            fontSize = 10.5.sp,
            color = Color.White.copy(alpha = 0.5f),
            maxLines = 1
        )
        Spacer(Modifier.height(4.dp))
        BasicTextField(
            value = value,
            onValueChange = onChange,
            singleLine = true,
            textStyle = TextStyle(
                color = Color.White,
                fontSize = 13.sp,
                fontWeight = FontWeight.Medium
            ),
            cursorBrush = SolidColor(Color.White),
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(10.dp))
                .background(Color.White.copy(alpha = 0.10f))
                .padding(horizontal = 10.dp, vertical = 8.dp)
        )
    }
}
