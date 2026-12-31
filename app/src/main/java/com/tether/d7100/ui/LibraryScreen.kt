package com.tether.d7100.ui

import androidx.lifecycle.compose.collectAsStateWithLifecycle
import android.widget.Toast
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.TextButton
import androidx.compose.ui.platform.LocalContext
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationSpec
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.keyframes
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowForward
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.PhotoLibrary
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import com.tether.d7100.camera.CameraObject
import com.tether.d7100.camera.CameraRepository
import com.tether.d7100.camera.CatalogState
import com.tether.d7100.camera.SaveMode
import com.tether.d7100.camera.ShotGroup
import com.tether.d7100.camera.groupObjects
import com.tether.d7100.camera.objectsForSave
import com.tether.d7100.util.Fmt
import com.tether.d7100.util.GallerySection
import com.tether.d7100.util.gallerySections

private enum class LibFilter(val label: String) {
    ALL("全部"),
    JPG("JPG"),
    RAW("RAW"),
    VIDEO("视频")
}

/** How the library grid is sectioned: one heading per shooting day, or per month. */
private enum class GroupMode(val label: String) {
    DAY("按日"),
    MONTH("按月")
}

@Composable
fun LibraryScreen(
    objects: List<CameraObject>,
    catalog: CatalogState,
    onRefresh: () -> Unit,
    onOpenViewer: (List<ShotGroup>, Int) -> Unit,
    onRequestSave: (List<ShotGroup>) -> Unit,
    repo: CameraRepository
) {
    var filter by rememberSaveable { mutableStateOf(LibFilter.ALL) }
    var groupMode by rememberSaveable { mutableStateOf(GroupMode.DAY) }
    var selectedKeys by remember { mutableStateOf(setOf<String>()) }
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var confirmDelete by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf(false) }
    // files still on the card that have not been paged in (the first pass only reads the newest 50)
    val catalogMore by repo.catalogMore.collectAsStateWithLifecycle()

    // polling catalog check while the library is visible: an immediate check when entering the
    // tab, then one every 2 s (the repository itself throttles and skips while the camera is
    // busy); only GetObjectHandles is sent, metadata is read solely for files that are new.
    LaunchedEffect(Unit) {
        repo.autoRefreshCatalog()
        while (true) {
            delay(2000)
            repo.autoRefreshCatalog()
        }
    }

    val groups = remember(objects) { groupObjects(objects) }

    LaunchedEffect(groups) {
        val keys = groups.map { it.key }.toSet()
        if (selectedKeys.any { it !in keys }) selectedKeys = selectedKeys.filter { it in keys }.toSet()
    }

    val counts = remember(groups) {
        mapOf(
            LibFilter.ALL to groups.size,
            LibFilter.JPG to groups.count { it.hasJpg },
            LibFilter.RAW to groups.count { it.hasRaw },
            LibFilter.VIDEO to groups.count { it.video != null }
        )
    }
    val filtered = remember(groups, filter) {
        when (filter) {
            LibFilter.ALL -> groups
            LibFilter.JPG -> groups.filter { it.hasJpg }
            LibFilter.RAW -> groups.filter { it.hasRaw }
            LibFilter.VIDEO -> groups.filter { it.video != null }
        }
    }
    val selectedGroups = remember(groups, selectedKeys) { groups.filter { it.key in selectedKeys } }

    Box(Modifier.fillMaxSize()) {
        Column(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .widthIn(max = ContentMaxWidth)
                .fillMaxWidth()
                .fillMaxHeight()
                .statusBarsPadding()
        ) {
            Spacer(Modifier.height(10.dp))

            // header: big title with the item counts beneath it, grouping switch on the right
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 22.dp),
                verticalAlignment = Alignment.Bottom
            ) {
                Column(Modifier.weight(1f)) {
                    Text(
                        text = "图库",
                        fontSize = 34.sp,
                        fontWeight = FontWeight.Bold,
                        color = Ink,
                        letterSpacing = (-0.8).sp
                    )
                    val load = catalog as? CatalogState.Loading
                    when {
                        load != null && (load.done > 0 || load.total > 0 || objects.isNotEmpty()) -> {
                            Text(
                                text = if (load.total > 0) "正在读取 ${load.done}/${load.total}" else "正在读取目录…",
                                fontSize = 12.sp,
                                color = Sub,
                                modifier = Modifier.padding(top = 1.dp)
                            )
                        }

                        objects.isNotEmpty() -> {
                            Text(
                                text = if (catalogMore > 0) {
                                    "已加载 ${groups.size} 项 · 卡里还有 $catalogMore 个文件未加载"
                                } else {
                                    "共 ${groups.size} 项 · JPG ${counts[LibFilter.JPG] ?: 0} · RAW ${counts[LibFilter.RAW] ?: 0}"
                                },
                                fontSize = 12.sp,
                                color = Sub,
                                modifier = Modifier.padding(top = 1.dp)
                            )
                        }
                    }
                }
                Spacer(Modifier.width(8.dp))
                // manual refresh: one tap re-reads the card's handle list and pulls metadata
                // for anything new (the grid pull-to-refresh does the same thing)
                val busyNow = catalog is CatalogState.Loading
                val spin = rememberInfiniteTransition(label = "refreshSpin")
                val angle by spin.animateFloat(
                    initialValue = 0f,
                    targetValue = 360f,
                    animationSpec = infiniteRepeatable(tween(900), RepeatMode.Restart),
                    label = "refreshAngle"
                )
                Pressable(
                    onClick = { if (!busyNow) onRefresh() },
                    scaleDown = 0.88f
                ) {
                    Box(
                        modifier = Modifier
                            .size(36.dp)
                            .clip(CircleShape)
                            .background(Field),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Refresh,
                            contentDescription = "刷新图库",
                            tint = if (busyNow) Sub else Ink,
                            modifier = Modifier
                                .size(19.dp)
                                .graphicsLayer { rotationZ = if (busyNow) angle else 0f }
                        )
                    }
                }
                Spacer(Modifier.width(8.dp))
                GroupModeSegmented(
                    mode = groupMode,
                    onChange = {
                        if (it != groupMode) repo.note("图库分组切换为：" + if (it == GroupMode.MONTH) "按月" else "按日")
                        groupMode = it
                    },
                    modifier = Modifier.padding(bottom = 4.dp)
                )
            }

            Spacer(Modifier.height(12.dp))

            // filter chips
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 22.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                LibFilter.entries.forEach { f ->
                    FilterChip(
                        label = f.label,
                        count = counts[f] ?: 0,
                        selected = f == filter,
                        onClick = { filter = f }
                    )
                }
            }

            Spacer(Modifier.height(8.dp))

            // Elastic pull-to-refresh: the grid itself stretches down with a rubber-band curve and a
            // small ink spinner fades into the gap that opens up; no strip, no text, no floating card.
            val refreshing = catalog is CatalogState.Loading && objects.isNotEmpty()
            val density = LocalDensity.current
            val scope = rememberCoroutineScope()
            val pull = remember {
                PullRefreshController(
                    scope = scope,
                    thresholdPx = with(density) { 68.dp.toPx() },
                    maxOffsetPx = with(density) { 150.dp.toPx() },
                    holdOffsetPx = with(density) { 58.dp.toPx() }
                )
            }
            pull.onRefresh = onRefresh
            pull.canStart = catalog !is CatalogState.Loading
            // the external loading state is the single source of truth for ending a refresh
            LaunchedEffect(refreshing) { if (!refreshing) pull.finishRefresh() }

            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .nestedScroll(pull.nestedScroll)
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .graphicsLayer { translationY = pull.offsetPx }
                ) {
                    when {
                    (catalog is CatalogState.Loading || catalog is CatalogState.Idle) && objects.isEmpty() -> {
                        LoadingGrid(
                            done = (catalog as? CatalogState.Loading)?.done ?: 0,
                            total = (catalog as? CatalogState.Loading)?.total ?: 0
                        )
                    }

                    catalog is CatalogState.Error && objects.isEmpty() -> ScrollableCentered {
                        EmptyState(
                            icon = Icons.Rounded.ErrorOutline,
                            title = "读取相机目录失败",
                            subtitle = "${catalog.message}\n下滑即可刷新重试"
                        )
                    }

                    objects.isEmpty() -> ScrollableCentered {
                        EmptyState(
                            icon = Icons.Rounded.PhotoLibrary,
                            title = "存储卡里还没有照片",
                            subtitle = "拍几张再回来，或下拉刷新相机目录"
                        )
                    }

                    filtered.isEmpty() -> ScrollableCentered {
                        EmptyState(
                            icon = Icons.Rounded.PhotoLibrary,
                            title = "没有 ${filter.label} 文件",
                            subtitle = "切换上方筛选查看其它格式"
                        )
                    }

                        else -> key(filter, groupMode) {
                            GroupGrid(
                                groups = filtered,
                                mode = groupMode,
                                selectedKeys = selectedKeys,
                                hiEnabled = catalog !is CatalogState.Loading,
                                moreCount = if (filter == LibFilter.ALL) catalogMore else 0,
                                onLoadMore = { repo.loadMoreCatalog() },
                                onOpen = { g -> onOpenViewer(filtered, filtered.indexOf(g).coerceAtLeast(0)) },
                                onToggle = { key ->
                                    selectedKeys = if (key in selectedKeys) selectedKeys - key else selectedKeys + key
                                },
                                repo = repo
                            )
                        }
                    }
                }

                PullSpinner(pull = pull, modifier = Modifier.align(Alignment.TopCenter))
            }
        }

        // bottom save bar (above the floating tab bar)
        SelectionSaveBar(
            visible = selectedGroups.isNotEmpty(),
            groups = selectedGroups,
            onClick = { onRequestSave(selectedGroups) },
            onDelete = { confirmDelete = true },
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .padding(start = 18.dp, end = 18.dp, bottom = 92.dp)
                .widthIn(max = ContentMaxWidth)
        )
    }

    // delete confirmation: removes the selected shot groups (JPG + RAW) from the card for good
    if (confirmDelete && selectedGroups.isNotEmpty()) {
        val groupsToDelete = selectedGroups
        val fileCount = groupsToDelete.sumOf { it.files.size }
        AlertDialog(
            onDismissRequest = { if (!deleting) confirmDelete = false },
            containerColor = Card,
            title = {
                Text("从存储卡删除？", fontSize = 18.sp, fontWeight = FontWeight.Bold, color = Ink)
            },
            text = {
                Text(
                    "将删除选中的 ${groupsToDelete.size} 项，共 $fileCount 个文件（每项的 JPG 与 RAW 会一起删除），删除后无法恢复。",
                    fontSize = 14.sp,
                    color = Sub,
                    lineHeight = 20.sp
                )
            },
            confirmButton = {
                TextButton(
                    enabled = !deleting,
                    onClick = {
                        deleting = true
                        scope.launch {
                            val handles = groupsToDelete.flatMap { g -> g.files.map { it.handle } }
                            val res = repo.deleteObjects(handles)
                            deleting = false
                            confirmDelete = false
                            res.onSuccess { n ->
                                selectedKeys = emptySet()
                                val msg = if (n < handles.size) "已删除 $n 个文件，其余删除失败" else "已从存储卡删除 $n 个文件"
                                Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                            }.onFailure { e ->
                                Toast.makeText(context, "删除失败：${e.message ?: "未知错误"}", Toast.LENGTH_LONG).show()
                            }
                        }
                    }
                ) {
                    Text(if (deleting) "删除中…" else "删除", color = Red, fontWeight = FontWeight.SemiBold)
                }
            },
            dismissButton = {
                TextButton(enabled = !deleting, onClick = { confirmDelete = false }) {
                    Text("取消", color = Sub)
                }
            }
        )
    }
}

