package com.tether.d7100.ui

import android.graphics.Bitmap
import android.graphics.SurfaceTexture
import android.media.MediaPlayer
import android.view.Surface
import android.view.TextureView
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ChevronLeft
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Replay
import androidx.compose.material.icons.rounded.FilterFrames
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.SnapshotStateMap
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.tether.d7100.camera.CameraObject
import com.tether.d7100.camera.CameraRepository
import com.tether.d7100.camera.ObjectKind
import com.tether.d7100.camera.ShotGroup
import com.tether.d7100.camera.TransferItem
import com.tether.d7100.camera.TransferState
import android.content.Context
import androidx.compose.ui.platform.LocalContext
import com.tether.d7100.util.ExifLite
import com.tether.d7100.util.FilterSpec
import com.tether.d7100.util.Fmt
import com.tether.d7100.util.FrameSpec
import com.tether.d7100.util.FrameStyle
import com.tether.d7100.util.PhotoFrames
import com.tether.d7100.util.PhotoFilters
import com.tether.d7100.util.StackBlur
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

data class ViewerTarget(val groups: List<ShotGroup>, val startIndex: Int)

/**
 * Full-screen photo viewer:
 *  - blurred copy of the current photo fills the background; swiping pages cross-fades the blur
 *  - left/right pages switch between shots
 *  - swipe up on the photo to reveal the parameter sheet, swipe down to hide it
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun ViewerScreen(
    target: ViewerTarget,
    repo: CameraRepository,
    transfers: List<TransferItem>,
    onBack: () -> Unit,
    onSave: (List<CameraObject>) -> Unit
) {
    val groups = target.groups
    if (groups.isEmpty()) {
        LaunchedEffect(Unit) { onBack() }
        return
    }

    val pagerState = rememberPagerState(
        initialPage = target.startIndex.coerceIn(0, groups.size - 1),
        pageCount = { groups.size }
    )
    val previews = remember { mutableStateMapOf<Int, ImageBitmap>() }
    val blurs = remember { mutableStateMapOf<Int, ImageBitmap>() }
    var showInfo by remember { mutableStateOf(false) }
    // Downward swipe needs to be done twice to leave the preview (prevents accidental exits):
    // the first one shows a hint pill, a second one within 2.5 s actually closes the viewer.
    var exitHint by remember { mutableStateOf(false) }
    var exitArmedAt by remember { mutableStateOf(0L) }
    LaunchedEffect(exitHint) {
        if (exitHint) {
            delay(2500)
            exitHint = false
            exitArmedAt = 0L
        }
    }
    // per-photo look; the filter panel edits the photo on screen
    val filters = remember { mutableStateMapOf<Int, FilterSpec>() }
    var filterOpen by remember { mutableStateOf(false) }
    var filterBusy by remember { mutableStateOf(false) }
    var filterMsg by remember { mutableStateOf<String?>(null) }
    var filterQuality by rememberSaveable { mutableIntStateOf(92) }
    val filterScope = rememberCoroutineScope()

    // ---- frame watermark panel: brand / model / params are remembered between photos
    val ctx = LocalContext.current
    val framePrefs = remember { ctx.getSharedPreferences("frame_prefs", Context.MODE_PRIVATE) }
    var frameOpen by remember { mutableStateOf(false) }
    var frameBusy by remember { mutableStateOf(false) }
    var frameMsg by remember { mutableStateOf<String?>(null) }
    var frameSpec by remember {
        val savedStyle = runCatching { FrameStyle.valueOf(framePrefs.getString("style", "BLUR") ?: "BLUR") }
            .getOrDefault(FrameStyle.BLUR)
        mutableStateOf(
            FrameSpec(
                style = savedStyle,
                brand = framePrefs.getString("brand", null) ?: "NIKON",
                model = framePrefs.getString("model", null) ?: "D7100",
                params = framePrefs.getString("params", null) ?: ""
            )
        )
    }
    fun persistFrame(sp: FrameSpec) {
        framePrefs.edit()
            .putString("style", sp.style.name)
            .putString("brand", sp.brand)
            .putString("model", sp.model)
            .putString("params", sp.params)
            .apply()
    }

    val currentGroup = groups[pagerState.currentPage.coerceIn(0, groups.size - 1)]
    val currentHandle = currentGroup.primary.handle
    LaunchedEffect(currentHandle) {
        filterOpen = false
        filterMsg = null
        frameOpen = false
        frameMsg = null
        repo.note("查看照片：${currentGroup.baseName}（${currentGroup.formatLabel}）")
        // frame defaults: parameters from EXIF unless the user saved their own; date from capture time
        val exif = runCatching { repo.loadPhotoExif(currentGroup.primary) }.getOrNull()
        val autoParams = buildList {
            exif?.focalLengthMm?.let { add("${Fmt.trimNumber(it, 1)}mm") }
            exif?.fNumber?.let { add("f/${Fmt.trimNumber(it, 1)}") }
            exif?.exposureTimeSec?.let { add(Fmt.shutter(it)) }
            exif?.iso?.let { add("ISO $it") }
        }.joinToString("  ")
        val savedParams = framePrefs.getString("params", null)?.takeIf { it.isNotBlank() }
        frameSpec = frameSpec.copy(
            params = savedParams ?: autoParams,
            date = PhotoFrames.formatCaptureDate(currentGroup.primary.captureDate).ifBlank { frameSpec.date }
        )
    }
    // nearest earlier page that already carries a non-default look, offered as "沿用上一张"
    val prevFilter: FilterSpec? = run {
        var idx = pagerState.currentPage - 1
        var found: FilterSpec? = null
        while (idx >= 0) {
            val spec = filters[groups[idx].primary.handle]
            if (spec != null && !spec.isIdentity) {
                found = spec
                break
            }
            idx--
        }
        found
    }

    Box(Modifier.fillMaxSize().background(Color(0xFF111113))) {
        // ---- blurred background of the current page, cross-faded on page change
        Crossfade(targetState = currentHandle, animationSpec = tween(420), label = "viewerBg") { handle ->
            val blur = blurs[handle]
            if (blur != null) {
                Image(
                    bitmap = blur,
                    contentDescription = null,
                    modifier = Modifier
                        .fillMaxSize()
                        .graphicsLayer {
                            scaleX = 1.06f
                            scaleY = 1.06f
                        },
                    contentScale = ContentScale.Crop
                )
            } else {
                Box(Modifier.fillMaxSize().background(Color(0xFF161618)))
            }
        }
        // scrim so white text / photo edges stay readable over the blur
        Box(
            Modifier
                .fillMaxSize()
                .background(
                    Brush.verticalGradient(
                        listOf(
                            Color.Black.copy(alpha = 0.30f),
                            Color.Black.copy(alpha = 0.14f),
                            Color.Black.copy(alpha = 0.52f)
                        )
                    )
                )
        )

        // ---- horizontally paged photos
        HorizontalPager(
            state = pagerState,
            modifier = Modifier.fillMaxSize(),
            beyondViewportPageCount = 1
        ) { page ->
            val g = groups[page]
            ViewerPage(
                group = g,
                repo = repo,
                previews = previews,
                blurs = blurs,
                filter = filters[g.primary.handle] ?: FilterSpec(),
                isActive = pagerState.currentPage == page && !showInfo,
                onSwipeUp = { if (!showInfo && !filterOpen && !frameOpen) showInfo = true },
                onSwipeDown = {
                    // one downward swipe closes an open sheet (parameters, filters, frame); with
                    // nothing open it arms the exit and a second swipe within 2.5 s leaves
                    if (showInfo) {
                        showInfo = false
                        exitHint = false
                    } else if (filterOpen) {
                        filterOpen = false
                        exitHint = false
                    } else if (frameOpen) {
                        frameOpen = false
                        exitHint = false
                    } else {
                        val now = System.currentTimeMillis()
                        if (exitHint && now - exitArmedAt <= 2500L) {
                            onBack()
                        } else {
                            exitArmedAt = now
                            exitHint = true
                        }
                    }
                }
            )
        }

        // ---- first-swipe hint for the two-swipe exit
        AnimatedVisibility(
            visible = exitHint,
            enter = fadeIn(tween(180)),
            exit = fadeOut(tween(180)),
            modifier = Modifier.align(Alignment.BottomCenter)
        ) {
            Box(
                modifier = Modifier
                    .navigationBarsPadding()
                    .padding(bottom = 54.dp)
                    .background(Color.Black.copy(alpha = 0.66f), RoundedCornerShape(50))
                    .padding(horizontal = 16.dp, vertical = 9.dp)
            ) {
                Text(
                    text = "再下滑一次退出",
                    color = Color.White,
                    fontSize = 12.5.sp,
                    fontWeight = FontWeight.Medium
                )
            }
        }

        // ---- top bar
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .statusBarsPadding()
                .padding(horizontal = 14.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Pressable(onClick = onBack, scaleDown = 0.9f) {
                Box(
                    modifier = Modifier
                        .size(40.dp)
                        .background(Color.Black.copy(alpha = 0.36f), CircleShape)
                        .border(1.dp, Color.White.copy(alpha = 0.18f), CircleShape),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Rounded.ChevronLeft,
                        contentDescription = "返回",
                        tint = Color.White,
                        modifier = Modifier.size(22.dp)
                    )
                }
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    text = currentGroup.baseName,
                    color = Color.White,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(Modifier.height(1.dp))
                Text(
                    text = "${currentGroup.formatLabel} · ${currentGroup.files.size} 个文件",
                    color = Color.White.copy(alpha = 0.66f),
                    fontSize = 11.5.sp,
                    maxLines = 1
                )
            }
            if (currentGroup.primary.kind != ObjectKind.VIDEO) {
                Pressable(onClick = { frameOpen = !frameOpen; filterOpen = false; frameMsg = null }, scaleDown = 0.9f) {
                    Box(
                        modifier = Modifier
                            .size(40.dp)
                            .background(Color.Black.copy(alpha = 0.36f), CircleShape)
                            .border(1.dp, Color.White.copy(alpha = 0.18f), CircleShape),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.FilterFrames,
                            contentDescription = "边框水印",
                            tint = Color.White,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }
                Spacer(Modifier.width(8.dp))
                Pressable(onClick = { filterOpen = !filterOpen; frameOpen = false; filterMsg = null }, scaleDown = 0.9f) {
                    Box(
                        modifier = Modifier
                            .size(40.dp)
                            .background(Color.Black.copy(alpha = 0.36f), CircleShape)
                            .border(1.dp, Color.White.copy(alpha = 0.18f), CircleShape),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Tune,
                            contentDescription = "滤镜",
                            tint = Color.White,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }
                Spacer(Modifier.width(8.dp))
            }
            Box(
                modifier = Modifier
                    .background(Color.Black.copy(alpha = 0.36f), RoundedCornerShape(50))
                    .padding(horizontal = 11.dp, vertical = 6.dp)
            ) {
                Text(
                    text = "${pagerState.currentPage + 1} / ${groups.size}",
                    color = Color.White.copy(alpha = 0.92f),
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium
                )
            }
        }

        // ---- hint when the parameter sheet is hidden
        AnimatedVisibility(
            visible = !showInfo && !filterOpen && !frameOpen,
            enter = fadeIn(tween(220)),
            exit = fadeOut(tween(140)),
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .padding(bottom = 18.dp)
        ) {
            Row(
                modifier = Modifier
                    .background(Color.Black.copy(alpha = 0.36f), RoundedCornerShape(50))
                    .border(1.dp, Color.White.copy(alpha = 0.14f), RoundedCornerShape(50))
                    .padding(horizontal = 12.dp, vertical = 7.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    imageVector = Icons.Rounded.KeyboardArrowUp,
                    contentDescription = null,
                    tint = Color.White.copy(alpha = 0.85f),
                    modifier = Modifier.size(16.dp)
                )
                Spacer(Modifier.width(4.dp))
                Text(
                    text = if (currentGroup.video != null && currentGroup.jpg == null && currentGroup.raw == null)
                        "点击播放 / 暂停 · 上滑查看参数 · 下滑两次退出"
                    else "上滑查看参数 · 左右滑动切换 · 下滑两次退出",
                    color = Color.White.copy(alpha = 0.85f),
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium
                )
            }
        }

        // ---- parameter sheet
        AnimatedVisibility(
            visible = showInfo,
            enter = slideInVertically(
                animationSpec = spring(dampingRatio = 0.86f, stiffness = Spring.StiffnessMediumLow)
            ) { it } + fadeIn(tween(200)),
            exit = slideOutVertically(tween(240)) { it } + fadeOut(tween(160)),
            modifier = Modifier.align(Alignment.BottomCenter)
        ) {
            ViewerInfoPanel(
                group = currentGroup,
                transfers = transfers,
                repo = repo,
                onClose = { showInfo = false },
                onSave = onSave
            )
        }

        // ---- filter panel
        AnimatedVisibility(
            visible = filterOpen,
            enter = slideInVertically(
                animationSpec = spring(dampingRatio = 0.86f, stiffness = Spring.StiffnessMediumLow)
            ) { it } + fadeIn(tween(200)),
            exit = slideOutVertically(tween(240)) { it } + fadeOut(tween(160)),
            modifier = Modifier.align(Alignment.BottomCenter)
        ) {
            FilterPanel(
                bmp = previews[currentHandle],
                spec = filters[currentHandle] ?: FilterSpec(),
                prevSpec = prevFilter,
                quality = filterQuality,
                onQuality = { filterQuality = it },
                busy = filterBusy,
                message = filterMsg,
                onChange = { filters[currentHandle] = it; filterMsg = null },
                onSave = {
                    val obj = currentGroup.primary
                    val spec = filters[obj.handle] ?: FilterSpec()
                    filterBusy = true
                    filterMsg = null
                    filterScope.launch {
                        val res = runCatching { repo.exportFilteredCopy(obj, spec, filterQuality) }
                        filterBusy = false
                        filterMsg = res.map { "已保存到相册：$it" }.getOrElse { "保存失败：${it.message ?: "请重试"}" }
                    }
                },
                onClose = { filterOpen = false }
            )
        }

        // ---- frame watermark panel
        AnimatedVisibility(
            visible = frameOpen,
            enter = slideInVertically(
                animationSpec = spring(dampingRatio = 0.86f, stiffness = Spring.StiffnessMediumLow)
            ) { it } + fadeIn(tween(200)),
            exit = slideOutVertically(tween(240)) { it } + fadeOut(tween(160)),
            modifier = Modifier.align(Alignment.BottomCenter)
        ) {
            FramePanel(
                preview = previews[currentHandle],
                spec = frameSpec,
                busy = frameBusy,
                message = frameMsg,
                onChange = { sp -> frameSpec = sp; frameMsg = null; persistFrame(sp) },
                onSave = {
                    val obj = currentGroup.primary
                    frameBusy = true
                    frameMsg = null
                    filterScope.launch {
                        val res = runCatching { repo.exportFramedCopy(obj, frameSpec) }
                        frameBusy = false
                        frameMsg = res.map { "已保存到相册：$it" }.getOrElse { "保存失败：${it.message ?: "请重试"}" }
                    }
                },
                onClose = { frameOpen = false }
            )
        }
    }
}

@Composable
private fun ViewerPage(
    group: ShotGroup,
    repo: CameraRepository,
    previews: SnapshotStateMap<Int, ImageBitmap>,
    blurs: SnapshotStateMap<Int, ImageBitmap>,
    filter: FilterSpec,
    isActive: Boolean,
    onSwipeUp: () -> Unit,
    onSwipeDown: () -> Unit
) {
    val obj = group.primary
    val handle = obj.handle
    val isVideo = obj.kind == ObjectKind.VIDEO
    var failed by remember(handle) { mutableStateOf(false) }
    var origLoading by remember(handle) { mutableStateOf(false) }
    var origFailed by remember(handle) { mutableStateOf(false) }
    var retryTick by remember(handle) { mutableIntStateOf(0) }
    val progress = remember(handle) { mutableFloatStateOf(0f) }
    var dragY by remember(handle) { mutableFloatStateOf(0f) }
    val scope = rememberCoroutineScope()
    val zoom = remember(handle) { PhotoZoom() }
    var comparing by remember(handle) { mutableStateOf(false) }

    // ---- movie playback (only used when the shot is a video)
    var videoFile by remember(handle) { mutableStateOf<File?>(null) }
    var videoLoading by remember(handle) { mutableStateOf(isVideo) }
    var videoFailed by remember(handle) { mutableStateOf(false) }
    val videoProgress = remember(handle) { mutableFloatStateOf(0f) }
    var videoPrepared by remember(handle) { mutableStateOf(false) }
    var videoPlaying by remember(handle) { mutableStateOf(false) }
    var videoEnded by remember(handle) { mutableStateOf(false) }
    var videoDuration by remember(handle) { mutableLongStateOf(0L) }
    var videoPosition by remember(handle) { mutableLongStateOf(0L) }
    var videoAspect by remember(handle) {
        mutableFloatStateOf(if (obj.width > 0 && obj.height > 0) obj.width.toFloat() / obj.height else 16f / 9f)
    }
    val player = remember(handle) { MediaPlayer() }
    var videoSurface by remember(handle) { mutableStateOf<Surface?>(null) }
    val activeState = rememberUpdatedState(isActive)

    fun togglePlay() {
        if (!videoPrepared) return
        try {
            if (player.isPlaying) {
                player.pause()
                videoPlaying = false
            } else {
                if (videoEnded || (videoDuration > 0 && videoPosition >= videoDuration - 80)) {
                    player.seekTo(0)
                    videoPosition = 0L
                    videoEnded = false
                }
                player.start()
                videoPlaying = true
            }
        } catch (_: Throwable) {
        }
    }

    fun seekToFraction(fraction: Float) {
        if (!videoPrepared || videoDuration <= 0) return
        val ms = (fraction.coerceIn(0f, 1f) * videoDuration).toInt()
        runCatching { player.seekTo(ms) }
        videoPosition = ms.toLong()
        videoEnded = ms >= videoDuration - 60
    }

    // quick stand-in (cached large thumb / camera thumb) so the page is never blank for long
    LaunchedEffect(handle) {
        if (previews[handle] != null) return@LaunchedEffect
        val quick = if (isVideo) repo.loadThumb(handle) else repo.loadHiThumb(obj, allowFetch = false)
        if (quick != null) {
            previews[handle] = quick
            makeBlurred(quick)?.let { blurs[handle] = it }
        }
    }

    // the original (full JPEG / NEF) is fetched only for the page actually on screen
    LaunchedEffect(handle, isActive, retryTick) {
        if (!isActive) return@LaunchedEffect
        if (isVideo) {
            if (videoFile == null) {
                videoLoading = true
                videoFailed = false
                videoProgress.floatValue = 0f
                val f = repo.loadVideoFile(obj) { p -> videoProgress.floatValue = p }
                if (f != null) {
                    videoFile = f
                } else {
                    videoFailed = true
                    videoLoading = false
                }
            }
            return@LaunchedEffect
        }
        origLoading = true
        failed = false
        origFailed = false
        progress.floatValue = 0f
        // sharper placeholder first when the large thumb is not cached yet
        if (previews[handle] == null) {
            repo.loadHiThumb(obj, allowFetch = true)?.let { q ->
                previews[handle] = q
                makeBlurred(q)?.let { blurs[handle] = it }
            }
        }
        val full = repo.loadFullPreview(obj) { p -> progress.floatValue = p }
        origLoading = false
        if (full != null) {
            previews[handle] = full
            makeBlurred(full)?.let { blurs[handle] = it }
        } else if (previews[handle] == null) {
            failed = true
        } else {
            // keep showing the quick preview, but say the original failed and allow a retry
            origFailed = true
        }
    }

    DisposableEffect(handle) {
        onDispose {
            runCatching { player.release() }
            runCatching { videoSurface?.release() }
        }
    }

    LaunchedEffect(videoFile, videoSurface) {
        val f = videoFile ?: return@LaunchedEffect
        val sf = videoSurface ?: return@LaunchedEffect
        try {
            player.reset()
            player.setDataSource(f.absolutePath)
            player.setSurface(sf)
            player.setOnPreparedListener { mp ->
                videoDuration = mp.duration.toLong().coerceAtLeast(0L)
                val w = mp.videoWidth
                val h = mp.videoHeight
                if (w > 0 && h > 0) videoAspect = w.toFloat() / h.toFloat()
                videoPrepared = true
                videoLoading = false
                videoEnded = false
                videoPosition = 0L
                if (activeState.value) {
                    runCatching { mp.start() }
                    videoPlaying = true
                }
            }
            player.setOnCompletionListener {
                videoPlaying = false
                videoEnded = true
                videoPosition = videoDuration
            }
            player.setOnErrorListener { _, _, _ ->
                videoFailed = true
                videoLoading = false
                videoPlaying = false
                true
            }
            player.prepareAsync()
        } catch (_: Throwable) {
            videoFailed = true
            videoLoading = false
        }
    }

    // pause as soon as the page scrolls away or the parameter sheet opens
    LaunchedEffect(isActive, videoPrepared) {
        if (!isActive && videoPrepared) {
            runCatching { if (player.isPlaying) player.pause() }
            videoPlaying = false
        }
    }

    LaunchedEffect(videoPlaying, videoFile) {
        while (videoPlaying) {
            runCatching { videoPosition = player.currentPosition.toLong() }
            delay(100)
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .then(if (isVideo) Modifier else Modifier.photoZoom(zoom, scope))
            .compareOriginal(enabled = !isVideo && !filter.isIdentity) { comparing = it }
            .pointerInput(handle) {
                detectVerticalDragGestures(
                    onVerticalDrag = { change, dragAmount ->
                        change.consume()
                        dragY = (dragY + dragAmount).coerceIn(-280f, 280f)
                    },
                    onDragEnd = {
                        if (dragY < -76f) onSwipeUp() else if (dragY > 52f) onSwipeDown()
                        dragY = 0f
                    },
                    onDragCancel = { dragY = 0f }
                )
            },
        contentAlignment = Alignment.Center
    ) {
        val bmp = previews[handle]
        when {
            isVideo && videoFile != null -> {
                BoxWithConstraints(Modifier.fillMaxSize()) {
                    val availW = maxWidth - 28.dp
                    val availH = maxHeight - 146.dp
                    val boxAspect = availW.value / availH.value
                    val videoW: Dp
                    val videoH: Dp
                    if (videoAspect >= boxAspect) {
                        videoW = availW
                        videoH = availW / videoAspect
                    } else {
                        videoH = availH
                        videoW = availH * videoAspect
                    }
                    val corner = 10.dp
                    Box(
                        modifier = Modifier
                            .align(Alignment.Center)
                            .graphicsLayer {
                                translationY = dragY * 0.35f
                                val s = 1f - (kotlin.math.abs(dragY) / 280f) * 0.05f
                                scaleX = s
                                scaleY = s
                            }
                            .size(videoW, videoH)
                            .photoShadow(corner)
                            .clip(RoundedCornerShape(corner))
                            .background(Color.Black)
                    ) {
                        AndroidView(
                            factory = { ctx ->
                                TextureView(ctx).apply {
                                    surfaceTextureListener = object : TextureView.SurfaceTextureListener {
                                        override fun onSurfaceTextureAvailable(st: SurfaceTexture, w: Int, h: Int) {
                                            videoSurface = Surface(st)
                                        }

                                        override fun onSurfaceTextureSizeChanged(st: SurfaceTexture, w: Int, h: Int) {}

                                        override fun onSurfaceTextureDestroyed(st: SurfaceTexture): Boolean {
                                            videoSurface?.release()
                                            videoSurface = null
                                            return true
                                        }

                                        override fun onSurfaceTextureUpdated(st: SurfaceTexture) {}
                                    }
                                }
                            },
                            modifier = Modifier.fillMaxSize()
                        )

                        // tap anywhere on the movie toggles play / pause
                        Box(
                            Modifier
                                .matchParentSize()
                                .clickable(
                                    interactionSource = remember { MutableInteractionSource() },
                                    indication = null
                                ) { togglePlay() }
                        )

                        if (!videoPrepared && !videoFailed) {
                            Column(
                                modifier = Modifier.align(Alignment.Center),
                                horizontalAlignment = Alignment.CenterHorizontally
                            ) {
                                CircularProgressIndicator(
                                    color = Color.White,
                                    strokeWidth = 2.dp,
                                    modifier = Modifier.size(26.dp)
                                )
                                if (videoLoading && videoProgress.floatValue > 0f) {
                                    Spacer(Modifier.height(8.dp))
                                    Text(
                                        text = "正在读取视频 ${(videoProgress.floatValue * 100).toInt()}%",
                                        color = Color.White.copy(alpha = 0.8f),
                                        fontSize = 12.sp
                                    )
                                }
                            }
                        }

                        // bottom scrim + transport controls
                        Box(
                            Modifier
                                .align(Alignment.BottomCenter)
                                .fillMaxWidth()
                                .height(78.dp)
                                .background(
                                    Brush.verticalGradient(
                                        listOf(Color.Transparent, Color.Black.copy(alpha = 0.66f))
                                    )
                                )
                        )
                        if (videoPrepared) {
                            Row(
                                modifier = Modifier
                                    .align(Alignment.BottomCenter)
                                    .fillMaxWidth()
                                    .padding(start = 12.dp, end = 14.dp, bottom = 8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Pressable(onClick = { togglePlay() }, scaleDown = 0.86f) {
                                    Box(
                                        modifier = Modifier
                                            .size(30.dp)
                                            .background(Color.White.copy(alpha = 0.18f), CircleShape),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Icon(
                                            imageVector = if (videoPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                                            contentDescription = if (videoPlaying) "暂停" else "播放",
                                            tint = Color.White,
                                            modifier = Modifier.size(19.dp)
                                        )
                                    }
                                }
                                Spacer(Modifier.width(10.dp))
                                Text(
                                    text = "${fmtVideoTime(videoPosition)} / ${fmtVideoTime(videoDuration)}",
                                    color = Color.White.copy(alpha = 0.94f),
                                    fontSize = 11.5.sp,
                                    fontWeight = FontWeight.Medium
                                )
                                Spacer(Modifier.width(10.dp))
                                VideoScrubber(
                                    position = videoPosition,
                                    duration = videoDuration,
                                    onSeek = { f -> seekToFraction(f) },
                                    modifier = Modifier.weight(1f)
                                )
                            }
                        }

                        // centre replay / play badge while paused
                        AnimatedVisibility(
                            visible = videoPrepared && !videoPlaying,
                            enter = fadeIn(tween(160)) + scaleIn(initialScale = 0.85f),
                            exit = fadeOut(tween(140)) + scaleOut(targetScale = 0.9f),
                            modifier = Modifier.align(Alignment.Center)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(62.dp)
                                    .background(Color.Black.copy(alpha = 0.46f), CircleShape)
                                    .border(1.dp, Color.White.copy(alpha = 0.26f), CircleShape),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = if (videoEnded) Icons.Rounded.Replay else Icons.Rounded.PlayArrow,
                                    contentDescription = "播放",
                                    tint = Color.White,
                                    modifier = Modifier.size(34.dp)
                                )
                            }
                        }

                        // slim light rim
                        Box(
                            Modifier
                                .matchParentSize()
                                .border(
                                    width = 1.dp,
                                    brush = Brush.linearGradient(
                                        listOf(
                                            Color.White.copy(alpha = 0.30f),
                                            Color.White.copy(alpha = 0.06f),
                                            Color.White.copy(alpha = 0.16f)
                                        )
                                    ),
                                    shape = RoundedCornerShape(corner)
                                )
                        )
                    }
                }
            }

            isVideo && videoLoading -> {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    CircularProgressIndicator(
                        color = Color.White,
                        strokeWidth = 2.dp,
                        modifier = Modifier.size(28.dp)
                    )
                    Spacer(Modifier.height(12.dp))
                    Text(
                        text = if (videoProgress.floatValue > 0f) "正在读取视频 ${(videoProgress.floatValue * 100).toInt()}%" else "正在准备视频…",
                        color = Color.White.copy(alpha = 0.82f),
                        fontSize = 13.sp
                    )
                }
            }

            isVideo && videoFailed -> {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Icon(
                        imageVector = Icons.Rounded.ErrorOutline,
                        contentDescription = null,
                        tint = Color.White.copy(alpha = 0.7f),
                        modifier = Modifier.size(38.dp)
                    )
                    Spacer(Modifier.height(10.dp))
                    Text(
                        text = "无法播放这段视频，上滑可保存到相册",
                        color = Color.White.copy(alpha = 0.75f),
                        fontSize = 13.sp,
                        textAlign = TextAlign.Center
                    )
                }
            }

            bmp != null -> {
                // Lay the photo out at its exact fitted rectangle so the shadow and light edge hug
                // the picture itself instead of the whole (mostly empty) page.
                BoxWithConstraints(Modifier.fillMaxSize()) {
                    val availW = maxWidth - 28.dp
                    val availH = maxHeight - 146.dp
                    val bmpAspect = bmp.width.toFloat() / bmp.height.coerceAtLeast(1).toFloat()
                    val boxAspect = availW.value / availH.value
                    val photoW: Dp
                    val photoH: Dp
                    if (bmpAspect >= boxAspect) {
                        photoW = availW
                        photoH = availW / bmpAspect
                    } else {
                        photoH = availH
                        photoW = availH * bmpAspect
                    }
                    val corner = 8.dp
                    val density = LocalDensity.current
                    SideEffect {
                        zoom.photoW = with(density) { photoW.toPx() }
                        zoom.photoH = with(density) { photoH.toPx() }
                    }
                    Box(
                        modifier = Modifier
                            .align(Alignment.Center)
                            .graphicsLayer {
                                val s = 1f - (kotlin.math.abs(dragY) / 280f) * 0.05f
                                scaleX = zoom.scale * s
                                scaleY = zoom.scale * s
                                translationX = zoom.offset.x
                                translationY = zoom.offset.y + dragY * 0.35f
                            }
                    ) {
                        Box(
                            modifier = Modifier
                                .size(photoW, photoH)
                                .photoShadow(corner)
                                .clip(RoundedCornerShape(corner))
                                .background(Color(0xFF131315))
                        ) {
                            Image(
                                bitmap = bmp,
                                contentDescription = group.baseName,
                                contentScale = ContentScale.Crop,
                                colorFilter = PhotoFilters.toColorFilter(if (comparing) FilterSpec() else filter),
                                modifier = Modifier.fillMaxSize()
                            )
                            // "original" badge while the photo is held to compare
                            AnimatedVisibility(
                                visible = comparing,
                                enter = fadeIn(tween(120)),
                                exit = fadeOut(tween(120)),
                                modifier = Modifier
                                    .align(Alignment.TopCenter)
                                    .padding(top = 10.dp)
                            ) {
                                Row(
                                    modifier = Modifier
                                        .background(Color.Black.copy(alpha = 0.56f), RoundedCornerShape(50))
                                        .border(1.dp, Color.White.copy(alpha = 0.22f), RoundedCornerShape(50))
                                        .padding(horizontal = 12.dp, vertical = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = "原图",
                                        color = Color.White,
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                }
                            }
                            // fine light rim so the edge reads on both dark and bright backdrops
                            Box(
                                Modifier
                                    .matchParentSize()
                                    .border(
                                        width = 1.dp,
                                        brush = Brush.linearGradient(
                                            listOf(
                                                Color.White.copy(alpha = 0.34f),
                                                Color.White.copy(alpha = 0.08f),
                                                Color.White.copy(alpha = 0.18f)
                                            )
                                        ),
                                        shape = RoundedCornerShape(corner)
                                    )
                            )
                        }
                    }
                }
            }

            failed -> {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Icon(
                        imageVector = Icons.Rounded.ErrorOutline,
                        contentDescription = null,
                        tint = Color.White.copy(alpha = 0.7f),
                        modifier = Modifier.size(38.dp)
                    )
                    Spacer(Modifier.height(10.dp))
                    Text(
                        text = "无法生成预览，上滑可保存到相册",
                        color = Color.White.copy(alpha = 0.75f),
                        fontSize = 13.sp,
                        textAlign = TextAlign.Center
                    )
                }
            }

            else -> {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    CircularProgressIndicator(
                        color = Color.White,
                        strokeWidth = 2.dp,
                        modifier = Modifier.size(28.dp)
                    )
                    Spacer(Modifier.height(12.dp))
                    Text(
                        text = if (obj.kind == ObjectKind.RAW) "正在读取 NEF 原图…" else "正在读取原图…",
                        color = Color.White.copy(alpha = 0.82f),
                        fontSize = 13.sp
                    )
                    if (progress.floatValue > 0f) {
                        Spacer(Modifier.height(6.dp))
                        Text(
                            text = "${(progress.floatValue * 100).toInt()}%",
                            color = Color.White.copy(alpha = 0.6f),
                            fontSize = 12.sp
                        )
                    }
                }
            }
        }

        // subtle pill while the original downloads behind the quick preview
        AnimatedVisibility(
            visible = origLoading && bmp != null,
            enter = fadeIn(tween(160)),
            exit = fadeOut(tween(160)),
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(bottom = 56.dp)
        ) {
            Row(
                modifier = Modifier
                    .background(Color.Black.copy(alpha = 0.42f), RoundedCornerShape(50))
                    .border(1.dp, Color.White.copy(alpha = 0.16f), RoundedCornerShape(50))
                    .padding(horizontal = 12.dp, vertical = 7.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                CircularProgressIndicator(
                    color = Color.White,
                    strokeWidth = 1.8.dp,
                    modifier = Modifier.size(13.dp)
                )
                Spacer(Modifier.width(7.dp))
                Text(
                    text = if (progress.floatValue > 0f) "正在加载原图 ${(progress.floatValue * 100).toInt()}%"
                    else "正在加载原图…",
                    color = Color.White.copy(alpha = 0.9f),
                    fontSize = 11.5.sp,
                    fontWeight = FontWeight.Medium
                )
            }
        }

        // the original failed while a quick preview is on screen: tap to fetch it again
        AnimatedVisibility(
            visible = !origLoading && origFailed && bmp != null,
            enter = fadeIn(tween(160)),
            exit = fadeOut(tween(160)),
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(bottom = 56.dp)
        ) {
            Row(
                modifier = Modifier
                    .clip(RoundedCornerShape(50))
                    .background(Color.Black.copy(alpha = 0.56f))
                    .border(1.dp, Color.White.copy(alpha = 0.22f), RoundedCornerShape(50))
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null
                    ) { retryTick++ }
                    .padding(horizontal = 12.dp, vertical = 7.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    imageVector = Icons.Rounded.Refresh,
                    contentDescription = null,
                    tint = Color.White.copy(alpha = 0.92f),
                    modifier = Modifier.size(14.dp)
                )
                Spacer(Modifier.width(6.dp))
                Text(
                    text = "原图加载失败 · 点按重试",
                    color = Color.White.copy(alpha = 0.92f),
                    fontSize = 11.5.sp,
                    fontWeight = FontWeight.Medium
                )
            }
        }
    }
}

/** Soft feathered drop shadow with a 1px-feel light rim, shared by photos and the video card. */
private fun Modifier.photoShadow(corner: Dp): Modifier = drawBehind {
    val radius = corner.toPx()
    val maxSpread = 44.dp.toPx()
    val passes = 24
    val baseY = 7.dp.toPx()
    for (k in passes downTo 1) {
        val f = k / passes.toFloat()
        val spread = maxSpread * f * f
        val dy = baseY + spread * 0.42f
        drawRoundRect(
            color = Color.Black.copy(alpha = 0.028f),
            topLeft = Offset(-spread, -spread + dy),
            size = Size(size.width + spread * 2f, size.height + spread * 2f),
            cornerRadius = CornerRadius(radius + spread * 0.5f, radius + spread * 0.5f)
        )
    }
}

