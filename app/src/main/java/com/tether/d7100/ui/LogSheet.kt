package com.tether.d7100.ui

import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.Icon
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
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * Unified in-app operation log sheet: a bottom panel over a dimmed scrim with the newest lines
 * scrolled into view, a copy-all button (copies every retained line to the clipboard) and a close
 * button. Used from the connect screen (seven downward swipes) and from the connected app.
 */
@Composable
fun LogSheet(
    visible: Boolean,
    logs: List<String>,
    onClose: () -> Unit
) {
    val clipboard = LocalClipboardManager.current
    val ctx = androidx.compose.ui.platform.LocalContext.current
    var copied by remember { mutableStateOf(false) }
    var savedMsg by remember { mutableStateOf<String?>(null) }
    var saving by remember { mutableStateOf(false) }
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    LaunchedEffect(copied) {
        if (copied) {
            kotlinx.coroutines.delay(1600)
            copied = false
        }
    }
    LaunchedEffect(savedMsg) {
        if (savedMsg != null) {
            kotlinx.coroutines.delay(4000)
            savedMsg = null
        }
    }

    Box(Modifier.fillMaxSize()) {
        // scrim fades in/out behind the sheet; tap it to close
        AnimatedVisibility(
            visible = visible,
            enter = fadeIn(tween(200)),
            exit = fadeOut(tween(200))
        ) {
            Box(
                Modifier
                    .fillMaxSize()
                    .background(Color_Scrim)
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = onClose
                    )
            )
        }
        // the sheet slides up from the bottom when it appears and slides back down on close
        AnimatedVisibility(
            visible = visible,
            enter = slideInVertically(
                animationSpec = tween(durationMillis = 340, easing = FastOutSlowInEasing),
                initialOffsetY = { it }
            ) + fadeIn(tween(140)),
            exit = slideOutVertically(
                animationSpec = tween(durationMillis = 260, easing = FastOutSlowInEasing),
                targetOffsetY = { it }
            ),
            modifier = Modifier.align(Alignment.BottomCenter)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .fillMaxHeight(0.78f)
                    .clip(RoundedCornerShape(topStart = 26.dp, topEnd = 26.dp))
                    .background(Card)
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = {}
                    )
                    .navigationBarsPadding()
                    .padding(start = 20.dp, end = 20.dp, top = 12.dp, bottom = 16.dp)
            ) {
            Box(
                Modifier
                    .align(Alignment.CenterHorizontally)
                    .size(38.dp, 4.dp)
                    .background(Ink.copy(alpha = 0.16f), RoundedCornerShape(50))
            )
            Spacer(Modifier.height(12.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(
                        text = "操作日志",
                        fontSize = 17.sp,
                        fontWeight = FontWeight.Bold,
                        color = Ink,
                        letterSpacing = (-0.2).sp
                    )
                    Spacer(Modifier.height(1.dp))
                    Text(
                        text = savedMsg ?: "${logs.size} 条 · 最新的在最下面",
                        fontSize = 11.5.sp,
                        color = if (savedMsg != null) Green else Sub
                    )
                }
                // save as a .txt file (Downloads/Tether): easy to send to a PC as a file even when
                // the log is too long for a chat message
                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(50))
                        .background(Field)
                        .clickable(enabled = logs.isNotEmpty() && !saving) {
                            saving = true
                            scope.launch(kotlinx.coroutines.Dispatchers.IO) {
                                val path = saveLogFile(ctx, logs)
                                withContext(kotlinx.coroutines.Dispatchers.Main) {
                                    saving = false
                                    savedMsg = if (path != null) "已保存：$path" else "保存失败，请用复制"
                                }
                            }
                        }
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = if (saving) "保存中…" else "存文件",
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = Ink
                    )
                }
                Spacer(Modifier.width(8.dp))
                // copy all
                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(50))
                        .background(if (copied) Green.copy(alpha = 0.14f) else Field)
                        .clickable(enabled = logs.isNotEmpty()) {
                            clipboard.setText(AnnotatedString(logs.joinToString("\n")))
                            copied = true
                        }
                        .padding(horizontal = 14.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = if (copied) "已复制" else "复制",
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = if (copied) Green else Ink
                    )
                }
                Spacer(Modifier.width(8.dp))
                Pressable(onClick = onClose, scaleDown = 0.9f) {
                    Box(
                        modifier = Modifier
                            .size(34.dp)
                            .background(Field, CircleShape),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Close,
                            contentDescription = "关闭日志",
                            tint = Sub,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
            }
            Spacer(Modifier.height(10.dp))
            Box(
                Modifier
                    .fillMaxWidth()
                    .height(1.dp)
                    .background(Hair)
            )
            Spacer(Modifier.height(10.dp))
            val scroll = rememberScrollState()
            LaunchedEffect(logs.size) {
                scroll.animateScrollTo(Int.MAX_VALUE)
            }
            Column(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .verticalScroll(scroll)
            ) {
                if (logs.isEmpty()) {
                    Text(
                        text = "暂无日志",
                        fontSize = 13.sp,
                        color = Sub,
                        modifier = Modifier.padding(vertical = 20.dp)
                    )
                } else {
                    logs.forEach { line ->
                        // message in dark ink, the trailing "| state snapshot" slightly dimmer
                        val cut = line.indexOf(" | ")
                        val text = buildAnnotatedString {
                            if (cut > 0) {
                                append(line.substring(0, cut))
                                append(" | ")
                                append(line.substring(cut + 3))
                                addStyle(SpanStyle(color = Ink.copy(alpha = 0.5f)), cut + 3, line.length)
                            } else {
                                append(line)
                            }
                        }
                        Text(
                            text = text,
                            fontSize = 11.sp,
                            color = Ink.copy(alpha = 0.86f),
                            fontFamily = FontFamily.Monospace,
                            lineHeight = 16.sp,
                            modifier = Modifier.padding(vertical = 2.dp)
                        )
                    }
                }
            }
            Spacer(Modifier.height(8.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.Center
            ) {
                Text(
                    text = "点「复制」把全部日志发给我即可排查问题",
                    fontSize = 11.sp,
                    color = Sub.copy(alpha = 0.8f)
                )
            }
            }
        }
    }
}