@Composable
private fun ScrollableCentered(content: @Composable () -> Unit) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState()),
        contentAlignment = Alignment.Center
    ) {
        content()
    }
}

/**
 * Drives the elastic pull-to-refresh gesture of the library grid without any external library:
 *  - pulling down while the grid is at its top edge stretches the content with a rubber-band
 *    curve (every extra pixel pulls less, hard capped at [maxOffsetPx]);
 *  - releasing past [thresholdPx] springs to [holdOffsetPx], flips [refreshing] and calls
 *    [onRefresh]; otherwise the stretch springs back to 0;
 *  - [finishRefresh] (driven by the screen once loading ends) springs the content back.
 */
private class PullRefreshController(
    private val scope: CoroutineScope,
    private val thresholdPx: Float,
    private val maxOffsetPx: Float,
    private val holdOffsetPx: Float
) {
    /** Current translation of the content in px. */
    var offsetPx by mutableFloatStateOf(0f)
        private set

    /** True from the moment a pull is accepted until the screen reports loading finished. */
    var refreshing by mutableStateOf(false)
        private set

    var onRefresh: () -> Unit = {}

    /** False while a catalog load is already running, so a pull never gets stuck spinning. */
    var canStart: Boolean = true

    private var animJob: Job? = null

    /** 0..1 pull progress towards the trigger threshold. */
    val progress: Float
        get() = (offsetPx / thresholdPx).coerceIn(0f, 1f)

    private fun animateTo(target: Float, spec: AnimationSpec<Float>) {
        animJob?.cancel()
        animJob = scope.launch {
            animate(initialValue = offsetPx, targetValue = target, animationSpec = spec) { value, _ ->
                offsetPx = value
            }
        }
    }

    fun finishRefresh() {
        if (!refreshing) return
        refreshing = false
        animateTo(0f, spring(dampingRatio = 0.74f, stiffness = 240f))
    }

    val nestedScroll: NestedScrollConnection = object : NestedScrollConnection {
        override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
            if (source != NestedScrollSource.UserInput) return Offset.Zero
            animJob?.cancel()
            if (available.y < 0f && !refreshing && offsetPx > 0f) {
                // pushing the content back up: shrink the stretch before the grid scrolls
                val start = offsetPx
                offsetPx = (start + available.y).coerceAtLeast(0f)
                return Offset(0f, offsetPx - start)
            }
            return Offset.Zero
        }

        override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
            if (source != NestedScrollSource.UserInput) return Offset.Zero
            if (available.y <= 0f || refreshing) return Offset.Zero
            // rubber band: resistance grows as the stretch approaches its cap
            val room = (1f - offsetPx / maxOffsetPx).coerceIn(0f, 1f)
            offsetPx = (offsetPx + available.y * (0.10f + 0.55f * room)).coerceAtMost(maxOffsetPx)
            return Offset(0f, available.y)
        }

        override suspend fun onPreFling(available: Velocity): Velocity {
            if (offsetPx <= 0f || refreshing) return Velocity.Zero
            if (offsetPx >= thresholdPx && canStart) {
                refreshing = true
                animateTo(holdOffsetPx, spring(dampingRatio = 0.66f, stiffness = 380f))
                onRefresh()
            } else {
                animateTo(0f, spring(dampingRatio = 0.62f, stiffness = 320f))
            }
            // consume the fling so the list does not jump while the stretch springs back
            return Velocity(0f, available.y)
        }
    }
}