private fun fmtVideoTime(ms: Long): String {
    val total = (ms / 1000).coerceAtLeast(0L)
    return "%d:%02d".format(total / 60, total % 60)
}

@Composable
private fun VideoScrubber(
    position: Long,
    duration: Long,
    onSeek: (Float) -> Unit,
    modifier: Modifier = Modifier
) {
    val fraction = if (duration > 0) (position.toFloat() / duration).coerceIn(0f, 1f) else 0f
    val seek by rememberUpdatedState(onSeek)
    Box(
        modifier = modifier
            .height(28.dp)
            .pointerInput(Unit) {
                detectTapGestures { off ->
                    if (size.width > 0) seek((off.x / size.width).coerceIn(0f, 1f))
                }
            }
            .pointerInput(Unit) {
                detectHorizontalDragGestures(
                    onDragStart = { off ->
                        if (size.width > 0) seek((off.x / size.width).coerceIn(0f, 1f))
                    },
                    onHorizontalDrag = { change, _ ->
                        if (size.width > 0) seek((change.position.x / size.width).coerceIn(0f, 1f))
                    }
                )
            }
            .drawBehind {
                val cy = size.height / 2f
                val r = 1.5.dp.toPx()
                drawRoundRect(
                    color = Color.White.copy(alpha = 0.30f),
                    topLeft = Offset(0f, cy - r),
                    size = Size(size.width, r * 2f),
                    cornerRadius = CornerRadius(r, r)
                )
                val w = size.width * fraction
                drawRoundRect(
                    color = Color.White,
                    topLeft = Offset(0f, cy - r),
                    size = Size(w, r * 2f),
                    cornerRadius = CornerRadius(r, r)
                )
                val kr = 5.dp.toPx()
                drawCircle(
                    color = Color.White,
                    radius = kr,
                    center = Offset(w.coerceIn(kr, (size.width - kr).coerceAtLeast(kr)), cy)
                )
            }
    )
}