private val Color_Scrim = androidx.compose.ui.graphics.Color.Black.copy(alpha = 0.42f)

/**
 * Writes the whole operation log to a plain-text file the user can attach in WeChat / copy via
 * USB: MediaStore Downloads/Tether/tether-log-*.txt on Android 10+, else the app's external
 * files dir. Returns a short location label for the sheet header.
 */
private fun saveLogFile(ctx: android.content.Context, logs: List<String>): String? {
    val name = "tether-log-" + java.text.SimpleDateFormat("yyyyMMdd-HHmmss", java.util.Locale.US)
        .format(java.util.Date()) + ".txt"
    val content = logs.joinToString("\n")
    try {
        if (android.os.Build.VERSION.SDK_INT >= 29) {
            val values = android.content.ContentValues().apply {
                put(android.provider.MediaStore.MediaColumns.DISPLAY_NAME, name)
                put(android.provider.MediaStore.MediaColumns.MIME_TYPE, "text/plain")
                put(android.provider.MediaStore.MediaColumns.RELATIVE_PATH, "Download/Tether")
            }
            val uri = ctx.contentResolver.insert(
                android.provider.MediaStore.Downloads.EXTERNAL_CONTENT_URI, values
            )
            if (uri != null) {
                ctx.contentResolver.openOutputStream(uri)?.use { it.write(content.toByteArray(Charsets.UTF_8)) }
                return "下载/Tether/$name"
            }
        }
    } catch (_: Throwable) {
    }
    return try {
        val dir = java.io.File(ctx.getExternalFilesDir(null) ?: ctx.filesDir, "logs").apply { mkdirs() }
        val f = java.io.File(dir, name)
        f.writeText(content, Charsets.UTF_8)
        f.absolutePath
    } catch (_: Throwable) {
        null
    }
}