/**
 * The little ink spinner living in the gap opened by the pull: it fades and scales in with the
 * pull progress (progress ring while pulling, indeterminate spinner while refreshing).
 * Reads [PullRefreshController.offsetPx] itself so only this tiny composable recomposes per frame.
 */
@Composable
private fun PullSpinner(pull: PullRefreshController, modifier: Modifier = Modifier) {
    val offset = pull.offsetPx
    if (!pull.refreshing && offset <= 0.5f) return
    val density = LocalDensity.current
    val sizePx = with(density) { 22.dp.toPx() }
    val appear = ((pull.progress - 0.10f) / 0.50f).coerceIn(0f, 1f)
    Box(
        modifier = modifier.graphicsLayer {
            translationY = offset / 2f - sizePx / 2f
            alpha = if (pull.refreshing) 1f else appear
            val s = if (pull.refreshing) 1f else 0.5f + 0.5f * appear
            scaleX = s
            scaleY = s
        }
    ) {
        if (pull.refreshing) {
            CircularProgressIndicator(
                modifier = Modifier.size(22.dp),
                color = Ink,
                trackColor = Hair,
                strokeWidth = 2.dp,
                strokeCap = StrokeCap.Round
            )
        } else {
            CircularProgressIndicator(
                progress = { pull.progress },
                modifier = Modifier.size(22.dp),
                color = Ink,
                trackColor = Hair,
                strokeWidth = 2.dp,
                strokeCap = StrokeCap.Round
            )
        }
    }
}