/**
 * Frosted-glass backdrop: shrink the photo to a small canvas, run a real three-pass box blur
 * (StackBlur ≈ Gaussian) over the pixels and let bilinear filtering stretch it back to full
 * screen. The result is a smooth colour field instead of the blocky 24 px mosaic it used to be.
 */
private fun makeBlurred(src: ImageBitmap): ImageBitmap? {
    return try {
        val bmp = src.asAndroidBitmap()
        if (bmp.width <= 0 || bmp.height <= 0) return null
        val long = maxOf(bmp.width, bmp.height)
        val scale = 200f / long
        val w = (bmp.width * scale).toInt().coerceIn(24, 200)
        val h = (bmp.height * scale).toInt().coerceIn(24, 200)
        val small = Bitmap.createScaledBitmap(bmp, w, h, true)
        val pixels = IntArray(w * h)
        small.getPixels(pixels, 0, w, 0, 0, w, h)
        if (small !== bmp) small.recycle()
        val radius = (minOf(w, h) / 6).coerceIn(8, 22)
        val blurred = StackBlur.blur(pixels, w, h, radius)
        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        out.setPixels(blurred, 0, w, 0, 0, w, h)
        out.asImageBitmap()
    } catch (_: Throwable) {
        null
    }
}

@Composable
private fun ViewerInfoPanel(
    group: ShotGroup,
    transfers: List<TransferItem>,
    repo: CameraRepository,
    onClose: () -> Unit,
    onSave: (List<CameraObject>) -> Unit
) {
    val primary = group.primary
    val files = group.files
    val handles = files.map { it.handle }
    val activeTransfer = transfers.firstOrNull { it.handle in handles && it.isActive }
    val allDone = files.all { f -> transfers.any { it.handle == f.handle && it.state == TransferState.DONE } }
    val white = Color.White

    // EXIF of the shot (flash settings, lens, exposure); loaded async from the cached preview bytes.
    var exif by remember(primary.handle) { mutableStateOf<ExifLite.Photo?>(null) }
    LaunchedEffect(primary.handle) {
        exif = repo.loadPhotoExif(primary)
            ?: group.raw?.takeIf { it.handle != primary.handle }?.let { repo.loadPhotoExif(it) }
            ?: group.jpg?.takeIf { it.handle != primary.handle }?.let { repo.loadPhotoExif(it) }
    }

    BoxWithConstraints(Modifier.fillMaxWidth()) {
        // leave a strip of the photo visible above the sheet; the middle scrolls when space is short
        val sheetMaxHeight = maxHeight * 0.9f
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = sheetMaxHeight)
                .clip(RoundedCornerShape(topStart = 30.dp, topEnd = 30.dp))
                .background(Color(0xFF1B1B1E).copy(alpha = 0.97f))
                .pointerInput(Unit) {
                    var acc = 0f
                    detectVerticalDragGestures(
                        onVerticalDrag = { change, dragAmount ->
                            change.consume()
                            acc += dragAmount
                        },
                        onDragEnd = {
                            if (acc > 44.dp.toPx()) onClose()
                            acc = 0f
                        },
                        onDragCancel = { acc = 0f }
                    )
                }
                .navigationBarsPadding()
                .padding(start = 22.dp, end = 22.dp, top = 12.dp, bottom = 20.dp)
        ) {
            Box(
                Modifier
                    .align(Alignment.CenterHorizontally)
                    .size(38.dp, 4.dp)
                    .background(Color.White.copy(alpha = 0.28f), RoundedCornerShape(50))
            )
            Spacer(Modifier.height(14.dp))

            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("拍摄参数", fontSize = 18.sp, fontWeight = FontWeight.Bold, color = white)
                    Spacer(Modifier.height(2.dp))
                    Text(
                        text = if (group.hasBoth) "同一张照片的 JPG 与 RAW" else group.formatLabel,
                        fontSize = 12.sp,
                        color = white.copy(alpha = 0.55f)
                    )
                }
                Pressable(onClick = onClose, scaleDown = 0.9f) {
                    Box(
                        modifier = Modifier
                            .size(32.dp)
                            .background(white.copy(alpha = 0.12f), CircleShape),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.KeyboardArrowDown,
                            contentDescription = "收起参数",
                            tint = white.copy(alpha = 0.85f),
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }
            }

            Spacer(Modifier.height(10.dp))

            // ---- scrollable middle: only a few rows fit at first; the rest is revealed by
            // scrolling, with a bottom fade + hint while more content is still below
            Box(
                modifier = Modifier
                    .weight(1f, fill = false)
                    .fillMaxWidth()
                    .heightIn(max = 218.dp)
            ) {
                val scrollState = rememberScrollState()
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .verticalScroll(scrollState)
                ) {
                    val exifPhoto = exif
                    if (exifPhoto != null) {
                        PanelSectionLabel("拍摄信息", white)
                        InfoCard {
                            exifPhoto.flash?.let {
                                DarkInfoRow("闪光灯", it.summary)
                                DarkHairline()
                            }
                            // short exposure values share a 3-column grid instead of one row each
                            val exposureCells = buildList {
                                exifPhoto.focalLengthMm?.let { add("焦距" to "${Fmt.trimNumber(it, 1)} mm") }
                                exifPhoto.fNumber?.let { add("光圈" to "f/${Fmt.trimNumber(it, 1)}") }
                                exifPhoto.exposureTimeSec?.let { add("快门" to Fmt.shutter(it)) }
                                exifPhoto.iso?.let { add("ISO" to it.toString()) }
                                exifPhoto.exposureBiasEv?.let {
                                    val txt = if (it > 0) String.format(java.util.Locale.US, "+%.1f EV", it)
                                    else String.format(java.util.Locale.US, "%.1f EV", it)
                                    add("曝光补偿" to txt)
                                }
                            }
                            if (exposureCells.isNotEmpty()) {
                                DarkInfoGrid(exposureCells, columns = 3)
                                if (exifPhoto.lensModel != null) DarkHairline()
                            }
                            exifPhoto.lensModel?.let { DarkInfoRow("镜头", it) }
                        }
                        Spacer(Modifier.height(14.dp))
                    }

                    PanelSectionLabel("文件信息", white)
                    InfoCard {
                        DarkInfoGrid(
                            listOf(
                                "格式" to group.formatLabel,
                                "尺寸" to if (primary.width > 0 && primary.height > 0) "${primary.width} × ${primary.height}" else "—",
                                "大小" to files.joinToString("  +  ") { "${it.kind.badge} ${Fmt.bytes(it.size)}" }
                            ),
                            columns = 3
                        )
                        DarkHairline()
                        DarkInfoRow("文件", files.joinToString("\n") { it.filename })
                        DarkHairline()
                        DarkInfoRow("拍摄时间", Fmt.ptpDate(primary.captureDate).ifBlank { "—" })
                        DarkHairline()
                        DarkInfoRow("保存位置", "相册 / Pictures/Tether")
                    }

                    if (group.hasRaw) {
                        Spacer(Modifier.height(8.dp))
                        Text(
                            text = "NEF 预览取自相机写入的内嵌 JPEG，未对 RAW 数据做解码或调色。",
                            fontSize = 11.sp,
                            color = white.copy(alpha = 0.42f),
                            lineHeight = 15.sp
                        )
                    }
                }

                val more by remember(scrollState) { derivedStateOf { scrollState.canScrollForward } }
                if (more) {
                    Box(
                        Modifier
                            .align(Alignment.BottomCenter)
                            .fillMaxWidth()
                            .height(42.dp)
                            .background(
                                Brush.verticalGradient(
                                    listOf(Color(0x001B1B1E), Color(0xD91B1B1E), Color(0xFF1B1B1E))
                                )
                            )
                    )
                    Row(
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .padding(bottom = 2.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.KeyboardArrowUp,
                            contentDescription = null,
                            tint = white.copy(alpha = 0.66f),
                            modifier = Modifier.size(15.dp)
                        )
                        Spacer(Modifier.width(1.dp))
                        Text(
                            text = "上滑查看更多",
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Medium,
                            color = white.copy(alpha = 0.66f)
                        )
                    }
                }
            }

            Spacer(Modifier.height(14.dp))

            when {
                activeTransfer != null -> {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = if (activeTransfer.state == TransferState.QUEUED) "等待保存…" else "正在保存到相册…",
                            fontSize = 13.sp,
                            color = white.copy(alpha = 0.85f),
                            modifier = Modifier.weight(1f)
                        )
                        if (activeTransfer.state == TransferState.RUNNING) {
                            Text(
                                text = "${(activeTransfer.progress * 100).toInt()}%",
                                fontSize = 13.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = white.copy(alpha = 0.85f)
                            )
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    ThinProgressBar(progress = activeTransfer.progress, color = white, height = 3.dp)
                    Spacer(Modifier.height(12.dp))
                }

                allDone -> {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = Icons.Rounded.CheckCircle,
                            contentDescription = null,
                            tint = Green,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(Modifier.width(6.dp))
                        Text("已保存到相册", fontSize = 13.sp, fontWeight = FontWeight.Medium, color = Green)
                    }
                    Spacer(Modifier.height(12.dp))
                }

                else -> Spacer(Modifier.height(2.dp))
            }

            when {
                allDone -> CapsuleButton(
                    text = "再存一份",
                    onClick = { onSave(files) },
                    style = CapsuleStyle.SECONDARY,
                    modifier = Modifier.fillMaxWidth()
                )

                group.hasBoth -> Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    CapsuleButton(
                        text = "保存 JPG",
                        onClick = { group.jpg?.let { onSave(listOf(it)) } },
                        enabled = activeTransfer == null,
                        modifier = Modifier.weight(1f)
                    )
                    CapsuleButton(
                        text = "保存 RAW",
                        onClick = { group.raw?.let { onSave(listOf(it)) } },
                        enabled = activeTransfer == null,
                        style = CapsuleStyle.SECONDARY,
                        modifier = Modifier.weight(1f)
                    )
                }

                else -> CapsuleButton(
                    text = if (group.video != null) "保存视频到相册" else "保存到相册",
                    onClick = { onSave(files) },
                    enabled = activeTransfer == null,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }
    }
}

/** Rounded translucent card that groups one info section (exposure / file). */
@Composable
private fun InfoCard(content: @Composable () -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .background(Color.White.copy(alpha = 0.06f))
            .padding(horizontal = 14.dp, vertical = 2.dp)
    ) {
        content()
    }
}

@Composable
private fun PanelSectionLabel(text: String, white: Color) {
    Text(
        text = text,
        fontSize = 12.sp,
        fontWeight = FontWeight.SemiBold,
        color = white.copy(alpha = 0.55f),
        letterSpacing = 0.6.sp,
        modifier = Modifier.padding(start = 4.dp, top = 2.dp, bottom = 7.dp)
    )
}

/**
 * Compact dark grid for the info sheet: each cell is a small muted caption above a bold value,
 * separated by 1dp vertical hairlines; the last row is left-aligned when it is not full.
 */
@Composable
private fun DarkInfoGrid(items: List<Pair<String, String>>, columns: Int = 3) {
    items.chunked(columns).forEachIndexed { rowIdx, row ->
        if (rowIdx > 0) Spacer(Modifier.height(2.dp))
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 7.dp),
            verticalAlignment = Alignment.Top
        ) {
            row.forEachIndexed { idx, (label, value) ->
                if (idx > 0) {
                    Box(
                        Modifier
                            .width(1.dp)
                            .height(30.dp)
                            .background(Color.White.copy(alpha = 0.10f))
                    )
                }
                Column(
                    Modifier
                        .weight(1f)
                        .padding(start = if (idx == 0) 0.dp else 12.dp, end = 6.dp)
                ) {
                    Text(
                        text = label,
                        fontSize = 11.sp,
                        color = Color.White.copy(alpha = 0.48f),
                        maxLines = 1
                    )
                    Spacer(Modifier.height(2.dp))
                    Text(
                        text = value,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = Color.White.copy(alpha = 0.95f),
                        lineHeight = 19.sp,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
            repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
        }
    }
}

@Composable
private fun DarkInfoRow(label: String, value: String) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 10.dp),
        verticalAlignment = Alignment.Top
    ) {
        Text(
            text = label,
            fontSize = 13.sp,
            color = Color.White.copy(alpha = 0.5f),
            modifier = Modifier.width(70.dp)
        )
        Text(
            text = value,
            fontSize = 14.sp,
            fontWeight = FontWeight.Medium,
            color = Color.White.copy(alpha = 0.94f),
            lineHeight = 19.sp,
            textAlign = TextAlign.End,
            modifier = Modifier.weight(1f)
        )
    }
}