@Composable
private fun SelectionSaveBar(
    visible: Boolean,
    groups: List<ShotGroup>,
    onClick: () -> Unit,
    onDelete: () -> Unit,
    modifier: Modifier = Modifier
) {
    AnimatedVisibility(
        visible = visible,
        enter = slideInVertically(
            animationSpec = spring(dampingRatio = 0.8f, stiffness = Spring.StiffnessMediumLow)
        ) { it / 2 } + fadeIn(tween(200)),
        exit = slideOutVertically(tween(200)) { it / 2 } + fadeOut(tween(140)),
        modifier = modifier
    ) {
        val jpg = groups.count { it.hasJpg }
        val raw = groups.count { it.hasRaw }
        val video = groups.count { it.video != null }
        val summary = buildList {
            if (jpg > 0) add("JPG $jpg")
            if (raw > 0) add("RAW $raw")
            if (video > 0) add("视频 $video")
        }.joinToString(" · ")
        val size = groups.sumOf { it.totalSize }

        Pressable(
            modifier = Modifier.fillMaxWidth(),
            scaleDown = 0.97f,
            onClick = onClick
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(54.dp)
                    .background(Ink, RoundedCornerShape(27.dp))
                    .padding(horizontal = 22.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "保存 ${groups.size} 项",
                    fontSize = 16.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = Color.White
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = "$summary · ${Fmt.bytes(size)}",
                    fontSize = 13.sp,
                    color = Color.White.copy(alpha = 0.65f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                // delete from card: every file of the selected groups (JPG + RAW) goes together
                Pressable(onClick = onDelete, scaleDown = 0.86f) {
                    Row(
                        modifier = Modifier
                            .clip(RoundedCornerShape(50))
                            .background(Color.White.copy(alpha = 0.14f))
                            .padding(horizontal = 10.dp, vertical = 7.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.DeleteOutline,
                            contentDescription = "删除",
                            tint = Color(0xFFFF6B60),
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(Modifier.width(3.dp))
                        Text(
                            text = "删除",
                            fontSize = 12.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = Color(0xFFFF6B60)
                        )
                    }
                }
                Spacer(Modifier.width(10.dp))
                Icon(
                    imageVector = Icons.Rounded.ArrowForward,
                    contentDescription = null,
                    tint = Color.White,
                    modifier = Modifier.size(20.dp)
                )
            }
        }
    }
}

@Composable
private fun FilterChip(label: String, count: Int, selected: Boolean, onClick: () -> Unit) {
    val bg by animateColorAsState(
        targetValue = if (selected) Ink else Card,
        animationSpec = tween(220),
        label = "chipBg"
    )
    val fg by animateColorAsState(
        targetValue = if (selected) Color.White else Ink,
        animationSpec = tween(220),
        label = "chipFg"
    )
    val subFg by animateColorAsState(
        targetValue = if (selected) Color.White.copy(alpha = 0.65f) else Sub,
        animationSpec = tween(220),
        label = "chipSub"
    )
    val scale by animateFloatAsState(
        targetValue = if (selected) 1f else 0.96f,
        animationSpec = spring(dampingRatio = 0.7f, stiffness = 700f),
        label = "chipScale"
    )
    Pressable(
        modifier = Modifier.graphicsLayer {
            scaleX = scale
            scaleY = scale
        },
        scaleDown = 0.93f,
        onClick = onClick
    ) {
        Row(
            modifier = Modifier
                .background(bg, RoundedCornerShape(50))
                .then(if (selected) Modifier else Modifier.border(1.dp, Hair.copy(alpha = 0.8f), RoundedCornerShape(50)))
                .padding(horizontal = 14.dp, vertical = 9.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(label, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = fg)
            Spacer(Modifier.width(5.dp))
            Text(count.toString(), fontSize = 12.sp, fontWeight = FontWeight.Medium, color = subFg)
        }
    }
}

@Composable
private fun LoadingGrid(done: Int, total: Int) {
    Column(Modifier.fillMaxSize()) {
        Column(Modifier.padding(horizontal = 22.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = "正在读取相机目录",
                    fontSize = 13.sp,
                    color = Sub,
                    modifier = Modifier.weight(1f)
                )
                if (total > 0) {
                    Text("$done / $total", fontSize = 12.sp, color = Sub)
                }
            }
            Spacer(Modifier.height(8.dp))
            ThinProgressBar(
                progress = if (total > 0) done.toFloat() / total else 0f,
                color = Ink.copy(alpha = 0.55f),
                height = 2.dp
            )
        }
        Spacer(Modifier.height(14.dp))
        LazyVerticalGrid(
            columns = GridCells.Fixed(3),
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 14.dp)
                .clip(RoundedCornerShape(22.dp)),
            horizontalArrangement = Arrangement.spacedBy(3.dp),
            verticalArrangement = Arrangement.spacedBy(3.dp),
            contentPadding = PaddingValues(bottom = 110.dp),
            userScrollEnabled = false
        ) {
            items(12) {
                ShimmerBox(
                    modifier = Modifier
                        .aspectRatio(1f)
                        .clip(RoundedCornerShape(3.dp)),
                    shape = RoundedCornerShape(3.dp)
                )
            }
        }
    }
}

private const val LIB_PAGE_SIZE = 18 // 6 rows of 3

/**
 * 3-column grid fed in pages of 18 (6 rows): only one page is composed at a time and the next
 * page is appended automatically as the user nears the end of the current one.
 */
@Composable
private fun GroupGrid(
    groups: List<ShotGroup>,
    mode: GroupMode,
    selectedKeys: Set<String>,
    hiEnabled: Boolean,
    moreCount: Int,
    onLoadMore: () -> Unit,
    onOpen: (ShotGroup) -> Unit,
    onToggle: (String) -> Unit,
    repo: CameraRepository
) {
    val gridState = rememberLazyGridState()
    val sections = remember(groups, mode) { gallerySections(groups, byMonth = mode == GroupMode.MONTH) }
    // Page size only ever grows: the catalog is published progressively (newest first, older items
    // appended at the end), so items already on screen keep their place and the loaded pages are
    // not reset by each incoming update.
    var visibleCount by remember { mutableIntStateOf(LIB_PAGE_SIZE) }
    val latestGroups by rememberUpdatedState(groups)
    val shown by remember { derivedStateOf { minOf(visibleCount, latestGroups.size) } }
    val nearEnd by remember {
        derivedStateOf {
            val last = gridState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: -1
            shown < latestGroups.size && last >= shown - 4
        }
    }
    LaunchedEffect(nearEnd, shown) {
        if (nearEnd) visibleCount = minOf(shown + LIB_PAGE_SIZE, latestGroups.size)
    }
    // scrolled to the very end of what is loaded while the card still has older files: pull the
    // next page (the repository ignores the call while another catalog job is running)
    val latestMore by rememberUpdatedState(moreCount)
    LaunchedEffect(nearEnd, shown, moreCount) {
        if (nearEnd && shown >= latestGroups.size && latestMore > 0) onLoadMore()
    }

    // rows = date headings interleaved with the first [shown] shots (paging still counts shots)
    val rows = remember(sections, shown) {
        val out = ArrayList<GridRow>()
        var taken = 0
        for (sec in sections) {
            if (taken >= shown) break
            val part = sec.groups.take(shown - taken)
            if (part.isEmpty()) continue
            out.add(GridRow.Header(sec.title, sec.groups.size))
            part.forEach { out.add(GridRow.Shot(it)) }
            taken += part.size
        }
        out
    }

    LazyVerticalGrid(
        state = gridState,
        columns = GridCells.Fixed(3),
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 14.dp)
            .clip(RoundedCornerShape(22.dp)),
        horizontalArrangement = Arrangement.spacedBy(3.dp),
        verticalArrangement = Arrangement.spacedBy(3.dp),
        contentPadding = PaddingValues(top = 2.dp, bottom = 104.dp)
    ) {
        items(
            items = rows,
            key = { r ->
                when (r) {
                    is GridRow.Header -> "h:" + r.title
                    is GridRow.Shot -> r.group.key
                }
            },
            span = { r ->
                if (r is GridRow.Header) GridItemSpan(maxLineSpan) else GridItemSpan(1)
            }
        ) { r ->
            when (r) {
                is GridRow.Header -> DateHeader(r.title, r.count)
                is GridRow.Shot -> GroupCell(
                    group = r.group,
                    selected = r.group.key in selectedKeys,
                    hiEnabled = hiEnabled,
                    onClick = { onOpen(r.group) },
                    onToggle = { onToggle(r.group.key) },
                    repo = repo
                )
            }
        }
        if (shown < groups.size) {
            item(span = { GridItemSpan(maxLineSpan) }) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 16.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = "继续下滑加载更多 · 已显示 $shown / ${groups.size}",
                        fontSize = 12.sp,
                        color = Sub
                    )
                }
            }
        } else if (moreCount > 0) {
            item(span = { GridItemSpan(maxLineSpan) }) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 16.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Pressable(onClick = onLoadMore, scaleDown = 0.94f) {
                        Row(
                            modifier = Modifier
                                .clip(RoundedCornerShape(50))
                                .background(Field)
                                .padding(horizontal = 16.dp, vertical = 9.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "加载更多（还有 $moreCount 个文件）",
                                fontSize = 12.5.sp,
                                fontWeight = FontWeight.Medium,
                                color = Ink
                            )
                        }
                    }
                }
            }
        }
    }
}