@Composable
private fun DarkHairline() {
    Box(
        Modifier
            .fillMaxWidth()
            .height(1.dp)
            .background(Color.White.copy(alpha = 0.08f))
    )
}

private const val MAX_ZOOM = 5f
private const val DOUBLE_TAP_ZOOM = 2.6f

/** Pinch-zoom / pan state of one photo page (reset automatically when the page changes). */
private class PhotoZoom {
    var scale by mutableFloatStateOf(1f)
    var offset by mutableStateOf(Offset.Zero)
    var photoW = 1f
    var photoH = 1f

    /** Keeps the zoomed picture covering its own original rectangle (no gaps at the edges). */
    fun clampOffset() {
        val maxX = (photoW * (scale - 1f) / 2f).coerceAtLeast(0f)
        val maxY = (photoH * (scale - 1f) / 2f).coerceAtLeast(0f)
        offset = Offset(offset.x.coerceIn(-maxX, maxX), offset.y.coerceIn(-maxY, maxY))
    }
}

/**
 * Photo zoom gestures:
 *  - pinch with two fingers: 1x ... 5x, anchored at the fingers;
 *  - while zoomed, a one-finger drag pans the picture (events are consumed, so paging and the
 *    swipe-up / swipe-down gestures of the page stay out of the way);
 *  - double tap toggles 1x <-> 2.6x around the tapped point;
 *  - when not zoomed nothing is consumed, so paging and swipes behave exactly as before.
 */
private fun Modifier.photoZoom(zoom: PhotoZoom, scope: CoroutineScope): Modifier = this
    .pointerInput(zoom) {
        awaitEachGesture {
            awaitFirstDown(requireUnconsumed = false)
            var transforming = false
            do {
                val event = awaitPointerEvent()
                val pressed = event.changes.count { it.pressed }
                if (!transforming && (pressed >= 2 || zoom.scale > 1.001f)) transforming = true
                if (transforming && pressed > 0) {
                    val zoomChange = event.calculateZoom()
                    val pan = event.calculatePan()
                    val centroid = event.calculateCentroid(useCurrent = true)
                    val old = zoom.scale
                    val next = (old * zoomChange).coerceIn(1f, MAX_ZOOM)
                    if (next != old || pan != Offset.Zero) {
                        val center = Offset(size.width / 2f, size.height / 2f)
                        val ratio = next / old
                        zoom.scale = next
                        zoom.offset = zoom.offset + pan + (centroid - center - zoom.offset) * (1f - ratio)
                        zoom.clampOffset()
                    }
                    event.changes.forEach { if (it.positionChanged()) it.consume() }
                }
            } while (event.changes.any { it.pressed })

            // settle: snap back to 1x if barely zoomed
            if (zoom.scale <= 1.02f && zoom.scale != 1f) {
                scope.launch {
                    animate(
                        initialValue = zoom.scale,
                        targetValue = 1f,
                        animationSpec = spring(dampingRatio = 0.8f, stiffness = 420f)
                    ) { v, _ ->
                        zoom.scale = v
                        zoom.clampOffset()
                    }
                    zoom.offset = Offset.Zero
                }
            }
        }
    }
    .pointerInput(zoom) {
        detectTapGestures(
            onDoubleTap = { tap ->
                val target = if (zoom.scale > 1.01f) 1f else DOUBLE_TAP_ZOOM
                scope.launch {
                    val startScale = zoom.scale
                    val startOffset = zoom.offset
                    val center = Offset(size.width / 2f, size.height / 2f)
                    val ratio = target / startScale
                    val targetOffset = if (target == 1f) Offset.Zero
                    else startOffset + (tap - center - startOffset) * (1f - ratio)
                    animate(
                        initialValue = 0f,
                        targetValue = 1f,
                        animationSpec = spring(dampingRatio = 0.86f, stiffness = 380f)
                    ) { t, _ ->
                        zoom.scale = startScale + (target - startScale) * t
                        zoom.offset = Offset(
                            startOffset.x + (targetOffset.x - startOffset.x) * t,
                            startOffset.y + (targetOffset.y - startOffset.y) * t
                        )
                        zoom.clampOffset()
                    }
                }
            }
        )
    }