private sealed interface GridRow {
    data class Header(val title: String, val count: Int) : GridRow
    data class Shot(val group: ShotGroup) : GridRow
}

@Composable
private fun DateHeader(title: String, count: Int) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 6.dp, end = 6.dp, top = 14.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = title,
            fontSize = 17.sp,
            fontWeight = FontWeight.Bold,
            color = Ink,
            letterSpacing = (-0.3).sp
        )
        Spacer(Modifier.width(8.dp))
        Text(text = "$count 项", fontSize = 12.sp, color = Sub)
    }
}

/** Header switch for the gallery grouping: 按日 (one heading per day) or 按月 (per month). */
@Composable
private fun GroupModeSegmented(
    mode: GroupMode,
    onChange: (GroupMode) -> Unit,
    modifier: Modifier = Modifier
) {
    Row(
        modifier = modifier
            .clip(RoundedCornerShape(50))
            .background(Field)
            .padding(3.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        GroupMode.entries.forEach { m ->
            val selected = m == mode
            val bg by animateColorAsState(
                targetValue = if (selected) Ink else Color.Transparent,
                animationSpec = tween(200),
                label = "segBg"
            )
            val fg by animateColorAsState(
                targetValue = if (selected) Color.White else Sub,
                animationSpec = tween(200),
                label = "segFg"
            )
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(50))
                    .background(bg)
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null
                    ) { if (!selected) onChange(m) }
                    .padding(horizontal = 14.dp, vertical = 6.dp)
            ) {
                Text(
                    text = m.label,
                    fontSize = 12.5.sp,
                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                    color = fg
                )
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun GroupCell(
    group: ShotGroup,
    selected: Boolean,
    hiEnabled: Boolean,
    onClick: () -> Unit,
    onToggle: () -> Unit,
    repo: CameraRepository
) {
    val interaction = remember { MutableInteractionSource() }
    val checkScale by animateFloatAsState(
        targetValue = if (selected) 1f else 0.9f,
        animationSpec = spring(dampingRatio = 0.55f, stiffness = 800f),
        label = "checkScale"
    )

    Box(
        modifier = Modifier
            .aspectRatio(1f)
            .clip(RoundedCornerShape(3.dp))
            .background(Field)
            .combinedClickable(
                interactionSource = interaction,
                indication = null,
                onClick = onClick,
                onLongClick = onToggle
            )
    ) {
        AsyncThumb(obj = group.primary, repo = repo, hiEnabled = hiEnabled, modifier = Modifier.fillMaxSize())

        if (selected) {
            Box(
                Modifier
                    .matchParentSize()
                    .background(Blue.copy(alpha = 0.20f))
            )
        }

        // bottom-left badges: format (JPG+RAW for pairs) and a play mark on movies
        Row(
            modifier = Modifier
                .align(Alignment.BottomStart)
                .padding(6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            if (group.hasJpg || group.hasRaw || group.other != null) {
                Box(
                    modifier = Modifier
                        .background(
                            if (group.hasBoth) Color(0xFF1D1D1F).copy(alpha = 0.86f) else Color.Black.copy(alpha = 0.52f),
                            RoundedCornerShape(5.dp)
                        )
                        .padding(horizontal = 5.dp, vertical = 2.dp)
                ) {
                    Text(
                        text = group.badge,
                        fontSize = 9.sp,
                        fontWeight = FontWeight.Bold,
                        color = Color.White,
                        letterSpacing = 0.3.sp
                    )
                }
            }
            if (group.video != null) {
                val movieOnly = !group.hasJpg && !group.hasRaw && group.other == null
                Row(
                    modifier = Modifier
                        .background(Color(0xFF1D1D1F).copy(alpha = 0.82f), RoundedCornerShape(5.dp))
                        .padding(horizontal = if (movieOnly) 4.dp else 3.dp, vertical = 2.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = Icons.Rounded.PlayArrow,
                        contentDescription = "视频",
                        tint = Color.White,
                        modifier = Modifier.size(if (movieOnly) 12.dp else 14.dp)
                    )
                    if (movieOnly) {
                        Text(
                            text = group.badge,
                            fontSize = 9.sp,
                            fontWeight = FontWeight.Bold,
                            color = Color.White,
                            letterSpacing = 0.3.sp
                        )
                    }
                }
            }
        }

        // top-left select button, always visible
        Box(
            modifier = Modifier
                .align(Alignment.TopStart)
                .padding(6.dp)
                .size(24.dp)
                .graphicsLayer {
                    scaleX = checkScale
                    scaleY = checkScale
                }
                .clip(CircleShape)
                .background(if (selected) Blue else Color.Black.copy(alpha = 0.26f), CircleShape)
                .then(if (selected) Modifier else Modifier.border(1.5.dp, Color.White, CircleShape))
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null
                ) { onToggle() },
            contentAlignment = Alignment.Center
        ) {
            if (selected) {
                Icon(
                    imageVector = Icons.Rounded.Check,
                    contentDescription = "取消选择",
                    tint = Color.White,
                    modifier = Modifier.size(15.dp)
                )
            }
        }
    }
}

/**
 * Bottom sheet shown from the root overlay (so it also covers the floating tab bar).
 *
 * Only ONE row is shown: the user's preferred format (defaults to "仅保存 JPG" and is remembered
 * after each choice). Long-pressing that row plays a jelly squash-and-stretch bounce and pops out
 * the other two formats; pick one and it becomes the new preferred row for the next batch save.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun SaveOptionsSheet(
    visible: Boolean,
    groups: List<ShotGroup>,
    preferred: SaveMode,
    onDismiss: () -> Unit,
    onChoose: (SaveMode) -> Unit
) {
    val jpgObjs = remember(groups) { objectsForSave(groups, SaveMode.JPG_ONLY) }
    val rawObjs = remember(groups) { objectsForSave(groups, SaveMode.RAW_ONLY) }
    val bothObjs = remember(groups) { objectsForSave(groups, SaveMode.BOTH) }
    val videoCount = remember(groups) { groups.count { it.video != null } }
    val scrim by animateFloatAsState(
        targetValue = if (visible) 1f else 0f,
        animationSpec = tween(200),
        label = "sheetScrim"
    )

    // reset the "extra options revealed" state every time the sheet is opened again
    var expanded by remember { mutableStateOf(false) }
    LaunchedEffect(visible) { if (visible) expanded = false }

    fun objsFor(mode: SaveMode) = when (mode) {
        SaveMode.JPG_ONLY -> jpgObjs
        SaveMode.RAW_ONLY -> rawObjs
        SaveMode.BOTH -> bothObjs
    }

    fun descFor(mode: SaveMode): String {
        val objs = objsFor(mode)
        if (objs.isEmpty()) {
            return when (mode) {
                SaveMode.JPG_ONLY -> "所选项目里没有 JPG"
                SaveMode.RAW_ONLY -> "所选项目里没有 RAW"
                SaveMode.BOTH -> "所选项目里没有可保存的照片"
            }
        }
        return "${objs.size} 个文件 · ${Fmt.bytes(objs.sumOf { it.size })}"
    }

    val others = remember(preferred) { SaveMode.entries.filter { it != preferred } }

    Box(Modifier.fillMaxSize()) {
        Box(
            Modifier
                .fillMaxSize()
                .graphicsLayer { alpha = scrim }
                .background(Color.Black.copy(alpha = 0.34f))
                // Only intercept touches while the sheet is actually open: the sheet stays composed
                // (invisible) after closing so its exit animation can play, and an always-on scrim
                // would swallow every tap meant for the tab bar underneath.
                .then(
                    if (visible) Modifier.clickable(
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
                        .padding(start = 18.dp, end = 18.dp, top = 12.dp, bottom = 18.dp)
                ) {
                    Box(
                        Modifier
                            .align(Alignment.CenterHorizontally)
                            .size(38.dp, 4.dp)
                            .background(Hair, RoundedCornerShape(50))
                    )
                    Spacer(Modifier.height(16.dp))
                    Text(
                        text = "批量保存",
                        fontSize = 19.sp,
                        fontWeight = FontWeight.Bold,
                        color = Ink,
                        modifier = Modifier.align(Alignment.CenterHorizontally)
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = "已选 ${groups.size} 项 · 共 ${Fmt.bytes(groups.sumOf { it.totalSize })}",
                        fontSize = 13.sp,
                        color = Sub,
                        modifier = Modifier.align(Alignment.CenterHorizontally)
                    )
                    Spacer(Modifier.height(18.dp))

                    // the single primary row: preferred format, long-press to reveal the other two
                    PrimarySaveRow(
                        title = preferred.label,
                        desc = descFor(preferred),
                        enabled = objsFor(preferred).isNotEmpty(),
                        onClick = { onChoose(preferred) },
                        onLongPress = { expanded = !expanded }
                    )
                    Spacer(Modifier.height(9.dp))
                    Text(
                        text = if (expanded) "再次长按可收起 · 点击其他格式即设为下次优先" else "长按切换保存格式",
                        fontSize = 11.5.sp,
                        color = Sub.copy(alpha = 0.85f),
                        textAlign = TextAlign.Center,
                        modifier = Modifier.fillMaxWidth()
                    )

                    AnimatedVisibility(
                        visible = expanded,
                        enter = fadeIn(tween(200, delayMillis = 80)) + expandVertically(
                            animationSpec = spring(dampingRatio = 0.74f, stiffness = Spring.StiffnessMediumLow),
                            expandFrom = Alignment.Top
                        ),
                        exit = fadeOut(tween(130)) + shrinkVertically(
                            animationSpec = tween(190),
                            shrinkTowards = Alignment.Top
                        )
                    ) {
                        Column {
                            Spacer(Modifier.height(10.dp))
                            others.forEachIndexed { index, mode ->
                                val objs = objsFor(mode)
                                SaveOptionRow(
                                    title = mode.label,
                                    desc = descFor(mode),
                                    enabled = objs.isNotEmpty(),
                                    primary = false,
                                    onClick = { if (objs.isNotEmpty()) onChoose(mode) }
                                )
                                if (index != others.lastIndex) Spacer(Modifier.height(10.dp))
                            }
                        }
                    }

                    if (videoCount > 0) {
                        Spacer(Modifier.height(10.dp))
                        Text(
                            text = "另含 $videoCount 个视频，会随所选项一并保存",
                            fontSize = 12.sp,
                            color = Sub,
                            textAlign = TextAlign.Center,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                    Spacer(Modifier.height(14.dp))
                    CapsuleButton(
                        text = "取消",
                        onClick = onDismiss,
                        style = CapsuleStyle.SECONDARY,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }
        }
    }
}

/**
 * Primary format row. Tap chooses it; long-press triggers a jelly-like squash & stretch bounce
 * (scaleX widens while scaleY squashes, then both overshoot and settle) and toggles the extras.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun PrimarySaveRow(
    title: String,
    desc: String,
    enabled: Boolean,
    onClick: () -> Unit,
    onLongPress: () -> Unit
) {
    val scope = rememberCoroutineScope()
    val haptic = LocalHapticFeedback.current
    val interaction = remember { MutableInteractionSource() }
    val jellyX = remember { Animatable(1f) }
    val jellyY = remember { Animatable(1f) }

    fun jelly() {
        scope.launch {
            launch {
                jellyX.animateTo(
                    targetValue = 1f,
                    animationSpec = keyframes {
                        durationMillis = 640
                        1f at 0
                        1.15f at 105
                        0.93f at 225
                        1.06f at 345
                        0.975f at 475
                        1f at 640
                    }
                )
            }
            launch {
                jellyY.animateTo(
                    targetValue = 1f,
                    animationSpec = keyframes {
                        durationMillis = 640
                        1f at 0
                        0.84f at 100
                        1.11f at 215
                        0.93f at 335
                        1.04f at 465
                        1f at 620
                    }
                )
            }
        }
    }

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .graphicsLayer {
                scaleX = jellyX.value
                scaleY = jellyY.value
            }
            .clip(RoundedCornerShape(20.dp))
            .background(if (enabled) Ink else Field.copy(alpha = 0.65f))
            .combinedClickable(
                interactionSource = interaction,
                indication = null,
                onClick = { if (enabled) onClick() },
                onLongClick = {
                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                    jelly()
                    onLongPress()
                }
            )
            .padding(horizontal = 18.dp, vertical = 15.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(
                    text = title,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = if (enabled) Color.White else Sub.copy(alpha = 0.55f)
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    text = desc,
                    fontSize = 12.sp,
                    color = if (enabled) Color.White.copy(alpha = 0.65f) else Sub.copy(alpha = 0.5f)
                )
            }
            Icon(
                imageVector = Icons.Rounded.ArrowForward,
                contentDescription = null,
                tint = if (enabled) Color.White else Sub.copy(alpha = 0.4f),
                modifier = Modifier.size(18.dp)
            )
        }
    }
}

@Composable
private fun SaveOptionRow(
    title: String,
    desc: String,
    enabled: Boolean,
    primary: Boolean,
    onClick: () -> Unit
) {
    val bg = when {
        !enabled -> Field.copy(alpha = 0.6f)
        primary -> Ink
        else -> Field
    }
    val fg = when {
        !enabled -> Sub.copy(alpha = 0.5f)
        primary -> Color.White
        else -> Ink
    }
    val sub = when {
        !enabled -> Sub.copy(alpha = 0.45f)
        primary -> Color.White.copy(alpha = 0.65f)
        else -> Sub
    }
    Pressable(
        modifier = Modifier.fillMaxWidth(),
        enabled = enabled,
        scaleDown = 0.98f,
        onClick = onClick
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(bg, RoundedCornerShape(20.dp))
                .padding(horizontal = 18.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(Modifier.weight(1f)) {
                Text(title, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = fg)
                Spacer(Modifier.height(2.dp))
                Text(desc, fontSize = 12.sp, color = sub)
            }
            Icon(
                imageVector = Icons.Rounded.ArrowForward,
                contentDescription = null,
                tint = fg,
                modifier = Modifier.size(18.dp)
            )
        }
    }
}