/**
 * Bottom panel for the filter picker: preset strip with live thumbnails of the current photo,
 * three adjustment sliders and a button that exports the filtered look as a new gallery copy.
 */
@Composable
private fun FilterPanel(
    bmp: ImageBitmap?,
    spec: FilterSpec,
    prevSpec: FilterSpec?,
    quality: Int,
    onQuality: (Int) -> Unit,
    busy: Boolean,
    message: String?,
    onChange: (FilterSpec) -> Unit,
    onSave: () -> Unit,
    onClose: () -> Unit
) {
    val white = Color.White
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
            Text("滤镜", fontSize = 17.sp, fontWeight = FontWeight.Bold, color = white)
            Spacer(Modifier.width(10.dp))
            if (!spec.isIdentity) {
                Pressable(onClick = { onChange(FilterSpec()) }, scaleDown = 0.92f) {
                    Text(
                        text = "重置",
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.Medium,
                        color = white.copy(alpha = 0.7f),
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 4.dp)
                    )
                }
            }
            if (prevSpec != null && prevSpec != spec) {
                Pressable(onClick = { onChange(prevSpec) }, scaleDown = 0.92f) {
                    Text(
                        text = "沿用上一张",
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.Medium,
                        color = Color(0xFF7DC0FF),
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 4.dp)
                    )
                }
            }
            Spacer(Modifier.weight(1f))
            Pressable(onClick = onClose, scaleDown = 0.9f) {
                Box(
                    modifier = Modifier
                        .size(30.dp)
                        .background(white.copy(alpha = 0.12f), CircleShape),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Rounded.KeyboardArrowDown,
                        contentDescription = "收起滤镜",
                        tint = white.copy(alpha = 0.85f),
                        modifier = Modifier.size(19.dp)
                    )
                }
            }
        }
        Spacer(Modifier.height(10.dp))
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            PhotoFilters.presets.forEach { p ->
                val selected = p.id == spec.preset.id
                val previewSpec = FilterSpec(
                    preset = p,
                    brightness = spec.brightness,
                    contrast = spec.contrast,
                    saturation = spec.saturation
                )
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier
                        .width(62.dp)
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null
                        ) { onChange(spec.copy(preset = p)) }
                ) {
                    Box(
                        modifier = Modifier
                            .size(62.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(Color(0xFF2A2A2E))
                            .then(
                                if (selected) Modifier.border(2.dp, Color(0xFF0A84FF), RoundedCornerShape(12.dp))
                                else Modifier.border(1.dp, Color.White.copy(alpha = 0.14f), RoundedCornerShape(12.dp))
                            )
                    ) {
                        if (bmp != null) {
                            Image(
                                bitmap = bmp,
                                contentDescription = p.label,
                                contentScale = ContentScale.Crop,
                                colorFilter = PhotoFilters.toColorFilter(previewSpec),
                                modifier = Modifier.fillMaxSize()
                            )
                        }
                    }
                    Spacer(Modifier.height(5.dp))
                    Text(
                        text = p.label,
                        fontSize = 11.sp,
                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                        color = if (selected) white else white.copy(alpha = 0.6f)
                    )
                }
            }
        }
        Spacer(Modifier.height(8.dp))
        AdjustRow("亮度", spec.brightness) { onChange(spec.copy(brightness = it)) }
        AdjustRow("对比度", spec.contrast) { onChange(spec.copy(contrast = it)) }
        AdjustRow("饱和度", spec.saturation) { onChange(spec.copy(saturation = it)) }
        Spacer(Modifier.height(2.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "导出质量",
                fontSize = 12.sp,
                color = white.copy(alpha = 0.62f)
            )
            Spacer(Modifier.width(12.dp))
            listOf(95 to "高", 88 to "标准", 76 to "小体积").forEachIndexed { idx, (q, label) ->
                if (idx > 0) Spacer(Modifier.width(8.dp))
                QualityChip(label = "$label $q", selected = quality == q, onClick = { onQuality(q) })
            }
        }
        Spacer(Modifier.height(4.dp))
        Text(
            text = "长按照片可对比原图 · 导出为相册副本，不改动相机文件",
            fontSize = 11.sp,
            color = white.copy(alpha = 0.42f),
            lineHeight = 15.sp
        )
        Spacer(Modifier.height(8.dp))
        CapsuleButton(
            text = if (busy) "正在保存…" else "保存滤镜版到相册",
            onClick = onSave,
            enabled = !spec.isIdentity && !busy,
            loading = busy,
            modifier = Modifier.fillMaxWidth()
        )
        if (message != null) {
            Spacer(Modifier.height(8.dp))
            Text(
                text = message,
                fontSize = 12.sp,
                color = if (message.startsWith("已保存")) Green else Color(0xFFFF9F0A),
                modifier = Modifier.align(Alignment.CenterHorizontally)
            )
        }
    }
}

@Composable
private fun AdjustRow(label: String, value: Float, onChange: (Float) -> Unit) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth()
    ) {
        Text(
            text = label,
            fontSize = 12.sp,
            color = Color.White.copy(alpha = 0.62f),
            modifier = Modifier.width(44.dp)
        )
        Slider(
            value = value,
            onValueChange = { v -> onChange(v.coerceIn(-1f, 1f)) },
            valueRange = -1f..1f,
            modifier = Modifier.weight(1f),
            colors = SliderDefaults.colors(
                thumbColor = Color.White,
                activeTrackColor = Color.White,
                inactiveTrackColor = Color.White.copy(alpha = 0.22f)
            )
        )
        Spacer(Modifier.width(8.dp))
        Text(
            text = if (value == 0f) "0" else String.format(java.util.Locale.US, "%+.2f", value),
            fontSize = 11.5.sp,
            color = Color.White.copy(alpha = 0.62f),
            modifier = Modifier.width(38.dp),
            textAlign = TextAlign.End
        )
    }
}

@Composable
private fun QualityChip(label: String, selected: Boolean, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(50))
            .background(if (selected) Color.White.copy(alpha = 0.92f) else Color.White.copy(alpha = 0.10f))
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null
            ) { onClick() }
            .padding(horizontal = 10.dp, vertical = 5.dp)
    ) {
        Text(
            text = label,
            fontSize = 11.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            color = if (selected) Color(0xFF1B1B1E) else Color.White.copy(alpha = 0.72f)
        )
    }
}

/**
 * Press-and-hold "compare with original": when a finger stays (nearly) still on the photo for
 * 360 ms [onCompare] receives true, and false again when the finger lifts. The gesture never
 * consumes events, so paging, swipes, pinch-zoom, double-tap and pan keep working as before.
 */
private fun Modifier.compareOriginal(
    enabled: Boolean,
    onCompare: (Boolean) -> Unit
): Modifier = if (!enabled) this else this.pointerInput(enabled) {
    coroutineScope {
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false)
            var moved = false
            var multi = false
            var holding = false
            val holdJob = launch {
                delay(360)
                if (!moved && !multi) {
                    holding = true
                    onCompare(true)
                }
            }
            try {
                do {
                    val event = awaitPointerEvent()
                    if (event.changes.count { it.pressed } > 1) multi = true
                    val c = event.changes.firstOrNull { it.id == down.id }
                    if (c != null && (c.position - down.position).getDistance() > viewConfiguration.touchSlop) moved = true
                } while (event.changes.any { it.pressed })
            } finally {
                holdJob.cancel()
                if (holding) onCompare(false)
            }
        }
    }
}
